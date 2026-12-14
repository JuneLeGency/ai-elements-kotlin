package dev.ai.elements.demo

import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Role
import dev.ai.elements.harness.HistoryScope
import dev.ai.elements.harness.HistoryTurn

/** Never infer per-turn ownership from the last provider selected in a conversation. */
internal fun List<Message>.searchableTurns(scope: HistoryScope, owners: Map<String, String>): List<HistoryTurn> {
    if (scope.taskId != null) return emptyList()
    return buildList {
        for (i in 1 until this@searchableTurns.size) {
            val user = this@searchableTurns[i - 1]
            val reply = this@searchableTurns[i]
            if (user.role == Role.USER && reply.role == Role.ASSISTANT &&
                owners[reply.id] == "${scope.accountId}:${scope.conversationId}:${user.id}"
            ) add(HistoryTurn(scope, user, reply))
        }
    }
}
