package dev.ai.elements.harness.runtime

import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.model.ToolState

/**
 * The immediate failed or interrupted parent of a pristine queued retry. This is evidence for
 * host reconciliation, not authorization. Match its run ID with the original wake before calling
 * ReadOnlyTaskRunner.recover with the queued run ID. Never jump over a follow-up or a started run.
 */
fun AgentTask.queuedRetryParent(): TaskAttempt? {
    if (status != AgentTaskStatus.QUEUED || attempts.size < 2 || followUps.isNotEmpty() ||
        historyStart <= 0 || historyStart != messages.lastIndex) return null
    val next = attempts.last()
    val prior = attempts[attempts.lastIndex - 1]
    if (next.runId != runId || next.status != status || next.restartedFrom != prior.runId ||
        next.startedAt != null || next.finishedAt != null || next.decisions.isNotEmpty() ||
        next.toolCalls != 0 || next.tokens != 0L || next.failure != null || next.reportMessageId != null ||
        prior.runId == runId || prior.startedAt == null || prior.finishedAt == null ||
        prior.decisions.isNotEmpty() || prior.continued) return null
    if (prior.status != AgentTaskStatus.FAILED && prior.status != AgentTaskStatus.INTERRUPTED) return null
    val prompt = messages.last()
    val original = messages.take(historyStart).lastOrNull { it.role == Role.USER } ?: return null
    if (prompt.id == original.id || original.copy(id = prompt.id, createdAt = prompt.createdAt) != prompt) return null
    return prior
}

internal fun AgentTask.hasUnsafeRetryHistory(allowed: Set<String>): Boolean {
    val history = messages.take(historyStart)
    val start = history.indexOfLast { it.role == Role.USER }
    if (start < 0) return true
    return history.drop(start).any { message ->
        message.parts.filterIsInstance<ToolPart>().any {
            it.name !in allowed || it.category in DEFAULT_WRITE_CATEGORIES ||
                it.state != ToolState.OUTPUT_AVAILABLE || it.preliminary
        }
    }
}
