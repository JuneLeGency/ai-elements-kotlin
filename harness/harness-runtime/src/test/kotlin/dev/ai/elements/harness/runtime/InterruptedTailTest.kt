package dev.ai.elements.harness.runtime

import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Part
import dev.ai.elements.core.model.ReasoningPart
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.TextPart
import dev.ai.elements.core.model.ToolCategory
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.model.ToolState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InterruptedTailTest {
    private fun interrupted(
        assistantParts: List<Part>? = null,
        status: AgentTaskStatus = AgentTaskStatus.INTERRUPTED,
        restartable: Boolean = true,
    ) = AgentTask(
        id = "t1",
        conversationId = "c1",
        runId = "r1",
        agent = "assistant",
        goal = "secret goal",
        createdAt = 1L,
        status = status,
        messages = buildList {
            add(Message("u1", Role.USER, listOf(TextPart("u", "do it"))))
            if (assistantParts != null) add(Message("a1", Role.ASSISTANT, assistantParts))
        },
        restartable = restartable,
    )

    @Test fun returnsNoneForNonInterruptedTask() {
        val report = diagnoseInterruptedTail(interrupted(listOf(TextPart("t", "done")), status = AgentTaskStatus.COMPLETED))
        assertEquals(InterruptedTailKind.NONE, report.kind)
        assertFalse(report.replaySafe)
    }

    @Test fun interruptedLegacyStreamIsNotAResultOrAnApproval() {
        val tool = ToolPart("call", "search", ToolState.OUTPUT_ERROR, errorText = "Interrupted")
        val report = diagnoseInterruptedTail(interrupted(listOf(tool)))
        assertEquals(InterruptedTailKind.TOOL_UNCONFIRMED, report.kind)
        assertEquals(listOf("call"), report.pendingToolCallIds)
        assertTrue(report.completedToolCallIds.isEmpty())
        assertFalse(report.replaySafe)
    }

    @Test fun distinguishesBeforeOutputUnexecutedToolAndToolsAwaitingFinalAnswer() {
        val before = diagnoseInterruptedTail(interrupted(assistantParts = null))
        assertEquals(InterruptedTailKind.BEFORE_FIRST_OUTPUT, before.kind)
        assertTrue(before.replaySafe)

        val proposed = diagnoseInterruptedTail(
            interrupted(listOf(ToolPart("c1", "read_file", ToolState.INPUT_AVAILABLE, input = "{\"secret\":1}", category = ToolCategory.READ))),
        )
        assertEquals(InterruptedTailKind.TOOL_PROPOSED_NOT_EXECUTED, proposed.kind)
        assertEquals(listOf("c1"), proposed.pendingToolCallIds)
        assertTrue(proposed.replaySafe)
        assertFalse(proposed.toString().contains("secret"))

        val awaitingFinal = diagnoseInterruptedTail(
            interrupted(listOf(ToolPart("c2", "read_file", ToolState.OUTPUT_AVAILABLE, output = "ok", category = ToolCategory.READ))),
        )
        assertEquals(InterruptedTailKind.TOOLS_FINISHED_AWAITING_ANSWER, awaitingFinal.kind)
        assertEquals(listOf("c2"), awaitingFinal.completedToolCallIds)
        assertTrue(awaitingFinal.replaySafe)
    }

    @Test fun flagsApprovalUnconfirmedMutatingWritesAndPartialTextWithoutReplayingWrites() {
        val approval = diagnoseInterruptedTail(
            interrupted(listOf(ToolPart("c3", "write_file", ToolState.APPROVAL_REQUESTED, category = ToolCategory.EDIT))),
        )
        assertEquals(InterruptedTailKind.TOOL_AWAITING_APPROVAL, approval.kind)
        assertEquals(listOf("c3"), approval.pendingToolCallIds)
        assertTrue(approval.hasMutatingCalls)
        assertFalse(approval.replaySafe)

        val partialWrite = diagnoseInterruptedTail(
            interrupted(listOf(ToolPart("c4", "publish", ToolState.OUTPUT_ERROR, category = ToolCategory.OTHER))),
            writeTools = setOf("publish"),
        )
        assertEquals(InterruptedTailKind.TOOL_UNCONFIRMED, partialWrite.kind)
        assertEquals(listOf("c4"), partialWrite.pendingToolCallIds)
        assertTrue(partialWrite.hasMutatingCalls)
        assertFalse(partialWrite.replaySafe)

        val partialAnswer = diagnoseInterruptedTail(
            interrupted(listOf(ReasoningPart("rs", "thinking"), TextPart("t", "Half answer"))),
        )
        assertEquals(InterruptedTailKind.PARTIAL_FINAL_RESPONSE, partialAnswer.kind)
        assertTrue(partialAnswer.replaySafe)
    }
}
