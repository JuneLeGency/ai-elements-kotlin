package dev.ai.elements.demo

import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.demo.data.CapabilitySettings
import dev.ai.elements.demo.ui.Starter
import dev.ai.elements.demo.ui.chatTitle
import dev.ai.elements.demo.ui.stockKeyRequired
import dev.ai.elements.demo.ui.welcomeChoices
import org.junit.Assert.*
import org.junit.Test

class WelcomeTest {
    private val cloud = ProviderProfile.Presets.first { it.id == "openai" }
    private val settings = CapabilitySettings()

    @Test fun keylessEndpointsAndRemoteAgentsStayIndependent() {
        assertTrue(cloud.stockKeyRequired())
        assertFalse(cloud.copy(baseUrl = "http://127.0.0.1:8080/v1").stockKeyRequired())
        assertFalse(cloud.copy(builtIn = false).stockKeyRequired())
        for (kind in ProviderKind.entries.filter { it.serverSideAgent }) {
            val suggestions = welcomeChoices(cloud.copy(kind = kind), settings, true, false)
            assertTrue(suggestions.none { it in setOf(Starter.BROWSE, Starter.FILE, Starter.CALCULATE) })
        }
    }

    @Test fun changedStockEndpointShowsOnlyHostAndPort() {
        assertEquals(cloud.name, cloud.chatTitle())
        val custom = cloud.copy(baseUrl = "https://someone:secret@local.invalid:8888/v1?key=hidden")
        assertEquals("local.invalid:8888", custom.chatTitle())
        assertEquals("My server", custom.copy(name = "My server").chatTitle())
    }

    @Test fun localActionsRespectRouteAndToolSettings() {
        val demo = ProviderProfile.Presets.first { it.kind == ProviderKind.MOCK }
        val offline = welcomeChoices(demo, settings, false, false)
        assertEquals(4, offline.distinct().size)
        assertEquals(Starter.CONNECT, offline.first())
        assertNull(offline.first().prompt)
        assertFalse(Starter.BROWSE in offline)
        assertTrue(Starter.BROWSE in welcomeChoices(cloud, settings, false, false))
        assertTrue(Starter.FILE in welcomeChoices(cloud, settings, true, false))
        assertFalse(Starter.FILE in welcomeChoices(cloud, settings.copy(workspaceFiles = false), true, false))
        assertFalse(Starter.FILE in welcomeChoices(cloud, settings, true, true))
        assertFalse(Starter.BROWSE in welcomeChoices(cloud, settings.copy(webBrowser = false), false, false))
        assertFalse(Starter.CALCULATE in welcomeChoices(cloud.copy(useTools = false), settings, false, false))
    }
}
