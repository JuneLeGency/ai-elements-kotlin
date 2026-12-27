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

    private val expense = "3 tickets at 86 and 2 nights at 175"
    private val proposed = """{"steps":[{"id":"a","content":"3*86"},{"id":"b","content":"2*175"}]}"""

    @Test fun draftRejectsExtraNumbersDependenciesAndReceiptSubstitution() = runBlocking<Unit> {
        val costs = CostPlan.draft(expense, proposed)
        assertEquals("608", costs.total)
        for (bad in listOf(proposed.replace("86", "87"), proposed.replace("3*", "3/"),
                proposed.replace("2*175", "350"), proposed.replace("\"b\"", "\"b\",\"dependsOn\":[\"a\"]"))) {
            assertTrue(runCatching { CostPlan.draft(expense, bad) }.isFailure)
        }
        val split = """{"steps":[{"id":"a","content":"3"},{"id":"b","content":"86"},{"id":"c","content":"2*175"}]}"""
        assertTrue(runCatching { CostPlan.draft("3 × 86，2 × 175", split) }.isFailure)
        assertTrue(runCatching { CostPlan.draft("3 + 86 + 2 + 175", proposed) }.isFailure)
        assertTrue(runCatching { CostPlan.draft("3.86 and 2*175", proposed) }.isFailure)
        val audited = costs.withAudit()
        assertTrue(runCatching { CostPlan.restore(expense, audited.spec.steps.reversed()) }.isFailure)
        val sources = mapOf("a" to "258", "b" to "350", "c" to "608")
        val tool = audited.tool("join", sources)
        assertEquals("608", tool.execute(kotlinx.serialization.json.JsonObject(emptyMap())))
        assertTrue(runCatching { audited.tool("join", sources + ("c" to "609")) }.isFailure)
        assertTrue(runCatching { audited.tool("join", sources - "a") }.isFailure)
        assertTrue(runCatching {
            tool.execute(kotlinx.serialization.json.buildJsonObject {
                put("amount", kotlinx.serialization.json.JsonPrimitive(1))
            })
        }.isFailure)
    }

    @Test fun costBranchExecutesOnlyItsApprovedExpressionOnce() = runBlocking<Unit> {
        val plan = CostPlan.draft(expense, proposed)
        val calculator = plan.tool("a", emptyMap())
        fun args(id: String) = kotlinx.serialization.json.Json.parseToJsonElement(plan.arguments(id)) as kotlinx.serialization.json.JsonObject
        assertTrue(runCatching { calculator.execute(args("b")) }.isFailure)
        assertEquals("258", calculator.execute(args("a")))
        assertTrue(runCatching { calculator.execute(args("a")) }.isFailure)
        assertEquals("350", plan.tool("b", emptyMap()).execute(args("b")))
    }

    @Test fun directAnswersRequireActualLocalReceiptsEvenWithoutRestart() = runBlocking<Unit> {
        val goal = parent.copy(agent = "host/parallel:cost-v1", goal = expense)
        val journal = open()
        val result = runHeadless(journal.backend(goal, { true }) {
            ModelBinding { tools, _, _ -> ChatBackend { history -> flow {
                val answer = when {
                    tools.isEmpty() -> proposed
                    tools.single().name == CostPlan.SUM -> "608"
                    "3*86" in history.single().text -> "258"
                    else -> "350"
                }
                emit(ChatEvent.TextDelta("answer", answer))
                emit(ChatEvent.Finish)
            } } }
        }, "go")
        assertEquals("608", result.text)
        val restored = open()
        restored.load(goal)
        val plan = requireNotNull(restored.costPlan.value)
        assertFalse(plan.audit)
        val rows = requireNotNull(restored.children.value)
        assertEquals(3, rows.size)
        assertTrue(rows.all { plan.verified(it) && it.messages.single().parts.filterIsInstance<ToolPart>()
            .single().id.startsWith("local-check-") })
    }

    @Test fun replanOnlyOnceAndRejectAnAnswerContradictingTheTool() = runBlocking<Unit> {
        val goal = parent.copy(agent = "host/parallel:cost-v1", goal = expense)
        val calls = ConcurrentLinkedQueue<String>()
        fun session(attempt: Int) = ModelBinding { tools, _, _ -> ChatBackend { history -> flow {
            val prompt = history.single().text
            val kind = prompt.substringBefore(':')
            calls.add(kind)
            if (tools.isEmpty()) {
                assertEquals("Plan expenses", kind)
                emit(ChatEvent.TextDelta("answer", proposed))
            } else {
                val tool = tools.single()
                val expression = prompt.substringAfter("calculate ").substringBefore(". You")
                if (attempt == 1 && expression == "2*175") error("interrupted")
                val json = if (tool.name == CostPlan.SUM) "{}" else """{"expression":"$expression"}"""
                val args = kotlinx.serialization.json.Json.parseToJsonElement(json) as kotlinx.serialization.json.JsonObject
                val output = tool.execute(args)
                emit(ChatEvent.ToolInputAvailable("call", tool.name, json))
                emit(ChatEvent.ToolOutput("call", output))
                emit(ChatEvent.TextDelta("answer", if (attempt == 2 && kind == "Audit") "609" else output))
            }
            emit(ChatEvent.Finish)
        } } }
        fun retry(run: String) = goal.copy(runId = run, attempts = listOf(
            TaskAttempt("first", AgentTaskStatus.FAILED, 1),
            TaskAttempt(run, AgentTaskStatus.RUNNING, 2, restartedFrom = "first"),
        ))
        assertTrue(runCatching { runHeadless(open().backend(goal, { true }) { session(1) }, "go") }.isFailure)
        assertTrue(runCatching { runHeadless(open().backend(retry("two"), { true }) { session(2) }, "go") }.isFailure)
        val restored = open()
        restored.load(goal)
        assertTrue(restored.costPlan.value!!.audit)
        assertEquals(AgentTaskStatus.FAILED, restored.children.value!!.single { it.agent == "c" }.status)
        assertFalse(calls.contains("Total"))
        val result = runHeadless(restored.backend(retry("three"), { true }) { session(3) }, "go")
        assertEquals("608", result.text)
        assertEquals(1, calls.count { it == "Plan expenses" })
        assertEquals(3, calls.count { it == "Line" })
        assertEquals(2, calls.count { it == "Audit" })
        assertEquals(0, calls.count { it == "Total" })
        assertEquals(1, restored.children.value!!.count { it.agent == "join" })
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
