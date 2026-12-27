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
