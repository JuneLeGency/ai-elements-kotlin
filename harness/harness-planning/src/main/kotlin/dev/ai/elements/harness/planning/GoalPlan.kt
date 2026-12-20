package dev.ai.elements.harness.planning

import dev.ai.elements.harness.planning.TaskPlanStore.Step
import java.util.UUID

/** Derived from the host's approved plan, current writers and live evidence. */
enum class GoalStepState { BLOCKED, READY, RUNNING, VERIFIED, NEEDS_REVIEW, CANCELLED }

/** A local view. A model's [PlanItem.status] alone cannot make a step [GoalStepState.VERIFIED]. */
data class GoalStepProgress(val item: PlanItem, val runId: String, val state: GoalStepState)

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
            if (status != GoalStepState.READY || step.runId != expectedWriter || run == expectedWriter) {
                return@evaluate null to false
            }
            val inputs = parents.getValue(stepId).associateWith { requireNotNull(state.getValue(it).first.stamp) }
            Step(step.item.copy(status = TaskStatus.IN_PROGRESS), run, inputs) to true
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

    private fun evaluate(rows: List<Step>): Map<String, Pair<Step, GoalStepState>> {
        val byId = rows.associateBy { it.item.id }
        check(byId.keys == approved.keys && rows.all { it.item.copy(status = TaskStatus.PENDING) == approved[it.item.id] }) {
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
}
