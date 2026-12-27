package dev.ai.elements.demo.samples

import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.harness.planning.prepareGoal
import dev.ai.elements.harness.planning.propose
import dev.ai.elements.harness.planning.GoalPlan
import dev.ai.elements.harness.planning.GoalDispatch
import dev.ai.elements.harness.planning.GoalExecution
import dev.ai.elements.harness.planning.executeReady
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
import dev.ai.elements.harness.runtime.EffectJournal
import dev.ai.elements.harness.runtime.EffectStatus
import dev.ai.elements.harness.runtime.TaskDelivery
import dev.ai.elements.harness.runtime.deliverReconciled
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

// --8<-- [start:effect-delivery]
internal suspend fun deliverExternalReport(
    queue: TaskOutbox,
    effects: EffectJournal,
    current: (TaskDelivery) -> Boolean,
    send: suspend (TaskDelivery, String) -> EffectStatus,
    query: suspend (String) -> EffectStatus,
) = queue.flushClassified { item ->
    item.deliverReconciled(
        journal = effects,
        authorized = { current(item) },
        publish = { claim -> send(item, claim.key) },
        lookup = { claim -> query(claim.key) },
    )
}
// --8<-- [end:effect-delivery]

// --8<-- [start:goal-workflow]
internal suspend fun inspectDocuments(
    store: TaskPlanStore,
    planner: ChatBackend,
    prompt: String,
    authorized: () -> Boolean,
    approve: (GoalPlanDraft) -> Boolean,
    account: suspend (ChatEvent.Usage) -> Unit,
    verify: (String, String, String) -> Boolean,
    findReceipt: suspend (String, String) -> String?,
    approvedReadRetries: Map<String, String>,
    inspect: suspend (GoalDispatch) -> String?,
): GoalExecution {
    val workflow = store.prepareGoal(authorized, approve, verify) {
        planner.propose(prompt, authorized, account) { GoalPlanDraft.parseJson(it, maxSteps = 6) }
    }
    workflow.reconcile(findReceipt)
    return workflow.execute(parallelism = 2, maxSteps = 6,
        approvedReadRetries = approvedReadRetries, worker = inspect)
}
// --8<-- [end:goal-workflow]

// --8<-- [start:parallel-goal]
internal suspend fun executeApprovedSteps(
    graph: GoalPlan,
    plan: TaskPlanStore,
    runtime: TaskRuntime,
    conversationId: String,
    allowed: (String) -> Boolean,
    bind: (GoalDispatch) -> Pair<String, String>,
    approvedReadRetries: Map<String, String> = emptyMap(),
): GoalExecution = graph.executeReady(
    plan, parallelism = 2, maxSteps = 6,
    approvedReadRetries = approvedReadRetries,
    stillAuthorized = allowed,
) { step ->
    // Resolve only step.inputs, using the original account and verified receipt IDs.
    val (agent, prompt) = bind(step)
    check(allowed(step.item.id))
    val id = runtime.submitOnce(conversationId, agent, prompt, "goal-${step.runId}")
    val row = runtime.tasks.value.single { it.id == id }
    val first = row.attempts.first().runId
    val result = runtime.await(id, first) ?: return@executeReady null
    // The graph verifier must independently check the task, run, agent and tool evidence.
    first.takeIf { result.runId == first && result.status == AgentTaskStatus.COMPLETED }
}
// --8<-- [end:parallel-goal]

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
