package dev.ai.elements.harness

import dev.ai.elements.core.agent.BuiltinTools
import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatController
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.chat.ToolApprover
import dev.ai.elements.core.model.DataPart
import dev.ai.elements.core.model.FilePart
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.SourcePart
import dev.ai.elements.core.model.TextPart
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.model.ToolState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HistoryWindowTest {
    private fun message(id: String, role: Role) = Message(id, role, listOf(TextPart(id, id)))
    private fun turn(n: Int) = listOf(message("u$n", Role.USER), message("a$n", Role.ASSISTANT))
    private val current = message("now", Role.USER)
    private val history = turn(0) + turn(1) + turn(2) + turn(3) + current

    @Test fun reservesFirstCurrentAndPinnedTurnsBeforeRecentTail() {
        val selected = HistoryWindow(7) { it.id == "a1" }.select(history)
        assertEquals(turn(0) + turn(1) + turn(3) + current, selected.messages)
        assertEquals(2, selected.omittedMessages)
        assertFalse(selected.exceedsLimit)
        assertEquals(turn(3) + current, HistoryWindow(4, preserveFirstTurn = false).select(history).messages)
        assertSame(history, HistoryWindow(9).select(history).messages)
        assertEquals(9, history.size)
    }

    @Test fun groupsAdjacentUserMessagesAndDoesNotOrphanMultipleReplies() {
        val tail = listOf(message("instruction", Role.USER), current)
        val middle = turn(1) + message("continuation", Role.ASSISTANT)
        val messages = turn(0) + middle + tail
        assertEquals(turn(0) + tail, HistoryWindow(6).select(messages).messages)
        val protected = HistoryWindow(1, preserveFirstTurn = false).select(messages)
        assertEquals(tail, protected.messages)
        assertTrue(protected.exceedsLimit)
    }

    @Test fun pendingApprovalAndNestedWorkStayWholeEvenWhenOverBudget() {
        val pending = ToolPart("call", "edit", ToolState.APPROVAL_REQUESTED)
        val nested = Message("nested", Role.ASSISTANT, listOf(pending))
        for (part in listOf(
            pending, pending.copy(state = ToolState.INPUT_AVAILABLE),
            pending.copy(state = ToolState.OUTPUT_AVAILABLE, preliminary = true),
            pending.copy(state = ToolState.OUTPUT_AVAILABLE, subagent = nested),
            TextPart("partial", "working", isStreaming = true),
        )) {
            val work = listOf(message("request", Role.USER), Message("reply", Role.ASSISTANT, listOf(part)))
            val selected = HistoryWindow(1).select(turn(0) + work + turn(1) + current)
            assertEquals(turn(0) + work + current, selected.messages)
            assertTrue(selected.exceedsLimit)
            assertEquals(2, selected.omittedMessages)
        }
    }

    @Test fun preservesAttachmentsContextAndSourceObjectsWithoutCopyingOrRewriting() {
        val reply = Message("answer", Role.ASSISTANT, listOf(SourcePart("s", "https://example.org")))
        val user = current.copy(parts = current.parts + listOf(
            DataPart("context", DataPart.MODEL_CONTEXT, JsonPrimitive("context")),
            FilePart("image", "image/png", "data:image/png;base64,AA=="),
        ))
        val messages = listOf(message("goal", Role.USER), reply) + turn(2) + user
        val selected = HistoryWindow(3).select(messages)
        assertSame(reply, selected.messages[1])
        assertSame(user, selected.messages.last())
        assertEquals(5, messages.size)
    }

    @Test fun tokenBudgetIsOverflowSafeAndDoesNotBackfillAcrossGaps() {
        val measured = mutableListOf<String>()
        val selected = HistoryWindow.tokens(maxTokens = 8) {
            measured += it.id
            if (it.id == "a2") Int.MAX_VALUE else 1
        }.select(history)
        assertEquals(history.map { it.id }, measured)
        assertEquals(turn(0) + turn(3) + current, selected.messages)
        assertFalse(selected.exceedsLimit)
        val huge = HistoryWindow.tokens(Int.MAX_VALUE) { Int.MAX_VALUE }.select(history)
        assertTrue(huge.exceedsLimit)
        assertEquals(turn(0) + current, huge.messages)
        assertTrue(runCatching { HistoryWindow(0) }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { HistoryWindow.tokens(1) { -1 }.select(history) }.exceptionOrNull() is IllegalArgumentException)
    }

    @Test fun emptyAndContinuationHistoriesAreNeverReconstructed() {
        val window = HistoryWindow(1)
        val resume = listOf(message("receipt", Role.ASSISTANT)) + history
        val continuation = history + message("reply", Role.ASSISTANT)
        assertFalse(window.select(emptyList()).exceedsLimit)
        assertSame(resume, window.select(resume).messages)
        assertSame(continuation, window.select(continuation).messages)
    }

    @Test fun failOnOverflowIsColdAndPreventsBackendCreation() = runTest {
        var created = 0
        val prompts = mutableListOf<String>()
        val model = ModelBinding { tools, instructions, approver ->
            created++
            assertSame(BuiltinTools, tools)
            assertSame(ToolApprover.AlwaysApprove, approver)
            prompts += instructions
            ChatBackend { flowOf(ChatEvent.Finish) }
        }
        fun guarded(strict: Boolean) = model.withHistoryWindow(HistoryWindow(1), failOnOverflow = strict)
            .backend(BuiltinTools, "system", ToolApprover.AlwaysApprove)
        val stream = guarded(true).stream(history)
        assertEquals(0, created)
        val failure = runCatching { stream.toList() }.exceptionOrNull()
        assertTrue(failure is IllegalStateException)
        assertFalse(failure!!.message.orEmpty().contains("u0"))
        assertEquals(0, created)
        guarded(false).stream(history).toList()
        guarded(true).stream(listOf(current)).toList()
        assertTrue(prompts.first().startsWith("system\n\n6 earlier messages"))
        assertEquals("system", prompts.last())
    }

    @Test fun chatControllerKeepsOriginalTranscriptAndRegeneratesFromTheSameWindow() = runTest {
        val seen = mutableListOf<List<String>>()
        val model = ModelBinding { _, _, _ ->
            ChatBackend { messages ->
                seen += messages.map { it.text }
                flowOf(ChatEvent.TextDelta("reply", "ok"))
            }
        }
        val agent = AgentHarness(model.withHistoryWindow(HistoryWindow(3)))
        val initial = history.dropLast(1)
        val chat = ChatController(agent::backend, this, initialMessages = initial)
        chat.send("now")
        runCurrent()
        chat.regenerate()
        runCurrent()
        assertEquals(List(2) { listOf("u0", "a0", "now") }, seen)
        assertEquals(initial, chat.state.value.messages.take(initial.size))
        assertEquals(2, chat.state.value.messages.last().versions.size)
    }

    @Test fun cancellationDoesNotReissueARequestWithLongerHistory() = runTest {
        var requests = 0
        val binding = ModelBinding { _, _, _ -> ChatBackend { flow {
            requests++
            throw CancellationException("cancel")
        } } }.withHistoryWindow(HistoryWindow(3))
        val error = runCatching {
            binding.backend(emptyList(), "", ToolApprover.AlwaysApprove).stream(history).toList()
        }.exceptionOrNull()
        assertTrue(error is CancellationException)
        assertEquals(1, requests)
    }
}
