package dev.ai.elements.demo

import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.TextPart
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.model.ToolState
import dev.ai.elements.harness.ModelBinding
import dev.ai.elements.harness.runHeadless
import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.harness.runtime.TaskAttempt
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ParallelGoalTest {
    @get:Rule val directory = TemporaryFolder()
    private val id = UUID.randomUUID().toString()
    private val parent = AgentTask(id, "chat", "first", "agent", ParallelSpec("alpha", "beta", "sum").goal, 1)
    private fun open() = ParallelGoal(directory.root, id)

    @Test fun malformedAssignmentOrIncompleteToolCannotBeEvidence() {
        assertTrue(runCatching { ParallelSpec.parse("alpha\nbeta") }.isFailure)
        assertTrue(runCatching { ParallelSpec("a\nb", "c", "d") }.isFailure)
        assertTrue(runCatching { ParallelSpec(" ", "c", "d") }.isFailure)
        val call = ToolPart("call", "calculate", ToolState.OUTPUT_AVAILABLE, output = "17")
        fun result(tool: ToolPart) = parent.copy(status = AgentTaskStatus.COMPLETED, messages = listOf(
            Message("response", Role.ASSISTANT, listOf(tool, TextPart("text", "17"))),
        )).parallelResult()
        assertEquals("17", result(call))
        assertNull(result(call.copy(preliminary = true)))
        assertNull(result(call.copy(name = "save")))
        assertNull(result(call.copy(state = ToolState.OUTPUT_ERROR)))
    }

    @Test fun failedBranchDoesNotDiscardSiblingAndHistoryClearsWithTask() = runBlocking<Unit> {
        val calls = ConcurrentLinkedQueue<String>()
        fun model(fail: Boolean) = ModelBinding { tools, _, _ ->
            assertEquals(listOf("calculate"), tools.map { it.name })
            ChatBackend { history -> flow {
                val text = history.single().text
                calls.add(text.substringBefore('\n'))
                if (text == "beta" && fail) error("fixture failure")
                if (text.startsWith("sum")) {
                    assertTrue(text.contains("alpha-result") && text.contains("beta-result"))
                }
                emit(ChatEvent.TextDelta("t", text.substringBefore('\n') + "-result"))
                emit(ChatEvent.Finish)
            } }
        }
        assertTrue(runCatching { runHeadless(open().backend(parent, { true }) { model(true) }, "start") }.isFailure)
        val restored = open()
        restored.load()
        val old = restored.children.value!!.single { it.agent == "a" }.runId
        assertEquals(2, calls.size)
        assertTrue(runCatching { runHeadless(restored.backend(parent, { true }) { model(false) }, "start") }.isFailure)
        assertEquals(2, calls.size)
        val retry = parent.copy(runId = "next", attempts = listOf(
            TaskAttempt("first", AgentTaskStatus.FAILED, 1),
            TaskAttempt("next", AgentTaskStatus.RUNNING, 2, restartedFrom = "first"),
        ))
        val result = runHeadless(restored.backend(retry, { true }) { model(false) }, "resume")
        assertEquals("sum-result", result.text)
        assertEquals(old, restored.children.value!!.single { it.agent == "a" }.runId)
        assertEquals(listOf("alpha", "beta", "beta", "sum"), calls.sorted())
        restored.clear()
        val empty = open()
        empty.load()
        assertTrue(empty.children.value!!.isEmpty())
    }

    @Test fun cancellationStopsBothWorkersBeforeJoin() = runBlocking<Unit> {
        val holder = open()
        val started = CompletableDeferred<Unit>()
        val count = java.util.concurrent.atomic.AtomicInteger()
        val work = launch {
            runHeadless(holder.backend(parent, { true }) {
                ModelBinding { _, _, _ -> ChatBackend { flow {
                    if (count.incrementAndGet() == 2) started.complete(Unit)
                    awaitCancellation()
                } } }
            }, "start")
        }
        withTimeout(10_000) { started.await() }
        work.cancelAndJoin()
        val after = open()
        after.load()
        assertEquals(setOf("a", "b"), after.children.value!!.map { it.agent }.toSet())
        assertTrue(after.children.value!!.all { it.status == AgentTaskStatus.INTERRUPTED })
    }
}
