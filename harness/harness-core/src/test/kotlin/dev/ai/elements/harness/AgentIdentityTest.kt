package dev.ai.elements.harness

import dev.ai.elements.core.agent.AgentTool
import dev.ai.elements.core.agent.StaticCapability
import dev.ai.elements.core.agent.runTool
import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.chat.ToolApprover
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.*
import org.junit.Test

class AgentIdentityTest {
    private val identity = AgentIdentity(
        id = "opaque-host-key", version = 17, name = "Tern", role = "Editor",
        personality = "Curious", style = "Use short answers", values = "Precision",
        boundaries = "Ask before making assumptions",
    )

    @Test fun identityIsRootOnlyAndCannotChangeToolsApprovalOrHistory() = runBlocking<Unit> {
        var executions = 0
        val change = object : AgentTool {
            override val name = "change"
            override val description = "Edit"
            override val parameters = JsonObject(emptyMap())
            override val requiresApproval = true
            override suspend fun execute(arguments: JsonObject) = (++executions).toString()
        }
        val prompts = mutableListOf<String>()
        val asked = mutableListOf<String>()
        val deny = ToolApprover { asked += it; false }
        val binding = ModelBinding { tools, prompt, approver ->
            prompts += prompt
            assertSame(deny, approver)
            assertSame(change, tools.first())
            assertEquals(listOf("change"), tools.filterNot { it.name == "delegate_task" }.map { it.name })
            ChatBackend { history -> flow {
                assertFalse(history.any { "Tern" in it.text })
                if (tools.any { it.name == "delegate_task" }) {
                    runTool(tools, approver, "sub", "delegate_task", """{"agent_name":"reader","task":"review"}""")
                    runTool(tools, approver, "edit", "change", "{}")
                }
                emit(ChatEvent.TextDelta("t", "ok"))
            } }
        }
        val harness = AgentHarness(binding, capabilities = {
            listOf(StaticCapability("Host rules", listOf(change)))
        }, localSubAgents = { listOf(LocalSubAgent("reader", "Read", "Check facts")) })
        runHeadless(harness.backendWithIdentity(identity, deny), "hello")
        assertEquals(listOf("edit"), asked)
        assertEquals(0, executions)
        for (value in listOf("Tern", "Editor", "Curious", "Use short answers", "Precision", "Ask before making assumptions")) {
            assertTrue(value in prompts.first())
            assertFalse(value in prompts.last())
        }
        assertTrue(prompts.all { "Host rules" in it && "opaque-host-key" !in it })
        assertTrue("Check facts" in prompts.last())
        assertFalse("Tern" in identity.toString())
        runHeadless(harness.backend(deny), "again")
        assertFalse("Tern" in prompts[2])
    }

    @Test fun explicitChildSelectionPreservesItsRoleAndModel() {
        val original = LocalSubAgent("review", "Review", "Keep citations", ModelBinding { _, _, _ -> error("unused") })
        val result = original.withIdentity(identity)
        assertEquals(original.name, result.name)
        assertSame(original.model, result.model)
        assertTrue("Tern" in result.instructions && "Keep citations" in result.instructions)
        assertEquals("Keep citations", original.instructions)
    }

    @Test fun invalidRevisionsAndUnboundedFieldsAreRejected() {
        assertThrows(IllegalArgumentException::class.java) { AgentIdentity("x", 0, "Tern") }
        assertThrows(IllegalArgumentException::class.java) { AgentIdentity("x", 1, " ") }
        assertThrows(IllegalArgumentException::class.java) { AgentIdentity("x", 1, "a\nb") }
        assertThrows(IllegalArgumentException::class.java) { AgentIdentity("x", 1, "ok", style = "x".repeat(4097)) }
    }
}
