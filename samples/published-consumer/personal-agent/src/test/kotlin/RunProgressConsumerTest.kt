package dev.ai.elements.samples.personalagent

import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.ChatBackendException
import dev.ai.elements.harness.ProviderErrorKind
import dev.ai.elements.harness.runtime.readFailureKind
import dev.ai.elements.harness.runtime.readRetryAfterMillis
import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.chat.ToolDecision
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.harness.runtime.FileTaskStore
import dev.ai.elements.harness.runtime.gatedTaskPolicy
import dev.ai.elements.harness.runtime.queuedRetryParent
import dev.ai.elements.harness.runtime.ReadOnlyTaskRunner
import dev.ai.elements.harness.runtime.ReadRecoveryResult
import dev.ai.elements.harness.runtime.ReadRecoverySignal
import dev.ai.elements.harness.runtime.TaskPolicy
import dev.ai.elements.harness.ModelBinding
import dev.ai.elements.harness.runtime.TaskWakeups
import dev.ai.elements.harness.runtime.TaskRuntime
import dev.ai.elements.harness.runtime.TaskRouter
import dev.ai.elements.core.model.DataPart
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.TextPart
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import dev.ai.elements.harness.runtime.runProgress
import dev.ai.elements.harness.runtime.runSnapshot
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RunProgressConsumerTest {
    @get:Rule val directory = TemporaryFolder()

    @Test fun recoveredRetryKeepsItsExecutionIdAndRejectsTheOldWake() = runBlocking<Unit> {
        val file = directory.root.resolve("pending-retry.json")
        var calls = 0
        fun runner(hold: Boolean) = ReadOnlyTaskRunner(
            this, FileTaskStore(file),
            policy = gatedTaskPolicy({ TaskPolicy(allowLocalRestart = true, allowedTools = emptySet()) }) {
                if (hold && it.attempts.size > 1) "network" else null
            },
            signal = { ReadRecoverySignal.TRANSIENT_FAILURE },
            maxRetries = 1,
        ) { _, _ ->
            ChatBackend { flow {
                if (++calls == 1) throw ChatBackendException("fixture unavailable", 503, null)
                emit(ChatEvent.TextDelta("answer", "ready"))
            } }
        }
        val before = runner(true)
        val id = before.runtime.submit("chat", "reader", "check status")
        val first = before.runtime.tasks.value.single().runId
        assertEquals(AgentTaskStatus.FAILED, before.runtime.await(id, first)?.status)
        assertTrue(before.runtime.restart(id, first))
        val saved = FileTaskStore(file).load().single()
        assertEquals(first, saved.queuedRetryParent()?.runId)
        val after = runner(false)
        assertEquals(ReadRecoveryResult.STALE, after.recover(id, first))
        assertEquals(1, calls)
        assertEquals(ReadRecoveryResult.COMPLETED, after.recover(id, saved.runId))
        assertEquals(2, calls)
        assertEquals(saved.runId, FileTaskStore(file).load().single().runId)
    }

    @Test fun anExternalGateCanReopenAnUnstartedQueue() = runBlocking<Unit> {
        val file = directory.root.resolve("deferred.json")
        var connected = false
        var calls = 0
        fun owner() = TaskRuntime(this, FileTaskStore(file), policy = gatedTaskPolicy({ TaskPolicy() }) {
            if (connected) null else "connection"
        }) { _, _ -> ChatBackend { flow {
            calls++
            emit(ChatEvent.TextDelta("t", "done"))
        } } }
        val before = owner()
        val id = before.submit("chat", "local", "summarize")
        val run = before.tasks.value.single().runId
        assertEquals(0, calls)
        val after = owner()
        after.restore()
        assertEquals(listOf("connection"), after.queueStatus().single().waitingForResources)
        connected = true
        after.restore()
        assertEquals(AgentTaskStatus.COMPLETED, after.await(id, run)?.status)
        assertEquals(1, calls)
    }

    @Test fun confirmedTransportFailureRetriesAndRetainsBothAttempts() = runBlocking<Unit> {
        val file = directory.root.resolve("reads.json")
        var calls = 0
        val runner = ReadOnlyTaskRunner(this, FileTaskStore(file), policy = {
            TaskPolicy(allowLocalRestart = true, allowedTools = emptySet(), maxTaskMillis = 30_000)
        }, signal = { ReadRecoverySignal.TRANSIENT_FAILURE }, maxRetries = 1, initialDelayMillis = 5) { _, _ ->
            ChatBackend { flow {
                if (++calls == 1) throw ChatBackendException("fixture outage", 503, 10L)
                emit(ChatEvent.TextDelta("result", "ready"))
            } }
        }
        val id = runner.runtime.submit("chat", "reader", "status")
        val first = runner.runtime.tasks.value.single().runId
        assertEquals(ReadRecoveryResult.COMPLETED, runner.recover(id, first))
        val saved = FileTaskStore(file).load().single()
        assertEquals(listOf(AgentTaskStatus.FAILED, AgentTaskStatus.COMPLETED), saved.attempts.map { it.status })
        assertEquals(ProviderErrorKind.UPSTREAM, saved.attempts.first().readFailureKind)
        assertEquals(10L, saved.attempts.first().readRetryAfterMillis)
        assertFalse(file.readText().contains("fixture outage"))
        assertEquals(first, saved.attempts.last().restartedFrom)
        assertEquals(ReadRecoveryResult.STALE, runner.recover(id, first))
        assertEquals(2, calls)
    }

    @Test fun contextAndPromptSurviveOneAdmission() = runBlocking<Unit> {
        val file = directory.root.resolve("context.json")
        val runtime = TaskRuntime(this, FileTaskStore(file)) { _, _ ->
            ChatBackend { history ->
                check(history.single().parts.filterIsInstance<DataPart>().single().name == DataPart.MODEL_CONTEXT)
                flowOf(ChatEvent.TextDelta("r", "ok"))
            }
        }
        val part = DataPart("ref", DataPart.MODEL_CONTEXT, kotlinx.serialization.json.buildJsonObject {
            put("value", kotlinx.serialization.json.JsonPrimitive("chosen"))
        })
        val id = runtime.submitWithContext("home", "helper", "summarize", listOf(part))
        val task = withTimeout(5000) { runtime.tasks.first { it.singleOrNull()?.status == AgentTaskStatus.COMPLETED }.single() }
        assertEquals(id, task.id)
        assertEquals("summarize", task.goal)
        assertEquals(part, FileTaskStore(file).load().single().messages.first().parts.last())
    }

    @Test fun oneRunTransitionsFromReadOnlyProgressToReopenableHistory() = runBlocking<Unit> {
        val file = directory.root.resolve("tasks.json")
        var requests = 0
        val runtime = TaskRuntime(this, FileTaskStore(file)) { _, approver ->
            ChatBackend { flow {
                requests++
                emit(ChatEvent.ToolInputAvailable("call", "save", "{}"))
                emit(ChatEvent.ToolApprovalRequest("call"))
                if (approver.approve("call")) error("unexpected write")
                emit(ChatEvent.ToolDenied("call"))
                emit(ChatEvent.TextDelta("result", "unchanged"))
            } }
        }
        val id = runtime.submit("home", "helper", "save")
        val pending = withTimeout(5000) {
            runtime.tasks.first { it.single().status == AgentTaskStatus.WAITING_APPROVAL }.single()
        }
        val run = pending.runId
        val progress = requireNotNull(pending.runProgress(run))
        assertEquals("save", progress.messages.single().parts.filterIsInstance<ToolPart>().single().name)
        assertNull(progress.approvalId)
        assertNull(pending.runSnapshot(run))
        val router = TaskRouter(runtime)
        val updates = router.humanFeedback("home") { it.agent == "helper" }
        assertEquals(AgentTaskStatus.WAITING_APPROVAL, updates.first().single().status)
        val wake = TaskWakeups(directory.root.resolve("briefs.json"), { runtime.tasks.value }, { it.id == id }) { _, _ ->
            ModelBinding { tools, _, _ ->
                assertTrue(tools.isEmpty())
                ChatBackend { flowOf(ChatEvent.TextDelta("a", "Review the request")) }
            }
        }
        assertTrue(wake.runNext(1) { true })
        assertEquals(run, wake.reports().single().runId)
        assertFalse(wake.runNext(2) { true })
        assertTrue(runtime.decide(id, run, "call", ToolDecision(false, "private reason")))
        val end = withTimeout(5000) { requireNotNull(runtime.await(id, run)) }
        assertTrue(wake.reports().isEmpty())
        assertEquals("unchanged", end.runProgress(run)!!.messages.single().text)
        assertEquals(end.runSnapshot(run), FileTaskStore(file).load().single().runProgress(run))
        assertEquals("DENIED", updates.first().single().lastDecision)
        val original = Message("q", Role.USER, listOf(TextPart("p", "progress?")))
        val parent = ChatBackend { history ->
            val summary = history.single().parts.filterIsInstance<DataPart>().single().data.toString()
            assertTrue("DENIED" in summary && run in summary)
            assertTrue("private reason" !in summary && "unchanged" !in summary)
            flowOf(ChatEvent.Finish)
        }
        router.withHumanFeedback("home", parent) { it.id == id }.stream(listOf(original)).toList()
        assertEquals(1, original.parts.size)
        assertEquals(1, requests)
    }
}
