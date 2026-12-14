package dev.ai.elements.harness

import dev.ai.elements.core.agent.runTool
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.chat.ToolApprover
import dev.ai.elements.core.model.DataPart
import dev.ai.elements.core.model.FilePart
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.ReasoningPart
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.TextPart
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.model.ToolState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.*
import org.junit.Test

class ConversationSearchTest {
    private val owner = HistoryScope("account", "thread")
    private val query = JsonObject(mapOf("query" to JsonPrimitive("needle")))
    private fun turn(n: Int, question: String, answer: String = "reply", scope: HistoryScope = owner) =
        HistoryTurn(scope, Message("u$n", Role.USER, listOf(TextPart("q", question))),
            Message("a$n", Role.ASSISTANT, listOf(TextPart("a", answer))))

    @Test fun filtersOwnershipBeforeRankingAndBeforeTheScanLimit() = runBlocking<Unit> {
        val turns = listOf(
            turn(0, "needle first"),
            turn(1, "needle second", scope = HistoryScope("account", "thread")),
            turn(2, "needle third"),
            turn(3, "needle foreign", scope = HistoryScope("other", "thread")),
            turn(4, "needle foreign", scope = HistoryScope("account", "other")),
            turn(5, "needle foreign", scope = HistoryScope("account", "thread", "task")),
        )
        suspend fun result(list: List<HistoryTurn>) =
            ConversationSearch(owner, { true }, maxScannedTurns = 2) { list }.tools().single().execute(query)
        val found = result(turns)
        assertEquals(result(turns.take(3)), found)
        assertTrue("second" in found && "third" in found && "first" !in found)
        assertFalse("foreign" in found || "account" in found || "thread" in found)
        assertTrue("Only part" in found)
    }

    @Test fun excludesReasoningToolDataFilesAlternativesAndPendingWork() = runBlocking<Unit> {
        val pair = turn(1, "request", "reply")
        val answer = pair.assistant.copy(
            alternatives = listOf(turn(2, "request", "needle alternative").assistant),
            metadata = query,
            parts = listOf(
                ReasoningPart("thought", "needle reasoning"),
                ToolPart("call", "tool", ToolState.OUTPUT_AVAILABLE, "needle args", "needle output"),
                FilePart("file", "text/plain", "needle file"),
                DataPart("hidden", DataPart.MODEL_CONTEXT, JsonPrimitive("needle context")),
            ),
        )
        val pending = HistoryTurn(owner, turn(2, "needle pending").user, answer.copy(id = "a2",
            parts = listOf(ToolPart("pending", "tool", ToolState.APPROVAL_REQUESTED))))
        val tool = ConversationSearch(owner, { true }) { listOf(HistoryTurn(owner, pair.user, answer), pending) }.tools().single()
        assertEquals("No matching conversation history.", tool.execute(query))
    }

    @Test fun boundsExcerptsDeduplicatesAndPrefersRelevantRecentText() = runBlocking<Unit> {
        val repeated = turn(1, "needle needle needle")
        val other = turn(2, "needle " + "filler ".repeat(80))
        val tool = ConversationSearch(owner, { true }) { listOf(other, repeated, repeated) }.tools().single()
        val result = tool.execute(query)
        assertTrue(result.startsWith("Earlier user: needle needle needle"))
        assertEquals(2, Regex("Earlier user:").findAll(result).count())
        val long = turn(3, "request", "😀".repeat(401) + "周会确定预算上限" + "😀".repeat(400))
        val cn = ConversationSearch(owner, { true }, maxResults = 1) { listOf(long) }.tools().single()
            .execute(JsonObject(mapOf("query" to JsonPrimitive("预算"))))
        assertTrue("预算上限" in cn && "Earlier assistant" in cn && cn.length < 540)
        assertEquals(cn, cn.encodeToByteArray().decodeToString())
    }

    @Test fun readsOnDemandOnlyAfterApprovalAndHonorsRevocationAndDeletion() = runBlocking<Unit> {
        var authorized = true
        var calls = 0
        val turns = mutableListOf(turn(1, "needle local"))
        val tools = ConversationSearch(owner, { authorized }) { calls++; turns }.tools()
        suspend fun call(approve: Boolean) = flow<ChatEvent> {
            runTool(tools, ToolApprover { approve }, "lookup", ConversationSearch.TOOL_NAME, query.toString())
        }.toList().last()
        assertTrue(call(false) is ChatEvent.ToolDenied)
        assertEquals(0, calls)
        assertTrue("needle local" in (call(true) as ChatEvent.ToolOutput).output)
        turns.clear()
        assertEquals("No matching conversation history.", (call(true) as ChatEvent.ToolOutput).output)
        authorized = false
        assertTrue(call(true) is ChatEvent.ToolError)
        assertEquals(2, calls)
    }

    @Test fun scopeCannotBeEditedAndErrorsAreSafe() = runBlocking<Unit> {
        var loads = 0
        val tool = ConversationSearch(owner, { true }) { loads++; error("private-storage-detail") }.tools().single()
        for (bad in listOf(
            JsonObject(query + ("accountId" to JsonPrimitive("other"))),
            JsonObject(query + ("run_id" to JsonPrimitive("other"))),
            JsonObject(mapOf("query" to JsonPrimitive(" "))),
            JsonObject(mapOf("query" to JsonPrimitive("x".repeat(1001)))),
            JsonObject(mapOf("query" to JsonPrimitive((0..32).joinToString(" ")))),
        )) assertTrue(runCatching { tool.execute(bad) }.exceptionOrNull() is IllegalArgumentException)
        assertEquals(0, loads)
        val failure = runCatching { tool.execute(query) }.exceptionOrNull()!!
        assertNull(failure.cause)
        assertFalse(failure.stackTraceToString().contains("private-storage-detail"))
        val cancelled = ConversationSearch(owner, { true }) { throw CancellationException("stop") }.tools().single()
        assertTrue(runCatching { cancelled.execute(query) }.exceptionOrNull() is CancellationException)
    }

    @Test fun revocationDuringLoadOrScoringDiscardsAllResults() = runBlocking<Unit> {
        for (stop in 2..3) {
            var checks = 0
            val tool = ConversationSearch(owner, { ++checks < stop }) { listOf(turn(1, "needle private")) }.tools().single()
            val failure = runCatching { tool.execute(query) }.exceptionOrNull()
            assertTrue(failure is IllegalStateException && "needle" !in failure.message.orEmpty())
        }
    }
}
