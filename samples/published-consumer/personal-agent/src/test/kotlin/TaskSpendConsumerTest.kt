package dev.ai.elements.samples.personalagent

import com.sun.net.httpserver.HttpServer
import dev.ai.elements.core.agent.AgentTool
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.harness.runtime.FileToolSpend
import dev.ai.elements.harness.runtime.ToolPrice
import dev.ai.elements.harness.runtime.ToolSpendLimits
import dev.ai.elements.harness.runtime.UsageKind
import dev.ai.elements.harness.runtime.VendorCharge
import dev.ai.elements.harness.runtime.reconcileUsage
import kotlinx.serialization.json.JsonObject
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.harness.AgentHarness
import dev.ai.elements.harness.ModelCandidate
import dev.ai.elements.harness.ModelRouter
import dev.ai.elements.harness.runtime.FileTaskSpend
import dev.ai.elements.harness.runtime.FileTaskStore
import dev.ai.elements.harness.runtime.ModelPrice
import dev.ai.elements.harness.runtime.SpendLimits
import dev.ai.elements.harness.runtime.TaskRuntime
import java.math.BigDecimal
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TaskSpendConsumerTest {
    @get:Rule val dir = TemporaryFolder()

    @Test fun publishedRuntimeChargesOneAccountAcrossConversations() = runBlocking<Unit> {
        val requests = AtomicInteger()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            exchange.use {
                requests.incrementAndGet()
                it.requestBody.readBytes()
                val body = """{"message":{"role":"assistant","content":"ok"},"done":true,"prompt_eval_count":10,"eval_count":5}"""
                it.responseHeaders.add("Content-Type", "application/x-ndjson")
                it.sendResponseHeaders(200, body.length.toLong())
                it.responseBody.write(body.encodeToByteArray())
            }
        }
        server.start()
        try {
            val profile = ProviderProfile("fixture", "Local", ProviderKind.OLLAMA, "http://127.0.0.1:${server.address.port}", "demo")
            val spend = FileTaskSpend(dir.root.resolve("spend"), "account")
            val route = ModelRouter(listOf(ModelCandidate(profile.model)))
            val rates = mapOf(profile.model to ModelPrice(BigDecimal.ONE, BigDecimal("2")))
            val limits = SpendLimits(BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE)
            val tasks = TaskRuntime(this, FileTaskStore(dir.root.resolve("tasks"))) { task, approver ->
                val model = spend.model(task, route, profile, limits, rates, stillAuthorized = { true })
                AgentHarness(model).backend(approver)
            }
            suspend fun submit(thread: String): AgentTaskStatus {
                val id = tasks.submit(thread, "worker", "hello")
                val run = tasks.tasks.value.single { it.id == id }.runId
                return withTimeout(10_000) { requireNotNull(tasks.await(id, run)).status }
            }
            assertEquals(AgentTaskStatus.COMPLETED, submit("one"))
            assertEquals(AgentTaskStatus.FAILED, submit("two"))
            assertEquals(0, BigDecimal("0.00002").compareTo(spend.entries().single().estimatedUsd))
            assertEquals(1, requests.get())

            val owner = tasks.tasks.value.single { it.conversationId == "one" }
            val tools = FileToolSpend(dir.root.resolve("tools"), "account")
            val lookup = object : AgentTool {
                override val name = "lookup"
                override val description = "Local lookup"
                override val parameters = JsonObject(emptyMap())
                override suspend fun execute(arguments: JsonObject) = "result"
            }
            val fee = BigDecimal("0.02")
            val paid = tools.wrap(owner, lookup, ToolSpendLimits(BigDecimal.ONE, BigDecimal.ONE),
                mapOf(lookup.name to ToolPrice(fee)), { true }) { "lookup-1" }
            assertEquals("result", paid.execute(JsonObject(emptyMap())))
            val model = FileTaskSpend(dir.root.resolve("spend"), "account").usageRecords().single()
            val bill = listOf(
                VendorCharge("model-line", model.matchKey, UsageKind.MODEL, BigDecimal("0.00002")),
                VendorCharge("tool-line", "lookup-1", UsageKind.TOOL, fee),
            )
            val report = reconcileUsage(listOf(model) + tools.usageRecords(), bill)
            assertEquals(2, report.matchedCount)
            assertTrue(report.discrepancies.isEmpty())
            assertEquals(0, report.deltaUsd.signum())
            tools.reconcile(bill, now = 1000)
            tools.reconcile(bill, now = 2000)
            assertEquals(1000L, tools.entries().single().reconciledAt)
            assertEquals(0, fee.compareTo(tools.totalUsd()))
        } finally {
            server.stop(0)
        }
    }
}
