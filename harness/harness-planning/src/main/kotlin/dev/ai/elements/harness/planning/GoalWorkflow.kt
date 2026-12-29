package dev.ai.elements.harness.planning

import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.harness.runHeadless
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.onEach

/**
 * Request one candidate from a host-bound, tool-free model. [decode] must validate untrusted text.
 * No plan store, permission, or execution is implied. Usage stays in the caller's accounting scope.
 */
suspend fun <T> ChatBackend.propose(
    prompt: String,
    authorized: () -> Boolean,
    onUsage: suspend (ChatEvent.Usage) -> Unit,
    decode: (String) -> T,
): T {
    require(prompt.isNotBlank())
    currentCoroutineContext().ensureActive()
    check(authorized())
    val guarded = ChatBackend { history ->
        stream(history).onEach { event ->
            if (event is ChatEvent.Usage) onUsage(event)
            check(authorized())
        }
    }
    val candidate = runHeadless(guarded, prompt)
    check(authorized())
    val result = decode(candidate.text)
    currentCoroutineContext().ensureActive()
    check(authorized())
    return result
}

private fun GoalPlanDraft.snapshot() = GoalPlanDraft(steps.map { it.copy(dependsOn = it.dependsOn.toSet()) }, source)

/**
 * Open one durable graph, asking [plan] only if absent. [approve] checks both new and restored
 * definitions. [legacy] must reconstruct an older store's dependencies from trusted host state.
 * Concurrent creators may both propose, but only one definition wins. A loser must reopen.
 * Keep [authorized] and [verify] fast, non-blocking and non-reentrant. Never put secrets in steps.
 */
suspend fun TaskPlanStore.prepareGoal(
    authorized: () -> Boolean,
    approve: (GoalPlanDraft) -> Boolean,
    verify: (stepId: String, runId: String, reference: String) -> Boolean,
    legacy: ((List<PlanItem>) -> GoalPlanDraft)? = null,
    plan: suspend () -> GoalPlanDraft,
): GoalWorkflow {
    check(authorized())
    val original = evaluate { rows, _ -> null to rows }
    val items = original.map { it.item.copy(status = TaskStatus.PENDING) }
    val proposed = when {
        original.isEmpty() -> plan()
        original.all { it.parents == null } -> requireNotNull(legacy) { "Legacy plan needs its approved dependencies" }(items.toList())
        else -> GoalPlanDraft(original.map {
            GoalDraftStep(it.item.id, it.item.content, requireNotNull(it.parents), it.item.activeForm)
        }, "restored")
    }.snapshot()
    check(items.isEmpty() || proposed.toPlanItems() == items)
    check(authorized() && approve(proposed.snapshot()))
    currentCoroutineContext().ensureActive()
    replaceAll { rows, writer ->
        check(authorized() && rows == original) { "Plan or authorization changed while preparing" }
        val next = when {
            rows.isEmpty() -> proposed.toPlanItems().mapIndexed { i, item ->
                TaskPlanStore.Step(item, writer, parents = proposed.steps[i].dependsOn)
            }
            rows.first().parents == null -> rows.mapIndexed { i, row ->
                val parents = proposed.steps[i].dependsOn
                check(row.inputs == null || row.inputs.keys == parents)
                row.copy(parents = parents)
            }
            else -> null
        }
        next to Unit
    }
    return GoalWorkflow(this, proposed, authorized, approve, verify)
}

/**
 * A host-approved definition over a [TaskPlanStore]. Run one coordinator per task.
 * Planner, worker and receipt I/O run outside store locks. External work is not transactional
 * with the plan file: reconcile a durable receipt before explicitly retrying a safe read.
 */
class GoalWorkflow internal constructor(
    private val store: TaskPlanStore,
    private val definition: GoalPlanDraft,
    private val authorized: () -> Boolean,
    private val approve: (GoalPlanDraft) -> Boolean,
    private val verify: (String, String, String) -> Boolean,
) {
    private val graph = definition.approve(true) { id, run, ref -> authorized() && verify(id, run, ref) }
    val draft: GoalPlanDraft get() = definition.snapshot()

    suspend fun progress(): List<GoalStepProgress> {
        check(authorized())
        return graph.progress(store).also { check(authorized()) }
    }

    /**
     * Historical execution IDs of this exact current step, oldest first. They identify
     * receipts for auditing only. They cannot complete the step or authorize another call.
     * Reopen the workflow after any concurrent change.
     */
    suspend fun priorExecutions(step: GoalStepProgress): List<String> {
        val row = snapshotRows().single { it.item.id == step.item.id }
        check(row.item == step.item && row.runId == step.runId && authorized()) { "Stale execution" }
        return row.priorOwners.toList()
    }

    internal suspend fun snapshotRows(): List<TaskPlanStore.Step> =
        store.evaluate { rows, _ ->
            check(authorized())
            graph.inspect(rows)
            null to rows
        }

    /** Install one dependent read, or retire the exact owner of a confirmed failed read. */
    internal suspend fun changeRead(
        original: List<TaskPlanStore.Step>,
        step: GoalDraftStep,
        failed: GoalStepProgress?,
        stillValid: () -> Boolean,
    ): GoalWorkflow {
        val revised = if (failed == null) definition.steps + step
            else definition.steps.map { if (it.id == failed.item.id) step else it }
        val next = GoalPlanDraft(revised, "continuation").snapshot()
        check(authorized() && approve(next.snapshot()))
        currentCoroutineContext().ensureActive()
        store.replaceAll { rows, writer ->
            check(rows == original && authorized() && stillValid()) { "Stale continuation" }
            val state = graph.inspect(rows)
            check(step.dependsOn.all { state.getValue(it) == GoalStepState.VERIFIED })
            val item = next.toPlanItems().single { it.id == step.id }
            val replacement = if (failed == null) {
                check(state.values.all { it == GoalStepState.VERIFIED })
                rows + TaskPlanStore.Step(item, writer, parents = step.dependsOn)
            } else {
                check(state.getValue(step.id) == GoalStepState.RUNNING)
                rows.map { old ->
                    if (old.item.id != step.id) old else {
                        check(old.runId == failed.runId && old.item == failed.item && old.parents == step.dependsOn)
                        check(old.priorOwners.isEmpty() && old.evidence == null)
                        TaskPlanStore.Step(item, java.util.UUID.randomUUID().toString(),
                            priorOwners = listOf(old.runId), parents = step.dependsOn)
                    }
                }
            }
            check(authorized() && stillValid())
            replacement to Unit
        }
        return GoalWorkflow(store, next, authorized, approve, verify)
    }

    /** Adopt only a verified receipt from the exact interrupted owner. No new dispatch. */
    suspend fun reconcile(receipt: suspend (stepId: String, runId: String) -> String?): List<GoalStepProgress> {
        for (step in progress()) {
            if (step.state != GoalStepState.RUNNING) continue
            check(authorized())
            val ref = receipt(step.item.id, step.runId) ?: continue
            currentCoroutineContext().ensureActive()
            check(authorized() && graph.complete(store.forExecution(step.runId), step.item.id, ref))
        }
        return progress()
    }

    /** Replace the graph atomically. A conflict leaves the old definition and all owners intact. */
    suspend fun revise(proposal: GoalPlanDraft): GoalWorkflow {
        val next = proposal.snapshot()
        check(authorized() && approve(next.snapshot()))
        currentCoroutineContext().ensureActive()
        val outcome = graph.replanGuarded(store, next.toPlanItems(), next.prerequisites(),
            { id, run, ref -> authorized() && verify(id, run, ref) }, authorized)
        check(outcome.applied) { "Revision conflicts with active work" }
        return GoalWorkflow(store, next, authorized, approve, verify)
    }

    /** Only exact step-to-old-owner entries in [approvedReadRetries] can transfer a running claim. */
    suspend fun execute(
        parallelism: Int,
        maxSteps: Int,
        approvedReadRetries: Map<String, String> = emptyMap(),
        worker: suspend (GoalDispatch) -> String?,
    ): GoalExecution {
        check(authorized())
        val result = graph.executeReady(store, parallelism, maxSteps, approvedReadRetries, { authorized() }, worker)
        currentCoroutineContext().ensureActive()
        check(authorized())
        return result
    }
}
