package dev.ai.elements.harness.runtime

import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.chat.InputRequest
import dev.ai.elements.core.chat.ToolDecision
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.TextPart
import dev.ai.elements.core.model.ToolKind
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.model.ToolState
import java.io.IOException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FileTaskStoreTest {
    @get:Rule val tmp = TemporaryFolder()
    private val queued = AgentTask(
        "task", "parent", "run", "local", "review", 1,
        messages = listOf(Message("u", Role.USER, listOf(TextPart("t", "review")))),
    )

    @Test
    fun roundTripIncludesNestedCardsAndLeavesNoLiveWaitHandles() = runTest {
        val file = tmp.root.resolve("history/tasks.json")
        val store = FileTaskStore(file)
        assertTrue(store.load().isEmpty())
        val child = Message("inner", Role.ASSISTANT, listOf(TextPart("text", "result")))
        val tool = ToolPart(
            "id", "delegate_task", ToolState.OUTPUT_AVAILABLE, "{}", "summary",
            subagent = child, kind = ToolKind.Delegation("reader", "review"),
        )
        val completed = queued.copy(
            status = AgentTaskStatus.COMPLETED, unread = true,
            messages = queued.messages + Message("a", Role.ASSISTANT, listOf(tool)),
        )
        val waiting = queued.copy(
            id = "waiting", runId = "run-2", status = AgentTaskStatus.WAITING_INPUT,
            input = InputRequest("question", "Proceed?"), followUps = listOf("and this"),
        )
        store.save(listOf(completed, waiting))
        val reopened = FileTaskStore(file)
        assertEquals(listOf(completed, waiting.copy(input = null)), reopened.load())
        assertFalse(file.readText().contains("Proceed?"))
        reopened.save(listOf(completed))
        assertEquals(listOf(completed), store.load())
        assertEquals(listOf("tasks.json"), file.parentFile!!.list()!!.filterNot { it.endsWith(".lock") })
    }

    @Test
    fun restartReconcilesOnlyQueuedWorkAndPersistsReadReceipts() = runTest {
        val file = tmp.newFolder().resolve("tasks.json")
        FileTaskStore(file).save(listOf(
            queued,
            queued.copy(id = "active", runId = "a", status = AgentTaskStatus.RUNNING),
            queued.copy(id = "waiting", runId = "w", status = AgentTaskStatus.WAITING_APPROVAL, approvalId = "call"),
        ))
        val calls = mutableListOf<String>()
        val runtime = TaskRuntime(this, FileTaskStore(file)) { task, _ ->
            calls += task.id
            ChatBackend { flowOf(ChatEvent.TextDelta("out", "done")) }
        }
        runtime.restore()
        val settled = runtime.tasks.first { tasks -> tasks.none { it.isActive } }
        assertEquals(listOf("task"), calls)
        assertTrue(settled.drop(1).all { it.status == AgentTaskStatus.INTERRUPTED && it.approvalId == null })
        assertFalse(runtime.decide("waiting", "w", "call", ToolDecision(true)))
        assertTrue(runtime.markRead("task", "run"))
        val restarted = TaskRuntime(this, FileTaskStore(file)) { _, _ -> error("stale action") }
        restarted.restore()
        assertEquals(runtime.tasks.value, restarted.tasks.value)
        assertFalse(restarted.tasks.value.first().unread)
        assertNull(restarted.storageError.value)
    }

    @Test
    fun invalidOrTruncatedSnapshotCannotBecomeAnEmptyQueue() = runTest {
        val file = tmp.newFile()
        val store = FileTaskStore(file)
        store.save(listOf(queued))
        val valid = file.readText()
        for (invalid in listOf(valid.dropLast(1), valid.replace("\"task\"", "\"\""), valid.dropLast(1) + "," + valid.drop(1))) {
            file.writeText(invalid)
            val runtime = TaskRuntime(this, store) { _, _ -> error("corrupt queue ran") }
            assertTrue(runCatching { runtime.submit("A", "local", "new") }.isFailure)
            assertEquals(invalid, file.readText())
            assertTrue(runtime.tasks.value.isEmpty())
        }
    }

    @Test
    fun legacyTaskWithoutAuditFieldsRemainsReadableAndAppendsANewAttempt() = runTest {
        val file = tmp.newFile()
        file.writeText("""[{"id":"old","conversationId":"a","runId":"one","agent":"agent","goal":"first","createdAt":1,"status":"COMPLETED"}]""")
        val runtime = TaskRuntime(this, FileTaskStore(file)) { _, _ ->
            ChatBackend { flowOf(ChatEvent.TextDelta("t", "done")) }
        }
        runtime.restore()
        assertTrue(runtime.followUp("old", "one", "another"))
        runtime.tasks.first { tasks -> tasks.single().status == AgentTaskStatus.COMPLETED }
        val task = FileTaskStore(file).load().single()
        assertEquals("one", task.attempts.first().runId)
        assertEquals(2, task.attempts.size)
        assertEquals(task.runId, task.attempts.last().runId)
        assertFalse(task.restartable)
    }

    @Test
    fun invalidReplacementPreservesLastGoodHistory() = runTest {
        val file = tmp.newFile()
        val store = FileTaskStore(file)
        store.save(listOf(queued))
        assertTrue(runCatching { store.save(listOf(queued, queued)) }.isFailure)
        assertTrue(runCatching { store.save(listOf(queued.copy(messages = emptyList()))) }.isFailure)
        assertTrue(runCatching { store.save(listOf(queued.copy(historyStart = 9))) }.isFailure)
        val invalid = queued.copy(attempts = listOf(TaskAttempt("foreign", AgentTaskStatus.QUEUED, 1)))
        assertTrue(runCatching { store.save(listOf(invalid)) }.isFailure)
        assertEquals(listOf(queued), store.load())
    }

    @Test
    fun failedAtomicRenameLeavesDestinationAndCleansPendingFile() = runTest {
        val directory = tmp.newFolder()
        val destination = directory.resolve("tasks.json")
        assertTrue(destination.mkdir())
        val marker = destination.resolve("existing")
        marker.writeText("original")
        val error = runCatching { FileTaskStore(destination).save(listOf(queued)) }.exceptionOrNull()
        assertTrue(error is IOException)
        assertEquals("original", marker.readText())
        assertEquals(listOf("tasks.json"), directory.list()!!.filterNot { it.endsWith(".lock") })
        assertTrue(runCatching { FileTaskStore(destination).load() }.isFailure)
    }
}
