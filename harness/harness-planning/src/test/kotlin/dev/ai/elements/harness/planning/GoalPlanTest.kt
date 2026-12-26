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

    @Test fun parallelFailureKeepsItsSiblingAndOnlyAnApprovedReadCanResume() = runBlocking<Unit> {
        store("seed").set(plan)
        val proofs = java.util.concurrent.ConcurrentHashMap.newKeySet<Triple<String, String, String>>()
        fun goal() = GoalPlan(plan, inputs) { id, run, ref -> Triple(id, run, ref) in proofs }
        val both = kotlinx.coroutines.CompletableDeferred<Unit>()
        val count = java.util.concurrent.atomic.AtomicInteger()
        val first = kotlinx.coroutines.withTimeout(5_000) {
            goal().executeReady(store("observer"), 2, 4, stillAuthorized = { true }) { job ->
                assertTrue(job.inputs.isEmpty())
                if (count.incrementAndGet() == 2) both.complete(Unit)
                both.await()
                if (job.item.id == "right") error("private transport failure")
                proofs.add(Triple("left", job.runId, "left-proof"))
                "left-proof"
            }
        }
        assertFalse(first.completed)
        assertEquals(GoalDispatchOutcome.VERIFIED, first.outcomes["left"])
        assertEquals(GoalDispatchOutcome.FAILED, first.outcomes["right"])
        assertEquals(GoalStepState.BLOCKED, states()["publish"])
        val old = requireNotNull(store("check").executionFor("right"))
        for (retry in listOf(emptyMap(), mapOf("right" to "unrelated"))) {
            val blocked = goal().executeReady(store("observer"), 2, 4, retry, { true }) { error("no work") }
            assertTrue(blocked.outcomes.isEmpty())
        }
        val seen = mutableListOf<String>()
        val second = goal().executeReady(store("again"), 2, 3, mapOf("right" to old), { true }) { job ->
            val id = job.item.id
            seen.add(id)
            assertNotEquals(old, job.runId)
            assertEquals(inputs[id].orEmpty(), job.inputs.map { it.stepId }.toSet())
            assertTrue(job.inputs.all { Triple(it.stepId, it.runId, it.reference) in proofs })
            proofs.add(Triple(id, job.runId, "$id-proof"))
            "$id-proof"
        }
        assertTrue(second.completed)
        assertEquals(listOf("right", "join", "publish"), seen)
        assertFalse(goal().complete(store(old), "right", "right-proof"))
    }

    @Test fun workerTimeoutDoesNotCancelSiblingAndStaleInputsCannotCommit() = runBlocking<Unit> {
        store("seed").set(plan)
        val grants = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        val graph = GoalPlan(plan, inputs) { id, _, ref -> ref == id && id in grants }
        val report = graph.executeReady(store("observe"), 2, 4, stillAuthorized = { true }) { job ->
            if (job.item.id == "right") kotlinx.coroutines.withTimeout(1) { kotlinx.coroutines.awaitCancellation() }
            grants.add(job.item.id)
            job.item.id
        }
        assertEquals(GoalDispatchOutcome.VERIFIED, report.outcomes["left"])
        assertEquals(GoalDispatchOutcome.FAILED, report.outcomes["right"])
        val previous = report.progress.single { it.item.id == "right" }.runId
        val retry = graph.executeReady(store("observe"), 2, 4, mapOf("right" to previous), { true }) { job ->
            if (job.item.id == "join") grants.remove("left")
            grants.add(job.item.id)
            job.item.id
        }
        assertEquals(GoalDispatchOutcome.UNVERIFIED, retry.outcomes["join"])
        assertFalse("publish" in retry.outcomes)
        assertFalse(retry.completed)
    }

    @Test fun brokenAccessCheckCannotDispatchOrInvalidateIndependentStep() = runBlocking<Unit> {
        store("seed").set(plan)
        val report = graph().executeReady(store("observe"), 1, 4, stillAuthorized = {
            if (it == "left") error("grant unavailable")
            true
        }) {
            facts.add(Triple(it.item.id, it.runId, "proof"))
            "proof"
        }
        assertEquals(mapOf("right" to GoalDispatchOutcome.VERIFIED), report.outcomes)
        assertEquals(GoalStepState.READY, states()["left"])
    }

    @Test fun limitsAndMissingEvidencePreventPrematureAggregation() = runBlocking<Unit> {
        store("seed").set(plan)
        val first = graph().executeReady(store("observer"), 3, 1, stillAuthorized = { true }) { "unverified" }
        assertEquals(mapOf("left" to GoalDispatchOutcome.UNVERIFIED), first.outcomes)
        assertEquals(GoalStepState.READY, states()["right"])
        var allowed = true
        val second = graph().executeReady(store("again"), 1, 4, stillAuthorized = { allowed }) {
            allowed = false
            "ref"
        }
        assertEquals(mapOf("right" to GoalDispatchOutcome.AUTHORIZATION_CHANGED), second.outcomes)
        assertFalse(second.completed)
        assertEquals(GoalStepState.BLOCKED, states()["join"])
    }

    @Test fun concurrentCoordinatorsCannotDoubleClaimAndCancellationLeavesWorkForReview() = runBlocking<Unit> {
        store("seed").set(plan)
        val calls = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        val results = List(4) { i -> async(Dispatchers.Default) {
            graph().executeReady(store("watch-$i"), 2, 4, stillAuthorized = { true }) {
                assertTrue(calls.add(it.item.id))
                null
            }
        } }.awaitAll()
        assertEquals(setOf("left", "right"), calls)
        assertEquals(2, results.sumOf { it.outcomes.size })
        val run = requireNotNull(store("watch").executionFor("left"))
        val cancelled = runCatching {
            graph().executeReady(store("watch"), 1, 1, mapOf("left" to run), { true }) {
                throw kotlinx.coroutines.CancellationException()
            }
        }
        assertTrue(cancelled.exceptionOrNull() is kotlinx.coroutines.CancellationException)
        assertEquals(GoalStepState.RUNNING, states()["left"])
    }

    @Test fun refreshingOneBranchKeepsIndependentEvidenceAndFencesStaleOwners() = runBlocking<Unit> {
        store("seed").set(plan)
        finish("left", "a")
        finish("right", "b")
        finish("join", "c")
        finish("publish", "d")
        facts.remove(Triple("left", "a", "ref"))
        val original = states()
        assertNull(graph().refreshInvalidatedReads(store("rev"), setOf("left", "join")))
        assertEquals(original, states())
        val allowed = setOf("left", "join", "publish")
        assertEquals(listOf("left", "join", "publish"), graph().refreshInvalidatedReads(store("rev"), allowed))
        assertEquals(emptyList<String>(), graph().refreshInvalidatedReads(store("again"), allowed))
        assertEquals(GoalStepState.VERIFIED, states()["right"])
        assertEquals(GoalStepState.BLOCKED, states()["publish"])
        assertFalse(graph().claim(store("a"), "left", "rev"))
        assertNull(graph().claimNext(store("a")))
        finish("left", "fresh", "rev")
        assertFalse(graph().retryInterrupted(store("a"), "left", "fresh", true))
        assertEquals(GoalStepState.READY, states()["join"])
        finish("join", "join2", "rev")
        finish("publish", "publish2", "rev")
        assertTrue(states().values.all { it == GoalStepState.VERIFIED })
    }

    @Test fun refreshingDoesNotResetARunningDependent() = runBlocking<Unit> {
        store("seed").set(plan)
        finish("left", "a")
        finish("right", "b")
        assertTrue(graph().claim(store("working"), "join", "seed"))
        facts.remove(Triple("left", "a", "ref"))
        assertNull(graph().refreshInvalidatedReads(store("rev"), plan.map { it.id }.toSet()))
        assertEquals("working", store("probe").executionFor("join"))
        assertEquals("a", store("probe").executionFor("left"))
    }

    @Test fun repeatedHandoffIsRecognizedOnlyForTheOriginalTuple() = runBlocking<Unit> {
        store("seed").set(plan)
        assertTrue(graph().claim(store("a"), "left", "seed"))
        val outcomes = (1..8).map { async(Dispatchers.IO) {
            graph().transferInterrupted(store("b"), "left", "a", "ticket", true)
        } }.awaitAll()
        assertEquals(1, outcomes.count { it == ClaimTransfer.ACQUIRED })
        assertEquals(7, outcomes.count { it == ClaimTransfer.ALREADY_ACQUIRED })
        assertEquals(ClaimTransfer.REJECTED, graph().transferInterrupted(store("b"), "left", "a", "ticket", false))
        assertEquals(ClaimTransfer.REJECTED, graph().transferInterrupted(store("b"), "left", "a", "other", true))
        assertEquals(ClaimTransfer.REJECTED, graph().transferInterrupted(store("c"), "left", "a", "ticket", true))
        assertEquals(ClaimTransfer.REJECTED, graph().transferInterrupted(store("b"), "left", "stale", "ticket", true))
        assertFalse(graph().retryInterrupted(store("b"), "left", "a", true))
        assertTrue(graph().retryInterrupted(store("c"), "left", "b", true))
        assertFalse(graph().retryInterrupted(store("a"), "left", "c", true))
        assertEquals(ClaimTransfer.REJECTED, graph().transferInterrupted(store("b"), "left", "a", "ticket", true))
        facts.add(Triple("left", "a", "late"))
        assertFalse(graph().complete(store("a"), "left", "late"))
        facts.add(Triple("left", "c", "new"))
        assertTrue(graph().complete(store("c"), "left", "new"))
    }

    @Test fun transferReceiptCannotBypassChangedEvidenceOrCompletion() = runBlocking<Unit> {
        store("seed").set(plan)
        finish("left", "a")
        finish("right", "b")
        assertTrue(graph().claim(store("old"), "join", "seed"))
        suspend fun transfer() = graph().transferInterrupted(store("new"), "join", "old", "op", true)
        assertEquals(ClaimTransfer.ACQUIRED, transfer())
        facts.remove(Triple("left", "a", "ref"))
        assertEquals(ClaimTransfer.REJECTED, transfer())
        facts.add(Triple("left", "a", "ref"))
        facts.add(Triple("join", "new", "receipt"))
        assertTrue(graph().complete(store("new"), "join", "receipt"))
        assertEquals(ClaimTransfer.REJECTED, transfer())
    }

    @Test fun concurrentClaimsAndInterruptedRecoveryFenceOldWorkers() = runBlocking<Unit> {
        store("seed").set(plan)
        val claims = (1..8).map { i -> async(Dispatchers.IO) { graph().claimNext(store("run-$i")) } }
            .awaitAll().filterNotNull()
        assertEquals(2, claims.size)
        assertEquals(setOf("left", "right"), claims.map { it.item.id }.toSet())
        val old = claims.single { it.item.id == "left" }.runId
        assertFalse(graph().retryInterrupted(store("no"), "left", old, false))
        assertFalse(graph().retryInterrupted(store(old), "left", old, true))
        val owners = (1..8).map { i -> async(Dispatchers.IO) {
            val next = "retry-$i"
            next.takeIf { graph().retryInterrupted(store(next), "left", old, true) }
        } }.awaitAll().filterNotNull()
        val next = owners.single()
        facts.add(Triple("left", old, "late"))
        assertFalse(graph().complete(store(old), "left", "late"))
        facts.add(Triple("left", next, "ok"))
        assertTrue(graph().complete(store(next), "left", "ok"))
        assertFalse(graph().retryInterrupted(store("again"), "left", next, true))
        assertNull(graph().claimNext(store("blocked")))
    }

    @Test fun revokedInputPreventsTransferAndDownstreamClaims() = runBlocking<Unit> {
        store("seed").set(plan)
        assertEquals("left", graph().claimNext(store("a"))?.item?.id)
        assertNull(graph().claimNext(store("a")))
        facts.add(Triple("left", "a", "ref"))
        assertTrue(graph().complete(store("a"), "left", "ref"))
        finish("right", "b")
        assertEquals("join", graph().claimNext(store("c"))?.item?.id)
        facts.remove(Triple("left", "a", "ref"))
        assertFalse(graph().retryInterrupted(store("d"), "join", "c", true))
        assertEquals(GoalStepState.NEEDS_REVIEW, states()["join"])
        assertNull(graph().claimNext(store("e")))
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

    @Test fun replanPreservesVerifiedIndependentWorkAndRefusesActiveConflicts() = runBlocking<Unit> {
        store("seed").set(plan)
        finish("left", "day1-left")
        finish("right", "day1-right")
        finish("join", "day1-join")
        // Leave publish IN_PROGRESS to confirm conflicting edits are refused without mutating disk.
        assertTrue(graph().claim(store("day1-publish"), "publish", "seed"))

        val revisedSteps = listOf(
            PlanItem("left", "do left"),
            PlanItem("join", "do revised join"),
            PlanItem("publish", "do publish"),
            PlanItem("notify", "do notify"),
        )
        val revisedDeps = mapOf("join" to setOf("left"), "publish" to setOf("join"), "notify" to setOf("publish"))

        val conflict = graph().replan(store("day2-conflict"), revisedSteps, revisedDeps)
        assertFalse(conflict.applied)
        assertEquals(listOf("publish"), conflict.activeConflictIds)
        // Original plan on disk remains intact.
        assertEquals(GoalStepState.RUNNING, states()["publish"])

        // Complete publish first, then replan: left stays VERIFIED, right is removed, join/publish reset, notify added.
        facts.add(Triple("publish", "day1-publish", "ref"))
        assertTrue(graph().complete(store("day1-publish"), "publish", "ref"))

        val applied = graph().replan(store("day2-replan"), revisedSteps, revisedDeps)
        assertTrue(applied.applied)
        assertEquals(listOf("left"), applied.preservedStepIds)
        assertEquals(listOf("join", "publish"), applied.invalidatedStepIds)
        assertEquals(listOf("notify"), applied.addedStepIds)
        assertEquals(listOf("right"), applied.removedStepIds)
        assertTrue(applied.activeConflictIds.isEmpty())

        val day2 = GoalPlan(revisedSteps, revisedDeps) { id, run, ref -> Triple(id, run, ref) in facts }
        val day2States = day2.progress(store("observer")).associate { it.item.id to it.state }
        assertEquals(GoalStepState.VERIFIED, day2States["left"])
        assertEquals(GoalStepState.READY, day2States["join"])
        assertEquals(GoalStepState.BLOCKED, day2States["publish"])
        assertEquals(GoalStepState.BLOCKED, day2States["notify"])
        assertEquals("day1-left", store("observer").executionFor("left"))

        // Stricter revisedVerify invalidates stale COMPLETED evidence instead of preserving it.
        val stricter = day2.replan(store("day3-revoke"), revisedSteps, revisedDeps) { _, _, _ -> false }
        assertTrue(stricter.applied)
        assertTrue(stricter.preservedStepIds.isEmpty())
        assertEquals(listOf("left"), stricter.invalidatedStepIds)
        assertEquals(GoalStepState.READY, day2.progress(store("observer")).first { it.item.id == "left" }.state)
        assertEquals("day3-revoke", store("observer").executionFor("left"))
    }

    @Test fun replanRefusesRemovalAndInvalidationOfActiveStepsAndPreservesIntactCancelled() = runBlocking<Unit> {
        store("seed").set(plan)
        finish("left", "run-left")
        assertTrue(graph().claim(store("run-right"), "right", "seed"))

        // Removing an IN_PROGRESS step must fail closed with activeConflictIds.
        val withoutRight = plan.filterNot { it.id == "right" }
        val removeConflict = graph().replan(store("remove-right"), withoutRight, mapOf("publish" to setOf("join"), "join" to setOf("left")))
        assertFalse(removeConflict.applied)
        assertEquals(listOf("right"), removeConflict.activeConflictIds)
        assertEquals(GoalStepState.RUNNING, states()["right"])

        // Invalidating an upstream COMPLETED step while a downstream step is IN_PROGRESS must refuse.
        val rightDone = graph().also {
            facts.add(Triple("right", "run-right", "ref"))
            assertTrue(it.complete(store("run-right"), "right", "ref"))
        }
        assertTrue(rightDone.claim(store("run-join"), "join", "seed"))
        val upstreamConflict = graph().replan(store("revoke-left"), plan, inputs) { id, run, ref ->
            id != "left" && Triple(id, run, ref) in facts
        }
        assertFalse(upstreamConflict.applied)
        assertEquals(listOf("join"), upstreamConflict.activeConflictIds)
        assertEquals(GoalStepState.RUNNING, states()["join"])

        // Complete join, cancel publish, and confirm unchanged CANCELLED survives replan with intact PENDING/COMPLETED upstream.
        val cancelSteps = plan + PlanItem("side", "optional side task")
        val cancelDeps = inputs + ("side" to setOf("left"))
        val seedStore = TaskPlanStore(files.root, "cancel-goal", "seed")
        seedStore.set(cancelSteps)
        val cancelFacts = mutableSetOf<Triple<String, String, String>>()
        val cancelGraph = GoalPlan(cancelSteps, cancelDeps) { id, run, ref -> Triple(id, run, ref) in cancelFacts }
        assertTrue(cancelGraph.claim(TaskPlanStore(files.root, "cancel-goal", "cl"), "left", "seed"))
        cancelFacts.add(Triple("left", "cl", "ref"))
        assertTrue(cancelGraph.complete(TaskPlanStore(files.root, "cancel-goal", "cl"), "left", "ref"))
        val sideItem = seedStore.get().single { it.id == "side" }
        assertTrue(TaskPlanStore(files.root, "cancel-goal", "cancel-side").commitStatus(sideItem, "seed", TaskStatus.CANCELLED))
        val keepCancelled = cancelGraph.replan(
            TaskPlanStore(files.root, "cancel-goal", "replan-side"),
            cancelSteps + PlanItem("extra", "extra work"),
            cancelDeps,
        )
        assertTrue(keepCancelled.applied)
        assertEquals(listOf("left", "side"), keepCancelled.preservedStepIds)
        assertTrue(keepCancelled.invalidatedStepIds.isEmpty())
        assertEquals("seed", TaskPlanStore(files.root, "cancel-goal", "obs").executionFor("right"))
    }
}
