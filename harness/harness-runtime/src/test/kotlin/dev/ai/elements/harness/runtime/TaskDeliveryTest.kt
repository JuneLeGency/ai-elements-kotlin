package dev.ai.elements.harness.runtime

import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.InputRequest
import dev.ai.elements.core.model.FilePart
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.TextPart
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TaskDeliveryTest {
    @get:Rule val directory = TemporaryFolder()
    private val file get() = File(directory.root, "alerts.json")
    private val result = AgentTask(
        "task", "chat", "run", "agent", "private goal", 1L, AgentTaskStatus.COMPLETED,
        messages = listOf(
            Message("user", Role.USER, listOf(FilePart("input", "image/png", "input-data"))),
            Message("reply", Role.ASSISTANT, listOf(
                TextPart("text", "private report"),
                FilePart("one", "image/png", "first-file"),
                FilePart("two", "image/png", "second-file"),
            )),
        ),
        unread = true,
    )

    @Test fun partialFilesAndQuietHoursSurviveRestartWithoutRepostingTheReport() = runTest {
        val channels = setOf(DeliveryChannel.CHAT, DeliveryChannel.INBOX, DeliveryChannel.NOTIFY)
        val original = TaskOutbox(file)
        original.enqueue(result, channels, quietUntilMs = 100)
        val attempted = mutableListOf<TaskDelivery>()
        val pending = original.flush(nowMs = 99) {
            attempted += it
            if (it.attachmentId == "two") throw IOException("Transport unavailable")
            true
        }
        assertEquals(4, attempted.size)
        assertEquals(4, attempted.map { it.key }.distinct().size)
        assertEquals(listOf("one", "two"), attempted.mapNotNull { it.attachmentId })
        assertEquals(listOf(DeliveryChannel.CHAT, DeliveryChannel.NOTIFY), pending.map { it.channel })
        assertEquals("two", pending.first().attachmentId)
        val disk = file.readText()
        for (value in listOf("private goal", "private report", "second-file", "input-data")) {
            assertFalse(disk.contains(value))
        }

        val restored = TaskOutbox(file)
        restored.enqueue(result, channels)
        val retried = mutableListOf<String>()
        val remaining = restored.flush(99) { retried += it.key; true }
        assertEquals(listOf(pending.first().key), retried)
        assertEquals(DeliveryChannel.NOTIFY, remaining.single().channel)
        assertTrue(restored.flush(100) { retried += it.key; true }.isEmpty())
        assertEquals(pending.map { it.key }, retried)
        restored.enqueue(result, channels)
        assertTrue(restored.flush(101) { error("Already delivered") }.isEmpty())
    }

    @Test fun silentCancelledAndRunningProduceNoDeliveryAndInactiveRequestsNeverMatch() = runTest {
        val outbox = TaskOutbox(file)
        outbox.enqueue(result, emptySet())
        for (state in listOf(AgentTaskStatus.RUNNING, AgentTaskStatus.CANCELLED, AgentTaskStatus.QUEUED)) {
            outbox.enqueue(result.copy(status = state), DeliveryChannel.entries.toSet())
        }
        assertFalse(file.exists())
        val request = result.copy(status = AgentTaskStatus.WAITING_APPROVAL, approvalId = "op")
        val alert = setOf(DeliveryChannel.REQUIRE_ATTENTION)
        outbox.enqueue(request, alert, 50)
        val pending = outbox.flush(40) { error("Not due") }.single()
        assertEquals(request.deliveryFor(DeliveryChannel.REQUIRE_ATTENTION, 50), pending)
        assertEquals(pending.key, request.deliveryFor(DeliveryChannel.REQUIRE_ATTENTION).key)
        assertTrue(pending.matches(request))
        assertFalse(pending.matches(request.copy(runId = "other")))
        assertFalse(pending.matches(request.copy(conversationId = "other")))
        assertFalse(pending.matches(request.copy(approvalId = "different")))
        val next = request.copy(status = AgentTaskStatus.WAITING_INPUT, approvalId = null, input = InputRequest("op", "Continue?"))
        assertFalse(pending.matches(next))
        outbox.enqueue(next, alert)
        val accepted = mutableListOf<String>()
        outbox.flush(50) { accepted += it.key; false }
        assertEquals(2, accepted.distinct().size)
        outbox.forget(request.id)
        assertTrue(TaskOutbox(file).flush(51) { error("Forgotten") }.isEmpty())
    }

    @Test fun concurrentFlushesAndReentrantEnqueuePreserveNewItems() = runTest {
        val outbox = TaskOutbox(file)
        val channels = setOf(DeliveryChannel.NOTIFY)
        outbox.enqueue(result, channels)
        val start = CompletableDeferred<Unit>()
        val unblock = CompletableDeferred<Unit>()
        val calls = mutableListOf<String>()
        val first = async {
            outbox.flush {
                calls += it.runId
                outbox.enqueue(result.copy(runId = "next"), channels)
                start.complete(Unit)
                unblock.await()
                true
            }
        }
        start.await()
        val second = async { outbox.flush { calls += it.runId; true } }
        unblock.complete(Unit)
        assertEquals("next", first.await().single().runId)
        assertTrue(second.await().isEmpty())
        assertEquals(listOf("run", "next"), calls)
    }

    @Test fun cancelledDeliveryRetriesWithTheSameKeyAndCorruptionFailsClosed() = runTest {
        val outbox = TaskOutbox(file)
        outbox.enqueue(result, setOf(DeliveryChannel.NOTIFY))
        val keys = mutableListOf<String>()
        val error = runCatching {
            outbox.flush { keys += it.key; throw CancellationException("stopped") }
        }.exceptionOrNull()
        assertTrue(error is CancellationException)
        TaskOutbox(file).flush { keys += it.key; true }
        assertEquals(2, keys.size)
        assertEquals(keys.first(), keys.last())
        file.writeText("corrupt")
        val invalid = TaskOutbox(file)
        assertTrue(runCatching { invalid.enqueue(result, setOf(DeliveryChannel.NOTIFY)) }.isFailure)
        assertEquals("corrupt", file.readText())
    }

    @Test fun movingQuietHoursReschedulesPendingAlertsAndInlineRepliesStaySilent() = runTest {
        val outbox = TaskOutbox(file)
        val channels = setOf(DeliveryChannel.NOTIFY)
        outbox.enqueue(result.copy(inlinePending = true), channels)
        outbox.enqueue(result.copy(reportedInline = true), channels)
        assertFalse(file.exists())
        outbox.enqueue(result, channels, 60)
        val original = outbox.flush(5) { error("not due") }.single()
        outbox.rescheduleAlerts(120)
        val delayed = TaskOutbox(file).flush(75) { error("still quiet") }.single()
        assertEquals(120L, delayed.notBeforeMs)
        assertEquals(original.key, delayed.key)
        outbox.rescheduleAlerts(0)
        val sent = mutableListOf<String>()
        assertTrue(outbox.flush(75) { sent += it.key; true }.isEmpty())
        assertEquals(listOf(original.key), sent)
    }

    @Test fun quietHoursChangedDuringAnotherDeliveryApplyBeforeTheNextAlert() = runTest {
        val outbox = TaskOutbox(file)
        outbox.enqueue(result, setOf(DeliveryChannel.INBOX, DeliveryChannel.NOTIFY))
        val sent = mutableListOf<DeliveryChannel>()
        val remaining = outbox.flush(10) { item ->
            sent += item.channel
            if (item.channel == DeliveryChannel.INBOX) outbox.rescheduleAlerts(100)
            true
        }
        assertEquals(listOf(DeliveryChannel.INBOX), sent)
        assertEquals(100L, remaining.single().notBeforeMs)
        TaskOutbox(file).flush(100) { sent += it.channel; true }
        assertEquals(listOf(DeliveryChannel.INBOX, DeliveryChannel.NOTIFY), sent)
    }

    @Test fun cancellationAfterAnAcceptedPostLeavesOnlyUnsentChannelsOnDisk() = runTest {
        val outbox = TaskOutbox(file)
        outbox.enqueue(result, setOf(DeliveryChannel.INBOX, DeliveryChannel.NOTIFY))
        val sent = mutableListOf<DeliveryChannel>()
        launch {
            outbox.flush {
                sent += it.channel
                currentCoroutineContext().cancel()
                true
            }
        }.join()
        assertEquals(listOf(DeliveryChannel.INBOX), sent)
        TaskOutbox(file).flush { sent += it.channel; true }
        assertEquals(listOf(DeliveryChannel.INBOX, DeliveryChannel.NOTIFY), sent)
    }

    @Test fun classifiedFlushSeparatesBusyTransientRevokedAndPermanentFailures() = runTest {
        val outbox = TaskOutbox(file)
        val tBusy = result.copy(id = "busy", runId = "r-busy")
        val tTransient = result.copy(id = "transient", runId = "r-tr")
        val tRevoked = result.copy(id = "revoked", runId = "r-rev")
        val tPermanent = result.copy(id = "perm", runId = "r-perm")
        outbox.enqueue(tBusy, setOf(DeliveryChannel.NOTIFY))
        outbox.enqueue(tTransient, setOf(DeliveryChannel.NOTIFY))
        outbox.enqueue(tRevoked, setOf(DeliveryChannel.NOTIFY))
        outbox.enqueue(tPermanent, setOf(DeliveryChannel.NOTIFY))

        val seenKeys = mutableMapOf<String, String>()
        val afterFirst = outbox.flushClassified(nowMs = 1_000, maxAttempts = 2, retryDelayMillis = 100, busyDelayMillis = 20) { item ->
            seenKeys[item.taskId] = item.key
            when (item.taskId) {
                "busy" -> DeliveryOutcome.PARENT_BUSY
                "transient" -> throw IOException("timeout")
                "revoked" -> DeliveryOutcome.AUTHORIZATION_REVOKED
                else -> DeliveryOutcome.PERMANENT_FAILURE
            }
        }
        assertEquals(setOf("busy", "transient"), afterFirst.map { it.taskId }.toSet())
        assertEquals(1_020L, afterFirst.single { it.taskId == "busy" }.notBeforeMs)
        assertEquals(1_100L, afterFirst.single { it.taskId == "transient" }.notBeforeMs)
        val firstFailures = outbox.failures().associateBy { it.taskId }
        assertEquals(DeliveryOutcome.AUTHORIZATION_REVOKED, firstFailures.getValue("revoked").reason)
        assertEquals(DeliveryOutcome.PERMANENT_FAILURE, firstFailures.getValue("perm").reason)
        assertEquals(1, firstFailures.getValue("revoked").attempts)

        // Re-enqueuing terminally failed items must not resurrect them.
        outbox.enqueue(tRevoked, setOf(DeliveryChannel.NOTIFY))
        outbox.enqueue(tPermanent, setOf(DeliveryChannel.NOTIFY))

        // At 1_020 only "busy" is due; succeeding preserves its original idempotency key.
        val afterBusy = outbox.flushClassified(nowMs = 1_020, maxAttempts = 2, retryDelayMillis = 100, busyDelayMillis = 20) { item ->
            assertEquals("busy", item.taskId)
            assertEquals(seenKeys["busy"], item.key)
            DeliveryOutcome.ACCEPTED
        }
        assertEquals(listOf("transient"), afterBusy.map { it.taskId })

        // At 1_100 "transient" hits maxAttempts=2 and moves to inspectable failures.
        val finalPending = outbox.flushClassified(nowMs = 1_100, maxAttempts = 2, retryDelayMillis = 100, busyDelayMillis = 20) {
            DeliveryOutcome.TRANSIENT_FAILURE
        }
        assertTrue(finalPending.isEmpty())
        val finalTransient = outbox.failures().single { it.taskId == "transient" }
        assertEquals(DeliveryOutcome.TRANSIENT_FAILURE, finalTransient.reason)
        assertEquals(2, finalTransient.attempts)

        // Restart preserves failure records; forget removes them cleanly.
        val restored = TaskOutbox(file)
        assertEquals(3, restored.failures().size)
        restored.forget("revoked")
        assertEquals(2, restored.failures().size)
    }
}
