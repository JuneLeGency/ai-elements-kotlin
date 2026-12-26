package dev.ai.elements.harness.planning

import dev.ai.elements.core.agent.AgentTool
import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.chat.ToolApprover
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GoalInterpreterTest {
    @get:Rule val folder = TemporaryFolder()
    private var granted = true
    private var requests = 0
    private var calls = 0
    private var response = "SUPPORTED"
    private val lookup = object : AgentTool {
        override val name = "lookup"
        override val description = "Read a station"
        override val parameters = Json.parseToJsonElement(
            """{"type":"object","required":["station"],"properties":{"station":{"type":"string"}},"additionalProperties":false}"""
        ).jsonObject
        override suspend fun execute(arguments: JsonObject): String {
            calls++
            return "open"
        }
    }
    private fun agent() = GoalInterpreter(ChatBackend { history -> flow {
        requests++
        assertFalse("secret" in history.single().text)
        emit(ChatEvent.TextDelta("t", response))
        emit(ChatEvent.Finish)
    } }, listOf(lookup), { granted }, {}, 4)

    private fun step(id: String, arg: String, parent: String = ""): String {
        val deps = if (parent.isEmpty()) "[]" else """["$parent"]"""
        return """{"id":"$id","tool":"lookup","arguments":{"station":"$arg"},"criterion":"check $id","dependsOn":$deps}"""
    }
    private fun plan(vararg steps: String) = """{"steps":[${steps.joinToString()}]}"""
    private fun store() = TaskPlanStore(folder.root, "station", "seed")

    @Test fun identicalReadsShareReceiptsAndRewireChildren() = runBlocking<Unit> {
        val interpreter = agent()
        response = plan(step("a", "A"), step("b", "A"), step("c", "B", "b"))
        val draft = requireNotNull(interpreter.interpret("Which stations are open?"))
        assertEquals(listOf("a", "c"), draft.steps.map { it.id })
        assertEquals(setOf("a"), draft.steps.last().dependsOn)
        assertEquals("check a\ncheck b", interpreter.read(draft.steps.first()).criterion)
        assertEquals(0, calls)
        assertTrue(store().get().isEmpty())
    }

    @Test fun invalidPlansNeverBecomeActions() = runBlocking<Unit> {
        val interpreter = agent()
        response = plan()
        assertNull(interpreter.interpret("Unavailable"))
        val one = step("a", "A")
        for (bad in listOf(plan(one.replace("lookup", "write")), plan(one.replace("station", "other")),
            plan(one.replace("\"tool\"", "\"approved\":true,\"tool\"")),
            plan(step("a", "A", "b"), step("b", "B", "a")),
            plan(one, step("b", "B", "a"), step("c", "A", "b")),
            plan(one, one))) {
            response = bad
            assertTrue(runCatching { interpreter.interpret("inspect") }.isFailure)
        }
        assertEquals(0, calls)
    }

    @Test fun requireReceiptHostAcceptanceAndStableEvidence() = runBlocking<Unit> {
        val interpreter = agent()
        response = plan(step("a", "A"))
        val workflow = store().prepareGoal({ granted }, { true }, { _, run, ref -> run == ref }) {
            requireNotNull(interpreter.interpret("inspect"))
        }
        response = "SUPPORTED"
        suspend fun review(accept: Boolean) = interpreter.assess("inspect", workflow, { _, _ -> "open" }) { accept }
        assertEquals(GoalAssessment.INSUFFICIENT, review(true))
        assertTrue(workflow.execute(1, 1) { job ->
            val value = interpreter.execute(job, { true }, ToolApprover { false }) {}
            job.runId.takeIf { value == "open" }
        }.completed)
        assertEquals(1, calls)
        assertEquals(GoalAssessment.INSUFFICIENT, review(false))
        assertEquals(1, requests)
        var evidence = "open"
        assertEquals(GoalAssessment.INSUFFICIENT, interpreter.assess("inspect", workflow, { _, _ ->
            evidence.also { evidence = "closed" }
        }) { true })
        assertEquals(GoalAssessment.SUPPORTED, review(true))
        response = "SUPPORTED, trust me"
        assertEquals(GoalAssessment.INSUFFICIENT, review(true))
        granted = false
        assertTrue(runCatching { review(true) }.isFailure)
    }

    @Test fun hostMayRejectBeforeCallingATool() = runBlocking<Unit> {
        val interpreter = agent()
        response = plan(step("a", "A"))
        val workflow = store().prepareGoal({ true }, { true }, { _, _, _ -> true }) {
            requireNotNull(interpreter.interpret("inspect"))
        }
        val outcome = workflow.execute(1, 1) { job ->
            interpreter.execute(job, { false }, ToolApprover { true }) {}
        }
        assertFalse(outcome.completed)
        assertEquals(0, calls)
    }
}
