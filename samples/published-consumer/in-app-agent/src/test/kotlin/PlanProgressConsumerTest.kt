package dev.ai.elements.samples.inappagent

import dev.ai.elements.harness.planning.GoalPlan
import dev.ai.elements.harness.planning.GoalStepState
import dev.ai.elements.harness.planning.PlanItem
import dev.ai.elements.harness.planning.TaskPlanStore
import dev.ai.elements.harness.planning.TaskStatus
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PlanProgressConsumerTest {
    @get:Rule val files = TemporaryFolder()

    @Test fun aVerifiedResultReleasesTheDependentStep() = runBlocking<Unit> {
        val items = listOf(PlanItem("read", "read notes"), PlanItem("write", "prepare draft"))
        val goal = GoalPlan(items, mapOf("write" to setOf("read"))) { step, run, ref ->
            step == "read" && run == "worker" && ref == "receipt"
        }
        fun plan(run: String) = TaskPlanStore(files.root, "goal", run)
        plan("seed").set(items)
        assertFalse(goal.claim(plan("early"), "write", "seed"))
        assertTrue(goal.claim(plan("worker"), "read", "seed"))
        assertFalse(goal.complete(plan("worker"), "read", "invalid"))
        assertTrue(goal.complete(plan("worker"), "read", "receipt"))
        assertEquals(GoalStepState.READY, goal.progress(plan("check")).last().state)
    }

    @Test fun staleProgressCannotReplaceTheCompletedStep() = runBlocking<Unit> {
        val item = PlanItem("read", "read notes")
        fun plan(run: String) = TaskPlanStore(files.root, "goal", run)
        plan("start").set(listOf(item))
        assertTrue(plan("result").commitStatus(item, "start", TaskStatus.COMPLETED))
        assertTrue(plan("result").commitStatus(item, "start", TaskStatus.COMPLETED))
        assertFalse(plan("late").commitStatus(item, "start", TaskStatus.CANCELLED))
        assertEquals("result", plan("check").executionFor(item.id))
    }
}
