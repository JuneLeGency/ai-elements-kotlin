package dev.ai.elements.demo

import dev.ai.elements.core.agent.AgentTool
import dev.ai.elements.core.agent.StaticCapability
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.harness.AgentHarness
import dev.ai.elements.harness.ModelCandidate
import dev.ai.elements.harness.ModelRouter
import dev.ai.elements.harness.runtime.DiscrepancyReason
import dev.ai.elements.harness.runtime.FileTaskSpend
import dev.ai.elements.harness.runtime.FileTaskStore
import dev.ai.elements.harness.runtime.FileToolSpend
import dev.ai.elements.harness.runtime.ModelPrice
import dev.ai.elements.harness.runtime.SpendLimits
import dev.ai.elements.harness.runtime.TaskRuntime
import dev.ai.elements.harness.runtime.ToolPrice
import dev.ai.elements.harness.runtime.ToolSpendLimits
import dev.ai.elements.harness.runtime.ToolSpendStatus
import dev.ai.elements.harness.runtime.UsageKind
import dev.ai.elements.harness.runtime.UsageRecord
import dev.ai.elements.harness.runtime.VendorCharge
import dev.ai.elements.harness.runtime.reconcileUsage
import java.math.BigDecimal
import java.net.InetAddress
import java.net.ServerSocket
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolBillingFlowTest {
    @Test fun metersModelAndToolSeparatelyViaAgentLoopAndReconcilesVendorStatement() = runBlocking<Unit> {
        ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 15_000
            val p = ProviderProfile(
                UUID.randomUUID().toString(), "Billing", ProviderKind.OLLAMA, "http://127.0.0.1:${server.localPort}", "local",
            )
            val app = resetDemoApp(p).also { it.leanAgent() }
            val modelFile = app.cacheDir.resolve("model-spend-${UUID.randomUUID()}.json")
            val toolFile = app.cacheDir.resolve("tool-spend-${UUID.randomUUID()}.json")
            val taskFile = app.cacheDir.resolve("billing-tasks-${UUID.randomUUID()}.json")
            val modelSpend = FileTaskSpend(modelFile, "acct-bill")
            val toolSpend = FileToolSpend(toolFile, "acct-bill")
            val modelLimits = SpendLimits(BigDecimal("0.10"), BigDecimal("0.05"), BigDecimal("0.01"))
            val modelPrices = mapOf("local" to ModelPrice(BigDecimal("2.00"), BigDecimal("4.00")))
            val toolLimits = ToolSpendLimits(BigDecimal("0.10"), BigDecimal("0.05"))
            val toolPrices = mapOf("paid_lookup" to ToolPrice(BigDecimal("0.015")))
            val router = ModelRouter(listOf(ModelCandidate("local", supportsTools = true)))
            val rawTool = object : AgentTool {
                override val name = "paid_lookup"
                override val description = "Paid lookup"
                override val parameters = JsonObject(emptyMap())
                override suspend fun execute(arguments: JsonObject) = "secret-lookup-output"
            }
            val tasks = TaskRuntime(this, FileTaskStore(taskFile)) { task, approver ->
                val binding = modelSpend.model(task, router, p, modelLimits, modelPrices, stillAuthorized = { true })
                val wrapped = toolSpend.wrap(task, rawTool, toolLimits, toolPrices, stillAuthorized = { true })
                AgentHarness(binding, capabilities = { listOf(StaticCapability(tools = listOf(wrapped))) }).backend(approver)
            }
            try {
                val calls = async(Dispatchers.IO) {
                    val toolCall = """{"message":{"role":"assistant","tool_calls":[{"id":"vendor-call-9","function":{"name":"paid_lookup","arguments":{}}}]},"done":true,"prompt_eval_count":10,"eval_count":5}"""
                    val finalReply = """{"message":{"role":"assistant","content":"Done"},"done":true,"prompt_eval_count":20,"eval_count":10}"""
                    listOf(
                        server.ollamaReply(200, toolCall),
                        server.ollamaReply(200, finalReply),
                    )
                }
                val id = tasks.submit("conv", "worker", "look it up")
                val runId = tasks.tasks.value.single { it.id == id }.runId
                val finished = withTimeout(10_000) { requireNotNull(tasks.await(id, runId)) }
                calls.await()
                assertEquals(AgentTaskStatus.COMPLETED, finished.status)

                val modelEntries = modelSpend.entries(id)
                val toolEntry = toolSpend.entries(id).single()
                assertEquals(2, modelEntries.size)
                assertEquals(ToolSpendStatus.SETTLED, toolEntry.status)
                assertEquals(0, BigDecimal("0.015").compareTo(toolEntry.effectiveUsd))
                assertFalse("secret-lookup-output" in toolFile.readText())

                // Reconcile the tool ledger with a slightly higher vendor fee (0.018).
                val toolReport = toolSpend.reconcile(
                    listOf(VendorCharge("inv-tool-1", toolEntry.callId, UsageKind.TOOL, BigDecimal("0.018"))),
                    now = System.currentTimeMillis(),
                )
                assertEquals(1, toolReport.matchedCount)
                assertEquals(DiscrepancyReason.OVERCHARGED, toolReport.discrepancies.single().reason)
                assertEquals(ToolSpendStatus.RECONCILED, toolSpend.entries(id).single().status)

                // Combined reconciliation across both MODEL and TOOL records.
                val modelRecords = modelEntries.mapIndexed { idx, entry ->
                    UsageRecord("m-$idx", UsageKind.MODEL, requireNotNull(entry.estimatedUsd), confirmed = true)
                }
                val combined = reconcileUsage(
                    localRecords = modelRecords + toolSpend.usageRecords(id),
                    vendorCharges = listOf(
                        VendorCharge("inv-m0", "m-0", UsageKind.MODEL, requireNotNull(modelEntries[0].estimatedUsd)),
                        VendorCharge("inv-m1", "m-1", UsageKind.MODEL, requireNotNull(modelEntries[1].estimatedUsd)),
                        VendorCharge("inv-tool-1", toolEntry.callId, UsageKind.TOOL, BigDecimal("0.018")),
                    ),
                )
                assertEquals(3, combined.matchedCount)
                assertTrue(combined.discrepancies.isEmpty())
                assertEquals(0, BigDecimal.ZERO.compareTo(combined.deltaUsd))
            } finally {
                modelFile.delete()
                toolFile.delete()
                taskFile.delete()
                app.providers.remove(p.id)
            }
        }
    }
}
