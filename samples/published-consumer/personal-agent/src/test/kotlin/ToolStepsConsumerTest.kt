package dev.ai.elements.samples.personalagent

import com.sun.net.httpserver.HttpServer
import dev.ai.elements.core.agent.AgentTool
import dev.ai.elements.core.agent.CalculatorTool
import dev.ai.elements.core.agent.StaticCapability
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.harness.AgentHarness
import dev.ai.elements.harness.ModelCandidate
import dev.ai.elements.harness.ModelRouter
import dev.ai.elements.harness.runtime.FileTaskStore
import dev.ai.elements.harness.runtime.FileToolSteps
import dev.ai.elements.harness.runtime.TaskPolicy
import dev.ai.elements.harness.runtime.TaskRuntime
import dev.ai.elements.harness.runtime.selectedCapabilities
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.json.JsonObject
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ToolStepsConsumerTest {
    @get:Rule val dir = TemporaryFolder()

    @Test fun resumeUsesStoredToolMessagesFromTheInstalledAars() = runBlocking<Unit> {
        val requests = CopyOnWriteArrayList<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            exchange.use {
                requests += it.requestBody.bufferedReader().readText()
                val reply = when (requests.size) {
                    1 -> """{"message":{"role":"assistant","tool_calls":[{"id":"a","function":{"name":"calculate","arguments":{"expression":"8*9"}}}]},"done":true}"""
                    2 -> return@use
                    else -> """{"message":{"role":"assistant","content":"ok"},"done":true}"""
                }
                it.responseHeaders.add("Content-Type", "application/x-ndjson")
                it.sendResponseHeaders(200, reply.length.toLong())
                it.responseBody.write(reply.encodeToByteArray())
            }
        }
        server.start()
        try {
            val profile = ProviderProfile("fixture", "Local", ProviderKind.OLLAMA, "http://127.0.0.1:${server.address.port}", "demo")
            val model = ModelRouter(listOf(ModelCandidate(profile.model, supportsTools = true))).model(profile, { true })
            val reads = setOf(CalculatorTool.name)
            val steps = FileToolSteps(dir.root.resolve("steps"), "account")
            fun runtime() = TaskRuntime(this, FileTaskStore(dir.root.resolve("tasks")), policy = {
                TaskPolicy(readOnlyTools = reads, allowLocalRestart = true, maxTaskToolCalls = 1)
            }) { task, approver ->
                AgentHarness(steps.bind(task, model, reads) { true }, capabilities = {
                    selectedCapabilities(setOf("math"), mapOf("math" to { StaticCapability(tools = listOf(CalculatorTool)) }))
                }).backend(approver)
            }
            val first = runtime()
            val id = first.submit("chat", "worker", "calculate")
            val run = first.tasks.value.single().runId
            val old = withTimeout(10_000) { requireNotNull(first.await(id, run)) }
            assertEquals(AgentTaskStatus.FAILED, old.status)
            assertEquals(1, steps.completedCalls(old, run))
            val next = runtime()
            next.restore()
            assertTrue(next.restart(id, run))
            val current = next.tasks.value.single().runId
            val result = withTimeout(10_000) { requireNotNull(next.await(id, current)) }
            assertEquals(AgentTaskStatus.COMPLETED, result.status)
            assertEquals(0, result.attempts.last().toolCalls)
            assertTrue(requests[1].contains("72"))
            assertEquals(requests[1], requests[2])
        } finally {
            server.stop(0)
        }
    }

    @Test fun aSlowReadLetsTheModelArrangeAnotherReadBeforeDelivery() = runBlocking<Unit> {
        val bodies = CopyOnWriteArrayList<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            exchange.use {
                bodies += it.requestBody.bufferedReader().readText()
                val n = bodies.size
                val reply = if (n <= 2) {
                    """{"message":{"role":"assistant","tool_calls":[{"id":"c$n","function":{"name":"read$n","arguments":{}}}]},"done":true}"""
                } else """{"message":{"role":"assistant","content":"finished"},"done":true}"""
                it.responseHeaders.add("Content-Type", "application/x-ndjson")
                it.sendResponseHeaders(200, reply.length.toLong())
                it.responseBody.write(reply.encodeToByteArray())
            }
        }
        server.start()
        try {
            val ready = CompletableDeferred<Unit>()
            val reads = setOf("read1", "read2")
            val tools = reads.map { id ->
                object : AgentTool {
                    override val name = id
                    override val description = id
                    override val parameters = JsonObject(emptyMap())
                    override suspend fun execute(arguments: JsonObject): String {
                        if (id == "read1") withTimeout(5_000) { ready.await() } else ready.complete(Unit)
                        return "result-$id"
                    }
                }
            }
            val profile = ProviderProfile("fixture", "Local", ProviderKind.OLLAMA, "http://127.0.0.1:${server.address.port}", "demo")
            val model = ModelRouter(listOf(ModelCandidate(profile.model, supportsTools = true))).model(profile, { true })
            val steps = FileToolSteps(dir.root.resolve("steps"), "account")
            val tasks = TaskRuntime(this, FileTaskStore(dir.root.resolve("tasks")), policy = {
                TaskPolicy(readOnlyTools = reads, allowLocalRestart = true, maxTaskToolCalls = 2)
            }) { task, approver ->
                AgentHarness(steps.bindBackground(task, model, reads, afterMillis = 20) { true }, capabilities = {
                    selectedCapabilities(setOf("reads"), mapOf("reads" to { StaticCapability(tools = tools) }))
                }).backend(approver)
            }
            val id = tasks.submit("chat", "worker", "read")
            val run = tasks.tasks.value.single().runId
            val done = withTimeout(10_000) { requireNotNull(tasks.await(id, run)) }
            assertEquals(AgentTaskStatus.COMPLETED, done.status)
            assertEquals(2, steps.completedCalls(done, run))
            assertEquals(3, bodies.size)
            assertTrue("pending" in bodies[1])
            assertTrue("result-read1" in bodies[2] && "result-read2" in bodies[2] && "pending" !in bodies[2])
        } finally {
            server.stop(0)
        }
    }
}
