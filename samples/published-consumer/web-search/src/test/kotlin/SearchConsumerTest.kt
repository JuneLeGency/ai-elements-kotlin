package dev.ai.elements.samples.websearch

import dev.ai.elements.harness.search.BochaSearchProvider
import dev.ai.elements.harness.search.WebSearchProvider
import dev.ai.elements.harness.search.SearchError
import dev.ai.elements.harness.search.SearchFailure
import dev.ai.elements.harness.search.SearchRequest
import dev.ai.elements.harness.search.TavilySearchProvider
import dev.ai.elements.harness.search.restrictDomains
import dev.ai.elements.harness.search.withApprovedFallback
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class SearchConsumerTest {
    @Test fun aMissingKeyNeverAllowsDisclosureToAnAlternate() = runBlocking<Unit> {
        val reservations = mutableListOf<String>()
        val route = TavilySearchProvider("").withApprovedFallback(
            backup = BochaSearchProvider(""), maxRequests = 2, stillAuthorized = { true },
            confirmUnbilled = { error("No alternate on credential failures") },
            reserve = { reservations.add(it) },
        ).restrictDomains(include = setOf("example.org"))
        val failure = runCatching { route.search(SearchRequest("local fixture")) }.exceptionOrNull() as SearchFailure
        assertEquals(SearchError.AUTHENTICATION, failure.kind)
        assertEquals(listOf("tavily"), reservations)
    }

    @Test fun localOnly() = runBlocking<Unit> {
        val item = makeItem("test", "https://example.org", "text").withMetadata(publishedAt = "2026-01-01")
        assertEquals("2026-01-01", lookupAction(WebSearchProvider { listOf(item) }, "test"))
        // An empty credential is rejected before any network operation.
        assertEquals("Review credentials", lookupAction(BochaSearchProvider(""), "test"))
    }
}
