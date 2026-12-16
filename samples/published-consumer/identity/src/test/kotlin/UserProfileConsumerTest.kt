package dev.ai.elements.samples.identity

import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatBackendException
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.harness.ModelBinding
import dev.ai.elements.harness.runHeadless
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class UserProfileConsumerTest {
    @Test fun revokeAndRegrantDoNotReviveTheOldBackend() = runBlocking<Unit> {
        val prompts = mutableListOf<String>()
        val model = ModelBinding { tools, prompt, _ ->
            assertTrue(tools.isEmpty())
            prompts += prompt
            ChatBackend { flowOf(ChatEvent.TextDelta("text", "ok")) }
        }
        var grant: String? = "local-1"
        val previous = personalGreeting(model, "Indigo", "local-1") { grant }
        runHeadless(previous, "hello")
        for (revision in listOf(null, "local-2")) {
            grant = revision
            assertTrue(runCatching { runHeadless(previous, "hello") }.exceptionOrNull() is ChatBackendException)
        }
        runHeadless(personalGreeting(model, "Kestrel", "local-2") { grant }, "hello")
        assertEquals(2, prompts.size)
        assertTrue("Indigo" in prompts[0] && "Indigo" !in prompts[1] && "Kestrel" in prompts[1])
        assertTrue(prompts.none { "local-" in it })
    }
}
