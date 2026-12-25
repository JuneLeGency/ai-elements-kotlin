package dev.ai.elements.harness

import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.ToolPart
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow

/** A request-only view of a transcript. A protected turn can make [exceedsLimit] true. */
class HistorySelection internal constructor(
    val messages: List<Message>,
    val omittedMessages: Int,
    val exceedsLimit: Boolean,
)

/**
 * Select complete turns from the history supplied by the caller, without modifying it.
 * A turn includes consecutive user messages and all their replies. Keep the first turn
 * by default, the current request, pending work and any turn containing a [pin] match.
 * Fill the remaining space with the newest complete turns, stopping at the first gap.
 *
 * Inspired by [Pydantic AI sliding windows](https://pydantic.dev/docs/ai/harness/compaction/).
 * This operates between turns. The provider still owns its in-flight calls and results.
 */
class HistoryWindow private constructor(
    private val limit: Int,
    private val preserveFirstTurn: Boolean,
    private val pin: (Message) -> Boolean,
    private val measure: (Message) -> Int,
) {
    init {
        require(limit > 0) { "History limit must be positive." }
    }

    internal val budgetLimit: Int get() = limit

    internal fun cost(messages: List<Message>): Long = messages.sumOf { costOf(it) }

    /** Count messages, including the current request. A pin retains the entire containing turn. */
    constructor(
        maxMessages: Int,
        preserveFirstTurn: Boolean = true,
        pin: (Message) -> Boolean = { false },
    ) : this(maxMessages, preserveFirstTurn, pin, { 1 })

    companion object {
        /**
         * Count tokens with the host's model-specific non-negative [estimate], once per message.
         * Budget separately for instructions, tool definitions, the response and protocol overhead.
         */
        fun tokens(
            maxTokens: Int,
            preserveFirstTurn: Boolean = true,
            pin: (Message) -> Boolean = { false },
            estimate: (Message) -> Int,
        ) = HistoryWindow(maxTokens, preserveFirstTurn, pin, estimate)
    }

    private fun costOf(message: Message): Long {
        val size = measure(message)
        require(size >= 0) { "History estimates must be non-negative." }
        return size.toLong()
    }

    private class Turn(val start: Int, val end: Int, val cost: Long, var keep: Boolean)

    /** Empty histories, assistant-led histories and continuations ending in a reply pass through intact. */
    fun select(history: List<Message>): HistorySelection {
        if (history.firstOrNull()?.role != Role.USER || history.last().role != Role.USER) {
            return HistorySelection(history, 0, history.sumOf { costOf(it) } > limit)
        }
        val turns = mutableListOf<Turn>()
        var start = 0
        var cost = 0L
        var keep = preserveFirstTurn
        var remaining = limit.toLong()
        for ((index, message) in history.withIndex()) {
            cost += costOf(message)
            keep = keep || message.hasPendingWork() || pin(message)
            val last = index == history.lastIndex
            if (last || message.role == Role.ASSISTANT && history[index + 1].role == Role.USER) {
                val required = last || keep
                turns += Turn(start, index + 1, cost, required)
                if (required) remaining -= cost
                start = index + 1
                cost = 0L
                keep = false
            }
        }
        // Reserve protected turns before selecting a recent tail. Do not fill a gap with
        // unrelated older messages just because they are shorter.
        for (turn in turns.asReversed()) {
            if (turn.keep) continue
            if (turn.cost > remaining) break
            remaining -= turn.cost
            turn.keep = true
        }
        val selected = if (turns.all { it.keep }) history else buildList {
            for (turn in turns) if (turn.keep) addAll(history.subList(turn.start, turn.end))
        }
        return HistorySelection(selected, history.size - selected.size, remaining < 0)
    }
}

internal fun Message.hasPendingWork(): Boolean = parts.any { part ->
    part.isStreaming || part is ToolPart && (part.preliminary || part.subagent?.hasPendingWork() == true)
}

/**
 * Apply [window] to an in-app model request only. Use after host authorization and history
 * isolation. Never use to truncate a remote agent's resume transcript. The controller and
 * task store retain the full conversation. No summary model, network call or storage is added.
 *
 * If [failOnOverflow] is true, stop before constructing the model backend when protected
 * messages alone exceed the limit. Otherwise keep them, even when they exceed the target.
 */
fun ModelBinding.withHistoryWindow(window: HistoryWindow, failOnOverflow: Boolean = false): ModelBinding =
    ModelBinding { tools, instructions, approver ->
        ChatBackend { history ->
            flow {
                val selection = window.select(history)
                check(!failOnOverflow || !selection.exceedsLimit) { "Required history exceeds the configured limit." }
                val prompt = if (selection.omittedMessages == 0) instructions else {
                    val notice = "${selection.omittedMessages} earlier messages were omitted. Ask about missing details when needed. Do not infer permission."
                    if (instructions.isEmpty()) notice else "$instructions\n\n$notice"
                }
                emitAll(backend(tools, prompt, approver).stream(selection.messages))
            }
        }
    }
