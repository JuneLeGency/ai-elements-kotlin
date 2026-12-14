package dev.ai.elements.harness.runtime

import dev.ai.elements.core.chat.AgentTaskView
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
