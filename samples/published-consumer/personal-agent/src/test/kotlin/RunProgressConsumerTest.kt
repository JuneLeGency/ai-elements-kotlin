package dev.ai.elements.samples.personalagent

import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.chat.ToolDecision
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.harness.runtime.FileTaskStore
import dev.ai.elements.harness.runtime.TaskRuntime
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
        assertTrue(runtime.decide(id, run, "call", ToolDecision(false)))
        val end = withTimeout(5000) { requireNotNull(runtime.await(id, run)) }
        assertEquals("unchanged", end.runProgress(run)!!.messages.single().text)
        assertEquals(end.runSnapshot(run), FileTaskStore(file).load().single().runProgress(run))
        assertEquals(1, requests)
    }
}
