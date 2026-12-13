package dev.ai.elements.demo

import dev.ai.elements.core.agent.Capability
import dev.ai.elements.core.agent.runTool
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.chat.ToolDecision
import dev.ai.elements.harness.AgentHarness
import dev.ai.elements.harness.ModelBinding
import dev.ai.elements.harness.fetch.WebFetch
import dev.ai.elements.harness.fetch.WebPage
import dev.ai.elements.harness.knowledge.KnowledgeDocument
import dev.ai.elements.harness.knowledge.KnowledgeSearch
import dev.ai.elements.harness.knowledge.LocalKnowledge
import dev.ai.elements.harness.runtime.FileTaskStore
import dev.ai.elements.harness.runtime.TaskPolicy
import dev.ai.elements.harness.runtime.TaskRuntime
import dev.ai.elements.core.model.CitationSpan
import dev.ai.elements.harness.runtime.reportSourceDetails
import dev.ai.elements.harness.runtime.reportSources
import dev.ai.elements.harness.runtime.selectedCapabilities
import dev.ai.elements.harness.search.SearchItem
import dev.ai.elements.harness.search.WebSearch
import dev.ai.elements.harness.search.WebSearchProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** A scripted model exercises only supported APIs with a real task queue and a file store. */
class ResearchPipelineTest {
    @get:Rule val storage = TemporaryFolder()

    @Test fun handoffThenReadAndCrossCheck() = runBlocking<Unit> {
        val store = FileTaskStore(storage.root.resolve("research.json"))
        val guide = "https://junelegency.github.io/ai-elements-kotlin/guides/personal-agent/"
        val local = "https://junelegency.github.io/ai-elements-kotlin/guides/harness/"
        var reads = 0
        val search = WebSearchProvider { listOf(SearchItem("Personal agent", guide, "Read the guide").withMetadata("test", "2026-01-02")) }
        val index = LocalKnowledge(listOf(KnowledgeDocument("Local copy", "TaskRuntime owns the queue.", local)))
        val sites = setOf("junelegency.github.io")
        val factories = mapOf<String, suspend () -> Capability>(
            "search" to { WebSearch(search, requiresApproval = false) },
            "read" to {
                if (System.getenv("LIVE_WEB_FETCH") == "1") WebFetch(sites)
                else WebFetch(sites, { reads++; WebPage("Guide", "TaskRuntime accepts new work.") })
            },
            "local" to { KnowledgeSearch(index, requiresApproval = false) },
        )
        val model = ModelBinding { tools, _, approver -> ChatBackend {
            flow {
                val result = runTool(tools, approver, "s", "web_search", """{"query":"Personal agent"}""")
                val url = result.lines().single { it.startsWith("https://") }
                val page = runTool(tools, approver, "f", "web_fetch", """{"url":"$url"}""")
                check("TaskRuntime" in page)
                val evidence = runTool(tools, approver, "k", "search_knowledge", """{"query":"TaskRuntime"}""")
                check("owns the queue" in evidence)
                emit(ChatEvent.TextDelta("answer", "TaskRuntime owns the queue."))
                emit(ChatEvent.Metadata(CitationSpan.metadata(listOf(
                    CitationSpan("answer", 0, 11, guide),
                    CitationSpan("answer", 1, 999, local),
                ))))
                emit(ChatEvent.Finish)
            }
        } }
        val runtime = TaskRuntime(this, store, policy = {
            TaskPolicy(allowedTools = setOf("web_search", "web_fetch", "search_knowledge"), maxTaskToolCalls = 3)
        }) { _, approver ->
            AgentHarness(model, capabilities = { selectedCapabilities(factories.keys, factories) }).backend(approver)
        }
        val id = runtime.submit("owner", "researcher", "Find the queue owner")
        val waiting = withTimeout(10_000) { runtime.tasks.first { it.singleOrNull()?.approvalId != null }.single() }
        assertEquals(0, reads)
        assertFalse(runtime.decide(id, "another-run", "f", ToolDecision(true)))
        assertTrue(runtime.decide(id, waiting.runId, requireNotNull(waiting.approvalId), ToolDecision(true)))
        val first = withTimeout(30_000) { requireNotNull(runtime.await(id, waiting.runId)) }
        assertEquals(AgentTaskStatus.COMPLETED, first.status)
        assertEquals(3, first.attempts.single().toolCalls)
        assertEquals(listOf(guide, local), store.load().single().reportSources().map { it.url })
        val details = store.load().single().reportSourceDetails()
        assertEquals("2026-01-02", details.first().publishedAt)
        assertEquals(listOf(true, false), details.map { it.cited })
        assertTrue(runtime.followUp(id, first.runId, "Repeat everything"))
        val second = withTimeout(10_000) { runtime.tasks.first { !it.single().isActive }.single() }
        assertEquals("TOOL_LIMIT", second.attempts.last().failure)
        assertEquals(first.reportSources(), second.copy(runId = first.runId, status = first.status).reportSources())
        assertTrue(second.reportSources().isEmpty())
        assertTrue(second.reportSourceDetails().isEmpty())
        assertEquals("test", second.copy(runId = first.runId, status = first.status).reportSourceDetails().first().providerId)
    }
}
