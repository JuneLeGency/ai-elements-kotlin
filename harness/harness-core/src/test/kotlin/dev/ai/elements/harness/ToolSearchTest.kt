package dev.ai.elements.harness

import com.sun.net.httpserver.HttpServer
import dev.ai.elements.core.agent.AgentTool
import dev.ai.elements.core.agent.StaticCapability
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.chat.ToolApprover
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.TextPart
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/** Only the model is simulated. Each request goes through the ordinary provider adapter. */
class ToolSearchTest {
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val replies = ConcurrentLinkedQueue<String>()
    private val requests = CopyOnWriteArrayList<JsonObject>()
    private val schemas = CopyOnWriteArrayList<String>()
    private val history = listOf(Message("u", Role.USER, listOf(TextPart("t", "Look up details"))))
    private var invocations = 0

    @Before fun start() {
        server.createContext("/") { exchange ->
            val request = Json.parseToJsonElement(exchange.requestBody.bufferedReader().use { it.readText() }).jsonObject
            requests += request
            schemas += request["tools"].toString()
            val body = replies.poll().orEmpty().encodeToByteArray()
            val type = if (exchange.requestURI.path == "/api/chat") "application/x-ndjson" else "text/event-stream"
            exchange.responseHeaders.add("Content-Type", type)
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
    }

    @After fun stop() = server.stop(0)

    private fun profile(kind: ProviderKind) = ProviderProfile("local", "Local", kind, "http://127.0.0.1:${server.address.port}", "example")

    private fun tool(name: String, description: String) = object : AgentTool {
        override val name = name
        override val description = description
        override val parameters = Json.parseToJsonElement("""{"type":"object","properties":{}}""").jsonObject
        override val requiresApproval = true
        override suspend fun execute(arguments: JsonObject): String {
            invocations++
            return "approved"
        }
    }

    private fun backend(
        kind: ProviderKind,
        approver: ToolApprover = ToolApprover { false },
        limit: Int = 1,
    ) = ToolSearch(setOf("lookup_report", "find_data"), limit).let { discovery ->
        AgentHarness(
            discovery.model(profile(kind)),
            capabilities = { listOf(discovery, StaticCapability(tools = listOf(
                tool("find_data", "Lookup report data"),
                tool("lookup_report", "Find a document"),
                tool("clock", "Get time"),
            ))) },
        ).backend(approver)
    }

    private fun sse(vararg data: String) = data.joinToString("") { "data: $it\n\n" }
    private fun call(name: String, args: String) =
        """{"message":{"role":"assistant","tool_calls":[{"function":{"name":"$name","arguments":$args}}]},"done":true}""" + "\n"
    private val finish = """{"message":{"role":"assistant","content":"ok"},"done":true}""" + "\n"

    @Test fun historyWindowAndDiscoveryComposeOnAllClientFormats() = runBlocking<Unit> {
        val messages = listOf("original-goal", "first-answer", "omit-question", "omit-answer", "current-question")
            .mapIndexed { i, text ->
                Message("m$i", if (i % 2 == 0) Role.USER else Role.ASSISTANT, listOf(TextPart("text", text)))
            }
        val catalog = ToolSearch(setOf("lookup_report"))
        for (kind in listOf(ProviderKind.OLLAMA, ProviderKind.OPENAI, ProviderKind.OPENAI_RESPONSES, ProviderKind.ANTHROPIC, ProviderKind.GEMINI)) {
            replies += when (kind) {
                ProviderKind.OLLAMA -> finish
                ProviderKind.OPENAI_RESPONSES -> sse("""{"type":"response.completed","response":{}}""")
                else -> sse("[DONE]")
            }
            val model = catalog.model(profile(kind)).withHistoryWindow(HistoryWindow(3))
            val agent = AgentHarness(model, capabilities = {
                listOf(catalog, StaticCapability(tools = listOf(tool("lookup_report", "Read a report"))))
            })
            val events = agent.backend(ToolApprover.AlwaysApprove).withToolLoopDetection().stream(messages).toList()
            assertEquals(kind.name, ChatEvent.Finish, events.last())
            val body = requests.last().toString()
            for (value in listOf("original-goal", "first-answer", "current-question", "search_tools", "2 earlier messages")) {
                assertTrue("$kind missing $value", value in body)
            }
            assertFalse(kind.name, "omit-" in body || "lookup_report" in body)
        }
        assertEquals(5, requests.size)
    }

    @Test fun discoversOnlyTheMatchedToolAcrossFiveClientFormats() = runBlocking<Unit> {
        val args = """{"queries":["LOOKUP_REPORT"]}"""
        val quoted = JsonPrimitive(args)
        for (kind in listOf(ProviderKind.OLLAMA, ProviderKind.OPENAI, ProviderKind.OPENAI_RESPONSES, ProviderKind.ANTHROPIC, ProviderKind.GEMINI)) {
            schemas.clear()
            replies += when (kind) {
                ProviderKind.OLLAMA -> call("search_tools", args)
                ProviderKind.OPENAI -> sse(
                    """{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c","function":{"name":"search_tools","arguments":$quoted}}]}}]}""", "[DONE]",
                )
                ProviderKind.OPENAI_RESPONSES -> sse(
                    """{"type":"response.output_item.done","item":{"id":"i","type":"function_call","call_id":"c","name":"search_tools","arguments":$quoted}}""",
                    """{"type":"response.completed","response":{}}""",
                )
                ProviderKind.ANTHROPIC -> sse(
                    """{"type":"content_block_start","index":0,"content_block":{"type":"tool_use","id":"c","name":"search_tools","input":{}}}""",
                    """{"type":"content_block_delta","index":0,"delta":{"type":"input_json_delta","partial_json":$quoted}}""",
                    """{"type":"content_block_stop","index":0}""",
                )
                ProviderKind.GEMINI -> sse(
                    """{"candidates":[{"content":{"role":"model","parts":[{"functionCall":{"name":"search_tools","args":$args}}]}}]}""",
                )
                else -> error("unsupported")
            }
            replies += when (kind) {
                ProviderKind.OLLAMA -> finish
                ProviderKind.OPENAI_RESPONSES -> sse("""{"type":"response.completed","response":{}}""")
                else -> sse("[DONE]")
            }
            val events = backend(kind).stream(history).toList()
            assertEquals(kind.name, ChatEvent.Finish, events.last())
            assertEquals(kind.name, 2, schemas.size)
            assertTrue(schemas.all { "search_tools" in it && "clock" in it && "find_data" !in it })
            assertFalse("lookup_report" in schemas.first())
            assertTrue("lookup_report" in schemas.last())
            assertEquals(0, invocations)
        }
    }

    @Test fun cannotGuessHiddenNamesOrCarryAccessAcrossTurnsAndApprovalStillRuns() = runBlocking<Unit> {
        val lookup = call("search_tools", """{"queries":["document"]}""")
        val use = call("lookup_report", "{}")
        val backend = backend(ProviderKind.OLLAMA)
        val stream = backend.stream(history)
        repeat(2) {
            replies.addAll(listOf(use, lookup, lookup, use, finish))
            val events = stream.toList()
            assertEquals(1, events.filterIsInstance<ChatEvent.ToolError>().size)
            assertEquals(1, events.filterIsInstance<ChatEvent.ToolDenied>().size)
            assertFalse("lookup_report" in schemas[0])
            assertEquals(1, Regex("lookup_report").findAll(schemas.last()).count())
            schemas.clear()
        }
        assertEquals(0, invocations)
        replies.addAll(listOf(lookup, use, finish))
        backend(ProviderKind.OLLAMA, ToolApprover.AlwaysApprove).stream(history).toList()
        assertEquals(1, invocations)
    }

    @Test fun malformedAndEmptyMatchesDoNotExposeDefinitions() = runBlocking<Unit> {
        replies += call("search_tools", """{"queries":"bad"}""")
        replies += call("search_tools", """{"queries":["document"],"other":true}""")
        replies += call("search_tools", """{"queries":["nomatches"]}""")
        replies += finish
        val events = backend(ProviderKind.OLLAMA).stream(history).toList()
        assertEquals(2, events.filterIsInstance<ChatEvent.ToolError>().size)
        assertEquals("No matching tools.", events.filterIsInstance<ChatEvent.ToolOutput>().single().output)
        assertTrue(schemas.none { "lookup_report" in it || "find_data" in it })
    }

    @Test fun rejectsUnsupportedProfilesAndMissingDiscoveryBeforeDispatch() {
        assertTrue(runCatching { ToolSearch(setOf("search_tools")) }.isFailure)
        assertTrue(runCatching { ToolSearch(setOf("a"), 0) }.isFailure)
        val discovery = ToolSearch(setOf("a"))
        for (kind in ProviderKind.entries.filter { it.serverSideAgent || it == ProviderKind.MOCK }) {
            assertTrue(runCatching { discovery.model(profile(kind)) }.isFailure)
        }
        val local = profile(ProviderKind.OLLAMA)
        assertTrue(runCatching { discovery.model(local.copy(useTools = false)) }.isFailure)
        assertTrue(runCatching { discovery.model(local).backend(emptyList(), "", ToolApprover.AlwaysApprove) }.isFailure)
        assertTrue(schemas.isEmpty())
    }
}
