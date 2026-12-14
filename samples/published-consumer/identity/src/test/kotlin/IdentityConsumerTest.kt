package dev.ai.elements.samples.identity

import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.chat.ToolApprover
import dev.ai.elements.harness.AgentIdentity
import dev.ai.elements.harness.ModelBinding
import dev.ai.elements.harness.runHeadless
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class IdentityConsumerTest {
    @Test fun twoBindingsShareGuidanceOnly() = runBlocking<Unit> {
        val profile = AgentIdentity("local-reference", 3, "Tern", style = "Be brief.")
        val deny = ToolApprover { false }
        fun client(name: String) = ModelBinding { tools, instructions, approver ->
            assertSame(deny, approver)
            assertTrue(tools.isEmpty())
            assertTrue("Tern" in instructions && "Be brief." in instructions)
            assertFalse("local-reference" in instructions)
            ChatBackend { history ->
                assertEquals("hello", history.single().text)
                flowOf(ChatEvent.TextDelta("answer", name))
            }
        }
        for (name in listOf("one", "two")) {
            assertEquals(name, runHeadless(assistant(client(name), profile, deny), "hello").text)
        }
    }
}
