package dev.ai.elements.demo

import dev.ai.elements.core.agent.CalculatorTool
import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.chat.ToolApprover
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.harness.planning.GoalAssessment
import dev.ai.elements.harness.planning.TaskPlanStore
import dev.ai.elements.harness.runHeadless
import dev.ai.elements.harness.runtime.AgentTask
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AdaptiveReadPolicyTest {
    @get:Rule val files = TemporaryFolder()

    private fun plan(expression: String) =
        """{"steps":[{"id":"a","tool":"calculate","arguments":{"expression":"$expression"},"criterion":"product","dependsOn":[]}]}"""

    private suspend fun runCase(id: String, first: String, vararg answers: String): List<ToolPart> {
        val revision = if (id == "legacy") "v1" else "v2"
        val task = AgentTask(id, "chat", "run", "local/interpret-$revision:none", "Calculate (37 * 9)", 1)
        val responses = listOf(plan(first), *answers).iterator()
        val model = ChatBackend {
            flowOf(ChatEvent.TextDelta("t", responses.next()), ChatEvent.Finish)
        }
        val goal = InterpretedGoal(task, TaskPlanStore(files.root, id, "run"), { listOf(CalculatorTool) },
            { true }, model, ToolApprover { false }) { it.name }
        val result = runHeadless(goal.backend(), task.goal)
        assertFalse(responses.hasNext())
        assertTrue(result.text.startsWith(GoalAssessment.INSUFFICIENT.name))
        return result.parts.filterIsInstance<ToolPart>()
    }

    @Test fun compoundPhraseCanRecoverOnlyFromTheSameLocalCorpus() = runBlocking<Unit> {
        val passage = "每项限单行 600 字符。"
        val docs = listOf(dev.ai.elements.harness.knowledge.KnowledgeDocument("操作说明", "其他内容\n\n$passage"))
        assertTrue(dev.ai.elements.harness.knowledge.LocalKnowledge(docs).search("每项限单行长度上限", 1).isEmpty())
        assertEquals(passage, guideFragments(docs, "每项限单行长度上限", 1).single().text)
        assertTrue(guideFragments(docs, "未授权外部网页", 1).isEmpty())
        assertTrue(guideFragments(docs, "每项", 1).isEmpty())
    }

    @Test fun replacementHistoryIsForReviewOnlyAndASecondMissStops() = runBlocking<Unit> {
        fun request(name: String) =
            """{"steps":[{"id":"a","tool":"$name","arguments":{"query":"Cedar Hall"},"criterion":"capacity","dependsOn":[]}]}"""
        for (hit in listOf(true, false)) {
            val task = AgentTask("lookup-$hit", "chat", "run", "local/interpret-v3:guides", "Cedar Hall capacity", 1)
            val original = dev.ai.elements.harness.knowledge.KnowledgeSearch(
                dev.ai.elements.harness.knowledge.KnowledgeProvider { _, _ -> emptyList() },
                requiresApproval = false).tools().single()
            val alternative = object : dev.ai.elements.core.agent.AgentTool by original {
                override val name = GUIDE_FRAGMENTS
                override suspend fun execute(arguments: kotlinx.serialization.json.JsonObject) =
                    if (hit) "Cedar Hall seats 37" else "No matching knowledge."
            }
            val answers = listOf(request(original.name), request(alternative.name), "SUPPORTED").iterator()
            val prompts = mutableListOf<String>()
            val model = ChatBackend { input ->
                prompts += input.single().text
                flowOf(ChatEvent.TextDelta("t", answers.next()), ChatEvent.Finish)
            }
            val goal = InterpretedGoal(task, TaskPlanStore(files.root, task.id, task.runId),
                { listOf(original, alternative) }, { true }, model, ToolApprover { false }) { it.name }
            val reply = runHeadless(goal.backend(), task.goal)
            assertEquals(listOf(original.name, alternative.name), reply.parts.filterIsInstance<ToolPart>().map { it.name })
            assertFalse(prompts.first().contains(GUIDE_FRAGMENTS))
            assertEquals(if (hit) 3 else 2, prompts.size)
            if (hit) {
                assertTrue(prompts.last().contains("First search_knowledge"))
                assertTrue(prompts.last().contains("Cedar Hall seats 37"))
            }
            assertTrue(reply.text.startsWith(if (hit) "SUPPORTED" else "INSUFFICIENT"))
        }
    }

    @Test fun unknownOperandsAndChangedOperatorsAreNotCorrections() = runBlocking<Unit> {
        assertEquals(1, runCase("operator", "(37*9", plan("37+9")).size)
        assertEquals(1, runCase("operand", "(37*9", plan("37*8")).size)
        assertEquals(1, runCase("guess", "37*9", "INSUFFICIENT", plan("333+77")).size)
    }

    @Test fun legacyAndUndefinedArithmeticNeverTriggerARepair() = runBlocking<Unit> {
        assertEquals(1, runCase("legacy", "(37*9").size)
        assertEquals(1, runCase("undefined", "37/0").size)
    }
}
