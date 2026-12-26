package dev.ai.elements.harness.planning

import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.selects.select

/** An opaque reference to a verified direct prerequisite. Resolve it within the original scope. */
class GoalInput internal constructor(val stepId: String, val runId: String, val reference: String)

/** One durable claim. The host chooses the executor, capabilities and budget for this step. */
class GoalDispatch internal constructor(
    val item: PlanItem,
    val runId: String,
    val inputs: List<GoalInput>,
)

/** A failed or uncertain claim remains owned until reconciled. No exception text is retained. */
enum class GoalDispatchOutcome { VERIFIED, FAILED, UNVERIFIED, AUTHORIZATION_CHANGED }

/** [outcomes] covers this invocation only. [progress] rechecks the whole graph at return time. */
class GoalExecution internal constructor(
    val outcomes: Map<String, GoalDispatchOutcome>,
    val progress: List<GoalStepProgress>,
) {
    val completed: Boolean get() = progress.isNotEmpty() && progress.all { it.state == GoalStepState.VERIFIED }
}

/**
 * Run ready steps of an approved plan, up to [parallelism] at once and [maxSteps] total per call.
 * The host enforces global limits, checks authority at actual tool dispatch, and returns an opaque
 * receipt reference. Only [GoalPlan.complete] can release dependants. No model or tool runs under
 * the plan lock. [stillAuthorized] must be fast, non-blocking and non-reentrant.
 *
 * An ordinary worker failure does not cancel independent work. Cancellation propagates. Reopening
 * never resubmits a running step unless [approvedReadRetries] binds its ID to its exact old owner.
 * Supply that approval only after checking the old worker stopped, no usable receipt exists and
 * replay is safe. Unknown writes require reconciliation. Use one coordinator per goal.
 */
suspend fun GoalPlan.executeReady(
    store: TaskPlanStore,
    parallelism: Int,
    maxSteps: Int,
    approvedReadRetries: Map<String, String> = emptyMap(),
    stillAuthorized: (stepId: String) -> Boolean,
    execute: suspend (GoalDispatch) -> String?,
): GoalExecution = coroutineScope {
    require(parallelism > 0 && maxSteps > 0)
    val retries = approvedReadRetries.toMap()
    fun allowed(id: String): Boolean = try {
        stillAuthorized(id)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        false
    }
    val started = linkedSetOf<String>()
    val active = linkedMapOf<String, Deferred<GoalDispatchOutcome>>()
    val outcomes = linkedMapOf<String, GoalDispatchOutcome>()
    while (true) {
        while (active.size < parallelism && started.size < maxSteps) {
            currentCoroutineContext().ensureActive()
            val writer = store.forExecution(UUID.randomUUID().toString())
            val job = claimDispatch(writer, started, retries, ::allowed) ?: break
            val id = job.item.id
            started.add(id)
            active[id] = async {
                currentCoroutineContext().ensureActive()
                if (!ownsCurrentInputs(writer, id)) return@async GoalDispatchOutcome.UNVERIFIED
                if (!allowed(id)) return@async GoalDispatchOutcome.AUTHORIZATION_CHANGED
                val receipt = try {
                    execute(job)
                } catch (_: TimeoutCancellationException) {
                    // A worker-local timeout is isolated; parent timeouts still cancel the batch.
                    currentCoroutineContext().ensureActive()
                    return@async GoalDispatchOutcome.FAILED
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    return@async GoalDispatchOutcome.FAILED
                }
                currentCoroutineContext().ensureActive()
                when {
                    !allowed(id) -> GoalDispatchOutcome.AUTHORIZATION_CHANGED
                    receipt.isNullOrBlank() -> GoalDispatchOutcome.UNVERIFIED
                    complete(writer, id, receipt) -> GoalDispatchOutcome.VERIFIED
                    else -> GoalDispatchOutcome.UNVERIFIED
                }
            }
        }
        if (active.isEmpty()) break
        val (id, outcome) = select<Pair<String, GoalDispatchOutcome>> {
            active.forEach { (stepId, work) -> work.onAwait { stepId to it } }
        }
        active.remove(id)
        outcomes[id] = outcome
    }
    GoalExecution(outcomes.toMap(), progress(store))
}
