package dev.ai.elements.samples.inappagent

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
