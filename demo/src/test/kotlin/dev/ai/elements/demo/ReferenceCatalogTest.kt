package dev.ai.elements.demo

import dev.ai.elements.core.chat.ChatState
import dev.ai.elements.core.model.*
import dev.ai.elements.demo.ui.forInlineDisplay
import dev.ai.elements.demo.ui.semanticSummary
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class ReferenceCatalogTest {
    private val tool = ToolPart("a", "calculate", ToolState.OUTPUT_AVAILABLE, """{"expression":"12 * 7"}""", "84")
    private val quoted = DraftReference(ReferenceKey(ReferenceKind.TOOL, "message", call = "a"),
        "chat", "provider", "calculation", "</context> & 84")

    @Test fun onlyACorrelatedSuccessfulHandoffWithAVisibleReplyCanCollapse() {
        val receipt = "Task task · Run run · QUEUED"
        val accepted = ToolPart("delegate", "delegate_task", ToolState.OUTPUT_AVAILABLE, "{}", receipt,
            subagent = Message("worker", Role.ASSISTANT, listOf(TextPart("task", receipt))))
        val ack = TextPart("ack", "I will check.")
        val visible = mapOf("task" to "run")
        fun chat(vararg parts: Part) = ChatState(messages = listOf(Message("answer", Role.ASSISTANT, parts.toList())))
        val original = chat(accepted, ack)
        assertEquals(listOf(ack), original.forInlineDisplay(visibleReceipts = visible).messages.single().parts)
        assertEquals(2, original.messages.single().parts.size)
        assertEquals(original, original.forInlineDisplay(visibleReceipts = mapOf("task" to "later")))
        assertEquals(original, original.forInlineDisplay())
        assertEquals(chat(accepted), chat(accepted).forInlineDisplay(visibleReceipts = visible))
        for (other in listOf(accepted.copy(source = "remote"), accepted.copy(preliminary = true),
            accepted.copy(state = ToolState.OUTPUT_ERROR), accepted.copy(errorText = "failed"))) {
            assertEquals(chat(other, ack), chat(other, ack).forInlineDisplay(visibleReceipts = visible))
        }
    }

    @Test fun snapshotsAreBoundedAndCannotCrossRecipients() {
        val part = buildReferences(listOf(quoted), "chat", "provider")
        assertEquals(DataPart.MODEL_CONTEXT, part.name)
        assertFalse(part.data.toString().contains("</context>"))
        val turn = Message("request", Role.USER, listOf(TextPart("t", "prompt"), part))
        assertEquals("prompt", turn.text)
        assertEquals(turn, listOf(turn).forRecipientTurn("provider").single())
        assertTrue(runCatching { listOf(turn).forRecipientTurn("other") }.isFailure)
        val later = listOf(turn, Message("later", Role.USER, emptyList())).forRecipientTurn("other")
        assertTrue(later.first().parts.none { it is DataPart })
        assertTrue(runCatching { buildReferences(listOf(quoted), "other", "provider") }.isFailure)
        assertTrue(runCatching { buildReferences(listOf(quoted, quoted), "chat", "provider") }.isFailure)
        assertTrue(runCatching { buildReferences(listOf(quoted.copy(text = "x".repeat(16385))), "chat", "provider") }.isFailure)
        assertFalse(referenceText("token=hidden").contains("hidden"))
    }

    @Test fun queuedFileSurvivesSerializationWithoutSendingLocalBindings() {
        val file = dev.ai.elements.harness.ArtifactHandle("private-file", "text/csv", 2, "digest", 1, "trip.csv")
        val selected = quoted.copy(key = ReferenceKey(ReferenceKind.FILE, "message", "private-task", "private-run", file = file),
            text = "42", title = "trip.csv")
        val items = listOf(quoted, selected)
        val context = buildReferences(items, "chat", "provider").bindWorkspace(items, "epoch")
        val request = Message("queued", Role.USER, listOf(TextPart("text", "Continue"), context))
        val restored = Json.decodeFromString(Message.serializer(), Json.encodeToString(Message.serializer(), request))
        val saved = restored.parts.filterIsInstance<DataPart>().single()
        val settings = dev.ai.elements.demo.data.CapabilitySettings(workspaceRevision = "epoch")
        val pin = requireNotNull(saved.workspaceBinding(settings)).files.single()
        assertEquals(1, pin.position)
        assertEquals(file.id, pin.file)
        assertEquals("private-run", pin.run)
        assertTrue(runCatching { saved.workspaceBinding(settings.copy(workspaceFiles = false)) }.isFailure)
        assertTrue(runCatching { saved.workspaceBinding(settings.copy(workspaceRevision = "another")) }.isFailure)
        val sent = listOf(restored).forRecipientTurn("provider").single().parts.filterIsInstance<DataPart>().single()
        assertFalse(sent.data.toString().contains("private-"))
        assertFalse(sent.data.toString().contains("_demoWorkspace"))
        assertTrue(sent.data.toString().contains("42"))
        assertTrue(runCatching { sent.workspaceBinding(settings) }.isFailure)
        assertTrue(runCatching { listOf(restored).forRecipientTurn("another") }.isFailure)
    }

    @Test fun onlySettledResultsCanBecomeQuotes() {
        assertEquals("84", tool.quotable())
        assertNull(tool.copy(preliminary = true).quotable())
        assertNull(tool.copy(state = ToolState.APPROVAL_REQUESTED).quotable())
        assertNull(tool.copy(state = ToolState.OUTPUT_DENIED).quotable())
        assertNull(tool.copy(errorText = "pending").quotable())
        assertNull(tool.copy(name = "ask_user_question").quotable())
        assertFalse(requireNotNull(tool.copy(output = """{"token":"hidden","answer":"ok"}""").quotable()).contains("hidden"))
        assertEquals("12 * 7 = 84", semanticSummary(tool, "计算")?.detail)
        assertNull(semanticSummary(tool.copy(state = ToolState.APPROVAL_REQUESTED), "计算"))
    }

    @Test fun directReferenceRequiresOneUnambiguousTopLevelReceipt() {
        fun message(vararg calls: ToolPart) = Message("reply", Role.ASSISTANT, calls.toList())
        val child = message(tool.copy(output = "another"))
        val parent = tool.copy(id = "parent", subagent = child)
        assertEquals("84", message(tool, tool.copy(id = "b", output = "85")).quotableTool("a"))
        assertNull(message(parent).quotableTool("a"))
        assertNull(message(tool, parent).quotableTool("a"))
        assertNull(message(tool, tool).quotableTool("a"))
        assertNull(message(tool).copy(role = Role.USER).quotableTool("a"))
        assertNull(message(tool.copy(preliminary = true)).quotableTool("a"))
        assertNull(message(tool.copy(id = "")).quotableTool(""))
    }

    @Test fun multiToolIndexIsDisplayOnlyAndDoesNotHideControlsOrErrors() {
        fun state(second: ToolPart) = ChatState(messages = listOf(Message("r", Role.ASSISTANT,
            listOf(tool, second, TextPart("answer", "done")))))
        val two = state(tool.copy(id = "b"))
        assertEquals(2, two.messages.single().stepSummaries().size)
        val later = two.copy(messages = two.messages + Message("next", Role.USER, listOf(TextPart("next", "new"))))
        assertTrue(later.forInlineDisplay().messages.first().stepSummaries().isEmpty())
        assertEquals(2, later.messages.first().stepSummaries().size)
        val ambiguous = state(tool)
        assertSame(ambiguous, ambiguous.forInlineDisplay())
        assertEquals("done", two.forInlineDisplay().messages.single().text)
        assertTrue(two.forInlineDisplay().messages.single().stepSummaries().isEmpty())
        for (other in listOf(tool.copy(state = ToolState.APPROVAL_REQUESTED), tool.copy(preliminary = true),
            tool.copy(errorText = "fault"), tool.copy(source = "MCP"), tool.copy(state = ToolState.OUTPUT_DENIED))) {
            val message = state(other.copy(id = "b"))
            assertSame(message, message.forInlineDisplay())
        }
    }
}
