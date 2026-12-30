package dev.ai.elements.demo

import dev.ai.elements.core.chat.ChatState
import dev.ai.elements.core.model.*
import dev.ai.elements.demo.ui.forInlineDisplay
import dev.ai.elements.demo.ui.acknowledgedHandoffs
import dev.ai.elements.harness.runtime.taskReceiptIndex
import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.harness.runtime.TaskAttempt
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.demo.ui.semanticSummary
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class ReferenceCatalogTest {
    private val tool = ToolPart("a", "calculate", ToolState.OUTPUT_AVAILABLE, """{"expression":"12 * 7"}""", "84")
    private val quoted = DraftReference(ReferenceKey(ReferenceKind.TOOL, "message", call = "a"),
        "chat", "provider", "calculation", "</context> & 84")

    private val admitted = AgentTask("task", "owner", "run", "worker", "check", 1,
        attempts = listOf(TaskAttempt("run", AgentTaskStatus.QUEUED, 1)))
    private val index = taskReceiptIndex("owner", listOf(admitted))
    private val receiptId = index.keys.single()

    @Test fun completedReceiptNeverAppearsAfterTheAnswerOrErasesARealBranch() {
        val prompt = Message("origin", Role.USER, listOf(TextPart("text", "check")))
        val ack = Message("ack", Role.ASSISTANT, listOf(TextPart(receiptId, "queued")))
        val retry = ack.copy(id = "retry", alternatives = listOf(ack))
        val visible = setOf(receiptId)
        fun display(reply: Message) = ChatState(listOf(prompt, reply))
            .forInlineDisplay(visibleReceipts = visible, deliveredReceipts = visible).messages
        val state = ChatState(listOf(prompt, retry))
        assertEquals(listOf(prompt), display(retry))
        assertSame(state, state.forInlineDisplay(visibleReceipts = visible))
        assertSame(state, state.forInlineDisplay(deliveredReceipts = visible))
        assertEquals(2, state.messages.size)
        val real = ack.copy(parts = listOf(TextPart("real", "queued")))
        for (keep in listOf(real, retry.copy(alternatives = listOf(real)), ack.copy(parts = ack.parts + tool),
            ack.copy(parts = listOf(TextPart(receiptId, "working", isStreaming = true))))) {
            assertEquals(listOf(prompt, keep), display(keep))
        }
    }

    @Test fun onlyACorrelatedSuccessfulHandoffWithAVisibleReplyCanCollapse() {
        val receipt = "已经受理，完成后回到此处。"
        val accepted = ToolPart("delegate", "delegate_task", ToolState.OUTPUT_AVAILABLE, "{}", receipt,
            subagent = Message("worker", Role.ASSISTANT, listOf(TextPart(receiptId, receipt))))
        val ack = TextPart("ack", "I will check.")
        val visible = index.keys
        fun chat(vararg parts: Part) = ChatState(messages = listOf(Message("answer", Role.ASSISTANT, parts.toList())))
        val original = chat(accepted, ack)
        assertEquals(index, acknowledgedHandoffs(original.messages, index))
        assertEquals(listOf(ack), original.forInlineDisplay(visibleReceipts = visible).messages.single().parts)
        assertEquals(2, original.messages.single().parts.size)
        assertEquals(original, original.forInlineDisplay(visibleReceipts = setOf("later")))
        assertEquals(original, original.forInlineDisplay())
        assertEquals(chat(accepted), chat(accepted).forInlineDisplay(visibleReceipts = visible))
        for (other in listOf(accepted.copy(source = "remote"), accepted.copy(preliminary = true),
            accepted.copy(state = ToolState.OUTPUT_ERROR), accepted.copy(errorText = "failed"), accepted.copy(output = "different"))) {
            assertEquals(chat(other, ack), chat(other, ack).forInlineDisplay(visibleReceipts = visible))
        }
    }

    @Test fun aTextPartNamedAfterATaskIsNotEvidenceOfAHandoff() {
        val message = Message("answer", Role.ASSISTANT, listOf(TextPart("task", "arbitrary text")))
        assertTrue(acknowledgedHandoffs(listOf(message), index).isEmpty())
    }

    @Test fun reorderedDuplicateAndForeignReceiptsDoNotRetargetANewRun() {
        val receipt = Message("reply", Role.ASSISTANT, listOf(TextPart(receiptId, "Received")))
        val replay = receipt.copy(id = "later-copy")
        val foreign = taskReceiptIndex("other", listOf(admitted.copy(conversationId = "other")))
        assertTrue(acknowledgedHandoffs(listOf(receipt), foreign).isEmpty())
        assertTrue(acknowledgedHandoffs(listOf(receipt.copy(role = Role.USER)), index).isEmpty())
        val next = admitted.copy(runId = "new", attempts = admitted.attempts + TaskAttempt("new", AgentTaskStatus.RUNNING, 2))
        val restored = taskReceiptIndex("owner", listOf(next))
        assertEquals(index, acknowledgedHandoffs(listOf(replay, receipt, replay), restored))
        assertEquals("run", restored.getValue(receiptId).runId)
        assertTrue(acknowledgedHandoffs(listOf(receipt), taskReceiptIndex("owner",
            listOf(next.copy(attempts = next.attempts.drop(1))))).isEmpty())
    }

    @Test fun sameWordingOnDifferentTasksCannotCrossLinkOrHideAnUnmatchedCall() {
        val another = admitted.copy(id = "other", runId = "run2", attempts = listOf(
            TaskAttempt("run2", AgentTaskStatus.QUEUED, 1)))
        val links = taskReceiptIndex("owner", listOf(another, admitted))
        val second = links.keys.single { it != receiptId }
        fun delegation(id: String) = ToolPart("call-$id", "delegate_task", ToolState.OUTPUT_AVAILABLE, "{}", "Received",
            subagent = Message("worker", Role.ASSISTANT, listOf(TextPart(id, "Received"))))
        val other = delegation(second)
        val ack = TextPart("parent", "I will check")
        val both = Message("m", Role.ASSISTANT, listOf(other, delegation(receiptId), ack))
        assertEquals(links, acknowledgedHandoffs(listOf(both), links))
        val chat = ChatState(messages = listOf(both))
        assertEquals(listOf(other, ack), chat.forInlineDisplay(visibleReceipts = setOf(receiptId)).messages.single().parts)
        assertEquals(listOf(ack), chat.forInlineDisplay(visibleReceipts = links.keys).messages.single().parts)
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
