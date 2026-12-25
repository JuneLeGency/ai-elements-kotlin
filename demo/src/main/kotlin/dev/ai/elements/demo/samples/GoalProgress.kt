package dev.ai.elements.demo.samples

import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.harness.planning.GoalPlan
import dev.ai.elements.harness.planning.GoalPlanDraft
import dev.ai.elements.harness.planning.GoalReplanResult
import dev.ai.elements.harness.planning.GoalStepState
import dev.ai.elements.harness.planning.PlanItem
import dev.ai.elements.harness.planning.TaskPlanStore
import dev.ai.elements.harness.planning.TaskStatus
import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.harness.runtime.DeliveryChannel
import dev.ai.elements.harness.runtime.DeliveryOutcome
import dev.ai.elements.harness.runtime.TaskOutbox
import dev.ai.elements.harness.runtime.TaskRuntime
import dev.ai.elements.harness.runtime.reviewBeforeDelivery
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

// --8<-- [start:verified-goal]
internal suspend fun startEvidenceReview(
    runtime: TaskRuntime,
    conversationId: String,
    directory: File,
    goalId: String,
    initialWriter: String,
    newRunId: String,
    verify: (step: String, run: String, receipt: String) -> Boolean,
): Boolean {
    runtime.setConversationLimit(conversationId, maxActive = 2, maxQueued = 8)
    val items = listOf(PlanItem("east", "Check east"), PlanItem("west", "Check west"),
        PlanItem("review", "Compare both reports"))
    val plan = GoalPlan(items, mapOf("review" to setOf("east", "west")), verify)
    val store = TaskPlanStore(directory, goalId, newRunId)
    // The host seeded these items once on creation. Never overwrite progress on reopen.
    val step = plan.progress(store).single { it.item.id == "review" }
    return step.state == GoalStepState.READY && plan.claim(store, "review", initialWriter)
}
// --8<-- [end:verified-goal]

/**
 * Combine atomic DAG replanning (`GoalPlan.replan`), pre-delivery review (`reviewBeforeDelivery`),
 * and classified outbox retries (`TaskOutbox.flushClassified`) in a host without coupling modules.
 */
internal suspend fun replanAndDeliver(
    plan: GoalPlan,
    store: TaskPlanStore,
    revisedSteps: List<PlanItem>,
    revisedPrerequisites: Map<String, Set<String>>,
    task: AgentTask,
    outbox: TaskOutbox,
    stillAuthorized: () -> Boolean,
    publish: suspend (AgentTask) -> DeliveryOutcome,
): GoalReplanResult {
    val result = plan.replan(store, revisedSteps, revisedPrerequisites)
    if (!result.applied) return result
    val verdict = reviewBeforeDelivery(task, currentGrant = stillAuthorized)
    if (!verdict.mayDeliver) return result
    outbox.enqueue(task, setOf(DeliveryChannel.CHAT))
    outbox.flushClassified { item ->
        if (item.taskId == task.id && item.runId == task.runId) publish(task)
        else DeliveryOutcome.ACCEPTED
    }
    return result
}

/**
 * Parse a candidate DAG JSON draft, require explicit host approval before promoting it to a
 * [GoalPlan] (or evolving [existing] via [GoalPlanDraft.replanApproved]), and return the outcome.
 */
internal suspend fun approveAndReplanFromDraft(
    draftJson: String,
    existing: GoalPlan,
    store: TaskPlanStore,
    approvedByHost: Boolean,
    verify: (stepId: String, runId: String, reference: String) -> Boolean,
): GoalReplanResult {
    val draft = GoalPlanDraft.parseJson(draftJson, source = "planner")
    return draft.replanApproved(existing, store, approvedByHost = approvedByHost, revisedVerify = verify)
}
