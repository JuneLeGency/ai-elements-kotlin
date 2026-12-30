package dev.ai.elements.demo

import dev.ai.elements.core.agent.AgentTool
import dev.ai.elements.core.agent.runTool
import dev.ai.elements.core.agent.withToolPrerequisite
import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.model.ToolState
import dev.ai.elements.harness.runtime.interactionFor
import kotlinx.coroutines.flow.flow
import dev.ai.elements.core.agent.StaticCapability
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.ToolDecision
import dev.ai.elements.demo.data.SearchSettings
import dev.ai.elements.demo.data.TaskSpendSettings
import kotlinx.coroutines.flow.first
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
    @Test fun changedSourceAfterParentApprovalDoesNotRunOrChargeTheTool() = runBlocking<Unit> {
        val app = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val dir = app.cacheDir.resolve("approval-${UUID.randomUUID()}").also { check(it.mkdir()) }
        val store = FileTaskStore(dir.resolve("tasks"))
        val ledger = FileToolSpend(dir.resolve("charges"), "fixture")
        val limits = ToolSpendLimits(BigDecimal("0.10"), BigDecimal("0.05"))
        val prices = mapOf("paid_lookup" to ToolPrice(BigDecimal("0.015")))
        var executions = 0
        var sourceVersion = 1
        val tool = object : AgentTool {
            override val name = "paid_lookup"
            override val description = name
            override val requiresApproval = true
            override val parameters = JsonObject(emptyMap())
            override suspend fun execute(arguments: JsonObject): String { executions++; return "private-result" }
        }
        val runtime = TaskRuntime(this, store) { task, approver ->
            val pinned = sourceVersion
            val wrapped = ledger.wrap(task, tool, limits, prices, stillAuthorized = { true })
            ChatBackend { flow {
                val result = runTool(listOf(wrapped), approver, "read", tool.name, "{}")
                emit(ChatEvent.TextDelta("answer", if (result == "source changed") "stopped" else "done"))
                emit(ChatEvent.Finish)
            } }.withToolPrerequisite { if (sourceVersion == pinned) null else "source changed" }
        }
        withTimeout(15000) {
            for (replace in listOf(true, false)) {
                val id = runtime.submit("room", "worker", "check")
                val pending = runtime.tasks.first { rows -> rows.any { it.id == id && it.needsAttention } }.single { it.id == id }
                val request = requireNotNull(pending.interactionFor("room"))
                val message = pending.messages.last()
                val displayed = message.parts.filterIsInstance<ToolPart>().single()
                val stale = pending.copy(messages = pending.messages.dropLast(1) +
                    message.copy(parts = listOf(displayed.copy(input = """{"source":"prior"}"""))))
                assertFalse(runtime.decideFromParent(requireNotNull(stale.interactionFor("room")), true) { true })
                assertFalse(runtime.decideFromParent(request, true) { it.conversationId == "other" })
                if (replace) sourceVersion++
                assertTrue(runtime.decideFromParent(request, true) { it.conversationId == "room" })
                assertFalse(runtime.decideFromParent(request, true) { true })
                val done = requireNotNull(runtime.await(id, pending.runId))
                assertEquals(AgentTaskStatus.COMPLETED, done.status)
                val restored = FileTaskStore(dir.resolve("tasks")).load().single { it.id == id }
                val call = restored.messages.last().parts.filterIsInstance<ToolPart>().single()
                val charges = FileToolSpend(dir.resolve("charges"), "fixture").entries(id)
                if (replace) {
                    assertEquals(ToolState.OUTPUT_DENIED, call.state)
                    assertEquals("source changed", call.errorText)
                    assertFalse("private-result" in restored.messages.toString())
                    assertEquals(0, executions)
                    assertTrue(charges.isEmpty())
                } else {
                    assertEquals(ToolState.OUTPUT_AVAILABLE, call.state)
                    assertEquals(1, executions)
                    assertEquals(ToolSpendStatus.SETTLED, charges.single().status)
                }
            }
        }
    }

    @Test fun demoBackgroundSearchHonorsApprovalAndRetainsBothReceiptsAfterReopening() = runBlocking<Unit> {
        ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 25000
            val profile = ProviderProfile(UUID.randomUUID().toString(), "Local", ProviderKind.OLLAMA,
                "http://127.0.0.1:${server.localPort}", "primary")
            val app = resetDemoApp(profile).also { it.leanAgent() }
            val runtime = app.runtime
            val budget = TaskSpendSettings(runtime.routeOwner(profile), "1", "2", "0.001", "0.02", "0.10",
                toolPerCall = "0.015", toolTask = "0.02", toolAccount = "0.05")
            app.agents.update { it.copy(search = SearchSettings(enabled = true, tasks = true)) }
            assertTrue(app.agents.saveSpending(profile.id, null, budget))
            val chat = UUID.randomUUID().toString()
            val calls = async(Dispatchers.IO) {
                runCatching {
                    server.ollamaReply(200, """{"message":{"role":"assistant","tool_calls":[{"id":"lookup","function":{"name":"web_search","arguments":{"query":"Agent"}}}]},"done":true,"prompt_eval_count":10,"eval_count":5}""")
                    server.ollamaReply(200, """{"message":{"role":"assistant","content":"Found"},"done":true,"prompt_eval_count":20,"eval_count":10}""")
                }
            }
            try {
                val id = app.tasks.submit(chat, runtime.chatTaskAgent(), "Search for Agent")
                val pending = withTimeout(20000) {
                    app.tasks.tasks.first { rows -> rows.any { it.id == id && it.approvalId != null } }.single { it.id == id }
                }
                assertTrue(runtime.toolSpendEntries(pending).isEmpty())
                val request = requireNotNull(pending.approvalId)
                assertTrue(app.tasks.decide(id, pending.runId, request, ToolDecision(true)))
                val end = withTimeout(20000) { requireNotNull(app.tasks.await(id, pending.runId)) }
                assertEquals(AgentTaskStatus.COMPLETED, end.status)
                assertTrue("web_search" in calls.await().getOrThrow().toString())
                assertFalse(app.tasks.decide(id, pending.runId, request, ToolDecision(true)))
                val fee = runtime.toolSpendEntries(end).single()
                assertEquals(ToolSpendStatus.SETTLED, fee.status)
                assertEquals(2, runtime.spendEntries(end).size)
                assertEquals(fee.id, runtime.accountToolSpend(profile).single().id)
                val report = runtime.reconcileAccountUsage(profile, listOf(
                    VendorCharge("invoice", fee.callId, UsageKind.TOOL, BigDecimal("0.015"))))
                assertEquals(1, report.matchedCount)
                assertEquals(0, report.estimatedTotalUsd.compareTo(BigDecimal("0.01506")))
                app.providers.setApiKey(profile.id, "")
                assertTrue(runtime.toolSpendEntries(end).isEmpty())
                assertTrue(runtime.spendEntries(end).isEmpty())
            } finally {
                server.close()
                app.tasks.tasks.value.filter { it.conversationId == chat && it.isActive }
                    .forEach { app.tasks.cancel(it.id, it.runId) }
                app.tasks.forgetConversation(chat) { runtime.clearTaskData(listOf(it)) }
                app.agents.update { it.copy(search = SearchSettings(), spending = emptyMap()) }
                app.providers.remove(profile.id)
            }
        }
    }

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
