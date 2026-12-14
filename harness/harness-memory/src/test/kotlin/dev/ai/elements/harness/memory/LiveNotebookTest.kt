package dev.ai.elements.harness.memory

import dev.ai.elements.core.provider.ollama.OllamaBackend
import dev.ai.elements.harness.AgentHarness
import dev.ai.elements.harness.ModelBinding
import dev.ai.elements.harness.runHeadless
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LiveNotebookTest {
    @get:Rule val dir = TemporaryFolder()

    /** Opt-in integration with synthetic notes only. */
    @Test fun separateAccountsCanUseTheSameModelWithDifferentPreferences() = runBlocking<Unit> {
        val host = System.getProperty("live.ollama").orEmpty()
        assumeTrue(host.isNotBlank())
        val model = System.getProperty("live.model").orEmpty().ifBlank { "qwen3:4b" }
        val binding = ModelBinding { tools, instructions, approver ->
            OllamaBackend(host, model, instructions, tools, approver, think = false)
        }
        val preferences = mapOf("account-a" to "orchid", "account-b" to "cobalt")
        for ((owner, color) in preferences) {
            FileMemoryStore.scoped(dir.root, owner).write(Memory.MAIN, "My favorite color is $color.", null)
        }
        for ((owner, color) in preferences) {
            val assistant = AgentHarness(binding, capabilities = {
                listOf(LayeredMemory.files(dir.root, owner, "work", "chat", "task"))
            })
            val reply = withTimeout(90_000) {
                assistant.runHeadless("Using the supplied memory, what is my favorite color? Respond in English with only its name.")
            }
            assertTrue(reply.text.contains(color, ignoreCase = true))
            assertFalse(reply.text.contains(preferences.values.single { it != color }, ignoreCase = true))
        }
    }
}
