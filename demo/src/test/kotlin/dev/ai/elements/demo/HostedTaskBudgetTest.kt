package dev.ai.elements.demo

import com.sun.net.httpserver.HttpServer
import dev.ai.elements.core.agent.CalculatorTool
import dev.ai.elements.core.agent.StaticCapability
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.core.provider.openai.ResponsesWebSearch
import dev.ai.elements.harness.AgentHarness
import dev.ai.elements.harness.runtime.FileTaskStore
import dev.ai.elements.harness.runtime.TaskPolicy
import dev.ai.elements.harness.runtime.TaskRuntime
import dev.ai.elements.harness.runtime.reserveProviderToolCalls
import dev.ai.elements.harness.runtime.selectedCapabilities
import dev.ai.elements.harness.runtime.settleProviderToolCalls
import dev.ai.elements.harness.search.responsesSearchModel
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class HostedTaskBudgetTest {
    @get:Rule val storage = TemporaryFolder()

    @Test fun twoAvailableSlotsCoverOneSearchAndOneLocalCallThenOnlyTheAnswer() = runBlocking<Unit> {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val requests = CopyOnWriteArrayList<JsonObject>()
        val checkpoints = CopyOnWriteArrayList<Int>()
        val store = FileTaskStore(storage.root.resolve("tasks.json"))
        server.createContext("/responses") { exchange ->
            requests += Json.parseToJsonElement(exchange.requestBody.bufferedReader().readText()).jsonObject
            val snapshot = runBlocking { store.load().single() }
            checkpoints += if (snapshot.restartable) -1 else snapshot.attempts.single().toolCalls
            val events = if (requests.size == 1) listOf(
                """{"type":"response.output_item.done","item":{"id":"ws","type":"web_search_call","status":"completed","action":{"type":"search","query":"Kotlin"}}}""",
                """{"type":"response.output_item.done","item":{"id":"fn","type":"function_call","call_id":"sum","name":"calculate","arguments":"{\"expression\":\"2+2\"}"}}""",
            ) else listOf("""{"type":"response.output_text.delta","item_id":"answer","delta":"Four."}""")
            val done = """{"type":"response.completed","response":{"usage":{"input_tokens":10,"output_tokens":3}}}"""
            val bytes = (events + done).joinToString("") { "data: $it\n\n" }.toByteArray()
            exchange.responseHeaders.add("Content-Type", "text/event-stream")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val profile = ProviderProfile("test", "test", ProviderKind.OPENAI_RESPONSES,
                "http://127.0.0.1:${server.address.port}", "fixture")
            val runtime = TaskRuntime(this, store, policy = {
                TaskPolicy(maxTaskToolCalls = 2, allowedTools = setOf("web_search", "calculate"), allowLocalRestart = true)
            }) { _, approver ->
                val search = ResponsesWebSearch(
                    maxUses = 3,
                    reserve = { reserveProviderToolCalls("web_search", it) },
                    settle = { settleProviderToolCalls("web_search", it) },
                )
                AgentHarness(profile.responsesSearchModel("fixture", search), capabilities = {
                    selectedCapabilities(setOf("calc"), mapOf("calc" to { StaticCapability(tools = listOf(CalculatorTool)) }))
                }).backend(approver)
            }
            val id = runtime.submit("chat", "worker", "Search, then add")
            val runId = runtime.tasks.value.single().runId
            val result = withTimeout(10_000) { requireNotNull(runtime.await(id, runId)) }
            assertEquals(AgentTaskStatus.COMPLETED, result.status)
            assertEquals(listOf(2, 2), checkpoints.toList())
            assertEquals("2", requests.first()["max_tool_calls"].toString())
            assertFalse("max_tool_calls" in requests.last())
            assertFalse(requests.last()["tools"].toString().contains("web_search"))
            assertTrue(requests.last()["input"].toString().contains("function_call_output"))
            assertEquals(2, result.attempts.single().toolCalls)
            assertEquals(26L, result.attempts.single().tokens)
            assertEquals("Four.", result.messages.last().text)
        } finally {
            server.stop(0)
        }
    }
}
