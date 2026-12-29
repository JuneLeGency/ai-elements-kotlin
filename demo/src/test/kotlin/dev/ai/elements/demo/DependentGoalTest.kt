package dev.ai.elements.demo

import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.harness.runtime.TaskDependencies
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class DependentGoalTest {
    private val original = AgentTask("one", "room", "run", "worker", "private", 1, AgentTaskStatus.COMPLETED)

    @Test fun pinnedInputsHaveNoPayloadAndCannotBeMovedIntoAnotherConversation() {
        val plan = TaskDependencies.capture("room", listOf(original))
        val goal = original.copy(id = "derived", agent = "worker/review-join" + plan.routeSuffix())
        assertTrue(goal.reviewBeforeJoin)
        assertEquals(plan.required, goal.dependencies().required)
        assertTrue(runCatching { goal.copy(conversationId = "other").dependencies() }.isFailure)
        assertTrue(runCatching { goal.copy(id = "one").dependencies() }.isFailure)
        assertTrue(runCatching { goal.copy(agent = "worker/after:not-valid").dependencies() }.isFailure)
        assertTrue(runCatching {
            TaskDependencies.capture("room", List(5) { original.copy(id = it.toString()) }).routeSuffix()
        }.isFailure)
    }

    @Test fun repairLocksRetainedRunsAndPreservesPositionsAcrossChanges() {
        val second = original.copy(id = "two", runId = "old")
        val third = original.copy(id = "three", runId = "three")
        val fourth = original.copy(id = "four", runId = "four")
        val links = TaskDependencies.capture("room", listOf(original, second, third)).required
        val replacement = second.copy(runId = "revised")
        val draft = GoalDraft("room", "owner", "merge", listOf(replacement, fourth, third, original),
            selected = setOf("one", "three"), repairInputs = links,
            repairOf = dev.ai.elements.harness.runtime.TaskDependency("join", "failed"))
        assertEquals(listOf(original, null, third), draft.slots(draft.selected))
        assertNull(draft.resolve(setOf("two", "three", "four")))
        assertNull(draft.resolve(draft.selected))
        assertNull(draft.resolve(draft.selected + setOf("two", "four")))
        assertEquals(listOf(original, replacement, third), draft.resolve(draft.selected + "two"))
        assertEquals(listOf(original, fourth, third), draft.resolve(draft.selected + "four"))
        for (changed in listOf(original.copy(runId = "other"), original.copy(conversationId = "another"))) {
            val stale = draft.copy(candidates = listOf(changed, replacement, third))
            assertNull(stale.resolve(draft.selected + "two"))
        }
        assertNull(draft.copy(candidates = listOf(original, second, third)).resolve(draft.selected + "two"))
        val multiple = draft.copy(selected = setOf("one"))
        assertEquals(listOf(original, replacement, fourth), multiple.resolve(setOf("four", "one", "two")))
    }

    @Test fun waitForResultsGrammarDoesNotCaptureEverydayConversation() {
        assertEquals("综合风险", dependentInstruction("等这些任务都完成后，综合风险"))
        assertEquals("compare", dependentInstruction("After both tasks finish, compare"))
        assertEquals("合并", dependentInstruction("/after 合并"))
        assertNull(dependentInstruction("等下我再问你"))
        assertNull(dependentInstruction("如何在任务完成后推送结果？"))
    }

    @Test fun modelCanOnlySuggestOneOwnedCommandAndCannotApproveOrStop() = runBlocking<Unit> {
        var count = 0
        val tool = CoordinationProposal("room", listOf(original, original.copy(id = "foreign", conversationId = "other"))) {
            count++
            assertTrue(it.proposed)
            assertEquals(original.id, it.target?.id)
            assertFalse(it.revise)
            true
        }
        suspend fun offer(action: String, id: String) = tool.execute(Json.parseToJsonElement(
            """{"action":"$action","taskId":"$id","instruction":"follow up"}"""
        ).jsonObject)
        offer("stop", "one")
        offer("approve", "one")
        offer("revise", "foreign")
        assertEquals(0, count)
        offer("follow_up", "one")
        offer("revise", "one")
        assertEquals(1, count)
    }
}
