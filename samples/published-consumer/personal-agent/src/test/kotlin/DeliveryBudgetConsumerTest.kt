package dev.ai.elements.samples.personalagent

import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.TextPart
import dev.ai.elements.core.model.ToolCategory
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.model.ToolState
import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.harness.runtime.BudgetExtensionDecision
import dev.ai.elements.harness.runtime.BudgetLedgerState
import dev.ai.elements.harness.runtime.BudgetResource
import dev.ai.elements.harness.runtime.BudgetWatch
import dev.ai.elements.harness.runtime.DeliveryBlockReason
import dev.ai.elements.harness.runtime.DeliveryChannel
import dev.ai.elements.harness.runtime.DeliveryOutcome
import dev.ai.elements.harness.runtime.InterruptedTailKind
import dev.ai.elements.harness.runtime.TaskOutbox
import dev.ai.elements.harness.runtime.TaskPolicy
import dev.ai.elements.harness.runtime.diagnoseInterruptedTail
import dev.ai.elements.harness.runtime.reviewBeforeDelivery
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DeliveryBudgetConsumerTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun runtimeReviewBudgetRetryAndTailDiagnosticsWorkThroughPublishedCoordinates() = runBlocking<Unit> {
        val write = ToolPart("w1", "publish", ToolState.OUTPUT_ERROR, category = ToolCategory.OTHER)
        val interrupted = AgentTask(
            id = "task-c",
            conversationId = "chat-c",
            runId = "run-c",
            agent = "assistant",
            goal = "Publish update",
            createdAt = 1L,
            status = AgentTaskStatus.INTERRUPTED,
            messages = listOf(
                Message("u", Role.USER, listOf(TextPart("ut", "publish"))),
                Message("a", Role.ASSISTANT, listOf(write)),
            ),
            restartable = true,
        )
        val tail = diagnoseInterruptedTail(interrupted, writeTools = setOf("publish"))
        assertEquals(InterruptedTailKind.TOOL_UNCONFIRMED, tail.kind)
        assertFalse(tail.replaySafe)

        val verdict = reviewBeforeDelivery(
            task = interrupted.copy(status = AgentTaskStatus.COMPLETED, followUps = listOf("Stop")),
            currentGrant = { true },
            writeTools = setOf("publish"),
        )
        assertFalse(verdict.mayDeliver)
        assertTrue(DeliveryBlockReason.WRITE_UNCONFIRMED in verdict.reasons)
        assertTrue(DeliveryBlockReason.FOLLOW_UP_PENDING in verdict.reasons)
        assertFalse(verdict.replayAllowed)

        val watch = BudgetWatch(warningFraction = 0.80, maxToolExtension = 2)
        val ledger = BudgetLedgerState.from("task-c", TaskPolicy(maxTaskToolCalls = 10))
        val (warned, warnings) = watch.evaluate(ledger, "run-c", 0L, 8, 0L)
        assertEquals(listOf(BudgetResource.TOOL_CALLS), warnings.map { it.resource })
        val extended = watch.applyExtension(warned, BudgetExtensionDecision.APPROVED, addToolCalls = 2)
        assertEquals(12, extended.effectiveToolCalls)
        assertTrue(watch.claimWrapUp(extended) { true }.second)

        val outbox = TaskOutbox(java.io.File(temp.root, "outbox.json"))
        val done = interrupted.copy(status = AgentTaskStatus.COMPLETED)
        outbox.enqueue(done, setOf(DeliveryChannel.NOTIFY))
        val pending = outbox.flushClassified(nowMs = 100L, maxAttempts = 2) { DeliveryOutcome.AUTHORIZATION_REVOKED }
        assertTrue(pending.isEmpty())
        assertEquals(DeliveryOutcome.AUTHORIZATION_REVOKED, outbox.failures().single().reason)
    }
}
