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

    @Test fun compactsToolOutputsBeforeWindowSelectionSoProtectedTurnsFitAndPinsSurvive() = runBlocking<Unit> {
        val seen = mutableListOf<List<Message>>()
        val main = ModelBinding { _, _, _ ->
            ChatBackend { history ->
                seen += history
                flow { emit(ChatEvent.Finish) }
            }
        }
        val oversized = "X".repeat(400) + "END1"
        val history = listOf(
            msg("u1", Role.USER, "Rule: always cite files."),
            toolMsg("a1", "t1", oversized),
            msg("u2", Role.USER, "CORRECTION: never touch prod."),
            msg("a2", Role.ASSISTANT, "Understood."),
            msg("u3", Role.USER, "Old filler turn 1. " + "F".repeat(120)),
            msg("a3", Role.ASSISTANT, "Filler reply 1. " + "G".repeat(120)),
            msg("u4", Role.USER, "Latest request."),
        )
        // Raw total exceeds 260 chars because of a1 (404 chars), but after compacting a1 to 100 chars
        // the protected first turn, pinned user correction, and latest turn fit inside 260 chars while
        // the oversized filler turn is omitted and summarized.
        val window = HistoryWindow.tokens(
            maxTokens = 260,
            preserveFirstTurn = true,
            pin = { "CORRECTION:" in it.text },
            estimate = { message ->
                message.parts.sumOf { part ->
                    when (part) {
                        is TextPart -> part.text.length
                        is ToolPart -> (part.output?.length ?: 0) + part.input.length
                        else -> 0
                    }
                }
            },
        )
        val bound = main.withHistoryCompaction(
            window = window,
            toolCompaction = ToolOutputCompaction(keepRecentOutputs = 0, maxHistoricalOutputChars = 100),
            failOnOverflow = true,
            summarize = { _, _, _ -> "Older filler omitted." },
        )
        bound.backend(emptyList(), "SYS", ToolApprover { false }).stream(history).collect { }

        val sent = seen.single()
        // Original transcript remains untouched.
        assertEquals(oversized, (history[1].parts.single() as ToolPart).output)
        // Protected first rule and pinned user correction survive verbatim; compacted tool output fits limit.
        assertTrue(sent.any { it.id == "u1" && it.text == "Rule: always cite files." })
        assertTrue(sent.any { it.id == "u2" && it.text == "CORRECTION: never touch prod." })
        assertTrue((sent.first { it.id == "a1" }.parts.single() as ToolPart).output!!.length <= 100)
        // Omitted filler turn was replaced with a MODEL_CONTEXT summary block.
        assertFalse(sent.any { it.id == "u3" })
        val summaryPart = sent.last().parts.filterIsInstance<DataPart>().single()
        assertEquals(DataPart.MODEL_CONTEXT, summaryPart.name)
        assertTrue("Older filler omitted." in (summaryPart.data as JsonObject).getValue("value").jsonPrimitive.content)
    }

    @Test fun rebudgetsInjectedSummaryByTrimmingOrDroppingWhenEstimatorCountsDataPart() = runBlocking<Unit> {
        val seen = mutableListOf<Pair<String, List<Message>>>()
        val main = ModelBinding { _, instructions, _ ->
            ChatBackend { history ->
                seen += instructions to history
                flow { emit(ChatEvent.Finish) }
            }
        }
        fun tokenCost(message: Message): Int = message.parts.sumOf { part ->
            when (part) {
                is TextPart -> part.text.length
                is DataPart -> part.data.toString().length
                else -> 0
            }
        }
        val history = listOf(
            msg("u1", Role.USER, "Old filler " + "A".repeat(120)),
            msg("a1", Role.ASSISTANT, "Old reply " + "B".repeat(120)),
            msg("u2", Role.USER, "Short question"),
        )
        // Base message cost is 14 chars; budget 240 leaves room for a trimmed summary DataPart.
        val windowTrim = HistoryWindow.tokens(maxTokens = 240, preserveFirstTurn = false, estimate = ::tokenCost)
        val trimmedBound = main.withHistoryCompaction(
            window = windowTrim,
            summarize = { _, _, _ -> "Key fact: " + "S".repeat(300) },
        )
        trimmedBound.backend(emptyList(), "SYS", ToolApprover { false }).stream(history).collect { }
        val trimmedMessages = seen.last().second
        assertTrue(trimmedMessages.sumOf(::tokenCost) <= 240)
        val trimmedSummary = trimmedMessages.last().parts.filterIsInstance<DataPart>().single()
        val trimmedValue = (trimmedSummary.data as JsonObject).getValue("value").jsonPrimitive.content
        assertTrue(trimmedValue.startsWith("Key fact:") && trimmedValue.endsWith("…"))

        // When even the smallest framed summary overflows, drop it and fall back to the omission notice.
        val windowTight = HistoryWindow.tokens(maxTokens = 60, preserveFirstTurn = false, estimate = ::tokenCost)
        val tightBound = main.withHistoryCompaction(
            window = windowTight,
            summarize = { _, _, _ -> "S".repeat(120) },
        )
        tightBound.backend(emptyList(), "SYS", ToolApprover { false }).stream(history).collect { }
        val tight = seen.last()
        assertTrue(tight.second.last().parts.none { it is DataPart })
        assertTrue("2 earlier messages were omitted" in tight.first)
    }
}
