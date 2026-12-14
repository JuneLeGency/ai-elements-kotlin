package dev.ai.elements.samples.inappagent

import dev.ai.elements.core.chat.ChatBackendException
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.harness.runHeadless
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ModelRoutingConsumerTest {
    @Test fun revokedRouteNeverResolvesCredentialsOrDispatches() = runBlocking<Unit> {
        var reads = 0
        var attempts = 0
        val profile = ProviderProfile("local", "Local", ProviderKind.OLLAMA, "http://127.0.0.1:1", "first")
        val agent = routedAgent(profile, "backup", { false }, { reads++; "" }, { attempts++ })
        val failure = runCatching { agent.runHeadless("test") }.exceptionOrNull()
        assertTrue(failure is ChatBackendException)
        assertEquals(0, reads)
        assertEquals(0, attempts)
    }
}
