package dev.ai.elements.harness.runtime

import dev.ai.elements.core.agent.AgentTool
import dev.ai.elements.core.agent.StaticCapability
import dev.ai.elements.core.agent.collectTools
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.chat.InputRequest
import dev.ai.elements.core.chat.InputResponse
import dev.ai.elements.core.chat.ToolDecision
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.TextPart
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.harness.AgentHarness
import dev.ai.elements.harness.HistoryWindow
import dev.ai.elements.harness.ModelBinding
import dev.ai.elements.harness.withHistoryWindow
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TaskRecoveryTest {
    private class Store(var saved: List<AgentTask> = emptyList()) : TaskStore {
        override suspend fun load() = saved
        override suspend fun save(tasks: List<AgentTask>) { saved = tasks }
    }

    private fun TaskRuntime.only() = tasks.value.single()

    @Test
    fun onlyAnUneditedApprovedReadWithMatchingFinalOutputReopensRecovery() = runTest {
        suspend fun exercise(mode: String): Boolean {
            val store = Store()
            val reads = setOf("read")
            val runtime = TaskRuntime(this, store, policy = {
                TaskPolicy(allowLocalRestart = true, readOnlyTools = reads,
                    allowedTools = when (mode) {
                        "mixed" -> reads + "write"
                        "unspecified" -> null
                        else -> reads
                    })
            }) { _, approver ->
                ChatBackend {
                    flow {
                        emit(ChatEvent.ToolInputAvailable("r", "read", "{}"))
                        emit(ChatEvent.ToolApprovalRequest("r"))
                        assertTrue(approver.approve("r"))
                        assertFalse(store.saved.single().restartable)
                        if (mode != "no-approval-event") emit(ChatEvent.ToolApproved("r"))
                        if (mode == "error") emit(ChatEvent.ToolError("r", "read failed"))
                        if (mode == "changed") emit(ChatEvent.ToolInputAvailable("r", "read", """{"q":1}"""))
                        if (mode == "overlap") {
                            emit(ChatEvent.ToolInputAvailable("s", "read", "{}"))
                            emit(ChatEvent.ToolApprovalRequest("s"))
                            assertTrue(approver.approve("s"))
                        }
                        if (mode != "missing") emit(ChatEvent.ToolOutput(
                            if (mode == "unrelated") "s" else "r", if (mode == "empty") "" else "receipt",
                            preliminary = mode == "partial",
                        ))
                        throw IOException("interrupted after approval")
                    }
                }
            }
            val id = runtime.submit("chat", "worker", "read")
            runCurrent()
            val run = runtime.only().runId
            assertTrue(runtime.decide(id, run, "r", ToolDecision(true,
                editedInput = if (mode == "edited") JsonObject(emptyMap()) else null)))
            runCurrent()
            if (mode == "overlap") {
                assertTrue(runtime.decide(id, run, "s", ToolDecision(true)))
                runCurrent()
            }
            assertEquals(AgentTaskStatus.FAILED, runtime.only().status)
            return store.saved.single().restartable
        }
        assertTrue(exercise("valid"))
        for (mode in listOf("mixed", "unspecified", "edited", "missing", "partial", "empty", "error",
            "unrelated", "changed", "no-approval-event", "overlap")) assertFalse(mode, exercise(mode))
    }

    @Test
    fun repeatedAdmissionFailuresPreserveTheFirstQueuedInstructionExactlyOnce() = runTest {
        val store = Store()
        val prompts = mutableListOf<List<String>>()
        var enabled = true
        fun runtime() = TaskRuntime(this, store, policy = { check(enabled); TaskPolicy() }) { _, _ ->
            ChatBackend { messages ->
                prompts += messages.map { it.text }
                flowOf(ChatEvent.TextDelta("t", "ok"))
            }
        }
        val initial = runtime()
        val id = initial.submit("owner", "agent", "initial")
        val run = initial.only().runId
        initial.followUp(id, run, "next")
        initial.followUp(id, run, "last")
        enabled = false
        runCurrent()
        assertEquals(listOf("next", "last"), initial.only().followUps)
        val restored = runtime()
        restored.restore()
        assertTrue(restored.resumeFollowUps(id, restored.only().runId))
        assertEquals(listOf("next", "last"), restored.only().followUps)
        enabled = true
        assertTrue(restored.resumeFollowUps(id, restored.only().runId))
        runCurrent()
        assertEquals(listOf("initial", "ok", "next", "ok", "last"), prompts.last())
        assertEquals(3, prompts.size)
    }

    @Test
    fun approvalExpiringDuringSlowCommitCannotLeaveAPhantomGrant() = runTest {
        val store = object : TaskStore {
            var saved = emptyList<AgentTask>()
            override suspend fun load() = saved
            override suspend fun save(tasks: List<AgentTask>) {
                if (tasks.single().attempts.last().decisions.lastOrNull()?.outcome == "APPROVED") delay(200)
                saved = tasks
            }
        }
        val runtime = TaskRuntime(this, store) { _, approver ->
            ChatBackend { flow {
                val allowed = withTimeoutOrNull(50) { approver.approve("save") }
                check(allowed == null)
                emit(ChatEvent.TextDelta("t", "expired"))
            } }
        }
        val id = runtime.submit("owner", "agent", "verify")
        runCurrent()
        assertFalse(runtime.decide(id, runtime.only().runId, "save", ToolDecision(true)))
        runCurrent()
        assertEquals("EXPIRED", store.saved.single().attempts.single().decisions.single().outcome)
        assertEquals("expired", runtime.only().messages.last().text)
    }

    @Test
    fun retryOfAnExistingOccurrenceFlushesItsPreviouslyFailedAdmission() = runTest {
        val store = object : TaskStore {
            var fail = true
            override suspend fun load() = emptyList<AgentTask>()
            override suspend fun save(tasks: List<AgentTask>) {
                if (fail && tasks.single().status == AgentTaskStatus.RUNNING) throw IOException("disk busy")
            }
        }
        var calls = 0
        val runtime = TaskRuntime(this, store) { _, _ ->
            calls++
            ChatBackend { flowOf(ChatEvent.TextDelta("t", "done")) }
        }
        val id = runtime.submitOnce("a", "worker", "check", "first")
        assertEquals(AgentTaskStatus.QUEUED, runtime.only().status)
        store.fail = false
        assertEquals(id, runtime.submitOnce("a", "worker", "check", "first"))
        runCurrent()
        assertEquals(AgentTaskStatus.COMPLETED, runtime.only().status)
        assertEquals(1, calls)
    }

    @Test
    fun priorCostsCannotOverflowIntoMoreBudget() {
        val history = List(2) { index ->
            TaskAttempt("past-$index", AgentTaskStatus.FAILED, 0, 0, Long.MAX_VALUE, tokens = Long.MAX_VALUE)
        }
        val queued = AgentTask("id", "chat", "new", "agent", "prompt", 1, attempts = history)
        val time = runCatching { TaskPolicy(maxTaskMillis = 1000).remaining(queued) }.exceptionOrNull()
        val tokens = runCatching { TaskPolicy(maxTaskTokens = 1000).remaining(queued) }.exceptionOrNull()
        assertEquals(RunFailure.TIMEOUT, (time as RunLimit).reason)
        assertEquals(RunFailure.TOKEN_LIMIT, (tokens as RunLimit).reason)
    }

    @Test
    fun historyWindowStartsAfterIsolationAndDoesNotResetTaskUsage() = runTest {
        val store = Store()
        val first = TaskRuntime(this, store) { _, _ ->
            ChatBackend { flowOf(ChatEvent.TextDelta("partial", "unverified"), ChatEvent.Error("failed")) }
        }
        val id = first.submit("owner", "agent", "do not repeat")
        val original = first.only().runId
        for (prompt in listOf("verify", "next", "final")) assertTrue(first.followUp(id, original, prompt))
        runCurrent()
        val received = mutableListOf<List<String>>()
        val model = ModelBinding { _, _, _ -> ChatBackend { messages ->
            received += messages.map { it.text }
            flowOf(ChatEvent.Usage(1, 1), ChatEvent.TextDelta("t", "answer"))
        } }
        val harness = AgentHarness(model.withHistoryWindow(HistoryWindow(3)))
        val restored = TaskRuntime(this, store, policy = { TaskPolicy(maxTaskTokens = 6) }) { _, approver ->
            harness.backend(approver)
        }
        restored.restore()
        assertTrue(restored.resumeFollowUps(id, original))
        runCurrent()
        assertEquals(listOf(
            listOf("verify"), listOf("verify", "answer", "next"), listOf("verify", "answer", "final"),
        ), received)
        val task = restored.only()
        assertEquals(AgentTaskStatus.COMPLETED, task.status)
        assertEquals(listOf("do not repeat", "unverified", "verify", "answer", "next", "answer", "final", "answer"),
            store.saved.single().messages.map { it.text })
        assertTrue(restored.followUp(id, task.runId, "out of budget"))
        runCurrent()
        assertEquals("TOKEN_LIMIT", restored.only().attempts.last().failure)
        assertEquals(3, received.size)
    }

    @Test
    fun queuedFollowUpsSurviveFailureAndRestartWithoutReplayingFailedPrompt() = runTest {
        val store = Store()
        val first = TaskRuntime(this, store) { _, _ -> ChatBackend { flowOf(ChatEvent.Error("failed")) } }
        val id = first.submit("A", "worker", "uncertain change")
        val original = first.only().runId
        assertTrue(first.followUp(id, original, "check status"))
        assertTrue(first.followUp(id, original, "report"))
        runCurrent()
        assertEquals(listOf("check status", "report"), first.only().followUps)
        val histories = mutableListOf<List<String>>()
        val restored = TaskRuntime(this, store) { _, _ ->
            ChatBackend { messages ->
                histories += messages.map { it.text }
                flowOf(ChatEvent.TextDelta("t", "ok"))
            }
        }
        restored.restore()
        runCurrent()
        assertTrue(histories.isEmpty())
        assertFalse(restored.restart(id, original))
        assertTrue(restored.resumeFollowUps(id, original))
        assertFalse(restored.resumeFollowUps(id, original))
        runCurrent()
        assertEquals(listOf(listOf("check status"), listOf("check status", "ok", "report")), histories)
        val task = restored.only()
        assertEquals(3, task.attempts.size)
        assertEquals("BACKEND", task.attempts.first().failure)
        assertEquals(3, task.attempts.map { it.runId }.distinct().size)
        assertTrue(task.attempts.all { it.startedAt != null && it.finishedAt != null })
        assertEquals("uncertain change", task.messages.first().text)
    }

    @Test
    fun restartReusesExactSafeReadAndRebuildsApprovalWithFreshArgumentsAndNoPriorDecision() = runTest {
        var reads = 0
        val store = Store()
        val lookup = object : AgentTool {
            override val name = "lookup"
            override val description = "lookup"
            override val parameters = JsonObject(emptyMap())
            override suspend fun execute(arguments: JsonObject): String {
                reads++
                return "result"
            }
        }
        fun runtime(storage: Store, version: Int) = TaskRuntime(
            this, storage, policy = { TaskPolicy(allowLocalRestart = true, readOnlyTools = setOf("lookup")) },
        ) { _, approver ->
            ChatBackend { history ->
                assertEquals("review order", history.single().text)
                flow {
                    val caps = selectedCapabilities(setOf("lookup"), mapOf("lookup" to {
                        StaticCapability(tools = listOf(lookup))
                    }))
                    emit(ChatEvent.ToolInputAvailable("read", "lookup", "{}"))
                    val value = collectTools(caps).single().execute(JsonObject(emptyMap()))
                    emit(ChatEvent.ToolOutput("read", value))
                    emit(ChatEvent.ToolInputAvailable("write", "change", "{\"version\":$version}"))
                    emit(ChatEvent.ToolApprovalRequest("write"))
                    if (approver.approve("write")) {
                        emit(ChatEvent.ToolApproved("write"))
                        throw IOException("private backend error")
                    }
                    emit(ChatEvent.TextDelta("t", "denied"))
                }
            }
        }
        val first = runtime(store, 1)
        val id = first.submit("A", "worker", "review order")
        val runId = first.only().runId
        first.followUp(id, runId, "preserve me")
        runCurrent()
        assertEquals(AgentTaskStatus.WAITING_APPROVAL, first.only().status)
        val snapshot = Store(store.saved)
        first.cancel(id, runId)
        val restarted = runtime(snapshot, 2)
        restarted.restore()
        assertEquals(AgentTaskStatus.INTERRUPTED, restarted.only().status)
        assertEquals(listOf("preserve me"), restarted.only().followUps)
        val revoked = TaskRuntime(this, Store(snapshot.saved), policy = { error("grant removed") }) { _, _ ->
            error("an obsolete assignment must never be restarted")
        }
        revoked.restore()
        assertFalse(revoked.restart(id, runId))
        assertEquals(listOf("preserve me"), revoked.only().followUps)
        assertEquals(runId, revoked.only().runId)
        assertTrue(restarted.restart(id, runId))
        runCurrent()
        val current = restarted.only()
        assertNotEquals(runId, current.runId)
        assertEquals(runId, current.attempts.last().restartedFrom)
        assertEquals(1, reads)
        assertEquals("{\"version\":2}", current.messages.last().parts.filterIsInstance<ToolPart>().last().input)
        assertFalse(restarted.decide(id, runId, "write", ToolDecision(true)))
        assertTrue(restarted.decide(id, current.runId, "write", ToolDecision(true, reason = "sensitive")))
        runCurrent()
        assertFalse(restarted.restart(id, current.runId))
        val attempts = restarted.only().attempts
        assertEquals("APPROVED", attempts.last().decisions.single().outcome)
        assertFalse(attempts.toString().contains("sensitive"))
        assertFalse(attempts.toString().contains("private backend error"))
        assertEquals(2, attempts.size)
    }

    @Test fun interruptedModelContinuationCannotReplayAPreviouslyDispatchedWrite() = runTest {
        val store = Store()
        var mutations = 0
        val tool = object : AgentTool {
            override val name = "commit"
            override val description = name
            override val parameters = JsonObject(emptyMap())
            override suspend fun execute(arguments: JsonObject): String {
                assertFalse(store.saved.single().restartable)
                mutations++
                return "confirmed"
            }
        }
        fun owner() = TaskRuntime(this, store, policy = { TaskPolicy(allowLocalRestart = true) }) { _, _ ->
            ChatBackend { flow {
                val caps = selectedCapabilities(setOf("write"), mapOf("write" to { StaticCapability(tools = listOf(tool)) }))
                emit(ChatEvent.ToolInputAvailable("call", tool.name, "{}", category = dev.ai.elements.core.model.ToolCategory.EDIT))
                val output = collectTools(caps).single().execute(JsonObject(emptyMap()))
                emit(ChatEvent.ToolOutput("call", output))
                emit(ChatEvent.TextDelta("t", "partial"))
                throw dev.ai.elements.core.chat.ChatBackendException.incompleteStream()
            } }
        }
        val runtime = owner()
        val id = runtime.submit("room", "worker", "change")
        runCurrent()
        val restored = owner()
        restored.restore()
        val row = restored.tasks.value.single()
        assertEquals(AgentTaskStatus.FAILED, row.status)
        assertTrue(row.attempts.single().streamIncomplete)
        assertFalse(row.restartable)
        assertFalse(reviewBeforeDelivery(row, { true }).mayDeliver)
        assertFalse(restored.restart(id, row.runId))
        assertEquals(1, mutations)
    }

    @Test
    fun unapprovedMutationStillClosesRestartWindowBeforeToolBody() = runTest {
        val store = Store()
        val tool = object : AgentTool {
            override val name = "commit"
            override val description = "commit"
            override val parameters = JsonObject(emptyMap())
            override suspend fun execute(arguments: JsonObject): String {
                assertFalse(store.saved.single().restartable)
                error("unknown outcome")
            }
        }
        val runtime = TaskRuntime(this, store, policy = { TaskPolicy(allowLocalRestart = true) }) { _, _ ->
            ChatBackend { flow {
                val caps = selectedCapabilities(setOf("write"), mapOf("write" to { StaticCapability(tools = listOf(tool)) }))
                val response = collectTools(caps).single().execute(JsonObject(emptyMap()))
                emit(ChatEvent.TextDelta("t", response))
            } }
        }
        val id = runtime.submit("A", "agent", "change")
        runCurrent()
        assertEquals("unknown outcome", runtime.only().error)
        assertFalse(runtime.restart(id, runtime.only().runId))
    }

    @Test
    fun cumulativeBudgetsIncludeEarlierTurnsAfterReload() = runTest {
        val store = Store()
        var calls = 0
        fun runtime() = TaskRuntime(this, store, policy = { TaskPolicy(maxTokens = 10, maxTaskTokens = 10) }) { _, _ ->
            ChatBackend {
                calls++
                flowOf(ChatEvent.Usage(3, 2), ChatEvent.TextDelta("t", "ok"))
            }
        }
        val first = runtime()
        val id = first.submit("A", "agent", "one")
        runCurrent()
        val reopened = runtime()
        reopened.restore()
        assertTrue(reopened.followUp(id, reopened.only().runId, "two"))
        runCurrent()
        assertTrue(reopened.followUp(id, reopened.only().runId, "three"))
        runCurrent()
        assertEquals(2, calls)
        assertEquals("TOKEN_LIMIT", reopened.only().attempts.last().failure)
        assertEquals(10L, reopened.only().attempts.sumOf { it.tokens })
        val attempt = TaskAttempt("past", AgentTaskStatus.COMPLETED, 1, 1, 101, toolCalls = 2)
        val future = reopened.only().copy(attempts = listOf(attempt))
        assertEquals(0, TaskPolicy(maxTaskToolCalls = 2).remaining(future).maxToolCalls)
        val exhausted = runCatching { TaskPolicy(maxTaskMillis = 100).remaining(future) }.exceptionOrNull()
        assertEquals(RunFailure.TIMEOUT, (exhausted as RunLimit).reason)
    }

    @Test
    fun remoteCancellationRequiresConfirmationAndDoesNotHoldAdmissionLock() = runTest {
        var result: Boolean? = false
        val received = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val runtime = TaskRuntime(this, Store(), canReconnect = { true }, cancelRemote = {
            when (result) {
                null -> throw IOException("uncertain")
                true -> { received.complete(Unit); release.await(); true }
                false -> false
            }
        }) { _, _ ->
            ChatBackend { flow { emit(ChatEvent.Metadata(buildJsonObject { put("id", "remote") })); awaitCancellation() } }
        }
        val id = runtime.submit("A", "remote", "once")
        runCurrent()
        val run = runtime.only().runId
        assertFalse(runtime.cancel(id, run))
        result = null
        assertTrue(runCatching { runtime.cancel(id, run) }.exceptionOrNull() is IOException)
        assertTrue(runtime.only().isActive)
        result = true
        val stopping = async { runtime.cancel(id, run) }
        received.await()
        assertFalse(runtime.cancel(id, run))
        assertTrue(runtime.followUp(id, run, "another"))
        release.complete(Unit)
        assertTrue(stopping.await())
        assertEquals(AgentTaskStatus.CANCELLED, runtime.only().status)
    }

    @Test
    fun managedRemoteStopsLocallyOnlyBeforeConsentOrSubmission() = runTest {
        var sent = 0
        var endpointAvailable = true
        val receipt = CompletableDeferred<Unit>()
        val runtime = TaskRuntime(
            this, Store(), maxConcurrent = 1,
            policy = { TaskPolicy(confirmRemoteCancel = true) },
            canReconnect = { endpointAvailable },
            cancelRemote = { true },
        ) { _, approver ->
            ChatBackend { flow {
                if (approver.input(InputRequest("send", "Send?")) is InputResponse.Accept) sent++
                receipt.await()
                emit(ChatEvent.Metadata(buildJsonObject { put("id", "remote") }))
                awaitCancellation()
            } }
        }
        val before = runtime.submit("A", "remote", "before consent")
        val queued = runtime.submit("B", "remote", "still queued")
        runCurrent()
        assertTrue(runtime.cancel(queued, runtime.tasks.value.last().runId))
        assertTrue(runtime.cancel(before, runtime.tasks.value.first().runId))
        runCurrent()
        assertEquals(0, sent)
        val id = runtime.submit("C", "remote", "send")
        val runId = runtime.tasks.value.last().runId
        runCurrent()
        assertTrue(runtime.answer(id, runId, "send", InputResponse.Accept()))
        runCurrent()
        assertEquals(1, sent)
        assertFalse(runtime.cancel(id, runId))
        endpointAvailable = false
        receipt.complete(Unit)
        runCurrent()
        assertFalse(runtime.cancel(id, runId))
        assertTrue(runtime.tasks.value.last().isActive)
        endpointAvailable = true
        assertTrue(runtime.cancel(id, runId))
        assertEquals(AgentTaskStatus.CANCELLED, runtime.tasks.value.last().status)
    }

    @Test
    fun remoteStopFencesApprovalsUntilTheServerAnswers() = runTest {
        val ack = CompletableDeferred<Boolean>()
        val runtime = TaskRuntime(this, Store(), canReconnect = { true }, cancelRemote = { ack.await() }) { _, approver ->
            ChatBackend { flow {
                emit(ChatEvent.Metadata(buildJsonObject { put("id", "remote") }))
                if (approver.approve("tool")) error("unexpected permission")
                emit(ChatEvent.TextDelta("t", "declined"))
            } }
        }
        val id = runtime.submit("owner", "remote", "send")
        val run = runtime.only().runId
        runCurrent()
        val stop = async { runtime.cancel(id, run) }
        runCurrent()
        assertFalse(runtime.decide(id, run, "tool", ToolDecision(true)))
        ack.complete(false)
        assertFalse(stop.await())
        assertTrue(runtime.decide(id, run, "tool", ToolDecision(false)))
        runCurrent()
        assertEquals(AgentTaskStatus.COMPLETED, runtime.only().status)
        assertEquals("DENIED", runtime.only().attempts.single().decisions.single().outcome)
    }

    @Test
    fun cancellationConfirmedAfterTerminalPollErrorReconcilesTheSameRun() = runTest {
        val poll = CompletableDeferred<Unit>()
        val ack = CompletableDeferred<Unit>()
        val runtime = TaskRuntime(this, Store(), canReconnect = { true }, cancelRemote = { ack.await(); true }) { _, _ ->
            ChatBackend { flow {
                emit(ChatEvent.Metadata(buildJsonObject { put("id", "remote") }))
                poll.await()
                emit(ChatEvent.Error("Remote task cancelled"))
            } }
        }
        val id = runtime.submit("A", "remote", "one")
        val runId = runtime.only().runId
        runCurrent()
        val stop = async { runtime.cancel(id, runId) }
        runCurrent()
        poll.complete(Unit)
        runCurrent()
        assertEquals(AgentTaskStatus.FAILED, runtime.only().status)
        ack.complete(Unit)
        assertTrue(stop.await())
        assertEquals(AgentTaskStatus.CANCELLED, runtime.only().status)
        assertNull(runtime.only().error)
    }

    @Test
    fun remoteCancelReceiptCannotCancelItsSuccessor() = runTest {
        val oldReply = CompletableDeferred<Unit>()
        val ack = CompletableDeferred<Unit>()
        val runtime = TaskRuntime(this, Store(), canReconnect = { true }, cancelRemote = { ack.await(); true }) { _, _ ->
            ChatBackend { flow {
                emit(ChatEvent.Metadata(buildJsonObject { put("id", "remote") }))
                oldReply.await()
                emit(ChatEvent.TextDelta("t", "reply"))
            } }
        }
        val id = runtime.submit("A", "remote", "one")
        val old = runtime.only().runId
        runCurrent()
        val stopping = async { runtime.cancel(id, old) }
        runCurrent()
        oldReply.complete(Unit)
        runCurrent()
        assertTrue(runtime.followUp(id, old, "next"))
        runCurrent()
        ack.complete(Unit)
        assertFalse(stopping.await())
        assertNotEquals(old, runtime.only().runId)
        assertEquals(AgentTaskStatus.COMPLETED, runtime.only().status)
    }

    @Test
    fun abandonedInlineAwaitBecomesOneUnreadResultAfterRestart() = runTest {
        val task = AgentTask("id", "parent", "run", "agent", "job", 0, AgentTaskStatus.COMPLETED,
            messages = listOf(Message("m", Role.ASSISTANT, listOf(TextPart("t", "done")))), inlinePending = true)
        val store = Store(listOf(task))
        val runtime = TaskRuntime(this, store) { _, _ -> error("replay") }
        runtime.restore()
        assertTrue(runtime.only().unread)
        assertFalse(runtime.only().inlinePending)
        assertNull(runtime.only().approvalId)
        assertTrue(runtime.markRead(task.id, task.runId))
        val next = TaskRuntime(this, store) { _, _ -> error("replay") }
        next.restore()
        assertFalse(next.only().unread)
    }
}
