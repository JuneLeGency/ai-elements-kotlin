package dev.ai.elements.harness.planning

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GoalPlanTest {
    @get:Rule val files = TemporaryFolder()
    private val plan = listOf("join", "left", "right", "publish").map { PlanItem(it, "do $it") }
    private val inputs = mapOf("join" to setOf("left", "right"), "publish" to setOf("join"))
    private val facts = mutableSetOf<Triple<String, String, String>>()
    private fun graph() = GoalPlan(plan, inputs) { id, run, ref -> Triple(id, run, ref) in facts }
    private fun store(run: String) = TaskPlanStore(files.root, "goal", run)
    private suspend fun states() = graph().progress(store("observer")).associate { it.item.id to it.state }

    private suspend fun finish(id: String, run: String, previous: String = "seed") {
        assertTrue(graph().claim(store(run), id, previous))
        assertFalse(graph().complete(store("stale"), id, "ref"))
        assertFalse(graph().complete(store(run), id, "ref"))
        facts.add(Triple(id, run, "ref"))
        assertTrue(graph().complete(store(run), id, "ref"))
        assertTrue(graph().complete(store(run), id, "ref"))
        assertFalse(graph().complete(store(run), id, "other"))
    }

    @Test fun forkJoinRechecksReceiptsAcrossRestartAndRecomputation() = runBlocking<Unit> {
        store("seed").set(plan)
        assertEquals(listOf("left", "right"), states().filterValues { it == GoalStepState.READY }.keys.toList())
        finish("left", "a")
        assertFalse(graph().claim(store("early"), "join", "seed"))
        finish("right", "b")
        finish("join", "c")
        assertTrue(graph().claim(store("d"), "publish", "seed"))
        facts.remove(Triple("left", "a", "ref"))
        assertEquals(GoalStepState.NEEDS_REVIEW, states()["join"])
        assertEquals(GoalStepState.NEEDS_REVIEW, states()["publish"])
        facts.add(Triple("publish", "d", "ref"))
        assertFalse(graph().complete(store("d"), "publish", "ref"))
        facts.add(Triple("left", "a", "ref"))
        assertTrue(graph().complete(store("d"), "publish", "ref"))
        assertTrue(states().values.all { it == GoalStepState.VERIFIED })
        val old = store("a").get().single { it.id == "left" }
        assertTrue(store("reset").commitStatus(old, "a", TaskStatus.PENDING))
        finish("left", "replacement", "reset")
        assertEquals(GoalStepState.NEEDS_REVIEW, states()["join"])
        assertEquals(GoalStepState.NEEDS_REVIEW, states()["publish"])
        assertEquals(GoalStepState.VERIFIED, states()["right"])
    }

    @Test fun modelEditsCannotSupplyEvidenceAndCancelledDependenciesStayBlocked() = runBlocking<Unit> {
        store("writer").set(plan.map {
            when (it.id) {
                "left" -> it.copy(status = TaskStatus.COMPLETED)
                "right" -> it.copy(status = TaskStatus.CANCELLED)
                else -> it
            }
        })
        assertEquals(GoalStepState.NEEDS_REVIEW, states()["left"])
        assertEquals(GoalStepState.CANCELLED, states()["right"])
        assertEquals(GoalStepState.BLOCKED, states()["join"])
        assertFalse(graph().complete(store("writer"), "left", "claim"))
        store("writer").set(plan.dropLast(1))
        assertTrue(runCatching { states() }.exceptionOrNull() is IllegalStateException)
    }

    @Test fun onlyOneConcurrentClaimSurvivesAndOnlyItsOwnerMayComplete() = runBlocking<Unit> {
        store("seed").set(plan)
        val winners = (1..12).map { n -> async(Dispatchers.Default) {
            graph().claim(store("worker-$n"), "left", "seed")
        } }.awaitAll()
        assertEquals(1, winners.count { it })
        val active = graph().progress(store("check")).single { it.item.id == "left" }
        assertEquals(GoalStepState.RUNNING, active.state)
        assertFalse(graph().claim(store(active.runId), "left", "seed"))
        facts.add(Triple("left", active.runId, "ref"))
        assertTrue(graph().complete(store(active.runId), "left", "ref"))
    }

    @Test fun invalidGraphsAndUnapprovedDefinitionChangesFailClosed() = runBlocking<Unit> {
        fun invalid(edges: Map<String, Set<String>>) = assertTrue(
            runCatching { GoalPlan(plan, edges) { _, _, _ -> true } }.isFailure)
        invalid(mapOf("other" to emptySet()))
        invalid(mapOf("join" to setOf("unknown")))
        invalid(mapOf("left" to setOf("join"), "join" to setOf("left")))
        invalid(mapOf("right" to setOf("right")))
        store("seed").set(plan)
        finish("left", "a")
        finish("right", "b")
        finish("join", "c")
        val revised = GoalPlan(plan, mapOf("join" to setOf("left"))) { _, _, _ -> true }
        assertEquals(GoalStepState.NEEDS_REVIEW, revised.progress(store("observer")).first().state)
        store("edit").set(plan.map { if (it.id == "left") it.copy(content = "different") else it })
        assertTrue(runCatching { graph().claim(store("w"), "left", "edit") }.isFailure)
    }
}
