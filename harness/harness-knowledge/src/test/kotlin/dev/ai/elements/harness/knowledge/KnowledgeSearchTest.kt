package dev.ai.elements.harness.knowledge

import dev.ai.elements.core.agent.runTool
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.chat.ToolApprover
import dev.ai.elements.core.model.ToolCategory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class KnowledgeSearchTest {
    @Test fun localRankingKeepsOnePassagePerDocumentAndStableTies() = runTest {
        val index = LocalKnowledge(listOf(
            KnowledgeDocument("A", "Unrelated text.\n\nDelegate your task.\n\n任务中心"),
            KnowledgeDocument("B", "Delegate a task.\n\nDelegate your task."),
            KnowledgeDocument("C", "Delegate later."),
        ))
        val hits = index.search("DELEGATE YOUR TASK", 2)
        assertEquals(listOf("A", "B"), hits.map { it.title })
        assertEquals("Delegate your task.", hits.first().text)
        assertEquals("任务中心", index.search("任务", 1).single().text)
        assertTrue(index.search("unknown", 2).isEmpty())
        assertTrue(index.search("???", 2).isEmpty())
    }

    @Test fun limitAppliesToInjectedResultsAndPrivateDocumentsRemainTextOnly() = runTest {
        var requests = 0
        val knowledge = KnowledgeSearch({ _, limit ->
            requests++
            assertEquals(3, limit)
            listOf(
                KnowledgeDocument("Guide", "test😀end", "https://example.org/"),
                KnowledgeDocument("Private", "fact"),
                KnowledgeDocument("Internal", "fact", "file:///local"),
                KnowledgeDocument("Overflow", "extra"),
            )
        }, maxResults = 3, maxUses = 1, maxCharsPerResult = 5)
        val tools = knowledge.tools()
        suspend fun call(ok: Boolean) = flow<ChatEvent> {
            runTool(tools, ToolApprover { ok }, "k", "search_knowledge", """{"query":"task"}""")
        }.toList()
        assertTrue(call(false).last() is ChatEvent.ToolDenied)
        assertEquals(0, requests)
        val events = call(true)
        assertEquals(ToolCategory.SEARCH, events.filterIsInstance<ChatEvent.ToolInputAvailable>().single().category)
        assertEquals("https://example.org/", events.filterIsInstance<ChatEvent.SourceUrl>().single().url)
        val text = (events.last() as ChatEvent.ToolOutput).output
        assertTrue(text.contains("Private"))
        assertFalse(text.contains("file:///") || text.contains("Overflow") || text.any { it.isHighSurrogate() })
        assertTrue(call(true).last() is ChatEvent.ToolError)
        assertEquals(1, requests)
    }

    @Test fun cancellationPropagatesAndProviderErrorsAreSanitized() = runTest {
        suspend fun invoke(provider: KnowledgeProvider) = flow<ChatEvent> {
            runTool(KnowledgeSearch(provider).tools(), ToolApprover.AlwaysApprove, "k", "search_knowledge", """{"query":"x"}""")
        }.toList()
        assertTrue(runCatching { invoke { _, _ -> throw CancellationException() } }.exceptionOrNull() is CancellationException)
        assertFalse((invoke { _, _ -> error("secret") }.last() as ChatEvent.ToolError).error.contains("secret"))
    }
}
