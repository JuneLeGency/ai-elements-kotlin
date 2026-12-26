package dev.ai.elements.harness.planning

import dev.ai.elements.core.agent.AgentTool
import dev.ai.elements.core.chat.ToolApprover
import dev.ai.elements.core.chat.ToolDecision
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatEvent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GoalWorkflowTest {
    @get:Rule val dir = TemporaryFolder()
    private fun store(owner: String) = TaskPlanStore(dir.root, "case", owner)
    private val draft = GoalPlanDraft(listOf(GoalDraftStep("a", "read"), GoalDraftStep("b", "review", setOf("a"))))
    private val independent = GoalPlanDraft(draft.steps.map { it.copy(dependsOn = emptySet()) })
    private val verify = { _: String, run: String, ref: String -> ref == "proof-$run" }
    private suspend fun open() = store("seed").prepareGoal({ true }, { true }, verify) { draft }

    @Test fun fixedReadDoesNotRetargetAndChecksRevocationBeforeDispatch() = runBlocking<Unit> {
        var calls = 0
        val tool = object : AgentTool {
            override val name = "lookup"
            override val description = "Look up one document"
            override val parameters = JsonObject(emptyMap())
            override val requiresApproval = true
            override suspend fun execute(arguments: JsonObject): String {
                calls++
                return "document"
            }
        }
        val edits = object : ToolApprover {
            override suspend fun approve(toolCallId: String) = true
            override suspend fun decide(toolCallId: String) =
                ToolDecision(true, editedInput = buildJsonObject { put("id", "other") })
        }
        val target = buildJsonObject { put("id", "selected") }
        assertTrue(runCatching { tool.executePlannedRead("r", target, edits, { true }) {} }.isFailure)
        var valid = true
        assertTrue(runCatching {
            tool.executePlannedRead("s", target, ToolApprover { true }, { valid }) {
                if (it is ChatEvent.ToolApproved) valid = false
            }
        }.isFailure)
        assertEquals(0, calls)
        var saved = false
        val receipt = tool.executePlannedRead("t", target, ToolApprover { true }, { true }) {
            if (it is ChatEvent.ToolOutput && !it.preliminary) saved = true
        }
        assertTrue(saved)
        assertEquals("document", receipt)
        assertEquals(1, calls)
    }

    @Test fun deniedRevisionCannotReplacePendingDependencies() = runBlocking<Unit> {
        var granted = true
        val goal = store("start").prepareGoal({ granted }, { it.steps == draft.steps }, verify) { draft }
        assertTrue(runCatching { goal.revise(independent) }.isFailure)
        granted = false
        assertTrue(runCatching { goal.execute(1, 1) { "proof" } }.isFailure)
        assertTrue(runCatching { goal.revise(draft) }.isFailure)
        assertEquals(GoalStepState.BLOCKED, open().progress().last().state)
    }

    @Test fun competingCreatorCannotOverwriteAClaim() = runBlocking<Unit> {
        val waiting = CompletableDeferred<Unit>()
        val submit = CompletableDeferred<Unit>()
        val late = async {
            runCatching {
                store("late").prepareGoal({ true }, { true }, verify) {
                    waiting.complete(Unit)
                    submit.await()
                    independent
                }
            }
        }
        waiting.await()
        val winner = open()
        val run = winner.execute(1, 1) { null }.progress.first().runId
        submit.complete(Unit)
        assertTrue(late.await().isFailure)
        assertEquals(run, store("probe").executionFor("a"))
        assertEquals(setOf("a"), open().draft.steps.last().dependsOn)
        assertTrue(runCatching { store("edit").set(listOf(PlanItem("x", "replace"))) }.isFailure)
    }

    @Test fun edgeOnlyChangeFencesOldCoordinatorAndConflictsAreAtomic() = runBlocking<Unit> {
        val old = open()
        val current = old.revise(independent)
        assertTrue(runCatching { old.execute(1, 2) { error("stale worker") } }.isFailure)
        current.execute(1, 2) { null }
        val before = current.progress()
        assertTrue(runCatching { current.revise(draft) }.isFailure)
        assertEquals(before.map { it.runId }, open().progress().map { it.runId })
        assertEquals(independent.steps, open().draft.steps)
    }

    @Test fun missedCommitIsReconciledAndOnlyTheExactOwnerCanBeRetried() = runBlocking<Unit> {
        val first = open().execute(1, 2) { null }.progress.first()
        val resumed = store("next").prepareGoal({ true }, { true }, verify) { error("must not replan") }
        assertTrue(runCatching { resumed.reconcile { _, _ -> "not-a-receipt" } }.isFailure)
        assertTrue(resumed.execute(1, 2, mapOf("a" to "wrong")) { error("stale") }.outcomes.isEmpty())
        resumed.reconcile { id, run ->
            assertEquals("a", id)
            assertEquals(first.runId, run)
            "proof-$run"
        }
        val blocked = resumed.execute(1, 1) { null }.progress.last()
        val result = open().execute(1, 1, mapOf("b" to blocked.runId)) { job ->
            assertEquals(first.runId, job.inputs.single().runId)
            assertNotEquals(blocked.runId, job.runId)
            "proof-${job.runId}"
        }
        assertTrue(result.completed)
    }

    @Test fun legacyStepsNeedHostDependenciesAndReapproval() = runBlocking<Unit> {
        store("legacy").set(draft.toPlanItems())
        assertTrue(runCatching { open() }.isFailure)
        store("next").prepareGoal({ true }, { true }, verify, { draft }) { error("existing") }
        assertEquals(GoalStepState.BLOCKED, open().progress().last().state)
        assertTrue(runCatching {
            store("revoked").prepareGoal({ true }, { false }, verify) { error("existing") }
        }.isFailure)
    }

    @Test fun rejectedOrRevokedProposalCannotWriteAndUsageIsForwarded() = runBlocking<Unit> {
        var allowed = true
        var usage = 0
        val model = ChatBackend { flow {
            emit(ChatEvent.TextDelta("id", "draft"))
            emit(ChatEvent.Usage(2, 3))
            emit(ChatEvent.Finish)
        } }
        assertTrue(runCatching {
            store("seed").prepareGoal({ allowed }, { true }, verify) {
                model.propose("goal", { allowed }, { usage += it.outputTokens }) {
                    allowed = false
                    draft
                }
            }
        }.isFailure)
        assertEquals(3, usage)
        assertTrue(store("probe").get().isEmpty())
        assertTrue(runCatching { store("seed").prepareGoal({ true }, { false }, verify) { draft } }.isFailure)
        assertTrue(store("probe").get().isEmpty())
    }

    @Test fun resumedCandidatesCountAgainstLimitAndDoNotRepeatReview() = runBlocking<Unit> {
        val seen = mutableListOf<String>()
        val result = reviewCandidates(listOf("a", "a", "b", "c"), 2, { true },
            recover = { if (it == "a") CandidateReview(ReviewDecision.NEXT, it) else null },
            beforeNext = { _, _ -> error("already saved or last") },
        ) {
            seen += it
            CandidateReview(ReviewDecision.NEXT, it)
        }
        assertEquals(listOf("b"), seen)
        assertEquals(ReviewDecision.NEXT, result?.decision)
        assertEquals("b", result?.value)
    }

    @Test fun stopDenialAndRevocationNeverTryAnotherCandidate() = runBlocking<Unit> {
        for (mode in listOf("stop", "deny", "revoke", "cancel")) {
            var allowed = true
            var attempts = 0
            val result = runCatching {
                reviewCandidates(listOf("a", "b"), 2, { allowed }) {
                    attempts++
                    if (mode == "cancel") throw kotlinx.coroutines.CancellationException()
                    if (mode == "deny") error("denied")
                    if (mode == "revoke") allowed = false
                    CandidateReview(if (mode == "stop") ReviewDecision.STOP else ReviewDecision.NEXT, it)
                }
            }
            assertEquals(1, attempts)
            assertEquals(mode == "stop", result.isSuccess)
            if (mode == "cancel") assertTrue(result.exceptionOrNull() is kotlinx.coroutines.CancellationException)
        }
    }
}
