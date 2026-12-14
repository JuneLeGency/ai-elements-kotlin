package dev.ai.elements.harness.runtime

import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.model.FilePart
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.TextPart
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.model.ToolState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class RunSnapshotTest {
    @get:Rule val folder = TemporaryFolder()

    private class Store(var data: List<AgentTask> = emptyList()) : TaskStore {
        override suspend fun load() = data
        override suspend fun save(tasks: List<AgentTask>) { data = tasks }
    }

    @Test fun followUpAndDiskReopenResolveOnlyTheRequestedAttempt() = runTest {
        val file = folder.root.resolve("history.json")
        var calls = 0
        val runtime = TaskRuntime(this, FileTaskStore(file)) { _, _ ->
            ChatBackend { history -> flow {
                val prompt = history.last().text
                calls++
                emit(ChatEvent.ToolInputAvailable("same-id", "lookup", """{"q":"$prompt"}"""))
                emit(ChatEvent.ToolOutput("same-id", "progress", preliminary = true))
                emit(ChatEvent.File("image", "image/png", "data:image/png;base64,AA=="))
                emit(ChatEvent.ToolOutput("same-id", "result $prompt"))
                emit(ChatEvent.Usage(3, 4))
                emit(ChatEvent.TextDelta("answer", "reply $prompt"))
            } }
        }
        val id = runtime.submit("parent", "agent", "first")
        val firstId = runtime.tasks.value.single().runId
        val first = requireNotNull(runtime.await(id, firstId))
        assertTrue(runtime.followUp(id, firstId, "second"))
        val secondId = runtime.tasks.value.single().runId
        requireNotNull(runtime.await(id, secondId))
        val restored = FileTaskStore(file).load().single()
        val old = requireNotNull(restored.runSnapshot(firstId))
        assertEquals(first.runSnapshot(firstId), old)
        assertEquals("first", old.goal)
        assertEquals("reply first", old.messages.single().text)
        assertEquals("result first", old.messages.single().parts.filterIsInstance<ToolPart>().single().output)
        assertEquals("data:image/png;base64,AA==", old.messages.single().parts.filterIsInstance<FilePart>().single().url)
        assertEquals(7, old.messages.single().usage!!.totalTokens)
        assertEquals("second", restored.runSnapshot(secondId)!!.goal)
        assertEquals("reply second", restored.runSnapshot(secondId)!!.messages.single().text)
        assertNull(old.approvalId)
        assertFalse(old.unread)
        assertTrue(old.followUps.isEmpty())
        assertEquals(2, calls)
    }

    @Test fun failedPartialTurnRemainsInspectableAfterRecoveryButCannotBeSearchedOrDelivered() = runTest {
        val store = Store()
        val runtime = TaskRuntime(this, store) { _, _ ->
            ChatBackend { history -> flow {
                if (history.last().text == "first") {
                    emit(ChatEvent.ToolInputAvailable("f", "read", "{}"))
                    emit(ChatEvent.ToolError("f", "unavailable"))
                    emit(ChatEvent.Error("failed"))
                } else emit(ChatEvent.TextDelta("t", "new answer"))
            } }
        }
        val id = runtime.submit("parent", "agent", "first")
        val original = runtime.tasks.value.single().runId
        assertTrue(runtime.followUp(id, original, "try something else"))
        runCurrent()
        assertTrue(runtime.resumeFollowUps(id, original))
        runCurrent()
        val current = store.data.single()
        assertEquals(AgentTaskStatus.COMPLETED, current.status)
        assertEquals(1, current.historyTurns("account").size)
        val old = requireNotNull(current.runSnapshot(original))
        assertEquals(AgentTaskStatus.FAILED, old.status)
        assertEquals("unavailable", old.messages.single().parts.filterIsInstance<ToolPart>().single().errorText)
        assertTrue(current.copy(runId = original).reportSources().isEmpty())
        assertEquals("new answer", current.messages.last().text)
    }

    @Test fun cancellingOrRestoringAnApprovalNeverRevivesIt() = runTest {
        val store = Store()
        val runtime = TaskRuntime(this, store) { _, approver ->
            ChatBackend { flow {
                emit(ChatEvent.ToolInputAvailable("write", "save", "{}"))
                emit(ChatEvent.ToolApprovalRequest("write"))
                approver.approve("write")
                error("must not resume")
            } }
        }
        val id = runtime.submit("parent", "agent", "save")
        runCurrent()
        val waiting = store.data.single()
        assertEquals(AgentTaskStatus.WAITING_APPROVAL, waiting.status)
        assertNull(waiting.runSnapshot(waiting.runId))
        assertTrue(runtime.cancel(id, waiting.runId))
        val recovered = TaskRuntime(this, Store(listOf(waiting))) { _, _ -> error("must not replay") }
        recovered.restore()
        for (task in listOf(store.data.single(), recovered.tasks.value.single())) {
            val view = requireNotNull(task.runSnapshot(waiting.runId))
            assertFalse(view.needsAttention)
            assertNull(view.approvalId)
            assertNull(view.input)
            assertEquals(ToolState.OUTPUT_ERROR, view.messages.single().parts.filterIsInstance<ToolPart>().single().state)
        }
    }

    @Test fun rejectsAmbiguousMissingOrLiveRecordsAndMutableCheckpoints() = runTest {
        val prompt = Message("user", Role.USER, listOf(TextPart("u", "prompt")))
        val reply = Message("reply", Role.ASSISTANT, listOf(TextPart("a", "answer")))
        val done = TaskAttempt("run", AgentTaskStatus.COMPLETED, 1, reportMessageId = reply.id)
        val task = AgentTask("task", "parent", "run", "worker", "goal", 1, done.status,
            messages = listOf(prompt, reply), attempts = listOf(done))
        assertNull(task.runSnapshot("missing"))
        assertNull(task.copy(attempts = emptyList()).runSnapshot("run"))
        assertNull(task.copy(attempts = listOf(done, done.copy(runId = "other"))).runSnapshot("run"))
        assertNull(task.copy(attempts = listOf(done, done.copy(reportMessageId = null))).runSnapshot("run"))
        assertNull(task.copy(messages = task.messages + reply).runSnapshot("run"))
        assertNull(task.copy(messages = listOf(prompt)).runSnapshot("run"))
        assertNull(task.copy(attempts = listOf(done.copy(reportMessageId = prompt.id))).runSnapshot("run"))
        val running = task.copy(status = AgentTaskStatus.RUNNING,
            attempts = listOf(done.copy(status = AgentTaskStatus.RUNNING, startedAt = 1, reportMessageId = null)),
            messages = listOf(prompt, reply.copy(metadata = JsonObject(mapOf("receipt" to kotlinx.serialization.json.JsonPrimitive("remote"))))))
        val recovered = TaskRuntime(this, Store(listOf(running))) { _, _ -> error("no replay") }
        recovered.restore()
        assertNull(recovered.tasks.value.single().runSnapshot("run"))
    }
}
