package dev.ai.elements.harness.runtime

import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.model.ReasoningPart
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.TextPart
import dev.ai.elements.core.model.ToolCategory
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.model.ToolState

internal const val INTERRUPTED_AT_APPROVAL = "INTERRUPTED_AT_APPROVAL"

/** Classification of where an [AgentTaskStatus.INTERRUPTED] run stopped. */
enum class InterruptedTailKind {
    /** Task is not in an interrupted state. */
    NONE,

    /** Stopped before any model text, reasoning, or tool call was recorded. */
    BEFORE_FIRST_OUTPUT,

    /** Model proposed tool call(s) that were never executed. */
    TOOL_PROPOSED_NOT_EXECUTED,

    /** Stopped while awaiting user approval for a proposed tool call. */
    TOOL_AWAITING_APPROVAL,

    /** A tool left preliminary/unconfirmed output or a mutating tool errored. */
    TOOL_UNCONFIRMED,

    /** Tool call(s) finished returning results, but final reasoning/answer never completed. */
    TOOLS_FINISHED_AWAITING_ANSWER,

    /** Final assistant text or reasoning started without reaching completion. */
    PARTIAL_FINAL_RESPONSE,
}

/**
 * Payload-free diagnostic summary produced by [diagnoseInterruptedTail].
 * Retains only opaque tool call IDs, enums, and safety flags.
 */
data class InterruptedTailReport(
    val taskId: String,
    val runId: String,
    val kind: InterruptedTailKind,
    val pendingToolCallIds: List<String>,
    val completedToolCallIds: List<String>,
    val hasMutatingCalls: Boolean,
    val replaySafe: Boolean,
)

/**
 * Inspect an [AgentTask] after interruption or restart (inspired by OpenMinis
 * `InterruptedTailDetector`) to distinguish unexecuted tool proposals from completed tools
 * awaiting final inference, without exposing prompts, arguments, or tool outputs.
 */
fun diagnoseInterruptedTail(
    task: AgentTask,
    writeTools: Set<String> = emptySet(),
    writeCategories: Set<ToolCategory> = DEFAULT_WRITE_CATEGORIES,
): InterruptedTailReport {
    if (task.status != AgentTaskStatus.INTERRUPTED) {
        return InterruptedTailReport(
            taskId = task.id,
            runId = task.runId,
            kind = InterruptedTailKind.NONE,
            pendingToolCallIds = emptyList(),
            completedToolCallIds = emptyList(),
            hasMutatingCalls = false,
            replaySafe = false,
        )
    }

    fun isMutating(part: ToolPart): Boolean =
        part.name in writeTools || (part.category != null && part.category in writeCategories)

    val turnMessages = if (task.historyStart in 0..task.messages.size) {
        task.messages.drop(task.historyStart)
    } else {
        task.messages
    }
    val stoppedAtApproval = task.currentAttempt().failure == INTERRUPTED_AT_APPROVAL
    val assistants = turnMessages.filter { it.role == Role.ASSISTANT }
    if (assistants.isEmpty()) {
        return InterruptedTailReport(
            taskId = task.id,
            runId = task.runId,
            kind = if (stoppedAtApproval) InterruptedTailKind.TOOL_AWAITING_APPROVAL else InterruptedTailKind.BEFORE_FIRST_OUTPUT,
            pendingToolCallIds = emptyList(),
            completedToolCallIds = emptyList(),
            hasMutatingCalls = false,
            replaySafe = task.restartable,
        )
    }

    val allTools = assistants.flatMap { it.parts.filterIsInstance<ToolPart>() }
    val hasMutating = allTools.any { isMutating(it) && it.state != ToolState.OUTPUT_DENIED }
    // The reducer settles unfinished calls as errors on shutdown. Those are not tool results.
    fun closedByInterruption(part: ToolPart) = part.state == ToolState.OUTPUT_ERROR && part.errorText == "Interrupted"
    val completedIds = allTools.filterNot(::closedByInterruption)
        .filter { !it.preliminary && (it.state == ToolState.OUTPUT_AVAILABLE || it.state == ToolState.OUTPUT_DENIED || it.state == ToolState.OUTPUT_ERROR) }
        .map { it.id }

    val lastAssistant = assistants.last()
    val lastTools = lastAssistant.parts.filterIsInstance<ToolPart>()
    val awaitingApproval = lastTools.filter { it.state == ToolState.APPROVAL_REQUESTED }.map { it.id }
    val interrupted = lastTools.filter(::closedByInterruption).map { it.id }
    val unconfirmed = lastTools.filter { it.preliminary || (it.state == ToolState.OUTPUT_ERROR && isMutating(it)) }.map { it.id }
    val notExecuted = lastTools.filter { it.state == ToolState.INPUT_STREAMING || it.state == ToolState.INPUT_AVAILABLE }.map { it.id }
    val hasText = lastAssistant.parts.any { it is TextPart && it.text.isNotBlank() }
    val hasReasoning = lastAssistant.parts.any { it is ReasoningPart }

    val (kind, pendingIds) = when {
        awaitingApproval.isNotEmpty() -> InterruptedTailKind.TOOL_AWAITING_APPROVAL to awaitingApproval
        stoppedAtApproval && interrupted.size <= 1 -> InterruptedTailKind.TOOL_AWAITING_APPROVAL to interrupted
        interrupted.isNotEmpty() -> InterruptedTailKind.TOOL_UNCONFIRMED to (interrupted + unconfirmed).distinct()
        unconfirmed.isNotEmpty() -> InterruptedTailKind.TOOL_UNCONFIRMED to unconfirmed
        notExecuted.isNotEmpty() -> InterruptedTailKind.TOOL_PROPOSED_NOT_EXECUTED to notExecuted
        allTools.isNotEmpty() && !hasText -> InterruptedTailKind.TOOLS_FINISHED_AWAITING_ANSWER to emptyList()
        hasText || hasReasoning -> InterruptedTailKind.PARTIAL_FINAL_RESPONSE to emptyList()
        else -> InterruptedTailKind.BEFORE_FIRST_OUTPUT to emptyList()
    }

    val replaySafe = task.restartable && !hasMutating && kind != InterruptedTailKind.TOOL_UNCONFIRMED
    return InterruptedTailReport(
        taskId = task.id,
        runId = task.runId,
        kind = kind,
        pendingToolCallIds = pendingIds,
        completedToolCallIds = completedIds,
        hasMutatingCalls = hasMutating,
        replaySafe = replaySafe,
    )
}
