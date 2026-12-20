package dev.ai.elements.demo.samples

import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.harness.planning.PlanItem
import dev.ai.elements.harness.planning.TaskPlanStore
import dev.ai.elements.harness.planning.TaskStatus
import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.harness.runtime.DeliveryChannel
import dev.ai.elements.harness.runtime.TaskOutbox
import java.io.File

/**
 * Host example for a retained task. Pass the original approved step and its last writer.
 * Reconcile the completed run before starting the next follow-up. Only one host owns
 * the outbox. The destination also checks its receipt key and live authorization.
 */
internal suspend fun checkpointStep(
    directory: File,
    task: AgentTask,
    step: PlanItem,
    expectedWriter: String,
    outbox: TaskOutbox,
    stillCurrent: (AgentTask) -> Boolean,
): Boolean {
    if (step.status != TaskStatus.IN_PROGRESS || task.status != AgentTaskStatus.COMPLETED ||
        task.inlinePending || task.reportedInline || !stillCurrent(task)
    ) return false
    val plan = TaskPlanStore(directory, task.id, task.runId)
    // A retry after a crash between completion and enqueue accepts only this exact result.
    if (!plan.commitStatus(step, expectedWriter, TaskStatus.COMPLETED)) return false
    if (!stillCurrent(task)) return false
    outbox.enqueue(task, setOf(DeliveryChannel.CHAT))
    return true
}
