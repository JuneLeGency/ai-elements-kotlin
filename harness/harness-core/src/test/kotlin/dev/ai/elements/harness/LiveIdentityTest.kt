package dev.ai.elements.harness

import dev.ai.elements.core.chat.ToolApprover
import dev.ai.elements.core.provider.ollama.OllamaBackend
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class LiveIdentityTest {
    @Test fun oneModelCanUseSeparateIdentitySnapshotsWithoutConversationState() = runBlocking<Unit> {
        val host = System.getProperty("live.ollama").orEmpty()
        assumeTrue(host.isNotBlank())
        val model = System.getProperty("live.model").orEmpty().ifBlank { "qwen3:4b" }
        val harness = AgentHarness(ModelBinding { tools, instructions, approver ->
            OllamaBackend(host, model, instructions, tools, approver, think = false)
        })
        val names = listOf("Kestrel", "Indigo")
        for ((index, name) in names.withIndex()) {
            val profile = AgentIdentity("local-only", index + 1L, name, role = "Answer with your assigned name.")
            val result = withTimeout(90_000) {
                runHeadless(harness.backendWithIdentity(profile, ToolApprover { false }),
                    "What is your assigned name? Return just the name.")
            }
            assertTrue(result.text.contains(name, ignoreCase = true))
            assertFalse(result.text.contains(names[1 - index], ignoreCase = true))
        }
    }
}
