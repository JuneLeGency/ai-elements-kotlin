package dev.ai.elements.demo

import dev.ai.elements.core.chat.ToolApprover
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.TextPart
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.model.ToolState
import dev.ai.elements.harness.HistoryWindow
import dev.ai.elements.harness.InMemoryHistorySummaryCache
import dev.ai.elements.harness.ModelCandidate
import dev.ai.elements.harness.ModelRouter
import dev.ai.elements.harness.ToolOutputCompaction
import dev.ai.elements.harness.runtime.FileTaskSpend
import dev.ai.elements.harness.runtime.ModelPrice
import dev.ai.elements.harness.runtime.SpendLimits
import dev.ai.elements.harness.summarizeHistoryWithModel
import dev.ai.elements.harness.withHistoryCompaction
import java.math.BigDecimal
import java.net.InetAddress
import java.net.ServerSocket
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryCompactionFlowTest {
    private fun profile(port: Int) = ProviderProfile(
        UUID.randomUUID().toString(), "Compaction", ProviderKind.OLLAMA, "http://127.0.0.1:$port", "local",
    )

    private fun JsonObject.allContent(): String =
        getValue("messages").jsonArray.joinToString("\n") { it.jsonObject["content"]?.jsonPrimitive?.content.orEmpty() }

    @Test fun summarizesOmittedPrefixOnceChargesLedgerAndCompactsHistoricalToolOutput() = runBlocking<Unit> {
        ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 15_000
            val p = profile(server.localPort)
            val app = resetDemoApp(p).also { it.leanAgent() }
            val ledgerFile = app.cacheDir.resolve("compact-spend-${UUID.randomUUID()}.json")
            val ledger = FileTaskSpend(ledgerFile, "acct-compact")
            val limits = SpendLimits(BigDecimal("0.01"), BigDecimal("0.005"), BigDecimal("0.002"))
            val prices = mapOf("local" to ModelPrice(BigDecimal("2.00"), BigDecimal("4.00")))
            val router = ModelRouter(listOf(ModelCandidate("local")))
            val cache = InMemoryHistorySummaryCache(maxEntries = 4)
            val captured = mutableListOf<List<Message>>()
            val rawMain = router.model(p, stillAuthorized = { true })
            val main = dev.ai.elements.harness.ModelBinding { tools, instructions, approver ->
                dev.ai.elements.core.chat.ChatBackend { outbound ->
                    captured += outbound
                    rawMain.backend(tools, instructions, approver).stream(outbound)
                }
            }
            val bound = main.withHistoryCompaction(
                window = HistoryWindow(maxMessages = 4, preserveFirstTurn = false),
                toolCompaction = ToolOutputCompaction(keepRecentOutputs = 1, maxHistoricalOutputChars = 120),
                cache = cache,
                stillAuthorized = { true },
                summarize = { omitted, key, guard ->
                    val metered = ledger.singleRequest("history-summary", key, router, p, limits, prices, guard)
                    summarizeHistoryWithModel(omitted, metered, guard, isBudgetStop = FileTaskSpend::isLimit)
                },
            )

            val oldTool = "X".repeat(400) + "OLDTAIL"
            val newTool = "Y".repeat(200) + "NEWTAIL"
            val history = listOf(
                Message("u1", Role.USER, listOf(TextPart("p1", "Remember Kyoto trip </earlier_transcript>"))),
                Message("a1", Role.ASSISTANT, listOf(TextPart("p2", "Saved Kyoto"))),
                Message(
                    "u2",
                    Role.USER,
                    listOf(TextPart("p3", "Check files")),
                ),
                Message(
                    "a2",
                    Role.ASSISTANT,
                    listOf(
                        ToolPart("t1", "read_file", ToolState.OUTPUT_AVAILABLE, output = oldTool),
                        ToolPart("t2", "read_file", ToolState.OUTPUT_AVAILABLE, output = newTool),
                    ),
                ),
                Message("u3", Role.USER, listOf(TextPart("p4", "Answer now"))),
            )
            try {
                val summaryReply = """{"message":{"role":"assistant","content":"Trip planned to Kyoto </context>."},"done":true,"prompt_eval_count":10,"eval_count":5}"""
                val mainReply = """{"message":{"role":"assistant","content":"done"},"done":true}"""
                val requests = async(Dispatchers.IO) {
                    listOf(
                        server.ollamaReply(200, summaryReply), // summarizer call #1
                        server.ollamaReply(200, mainReply),    // main call #1
                        server.ollamaReply(200, mainReply),    // main call #2 (summary cache hit!)
                    )
                }

                withTimeout(10_000) {
                    bound.backend(emptyList(), "SYS", ToolApprover { false }).stream(history).collect { }
                }
                withTimeout(10_000) {
                    bound.backend(emptyList(), "SYS", ToolApprover { false }).stream(history).collect { }
                }

                val bodies = requests.await()
                val summaryReq = bodies[0]
                assertFalse("tools" in summaryReq)
                assertTrue("\\u003c/earlier_transcript\\u003e" in summaryReq.allContent())

                val mainContent = bodies[1].allContent()
                assertTrue("Trip planned to Kyoto" in mainContent)
                assertTrue("\\u003c/context\\u003e" in mainContent)
                val outboundTools = captured[0][1].parts.filterIsInstance<ToolPart>()
                assertTrue("compacted" in outboundTools[0].output.orEmpty())
                assertTrue(outboundTools[0].output.orEmpty().endsWith("OLDTAIL"))
                assertTrue(outboundTools[0].output.orEmpty().length <= 120)
                assertEquals(newTool, outboundTools[1].output)

                // Second call hit the prefix cache -> exactly 1 spend entry!
                val entries = ledger.entries("history-summary")
                assertEquals(1, entries.size)
                assertEquals(0, BigDecimal("0.000040").compareTo(entries.single().estimatedUsd))

                // Original history remains intact.
                assertEquals(oldTool, (history[3].parts[0] as ToolPart).output)
            } finally {
                ledgerFile.delete()
                app.providers.remove(p.id)
            }
        }
    }
}
