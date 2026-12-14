package dev.ai.elements.harness.runtime

import com.sun.net.httpserver.HttpServer
import dev.ai.elements.core.agent.AgentTool
import dev.ai.elements.core.agent.StaticCapability
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.harness.AgentHarness
import dev.ai.elements.harness.ModelCandidate
import dev.ai.elements.harness.ModelRouter
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Test

class TaskModelRouterTest {
    private class Store : TaskStore {
        private var data = emptyList<AgentTask>()
        override suspend fun load() = data
        override suspend fun save(tasks: List<AgentTask>) { data = tasks }
    }

    private fun router(port: Int) = ModelRouter(
        listOf(ModelCandidate("primary", true), ModelCandidate("backup", true)),
        fallbackOn = setOf(429),
    ).model(ProviderProfile("fixture", "Local", ProviderKind.OLLAMA, "http://127.0.0.1:$port", "primary"), { true })

    @Test fun fallbackKeepsTaskIdentityAndTheOriginalUsageBudget() = runBlocking<Unit> {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val models = CopyOnWriteArrayList<String>()
        server.createContext("/") { exchange ->
            exchange.use {
                val request = Json.parseToJsonElement(it.requestBody.bufferedReader().readText()).jsonObject
                models += request.getValue("model").jsonPrimitive.content
                if (models.size == 1) {
                    it.sendResponseHeaders(429, -1)
                    return@use
                }
                val message = """{"message":{"role":"assistant","tool_calls":[{"function":{"name":"lookup","arguments":{}}}]},"done":true,"prompt_eval_count":2,"eval_count":1}"""
                val bytes = (message + "\n").encodeToByteArray()
                it.responseHeaders.add("Content-Type", "application/x-ndjson")
                it.sendResponseHeaders(200, bytes.size.toLong())
                it.responseBody.use { output -> output.write(bytes) }
            }
        }
        server.start()
        val calls = AtomicInteger()
        val tool = object : AgentTool {
            override val name = "lookup"
            override val description = "Lookup"
            override val parameters = JsonObject(emptyMap())
            override suspend fun execute(arguments: JsonObject): String = calls.incrementAndGet().toString()
        }
        try {
            val runtime = TaskRuntime(this, Store(), policy = {
                TaskPolicy(maxTaskToolCalls = 1, maxTokens = 100)
            }) { _, approver ->
                AgentHarness(router(server.address.port), capabilities = {
                    selectedCapabilities(setOf("local"), mapOf("local" to { StaticCapability(tools = listOf(tool)) }))
                }).backend(approver)
            }
            val id = runtime.submit("thread", "pinned-model", "test")
            val run = runtime.tasks.value.single().runId
            val end = withTimeout(10_000) { requireNotNull(runtime.await(id, run)) }
            assertEquals(run, end.runId)
            assertEquals("TOOL_LIMIT", end.attempts.single().failure)
            // Both distinct requests are reported, but only the first may enter the tool.
            assertEquals(2, end.attempts.single().toolCalls)
            assertEquals(1, calls.get())
            assertEquals(listOf("primary", "backup", "backup"), models)
        } finally {
            server.stop(0)
        }
    }

    @Test fun stoppingAStalledProviderFreesTheWorkerAndNeverRetries() = runBlocking<Unit> {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val first = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        val requests = AtomicInteger()
        server.createContext("/") { exchange ->
            exchange.use {
                requests.incrementAndGet()
                check(it.requestBody.use { body -> body.readBytes().isNotEmpty() })
                first.complete(Unit)
                release.await(6, TimeUnit.SECONDS)
            }
        }
        server.start()
        try {
            val runtime = TaskRuntime(this, Store(), maxConcurrent = 1) { task, approver ->
                if (task.goal == "slow") AgentHarness(router(server.address.port)).backend(approver)
                else ChatBackend { flowOf(ChatEvent.TextDelta("text", "next")) }
            }
            val id = runtime.submit("owner", "slow", "slow")
            withTimeout(10_000) { first.await() }
            val job = runtime.tasks.value.single()
            val second = runtime.submit("owner", "fast", "fast")
            val run = runtime.tasks.value.single { it.id == second }.runId
            assertTrue(runtime.cancel(id, job.runId))
            val done = withTimeout(2_500) { requireNotNull(runtime.await(second, run)) }
            assertEquals(AgentTaskStatus.COMPLETED, done.status)
            assertEquals(AgentTaskStatus.CANCELLED, runtime.tasks.value.single { it.id == id }.status)
            assertEquals(1, requests.get())
        } finally {
            release.countDown()
            server.stop(0)
        }
    }
}
