package dev.ai.elements.harness.runtime

import kotlin.coroutines.cancellation.CancellationException
import kotlinx.serialization.Serializable

/** Resource dimension monitored by [BudgetWatch]. */
enum class BudgetResource { TIME, TOOL_CALLS, TOKENS }

/** Payload-free one-shot warning emitted when cumulative usage reaches the warning threshold. */
data class BudgetWarning(
    val taskId: String,
    val runId: String,
    val resource: BudgetResource,
    val used: Long,
    val limit: Long,
    val remaining: Long,
)

/** Outcome of a user decision on extending a task's cumulative budget. */
enum class BudgetExtensionDecision { APPROVED, DENIED, TIMED_OUT }

/**
 * Serializable per-task budget ledger owned by the host. Persist alongside [FileTaskStore]
 * so warnings, cumulative caps, extension ceilings, and wrap-up usage survive restarts.
 */
@Serializable
data class BudgetLedgerState(
    val taskId: String,
    val baseTimeMillis: Long? = null,
    val baseToolCalls: Int? = null,
    val baseTokens: Long? = null,
    val addedTimeMillis: Long = 0L,
    val addedToolCalls: Int = 0,
    val addedTokens: Long = 0L,
    val warned: Set<BudgetResource> = emptySet(),
    val wrapUpUsed: Boolean = false,
    val extensionDecisions: Int = 0,
) {
    /** Effective cumulative time cap (null if unbounded). */
    val effectiveTimeMillis: Long? get() = baseTimeMillis?.plus(addedTimeMillis)

    /** Effective cumulative tool-call cap (null if unbounded). */
    val effectiveToolCalls: Int? get() = baseToolCalls?.plus(addedToolCalls)

    /** Effective cumulative token cap (null if unbounded). */
    val effectiveTokens: Long? get() = baseTokens?.plus(addedTokens)

    companion object {
        /** Seed a fresh task ledger from [policy]; call once when the task is created. */
        fun from(taskId: String, policy: TaskPolicy): BudgetLedgerState = BudgetLedgerState(
            taskId = taskId,
            baseTimeMillis = policy.maxTaskMillis ?: policy.timeoutMillis,
            baseToolCalls = policy.maxTaskToolCalls ?: policy.maxToolCalls,
            baseTokens = policy.maxTaskTokens ?: policy.maxTokens,
        )
    }
}

/**
 * Pure, restart-safe budget monitor inspired by OpenMinis budget clocks:
 * - Emits at most one [BudgetWarning] per [BudgetResource] across restarts.
 * - Keeps cumulative caps non-resetting; approved extensions are strictly bounded by the
 *   host's cumulative `max*Extension` ceilings, while denied/timed-out requests add zero.
 * - Allows at most one no-tool wrap-up turn only when an independent paid-wrap-up grant
 *   returns `true` (fails closed on exceptions, propagates [CancellationException]).
 */
class BudgetWatch(
    val warningFraction: Double = 0.80,
    val maxTimeExtensionMillis: Long = 0L,
    val maxToolExtension: Int = 0,
    val maxTokenExtension: Long = 0L,
) {
    init {
        require(warningFraction.isFinite() && warningFraction > 0.0 && warningFraction < 1.0) {
            "warningFraction must be in (0, 1)"
        }
        require(maxTimeExtensionMillis >= 0L && maxToolExtension >= 0 && maxTokenExtension >= 0L)
    }

    /** Check cumulative usage against [state] and return the updated ledger plus any new warnings. */
    fun evaluate(
        state: BudgetLedgerState,
        runId: String,
        elapsedMillis: Long,
        toolCalls: Int,
        tokens: Long,
    ): Pair<BudgetLedgerState, List<BudgetWarning>> {
        val nextWarned = state.warned.toMutableSet()
        val warnings = mutableListOf<BudgetWarning>()
        fun check(resource: BudgetResource, used: Long, limit: Long?) {
            if (limit == null || limit <= 0L || resource in nextWarned) return
            if (used.coerceAtLeast(0L).toDouble() / limit.toDouble() >= warningFraction) {
                nextWarned += resource
                warnings += BudgetWarning(
                    taskId = state.taskId,
                    runId = runId,
                    resource = resource,
                    used = used.coerceAtLeast(0L),
                    limit = limit,
                    remaining = (limit - used.coerceAtLeast(0L)).coerceAtLeast(0L),
                )
            }
        }
        check(BudgetResource.TIME, elapsedMillis, state.effectiveTimeMillis)
        check(BudgetResource.TOOL_CALLS, toolCalls.toLong(), state.effectiveToolCalls?.toLong())
        check(BudgetResource.TOKENS, tokens, state.effectiveTokens)
        return state.copy(warned = nextWarned) to warnings
    }

    /**
     * Apply one user decision on a budget extension request. Never resets [BudgetLedgerState.warned],
     * base caps, or [BudgetLedgerState.wrapUpUsed]. Denied and timed-out decisions add zero.
     */
    fun applyExtension(
        state: BudgetLedgerState,
        decision: BudgetExtensionDecision,
        addTimeMillis: Long = 0L,
        addToolCalls: Int = 0,
        addTokens: Long = 0L,
    ): BudgetLedgerState {
        val recorded = state.copy(extensionDecisions = state.extensionDecisions + 1)
        if (decision != BudgetExtensionDecision.APPROVED) return recorded
        require(addTimeMillis >= 0L && addToolCalls >= 0 && addTokens >= 0L)
        require(addTimeMillis <= maxTimeExtensionMillis - state.addedTimeMillis) {
            "Time extension exceeds host ceiling ($maxTimeExtensionMillis ms)"
        }
        require(addToolCalls <= maxToolExtension - state.addedToolCalls) {
            "Tool extension exceeds host ceiling ($maxToolExtension calls)"
        }
        require(addTokens <= maxTokenExtension - state.addedTokens) {
            "Token extension exceeds host ceiling ($maxTokenExtension tokens)"
        }
        return recorded.copy(
            addedTimeMillis = state.addedTimeMillis + addTimeMillis,
            addedToolCalls = state.addedToolCalls + addToolCalls,
            addedTokens = state.addedTokens + addTokens,
        )
    }

    /**
     * Claim the task's single no-tool wrap-up turn. Requires an independent host authorization
     * ([wrapUpAuthorized]) because wrap-up can incur extra model cost; fails closed on errors
     * while propagating [CancellationException].
     */
    fun claimWrapUp(
        state: BudgetLedgerState,
        wrapUpAuthorized: () -> Boolean,
    ): Pair<BudgetLedgerState, Boolean> {
        if (state.wrapUpUsed) return state to false
        val allowed = try {
            wrapUpAuthorized()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
        if (!allowed) return state to false
        return state.copy(wrapUpUsed = true) to true
    }
}
