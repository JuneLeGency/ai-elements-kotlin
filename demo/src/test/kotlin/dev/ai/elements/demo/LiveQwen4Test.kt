package dev.ai.elements.demo

import dev.ai.elements.core.agent.CalculatorTool
import dev.ai.elements.core.agent.StaticCapability
import dev.ai.elements.harness.search.SearchItem
import dev.ai.elements.harness.search.WebSearch
import dev.ai.elements.harness.search.WebSearchProvider
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.ToolDecision
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.harness.runtime.ExecutionMode
import dev.ai.elements.harness.runtime.FileTaskStore
import dev.ai.elements.harness.runtime.TaskRuntime
import dev.ai.elements.harness.runtime.TaskRouter
import dev.ai.elements.harness.runtime.TaskAgent
import dev.ai.elements.harness.runtime.conversationBackend
import kotlinx.coroutines.flow.first
import dev.ai.elements.core.chat.ToolApprover
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.TextPart
import dev.ai.elements.harness.AgentHarness
import dev.ai.elements.harness.HistoryScope
import dev.ai.elements.harness.HistoryTurn
import dev.ai.elements.harness.ModelCandidate
import dev.ai.elements.harness.ModelRouter
import dev.ai.elements.harness.knowledge.DocumentInput
import dev.ai.elements.harness.knowledge.KnowledgeSearch
import dev.ai.elements.harness.knowledge.LocalKnowledge
import dev.ai.elements.harness.knowledge.OpenAiVisionOcr
import dev.ai.elements.harness.knowledge.TextDocumentParser
import dev.ai.elements.harness.memory.FileMemoryLedgerStore
import dev.ai.elements.harness.memory.FileMemoryStore
import dev.ai.elements.harness.memory.MemoryConsolidator
import dev.ai.elements.harness.memory.MemoryReview
import dev.ai.elements.harness.runtime.FileTaskSpend
import dev.ai.elements.harness.runtime.ModelPrice
import dev.ai.elements.harness.runtime.SpendLimits
import dev.ai.elements.harness.summarizeHistoryWithModel
import java.awt.Color
import java.awt.Font
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.math.BigDecimal
import javax.imageio.ImageIO
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Opt-in live integration checks against any OpenAI-compatible multimodal endpoint
 * (for example, Ubuntu RTX 5090 `llm-qwen4-basalt` forwarded over SSH).
 * Skipped unless `LIVE_OPENAI_BASE_URL` and `LIVE_OPENAI_MODEL` are set.
 */
class LiveQwen4Test {
    @get:Rule val temp = TemporaryFolder()

    private fun env(): Pair<String, String> {
        val baseUrl = System.getenv("LIVE_OPENAI_BASE_URL").orEmpty().trim()
        val model = System.getenv("LIVE_OPENAI_MODEL").orEmpty().trim()
        assumeTrue(baseUrl.isNotBlank() && model.isNotBlank())
        return baseUrl to model
    }

    // A local or custom endpoint must never inherit the host's cloud credentials.
    private fun keyFor(baseUrl: String): String {
        if (System.getenv("LIVE_BAILIAN") != "1") return ""
        require(baseUrl == "https://dashscope.aliyuncs.com/compatible-mode/v1")
        return System.getenv("BAILIAN_API_KEY").orEmpty().trim().also { require(it.isNotEmpty()) }
    }

    private fun profile(baseUrl: String, model: String) = ProviderProfile(
        id = "live-qwen4",
        name = "Live Qwen4",
        kind = ProviderKind.OPENAI,
        baseUrl = baseUrl,
        model = model,
        useTools = true,
    )

    @Test fun calculateAndReturnTheToolResult() = runBlocking<Unit> {
        val (base, model) = env()
        val binding = ModelRouter(listOf(ModelCandidate(model, supportsTools = true)))
            .model(profile(base, model), stillAuthorized = { true }, apiKey = { keyFor(base) })
        val events = withTimeout(120000) {
            AgentHarness(binding, capabilities = { listOf(StaticCapability(tools = listOf(CalculatorTool))) })
                .backend { false }.stream(listOf(Message("u", Role.USER, listOf(TextPart("p",
                    "Use the calculate tool exactly once for (317 * 29) + 13. Reply with the integer only."))))).toList()
        }
        val call = events.filterIsInstance<ChatEvent.ToolInputAvailable>().single()
        assertEquals("calculate", call.name)
        val result = events.filterIsInstance<ChatEvent.ToolOutput>().single { !it.preliminary }
        assertEquals(call.id, result.id)
        assertEquals("9206", result.output)
        assertTrue("9206" in events.filterIsInstance<ChatEvent.TextDelta>().joinToString("") { it.delta })
    }

    @Test fun searchWithPermissionReturnsGroundedSource() = checkSearch(true)

    @Test fun deniedSearchDoesNotContactProvider() = checkSearch(false)

    private fun checkSearch(allow: Boolean) = runBlocking<Unit> {
        val (base, model) = env()
        val binding = ModelRouter(listOf(ModelCandidate(model, supportsTools = true)))
            .model(profile(base, model), stillAuthorized = { true }, apiKey = { keyFor(base) })
        var requests = 0
        var approvals = 0
        val search = WebSearch(WebSearchProvider { query ->
            requests++
            check("Harbor" in query.query)
            listOf(SearchItem("Harbor", "https://example.com/launch", "Launch code: Pine-883"))
        }, maxUses = 1, requiresApproval = true)
        val events = withTimeout(120000) {
            AgentHarness(binding, capabilities = { listOf(search) })
                .backend { approvals++; allow }.stream(listOf(Message("u", Role.USER, listOf(TextPart("p",
                    "Call web_search once with query 'Harbor launch code'. Return the launch code. If denied, do not retry."))))).toList()
        }
        assertEquals(1, approvals)
        assertEquals(if (allow) 1 else 0, requests)
        if (allow) {
            assertTrue(events.filterIsInstance<ChatEvent.SourceUrl>().any { it.url == "https://example.com/launch" })
            assertTrue("Pine-883" in events.filterIsInstance<ChatEvent.TextDelta>().joinToString("") { it.delta })
        } else {
            assertEquals(1, events.filterIsInstance<ChatEvent.ToolDenied>().size)
            assertTrue(events.none { it is ChatEvent.SourceUrl })
        }
    }

    @Test fun inlineToBackgroundToAutoAndBackKeepsOneChatAndOneApproval() = runBlocking<Unit> {
        val (base, model) = env()
        val binding = ModelRouter(listOf(ModelCandidate(model, supportsTools = true)))
            .model(profile(base, model), stillAuthorized = { true }, apiKey = { keyFor(base) })
        val lookup = KnowledgeSearch(LocalKnowledge(listOf(
            TextDocumentParser().parse(DocumentInput(
                "Harbor permit code is Cedar-729.".toByteArray(), "text/plain", "harbor.txt",
            )).toKnowledgeDocument("https://example.com/permit"),
        )), maxResults = 1, requiresApproval = true)
        val tasks = TaskRuntime(this, FileTaskStore(temp.root.resolve("switch.json"))) { _, approver ->
            AgentHarness(binding, capabilities = { listOf(lookup) }).backend(approver)
        }
        val router = TaskRouter(tasks)
        var mode = ExecutionMode.INLINE
        val chat = router.conversationBackend(
            "home", { mode }, { AgentHarness(binding).backend { false } },
            { AgentHarness(binding, capabilities = {
                listOf(router.capability("home", listOf(TaskAgent("worker", "Independent tasks"))))
            }).backend { false } }, "worker",
        )
        suspend fun ask(id: String, prompt: String) = withTimeout(120000) {
            chat.stream(listOf(Message(id, Role.USER, listOf(TextPart("p-$id", prompt)))))
                .toList().filterIsInstance<ChatEvent.TextDelta>().joinToString("") { it.delta }
        }
        try {
            assertTrue("READY" in ask("1", "Reply with just READY."))
            assertTrue(tasks.tasks.value.isEmpty())
            mode = ExecutionMode.BACKGROUND
            val receipt = ask("2", "Call search_knowledge once with query Harbor permit and return the exact permit code.")
            val pending = withTimeout(90000) {
                tasks.tasks.first { it.single().let { task -> task.needsAttention || !task.isActive } }.single()
            }
            assertTrue(pending.id in receipt)
            assertEquals(AgentTaskStatus.WAITING_APPROVAL, pending.status)
            assertTrue(tasks.decide(pending.id, pending.runId, requireNotNull(pending.approvalId), ToolDecision(true)))
            val end = withTimeout(120000) { requireNotNull(tasks.await(pending.id, pending.runId)) }
            assertEquals(AgentTaskStatus.COMPLETED, end.status)
            assertTrue("Cedar-729" in end.messages.last().text)
            assertEquals(1, end.messages.flatMap { it.parts }.filterIsInstance<ToolPart>().count { it.name == "search_knowledge" })
            mode = ExecutionMode.AUTO
            ask("3", "Use delegate_task exactly once with agent_name worker and task 'Reply with just ORBIT'. Then acknowledge.")
            val delegated = tasks.tasks.value.single { it.id != pending.id }
            assertEquals("home", delegated.conversationId)
            val result = withTimeout(120000) { requireNotNull(tasks.await(delegated.id, delegated.runId)) }
            assertEquals(AgentTaskStatus.COMPLETED, result.status)
            assertTrue("ORBIT" in result.messages.last().text)
            mode = ExecutionMode.INLINE
            assertTrue("BACK" in ask("4", "Reply with just BACK."))
            assertEquals(2, tasks.tasks.value.size)
        } finally {
            tasks.tasks.value.filter { it.isActive }.forEach { tasks.cancel(it.id, it.runId) }
        }
    }

    @Test fun agentHarnessCallsKnowledgeSearchWithApprovalOverParsedDocument() = checkDocument(
        "The secret verification codeword for Harbor release 7 is CedarFalcon-482.",
        "Use search_knowledge with query 'Harbor codeword' and reply with the exact verification codeword only.",
        "CedarFalcon-482",
    )

    @Test fun publicCatalogNameFromApprovedKnowledgeSearch() = checkDocument(
        "The public title of the Harbor exhibition is Blue Lanterns.",
        "Use search_knowledge with query 'Harbor exhibition' and reply with the public exhibition title only.",
        "Blue Lanterns",
    )

    private fun checkDocument(fact: String, prompt: String, expected: String) = runBlocking<Unit> {
        val (baseUrl, model) = env()
        val parsed = TextDocumentParser().parse(
            DocumentInput(
                "Project Harbor\n\n$fact".toByteArray(Charsets.UTF_8),
                "text/markdown",
                "harbor.md",
            ),
        )
        val capability = KnowledgeSearch(
            provider = LocalKnowledge(listOf(parsed.toKnowledgeDocument("https://example.com/harbor"))),
            maxResults = 2,
            requiresApproval = true,
        )
        val router = ModelRouter(listOf(ModelCandidate(model, supportsTools = true, supportsImages = true)))
        val binding = router.model(profile(baseUrl, model), stillAuthorized = { true }, apiKey = { keyFor(baseUrl) })
        var approved = 0
        val events = withTimeout(120_000) {
            AgentHarness(binding, capabilities = { listOf(capability) })
                .backend(ToolApprover { approved++; true })
                .stream(
                    listOf(
                        Message(
                            "u1",
                            Role.USER,
                            listOf(
                                TextPart(
                                    "p1",
                                    prompt,
                                ),
                            ),
                        ),
                    ),
                )
                .toList()
        }
        val answer = events.filterIsInstance<ChatEvent.TextDelta>().joinToString("") { it.delta }
        val sources = events.filterIsInstance<ChatEvent.SourceUrl>().map { it.url }
        println("LIVE_AGENT_KNOWLEDGE approved=$approved sources=${sources.size} grounded=${expected in answer}")
        assertTrue("Expected search_knowledge approval", approved >= 1)
        assertTrue("https://example.com/harbor" in sources)
        assertTrue("Missing expected fact from the approved source", expected in answer)
    }

    @Test fun memoryConsolidatorExtractsGroundedSuggestionAndChargesSpendLedger() = runBlocking<Unit> {
        val (baseUrl, model) = env()
        val root = temp.newFolder("memory")
        val store = FileMemoryStore.scoped(root, "live-owner")
        val review = MemoryReview(store, FileMemoryLedgerStore.scoped(root, "live-owner"))
        val spendFile = temp.root.resolve("spend.json")
        val spend = FileTaskSpend(spendFile, "live-owner")
        val limits = SpendLimits(BigDecimal("1.00"), BigDecimal("0.50"), BigDecimal("0.20"))
        val prices = mapOf(model to ModelPrice(BigDecimal("1.00"), BigDecimal("2.00")))
        val router = ModelRouter(listOf(ModelCandidate(model, supportsTools = true)))
        val p = profile(baseUrl, model)
        val scope = HistoryScope("live-owner", "live-chat")
        val turn = HistoryTurn(
            scope = scope,
            user = Message("u1", Role.USER, listOf(TextPart("pu1", "Please remember that I prefer oolong tea in the morning."))),
            assistant = Message("a1", Role.ASSISTANT, listOf(TextPart("pa1", "Noted, I will remember oolong tea in the morning."))),
        )
        val report = withTimeout(120_000) {
            MemoryConsolidator(review, store, turnTimeoutMs = 90_000L).consolidate(
                scope = scope,
                turns = listOf(turn),
                now = System.currentTimeMillis(),
                stillAuthorized = { true },
                canAfford = { spend.canAfford("consolidate", limits) },
                isBudgetStop = FileTaskSpend::isLimit,
                modelForTurn = { key, guard ->
                    spend.singleRequest("consolidate", key, router, p, limits, prices, guard, apiKey = { keyFor(baseUrl) })
                },
            )
        }
        val state = review.state()
        val spendEntries = spend.entries("consolidate")
        assertEquals(1, report.claimedTurns)
        assertEquals(0, report.failedTurns)
        assertFalse(report.stoppedByBudget)
        assertTrue("Expected at least one grounded candidate", report.queued >= 1)
        assertTrue(state.pending.any { it.proposedText.orEmpty().contains("oolong", ignoreCase = true) })
        assertTrue(spendEntries.isNotEmpty())
    }

    @Test fun historySummarizerProducesCompactSummaryWithoutTools() = runBlocking<Unit> {
        val (baseUrl, model) = env()
        val router = ModelRouter(listOf(ModelCandidate(model, supportsTools = true)))
        val binding = router.model(profile(baseUrl, model), stillAuthorized = { true }, apiKey = { keyFor(baseUrl) })
        val omitted = listOf(
            Message("u1", Role.USER, listOf(TextPart("p1", "We scheduled the Kyoto design review for October 14 with Maya."))),
            Message("a1", Role.ASSISTANT, listOf(TextPart("p2", "Got it, Kyoto design review on October 14 with Maya."))),
        )
        val summary = withTimeout(90_000) {
            summarizeHistoryWithModel(omitted, binding, stillAuthorized = { true })
        }
        val summaryText = summary.orEmpty()
        assertTrue("Expected non-blank summary", summaryText.isNotBlank())
        assertTrue("Expected Kyoto in summary: $summaryText", "Kyoto" in summaryText)
        assertTrue("Expected October 14 or 14 in summary: $summaryText", "14" in summaryText)
    }

    @Test fun openAiVisionOcrTranscribesRenderedReceiptPng() = runBlocking<Unit> {
        val (baseUrl, model) = env()
        val image = BufferedImage(760, 220, BufferedImage.TYPE_INT_RGB)
        val g = image.createGraphics()
        g.color = Color.WHITE
        g.fillRect(0, 0, image.width, image.height)
        g.color = Color.BLACK
        g.font = Font("SansSerif", Font.BOLD, 48)
        g.drawString("ORDER 7429", 40, 88)
        g.drawString("TOTAL 58 USD", 40, 165)
        g.dispose()
        val out = ByteArrayOutputStream()
        ImageIO.write(image, "png", out)
        val pngBytes = out.toByteArray()

        val ocr = OpenAiVisionOcr(
            baseUrl = baseUrl,
            model = model,
            apiKey = { keyFor(baseUrl) },
            requireApiKey = System.getenv("LIVE_BAILIAN") == "1",
            allowInsecureLocalhost = true,
            callTimeoutMs = 120_000L,
        )
        val parsed = withTimeout(120_000) {
            ocr.extractText(DocumentInput(pngBytes, "image/png", "receipt.png"))
        }
        val indexed = LocalKnowledge(listOf(parsed.toKnowledgeDocument()))
        assertTrue("Expected 7429 in OCR: ${parsed.text}", "7429" in parsed.text)
        assertTrue("Expected 58 in OCR: ${parsed.text}", "58" in parsed.text)
        assertEquals("receipt", indexed.search("7429", 1).single().title)
    }
}
