package dev.ai.elements.samples.websearch

import dev.ai.elements.harness.search.BochaSearchProvider
import dev.ai.elements.harness.search.WebSearchProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class SearchConsumerTest {
    @Test fun localOnly() = runBlocking<Unit> {
        val item = makeItem("test", "https://example.org", "text").withMetadata(publishedAt = "2026-01-01")
        assertEquals("2026-01-01", lookupAction(WebSearchProvider { listOf(item) }, "test"))
        // An empty credential is rejected before any network operation.
        assertEquals("Review credentials", lookupAction(BochaSearchProvider(""), "test"))
    }
}
