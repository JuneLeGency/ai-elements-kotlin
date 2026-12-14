package dev.ai.elements.harness.runtime

import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.model.Role
import dev.ai.elements.harness.HistoryScope
import dev.ai.elements.harness.HistoryTurn

/**
 * Completed turns from this task only, after the last restart or follow-up isolation boundary.
 * Bind [accountId] to the original assignment. Never substitute the currently selected account.
 * Unverified legacy replies, running work, queued prompts and failed attempts are not searchable.
 */
fun AgentTask.historyTurns(accountId: String): List<HistoryTurn> {
    val scope = HistoryScope(accountId, conversationId, id)
    if (historyStart !in messages.indices) return emptyList()
    val reports = attempts.filter { it.status == AgentTaskStatus.COMPLETED }
        .mapNotNull { it.reportMessageId }.groupingBy { it }.eachCount()
    if (reports.isEmpty()) return emptyList()
    // A corrupt or ambiguous message ID cannot prove ownership of a completed reply.
    val ids = messages.groupingBy { it.id }.eachCount()
    return buildList {
        for (i in historyStart + 1 until messages.size) {
            val reply = messages[i]
            val user = messages[i - 1]
            if (reply.role == Role.ASSISTANT && reports[reply.id] == 1 && ids[reply.id] == 1 &&
                user.role == Role.USER && ids[user.id] == 1
            ) {
                add(HistoryTurn(scope, user, reply))
            }
        }
    }
}
