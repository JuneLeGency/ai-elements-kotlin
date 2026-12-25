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
import dev.ai.elements.harness.runtime.QueueBlockReason
import dev.ai.elements.harness.runtime.TaskOutbox
import dev.ai.elements.harness.runtime.TaskPolicy
import dev.ai.elements.harness.runtime.TaskRuntime
import dev.ai.elements.harness.runtime.TaskStore
import dev.ai.elements.harness.runtime.detectResourceWaitCycle
import dev.ai.elements.harness.runtime.diagnoseInterruptedTail
import dev.ai.elements.harness.runtime.reviewBeforeDelivery
import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatEvent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.flow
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

    @Test fun queuePriorityDiagnosticsAndWaitCycleDetectionWorkThroughPublishedCoordinates() = runBlocking<Unit> {
        val cycle = detectResourceWaitCycle(
            heldResources = mapOf("a" to setOf("r1"), "b" to setOf("r2")),
            waitingResources = mapOf("a" to setOf("r2"), "b" to setOf("r1")),
        )
        assertEquals(listOf("a", "b", "a"), cycle)

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val order = mutableListOf<String>()
        val memoryStore = object : TaskStore {
            private var saved: List<AgentTask> = emptyList()
            override suspend fun load(): List<AgentTask> = saved
            override suspend fun save(tasks: List<AgentTask>) { saved = tasks }
        }
        try {
            val runtime = TaskRuntime(scope, memoryStore, maxConcurrent = 1) { task, _ ->
                ChatBackend {
                    flow {
                        synchronized(order) { order += task.agent }
                        if (task.agent == "blocker") {
                            started.complete(Unit)
                            release.await()
                        }
                        emit(ChatEvent.TextDelta("t", "done"))
                        emit(ChatEvent.Finish)
                    }
                }
            }
            runtime.setConversationPriority("vip", 5)
            val blocker = runtime.submit("std", "blocker", "Hold slot")
            started.await()
            val low = runtime.submit("std", "low", "Low priority")
            val high = runtime.submit("vip", "high", "High priority")

            val queue = runtime.queueStatus()
            assertEquals(listOf(high, low), queue.map { it.taskId })
            assertEquals(listOf(QueueBlockReason.GLOBAL_CAPACITY, QueueBlockReason.GLOBAL_CAPACITY), queue.map { it.reason })

            release.complete(Unit)
            for (id in listOf(blocker, high, low)) {
                val runId = runtime.tasks.value.single { it.id == id }.runId
                runtime.await(id, runId)
            }
            assertEquals(listOf("blocker", "high", "low"), order)
        } finally {
            release.complete(Unit)
            scope.cancel()
        }
    }
}
