package dev.ai.elements.samples.documents

import dev.ai.elements.core.agent.StaticCapability
import dev.ai.elements.core.agent.SubAgent
import dev.ai.elements.core.agent.runTool
import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.harness.AgentHarness
import dev.ai.elements.harness.ModelBinding
import dev.ai.elements.harness.runHeadless
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class DelegationBoundaryTest {
    @Test fun independentChildGetsOnlyAnExplicitSubsetAndNoParentMemory() = runBlocking<Unit> {
        var calls = 0
        val child = AgentHarness(ModelBinding { tools, instructions, _ ->
            assertTrue(tools.isEmpty())
            assertFalse("private" in instructions)
            ChatBackend { history -> flow {
                assertFalse("private" in history.toString())
                calls++
                emit(ChatEvent.TextDelta("answer", "allowed summary"))
            } }
        })
        val parent = AgentHarness(ModelBinding { tools, instructions, approver ->
            assertTrue("private" in instructions)
            ChatBackend { flow {
                val result = runTool(tools, approver, "sub", "delegate_task",
                    """{"agent_name":"reader","task":"request unavailable write tool"}""")
                emit(ChatEvent.TextDelta("answer", result))
            } }
        }, capabilities = { listOf(StaticCapability("private parent memory")) },
            remoteSubAgents = { listOf(SubAgent("reader", "Read", child::backend)) })
        assertEquals("allowed summary", parent.runHeadless("private request").text)
        assertEquals(1, calls)
    }
}
