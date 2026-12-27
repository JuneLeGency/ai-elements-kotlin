package dev.ai.elements.harness.planning

import dev.ai.elements.harness.planning.TaskPlanStore.Step
import java.util.UUID

/** Derived from the host's approved plan, current writers and live evidence. */
enum class GoalStepState { BLOCKED, READY, RUNNING, VERIFIED, NEEDS_REVIEW, CANCELLED }

/** Only ACQUIRED denotes a new transfer. No outcome starts a task. */
enum class ClaimTransfer { ACQUIRED, ALREADY_ACQUIRED, REJECTED }

/** A local view. A model's [PlanItem.status] alone cannot make a step [GoalStepState.VERIFIED]. */
data class GoalStepProgress(val item: PlanItem, val runId: String, val state: GoalStepState)

/** Payload-free outcome of [GoalPlan.replan]. No step contents, evidence, or secrets are retained. */
data class GoalReplanResult(
    val applied: Boolean,
    val preservedStepIds: List<String>,
    val invalidatedStepIds: List<String>,
    val addedStepIds: List<String>,
    val removedStepIds: List<String>,
    val activeConflictIds: List<String>,
)

/**
 * Host-approved dependencies for a [TaskPlanStore]. Seed the store with [steps] once and
 * supply the same approved definition on restart. Keep approval data outside model tools.
 * Independent steps can run concurrently. A new upstream completion invalidates earlier
 * downstream work even when the underlying text is identical.
 *
 * [verify] receives the approved step ID, its owning run and an opaque evidence reference.
 * Bind it to one account and goal, checking the actual result and current permission.
 * It runs under the plan lock on IO and must be quick, side-effect free and non-reentrant.
 * No execution, external I/O or permission grant is implied by a successful claim.
 */
class GoalPlan(
    steps: List<PlanItem>,
    prerequisites: Map<String, Set<String>>,
    private val verify: (stepId: String, runId: String, reference: String) -> Boolean,
) {
    private val approved = steps.associateBy { it.id }
    private val parents = approved.keys.associateWith { prerequisites[it].orEmpty().toSet() }
    private val order: List<String>

    init {
        require(approved.isNotEmpty() && approved.size == steps.size &&
            steps.all { it.id.isNotBlank() && it.content.isNotBlank() && it.status == TaskStatus.PENDING })
        require(approved.keys.containsAll(prerequisites.keys))
        val children = mutableMapOf<String, MutableList<String>>()
        val count = parents.mapValues { it.value.size }.toMutableMap()
        for ((child, inputs) in parents) for (parent in inputs) {
            require(parent in approved) { "Unknown prerequisite" }
            children.getOrPut(parent) { mutableListOf() }.add(child)
        }
        val ready = ArrayDeque(count.filterValues { it == 0 }.keys)
        order = buildList {
            while (ready.isNotEmpty()) {
                val step = ready.removeFirst()
                add(step)
                for (child in children[step].orEmpty()) {
                    val left = count.getValue(child) - 1
                    count[child] = left
                    if (left == 0) ready.addLast(child)
                }
            }
        }
        require(order.size == steps.size) { "Cyclic goal dependencies" }
    }

    /** Returns the approved order. A changed plan definition requires host review. */
    suspend fun progress(store: TaskPlanStore): List<GoalStepProgress> = store.evaluate { rows, _ ->
        val state = evaluate(rows)
        null to approved.keys.map { id ->
            val (step, status) = state.getValue(id)
            GoalStepProgress(step.item, step.runId, status)
        }
    }

    /**
     * Claim a ready step using a fresh run ID on [store]. Only one contender wins.
     * A restored RUNNING step needs reconciliation with its owner, never automatic resubmission.
     */
    suspend fun claim(store: TaskPlanStore, stepId: String, expectedWriter: String): Boolean =
        store.evaluate { rows, run ->
            val state = evaluate(rows)
            val (step, status) = state[stepId] ?: return@evaluate null to false
            if (status != GoalStepState.READY || step.runId != expectedWriter || run == expectedWriter || run in step.priorOwners) {
                return@evaluate null to false
            }
            val inputs = parents.getValue(stepId).associateWith { requireNotNull(state.getValue(it).first.stamp) }
            step.copy(item = step.item.copy(status = TaskStatus.IN_PROGRESS), runId = run, inputs = inputs) to true
        }

    /**
     * Commit the result of the claiming run only. Repeating the same verified evidence is
     * harmless. Never pass raw tool output or secrets as [reference].
     */
    suspend fun complete(store: TaskPlanStore, stepId: String, reference: String): Boolean {
        require(reference.isNotBlank())
        return store.evaluate { rows, run ->
            val (step, status) = evaluate(rows)[stepId] ?: return@evaluate null to false
            if (step.runId != run) return@evaluate null to false
            if (status == GoalStepState.VERIFIED) return@evaluate null to (step.evidence == reference)
            if (status != GoalStepState.RUNNING || !verify(stepId, run, reference)) return@evaluate null to false
            step.copy(item = step.item.copy(status = TaskStatus.COMPLETED), evidence = reference,
                stamp = UUID.randomUUID().toString()) to true
        }
    }

    /**
     * Atomically claim the first ready step in the approved order. Use a fresh store run ID
     * for each execution. A null result may indicate blocked or running work, not completion.
     */
    suspend fun claimNext(store: TaskPlanStore): GoalStepProgress? =
        claimDispatch(store, emptySet(), emptyMap()) { true }?.let {
            GoalStepProgress(it.item, it.runId, GoalStepState.RUNNING)
        }

    /**
     * Transfer an interrupted claim to a fresh execution, preserving its exact input stamps.
     * The host must verify the old worker has stopped, authorization is current and repeating
     * the operation is safe. Never retry an uncertain write. If a receipt exists, reconcile it
     * with [complete] on the original run instead. This operation starts no worker.
     */
    suspend fun retryInterrupted(
        store: TaskPlanStore,
        stepId: String,
        expectedRunId: String,
        confirmedSafeToRetry: Boolean,
    ): Boolean = transfer(store, stepId, expectedRunId, null, confirmedSafeToRetry) == ClaimTransfer.ACQUIRED

    /**
     * Resume the *same* handoff after a process exit between plan transfer and queue admission.
     * Persist a fresh, opaque operation ID in the host before calling. Supply the same ID, old
     * writer and new writer on reopen. Recheck authorization and retry safety every time.
     * ALREADY_ACQUIRED requires queue/receipt reconciliation, never unconditional redispatch.
     */
    suspend fun transferInterrupted(
        store: TaskPlanStore,
        stepId: String,
        expectedRunId: String,
        operationId: String,
        confirmedSafeToRetry: Boolean,
    ): ClaimTransfer {
        require(operationId.isNotBlank())
        return transfer(store, stepId, expectedRunId, operationId, confirmedSafeToRetry)
    }

    private suspend fun transfer(
        store: TaskPlanStore,
        stepId: String,
        expectedRunId: String,
        operationId: String?,
        confirmed: Boolean,
    ): ClaimTransfer {
        if (!confirmed) return ClaimTransfer.REJECTED
        return store.evaluate { rows, run ->
            val (step, status) = evaluate(rows)[stepId] ?: return@evaluate null to ClaimTransfer.REJECTED
            if (status != GoalStepState.RUNNING) return@evaluate null to ClaimTransfer.REJECTED
            if (step.runId == run && operationId != null && step.transferId == operationId &&
                step.priorOwners.lastOrNull() == expectedRunId) {
                return@evaluate null to ClaimTransfer.ALREADY_ACQUIRED
            }
            if (step.runId != expectedRunId || rows.any { it.runId == run || run in it.priorOwners } ||
                operationId != null && rows.any { it.transferId == operationId }) {
                return@evaluate null to ClaimTransfer.REJECTED
            }
            step.copy(runId = run, priorOwners = step.priorOwners + step.runId, transferId = operationId) to
                ClaimTransfer.ACQUIRED
        }
    }

    /**
     * Reopen only completed reads whose evidence or dependency stamps are no longer valid.
     * The host supplies a current, explicit allow-list of safe-to-repeat steps. Returns their
     * IDs in dependency order, empty for no work, or null when the entire change needs review.
     * Nothing is dispatched here. Use fresh execution IDs and recheck grants on admission.
     */
    suspend fun refreshInvalidatedReads(store: TaskPlanStore, approvedReadSteps: Set<String>): List<String>? {
        val allowed = approvedReadSteps.toSet()
        return store.replaceAll { rows, revision ->
            val state = evaluate(rows)
            val invalid = order.filter { state.getValue(it).second == GoalStepState.NEEDS_REVIEW }
            if (invalid.isEmpty()) return@replaceAll null to emptyList()
            if (rows.any { it.runId == revision || revision in it.priorOwners } || invalid.any { id ->
                    val step = state.getValue(id).first
                    id !in allowed || step.item.status != TaskStatus.COMPLETED || step.stamp == null
                }) return@replaceAll null to null
            val reset = invalid.toSet()
            rows.map { step ->
                if (step.item.id !in reset) step else Step(
                    step.item.copy(status = TaskStatus.PENDING), revision,
                    priorOwners = step.priorOwners + step.runId, parents = step.parents,
                )
            } to invalid
        }
    }

    internal suspend fun ownsCurrentInputs(store: TaskPlanStore, id: String): Boolean =
        store.evaluate { rows, run ->
            val (step, status) = evaluate(rows).getValue(id)
            null to (step.runId == run && status == GoalStepState.RUNNING)
        }

    /** Snapshot direct input receipts in the same transaction that selects the new owner. */
    internal suspend fun claimDispatch(
        store: TaskPlanStore,
        started: Set<String>,
        retries: Map<String, String>,
        authorized: (String) -> Boolean,
    ): GoalDispatch? = store.evaluate { rows, run ->
        val state = evaluate(rows)
        val id = approved.keys.firstOrNull { key ->
            val (step, status) = state.getValue(key)
            key !in started && (if (key in retries) {
                status == GoalStepState.RUNNING && retries[key] == step.runId
            } else status == GoalStepState.READY) && authorized(key)
        } ?: return@evaluate null to null
        if (rows.any { it.runId == run || run in it.priorOwners }) return@evaluate null to null
        val (old, status) = state.getValue(id)
        val inputs = parents.getValue(id).map { key ->
            val parent = state.getValue(key).first
            GoalInput(key, parent.runId, requireNotNull(parent.evidence))
        }
        val claimed = if (status == GoalStepState.RUNNING) {
            old.copy(runId = run, priorOwners = old.priorOwners + old.runId, transferId = null)
        } else {
            val stamps = parents.getValue(id).associateWith { requireNotNull(state.getValue(it).first.stamp) }
            old.copy(item = old.item.copy(status = TaskStatus.IN_PROGRESS), runId = run, inputs = stamps)
        }
        claimed to GoalDispatch(claimed.item, run, inputs)
    }

    private fun matchesDefinition(step: Step) =
        step.item.copy(status = TaskStatus.PENDING) == approved[step.item.id] &&
            (step.parents == null || step.parents == parents[step.item.id])

    internal fun inspect(rows: List<Step>): Map<String, GoalStepState> =
        evaluate(rows).mapValues { it.value.second }

    private fun evaluate(rows: List<Step>): Map<String, Pair<Step, GoalStepState>> {
        val byId = rows.associateBy { it.item.id }
        check(byId.keys == approved.keys && rows.all(::matchesDefinition)) {
            "The plan changed. Review the current steps before continuing."
        }
        val states = mutableMapOf<String, Pair<Step, GoalStepState>>()
        for (id in order) {
            val step = byId.getValue(id)
            val required = parents.getValue(id)
            val ready = required.all { states.getValue(it).second == GoalStepState.VERIFIED }
            val state = when {
                step.item.status == TaskStatus.CANCELLED -> GoalStepState.CANCELLED
                step.item.status == TaskStatus.PENDING -> if (ready) GoalStepState.READY else GoalStepState.BLOCKED
                !ready || step.inputs == null || step.inputs.keys != required ||
                    required.any { step.inputs[it] != byId.getValue(it).stamp } -> GoalStepState.NEEDS_REVIEW
                step.item.status == TaskStatus.IN_PROGRESS -> GoalStepState.RUNNING
                step.evidence != null && verify(id, step.runId, step.evidence) -> GoalStepState.VERIFIED
                else -> GoalStepState.NEEDS_REVIEW
            }
            states[id] = step to state
        }
        return states
    }

    /**
     * Safely evolve an approved plan across multi-day goal changes:
     * - Validates [revisedSteps] and [revisedPrerequisites] as an acyclic graph before touching disk.
     * - Preserves unchanged `COMPLETED` steps whose [revisedVerify] evidence still holds and whose
     *   prerequisites and stamps are unchanged, unchanged `IN_PROGRESS` steps whose prerequisite
     *   stamps still hold, and unchanged `CANCELLED` steps whose upstream graph is intact.
     * - Unchanged `PENDING` steps with intact upstream keep their prior writer without being reported
     *   in [GoalReplanResult.preservedStepIds] or [GoalReplanResult.invalidatedStepIds].
     * - Resets modified, upstream-invalidated, or unverified steps to `PENDING` (clearing old stamps).
     * - Refuses to apply (leaving [store] untouched) if any `IN_PROGRESS` step would be modified,
     *   removed, or invalidated; those opaque IDs are returned in [GoalReplanResult.activeConflictIds].
     */
    suspend fun replan(
        store: TaskPlanStore,
        revisedSteps: List<PlanItem>,
        revisedPrerequisites: Map<String, Set<String>>,
        revisedVerify: (stepId: String, runId: String, reference: String) -> Boolean = verify,
    ): GoalReplanResult = replanGuarded(store, revisedSteps, revisedPrerequisites, revisedVerify) { true }

    internal suspend fun replanGuarded(
        store: TaskPlanStore,
        revisedSteps: List<PlanItem>,
        revisedPrerequisites: Map<String, Set<String>>,
        revisedVerify: (stepId: String, runId: String, reference: String) -> Boolean,
        authorized: () -> Boolean,
    ): GoalReplanResult {
        val candidate = GoalPlan(revisedSteps, revisedPrerequisites, revisedVerify)
        return store.replaceAll { rows, revisionRun ->
            check(authorized())
            val oldById = rows.associateBy { it.item.id }
            check(oldById.keys == approved.keys && rows.all(::matchesDefinition)) {
                "The plan changed. Review the current steps before continuing."
            }
            val newById = candidate.approved
            val removedIds = approved.keys.filter { it !in newById }
            val addedIds = newById.keys.filter { it !in approved }
            val preserved = linkedSetOf<String>()
            val intact = mutableSetOf<String>()
            val invalidated = mutableListOf<String>()
            val conflicts = linkedSetOf<String>()

            for (id in removedIds) {
                if (oldById.getValue(id).item.status == TaskStatus.IN_PROGRESS) conflicts += id
            }

            val nextSteps = mutableMapOf<String, Step>()
            for (id in candidate.order) {
                val targetItem = newById.getValue(id)
                val old = oldById[id]
                if (old == null) {
                    nextSteps[id] = Step(targetItem, revisionRun)
                    continue
                }
                val oldDeps = parents[id].orEmpty()
                val newDeps = candidate.parents.getValue(id)
                val sameDef = old.item.content == targetItem.content &&
                    old.item.activeForm == targetItem.activeForm &&
                    oldDeps == newDeps
                val upstreamIntact = newDeps.all { it in intact }
                val inputsMatch = old.inputs != null &&
                    old.inputs.keys == oldDeps &&
                    newDeps.all { dep ->
                        val parentStamp = oldById[dep]?.stamp
                        dep in preserved && parentStamp != null && old.inputs[dep] == parentStamp
                    }
                val canKeep = sameDef && when (old.item.status) {
                    TaskStatus.COMPLETED -> inputsMatch &&
                        old.evidence != null && old.stamp != null &&
                        revisedVerify(id, old.runId, old.evidence)
                    TaskStatus.IN_PROGRESS -> inputsMatch
                    TaskStatus.CANCELLED -> upstreamIntact
                    TaskStatus.PENDING -> false
                }
                if (canKeep) {
                    preserved += id
                    intact += id
                    nextSteps[id] = old
                } else if (old.item.status == TaskStatus.PENDING && sameDef && upstreamIntact) {
                    intact += id
                    nextSteps[id] = old
                } else {
                    if (old.item.status == TaskStatus.IN_PROGRESS) conflicts += id
                    if (old.item.status != TaskStatus.PENDING || !sameDef) invalidated += id
                    nextSteps[id] = Step(targetItem, revisionRun)
                }
            }

            val summary = GoalReplanResult(
                applied = conflicts.isEmpty(),
                preservedStepIds = preserved.toList(),
                invalidatedStepIds = invalidated,
                addedStepIds = addedIds,
                removedStepIds = removedIds,
                activeConflictIds = conflicts.toList(),
            )
            if (conflicts.isNotEmpty()) null to summary
            else {
                check(authorized())
                val pinned = rows.any { it.parents != null }
                revisedSteps.map {
                    val next = nextSteps.getValue(it.id)
                    if (pinned) next.copy(parents = candidate.parents.getValue(it.id)) else next
                } to summary
            }
        }
    }
}
