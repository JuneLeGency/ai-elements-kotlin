package dev.ai.elements.harness.runtime

import com.sun.net.httpserver.HttpServer
import dev.ai.elements.core.agent.AgentTool
import dev.ai.elements.core.agent.StaticCapability
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.harness.AgentHarness
import dev.ai.elements.harness.ToolSearch
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class TaskToolSearchTest {
    private class Store : TaskStore {
        private var data = emptyList<AgentTask>()
        override suspend fun load() = data
        override suspend fun save(tasks: List<AgentTask>) { data = tasks }
    }

    @Test fun discoveryHonorsAdmissionBudgetAndRevocation() = runBlocking<Unit> {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val schemas = CopyOnWriteArrayList<String>()
        val revoked = AtomicBoolean(false)
        val revokeOnUse = AtomicBoolean(false)
        val calls = AtomicInteger()
        server.createContext("/api/chat") { exchange ->
            val body = Json.parseToJsonElement(exchange.requestBody.bufferedReader().use { it.readText() }).jsonObject
            schemas += body.getValue("tools").toString()
            val call = when (schemas.size) {
                1 -> """{"name":"search_tools","arguments":{"queries":["allowed","restricted"]}}"""
                2 -> {
                    if (revokeOnUse.get()) revoked.set(true)
                    """{"name":"allowed","arguments":{}}"""
                }
                else -> null
            }
            val text = if (call == null) """{"message":{"role":"assistant","content":"done"},"done":true}"""
                else """{"message":{"role":"assistant","tool_calls":[{"function":$call}]},"done":true}"""
            val bytes = (text + "\n").encodeToByteArray()
            exchange.responseHeaders.add("Content-Type", "application/x-ndjson")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val discovery = ToolSearch(setOf("allowed", "restricted"))
            val profile = ProviderProfile("example", "Example", ProviderKind.OLLAMA, "http://127.0.0.1:${server.address.port}", "local")
            fun tool(name: String) = object : AgentTool {
                override val name = name
                override val description = "Look up information"
                override val parameters = JsonObject(emptyMap())
                override suspend fun execute(arguments: JsonObject) = calls.incrementAndGet().toString()
            }
            suspend fun run(limit: Int, revoke: Boolean): AgentTask {
                schemas.clear()
                revokeOnUse.set(revoke)
                val runtime = TaskRuntime(this@runBlocking, Store(), policy = {
                    TaskPolicy(allowedTools = setOf(ToolSearch.TOOL_NAME, "allowed"), maxToolCalls = limit)
                }) { _, approver ->
                    AgentHarness(discovery.model(profile), capabilities = {
                        selectedCapabilities(setOf("discover", "local"), mapOf(
                            "discover" to { discovery },
                            "local" to { StaticCapability(tools = listOf(tool("allowed"), tool("restricted"))) },
                        )) { it != "local" || !revoked.get() }
                    }).backend(approver)
                }
                val id = runtime.submit("owner", "agent", "test")
                val run = runtime.tasks.value.single().runId
                val task = withTimeout(10_000) { requireNotNull(runtime.await(id, run)) }
                assertTrue(schemas.none { "restricted" in it })
                assertFalse("allowed" in schemas.first())
                assertTrue("allowed" in schemas[1])
                return task
            }
            val successful = run(2, false)
            assertEquals(AgentTaskStatus.COMPLETED, successful.status)
            assertEquals(2, successful.attempts.single().toolCalls)
            assertEquals("TOOL_LIMIT", run(1, false).attempts.single().failure)
            assertEquals("TOOL_NOT_ALLOWED", run(2, true).attempts.single().failure)
            assertEquals(1, calls.get())
        } finally {
            server.stop(0)
        }
    }
}
