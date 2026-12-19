package dev.ai.elements.demo

import dev.ai.elements.demo.data.ExecutionMode
import dev.ai.elements.harness.runtime.ConversationRouting
import dev.ai.elements.harness.runtime.ExecutionMode as RuntimeExecutionMode
import dev.ai.elements.harness.runtime.SendTarget as RuntimeSendTarget
import dev.ai.elements.harness.runtime.resolveSendTarget

/** Decisions about a draft only. Reuses [RuntimeSendTarget] from `harness-runtime`. */
internal typealias SendTarget = RuntimeSendTarget

private fun ExecutionMode.asRuntime(): RuntimeExecutionMode = when (this) {
    ExecutionMode.INLINE -> RuntimeExecutionMode.INLINE
    ExecutionMode.BACKGROUND -> RuntimeExecutionMode.BACKGROUND
    ExecutionMode.AUTO -> RuntimeExecutionMode.AUTO
}

/** Both the composer and the backend use this rule, including when a queued message is sent. */
internal fun ExecutionMode.target(canDelegate: Boolean, textOnly: Boolean): SendTarget =
    asRuntime().resolveSendTarget(canDelegate = canDelegate, textOnly = textOnly)

/** Delegates Demo routing state directly to [ConversationRouting] in `harness-runtime`. */
internal class ChatRouting(
    personal: Boolean, mode: ExecutionMode, canDelegate: Boolean, textOnly: Boolean, waiting: Boolean,
) {
    private val delegate = ConversationRouting(personal, mode.asRuntime(), canDelegate, textOnly, waiting)
    val primary: SendTarget = delegate.primary
    val alternative: SendTarget? = delegate.alternative
    val showTaskControls: Boolean = delegate.showTaskControls
    val acceptCommands: Boolean = delegate.acceptCommands
}
