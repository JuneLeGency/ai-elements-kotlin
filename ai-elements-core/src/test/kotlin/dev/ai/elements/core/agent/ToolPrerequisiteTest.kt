package dev.ai.elements.core.agent

import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.chat.ToolApprover
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.*
import org.junit.Test

class ToolPrerequisiteTest {
    @Test fun suspendedApprovalCannotOutliveTheOriginalPrerequisite() = runBlocking<Unit> {
        withTimeout(5000) {
            val shown = CompletableDeferred<Unit>()
            val decision = CompletableDeferred<Boolean>()
            var version = 1
            var executions = 0
            var observed = 0
            val tool = object : AgentTool {
                override val name = "read"
                override val description = name
                override val parameters = JsonObject(emptyMap())
                override val requiresApproval = true
                override suspend fun execute(arguments: JsonObject): String {
                    executions++
                    return "private"
                }
            }
            val backend = ChatBackend { flow {
                val result = runToolWithContent(listOf(tool), ToolApprover {
                    shown.complete(Unit)
                    decision.await()
                }, "call", "read", "")
                assertEquals("source replaced", result.text)
                assertTrue(result.content.isEmpty())
            } }.withToolPrerequisite { if (version == 1) null else "source replaced" }
            val events = async {
                backend.stream(emptyList()).flowOn(ToolResultObserver { _, _, _, _ -> observed++ }).toList()
            }
            shown.await()
            version++
            decision.complete(true)
            val trace = events.await()
            assertEquals(1, trace.filterIsInstance<ChatEvent.ToolApprovalRequest>().size)
            assertEquals(ChatEvent.ToolDenied("call", "source replaced"), trace.last())
            assertTrue(trace.none { it is ChatEvent.ToolOutput || it is ChatEvent.ToolError })
            assertEquals(0, executions)
            assertEquals(0, observed)
        }
    }

    @Test fun approvalEventCanSuspendBeforeDispatchAndExplicitDenialDoesNotRecheck() = runBlocking<Unit> {
        var active = true
        var checks = 0
        var approve = true
        var executions = 0
        val tool = object : AgentTool {
            override val name = "read"
            override val description = name
            override val parameters = JsonObject(emptyMap())
            override val requiresApproval = true
            override suspend fun execute(arguments: JsonObject): String { executions++; return "done" }
        }
        val backend = ChatBackend {
            flow<ChatEvent> { runTool(listOf(tool), ToolApprover { approve }, "id", "read", "") }
                .onEach { if (it is ChatEvent.ToolApproved) active = false }
        }.withToolPrerequisite { checks++; if (active) null else "scope changed" }
        assertEquals(ChatEvent.ToolDenied("id", "scope changed"), backend.stream(emptyList()).toList().last())
        assertEquals(2, checks)
        active = true
        approve = false
        assertTrue(backend.stream(emptyList()).toList().last() is ChatEvent.ToolDenied)
        assertEquals(3, checks)
        assertEquals(0, executions)
    }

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
        assertEquals(2, inner)
        assertEquals(1, approvals)
        assertEquals(1, executions)
        assertEquals("done", result)
    }
}
