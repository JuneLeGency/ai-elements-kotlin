package dev.ai.elements.demo

import dev.ai.elements.demo.data.ExecutionMode

/** Decisions about a draft only. Task admission, storage and navigation stay with their owners. */
internal enum class SendTarget { CHAT, TASK, ROUTER }

/** Both the composer and the backend use this rule, including when a queued message is sent. */
internal fun ExecutionMode.target(canDelegate: Boolean, textOnly: Boolean): SendTarget {
    if (!canDelegate || !textOnly) return SendTarget.CHAT
    return when (this) {
        ExecutionMode.INLINE -> SendTarget.CHAT
        ExecutionMode.BACKGROUND -> SendTarget.TASK
        ExecutionMode.AUTO -> SendTarget.ROUTER
    }
}

/** The assistant layout exposes controls independently of where the next turn executes. */
internal class ChatRouting(
    personal: Boolean, mode: ExecutionMode, canDelegate: Boolean, textOnly: Boolean, waiting: Boolean,
) {
    val primary = mode.target(canDelegate, textOnly)
    val alternative = when {
        waiting || !canDelegate || !textOnly -> null
        primary == SendTarget.TASK -> SendTarget.CHAT
        else -> SendTarget.TASK
    }
    val showTaskControls = personal || mode != ExecutionMode.INLINE || waiting
    val acceptCommands = textOnly && (personal || mode == ExecutionMode.AUTO)
}
