package dev.ai.elements.harness.runtime

import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.AgentTaskView
import dev.ai.elements.core.model.CitationSpan
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.SourceDetails
import dev.ai.elements.core.model.Role

/**
 * Project one terminal attempt for local inspection, after the host has checked the owning
 * account and conversation. [AgentTaskView.messages] contains only the original assistant
 * message. The view has no live approval, input, pending follow-ups or unread state.
 *
 * Returns null for active attempts and missing or ambiguous links. Never substitute the
 * newest reply. The saved output may already be truncated. This is not a model history
 * source. Apply the host's display policy before showing sensitive content.
 */
fun AgentTask.runSnapshot(runId: String): AgentTaskView? {
    if (runId.isBlank()) return null
    val attempt = attempts.singleOrNull { it.runId == runId } ?: return null
    if (attempt.status.isActive) return null
    val messageId = attempt.reportMessageId?.takeIf { it.isNotBlank() } ?: return null
    if (attempts.count { it.reportMessageId == messageId } != 1) return null
    val index = messages.indices.singleOrNull { messages[it].id == messageId } ?: return null
    val reply = messages[index]
    if (reply.role != Role.ASSISTANT || reply.isStreaming) return null
    val prompt = messages.getOrNull(index - 1)?.takeIf { it.role == Role.USER }
    return AgentTaskView(
        id = id, conversationId = conversationId, runId = runId,
        goal = prompt?.text?.takeIf { it.isNotBlank() } ?: goal,
        createdAt = attempt.queuedAt, finishedAt = attempt.finishedAt, status = attempt.status,
        messages = listOf(reply),
    )
}

internal fun Message.hasReceiptMetadata() = metadata?.keys?.any {
    it != SourceDetails.METADATA_KEY && it != CitationSpan.METADATA_KEY
} == true

/**
 * Inspect a specific attempt as [TaskRuntime.tasks] changes. Resolve the owning account,
 * conversation and task first. Keep the original [runId] across follow-ups.
 *
 * An active local turn contributes at most its own reply. A queued run or a mutable remote
 * checkpoint contributes status only. No decision handles, drafts or delivery state are exposed.
 * Once the attempt ends, use the same immutable link as [runSnapshot]. Missing or ambiguous
 * evidence never falls back to another attempt. Apply host redaction before displaying the view.
 */
fun AgentTask.runProgress(runId: String): AgentTaskView? {
    if (runId.isBlank()) return null
    if (runId != this.runId || !isActive) return runSnapshot(runId)
    val attempt = attempts.lastOrNull()?.takeIf { it.runId == runId } ?: return null
    if (attempt.status != status || attempt.finishedAt != null || attempt.reportMessageId != null ||
        attempts.count { it.runId == runId } != 1) return null

    val last = messages.lastOrNull()
    val reply = last?.takeIf { it.role == Role.ASSISTANT }
    val prompt = if (reply == null) last else messages.getOrNull(messages.lastIndex - 1)
    val visible = when {
        reply == null || status == AgentTaskStatus.QUEUED || attempt.startedAt == null -> null
        prompt?.role != Role.USER || reply.hasReceiptMetadata() -> null
        reply.id.isBlank() || attempts.any { it.reportMessageId == reply.id } -> return null
        messages.count { it.id == reply.id } != 1 -> return null
        else -> reply
    }
    return AgentTaskView(
        id = id, conversationId = conversationId, runId = runId,
        goal = prompt?.takeIf { it.role == Role.USER }?.text?.takeIf { it.isNotBlank() } ?: goal,
        createdAt = attempt.queuedAt, status = status, messages = listOfNotNull(visible),
    )
}
