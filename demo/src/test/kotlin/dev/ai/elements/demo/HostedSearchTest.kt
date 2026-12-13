package dev.ai.elements.demo

import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.demo.data.SearchService
import dev.ai.elements.demo.data.SearchSettings
import dev.ai.elements.harness.search.SearchMode
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class HostedSearchTest {
    private val supported = ProviderProfile("p", "OpenAI", ProviderKind.OPENAI_RESPONSES, "https://api.openai.com/v1", "gpt-5.4")
    private val settings = SearchSettings(enabled = true, mode = SearchMode.AUTO, tasks = true, confirm = false, revision = "one")

    @Test fun existingProfileKeepsExternalSearchAndSameTaskIdentity() {
        val old = Json.decodeFromString<SearchSettings>("""{"enabled":true,"tasks":true,"revision":"one","service":"DUCKDUCKGO"}""")
        assertEquals(SearchMode.EXTERNAL, old.route(supported, false))
        assertEquals("one", old.assignedGrant(supported, false))
        assertEquals(SearchMode.DISABLED, SearchSettings().route(supported, false))
    }

    @Test fun onlyConfirmedOfficialModelsCanUseNativeSearch() {
        assertEquals(SearchMode.NATIVE, settings.route(supported, false))
        assertEquals(SearchMode.EXTERNAL, settings.route(supported, true))
        assertEquals(SearchMode.EXTERNAL, settings.copy(confirm = true).route(supported, false))
        assertNotEquals(settings.assignedGrant(supported, false), settings.assignedGrant(supported, true))
        for (profile in listOf(
            supported.copy(baseUrl = "https://other.example/v1"), supported.copy(model = "unknown"),
            supported.copy(kind = ProviderKind.OPENAI), supported.copy(kind = ProviderKind.OLLAMA),
        )) {
            assertEquals(SearchMode.EXTERNAL, settings.route(profile, false))
            assertTrue(runCatching { settings.copy(mode = SearchMode.NATIVE).route(profile, false) }.isFailure)
        }
        for (kind in ProviderKind.entries.filter { it.serverSideAgent }) {
            assertEquals(SearchMode.DISABLED, settings.route(supported.copy(kind = kind), false))
        }
        assertEquals(SearchMode.DISABLED, settings.route(supported.copy(useTools = false), false))
        val native = settings.copy(mode = SearchMode.NATIVE, service = SearchService.FIRECRAWL)
        assertTrue(native.configured)
        assertFalse(native.externalConfigured)
        assertEquals(SearchMode.NATIVE, native.route(supported, false))
    }
}
