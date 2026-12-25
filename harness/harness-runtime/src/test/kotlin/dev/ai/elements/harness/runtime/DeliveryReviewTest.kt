package dev.ai.elements.harness.runtime

import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.TextPart
import dev.ai.elements.core.model.ToolCategory
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.model.ToolState
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeliveryReviewTest {
    private fun task(
        status: AgentTaskStatus = AgentTaskStatus.COMPLETED,
        followUps: List<String> = emptyList(),
        restartable: Boolean = true,
        parts: List<dev.ai.elements.core.model.Part> = listOf(TextPart("t1", "Done")),
        historyStart: Int = 0,
    ) = AgentTask(
        id = "task-1",
        conversationId = "conv-1",
        runId = "run-1",
        agent = "assistant",
        goal = "Update record",
        createdAt = 1L,
        status = status,
        messages = listOf(
            Message("u1", Role.USER, listOf(TextPart("u", "go"))),
            Message("a1", Role.ASSISTANT, parts),
        ),
        followUps = followUps,
        restartable = restartable,
        historyStart = historyStart,
    )

    @Test fun allowsVerifiedReadOnlyCompletion() {
        val read = ToolPart("c-read", "read_file", ToolState.OUTPUT_AVAILABLE, output = "ok", category = ToolCategory.READ)
        val verdict = reviewBeforeDelivery(
            task = task(parts = listOf(read, TextPart("t", "Verified"))),
            currentGrant = { true },
            verifyEvidence = { _, tools -> tools.all { it.state == ToolState.OUTPUT_AVAILABLE } },
        )
        assertTrue(verdict.mayDeliver)
        assertTrue(verdict.reasons.isEmpty())
        assertTrue(verdict.unconfirmedCalls.isEmpty())
        assertTrue(verdict.replayAllowed)
        assertFalse(verdict.needsUserConfirmation)
    }

    @Test fun blocksOnRevokedGrantPendingFollowUpAndActiveTask() {
        val verdict = reviewBeforeDelivery(
            task = task(status = AgentTaskStatus.RUNNING, followUps = listOf("Wait, change target")),
            currentGrant = { false },
        )
        assertFalse(verdict.mayDeliver)
        assertEquals(
            setOf(
                DeliveryBlockReason.AUTHORIZATION_CHANGED,
                DeliveryBlockReason.TASK_NOT_TERMINAL,
                DeliveryBlockReason.FOLLOW_UP_PENDING,
            ),
            verdict.reasons,
        )
        assertEquals(1, verdict.pendingFollowUpCount)
        assertFalse(verdict.replayAllowed)
    }

    @Test fun preventsReplayOfExecutedOrUnconfirmedWritesAndExposesOpaqueIdsOnly() {
        val erroredWrite = ToolPart(
            id = "call-write-err",
            name = "custom_publish",
            state = ToolState.OUTPUT_ERROR,
            input = "{\"secret\":\"DO_NOT_LEAK\"}",
            errorText = "timeout",
            category = ToolCategory.OTHER,
        )
        val verdict = reviewBeforeDelivery(
            task = task(parts = listOf(erroredWrite, TextPart("t", "Maybe sent"))),
            currentGrant = { true },
            writeTools = setOf("custom_publish"),
        )
        assertFalse(verdict.mayDeliver)
        assertTrue(DeliveryBlockReason.WRITE_UNCONFIRMED in verdict.reasons)
        assertEquals(listOf("call-write-err"), verdict.unconfirmedCalls)
        assertFalse(verdict.replayAllowed)
        assertTrue(verdict.needsUserConfirmation)
        assertFalse(verdict.toString().contains("DO_NOT_LEAK"))
    }

    @Test fun completedWriteAllowsDeliveryWhenVerifiedButNeverReplays() {
        val write = ToolPart("call-write-ok", "write_file", ToolState.OUTPUT_AVAILABLE, category = ToolCategory.EDIT)
        val verdict = reviewBeforeDelivery(
            task = task(parts = listOf(write, TextPart("t", "Saved"))),
            currentGrant = { true },
        )
        assertTrue(verdict.mayDeliver)
        assertFalse(verdict.replayAllowed)
        assertFalse(verdict.needsUserConfirmation)
    }

    @Test fun deniedWriteDoesNotCountAsExecutedWrite() {
        val deniedWrite = ToolPart("call-denied", "write_file", ToolState.OUTPUT_DENIED, category = ToolCategory.EDIT)
        val verdict = reviewBeforeDelivery(
            task = task(parts = listOf(deniedWrite, TextPart("t", "Skipped per request"))),
            currentGrant = { true },
        )
        assertTrue(verdict.mayDeliver)
        assertTrue(verdict.replayAllowed)
        assertTrue(verdict.unconfirmedCalls.isEmpty())
    }

    @Test fun failsClosedOnExceptionsAndPropagatesCancellation() {
        val grantError = reviewBeforeDelivery(
            task = task(),
            currentGrant = { error("revoked store") },
        )
        assertFalse(grantError.mayDeliver)
        assertTrue(DeliveryBlockReason.AUTHORIZATION_CHANGED in grantError.reasons)

        val evidenceError = reviewBeforeDelivery(
            task = task(),
            currentGrant = { true },
            verifyEvidence = { _, _ -> error("evidence store unavailable") },
        )
        assertFalse(evidenceError.mayDeliver)
        assertTrue(DeliveryBlockReason.EVIDENCE_UNVERIFIED in evidenceError.reasons)
        assertTrue(evidenceError.needsUserConfirmation)

        var cancelled = false
        try {
            reviewBeforeDelivery(task = task(), currentGrant = { throw CancellationException("stop") })
        } catch (_: CancellationException) {
            cancelled = true
        }
        assertTrue(cancelled)
    }

    @Test fun blocksStreamingOrPreliminaryReadBeforeDelivery() {
        val partial = ToolPart("call-stream", "read_file", ToolState.OUTPUT_AVAILABLE, preliminary = true, category = ToolCategory.READ)
        val verdict = reviewBeforeDelivery(
            task = task(parts = listOf(partial, TextPart("t", "Partial"))),
            currentGrant = { true },
        )
        assertFalse(verdict.mayDeliver)
        assertTrue(DeliveryBlockReason.EXECUTION_INCOMPLETE in verdict.reasons)
        assertEquals(listOf("call-stream"), verdict.unconfirmedCalls)
        assertTrue(verdict.needsUserConfirmation)
    }
}
