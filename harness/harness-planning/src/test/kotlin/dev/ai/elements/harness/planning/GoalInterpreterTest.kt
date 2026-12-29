package dev.ai.elements.harness.planning

import dev.ai.elements.core.agent.AgentTool
import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.chat.ToolApprover
import kotlinx.coroutines.async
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
    private fun agent(catalog: List<AgentTool> = listOf(lookup)) = GoalInterpreter(ChatBackend { history -> flow {
        requests++
        val prompt = history.single().text
        assertFalse("secret" in prompt)
        // A station-only catalog must not inherit Demo-specific correction or grading rules.
        assertFalse(prompt.contains("calculator", ignoreCase = true))
        assertFalse(prompt.contains("shorten the query", ignoreCase = true))
        emit(ChatEvent.TextDelta("t", response))
        emit(ChatEvent.Finish)
    } }, catalog, { granted }, {}, 4)

    private fun step(id: String, arg: String, parent: String = ""): String {
        val deps = if (parent.isEmpty()) "[]" else """["$parent"]"""
        return """{"id":"$id","tool":"lookup","arguments":{"station":"$arg"},"criterion":"check $id","dependsOn":$deps}"""
    }
    private fun plan(vararg steps: String) = """{"steps":[${steps.joinToString()}]}"""
    private fun store() = TaskPlanStore(folder.root, "station", "seed")

    private suspend fun single(agent: GoalInterpreter): GoalWorkflow {
        response = plan(step("a", "A"))
        return store().prepareGoal({ granted }, { true }, { _, run, ref -> ref == run }) {
            requireNotNull(agent.begin("inspect"))
        }
    }

    @Test fun handoffPreservesProducerAndUsesExactReceiptAfterReopen() = runBlocking<Unit> {
        val agent = agent()
        val original = single(agent)
        val first = original.execute(1, 1) { it.runId }.progress.single()
        response = plan(step("b", "B"))
        var proof = "B"
        val updated = agent.advance("inspect", original, excerpt = { id, run ->
            assertEquals("a", id)
            assertEquals(first.runId, run)
            proof
        }) { read, facts -> read.arguments["station"].toString() == "\"${facts.getValue("a")}\"" }
        assertNotNull(updated)
        assertTrue(runCatching { original.progress() }.isFailure)
        val restored = store().prepareGoal({ true }, { true }, { _, run, ref -> run == ref }) { error("no replan") }
        assertEquals(setOf("a"), restored.draft.steps.last().dependsOn)
        val result = restored.execute(1, 2) { job ->
            assertEquals(first.runId, job.inputs.single().reference)
            job.runId
        }
        assertTrue(result.completed)
        assertEquals(1, result.outcomes.size)
        response = plan(step("d", "D"))
        assertTrue(runCatching {
            agent.advance("inspect", restored, excerpt = { _, _ -> proof }) { _, _ -> proof = "changed"; true }
        }.isFailure)
        assertEquals(2, restored.progress().size)
    }

    @Test fun continuationAcceptsOnlyKnownParentEchoesAndPinsTheVerifiedSnapshot() = runBlocking<Unit> {
        val agent = agent()
        val workflow = single(agent)
        val first = workflow.execute(1, 1) { it.runId }.progress.single()
        suspend fun advance() = agent.advance("inspect", workflow, excerpt = { _, _ -> "B" }) { _, _ -> true }
        response = plan(step("b", "B", "missing"))
        assertNull(advance())
        response = plan(step("a", "B", "a"))
        assertNull(advance())
        response = plan(step("b", "B"), step("c", "B"))
        assertNull(advance())
        assertEquals(first.runId, workflow.progress().single().runId)
        response = plan(step("b", "B", "a"))
        val updated = requireNotNull(advance())
        assertEquals(setOf("a"), updated.draft.steps.last().dependsOn)
        assertEquals(1, updated.execute(1, 2) { job ->
            assertEquals(first.runId, job.inputs.single().reference)
            job.runId
        }.outcomes.size)
    }

    @Test fun replacementIsScopedAndRetainsTheOriginalCriterionAndRetryLimit() = runBlocking<Unit> {
        val fallback = object : AgentTool by lookup { override val name = "alternate" }
        val agent = agent(listOf(lookup, fallback))
        val workflow = single(agent)
        val failed = workflow.execute(1, 1) { null }.progress.single()
        val before = requests
        suspend fun replace(allow: Boolean) = agent.replaceFailedRead("inspect", workflow, failed,
            setOf("alternate"), { _, _ -> null }) { read, _ -> allow && read.criterion == "check a" }
        assertTrue(runCatching {
            agent.replaceFailedRead("inspect", workflow, failed, setOf("unlisted"), { _, _ -> null }) { _, _ -> true }
        }.isFailure)
        assertEquals(before, requests)
        response = plan(step("new", "B"))
        assertNull(replace(true))
        response = response.replace("lookup", "alternate")
        assertNull(agent.advance("inspect", workflow, failed, { _, _ -> null }) { _, _ -> true })
        assertNull(replace(false))
        val next = requireNotNull(replace(true))
        val active = next.progress().single()
        assertEquals(listOf(failed.runId), next.priorExecutions(active))
        assertTrue(runCatching { next.priorExecutions(failed) }.isFailure)
        assertEquals("alternate", agent.read(next.draft.steps.single()).tool)
        assertEquals("check a", next.draft.steps.single().activeForm)
        val second = next.execute(1, 1) { null }.progress.single()
        assertNotEquals(failed.runId, second.runId)
        val used = requests
        assertNull(agent.replaceFailedRead("inspect", next, second, setOf("lookup"), { _, _ -> null }) { _, _ -> true })
        assertEquals(used, requests)
    }

    @Test fun correctionRequiresExactStoppedOwnerAndCannotLoopOrReplay() = runBlocking<Unit> {
        val agent = agent()
        val workflow = single(agent)
        val first = workflow.execute(1, 1) { null }.progress.single()
        response = plan(step("b", "B"))
        assertNull(agent.advance("inspect", workflow, first.copy(runId = "stale"), { _, _ -> null }) { _, _ -> true })
        assertNull(agent.advance("inspect", workflow, first, { _, _ -> null }) { _, _ -> false })
        response = plan(step("b", "A"))
        assertNull(agent.advance("inspect", workflow, first, { _, _ -> null }) { _, _ -> true })
        assertEquals(first.runId, workflow.progress().single().runId)
        response = plan(step("b", "B"))
        val next = requireNotNull(agent.advance("inspect", workflow, first, { _, _ -> null }) { _, _ -> true })
        val late = workflow.draft.approve(true) { _, _, _ -> true }
        assertTrue(runCatching { late.complete(TaskPlanStore(folder.root, "station", first.runId), "a", "late") }.isFailure)
        val second = next.execute(1, 1) { null }.progress.single()
        assertNotEquals(first.runId, second.runId)
        val before = requests
        assertNull(agent.advance("inspect", next, second, { _, _ -> null }) { _, _ -> true })
        assertEquals(before, requests)
    }

    @Test fun concurrentReplacementsHaveOnlyOneWinner() = runBlocking<Unit> {
        val agent = agent()
        val workflow = single(agent)
        val failed = workflow.execute(1, 1) { null }.progress.single()
        response = plan(step("b", "B"))
        val competing = async {
            runCatching { agent.advance("inspect", workflow, failed, { _, _ -> null }) { _, _ -> true } }.getOrNull()
        }
        val attempt = runCatching {
            agent.advance("inspect", workflow, failed, { _, _ -> null }) { _, _ -> true }
        }
        val other = competing.await()
        assertEquals(1, listOfNotNull(attempt.getOrNull(), other).size)
    }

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
