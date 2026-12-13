package dev.ai.elements.harness.search

import dev.ai.elements.core.agent.runTool
import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.chat.ToolApprover
import dev.ai.elements.core.model.sourceDetails
import dev.ai.elements.core.model.SourcePart
import dev.ai.elements.core.model.ToolCategory
import dev.ai.elements.harness.AgentHarness
import dev.ai.elements.harness.ModelBinding
import dev.ai.elements.harness.runHeadless
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class WebSearchTest {
    private val args = """{"query":" Kotlin "}"""
    private val hit = SearchItem("Kotlin", "https://kotlinlang.org/", "x".repeat(900))

    @Test fun ordinaryAgentGetsBoundedResultsAndSourcesWithNoNetwork() = runTest {
        val search = WebSearch(WebSearchProvider {
            assertEquals("Kotlin", it.query)
            assertEquals(2, it.maxResults)
            listOf(
                SearchItem("unsafe", "javascript:alert(1)", ""),
                SearchItem("userinfo", "https://user:secret@example.org", ""),
                hit.withMetadata("custom", "2026-01-02", retrievedAt = "2026-05-10T12:30:00Z"),
                hit.withMetadata("custom", updatedAt = "2026-02-02T13:00", retrievedAt = "2026-05-10T12:30:00Z"),
                SearchItem("One", "https://example.org/", ""), SearchItem("Two", "https://example.net/", ""),
            )
        }, maxResults = 2, source = "Example")
        val model = ModelBinding { tools, _, approver ->
            ChatBackend {
                flow {
                    val result = runTool(tools, approver, "s", "web_search", args)
                    emit(ChatEvent.TextDelta("t", result))
                    emit(ChatEvent.Finish)
                }
            }
        }
        val agent = AgentHarness(model, capabilities = { listOf(search) })
        val reply = agent.runHeadless("research", ToolApprover.AlwaysApprove)
        assertEquals(listOf(hit.url, "https://example.org/"), reply.parts.filterIsInstance<SourcePart>().map { it.url })
        assertEquals("custom", reply.sourceDetails.first().providerId)
        assertEquals("2026-02-02T13:00", reply.sourceDetails.first().updatedAt)
        assertEquals("2026-01-02", reply.sourceDetails.first().publishedAt)
        assertNull(reply.sourceDetails.last().retrievedAt)
        assertTrue(reply.sourceDetails.none { it.cited })
        assertTrue(reply.text.contains("[1] Kotlin"))
        assertTrue(reply.text.contains("published=2026-01-02"))
        assertTrue(reply.text.contains("updated=2026-02-02T13:00"))
        assertTrue(reply.text.contains("retrieved=2026-05-10T12:30:00Z"))
        assertFalse(reply.text.contains("x".repeat(801)))
        assertFalse(reply.text.contains("secret"))
    }

    @Test fun authorizationAndInvalidArgumentsPrecedeBudgetAndCalls() = runTest {
        var calls = 0
        val search = WebSearch(WebSearchProvider { calls++; listOf(hit) }, maxUses = 1, source = "Sample")
        val tools = search.tools()
        suspend fun invoke(approved: Boolean, input: String = args) = flow<ChatEvent> {
            runTool(tools, ToolApprover { approved }, "call", "web_search", input)
        }.toList()
        assertTrue(invoke(false).last() is ChatEvent.ToolDenied)
        for (bad in listOf("""{"query":true}""", """{"query":" "}""", """{"query":"x","provider":"other"}""")) {
            assertTrue(invoke(true, bad).last() is ChatEvent.ToolError)
        }
        assertEquals(0, calls)
        val events = invoke(true)
        val call = events.filterIsInstance<ChatEvent.ToolInputAvailable>().single()
        assertEquals(ToolCategory.SEARCH, call.category)
        assertEquals("Sample", call.source)
        assertTrue(events.last() is ChatEvent.ToolOutput)
        assertTrue(invoke(true).last() is ChatEvent.ToolError)
        assertEquals(1, calls)
        search.tools().single().execute(Json.parseToJsonElement(args).jsonObject)
        assertEquals(2, calls)
    }

    @Test fun exceptionsAreSanitizedTimeoutIsBoundedAndCancellationPropagates() = runTest {
        suspend fun failure(provider: WebSearchProvider) = runCatching {
            WebSearch(provider).tools().single().execute(Json.parseToJsonElement(args).jsonObject)
        }.exceptionOrNull()
        assertFalse(failure { error("secret") }!!.message!!.contains("secret"))
        assertTrue(failure { awaitCancellation() }!!.message!!.contains("timed out"))
        assertTrue(failure { throw CancellationException() } is CancellationException)
    }
}
