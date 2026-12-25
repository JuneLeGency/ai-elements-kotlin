package dev.ai.elements.demo.ui

import dev.ai.elements.demo.R
import dev.ai.elements.demo.data.ExecutionMode
import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.harness.runtime.BudgetLedgerState
import dev.ai.elements.harness.runtime.BudgetResource
import dev.ai.elements.harness.runtime.BudgetWarning
import dev.ai.elements.harness.runtime.BudgetWatch
import dev.ai.elements.harness.runtime.DeliveryOutcome
import dev.ai.elements.harness.runtime.QueueBlockReason
import dev.ai.elements.harness.runtime.QueuedTaskInfo
import dev.ai.elements.harness.runtime.TaskPolicy
import dev.ai.elements.harness.runtime.detectResourceWaitCycle

internal data class TaskBudgetStatus(
    val elapsedMillis: Long,
    val toolCalls: Int,
    val tokens: Long,
    val warnings: List<BudgetWarning>,
)

internal data class ModeBadgeState(
    val personal: Boolean,
    val executionMode: ExecutionMode,
    val activeCount: Int,
    val attentionCount: Int,
    val blockedCount: Int,
) {
    val isError: Boolean get() = attentionCount > 0 || blockedCount > 0
    val urgentCount: Int get() = attentionCount + blockedCount
    val showDot: Boolean get() = urgentCount == 0 && activeCount > 0
}

/**
 * Evaluate cumulative attempt usage against [policy] via [BudgetWatch] without mutating runtime
 * state or throwing on missing/empty attempts.
 */
internal fun evaluateTaskBudget(
    task: AgentTask,
    policy: TaskPolicy,
    ledger: BudgetLedgerState = BudgetLedgerState.from(task.id, policy),
    nowMs: Long = System.currentTimeMillis(),
    warningFraction: Double = 0.80,
): TaskBudgetStatus {
    val elapsed = task.attempts.sumOf { attempt ->
        val start = attempt.startedAt ?: attempt.queuedAt
        val end = attempt.finishedAt ?: if (attempt.status.isActive) nowMs else start
        (end - start).coerceAtLeast(0L)
    }
    val toolCalls = task.attempts.sumOf { it.toolCalls.coerceAtLeast(0) }
    val tokens = task.attempts.sumOf { it.tokens.coerceAtLeast(0L) }
    val (_, warnings) = BudgetWatch(warningFraction = warningFraction).evaluate(
        state = ledger,
        runId = task.runId,
        elapsedMillis = elapsed,
        toolCalls = toolCalls,
        tokens = tokens,
    )
    return TaskBudgetStatus(
        elapsedMillis = elapsed,
        toolCalls = toolCalls,
        tokens = tokens,
        warnings = warnings,
    )
}

internal fun budgetResourceLabelRes(resource: BudgetResource): Int = when (resource) {
    BudgetResource.TIME -> R.string.budget_resource_time
    BudgetResource.TOOL_CALLS -> R.string.budget_resource_tools
    BudgetResource.TOKENS -> R.string.budget_resource_tokens
}

internal fun deliveryFailureReasonRes(reason: DeliveryOutcome): Int = when (reason) {
    DeliveryOutcome.AUTHORIZATION_REVOKED -> R.string.delivery_reason_auth
    DeliveryOutcome.PERMANENT_FAILURE -> R.string.delivery_reason_blocked
    DeliveryOutcome.PARENT_BUSY -> R.string.delivery_reason_busy
    DeliveryOutcome.TRANSIENT_FAILURE -> R.string.delivery_reason_retries
    DeliveryOutcome.ACCEPTED -> R.string.delivery_reason_blocked
}

internal fun queueReasonLabelRes(reason: QueueBlockReason): Int = when (reason) {
    QueueBlockReason.READY -> R.string.queue_reason_ready
    QueueBlockReason.GLOBAL_CAPACITY -> R.string.queue_reason_global
    QueueBlockReason.CONVERSATION_LIMIT -> R.string.queue_reason_conversation
    QueueBlockReason.RESOURCE_BUSY -> R.string.queue_reason_resource
    QueueBlockReason.STOPPING_REMOTE -> R.string.queue_reason_stopping
    QueueBlockReason.POLICY_ERROR -> R.string.queue_reason_policy
}

/**
 * Check the active resource wait-for graph built from [queue] and [heldResourcesByTask] via
 * [detectResourceWaitCycle], returning an opaque closing task-ID chain or an empty list.
 */
internal fun detectQueueWaitCycle(
    queue: List<QueuedTaskInfo>,
    heldResourcesByTask: Map<String, Set<String>>,
): List<String> {
    val waiting = queue
        .filter { it.waitingForResources.isNotEmpty() }
        .associate { it.taskId to it.waitingForResources.toSet() }
    if (waiting.isEmpty() || heldResourcesByTask.isEmpty()) return emptyList()
    return detectResourceWaitCycle(heldResources = heldResourcesByTask, waitingResources = waiting)
}

internal fun modeBadgeState(
    personal: Boolean,
    executionMode: ExecutionMode,
    tasks: List<AgentTask>,
    deliveryFailureCount: Int,
): ModeBadgeState = ModeBadgeState(
    personal = personal,
    executionMode = executionMode,
    activeCount = tasks.count { it.isActive },
    attentionCount = tasks.count { it.needsAttention },
    blockedCount = deliveryFailureCount.coerceAtLeast(0),
)
