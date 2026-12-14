package dev.ai.elements.demo

import dev.ai.elements.core.auth.OAuthProvider
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.demo.data.CapabilitySettings
import dev.ai.elements.demo.data.acceptsAlternative
import dev.ai.elements.demo.data.canRouteModels
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class ModelFallbackTest {
    @Test fun oldSettingsAndIneligibleBackendsDoNotGainFallback() {
        val legacy = Json.decodeFromString<CapabilitySettings>("""{"limitHistory":true}""")
        assertFalse(legacy.fallback.tasks)
        assertTrue(legacy.fallback.model.isEmpty())
        val primary = ProviderProfile("id", "Model", ProviderKind.OPENAI, "https://example.org", "primary")
        assertTrue(primary.canRouteModels(false))
        assertFalse(primary.canRouteModels(true))
        assertFalse(primary.copy(useTools = false).canRouteModels(false))
        assertFalse(primary.copy(oauth = OAuthProvider.CHATGPT).canRouteModels(false))
        for (kind in ProviderKind.entries.filter { it.serverSideAgent || it == ProviderKind.MOCK }) {
            assertFalse(primary.copy(kind = kind).canRouteModels(false))
        }
        for (invalid in listOf("primary", "", "unknown?query", "https://other.example", "name\nvalue")) {
            assertFalse(primary.acceptsAlternative(invalid))
        }
        assertTrue(primary.acceptsAlternative("family/other:latest"))
        assertFalse(primary.copy(kind = ProviderKind.GEMINI).acceptsAlternative("family/other"))
    }
}
