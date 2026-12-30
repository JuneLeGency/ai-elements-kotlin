package dev.ai.elements.core.agent

import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.chat.ToolApprover
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.*
import org.junit.Test

class ToolPrerequisiteTest {
    @Test fun deferralPrecedesApprovalAndCannotGrantAccess() = runBlocking<Unit> {
        var approvals = 0
        var executions = 0
        var inner = 0
        val tool = object : AgentTool {
            override val name = "read"
            override val description = name
            override val parameters = JsonObject(emptyMap())
            override val requiresApproval = true
            override suspend fun execute(arguments: JsonObject): String { executions++; return "done" }
        }
        val approver = ToolApprover { approvals++; true }
        var result = ""
        val backend = ChatBackend { flow {
            result = runTool(listOf(tool), approver, "call", "read", "{}")
        } }.withToolPrerequisite { inner++; null }
        val blocked = backend.withToolPrerequisite { "read source first" }.stream(emptyList()).toList()
        assertTrue(blocked.last() is ChatEvent.ToolDenied)
        assertFalse(blocked.any { it is ChatEvent.ToolApprovalRequest })
        assertEquals("read source first", result)
        assertEquals(0, inner)
        backend.withToolPrerequisite { error("private") }.stream(emptyList()).toList()
        assertFalse("private" in result)
        assertTrue(runCatching {
            backend.withToolPrerequisite { throw CancellationException() }.stream(emptyList()).toList()
        }.exceptionOrNull() is CancellationException)
        assertEquals(0, executions)
        assertEquals(0, approvals)
        val allowed = backend.withToolPrerequisite { null }.stream(emptyList()).toList()
        assertTrue(allowed.any { it is ChatEvent.ToolApprovalRequest })
        assertEquals(1, approvals)
        assertEquals(1, executions)
        assertEquals("done", result)
    }
}
