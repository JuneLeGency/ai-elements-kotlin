package dev.ai.elements.demo

import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.demo.data.SearchService
import dev.ai.elements.demo.data.SearchSettings
import dev.ai.elements.harness.search.SearchMode
import dev.ai.elements.harness.search.SearchRequest
import kotlinx.coroutines.runBlocking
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

    private fun dual() = SearchSettings(
        enabled = true, tasks = true, revision = "r1", service = SearchService.TAVILY, backup = SearchService.BOCHA,
        keyIds = mapOf("TAVILY" to "left", "BOCHA" to "right"),
    )

    @Test fun onlyIndependentApprovedExternalPairsCanBeAssigned() {
        val pair = dual()
        assertTrue(pair.configured)
        assertEquals("r1", pair.taskGrant)
        assertTrue(pair.label.contains("Tavily") && pair.label.contains("Bocha"))
        assertEquals(pair, Json.decodeFromString<SearchSettings>(Json.encodeToString(SearchSettings.serializer(), pair)))
        for (invalid in listOf(
            pair.copy(backup = pair.service), pair.copy(confirm = false),
            pair.copy(mode = SearchMode.NATIVE, confirm = false), pair.copy(mode = SearchMode.AUTO, confirm = false),
            pair.copy(keyIds = mapOf("TAVILY" to "left")), pair.copy(keyIds = mapOf("BOCHA" to "right")),
            pair.copy(keyIds = mapOf("TAVILY" to "left", "BOCHA" to "left")),
            pair.copy(service = SearchService.KEENABLE_PUBLIC, backup = SearchService.KEENABLE),
        )) {
            assertFalse(invalid.configured)
            assertNull(invalid.taskGrant)
            assertTrue(runCatching { invalid.route(supported, false) }.isFailure)
        }
    }

    @Test fun changingTheGrantWhileResolvingBackupStopsBeforeAnyQuery() = runBlocking<Unit> {
        val pair = dual()
        var current = pair
        val lookups = mutableListOf<String>()
        val built = mutableListOf<SearchService>()
        val provider = pair.boundProvider({ id ->
            lookups += id
            if (id == "search:right") current = pair.copy(revision = "new")
            "synthetic-key"
        }, { current }) { settings, key ->
            built += settings.service
            settings.provider(key)
        }
        assertTrue(lookups.isEmpty())
        repeat(2) {
            assertTrue(runCatching { provider.search(SearchRequest("test")) }.isFailure)
        }
        assertEquals(listOf("search:left", "search:right"), lookups)
        assertEquals(listOf(SearchService.TAVILY), built)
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
