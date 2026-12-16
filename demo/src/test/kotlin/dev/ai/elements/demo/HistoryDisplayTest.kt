package dev.ai.elements.demo

import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.AgentTaskView
import dev.ai.elements.core.model.DataPart
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.ReasoningPart
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.TextPart
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.model.ToolState
import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.harness.runtime.TaskAttempt
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.*
import org.junit.Test

class HistoryDisplayTest {
    @Test fun projectedFieldsAreMaskedWithoutChangingTheLedger() {
        val call = ToolPart(
            "saved", "lookup", ToolState.OUTPUT_AVAILABLE,
            input = """{"count":3,"headers":{"Authorization":"private-header"},"entries":[{"apiKey":"private-key"}]}""",
            output = """{"access_token":"private-token","value":"keep me","link":"https://user:private-pass@example.org/?signature=private-signature"}""",
            title = "private-title", location = "private-location", source = "private-source",
            subagent = Message("child", Role.ASSISTANT, listOf(
                ToolPart("nested", "type_text", ToolState.OUTPUT_ERROR, """{"text":"private-form"}""",
                    errorText = "Bearer private-bearer"),
            )),
        )
        val message = Message("m", Role.ASSISTANT, listOf(
            call, TextPart("answer", "Password='private-data with spaces'"), ReasoningPart("thought", "private-reasoning"),
            DataPart("data", "app", JsonPrimitive("private-context")),
        ))
        val original = AgentTaskView("t", "c", "r", "api_key=private-goal", 1,
            status = AgentTaskStatus.COMPLETED, messages = listOf(message), unread = true)
        val projected = original.forHistoryDisplay()
        assertFalse(projected.toString().contains("private-"))
        assertTrue(projected.toString().contains("keep me"))
        assertTrue(projected.toString().contains("count"))
        assertTrue(original.toString().contains("private-token"))
        assertTrue(original.unread)
    }

    @Test fun taskAndConversationMustBothMatch() {
        val task = AgentTask("t", "owned", "latest", "agent", "goal", 1)
        val panel = TaskPanel("t", "owned", "old")
        assertSame(task, panel.resolve(listOf(task)))
        assertNull(panel.resolve(listOf(task.copy(conversationId = "foreign"))))
        assertNull(panel.resolve(listOf(task.copy(id = "other"))))
        assertNull(panel.resolve(listOf(task, task)))
        assertNull(panel.resolve(emptyList()))
    }

    @Test fun activeShortcutsRespectConversationDeliveryAndInlineOwnership() {
        val attempt = TaskAttempt("live", AgentTaskStatus.RUNNING, 5, startedAt = 7)
        val task = AgentTask("id", "mine", "live", "private-grant", "token=private-goal", 1,
            attempt.status, attempts = listOf(attempt), approvalId = "private-id", followUps = listOf("private-next"))
        val policy = DeliveryPreferences()
        val active = listOf(task, task.copy(conversationId = "elsewhere"),
            task.copy(inlinePending = true), task.copy(reportedInline = true), task.copy(status = AgentTaskStatus.COMPLETED))
        val view = policy.backgroundRuns("mine", active).single()
        assertEquals("live", view.runId)
        assertEquals(5L, view.createdAt)
        assertFalse("private" in view.toString())
        assertTrue(policy.copy(channels = emptySet()).backgroundRuns("mine", active).isEmpty())
    }
}
