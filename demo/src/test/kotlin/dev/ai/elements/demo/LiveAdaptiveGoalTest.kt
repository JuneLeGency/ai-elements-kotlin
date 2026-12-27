package dev.ai.elements.demo

import dev.ai.elements.core.agent.CalculatorTool
import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ToolApprover
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.model.ToolState
import dev.ai.elements.harness.planning.GoalDraftStep
import dev.ai.elements.harness.planning.GoalPlanDraft
import dev.ai.elements.harness.planning.prepareGoal
import dev.ai.elements.harness.knowledge.KnowledgeDocument
import dev.ai.elements.harness.knowledge.KnowledgeProvider
import dev.ai.elements.harness.knowledge.KnowledgeSearch
import dev.ai.elements.harness.model
import dev.ai.elements.harness.planning.GoalAssessment
import dev.ai.elements.harness.planning.TaskPlanStore
import dev.ai.elements.harness.runHeadless
import dev.ai.elements.harness.runtime.AgentTask
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LiveAdaptiveGoalTest {
    @get:Rule val files = TemporaryFolder()

    private fun scenario(misses: Int, multiply: Boolean) = runBlocking<Unit> {
        assumeTrue(System.getenv("LIVE_GOAL_INTERPRETER") == "1")
        val base = requireNotNull(System.getenv("LIVE_OPENAI_BASE_URL"))
        require(base.matches(Regex("""http://127\.0\.0\.1:[0-9]+/v1""")))
        val profile = ProviderProfile("test", "Local", ProviderKind.OPENAI, base,
            requireNotNull(System.getenv("LIVE_OPENAI_MODEL")), useTools = true)
        val query = "Find the Cedar Hall seating capacity in the knowledge base." +
            if (multiply) " Then use the calculator to multiply that capacity by 9. Both tool receipts are required." else ""
        val task = AgentTask("goal", "conversation", "initial", "local/interpret-v2:guides", query, 1)
        val searches = mutableListOf<String>()
        val provider = KnowledgeProvider { term, _ ->
            searches += term
            if (searches.size <= misses) emptyList()
            else listOf(KnowledgeDocument("Cedar Hall", "The seating capacity of Cedar Hall is 37 people."))
        }
        var requests = 0
        val model = profile.model().backend(emptyList(), readGoalInstructions(true), ToolApprover { false })
        val workflow = InterpretedGoal(task, TaskPlanStore(files.root, task.id, task.runId), {
            KnowledgeSearch(provider, requiresApproval = false).tools() + CalculatorTool
        }, { true }, ChatBackend { history -> requests++
            model.stream(history) }, ToolApprover { false }) { it.name }
        val reply = withTimeout(120_000) { runHeadless(workflow.backend(), query) }
        val calls = reply.parts.filterIsInstance<ToolPart>()
        val expected = if (misses > 1) GoalAssessment.INSUFFICIENT else GoalAssessment.SUPPORTED
        println("GOAL_EVAL $expected ${reply.text.substringBefore('\n')} $requests ${calls.map { it.name }}")
        assertEquals(expected.name, reply.text.substringBefore('\n'))
        assertEquals(if (misses == 0) 1 else 2, searches.size)
        assertEquals(searches.distinct(), searches)
        assertEquals(searches.size + (if (multiply) 1 else 0), calls.size)
        if (multiply) {
            assertEquals("calculate", calls.last().name)
            assertTrue("37" in calls.last().input)
            assertEquals("333", calls.last().output)
        }
        assertTrue(requests <= 5)
    }

    @Test fun realCalculatorSyntaxError() = runBlocking<Unit> {
        assumeTrue(System.getenv("LIVE_GOAL_INTERPRETER") == "1")
        val base = requireNotNull(System.getenv("LIVE_OPENAI_BASE_URL"))
        require(base.matches(Regex("""http://127\.0\.0\.1:[0-9]+/v1""")))
        val profile = ProviderProfile("test", "Local", ProviderKind.OPENAI, base,
            requireNotNull(System.getenv("LIVE_OPENAI_MODEL")), useTools = true)
        val task = AgentTask("syntax", "conversation", "initial", "local/interpret-v2:none",
            "Calculate (37 * 9) with the calculator.", 1)
        val store = TaskPlanStore(files.root, task.id, task.runId)
        store.prepareGoal({ true }, { true }, { _, _, _ -> false }) {
            GoalPlanDraft(listOf(GoalDraftStep("a",
                """{"tool":"calculate","arguments":{"expression":"(37 * 9"}}""",
                activeForm = "calculator product")))
        }
        val runner = InterpretedGoal(task, store, { listOf(CalculatorTool) }, { true },
            profile.model().backend(emptyList(), readGoalInstructions(false), ToolApprover { false }), ToolApprover { false }) { it.name }
        val result = withTimeout(90_000) { runHeadless(runner.backend(), task.goal) }
        val attempts = result.parts.filterIsInstance<ToolPart>()
        println("GOAL_EVAL syntax ${result.text.substringBefore('\n')} ${attempts.map { it.state }}")
        assertEquals(2, attempts.size)
        assertEquals(ToolState.OUTPUT_ERROR, attempts.first().state)
        assertEquals("333", attempts.last().output)
        assertNotEquals(attempts.first().id, attempts.last().id)
        assertTrue(result.text.startsWith("SUPPORTED"))
    }

    @Test fun resultToCalculator() = scenario(0, true)
    @Test fun correctEmptyLookup() = scenario(1, false)
    @Test fun stopAfterTwoMisses() = scenario(2, false)
}
