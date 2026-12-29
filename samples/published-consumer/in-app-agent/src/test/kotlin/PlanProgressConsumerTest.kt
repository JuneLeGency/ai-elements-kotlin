package dev.ai.elements.samples.inappagent

import dev.ai.elements.core.agent.CalculatorTool
import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.chat.ToolApprover
import dev.ai.elements.harness.planning.GoalInterpreter
import dev.ai.elements.harness.planning.GoalAssessment
import kotlinx.coroutines.flow.flowOf
import dev.ai.elements.harness.planning.CandidateReview
import dev.ai.elements.harness.planning.GoalDraftStep
import dev.ai.elements.harness.planning.ReviewDecision
import dev.ai.elements.harness.planning.prepareGoal
import dev.ai.elements.harness.planning.reviewCandidates
import dev.ai.elements.harness.planning.ClaimTransfer
import dev.ai.elements.harness.planning.executeReady
import dev.ai.elements.harness.planning.GoalPlan
import dev.ai.elements.harness.planning.GoalPlanDraft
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

    @Test fun anExplicitLocalAlternativePreservesTheCriterion() = runBlocking<Unit> {
        val backup = object : dev.ai.elements.core.agent.AgentTool by CalculatorTool {
            override val name = "backup_math"
        }
        val answers = listOf("calculate", "backup_math").iterator()
        val model = ChatBackend {
            val call = """{"id":"x","tool":"${answers.next()}","arguments":{"expression":"6*7"},"criterion":"product","dependsOn":[]}"""
            flowOf(ChatEvent.TextDelta("proposal", """{"steps":[$call]}"""), ChatEvent.Finish)
        }
        val agent = GoalInterpreter(model, listOf(CalculatorTool, backup), { true }, {}, maxSteps = 2)
        val original = TaskPlanStore(files.root, "repair", "seed").prepareGoal(
            { true }, { true }, { _, run, ref -> run == ref },
        ) { requireNotNull(agent.begin("Multiply 6 by 7")) }
        val stopped = original.execute(1, 1) { null }.progress.single()
        val updated = requireNotNull(agent.replaceFailedRead("Multiply 6 by 7", original, stopped,
            setOf(backup.name), { _, _ -> null }) { read, _ -> read.criterion == "product" })
        assertEquals(listOf(stopped.runId), updated.priorExecutions(updated.progress().single()))
        assertEquals(backup.name, agent.read(updated.draft.steps.single()).tool)
        assertTrue(updated.execute(1, 1) { job ->
            val value = agent.execute(job, { it.tool == backup.name }, ToolApprover { false }) {}
            job.runId.takeIf { value == "42" }
        }.completed)
    }

    @Test fun publishedConsumerCanAppendAReadBoundToAnExistingReceipt() = runBlocking<Unit> {
        val answers = listOf("6*7", "42+8").iterator()
        val backend = ChatBackend {
            val expression = answers.next()
            val step = """{"id":"a","tool":"calculate","arguments":{"expression":"$expression"},"criterion":"evaluate","dependsOn":[]}"""
            flowOf(ChatEvent.TextDelta("proposal", """{"steps":[$step]}"""), ChatEvent.Finish)
        }
        val goal = "Get the product, then add eight"
        val agent = GoalInterpreter(backend, listOf(CalculatorTool), { true }, {}, maxSteps = 2)
        val receipts = mutableMapOf<String, String>()
        val original = TaskPlanStore(files.root, "relay", "seed").prepareGoal(
            { true }, { it.steps.size <= 2 }, { _, run, ref -> ref == run && run in receipts },
        ) { requireNotNull(agent.begin(goal)) }
        suspend fun work(job: dev.ai.elements.harness.planning.GoalDispatch): String {
            receipts[job.runId] = requireNotNull(agent.execute(job, { true }, ToolApprover { false }) {})
            return job.runId
        }
        val first = original.execute(1, 1, worker = ::work).progress.single()
        val next = requireNotNull(agent.advance(goal, original, excerpt = { _, run -> receipts[run] }) { action, facts ->
            action.arguments.getValue("expression").toString() == "\"${facts.getValue("a")}+8\""
        })
        val result = next.execute(1, 2) { job ->
            assertEquals(first.runId, job.inputs.single().reference)
            work(job)
        }
        assertTrue(result.completed)
        assertEquals("50", receipts.getValue(result.progress.last().runId))
        assertEquals(2, receipts.size)
    }

    @Test fun interpretAndAssessOnlyPublishedReads() = runBlocking<Unit> {
        val goal = "Multiply 9 by 5"
        val proposed = """{"steps":[{"id":"a","tool":"calculate","arguments":{"expression":"9*5"},"criterion":"product","dependsOn":[]}]}"""
        val answers = listOf(proposed, "SUPPORTED").iterator()
        val model = ChatBackend { flowOf(ChatEvent.TextDelta("result", answers.next()), ChatEvent.Finish) }
        val agent = GoalInterpreter(model, listOf(CalculatorTool), { true }, {})
        var receipt: String? = null
        val flow = TaskPlanStore(files.root, "multiply", "first").prepareGoal({ true },
            { draft -> agent.read(draft.steps.single()).tool == "calculate" },
            { _, run, ref -> ref == run && receipt == "45" },
        ) { requireNotNull(agent.interpret(goal)) }
        assertTrue(flow.execute(1, 1) { job ->
            receipt = agent.execute(job, { it.arguments.toString() == """{"expression":"9*5"}""" }, ToolApprover { false }) {}
            job.runId
        }.completed)
        assertEquals(GoalAssessment.SUPPORTED, agent.assess(goal, flow, { _, _ -> receipt }) { it["a"] == "45" })
    }

    @Test fun workflowReopensFromPublishedArtifactWithoutDemoOrRuntime() = runBlocking<Unit> {
        fun store(run: String) = TaskPlanStore(files.root, "inspection", run)
        val draft = GoalPlanDraft(listOf(GoalDraftStep("read", "inspect"),
            GoalDraftStep("report", "summarize", setOf("read"))))
        val verify = { _: String, run: String, ref: String -> run == ref }
        val work = store("first").prepareGoal({ true }, { it.steps == draft.steps }, verify) { draft }
        val interrupted = work.execute(1, 1) { null }.progress.first()
        val restored = store("next").prepareGoal({ true }, { it.steps == draft.steps }, verify) {
            error("plan already stored")
        }
        restored.reconcile { _, run -> run.takeIf { it == interrupted.runId } }
        val result = restored.execute(1, 1) { job ->
            assertEquals(interrupted.runId, job.inputs.single().reference)
            val selected = reviewCandidates(listOf("empty", "usable"), 2, { true }) { item ->
                CandidateReview(if (item == "empty") ReviewDecision.NEXT else ReviewDecision.ACCEPT, item)
            }
            assertEquals(ReviewDecision.ACCEPT, selected?.decision)
            job.runId
        }
        assertTrue(result.completed)
    }

    @Test fun verifiedForkJoinsFromPublishedCoordinates() = runBlocking<Unit> {
        val items = listOf("rail", "hotel", "net").map { PlanItem(it, "verify $it") }
        val store = TaskPlanStore(files.root, "trip", "seed")
        store.set(items)
        val goal = GoalPlan(items, mapOf("net" to setOf("rail", "hotel"))) { id, _, ref -> ref == "proof-$id" }
        val result = goal.executeReady(store, 2, 3, stillAuthorized = { true }) { job ->
            if (job.item.id == "net") {
                assertEquals(setOf("proof-rail", "proof-hotel"), job.inputs.map { it.reference }.toSet())
            }
            "proof-${job.item.id}"
        }
        assertTrue(result.completed)
        assertEquals(3, result.outcomes.size)
    }

    @Test fun onlyConfirmedRecoveryCanReplaceTheActiveOwner() = runBlocking<Unit> {
        val items = listOf(PlanItem("rail", "estimate fare"), PlanItem("trip", "total cost"))
        val goal = GoalPlan(items, mapOf("trip" to setOf("rail"))) { _, _, reference -> reference == "verified" }
        fun plan(run: String) = TaskPlanStore(files.root, "trip", run)
        plan("seed").set(items)
        val claimed = requireNotNull(goal.claimNext(plan("first")))
        assertEquals("rail", claimed.item.id)
        assertNull(goal.claimNext(plan("second")))
        assertFalse(goal.retryInterrupted(plan("replacement"), "rail", claimed.runId, false))
        assertTrue(goal.retryInterrupted(plan("replacement"), "rail", claimed.runId, true))
        assertFalse(goal.complete(plan("first"), "rail", "verified"))
        assertTrue(goal.complete(plan("replacement"), "rail", "verified"))
        assertEquals("trip", goal.claimNext(plan("last"))?.item?.id)
    }

    @Test fun transferCanBeReconciledAfterReopeningThePlan() = runBlocking<Unit> {
        val items = listOf(PlanItem("read", "read notes"))
        fun plan(run: String) = TaskPlanStore(files.root, "goal", run)
        fun goal() = GoalPlan(items, emptyMap()) { _, _, _ -> false }
        plan("seed").set(items)
        assertTrue(goal().claim(plan("old"), "read", "seed"))
        assertEquals(ClaimTransfer.ACQUIRED, goal().transferInterrupted(plan("new"), "read", "old", "wake", true))
        assertEquals(ClaimTransfer.ALREADY_ACQUIRED, goal().transferInterrupted(plan("new"), "read", "old", "wake", true))
        assertEquals(ClaimTransfer.REJECTED, goal().transferInterrupted(plan("new"), "read", "old", "wake", false))
    }

    @Test fun expiredEvidenceReopensOnlyApprovedWork() = runBlocking<Unit> {
        val item = PlanItem("read", "read notes")
        var current = true
        val goal = GoalPlan(listOf(item), emptyMap()) { _, _, _ -> current }
        fun plan(run: String) = TaskPlanStore(files.root, "goal", run)
        plan("seed").set(listOf(item))
        assertTrue(goal.claim(plan("reader"), "read", "seed"))
        assertTrue(goal.complete(plan("reader"), "read", "receipt"))
        current = false
        assertNull(goal.refreshInvalidatedReads(plan("revision"), emptySet()))
        assertEquals(listOf("read"), goal.refreshInvalidatedReads(plan("revision"), setOf("read")))
    }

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

    @Test fun replanPreservesVerifiedWorkAndRejectsActiveConflicts() = runBlocking<Unit> {
        val v1 = listOf(PlanItem("read", "read notes"), PlanItem("write", "prepare draft"))
        val deps1 = mapOf("write" to setOf("read"))
        val facts = mutableSetOf<Triple<String, String, String>>()
        val goal = GoalPlan(v1, deps1) { s, r, ref -> Triple(s, r, ref) in facts }
        fun plan(run: String) = TaskPlanStore(files.root, "replan-goal", run)
        plan("seed").set(v1)
        assertTrue(goal.claim(plan("r1"), "read", "seed"))
        facts.add(Triple("read", "r1", "ok"))
        assertTrue(goal.complete(plan("r1"), "read", "ok"))
        assertTrue(goal.claim(plan("w1"), "write", "seed"))

        val v2 = listOf(PlanItem("read", "read notes"), PlanItem("write", "revise draft"), PlanItem("send", "send draft"))
        val deps2 = mapOf("write" to setOf("read"), "send" to setOf("write"))
        val blocked = goal.replan(plan("replan-1"), v2, deps2)
        assertFalse(blocked.applied)
        assertEquals(listOf("write"), blocked.activeConflictIds)

        facts.add(Triple("write", "w1", "ok"))
        assertTrue(goal.complete(plan("w1"), "write", "ok"))
        val applied = goal.replan(plan("replan-2"), v2, deps2)
        assertTrue(applied.applied)
        assertEquals(listOf("read"), applied.preservedStepIds)
        assertEquals(listOf("write"), applied.invalidatedStepIds)
        assertEquals(listOf("send"), applied.addedStepIds)
    }

    @Test fun draftPlanRequiresHostApprovalAndReplanApprovedWorks() = runBlocking<Unit> {
        val draft = GoalPlanDraft.parseJson(
            """{"steps":[{"id":"read","content":"Read"},{"id":"write","content":"Write","dependsOn":["read"],"status":"completed"}]}""",
        )
        assertTrue(draft.toPlanItems().all { it.status == TaskStatus.PENDING })
        assertTrue(runCatching { draft.approve(approvedByHost = false) { _, _, _ -> true } }.isFailure)
        val facts = mutableSetOf<Triple<String, String, String>>()
        val verify = { s: String, r: String, ref: String -> Triple(s, r, ref) in facts }
        val plan = draft.approve(approvedByHost = true, verify = verify)
        val seed = TaskPlanStore(files.root, "draft-goal", "seed")
        seed.set(draft.toPlanItems())
        assertTrue(plan.claim(TaskPlanStore(files.root, "draft-goal", "r1"), "read", "seed"))
        facts.add(Triple("read", "r1", "ok"))
        assertTrue(plan.complete(TaskPlanStore(files.root, "draft-goal", "r1"), "read", "ok"))
        val revised = GoalPlanDraft.parseJson(
            """{"steps":[{"id":"read","content":"Read"},{"id":"write","content":"Write","dependsOn":["read"]},{"id":"review","content":"Review","dependsOn":["write"]}]}""",
        )
        val res = revised.replanApproved(plan, seed, approvedByHost = true, revisedVerify = verify)
        assertTrue(res.applied)
        assertEquals(listOf("read"), res.preservedStepIds)
        assertEquals(listOf("review"), res.addedStepIds)
    }
}
