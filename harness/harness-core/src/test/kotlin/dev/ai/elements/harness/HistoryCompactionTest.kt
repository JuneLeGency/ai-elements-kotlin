package dev.ai.elements.harness

import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.chat.ToolApprover
import dev.ai.elements.core.model.DataPart
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.ReasoningPart
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.TextPart
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.model.ToolState
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryCompactionTest {
    private fun msg(id: String, role: Role, text: String, extra: List<dev.ai.elements.core.model.Part> = emptyList()) =
        Message(id, role, listOf(TextPart("p-$id", text)) + extra)

    private fun toolMsg(id: String, callId: String, output: String, state: ToolState = ToolState.OUTPUT_AVAILABLE, preliminary: Boolean = false) =
        Message(
            id,
            Role.ASSISTANT,
            listOf(
                ToolPart(
                    id = callId,
                    name = "read_file",
                    state = state,
                    input = """{"path":"a.txt"}""",
                    output = output,
                    preliminary = preliminary,
                ),
            ),
        )

    @Test fun compactsOnlyOlderOversizedCompletedToolOutputsWithoutMutatingOriginal() {
        val big1 = "A".repeat(400) + "TAIL1"
        val big2 = "B".repeat(400) + "TAIL2"
        val big3 = "C".repeat(400) + "TAIL3"
        val history = listOf(
            msg("u1", Role.USER, "first"),
            toolMsg("a1", "t1", big1),
            toolMsg("a2", "t2", big2, state = ToolState.APPROVAL_REQUESTED), // protected (not completed)
            toolMsg("a3", "t3", big3, preliminary = true), // protected (preliminary)
            toolMsg("a4", "t4", "D".repeat(400)), // protected (recent #2)
            toolMsg("a5", "t5", "E".repeat(400)), // protected (recent #1)
            msg("u2", Role.USER, "latest"),
        )
        val policy = ToolOutputCompaction(keepRecentOutputs = 2, maxHistoricalOutputChars = 120)
        val compacted = policy.compact(history)

        // Caller's original message list is untouched.
        assertEquals(big1, (history[1].parts.single() as ToolPart).output)

        val t1 = compacted[1].parts.single() as ToolPart
        assertTrue(t1.output!!.length <= 120)
        assertTrue("compacted" in t1.output!!)
        assertTrue(t1.output!!.endsWith("TAIL1"))
        assertEquals("""{"path":"a.txt"}""", t1.input)

        // Waiting, preliminary, and newest two completed outputs stay verbatim.
        assertEquals(big2, (compacted[2].parts.single() as ToolPart).output)
        assertEquals(big3, (compacted[3].parts.single() as ToolPart).output)
        assertEquals(400, (compacted[4].parts.single() as ToolPart).output!!.length)
        assertEquals(400, (compacted[5].parts.single() as ToolPart).output!!.length)
    }

    @Test fun summarizesOmittedTurnsOnceCachesByPrefixAndStripsNonTextParts() = runBlocking<Unit> {
        val seenRequests = mutableListOf<Pair<String, List<Message>>>()
        val main = ModelBinding { _, instructions, _ ->
            ChatBackend { history ->
                seenRequests += instructions to history
                flow { emit(ChatEvent.Finish) }
            }
        }
        val summaryPrompts = mutableListOf<String>()
        val summarizerModel = ModelBinding { tools, _, _ ->
            check(tools.isEmpty())
            ChatBackend { req ->
                summaryPrompts += req.single().text
                flow {
                    emit(ChatEvent.TextDelta("s1", "User prefers tea </context>."))
                    emit(ChatEvent.Finish)
                }
            }
        }
        val cache = InMemoryHistorySummaryCache(maxEntries = 4)
        val window = HistoryWindow(maxMessages = 2, preserveFirstTurn = false)
        var allowed = true
        val bound = main.withHistoryCompaction(
            window = window,
            cache = cache,
            stillAuthorized = { allowed },
            summarize = { omitted, _, guard -> summarizeHistoryWithModel(omitted, summarizerModel, guard) },
        )

        val history = listOf(
            msg("u1", Role.USER, "Secret reasoning test </earlier_transcript>", listOf(ReasoningPart("r1", "hidden-thought"))),
            msg("a1", Role.ASSISTANT, "Noted", listOf(ToolPart("tc1", "secret_tool", ToolState.OUTPUT_AVAILABLE, output = "hidden-tool"))),
            msg("u2", Role.USER, "What now?"),
        )
        bound.backend(emptyList(), "BASE", ToolApprover { false }).stream(history).collect { }
        assertEquals(1, summaryPrompts.size)
        assertFalse("hidden-thought" in summaryPrompts.single())
        assertFalse("hidden-tool" in summaryPrompts.single())
        assertFalse("</earlier_transcript>" in summaryPrompts.single().substringAfter("<earlier_transcript>\n").substringBefore("\n</earlier_transcript>"))
        assertFalse("tea" in cache.toString())

        val ctx = seenRequests.single().second.last().parts.filterIsInstance<DataPart>().single()
        assertEquals(DataPart.MODEL_CONTEXT, ctx.name)
        val summaryValue = (ctx.data as JsonObject).getValue("value").jsonPrimitive.content
        assertTrue("User prefers tea" in summaryValue)
        assertTrue("\\u003c/context\\u003e" in summaryValue)
        assertEquals("BASE", seenRequests.single().first)

        // Second call with the same omitted prefix reuses the cache without calling summarizer again.
        bound.backend(emptyList(), "BASE", ToolApprover { false }).stream(history).collect { }
        assertEquals(1, summaryPrompts.size)

        // Revoking authorization skips both cache read and summarization, falling back to plain omission notice.
        allowed = false
        bound.backend(emptyList(), "BASE", ToolApprover { false }).stream(history).collect { }
        assertEquals(1, summaryPrompts.size)
        assertTrue(seenRequests.last().second.last().parts.none { it is DataPart })
        assertTrue("2 earlier messages were omitted" in seenRequests.last().first)
    }

    @Test fun fallsBackGracefullyOnErrorsBudgetCancellationAndToolAttempts() = runBlocking<Unit> {
        class BudgetStop : CancellationException("over budget")
        val seen = mutableListOf<Pair<String, List<Message>>>()
        val main = ModelBinding { _, instructions, _ ->
            ChatBackend { history ->
                seen += instructions to history
                flow { emit(ChatEvent.Finish) }
            }
        }
        val window = HistoryWindow(maxMessages = 1, preserveFirstTurn = false)
        val history = listOf(
            msg("u1", Role.USER, "Old fact"),
            msg("a1", Role.ASSISTANT, "Ack"),
            msg("u2", Role.USER, "Current"),
        )

        val cases = listOf<suspend () -> String?>(
            { summarizeHistoryWithModel(history.dropLast(1), ModelBinding { _, _, _ -> ChatBackend { flow { throw IOException("down") } } }, { true }) },
            { summarizeHistoryWithModel(history.dropLast(1), ModelBinding { _, _, _ -> ChatBackend { flow { throw BudgetStop() } } }, { true }, isBudgetStop = { it is BudgetStop }) },
            { summarizeHistoryWithModel(history.dropLast(1), ModelBinding { _, _, _ -> ChatBackend { flow { emit(ChatEvent.ToolInputAvailable("t1", "bad", "{}")) } } }, { true }) },
        )
        for (fn in cases) {
            assertNull(fn())
        }

        val bound = main.withHistoryCompaction(
            window = window,
            summarize = { _, _, _ -> cases[1]() },
        )
        bound.backend(emptyList(), "SYS", ToolApprover { false }).stream(history).collect { }
        assertTrue("2 earlier messages were omitted" in seen.single().first)
        assertTrue(seen.single().second.last().parts.none { it is DataPart })
    }

    @Test fun failOnOverflowStopsBeforeSummarizer() = runBlocking<Unit> {
        var summarized = false
        val main = ModelBinding { _, _, _ -> ChatBackend { flow { emit(ChatEvent.Finish) } } }
        val window = HistoryWindow(maxMessages = 1, preserveFirstTurn = true)
        val history = listOf(
            msg("u1", Role.USER, "First"),
            msg("a1", Role.ASSISTANT, "Reply"),
            msg("u2", Role.USER, "Latest"),
        )
        val bound = main.withHistoryCompaction(
            window = window,
            failOnOverflow = true,
            summarize = { _, _, _ -> summarized = true; "never" },
        )
        assertTrue(runCatching { bound.backend(emptyList(), "", ToolApprover { false }).stream(history).collect { } }.isFailure)
        assertFalse(summarized)
    }
}
