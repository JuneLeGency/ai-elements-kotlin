package dev.ai.elements.demo

import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.demo.data.ExecutionMode
import dev.ai.elements.demo.ui.budgetResourceLabelRes
import dev.ai.elements.demo.ui.deliveryFailureReasonRes
import dev.ai.elements.demo.ui.detectQueueWaitCycle
import dev.ai.elements.demo.ui.evaluateTaskBudget
import dev.ai.elements.demo.ui.modeBadgeState
import dev.ai.elements.demo.ui.taskFocusOrder
import dev.ai.elements.demo.ui.queueReasonLabelRes
import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.harness.runtime.BudgetResource
import dev.ai.elements.harness.runtime.DeliveryOutcome
import dev.ai.elements.harness.runtime.QueueBlockReason
import dev.ai.elements.harness.runtime.QueuedTaskInfo
import dev.ai.elements.harness.runtime.TaskAttempt
import dev.ai.elements.harness.runtime.TaskPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskDiagnosticsTest {
    @Test fun taskCenterPrioritizesOldDecisionsThenLatestUnreadResult() {
        val task = AgentTask("seen", "c", "run", "agent", "goal", 6, AgentTaskStatus.COMPLETED)
        val tasks = listOf(
            task, task.copy(id = "running", status = AgentTaskStatus.RUNNING),
            task.copy(id = "older", unread = true, finishedAt = 10),
            task.copy(id = "new", unread = true, finishedAt = 20),
            task.copy(id = "approval", status = AgentTaskStatus.WAITING_APPROVAL, createdAt = 3),
            task.copy(id = "question", status = AgentTaskStatus.WAITING_INPUT, createdAt = 1),
        )
        assertEquals(listOf("question", "approval", "new", "older", "running", "seen"),
            taskFocusOrder(tasks).map { it.id })
    }

    @Test fun evaluateTaskBudgetAggregatesAttemptsAndFlagsThresholdWarnings() {
        val policy = TaskPolicy(
            maxTaskMillis = 10_000L,
            maxTaskToolCalls = 10,
            maxTaskTokens = 1_000L,
        )
        val task = AgentTask(
            id = "t1",
            conversationId = "c1",
            runId = "r2",
            agent = "local",
            goal = "Analyze",
            createdAt = 1_000L,
            status = AgentTaskStatus.RUNNING,
            attempts = listOf(
                TaskAttempt("r1", AgentTaskStatus.COMPLETED, queuedAt = 1_000L, startedAt = 1_000L, finishedAt = 5_000L, toolCalls = 4, tokens = 300L),
                TaskAttempt("r2", AgentTaskStatus.RUNNING, queuedAt = 5_000L, startedAt = 5_000L, finishedAt = null, toolCalls = 5, tokens = 500L),
            ),
        )
        val status = evaluateTaskBudget(task, policy, nowMs = 7_000L)
        assertEquals(6_000L, status.elapsedMillis)
        assertEquals(9, status.toolCalls)
        assertEquals(800L, status.tokens)
        assertEquals(
            setOf(BudgetResource.TOOL_CALLS, BudgetResource.TOKENS),
            status.warnings.map { it.resource }.toSet(),
        )
        assertEquals(R.string.budget_resource_tools, budgetResourceLabelRes(BudgetResource.TOOL_CALLS))
        assertEquals(R.string.budget_resource_tokens, budgetResourceLabelRes(BudgetResource.TOKENS))
        assertEquals(R.string.budget_resource_time, budgetResourceLabelRes(BudgetResource.TIME))
    }

    @Test fun evaluateTaskBudgetStaysSilentBelowThresholdAndHandlesNoAttempts() {
        val policy = TaskPolicy(maxTaskMillis = 10_000L, maxTaskToolCalls = 10, maxTaskTokens = 1_000L)
        val empty = AgentTask("t2", "c1", "r1", "local", "New", createdAt = 1L, status = AgentTaskStatus.QUEUED)
        val result = evaluateTaskBudget(empty, policy, nowMs = 5_000L)
        assertEquals(0L, result.elapsedMillis)
        assertEquals(0, result.toolCalls)
        assertEquals(0L, result.tokens)
        assertTrue(result.warnings.isEmpty())
    }

    @Test fun modeBadgeAndDeliveryReasonReflectUrgencyAcrossModes() {
        val running = AgentTask("a", "c1", "r1", "local", "Run", 1L, AgentTaskStatus.RUNNING)
        val approval = AgentTask("b", "c1", "r2", "local", "Approve", 1L, AgentTaskStatus.WAITING_APPROVAL)

        val activeOnly = modeBadgeState(personal = false, ExecutionMode.INLINE, listOf(running), deliveryFailureCount = 0)
        assertFalse(activeOnly.isError)
        assertEquals(0, activeOnly.urgentCount)
        assertTrue(activeOnly.showDot)

        val urgent = modeBadgeState(personal = true, ExecutionMode.AUTO, listOf(running, approval), deliveryFailureCount = 2)
        assertTrue(urgent.isError)
        assertEquals(3, urgent.urgentCount)
        assertFalse(urgent.showDot)

        assertEquals(R.string.delivery_reason_auth, deliveryFailureReasonRes(DeliveryOutcome.AUTHORIZATION_REVOKED))
        assertEquals(R.string.delivery_reason_blocked, deliveryFailureReasonRes(DeliveryOutcome.PERMANENT_FAILURE))
        assertEquals(R.string.delivery_reason_busy, deliveryFailureReasonRes(DeliveryOutcome.PARENT_BUSY))
        assertEquals(R.string.delivery_reason_retries, deliveryFailureReasonRes(DeliveryOutcome.TRANSIENT_FAILURE))
        assertEquals(R.string.queue_reason_ready, queueReasonLabelRes(QueueBlockReason.READY))
        assertEquals(R.string.queue_reason_global, queueReasonLabelRes(QueueBlockReason.GLOBAL_CAPACITY))
        assertEquals(R.string.queue_reason_conversation, queueReasonLabelRes(QueueBlockReason.CONVERSATION_LIMIT))
        assertEquals(R.string.queue_reason_resource, queueReasonLabelRes(QueueBlockReason.RESOURCE_BUSY))
        assertEquals(R.string.queue_reason_stopping, queueReasonLabelRes(QueueBlockReason.STOPPING_REMOTE))
        assertEquals(R.string.queue_reason_policy, queueReasonLabelRes(QueueBlockReason.POLICY_ERROR))
    }

    @Test fun detectQueueWaitCycleFlagsCrossWaitAndIgnoresAcyclicQueues() {
        val cyclic = listOf(
            QueuedTaskInfo("t1", "r1", "c1", 1, QueueBlockReason.RESOURCE_BUSY, listOf("t2"), listOf("res-b")),
            QueuedTaskInfo("t2", "r2", "c2", 2, QueueBlockReason.RESOURCE_BUSY, listOf("t1"), listOf("res-a")),
        )
        assertEquals(
            listOf("t1", "t2", "t1"),
            detectQueueWaitCycle(cyclic, mapOf("t1" to setOf("res-a"), "t2" to setOf("res-b"))),
        )

        val acyclic = listOf(
            QueuedTaskInfo("t2", "r2", "c2", 1, QueueBlockReason.RESOURCE_BUSY, listOf("t1"), listOf("res-a")),
        )
        assertTrue(detectQueueWaitCycle(acyclic, mapOf("t1" to setOf("res-a"))).isEmpty())
        assertTrue(detectQueueWaitCycle(emptyList(), mapOf("t1" to setOf("res-a"))).isEmpty())
    }
}
