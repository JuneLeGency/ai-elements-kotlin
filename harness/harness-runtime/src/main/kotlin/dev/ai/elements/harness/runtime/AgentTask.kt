package dev.ai.elements.harness.runtime

import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.AgentTaskView
import dev.ai.elements.core.chat.InputRequest
import dev.ai.elements.core.model.Message
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

/** A receipt of the human decision only. Never contains input values, edits, arguments or reasons. */
@Serializable
data class TaskDecisionRecord(val requestKey: String, val outcome: String, val at: Long)

/** Payload-free accounting for one execution, retained across follow-ups and recovery. */
@Serializable
data class TaskAttempt(
    val runId: String,
    val status: AgentTaskStatus,
    val queuedAt: Long,
    val startedAt: Long? = null,
    val finishedAt: Long? = null,
    val toolCalls: Int = 0,
    val tokens: Long = 0,
    val failure: String? = null,
    val decisions: List<TaskDecisionRecord> = emptyList(),
    val restartedFrom: String? = null,
    val reportedInline: Boolean = false,
    /** Stable link to a terminal reply, including a partial local result. Check [status] before delivery. */
    val reportMessageId: String? = null,
    /** An already queued follow-up took over immediately, so no standalone alert was due. */
    val continued: Boolean = false,
)

/**
 * Runtime-owned task record. The execution key, attempts, checkpoint and delivery flags
 * stay with the host. Keep [agent] credential-free. Use [asView] at the UI boundary.
 */
@Serializable
data class AgentTask(
    val id: String,
    val conversationId: String,
    val runId: String,
    val agent: String,
    val goal: String,
    val createdAt: Long,
    val status: AgentTaskStatus = AgentTaskStatus.QUEUED,
    val messages: List<Message> = emptyList(),
    val followUps: List<String> = emptyList(),
    val error: String? = null,
    val unread: Boolean = false,
    @Transient val approvalId: String? = null,
    @Transient val input: InputRequest? = null,
    val finishedAt: Long? = null,
    val attempts: List<TaskAttempt> = emptyList(),
    val inlinePending: Boolean = false,
    val reportedInline: Boolean = false,
    val restartable: Boolean = false,
    /** The first message to send after leaving an uncertain or interrupted turn behind. */
    val historyStart: Int = 0,
) {
    val needsAttention: Boolean get() = status.needsAttention
    val isActive: Boolean get() = status.isActive

    /** Project the immutable transcript and current actions without exposing runtime bookkeeping. */
    fun asView(): AgentTaskView = AgentTaskView(
        id = id, conversationId = conversationId, runId = runId, goal = goal, createdAt = createdAt,
        status = status, messages = messages, followUps = followUps, error = error,
        unread = unread, approvalId = approvalId, input = input, finishedAt = finishedAt,
    )
}
