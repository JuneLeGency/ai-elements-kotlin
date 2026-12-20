package dev.ai.elements.demo

import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.demo.samples.checkpointStep
import dev.ai.elements.demo.samples.startEvidenceReview
import dev.ai.elements.harness.planning.GoalPlan
import dev.ai.elements.harness.runtime.TaskRuntime
import dev.ai.elements.harness.runtime.FileTaskStore
import dev.ai.elements.harness.planning.PlanItem
import dev.ai.elements.harness.planning.TaskPlanStore
import dev.ai.elements.harness.planning.TaskStatus
import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.harness.runtime.TaskOutbox
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GoalProgressTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun reviewIsBlockedUntilBothIndependentReceiptsAreVerified() = runBlocking<Unit> {
        val directory = temp.newFolder("verified")
        val runtime = TaskRuntime(this, FileTaskStore(temp.root.resolve("work"))) { _, _ -> error("No implicit dispatch") }
        val items = listOf(PlanItem("east", "Check east"), PlanItem("west", "Check west"),
            PlanItem("review", "Compare both reports"))
        fun store(run: String) = TaskPlanStore(directory, "garden", run)
        fun valid(id: String, run: String, receipt: String) = run == "run-$id" && receipt == "proof-$id"
        val plan = GoalPlan(items, mapOf("review" to setOf("east", "west")), ::valid)
        store("seed").set(items)
        suspend fun start() = startEvidenceReview(runtime, "home", directory, "garden", "seed", "run-review", ::valid)
        for (id in listOf("west", "east")) {
            assertFalse(start())
            assertTrue(plan.claim(store("run-$id"), id, "seed"))
            assertTrue(plan.complete(store("run-$id"), id, "proof-$id"))
        }
        assertTrue(start())
        assertFalse(start())
        assertTrue(runtime.tasks.value.isEmpty())
    }

    @Test fun revokeAfterCommitThenReopenAndDeliverOnlyTheOriginalRun() = runBlocking<Unit> {
        val plans = temp.newFolder("plans")
        val file = temp.root.resolve("outbox.json")
        val step = PlanItem("research", "read", TaskStatus.IN_PROGRESS)
        val done = AgentTask("task", "chat", "run", "worker", "read", 1, AgentTaskStatus.COMPLETED)
        val plan = TaskPlanStore(plans, done.id, "seed")
        plan.set(listOf(step))
        var checks = 0
        val first = TaskOutbox(file)
        assertFalse(checkpointStep(plans, done, step, "seed", first) { ++checks == 1 })
        assertEquals(TaskStatus.COMPLETED, plan.get().single().status)
        first.flush { error("Delivery after revocation") }

        val restored = TaskOutbox(file)
        assertFalse(checkpointStep(plans, done.copy(runId = "stale"), step, "seed", restored) { true })
        assertTrue(checkpointStep(plans, done, step, "seed", restored) { true })
        val observed = mutableListOf<String>()
        assertEquals(1, restored.flush { observed += it.key; false }.size)
        val reopened = TaskOutbox(file)
        assertTrue(checkpointStep(plans, done, step, "seed", reopened) { true })
        assertTrue(reopened.flush {
            assertTrue(it.matches(done))
            observed += it.key
            true
        }.isEmpty())
        assertEquals(2, observed.size)
        assertEquals(1, observed.distinct().size)
        assertTrue(checkpointStep(plans, done, step, "seed", reopened) { true })
        reopened.flush { error("Duplicate report") }
    }
}
