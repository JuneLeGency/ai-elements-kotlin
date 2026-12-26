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

    @Test fun graphValidationAndPinnedModelGrantsSurviveReopen() {
        val legacy = ParallelSpec("a", "b", "total")
        assertEquals("fork-v1", legacy.route)
        val legacyKey = "owner/parallel:fork-v1"
        assertEquals(legacy.goal, ParallelSpec.parse(legacy.goal, legacyKey).goal)
        assertThrows(IllegalArgumentException::class.java) { ParallelSpec(listOf("a"), "sum") }
        assertThrows(IllegalArgumentException::class.java) { ParallelSpec(List(7) { "x" }, "sum") }
        assertThrows(IllegalArgumentException::class.java) {
            ParallelSpec(listOf("a", "b"), "sum", listOf(BranchOptions(setOf(1)), BranchOptions()))
        }
        val spec = ParallelSpec(listOf("a", "b", "c"), "sum",
            listOf(BranchOptions(), BranchOptions(), BranchOptions(setOf(1, 0), ParallelRole.REVIEWER, true)))
        val route = ParallelRoute("owner", "/spend:scope", "second", "v1")
        val key = route.key(spec)
        assertFalse(key.contains("second"))
        assertNotEquals(key, route.copy(alternateRevision = "rotated").key(spec))
        assertThrows(IllegalArgumentException::class.java) { route.copy(alternate = null).key(spec) }
        val restored = ParallelSpec.parse(spec.goal, key)
        assertEquals(spec.options, restored.options)
        assertEquals(setOf("a", "b"), restored.dependencies["c"])
        assertEquals(setOf("a", "b", "c"), restored.dependencies["join"])
        assertTrue(runCatching { ParallelSpec.parse(legacy.goal, key) }.isFailure)
    }

    @Test fun adviceSeesNoContentAndRejectsUndeclaredOrBlockedRetries() {
        val spec = ParallelSpec(listOf("private branch", "other branch", "check"), "summary",
            listOf(BranchOptions(), BranchOptions(), BranchOptions(setOf(1))))
        val first = parent.copy(agent = "a", status = AgentTaskStatus.COMPLETED,
            messages = listOf(Message("m", Role.ASSISTANT, listOf(TextPart("t", "private answer")))))
        val second = parent.copy(agent = "b", status = AgentTaskStatus.INTERRUPTED)
        val review = ParallelReview(spec, listOf(first, second))
        assertFalse("private" in review.prompt)
        assertEquals(setOf("b"), review.accept("""["b"]"""))
        for (bad in listOf("""["a"]""", """["c"]""", """["join"]""", """["b","b"]""", "[null]", "{}")) {
            assertTrue(runCatching { review.accept(bad) }.isFailure)
        }
    }

    @Test fun sixBranchesShareOnlyDirectInputsAndKeepRoleBindings() = runBlocking<Unit> {
        val spec = ParallelSpec(List(6) { "branch-$it" }, "summary",
            List(6) { i -> if (i == 2) BranchOptions(setOf(0), ParallelRole.ANALYST, true) else BranchOptions() })
        val assignment = parent.copy(agent = "host/parallel:" + spec.route, goal = spec.goal)
        val calls = ConcurrentLinkedQueue<String>()
        val response = runHeadless(open().backend(assignment, { true }) { option ->
            ModelBinding { _, instructions, _ -> ChatBackend { history -> flow {
                val prompt = history.single().text
                val name = prompt.substringBefore('\n')
                calls += name
                if (name == "branch-2") {
                    assertTrue(option.alternate && "analyst" in instructions)
                    assertTrue("result-0" in prompt && "result-1" !in prompt)
                } else assertFalse(option.alternate)
                if (name == "summary") repeat(6) { assertTrue("result-$it" in prompt) }
                emit(ChatEvent.TextDelta("answer", "result-" + name.substringAfter('-')))
                emit(ChatEvent.Finish)
            } } }
        }, "start")
        assertEquals("result-summary", response.text)
        assertEquals(7, calls.size)
        assertEquals("summary", calls.last())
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
