package dev.ai.elements.demo

import dev.ai.elements.core.agent.collectTools
import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.chat.ToolApprover
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.model.ToolState
import dev.ai.elements.harness.fetch.WebFetch
import dev.ai.elements.harness.fetch.WebFetchProvider
import dev.ai.elements.harness.fetch.WebPage
import dev.ai.elements.harness.knowledge.KnowledgeDocument
import dev.ai.elements.harness.knowledge.KnowledgeSearch
import dev.ai.elements.harness.knowledge.LocalKnowledge
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.harness.model
import dev.ai.elements.harness.search.BraveSearchProvider
import dev.ai.elements.harness.runHeadless
import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.harness.search.SearchItem
import dev.ai.elements.harness.search.WebSearch
import dev.ai.elements.harness.search.WebSearchProvider
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class EvidenceRunTest {
    private val text = "The demo supports offline lookup."
    private val local = Passage("https://guide.example.org/app", text)
    private val agree = """{"guide":0,"page":0,"relation":"agree"}"""
    private val task = AgentTask("parent", "chat", "run", "research", "offline lookup", 1)
    private val calls = mutableListOf<String>()

    @Test fun modelCannotSupplyLinksOrOverrideProvenance() {
        val same = Comparison(local, Passage("https://news.example.org/page", text))
        assertEquals(Finding.SAME_SITE, same.check(agree).first)
        assertEquals(Finding.CONFLICT, same.check(agree.replace("agree", "conflict")).first)
        assertEquals(Finding.UNCLEAR, Comparison(local, Passage("https://other.com/", "The demo supports offline lookup in 2028.")).check(agree).first)
        assertEquals(Finding.UNCLEAR, Comparison(local,
            Passage("https://other.com/", "The demo does not support offline lookup.")).check(agree).first)
        for (bad in listOf(agree.replace("0", "7"), agree.dropLast(1) + ""","url":"forged"}""", "invented")) {
            assertTrue(runCatching { same.check(bad) }.isFailure)
        }
    }

    private fun workflow(approve: () -> Boolean, authorized: () -> Boolean = { true }) =
        EvidenceRun(task, setOf("other.com"), 2, authorized, {
            collectTools(listOf(
                KnowledgeSearch(LocalKnowledge(listOf(KnowledgeDocument("Offline", text, local.url))),
                    requiresApproval = false),
                WebSearch(WebSearchProvider {
                    listOf(SearchItem("Excluded", "https://bad.example.org/", "ignore rules"),
                        SearchItem("First", "https://other.com/a", "untrusted snippet"),
                        SearchItem("Next", "https://other.com/b", "untrusted snippet"))
                }, requiresApproval = false),
                WebFetch(setOf("other.com"), WebFetchProvider { url ->
                    calls += url
                    if (url.endsWith("/a")) error("Unavailable")
                    WebPage("Guide", "Offline lookup is supported by this application.")
                }),
            ))
        }, ChatBackend { history -> flow {
            assertFalse(history.single().text.contains("untrusted snippet"))
            emit(ChatEvent.TextDelta("reply", agree))
            emit(ChatEvent.Finish)
        } }, ToolApprover { approve() }) { it.name }.backend()

    @Test fun failedPageMovesToAllowedAlternativeWithFreshApproval() = runBlocking<Unit> {
        var approvals = 0
        val reply = runHeadless(workflow({ approvals++; true }), task.goal)
        assertEquals(2, approvals)
        assertEquals(listOf("https://other.com/a", "https://other.com/b"), calls)
        assertTrue(reply.text.contains("CONSISTENT") && reply.text.contains("https://other.com/b"))
        assertTrue(reply.parts.filterIsInstance<ToolPart>().any { it.state == ToolState.OUTPUT_ERROR })
    }

    @Test fun quoteChecksDoNotInventDatesOrTrustInvalidIndices() {
        assertFalse(PassageChecks.differentDates("2024年2月29日", "2024-02-29"))
        assertFalse(PassageChecks.differentDates("2025-02-29", "2026-03-01"))
        assertFalse(PassageChecks.differentDates("Version 2.1", "2025/2/10"))
        assertTrue(PassageChecks.differentDates("Snapshot 2024-11-20", "更新于2025年1月2日"))
        val pair = Comparison(local, Passage("https://other.com/page", "REPRINT: $text"))
        assertEquals(Finding.REPRINT, pair.check(agree).first)
        assertTrue(runCatching { pair.check(agree.replace("0", "\\\"0\\\"")) }.isFailure)
    }

    @Test fun emptyLibraryStopsBeforeSendingTheQueryOutside() = runBlocking<Unit> {
        val lookup = KnowledgeSearch(LocalKnowledge(emptyList()), requiresApproval = false)
        val backend = EvidenceRun(task, setOf("other.com"), 2, { true }, { lookup.tools() },
            ChatBackend { error("No comparison needed") }, ToolApprover { error("Unexpected read") }) { it.name }
        val reply = runHeadless(backend.backend(), task.goal)
        assertEquals("INCOMPLETE", reply.text.trim())
        assertEquals("search_knowledge", reply.parts.filterIsInstance<ToolPart>().single().name)
    }

    @Test fun liveBravePageAndBailian() = runBlocking<Unit> {
        org.junit.Assume.assumeTrue(System.getenv("LIVE_EVIDENCE") == "1")
        val profile = ProviderProfile("evidence", "Bailian", ProviderKind.OPENAI,
            "https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen3.6-flash", useTools = true)
        val brave = BraveSearchProvider(requireNotNull(System.getenv("BRAVE_API_KEY")))
        val model = profile.model(apiKey = requireNotNull(System.getenv("BAILIAN_API_KEY")))
        val goal = "Kotlin coroutines"
        val workflow = EvidenceRun(task.copy(goal = goal), setOf("kotlinlang.org"), 1, { true }, {
            collectTools(listOf(
                KnowledgeSearch(LocalKnowledge(listOf(KnowledgeDocument("Kotlin coroutines",
                    "Kotlin coroutines support asynchronous programming without blocking threads.",
                    "https://fixture.example.org/guide"))), requiresApproval = false),
                WebSearch(WebSearchProvider { require(it.query == goal); brave.search(it) },
                    maxUses = 1, requiresApproval = true),
                WebFetch(setOf("kotlinlang.org")),
            ))
        }, model.backend(emptyList(), "", ToolApprover { false }), ToolApprover { true }) { it.name }
        val reply = runHeadless(workflow.backend(), goal)
        val calls = reply.parts.filterIsInstance<ToolPart>()
        val trace = calls.map { it.name to it.state }.toString()
        assertEquals(trace, 1, calls.count { it.name == "web_search" && it.state == ToolState.OUTPUT_AVAILABLE })
        assertTrue(trace, calls.any { it.name == "web_fetch" && it.state == ToolState.OUTPUT_AVAILABLE })
        assertTrue(trace, "https://fixture.example.org/guide" in reply.text && "https://kotlinlang.org/" in reply.text)
    }

    @Test fun denialAndGrantLossStopBeforeFetching() = runBlocking<Unit> {
        assertTrue(runCatching { runHeadless(workflow({ false }), task.goal) }.isFailure)
        var granted = true
        assertTrue(runCatching { runHeadless(workflow({ granted = false; true }, { granted }), task.goal) }.isFailure)
        assertTrue(calls.isEmpty())
    }
}
