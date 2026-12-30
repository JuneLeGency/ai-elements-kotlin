package dev.ai.elements.harness.runtime

import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.TextPart
import kotlinx.coroutines.flow.flow

/**
 * Execution destination selected for a conversation turn.
 *
 * Keeps classic in-app execution ([INLINE]), explicit background delegation ([BACKGROUND]),
 * and front-desk auto-routing ([AUTO]) independently selectable on the same chat controller.
 */
enum class ExecutionMode {
    INLINE,
    BACKGROUND,
    AUTO,
}

/** Resolved send destination for a single draft or queued message. */
enum class SendTarget {
    CHAT,
    TASK,
    ROUTER,
}

/**
 * Pure routing decision shared by composer controls and [TaskRouter.conversationBackend].
 * Non-text turns (for example, turns with attachments) and non-delegatable backends always
 * route to [SendTarget.CHAT] so attachments are never dropped silently.
 */
fun ExecutionMode.resolveSendTarget(canDelegate: Boolean, textOnly: Boolean): SendTarget {
    if (!canDelegate || !textOnly) return SendTarget.CHAT
    return when (this) {
        ExecutionMode.INLINE -> SendTarget.CHAT
        ExecutionMode.BACKGROUND -> SendTarget.TASK
        ExecutionMode.AUTO -> SendTarget.ROUTER
    }
}

/**
 * UI-neutral routing state separating layout chrome ([personalLayout]) from where the next
 * turn executes ([ExecutionMode]). Hosts reuse this for both the composer and queued sends.
 */
class ConversationRouting(
    personalLayout: Boolean,
    mode: ExecutionMode,
    canDelegate: Boolean,
    textOnly: Boolean,
    waiting: Boolean,
) {
    val primary: SendTarget = mode.resolveSendTarget(canDelegate, textOnly)
    val alternative: SendTarget? = when {
        waiting || !canDelegate || !textOnly -> null
        primary == SendTarget.TASK -> SendTarget.CHAT
        else -> SendTarget.TASK
    }
    val showTaskControls: Boolean = personalLayout || mode != ExecutionMode.INLINE || waiting
    val acceptCommands: Boolean = textOnly && (personalLayout || mode == ExecutionMode.AUTO)
}

/**
 * Compose one [ChatBackend] that switches cleanly between classic inline execution
 * ([ExecutionMode.INLINE]), immediate background task submission ([ExecutionMode.BACKGROUND]),
 * and auto-routing ([ExecutionMode.AUTO]) on the same conversation.
 *
 * - Mode, authorization, and [canDelegate] are re-evaluated on every turn so switching modes
 *   takes effect immediately without recreating [dev.ai.elements.core.chat.ChatController] or
 *   disturbing already-running background tasks.
 * - [includeInTaskContext] defaults to `{ false }` (fail closed) so switching providers or
 *   credentials never leaks prior background task summaries or human-feedback receipts into
 *   another destination.
 * - Classic [ExecutionMode.INLINE] stays free of task-routing tools and task-board context
 *   unless [includeHumanFeedbackInInline] is explicitly opted into.
 * - Turns ending with non-user messages or containing any non-text part (such as
 *   [dev.ai.elements.core.model.FilePart] attachments or [dev.ai.elements.core.model.DataPart]
 *   A2UI/MCP context payloads) fall back to [SendTarget.CHAT] automatically so structured data
 *   is never dropped and earlier user turns are never re-dispatched.
 * - Any pending foreground wait (`waitMillis > 0`) from a previous turn on [conversationId] is
 *   detached when a new turn begins, without cancelling the background task itself.
 * - Hosts using [FileBackgroundToolResults] should wrap [inlineBackend] and [routerBackend]
 *   individually rather than wrapping the returned backend; wrapping outside adds a
 *   `DataPart.MODEL_CONTEXT` part that intentionally routes turns to [SendTarget.CHAT].
 * - Do not wrap [routerBackend] with [TaskRouter.withTaskContext] or
 *   [TaskRouter.withHumanFeedback]; this helper applies [TaskRouter.withTaskContext] itself.
 */
fun TaskRouter.conversationBackend(
    conversationId: String,
    mode: () -> ExecutionMode,
    inlineBackend: () -> ChatBackend,
    routerBackend: () -> ChatBackend,
    backgroundAgent: String,
    canDelegate: () -> Boolean = { true },
    stillAuthorized: () -> Boolean = { true },
    includeInTaskContext: (AgentTask) -> Boolean = { false },
    includeHumanFeedbackInInline: Boolean = false,
    formatReceipt: (taskId: String, runId: String) -> String = { taskId, runId ->
        "Queued task $taskId (run $runId)."
    },
): ChatBackend {
    require(conversationId.isNotBlank()) { "conversationId must not be blank." }
    require(backgroundAgent.isNotBlank()) { "backgroundAgent must not be blank." }
    return ChatBackend { history ->
        flow {
            detach(conversationId)
            val last = history.lastOrNull()
            val textOnly = last != null &&
                last.role == Role.USER &&
                last.parts.all { it is TextPart } &&
                last.text.isNotBlank()
            val target = mode().resolveSendTarget(canDelegate = canDelegate(), textOnly = textOnly)
            when (target) {
                SendTarget.TASK -> {
                    if (!stillAuthorized()) {
                        emit(ChatEvent.Error("Task delegation authorization changed."))
                        emit(ChatEvent.Finish)
                        return@flow
                    }
                    val ref = admitBackground(conversationId, backgroundAgent, checkNotNull(last), stillAuthorized)
                    if (ref == null || !stillAuthorized()) {
                        emit(ChatEvent.Error("Task delegation authorization changed."))
                        emit(ChatEvent.Finish)
                        return@flow
                    }
                    val partId = receiptPartId(conversationId, ref)
                    emit(ChatEvent.TextDelta(partId, formatReceipt(ref.taskId, ref.runId)))
                    emit(ChatEvent.TextEnd(partId))
                    emit(ChatEvent.Finish)
                }
                SendTarget.ROUTER -> {
                    val guarded = withTaskContext(conversationId, routerBackend()) { task ->
                        stillAuthorized() && includeInTaskContext(task)
                    }
                    guarded.stream(history).collect { emit(it) }
                }
                SendTarget.CHAT -> {
                    val base = inlineBackend()
                    val selected = if (includeHumanFeedbackInInline) {
                        withHumanFeedback(conversationId, base) { task ->
                            stillAuthorized() && includeInTaskContext(task)
                        }
                    } else {
                        base
                    }
                    selected.stream(history).collect { emit(it) }
                }
            }
        }
    }
}
