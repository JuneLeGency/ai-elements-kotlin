package dev.ai.elements.harness.runtime

import dev.ai.elements.core.agent.AgentTool
import dev.ai.elements.core.agent.StaticCapability
import dev.ai.elements.core.agent.collectTools
import kotlinx.serialization.json.JsonObject
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.chat.ToolDecision
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.TextPart
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

// A real second JVM owns the OS lock until terminated. No Android or Gradle worker classpath required.
object DeliveryLockOwner {
    @JvmStatic fun main(args: Array<String>) {
        java.io.RandomAccessFile(args.single(), "rw").use {
            it.channel.lock()
            println("locked")
            System.out.flush()
            System.`in`.read()
        }
    }
}

class TaskReliabilityTest {
    @get:Rule val temp = TemporaryFolder()
    private val queue get() = temp.root.resolve("outbox.json")
    private val effects get() = temp.root.resolve("effects.json")
    private val task = AgentTask("task", "chat", "run", "agent", "private goal", 1L,
        AgentTaskStatus.COMPLETED, messages = listOf(Message("a", Role.ASSISTANT, listOf(TextPart("t", "private")))))
    private fun ledger() = EffectJournal(effects)

    @Test fun dueChecksSurviveCancellationAndOnlyOneHumanReadPerRevision() = runBlocking<Unit> {
        ledger().perform("report", "task", "run", { true }) { EffectStatus.UNKNOWN }
        assertEquals(0L, ledger().nextCheckAt())
        val interrupted = runCatching {
            ledger().checkDue(100, 30, 2, 1, { true }) { throw kotlinx.coroutines.CancellationException() }
        }
        assertTrue(interrupted.exceptionOrNull() is kotlinx.coroutines.CancellationException)
        assertEquals(130L, ledger().checkDue(129, 30, 2, 1, { true }) { error("too early") })
        assertNull(ledger().checkDue(130, 30, 2, 1, { true }) { throw IOException() })
        val ticket = ledger().pending().single()
        assertTrue(ticket.needsReview)
        assertEquals(2, ticket.checks)
        var calls = 0
        ledger().checkDue(999, 30, 5, 1, { true }) { calls++; EffectStatus.APPLIED }
        ledger().reconcile(ticket, { true }) { calls++; EffectStatus.APPLIED }
        ledger().reviewOnce(ticket, { false }) { calls++; EffectStatus.APPLIED }
        assertEquals(0, calls)
        val again = ledger().reviewOnce(ticket, { true }) { calls++; EffectStatus.UNKNOWN }
        ledger().reviewOnce(ticket, { true }) { calls++; EffectStatus.APPLIED }
        assertEquals(1, calls)
        assertEquals(3, again.checks)
        assertEquals(EffectStatus.NOT_APPLIED, ledger().reviewOnce(again, { true }) { EffectStatus.NOT_APPLIED }.status)
        assertTrue(ledger().pending().isEmpty())
    }

    @Test fun compactionKeepsPendingAndPreventsReplayAfterDeletingPrivateMetadata() = runBlocking<Unit> {
        val applied = ledger().perform("private-id", "private-task", "private-run", { true }) { EffectStatus.APPLIED }
        ledger().perform("other", "task", "run", { true }) { EffectStatus.UNKNOWN }
        assertEquals(0, ledger().compact(requireNotNull(applied.settledAtMs)) { true })
        assertEquals(0, ledger().compact(Long.MAX_VALUE) { false })
        assertEquals(1, ledger().compact(Long.MAX_VALUE) { true })
        assertFalse(effects.readText().contains("private"))
        assertFalse(effects.readText().contains(applied.key))
        var sends = 0
        assertTrue(runCatching {
            ledger().perform("private-id", "new", "new", { true }) { sends++; EffectStatus.APPLIED }
        }.isFailure)
        assertEquals(0, sends)
        assertEquals("other", ledger().pending().single().operationId)
    }

    @Test fun busyFirstRowDoesNotStarveTheNextAndPolicyErrorsFailClosed() = runBlocking<Unit> {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val busy = async {
            ledger().perform("busy", "one", "run", { true }) {
                started.complete(Unit)
                release.await()
                EffectStatus.APPLIED
            }
        }
        withTimeout(5000) { started.await() }
        try {
            ledger().perform("second", "two", "run", { true }) { EffectStatus.UNKNOWN }
            ledger().perform("third", "three", "run", { true }) { EffectStatus.UNKNOWN }
            var calls = 0
            ledger().checkDue(1, 10, 2, 1, { error("grant unavailable") }) { calls++; EffectStatus.APPLIED }
            val rows = ledger().pending().associateBy { it.operationId }
            assertTrue(rows.getValue("second").needsReview)
            assertFalse(rows.getValue("third").needsReview)
            assertEquals(0, calls)
        } finally { release.complete(Unit) }
        assertEquals(EffectStatus.APPLIED, busy.await().status)
    }

    @Test fun boundedChecksFenceConcurrentAndRevokedWorkers() = runBlocking<Unit> {
        for (op in listOf("a", "b", "c")) ledger().perform(op, op, "run", { true }) { EffectStatus.UNKNOWN }
        var reads = 0
        val ready = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val owner = async {
            ledger().checkDue(1, 10, 2, 1, { true }) {
                reads++
                ready.complete(Unit)
                release.await()
                EffectStatus.UNKNOWN
            }
        }
        withTimeout(5000) { ready.await() }
        try {
            ledger().checkDue(11, 10, 2, 3, { it.taskId != "b" }) {
                reads++
                assertEquals("c", it.taskId)
                EffectStatus.APPLIED
            }
        } finally { release.complete(Unit) }
        assertEquals(11L, owner.await())
        assertEquals(2, reads)
        assertTrue(ledger().pending().single { it.taskId == "b" }.needsReview)
        assertEquals(1, ledger().pending().single { it.taskId == "a" }.checks)
    }

    @Test fun exitingOwnerReleasesFlushWithoutBlockingNewEnqueues() = runBlocking<Unit> {
        val box = TaskOutbox(queue)
        box.enqueue(task, setOf(DeliveryChannel.CHAT))
        val classpath = listOf(DeliveryLockOwner::class.java, Unit::class.java)
            .joinToString(java.io.File.pathSeparator) { java.io.File(requireNotNull(it.protectionDomain?.codeSource).location.toURI()).path }
        val process = ProcessBuilder(
            java.io.File(System.getProperty("java.home"), "bin/java").path, "-cp", classpath,
            DeliveryLockOwner::class.java.name, temp.root.resolve(".outbox.json.delivery.lock").path,
        ).redirectErrorStream(true).start()
        try {
            assertEquals("locked", process.inputStream.bufferedReader().readLine())
            val sent = mutableListOf<String>()
            val takeover = async { box.flush { sent += it.taskId; true } }
            kotlinx.coroutines.delay(150)
            assertFalse(takeover.isCompleted)
            withTimeout(5000) { box.enqueue(task.copy(id = "other"), setOf(DeliveryChannel.CHAT)) }
            assertTrue(sent.isEmpty())
            process.destroyForcibly()
            assertTrue(withTimeout(5000) { takeover.await() }.isEmpty())
            assertEquals(setOf("task", "other"), sent.toSet())
            assertEquals(2, sent.size)
        } finally {
            process.destroyForcibly().waitFor()
        }
    }

    @Test fun localReceiptRequiresTheOriginalDeliveryAndLiveGrantAtCommit() = runBlocking<Unit> {
        val box = TaskOutbox(queue)
        box.enqueue(task, setOf(DeliveryChannel.CHAT))
        lateinit var original: TaskDelivery
        box.flushClassified(maxAttempts = 1) {
            original = it
            DeliveryOutcome.TRANSIENT_FAILURE
        }
        val failure = box.failures().single()
        for (other in listOf(original.copy(conversationId = "another-room"), original.copy(runId = "other"),
            original.copy(attachmentId = "file"), original.copy(channel = DeliveryChannel.NOTIFY))) {
            assertFalse(box.confirmLocalDelivery(failure, other, { true }) { error("mismatch") })
        }
        assertFalse(box.confirmLocalDelivery(failure.copy(attempts = 9), original, { true }) { error("stale") })
        assertFalse(box.confirmLocalDelivery(failure, original, { false }) { error("revoked") })
        assertFalse(box.confirmLocalDelivery(failure, original, { true }) { false })
        var allowed = true
        assertFalse(box.confirmLocalDelivery(failure, original, { allowed }) { allowed = false; true })
        assertEquals(failure, box.failures().single())
        assertTrue(TaskOutbox(queue).confirmLocalDelivery(failure, original, { true }) { it == original })
        assertFalse(box.confirmLocalDelivery(failure, original, { true }) { error("already closed") })
        box.enqueue(task, setOf(DeliveryChannel.CHAT))
        assertTrue(box.flushClassified { error("duplicate") }.isEmpty())
    }

    @Test fun localProofCannotClearPermanentOrAuthorizationFailures() = runBlocking<Unit> {
        for (reason in listOf(DeliveryOutcome.PERMANENT_FAILURE, DeliveryOutcome.AUTHORIZATION_REVOKED)) {
            val box = TaskOutbox(queue)
            box.enqueue(task, setOf(DeliveryChannel.CHAT))
            lateinit var item: TaskDelivery
            box.flushClassified { item = it; reason }
            assertFalse(box.confirmLocalDelivery(box.failures().single(), item, { true }) { error("unsafe") })
            assertEquals(reason, box.failures().single().reason)
            box.forget(task.id)
        }
    }

    @Test fun lateReceiptOnlyClosesTheMatchingAuthorizedFailure() = runBlocking<Unit> {
        val box = TaskOutbox(queue)
        box.enqueue(task, setOf(DeliveryChannel.CHAT))
        box.flushClassified(maxAttempts = 1) { item ->
            item.deliverReconciled(ledger(), { true }, { EffectStatus.UNKNOWN }, { error("unexpected") })
        }
        val failure = box.failures().single()
        val row = ledger().pending().single()
        val at = requireNotNull(row.recordedAtMs)
        assertTrue(ledger().overdue(100, at + 99).isEmpty())
        assertEquals(row.key, ledger().overdue(100, at + 100).single().key)
        assertEquals(row.key, ledger().overdue(Long.MAX_VALUE, at - 1).single().key)
        assertFalse(box.confirmLateDelivery(failure, ledger()) { true })
        ledger().reconcile(row, { true }) { EffectStatus.APPLIED }
        assertTrue(ledger().overdue(0).isEmpty())
        assertFalse(box.confirmLateDelivery(failure, ledger()) { false })
        assertFalse(box.confirmLateDelivery(failure.copy(runId = "another"), ledger()) { true })
        assertTrue(TaskOutbox(queue).confirmLateDelivery(failure, ledger()) { true })
        assertFalse(box.confirmLateDelivery(failure, ledger()) { true })
        box.enqueue(task, setOf(DeliveryChannel.CHAT))
        assertTrue(box.flush { error("duplicate") }.isEmpty())
        assertTrue(box.failures().isEmpty())
    }

    @Test fun legacyUnknownIntentIsNeverSilentlyExpired() = runBlocking<Unit> {
        effects.writeText("""{"op":{"operationId":"op","taskId":"task","runId":"run","key":"123","status":"UNKNOWN"}}""")
        assertEquals("op", ledger().overdue(Long.MAX_VALUE).single().operationId)
    }

    @Test fun classifiedCancellationConsumesItsAttemptAndCannotResetBackoff() = runBlocking<Unit> {
        TaskOutbox(queue).enqueue(task, setOf(DeliveryChannel.CHAT))
        var calls = 0
        suspend fun stop(at: Long) {
            val error = runCatching {
                TaskOutbox(queue).flushClassified(at, maxAttempts = 2, retryDelayMillis = 10) {
                    calls++
                    throw kotlinx.coroutines.CancellationException("delivery interrupted")
                }
            }.exceptionOrNull()
            assertTrue(error is kotlinx.coroutines.CancellationException)
        }
        stop(100)
        val deferred = TaskOutbox(queue).flushClassified(109, maxAttempts = 2) {
            fail("bypassed backoff")
            DeliveryOutcome.ACCEPTED
        }
        assertEquals(110L, deferred.single().notBeforeMs)
        stop(110)
        val failure = TaskOutbox(queue).failures().single()
        assertEquals(DeliveryOutcome.TRANSIENT_FAILURE, failure.reason)
        assertEquals(2, failure.attempts)
        assertTrue(TaskOutbox(queue).flushClassified(1000) { error("exhausted") }.isEmpty())
        assertEquals(2, calls)
    }

    @Test fun forgettingAnInFlightItemCannotAcknowledgeItsReplacement() = runBlocking<Unit> {
        val owner = TaskOutbox(queue)
        owner.enqueue(task, setOf(DeliveryChannel.CHAT))
        val replacement = TaskOutbox(queue)
        val pending = owner.flushClassified(1) {
            replacement.forget(task.id)
            replacement.enqueue(task, setOf(DeliveryChannel.CHAT))
            DeliveryOutcome.ACCEPTED
        }
        assertEquals(task.id, pending.single().taskId)
        assertTrue(replacement.flushClassified(2) { DeliveryOutcome.ACCEPTED }.isEmpty())
    }

    @Test fun loweringTheBudgetCannotGrantAnotherAttempt() = runBlocking<Unit> {
        val box = TaskOutbox(queue)
        box.enqueue(task, setOf(DeliveryChannel.CHAT))
        box.flushClassified(100, maxAttempts = 3, retryDelayMillis = 10) { DeliveryOutcome.TRANSIENT_FAILURE }
        TaskOutbox(queue).flushClassified(110, maxAttempts = 1) {
            fail("budget was already spent")
            DeliveryOutcome.ACCEPTED
        }
        assertEquals(1, box.failures().single().attempts)
    }

    @Test fun legacyBooleanFlushDoesNotAcknowledgeAReplacementOrLeaveAClaim() = runBlocking<Unit> {
        val owner = TaskOutbox(queue)
        owner.enqueue(task, setOf(DeliveryChannel.CHAT))
        val replacement = TaskOutbox(queue)
        val pending = owner.flush(1) {
            replacement.forget(task.id)
            replacement.enqueue(task, setOf(DeliveryChannel.CHAT))
            true
        }
        assertEquals(task.id, pending.single().taskId)
        assertFalse(queue.readText().contains("active"))
        assertTrue(replacement.flush(2) { true }.isEmpty())
    }

    @Test fun quietHourChangesCannotEraseRetryDeadlines() = runBlocking<Unit> {
        val box = TaskOutbox(queue)
        box.enqueue(task, setOf(DeliveryChannel.NOTIFY))
        box.flushClassified(100, retryDelayMillis = 20) { DeliveryOutcome.TRANSIENT_FAILURE }
        box.rescheduleAlerts(500)
        box.rescheduleAlerts(0)
        val pending = TaskOutbox(queue).flushClassified(119) {
            fail("quiet hours bypassed backoff")
            DeliveryOutcome.ACCEPTED
        }
        assertEquals(120L, pending.single().notBeforeMs)
        assertTrue(box.flushClassified(120) { DeliveryOutcome.ACCEPTED }.isEmpty())
    }

    @Test fun lostAcknowledgementIsLookedUpWithoutPublishingAgain() = runBlocking<Unit> {
        val a = TaskOutbox(queue)
        val b = TaskOutbox(queue)
        a.enqueue(task, setOf(DeliveryChannel.CHAT))
        var key = ""
        val left = b.flushClassified(1, retryDelayMillis = 10) { item ->
            item.deliverReconciled(ledger(), { true }, { receipt ->
                key = receipt.key
                throw IOException("lost after commit")
            }, { error("too early") })
        }
        assertEquals(11L, left.single().notBeforeMs)
        assertEquals(key, ledger().pending().single().key)
        assertFalse(effects.readText().contains("private"))
        var lookups = 0
        assertTrue(a.flushClassified(11) { item ->
            item.deliverReconciled(ledger(), { true }, { error("duplicate") }) {
                lookups++
                assertEquals(key, it.key)
                EffectStatus.APPLIED
            }
        }.isEmpty())
        assertEquals(1, lookups)
        assertTrue(ledger().pending().isEmpty())
        b.enqueue(task, setOf(DeliveryChannel.CHAT))
        assertTrue(b.flush { error("resurrected receipt") }.isEmpty())
    }

    @Test fun competingDispatchAndEarlyReconciliationCannotReplaceOwner() = runBlocking<Unit> {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val sending = async {
            ledger().perform("intent", "task", "one", { true }) {
                started.complete(Unit)
                release.await()
                EffectStatus.APPLIED
            }
        }
        withTimeout(5000) { started.await() }
        try {
            var premature = 0
            ledger().checkDue(1, 10, 1, 1, { true }) { premature++; EffectStatus.NOT_APPLIED }
            assertEquals(0, premature)
            assertEquals(0, ledger().pending().single().checks)
            val duplicate = ledger().perform("intent", "task", "two", { true }) { error("duplicate send") }
            assertEquals("one", duplicate.runId)
            assertEquals(EffectStatus.UNKNOWN, ledger().reconcile(duplicate, { true }) { error("still active") }.status)
            assertTrue(runCatching {
                ledger().perform("intent", "other", "three", { true }) { EffectStatus.APPLIED }
            }.isFailure)
        } finally { release.complete(Unit) }
        assertEquals(EffectStatus.APPLIED, sending.await().status)
        assertEquals(EffectStatus.APPLIED,
            ledger().perform("intent", "task", "two", { true }) { error("already done") }.status)
    }

    @Test fun revokedAfterDispatchRemainsUncertainAndRejectionNeverTriggersResend() = runBlocking<Unit> {
        var grant = true
        assertTrue(runCatching {
            ledger().perform("reservation", "task", "first", { grant }) {
                grant = false
                EffectStatus.APPLIED
            }
        }.isFailure)
        val receipt = ledger().pending().single()
        assertTrue(runCatching { ledger().reconcile(receipt, { grant }) { error("revoked") } }.isFailure)
        grant = true
        assertEquals(EffectStatus.NOT_APPLIED, ledger().reconcile(receipt, { grant }) { EffectStatus.NOT_APPLIED }.status)
        assertEquals(EffectStatus.NOT_APPLIED,
            ledger().perform("reservation", "task", "next", { grant }) { error("must not retry") }.status)
    }

    @Test fun parallelOutboxHandlesKeepAllRowsAndOnlyPublishOnce() = runBlocking<Unit> {
        val handles = List(8) { TaskOutbox(queue) }
        handles.mapIndexed { i, box ->
            async { box.enqueue(task.copy(id = "t$i"), setOf(DeliveryChannel.CHAT)) }
        }.forEach { it.await() }
        val seen = java.util.concurrent.ConcurrentLinkedQueue<String>()
        handles.map { box -> async { box.flush { seen += it.key; true } } }.forEach { it.await() }
        assertEquals(8, seen.size)
        assertEquals(8, seen.toSet().size)
    }

    @Test fun authorizationIsCheckedBeforeApprovingAndEvenWithoutFinishEvent() = runBlocking<Unit> {
        var allowed = true
        var acted = false
        val policy = guardedTaskPolicy(gatedTaskPolicy({ TaskPolicy() }) { null }) { allowed }
        val tasks = TaskRuntime(this, FileTaskStore(temp.root.resolve("tasks")), policy = policy) { work, approver ->
            ChatBackend { flow {
                if (work.goal == "approve") {
                    emit(ChatEvent.ToolInputAvailable("write", "save", "{}"))
                    emit(ChatEvent.ToolApprovalRequest("write"))
                    if (approver.approve("write")) acted = true
                } else {
                    emit(ChatEvent.TextDelta("t", "result"))
                    allowed = false
                }
            } }
        }
        val id = tasks.submit("chat", "agent", "approve")
        val paused = withTimeout(5000) { tasks.tasks.first { it.single().needsAttention }.single() }
        allowed = false
        assertFalse(tasks.decide(id, paused.runId, "write", ToolDecision(true)))
        val failed = requireNotNull(tasks.await(id, paused.runId))
        assertEquals(AgentTaskStatus.FAILED, failed.status)
        assertTrue(failed.attempts.last().decisions.isEmpty())
        assertFalse(acted)
        allowed = true
        val next = tasks.submit("chat", "agent", "finish")
        val run = tasks.tasks.value.single { it.id == next }.runId
        assertEquals(AgentTaskStatus.FAILED, tasks.await(next, run)?.status)
    }

    @Test fun revokedDuringToolCheckpointCannotEnterTheToolBody() = runBlocking<Unit> {
        var valid = true
        var effects = 0
        val store = object : TaskStore {
            override suspend fun load() = emptyList<AgentTask>()
            override suspend fun save(tasks: List<AgentTask>) {
                val task = tasks.single()
                if (task.isActive && task.attempts.last().toolCalls > 0) valid = false
            }
        }
        val tool = object : AgentTool {
            override val name = "write"
            override val description = "test"
            override val parameters = JsonObject(emptyMap())
            override suspend fun execute(arguments: JsonObject): String {
                effects++
                return "sent"
            }
        }
        val runtime = TaskRuntime(this, store, policy = guardedTaskPolicy({ TaskPolicy() }) { valid }) { _, _ ->
            ChatBackend { flow {
                val selected = selectedCapabilities(setOf("tools"), mapOf("tools" to {
                    StaticCapability(tools = listOf(tool))
                }))
                val text = collectTools(selected).single().execute(JsonObject(emptyMap()))
                emit(ChatEvent.TextDelta("text", text))
            } }
        }
        val id = runtime.submit("chat", "agent", "write")
        val done = requireNotNull(runtime.await(id, runtime.tasks.value.single().runId))
        assertEquals(0, effects)
        assertEquals(AgentTaskStatus.FAILED, done.status)
        assertEquals("TOOL_NOT_ALLOWED", done.attempts.single().failure)
    }

    @Test fun grantRotationDuringApprovalCommitExpiresDecision() = runBlocking<Unit> {
        var granted = true
        var touched = false
        val store = object : TaskStore {
            override suspend fun load() = emptyList<AgentTask>()
            override suspend fun save(tasks: List<AgentTask>) {
                if (tasks.single().attempts.last().decisions.any { it.outcome == "APPROVED" }) granted = false
            }
        }
        val runtime = TaskRuntime(this, store, policy = guardedTaskPolicy({ TaskPolicy() }) { granted }) { _, approver ->
            ChatBackend { flow {
                emit(ChatEvent.ToolInputAvailable("call", "write", "{}"))
                emit(ChatEvent.ToolApprovalRequest("call"))
                if (approver.approve("call")) touched = true
            } }
        }
        val id = runtime.submit("chat", "agent", "ask")
        val run = withTimeout(5000) { runtime.tasks.first { it.single().needsAttention }.single().runId }
        assertFalse(runtime.decide(id, run, "call", ToolDecision(true)))
        val end = requireNotNull(runtime.await(id, run))
        assertEquals("EXPIRED", end.attempts.last().decisions.single().outcome)
        assertFalse(touched)
    }

    @Test fun revokedDeliveryDoesNotInspectEvidenceOrReachReceiver() = runBlocking<Unit> {
        var grant = false
        val denied = reviewBeforeDelivery(task, { grant }, verifyEvidence = { _, _ -> fail("revoked"); false })
        assertFalse(denied.mayDeliver)
        grant = true
        val changed = reviewBeforeDelivery(task, { grant }, verifyEvidence = { _, _ -> grant = false; true })
        assertTrue(DeliveryBlockReason.AUTHORIZATION_CHANGED in changed.reasons)
        val box = TaskOutbox(queue)
        box.enqueue(task, setOf(DeliveryChannel.CHAT))
        box.flushClassified(2) {
            it.deliverReconciled(ledger(), { grant }, { error("publish") }, { error("lookup") })
        }
        assertEquals(DeliveryOutcome.AUTHORIZATION_REVOKED, TaskOutbox(queue).failures().single().reason)
        assertFalse(effects.exists())
    }
}
