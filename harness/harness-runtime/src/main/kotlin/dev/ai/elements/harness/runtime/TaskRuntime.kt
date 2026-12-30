package dev.ai.elements.harness.runtime

import dev.ai.elements.core.agent.currentToolApproval
import dev.ai.elements.core.agent.withDeliveryCheck
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.chat.InputRequest
import dev.ai.elements.core.chat.InputResponse
import dev.ai.elements.core.chat.ToolApprover
import dev.ai.elements.core.chat.ToolDecision
import dev.ai.elements.core.chat.finishStreaming
import dev.ai.elements.core.chat.reduce
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.DataPart
import dev.ai.elements.core.model.ReasoningPart
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.TextPart
import dev.ai.elements.core.model.ToolCategory
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.model.ToolState
import dev.ai.elements.harness.ToolLoopException
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/** One store per runtime. Implementations move I/O off main and replace the whole snapshot atomically. */
interface TaskStore {
    suspend fun load(): List<AgentTask>
    suspend fun save(tasks: List<AgentTask>)
}

/**
 * Leave an assignment in its durable queue while an external resource is unavailable.
 * Return an opaque resource key to wait, null to proceed. Both callbacks run under the runtime
 * lock and must be fast, non-blocking and side-effect free. The host must install the same gate
 * on reopen and call TaskRuntime.restore when readiness changes. Policy errors still fail closed.
 */
fun gatedTaskPolicy(
    policy: (AgentTask) -> TaskPolicy,
    waitingFor: (AgentTask) -> String?,
): (AgentTask) -> TaskPolicy = GatedPolicy(policy, waitingFor, (policy as? GatedPolicy)?.grant)

/**
 * Pin execution to a revocable host grant. Install again on restore. The check must be fast,
 * non-blocking, thread-safe and non-reentrant. Check the persisted recipient and grant generation,
 * not the currently visible screen. The gate composes with [gatedTaskPolicy]. Already dispatched
 * external effects still require reconciliation. Guard the destination separately before delivery.
 */
fun guardedTaskPolicy(
    policy: (AgentTask) -> TaskPolicy,
    currentGrant: (AgentTask) -> Boolean,
): (AgentTask) -> TaskPolicy {
    val existing = policy as? GatedPolicy
    return GatedPolicy(policy, existing?.waitingFor ?: { null }, { task ->
        existing?.grant?.invoke(task) != false && currentGrant(task)
    })
}

/** Host-owned review for trusted local read calls. All other categories remain individual. */
enum class ReadReview { AUTOMATIC, GROUP, INDIVIDUAL }

/**
 * Opt in to read review. Check tool provenance, arguments, recipient and current authorization.
 * The callback runs under the queue lock and must be fast, non-blocking and side-effect free.
 * GROUP allows explicit group or bounded run consent. INDIVIDUAL forbids both.
 */
fun reviewedTaskPolicy(
    policy: (AgentTask) -> TaskPolicy,
    review: (AgentTask, ToolPart) -> ReadReview,
): (AgentTask) -> TaskPolicy {
    val existing = policy as? GatedPolicy
    require(existing?.review == null)
    return GatedPolicy(policy, existing?.waitingFor ?: { null }, existing?.grant, review)
}

/**
 * Require a non-blank text delta after the last tool event for answer-producing tasks.
 * [required] receives the admitted task and the collected reply, so a host can exempt
 * file-only or structured outputs. Reinstall on restore. Does not retry a call, verify
 * claims or replace side-effect reconciliation. Missing answers fail with [RunFailure.EMPTY_REPLY].
 */
fun finalTextTaskPolicy(
    policy: (AgentTask) -> TaskPolicy,
    required: (AgentTask, Message) -> Boolean = { _, _ -> true },
): (AgentTask) -> TaskPolicy {
    val existing = policy as? GatedPolicy
    require(existing?.requiresFinalText == null)
    return GatedPolicy(policy, existing?.waitingFor ?: { null }, existing?.grant, requiresFinalText = required)
}

internal class GatedPolicy(
    val policy: (AgentTask) -> TaskPolicy,
    val waitingFor: (AgentTask) -> String?,
    val grant: ((AgentTask) -> Boolean)?,
    val review: ((AgentTask, ToolPart) -> ReadReview)? = (policy as? GatedPolicy)?.review,
    val requiresFinalText: ((AgentTask, Message) -> Boolean)? = (policy as? GatedPolicy)?.requiresFinalText,
) : (AgentTask) -> TaskPolicy {
    override fun invoke(task: AgentTask): TaskPolicy {
        check(grant?.invoke(task) != false) { "Task authorization changed" }
        return policy(task)
    }
}

/**
 * Runs detached conversations on the host's [scope]. Use a long-lived scope (e.g. an application
 * or service scope), independent of the screen collecting [tasks]. [backend] chooses the agent,
 * model and isolated capabilities for each run. It must use the supplied approver.
 *
 * A task owns its history. Each follow-up gets a fresh run ID, so actions from a previous turn
 * cannot target its successor. Bounded FIFO admission includes tasks waiting for a person.
 * Closing a collector never cancels a task. The host controls Android process lifetime.
 *
 * Store failures on a command propagate to its caller. For failures in background work observe
 * [storageError] and call [restore] to retry the pending write before admitting more work.
 * [policy] runs during admission and must be quick and deterministic. [onRunFinished] is an
 * optional observer of executed runs, isolated from dispatch and free of transcript content.
 * [canReconnect] opts into status-only recovery for a checkpoint with remote task metadata.
 * Only return true when [backend] can look up that task without issuing a new request. The
 * factory receives the checkpoint, and its stream receives an empty history on reattachment.
 * [cancelRemote] must return true only on confirmed remote cancellation. It executes outside
 * the admission lock so other work and terminal events can still progress while polling.
 */
class TaskRuntime(
    private val scope: CoroutineScope,
    private val store: TaskStore,
    private val maxConcurrent: Int = 2,
    private val policy: (AgentTask) -> TaskPolicy = { TaskPolicy() },
    private val onRunFinished: (RunMetrics) -> Unit = {},
    private val canReconnect: (AgentTask) -> Boolean = { false },
    private val cancelRemote: (suspend (AgentTask) -> Boolean)? = null,
    private val backend: (AgentTask, ToolApprover) -> ChatBackend,
) {
    init {
        require(maxConcurrent > 0) { "maxConcurrent must be positive" }
    }

    private val lock = Mutex()
    private val active = mutableMapOf<String, Run>()
    private val scopeLabels = MutableStateFlow<Map<TaskDependency, String>>(emptyMap())

    /** Live host-defined scopes only. Never restored from decision receipts. */
    val approvalScopes: StateFlow<Map<TaskDependency, String>> = scopeLabels.asStateFlow()

    private class Grant(
        val tool: String, val category: dev.ai.elements.core.model.ToolCategory, val label: String, var remaining: Int,
        val scopeOf: (AgentTask, ToolPart) -> String?,
    ) {
        fun matches(task: AgentTask, call: ToolPart): Boolean {
            if (remaining <= 0 || call.name != tool || call.category != category) return false
            return try { scopeOf(task, call) == label }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { false }
        }
    }
    private class ConversationLimit(val active: Int?, val queued: Int?)
    private val conversationLimits = mutableMapOf<String, ConversationLimit>()
    private val conversationPriorities = mutableMapOf<String, Int>()
    private val capacities = mutableMapOf<String, Int>()

    /** Shared keys default to exclusive. Change limits as a group without preempting active work.
     * A zero limit suspends new admissions. Reapply host settings on startup. */
    suspend fun setResourceCapacities(limits: Map<String, Int>) {
        val snapshot = limits.toMap()
        require(snapshot.all { (key, count) -> key.isNotBlank() && count >= 0 })
        lock.withLock {
            capacities.clear()
            capacities.putAll(snapshot)
            if (loaded) withContext(NonCancellable) { drain() }
        }
    }

    private fun capacity(resource: String) = capacities[resource] ?: 1
    private var coalesceFollowUpsEnabled = false
    private val stoppingRemote = mutableSetOf<Pair<String, String>>()
    private val waiters = mutableMapOf<Pair<String, String>, CompletableDeferred<AgentTask>>()
    private var loaded = false
    private val snapshots = MutableStateFlow<List<AgentTask>>(emptyList())
    private val storeFailure = MutableStateFlow<String?>(null)
    val tasks: StateFlow<List<AgentTask>> = snapshots.asStateFlow()
    val storageError: StateFlow<String?> = storeFailure.asStateFlow()

    /**
     * Re-admit unstarted work once. An executing run may already have changed the outside world.
     * Preserve its evidence as interrupted instead of silently replaying it or accepting stale input.
     */
    suspend fun restore() = command {
        if (storeFailure.value != null) save(snapshots.value)
    }

    /**
     * Limit active runs in one parent conversation, including tasks awaiting a person.
     * [maxQueued] bounds admission of new assignments when this many tasks are already
     * queued. A full queue rejects new submissions with [IllegalStateException] before
     * persistence. Retained occurrence retries, observation of existing remote work,
     * follow-ups and recovery are not new assignments.
     *
     * The global cap and resource checks still apply. Lowering limits never interrupts
     * work. Null disables a limit. Install host limits before [restore] on each startup.
     */
    suspend fun setConversationLimit(conversationId: String, maxActive: Int?, maxQueued: Int? = null) {
        require(conversationId.isNotBlank() && (maxActive == null || maxActive > 0) &&
            (maxQueued == null || maxQueued > 0))
        lock.withLock {
            if (maxActive == null && maxQueued == null) conversationLimits.remove(conversationId)
            else conversationLimits[conversationId] = ConversationLimit(maxActive, maxQueued)
            if (loaded) withContext(NonCancellable) { drain() }
        }
    }

    /**
     * Set a scheduling priority for [conversationId] (default `0`; higher runs first among
     * ready queued tasks while keeping FIFO tie-breaking for equal priorities). Existing active
     * runs are never preempted. Call before [restore] on startup when using custom priorities.
     */
    suspend fun setConversationPriority(conversationId: String, priority: Int) {
        require(conversationId.isNotBlank())
        lock.withLock {
            if (priority == 0) conversationPriorities.remove(conversationId)
            else conversationPriorities[conversationId] = priority
            if (loaded) withContext(NonCancellable) { drain() }
        }
    }

    /**
     * When enabled, multiple pending [AgentTask.followUps] waiting when a turn completes are
     * merged via [formatCoalescedFollowUps] into one single re-check turn instead of running
     * separate sequential turns. Disabled by default to preserve existing per-message behavior.
     */
    suspend fun setCoalesceFollowUps(enabled: Boolean) {
        lock.withLock {
            coalesceFollowUpsEnabled = enabled
        }
    }

    private fun orderedQueued(): List<AgentTask> {
        val queued = snapshots.value.filter { it.status == AgentTaskStatus.QUEUED }
        if (conversationPriorities.isEmpty() || queued.size <= 1) return queued
        return queued.withIndex()
            .sortedWith(compareByDescending<IndexedValue<AgentTask>> { conversationPriorities[it.value.conversationId] ?: 0 }
                .thenBy { it.index })
            .map { it.value }
    }

    /**
     * Read-only FIFO snapshot explaining each `QUEUED` task's queue position and current blocker
     * (global capacity, per-conversation cap, exclusive resource contention, remote cancellation,
     * or policy failure). Payload-free and mirrors [nextReady] reservation semantics without
     * mutating state or triggering admission.
     */
    suspend fun queueStatus(): List<QueuedTaskInfo> = lock.withLock {
        val reservedBy = mutableMapOf<String, MutableList<String>>()
        for ((id, run) in active) {
            for (resource in run.limits.resources) {
                reservedBy.getOrPut(resource) { mutableListOf() }.add(id)
            }
        }
        val activePerConv = active.values.groupingBy { it.conversationId }.eachCount()
        val globalFull = active.size >= maxConcurrent
        val result = mutableListOf<QueuedTaskInfo>()
        var position = 0
        for (task in orderedQueued()) {
            position += 1
            if ((task.id to task.runId) in stoppingRemote) {
                result += QueuedTaskInfo(
                    taskId = task.id,
                    runId = task.runId,
                    conversationId = task.conversationId,
                    position = position,
                    reason = QueueBlockReason.STOPPING_REMOTE,
                    blockedByTaskIds = emptyList(),
                    waitingForResources = emptyList(),
                )
                continue
            }
            var waiting: String? = null
            val limits = runCatching {
                val selected = policy(task)
                waiting = (policy as? GatedPolicy)?.waitingFor?.invoke(task)
                selected
            }.getOrNull()
            if (limits == null) {
                result += QueuedTaskInfo(
                    taskId = task.id,
                    runId = task.runId,
                    conversationId = task.conversationId,
                    position = position,
                    reason = QueueBlockReason.POLICY_ERROR,
                    blockedByTaskIds = emptyList(),
                    waitingForResources = emptyList(),
                )
                continue
            }
            if (waiting != null) {
                result += QueuedTaskInfo(task.id, task.runId, task.conversationId, position,
                    QueueBlockReason.RESOURCE_BUSY, emptyList(), listOfNotNull(waiting))
                continue
            }
            val convLimit = conversationLimits[task.conversationId]?.active
            val convCount = activePerConv[task.conversationId] ?: 0
            val convFull = convLimit != null && convCount >= convLimit
            val conflictingResources = limits.resources.filter { reservedBy[it].orEmpty().size >= capacity(it) }.sorted()
            val blockers = conflictingResources.flatMap { reservedBy[it].orEmpty() }.distinct()
            val reason = when {
                convFull -> QueueBlockReason.CONVERSATION_LIMIT
                conflictingResources.isNotEmpty() || task.id in active -> QueueBlockReason.RESOURCE_BUSY
                globalFull -> QueueBlockReason.GLOBAL_CAPACITY
                else -> QueueBlockReason.READY
            }
            result += QueuedTaskInfo(
                taskId = task.id,
                runId = task.runId,
                conversationId = task.conversationId,
                position = position,
                reason = reason,
                blockedByTaskIds = when {
                    reason == QueueBlockReason.RESOURCE_BUSY && blockers.isNotEmpty() -> blockers
                    reason == QueueBlockReason.RESOURCE_BUSY && task.id in active -> listOf(task.id)
                    else -> emptyList()
                },
                waitingForResources = if (reason == QueueBlockReason.RESOURCE_BUSY) conflictingResources else emptyList(),
            )
            // Mirror nextReady(): only non-conversation-capped tasks reserve resources ahead of later work.
            if (!convFull) {
                for (resource in limits.resources) {
                    reservedBy.getOrPut(resource) { mutableListOf() }.add(task.id)
                }
            }
        }
        result
    }

    /** Returns the durable task ID. The agent's response arrives separately in [tasks]. */
    suspend fun submit(conversationId: String, agent: String, goal: String): String =
        command { enqueue(newId(), conversationId, agent, goal).id }

    /**
     * Correlate the first user message with a host-generated ID in the same admission write.
     * The ID is a display correlation key, never an authorization or deduplication token.
     * Use a unique opaque ID without personal data. Context follows [submitWithContext].
     */
    suspend fun submitFromMessage(
        conversationId: String, agent: String, goal: String, messageId: String, context: List<DataPart> = emptyList(),
    ): String = command {
        require(messageId.isNotBlank() && messageId.length <= 128 && messageId.none(Char::isISOControl))
        enqueue(newId(), conversationId, agent, goal, context = context.toList(), messageId = messageId).id
    }

    /**
     * Admit an explicit, host-authorized context snapshot with the first user turn in one save.
     * [goal] stays suitable for display. Context is retained in task history like the prompt.
     * Hosts control source validation, size, redaction and the receiving backend.
     */
    suspend fun submitWithContext(
        conversationId: String, agent: String, goal: String, context: List<DataPart>,
    ): String = command {
        val parts = context.toList()
        require(parts.isNotEmpty())
        enqueue(newId(), conversationId, agent, goal, context = parts).id
    }

    /**
     * Observe existing external work without submitting another user prompt. The trusted host
     * adapter must verify ownership and derive a stable [Message.id] from endpoint, remote task
     * and context. [canReconnect] validates the metadata for the selected [agent]. The receipt
     * belongs to one parent while retained, even if another chat tries to import it.
     */
    suspend fun attach(conversationId: String, agent: String, label: String, receipt: Message): String = command {
        require(conversationId.isNotBlank() && agent.isNotBlank() && label.isNotBlank())
        require(receipt.role == Role.ASSISTANT && receipt.id.isNotBlank() && receipt.hasReceiptMetadata() &&
            receipt.parts.isEmpty() && receipt.usage == null && receipt.alternatives.isEmpty()
        ) { "Expected a metadata-only assistant receipt" }
        val key = "attach:${agent.length}:$agent${receipt.id}"
        val id = UUID.nameUUIDFromBytes(key.toByteArray()).toString()
        val task = newTask(id, conversationId, agent, label, receipt)
        require(mayReconnect(task)) { "The selected agent cannot verify this receipt" }
        if (retained(id, conversationId) == null) save(snapshots.value + task)
        id
    }

    /** One durable assignment per host message. The initial receipt never follows later runs. */
    internal suspend fun admitMessage(
        conversationId: String, agent: String, message: Message, allowed: () -> Boolean,
    ): TaskDependency? = command {
        require(message.role == Role.USER && message.parts.all { it is TextPart } && message.text.isNotBlank())
        require(message.id.isNotBlank() && message.id.length <= 256 && message.id.none(Char::isISOControl))
        if (!allowed()) return@command null
        val key = "chat-message-v1:${conversationId.length}:$conversationId${message.id}"
        val id = UUID.nameUUIDFromBytes(key.toByteArray(Charsets.UTF_8)).toString()
        val row = enqueue(id, conversationId, agent, message.text)
        val first = row.messages.firstOrNull()
        check(first?.role == Role.USER && first.text == message.text) { "Message ID belongs to a different assignment" }
        TaskDependency(row.id, row.attempts.first().runId)
    }

    /** Serialize sibling admission and retries with the same snapshot that starts workers. */
    internal suspend fun admitDelegation(
        conversationId: String, origin: Message, siblings: MutableSet<String>,
        agent: String, goal: String, limit: Int, allowed: () -> Boolean,
    ): Pair<TaskDependency, Boolean> = command {
        require(origin.role == Role.USER && origin.id.isNotBlank() && origin.id.length <= 256 &&
            origin.id.none(Char::isISOControl))
        check(allowed()) { "Delegation unavailable" }
        // Slot identity is independent of tool-call IDs, call order on retry and private goal text.
        val prefix = "model-delegation-v1:${conversationId.length}:$conversationId${origin.id.length}:${origin.id}:"
        val slots = List(MAX_DELEGATIONS) { UUID.nameUUIDFromBytes("$prefix$it".toByteArray()).toString() }
        val existing = snapshots.value.filter { it.id in slots }
        check(existing.all { it.conversationId == conversationId }) { "Delegation unavailable" }
        val same = existing.filter { row ->
            row.agent == agent && row.messages.firstOrNull()?.let { it.role == Role.USER && it.text == goal } == true
        }
        if (same.isNotEmpty()) {
            val previous = same.single()
            retained(previous.id, conversationId)
            return@command TaskDependency(previous.id, previous.attempts.first().runId) to true
        }
        // A new collection cannot add a paraphrased or rerouted operation to a retained plan.
        check(existing.all { it.id in siblings }) { "Assignment changed. Ask for a new user message." }
        check(siblings.size < limit) { "Delegation limit reached." }
        val id = slots.first { it !in siblings && existing.none { row -> row.id == it } }
        val task = enqueue(id, conversationId, agent, goal)
        siblings += id
        TaskDependency(task.id, task.runId) to false
    }

    /** Register the original turn's receipt before even a synchronous backend may start. */
    internal suspend fun dispatch(
        conversationId: String, agent: String, goal: String, waitForInline: Boolean = false,
    ): Pair<AgentTask, Deferred<AgentTask>> =
        command {
            val task = enqueue(newId(), conversationId, agent, goal, waitForInline)
            task to receipt(task)
        }

    /** Resolve the race between the parent's inline answer and a background completion alert. */
    internal suspend fun finishInline(taskId: String, runId: String, reported: Boolean) = command {
        val task = snapshots.value.find { it.id == taskId } ?: return@command
        val sameRun = task.runId == runId
        if (sameRun && !task.inlinePending) return@command
        val attempts = if (!reported) task.attempts else task.attempts.map {
            if (it.runId == runId && it.status == AgentTaskStatus.COMPLETED) it.copy(reportedInline = true) else it
        }
        val next = if (!sameRun) task.copy(attempts = attempts) else {
            val completed = task.status == AgentTaskStatus.COMPLETED
            task.copy(
                inlinePending = false, reportedInline = completed && reported, attempts = attempts,
                unread = if (completed) !reported else task.unread,
            )
        }
        if (next != task) checkpoint(replace(next))
    }

    /**
     * Deduplicate a trigger occurrence within its conversation, including across restarts.
     * Retries return the retained task ID only for its original agent. Use a new occurrence
     * for the next scheduled window, even if its text is identical.
     */
    suspend fun submitOnce(conversationId: String, agent: String, goal: String, occurrenceId: String): String {
        require(occurrenceId.isNotBlank())
        val key = "${conversationId.length}:$conversationId$occurrenceId"
        return command { enqueue(UUID.nameUUIDFromBytes(key.toByteArray()).toString(), conversationId, agent, goal).id }
    }

    /**
     * Atomically admit a bounded multi-stage occurrence. The pure [build] callback runs under
     * the queue lock, in order, and receives earlier assignments so the host can pin their runs
     * in its private routing key. Install a gated policy to enforce readiness and acceptance.
     * No backend starts before the entire snapshot commits. A retained occurrence can be
     * retried with the same specification, but missing stages are never silently recreated.
     * [repairOf] optionally acknowledges an exact failed run in this same commit.
     */
    suspend fun submitStagesOnce(
        conversationId: String,
        occurrenceId: String,
        count: Int,
        repairOf: TaskDependency? = null,
        build: (index: Int, earlier: List<AgentTask>) -> TaskStage,
    ): List<TaskDependency> = command {
        require(conversationId.isNotBlank() && occurrenceId.isNotBlank() && count in 1..16)
        val prefix = "stages:${conversationId.length}:$conversationId:${occurrenceId.length}:$occurrenceId:"
        val ids = List(16) { UUID.nameUUIDFromBytes("$prefix$it".toByteArray()).toString() }
        val present = snapshots.value.filter { it.id in ids }.associateBy { it.id }
        if (present.isNotEmpty()) {
            check(present.keys == ids.take(count).toSet()) { "Incomplete or changed stage set" }
        } else {
            conversationLimits[conversationId]?.queued?.let { limit ->
                val queued = snapshots.value.count { it.conversationId == conversationId && it.status == AgentTaskStatus.QUEUED }
                check(count <= limit - queued) { "Not enough room for all stages" }
            }
        }
        val stages = mutableListOf<AgentTask>()
        repeat(count) { index ->
            val spec = build(index, stages.toList())
            val old = present[ids[index]]
            if (old != null) {
                check(old.conversationId == conversationId && old.agent == spec.agent && old.goal == spec.goal) {
                    "Stage no longer matches the confirmed occurrence"
                }
                stages += old
            } else {
                stages += newTask(ids[index], conversationId, spec.agent, spec.goal, userMessage(spec.goal))
            }
        }
        if (present.isEmpty()) {
            val base = if (repairOf == null) snapshots.value else {
                val previous = requireNotNull(find(repairOf.taskId, repairOf.runId))
                require(previous.conversationId == conversationId && previous.status == AgentTaskStatus.FAILED)
                replace(previous.copy(unread = false))
            }
            save(base + stages)
        }
        stages.map { TaskDependency(it.id, it.runId) }
    }

    private suspend fun enqueue(
        id: String, conversationId: String, agent: String, goal: String, waitForInline: Boolean = false,
        context: List<DataPart> = emptyList(), messageId: String? = null,
    ): AgentTask {
        require(context.all { it.name == DataPart.MODEL_CONTEXT && it.id.isNotBlank() })
        require(context.distinctBy { it.id }.size == context.size)
        require(conversationId.isNotBlank() && agent.isNotBlank() && goal.isNotBlank())
        retained(id, conversationId)?.let {
            // Keep old occurrence IDs stable. A new executor must neither see the old
            // report nor dispatch a second operation under the same occurrence.
            require(it.agent == agent) { "Occurrence belongs to another agent" }
            return it
        }
        conversationLimits[conversationId]?.queued?.let { limit ->
            check(snapshots.value.count { it.conversationId == conversationId && it.status == AgentTaskStatus.QUEUED } < limit) {
                "This conversation's task queue is full."
            }
        }
        val first = userMessage(goal).let { if (messageId == null) it else it.copy(id = messageId) }
        val task = newTask(id, conversationId, agent, goal,
            if (context.isEmpty()) first else first.copy(parts = first.parts + context), waitForInline)
        save(snapshots.value + task)
        return task
    }

    private suspend fun retained(id: String, conversationId: String): AgentTask? {
        val task = snapshots.value.firstOrNull { it.id == id } ?: return null
        require(task.conversationId == conversationId) { "Task belongs to another conversation" }
        // A retry after an admission checkpoint failed must be able to unstick this queue.
        if (storeFailure.value != null) save(snapshots.value)
        return task
    }

    private fun newTask(
        id: String, conversationId: String, agent: String, goal: String, first: Message, waitForInline: Boolean = false,
    ): AgentTask {
        val runId = newId()
        val now = System.currentTimeMillis()
        return AgentTask(
            id = id, conversationId = conversationId, runId = runId, agent = agent,
            goal = goal, createdAt = now, messages = listOf(first), inlinePending = waitForInline,
            attempts = listOf(TaskAttempt(runId, AgentTaskStatus.QUEUED, now)),
        )
    }

    private fun receipt(task: AgentTask) =
        waiters.getOrPut(task.id to task.runId) { CompletableDeferred() }

    /**
     * Wait for this specific turn, even if a follow-up starts before the caller resumes.
     * Timeout or cancellation of the waiter leaves execution alone. Returns null if the run
     * was already superseded or removed before the wait began.
     */
    suspend fun await(taskId: String, runId: String): AgentTask? {
        val result = command {
            val task = find(taskId, runId) ?: return@command null
            if (!task.isActive) return@command CompletableDeferred(task)
            receipt(task)
        }
        if (result == null) return null
        // An owner can disappear with unstarted jobs still in the queue. Leave them on disk
        // for recovery and release callers that would otherwise wait on a dead runtime.
        val owner = scope.coroutineContext[Job]?.invokeOnCompletion { result.cancel() }
        try {
            return result.await()
        } finally {
            owner?.dispose()
        }
    }

    /** Reattach to an existing remote task after a failed poll. Never replay the user prompt. */
    suspend fun reconnect(taskId: String, runId: String): Boolean = command {
        val task = find(taskId, runId) ?: return@command false
        if (task.status != AgentTaskStatus.FAILED && task.status != AgentTaskStatus.INTERRUPTED) return@command false
        if (!mayReconnect(task)) return@command false
        save(atTail(task.nextAttempt()))
        true
    }

    /**
     * Continue with unconsumed follow-ups only. The failed prompt and partial response remain
     * visible locally but are excluded from the backend's history, including on later turns.
     */
    suspend fun resumeFollowUps(taskId: String, runId: String): Boolean = command {
        val task = find(taskId, runId) ?: return@command false
        if (!task.canResume || task.followUps.isEmpty()) return@command false
        val first = task.followUps.first()
        val rest = task.followUps.drop(1)
        if (task.unstartedFollowUp() == first) {
            // The original history already ends with this prompt. No backend saw it.
            save(atTail(task.nextAttempt().copy(followUps = rest)))
        } else {
            val isolated = task.copy(historyStart = task.messages.size)
            save(enqueueTurn(isolated, first, rest))
        }
        true
    }

    /**
     * Like [resumeFollowUps], but merges multiple unconsumed follow-ups into one single re-check
     * turn via [formatCoalescedFollowUps] when no unstarted follow-up prompt is already queued in
     * `messages`.
     */
    suspend fun resumeFollowUpsCoalesced(taskId: String, runId: String): Boolean = command {
        val task = find(taskId, runId) ?: return@command false
        if (!task.canResume || task.followUps.isEmpty()) return@command false
        val first = task.followUps.first()
        val rest = task.followUps.drop(1)
        if (task.unstartedFollowUp() == first) {
            save(atTail(task.nextAttempt().copy(followUps = rest)))
        } else {
            val pending = task.followUps.map(String::trim).filter(String::isNotEmpty)
            if (pending.isEmpty()) return@command false
            val isolated = task.copy(historyStart = task.messages.size)
            save(enqueueTurn(isolated, formatCoalescedFollowUps(pending), emptyList()))
        }
        true
    }

    private fun AgentTask.unstartedFollowUp(): String? {
        val attempt = currentAttempt()
        if (attempts.size < 2 || attempt.startedAt != null || attempt.restartedFrom != null) return null
        return messages.lastOrNull()?.takeIf { it.role == Role.USER }?.text?.takeIf { it.isNotBlank() }
    }

    /**
     * Explicitly reconstruct a safe local turn. No previous approval, edited arguments or
     * answer is supplied to the backend. The new attempt must request fresh permission.
     */
    suspend fun restart(taskId: String, runId: String): Boolean = command {
        val task = find(taskId, runId) ?: return@command false
        if (!task.canResume || !task.restartable) return@command false
        // The assigned account or grant may have been removed while the process was gone.
        val restartAllowed = try {
            policy(task).allowLocalRestart
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
        if (!restartAllowed || mayReconnect(task)) return@command false
        val prompt = task.messages.lastOrNull { it.role == Role.USER } ?: return@command false
        val queued = task.nextAttempt(restartedFrom = runId).copy(
            historyStart = task.messages.size,
            messages = task.messages + prompt.copy(id = newId(), createdAt = System.currentTimeMillis()),
        )
        save(atTail(queued))
        true
    }

    private val AgentTask.canResume: Boolean
        get() = status == AgentTaskStatus.INTERRUPTED || status == AgentTaskStatus.FAILED

    /**
     * Append a turn to this task, never inject into a running tool. On success the next
     * turn joins the end of the ready queue. Failure and cancellation stop automatic follow-up.
     */
    suspend fun followUp(taskId: String, runId: String, text: String): Boolean = command {
        val task = find(taskId, runId) ?: return@command false
        if (text.isBlank()) return@command false
        when {
            task.isActive -> save(replace(task.copy(followUps = task.followUps + text)))
            task.status == AgentTaskStatus.COMPLETED -> save(enqueueTurn(task, text))
            else -> return@command false
        }
        true
    }

    /**
     * Replace a local goal after host confirmation of this exact snapshot. A fresh run starts
     * with only the new prompt. Prior receipts and cumulative budgets stay with the task.
     * Requires a restart-safe host. Never supersede a remote operation, an uncertain write,
     * a pending follow-up or a request that changed while the host was confirming it.
     */
    suspend fun reviseGoal(
        expected: AgentTask,
        goal: String,
        allowed: (AgentTask) -> Boolean,
    ): Boolean = command {
        val task = find(expected.id, expected.runId) ?: return@command false
        val text = goal.trim()
        if (text.isEmpty() || text == task.goal.trim() || task.conversationId != expected.conversationId ||
            task.agent != expected.agent || task.goal != expected.goal || task.status != expected.status ||
            task.approvalId != expected.approvalId || task.input?.id != expected.input?.id ||
            task.currentAttempt().decisions != expected.currentAttempt().decisions ||
            task.followUps.isNotEmpty() || task.inlinePending || task.id to task.runId in stoppingRemote ||
            task.status == AgentTaskStatus.CANCELLED || mayReconnect(task) ||
            task.messages.lastOrNull()?.hasReceiptMetadata() == true
        ) return@command false
        val limits = policy(task)
        if (!limits.allowLocalRestart || limits.confirmRemoteCancel) return@command false
        if (task.status == AgentTaskStatus.COMPLETED && !reviewBeforeDelivery(task, { true }).mayDeliver) return@command false
        val queued = task.status == AgentTaskStatus.QUEUED
        if (queued && task.messages.lastOrNull()?.role != Role.USER) return@command false
        if (!queued && task.status != AgentTaskStatus.COMPLETED && !task.restartable) return@command false
        if (!queued && conversationLimits[task.conversationId]?.queued?.let { cap ->
                snapshots.value.count { it.conversationId == task.conversationId && it.status == AgentTaskStatus.QUEUED } >= cap
            } == true) return@command false
        val running = if (task.isActive && !queued) active[task.id] ?: return@command false else null
        if (running != null && (!running.limits.allowLocalRestart || running.limits.confirmRemoteCancel ||
                !running.hasExecutionGrant())) return@command false
        val prior = if (task.isActive) (running?.accountForRevision(task) ?: task).ended(AgentTaskStatus.CANCELLED) else task
        val revised = prior.nextAttempt().copy(
            goal = text, messages = prior.messages + userMessage(text), historyStart = prior.messages.size,
        )
        if (!allowed(task)) return@command false
        // One durable transition. On storage failure the original waiter remains live.
        save(atTail(revised))
        running?.job?.cancel()
        if (task.isActive) settle(prior)
        true
    }

    /** Revoke pending decisions and cancel the backend. Capacity returns only after cleanup. */
    suspend fun cancel(taskId: String, runId: String): Boolean {
        val hook = cancelRemote
        val key = taskId to runId
        var remote: AgentTask? = null
        val stopped = command {
            val task = find(taskId, runId)?.takeIf { it.isActive } ?: return@command false
            if (hook != null && mayReconnect(task)) {
                if (stoppingRemote.add(key)) remote = task
                return@command false
            }
            // Consent can already be committed while the first receipt is still in flight.
            // Removing a configured endpoint must not turn an issued handoff into a local stop.
            val managed = active[task.id]?.limits?.confirmRemoteCancel == true
            val accepted = task.currentAttempt().decisions.any { it.outcome in setOf("INPUT_ACCEPTED", "APPROVED", "APPROVED_SCOPE", "GROUP_APPROVED", "AUTO_APPROVED") }
            val receipt = task.messages.lastOrNull()?.let { it.role == Role.ASSISTANT && it.hasReceiptMetadata() } == true
            val attached = task.messages.firstOrNull()?.role == Role.ASSISTANT
            if ((managed && (accepted || receipt)) || (attached && receipt) ||
                (hook != null && receipt && task.status == AgentTaskStatus.QUEUED)
            ) return@command false
            cancelLocally(task)
            true
        }
        val request = remote ?: return stopped
        try {
            if (!requireNotNull(hook)(request)) return false
            return command {
                val current = find(taskId, runId) ?: return@command false
                // A final poll can observe remote cancellation as an in-band error before
                // the authoritative acknowledgement arrives. Preserve any successful result.
                if (current.status == AgentTaskStatus.FAILED) {
                    save(replace(current.ended(AgentTaskStatus.CANCELLED).copy(error = null)))
                } else {
                    if (!current.isActive) return@command false
                    cancelLocally(current)
                }
                true
            }
        } finally {
            withContext(NonCancellable) {
                lock.withLock {
                    stoppingRemote.remove(key)
                    drain()
                }
            }
        }
    }

    private suspend fun cancelLocally(task: AgentTask) {
        val cancelled = task.ended(AgentTaskStatus.CANCELLED)
        if (task.status == AgentTaskStatus.QUEUED) {
            // An uncommitted cancellation would still be eligible for replay on restart.
            save(replace(cancelled))
            settle(cancelled)
        } else {
            // A slow or unavailable disk must not prevent stopping an executing tool.
            active.getValue(task.id).job.cancel()
            snapshots.value = replace(cancelled)
            settle(cancelled)
            save(snapshots.value)
        }
    }

    /** Resolve one matching live tool call. Stale and duplicate actions return false. */
    suspend fun decide(taskId: String, runId: String, approvalId: String, decision: ToolDecision): Boolean =
        decideChecked(taskId, runId, approvalId, decision) { true }

    /** A single unedited approval or denial. Recheck the live parent and recipient grant at commit. */
    suspend fun decideFromParent(
        request: TaskInteraction, approved: Boolean, allowed: (AgentTask) -> Boolean,
    ): Boolean = decideChecked(request.taskId, request.runId, request.requestId, ToolDecision(approved)) {
        request.matches(it) && allowed(it) && (!approved || matchesPendingCall(it))
    }

    private fun matchesPendingCall(task: AgentTask): Boolean {
        val displayed = task.pendingApprovalParts()
        if (displayed.size > 1) return false
        // Custom backends can request a decision without using the local tool loop.
        val proposed = active[task.id]?.approvalCall ?: return true
        return displayed.singleOrNull()?.matchesProposal(proposed) == true
    }

    private fun ToolPart.matchesProposal(call: ToolPart): Boolean =
        id == call.id && name == call.name && input == call.input && location == call.location &&
            category == call.category && kind == call.kind && source == call.source && title == call.title &&
            state == ToolState.APPROVAL_REQUESTED

    private fun reviewRead(task: AgentTask, call: ToolPart): ReadReview? {
        if (call.category !in setOf(ToolCategory.READ, ToolCategory.FETCH, ToolCategory.SEARCH) ||
            call.source != null || call.subagent != null || call.name.isBlank() || call.id.isBlank())
            return ReadReview.INDIVIDUAL
        val review = (policy as? GatedPolicy)?.review ?: return null // legacy explicit run consent
        return runCatching { review(task, call) }.getOrNull() ?: ReadReview.INDIVIDUAL
    }

    private fun displayed(task: AgentTask, call: ToolPart): Boolean {
        val shown = task.messages.lastOrNull()?.takeIf { it.role == Role.ASSISTANT }?.parts
            ?.filterIsInstance<ToolPart>()?.singleOrNull { it.id == call.id } ?: return false
        return shown.matchesProposal(call) && shown.subagent == call.subagent
    }

    /**
     * Admit only the exact pending reads presented together by the host. A stale member invalidates
     * the batch. One checkpoint precedes delivery. Execution and cancellation remain independent.
     */
    suspend fun approveGroup(requests: List<TaskInteraction>, allowed: (AgentTask) -> Boolean): Boolean = command {
        val batch = requests.toList()
        if (batch.size !in 2..4 || batch.distinctBy { it.taskId }.size != batch.size ||
            batch.distinctBy { it.conversationId }.size != 1) return@command false
        val rows = batch.associate { request ->
            val task = find(request.taskId, request.runId) ?: return@command false
            if (!request.matches(task) || task.status != AgentTaskStatus.WAITING_APPROVAL ||
                task.id to task.runId in stoppingRemote) return@command false
            task.id to task
        }
        val waiters = rows.mapValues { (id, _) -> active[id]?.approval ?: return@command false }
        fun valid() = rows.values.all { task ->
            val run = active[task.id] ?: return@all false
            val call = run.approvalCall ?: return@all false
            call.id == task.approvalId && displayed(task, call) && waiters.getValue(task.id).isActive &&
                run.hasExecutionGrant() && reviewRead(task, call) == ReadReview.GROUP &&
                runCatching { allowed(task) }.getOrDefault(false)
        }
        if (!valid()) return@command false
        val before = snapshots.value
        val next = before.map { if (it.id in rows) it.decision(requireNotNull(it.approvalId), "GROUP_APPROVED", true) else it }
        persist(next)
        if (!valid()) {
            persist(before)
            return@command false
        }
        snapshots.value = next
        val decision = ToolDecision(true)
        for ((id, task) in rows) {
            val callId = requireNotNull(task.approvalId)
            if (waiters.getValue(id).complete(decision)) active[id]?.trackApprovedRead(task, callId, decision)
        }
        true
    }

    /**
     * Explicit host opt-in after a human sees the exact request. Scope only trusted local reads.
     * [scopeOf] must be fast and side-effect free, returning null on revocation, untrusted tools
     * or out-of-scope arguments. It runs under the queue lock before and after durable admission.
     * The label must not contain secrets. No grant survives a changed run or process loss.
     */
    suspend fun approveForRun(
        request: TaskInteraction, scopeLabel: String, additionalCalls: Int,
        scopeOf: (AgentTask, ToolPart) -> String?,
    ): Boolean = command {
        require(scopeLabel.isNotBlank() && scopeLabel.length <= 256 && additionalCalls in 1..16)
        val task = find(request.taskId, request.runId) ?: return@command false
        val run = active[task.id] ?: return@command false
        val call = run.approvalCall ?: return@command false
        if (!request.matches(task) || task.status != AgentTaskStatus.WAITING_APPROVAL ||
            call.id != request.requestId || task.id to task.runId in stoppingRemote) return@command false
        if (!displayed(task, call) || reviewRead(task, call) == ReadReview.INDIVIDUAL) return@command false
        val category = call.category ?: return@command false
        val grant = Grant(call.name, category, scopeLabel, additionalCalls, scopeOf)
        val pending = run.approval ?: return@command false
        if (pending.isCompleted || !grant.matches(task, call)) return@command false
        val ok = resolve(task, call.id, "APPROVED_SCOPE", true, pending, ToolDecision(true)) {
            request.matches(it) && reviewRead(it, call) != ReadReview.INDIVIDUAL && grant.matches(it, call)
        }
        if (ok) run.setGrant(grant)
        ok
    }

    /** Revoke future calls. Work already admitted cannot be recalled. */
    suspend fun revokeApprovalScope(taskId: String, runId: String): Boolean = command {
        val task = find(taskId, runId) ?: return@command false
        val run = active[task.id]?.takeIf { it.grant != null } ?: return@command false
        run.setGrant(null)
        true
    }

    private suspend fun decideChecked(
        taskId: String, runId: String, approvalId: String, decision: ToolDecision, allowed: (AgentTask) -> Boolean,
    ): Boolean = command {
        val task = find(taskId, runId) ?: return@command false
        if (taskId to runId in stoppingRemote) return@command false
        if (task.status != AgentTaskStatus.WAITING_APPROVAL || task.approvalId != approvalId) return@command false
        if (!allowed(task)) return@command false
        val pending = active[taskId]?.approval ?: return@command false
        if (pending.isCompleted) return@command false
        val outcome = if (decision.approved) "APPROVED" else "DENIED"
        resolve(task, approvalId, outcome, decision.approved, pending, decision, allowed)
    }

    /** Resolve one matching live question. No answer is transferred across runs. */
    suspend fun answer(taskId: String, runId: String, requestId: String, response: InputResponse): Boolean =
        answerChecked(taskId, runId, requestId, response) { true }

    /** Route form data to the waiting child only. It never becomes a parent chat message. */
    suspend fun answerFromParent(
        request: TaskInteraction, response: InputResponse, allowed: (AgentTask) -> Boolean,
    ): Boolean = answerChecked(request.taskId, request.runId, request.requestId, response) {
        request.matches(it) && allowed(it)
    }

    private suspend fun answerChecked(
        taskId: String, runId: String, requestId: String, response: InputResponse, allowed: (AgentTask) -> Boolean,
    ): Boolean = command {
        val task = find(taskId, runId) ?: return@command false
        if (taskId to runId in stoppingRemote) return@command false
        if (task.status != AgentTaskStatus.WAITING_INPUT || task.input?.id != requestId) return@command false
        if (!allowed(task)) return@command false
        val pending = active[taskId]?.answer ?: return@command false
        if (pending.isCompleted) return@command false
        val outcome = when (response) {
            is InputResponse.Accept -> "INPUT_ACCEPTED"
            InputResponse.Decline -> "INPUT_DECLINED"
            InputResponse.Cancel -> "INPUT_CANCELLED"
        }
        resolve(task, requestId, outcome, response is InputResponse.Accept, pending, response, allowed)
    }

    private suspend fun <T> resolve(
        task: AgentTask, id: String, outcome: String, mayAct: Boolean, pending: CompletableDeferred<T>, value: T,
        allowed: (AgentTask) -> Boolean,
    ): Boolean {
        if (mayAct && active[task.id]?.hasExecutionGrant() != true) {
            pending.completeExceptionally(RunLimit(RunFailure.TOOL_NOT_ALLOWED, "Task authorization changed"))
            return false
        }
        // Persist first, but never publish a provisional approval to the parent.
        // The waiter clears its handle under the same lock before it can act.
        val next = replace(task.decision(id, outcome, mayAct))
        persist(next)
        // Authorization can change while the durable decision is being written.
        if (!runCatching { allowed(task) }.getOrDefault(false) || (mayAct && active[task.id]?.hasExecutionGrant() != true)) {
            pending.completeExceptionally(RunLimit(RunFailure.TOOL_NOT_ALLOWED, "Task authorization changed"))
            checkpoint(replace(task.decision(id, "EXPIRED", mayAct = false)))
            return false
        }
        if (pending.complete(value)) {
            if (mayAct) active[task.id]?.trackApprovedRead(task, id, value as? ToolDecision)
            snapshots.value = next
            return true
        }
        // A timeout may win while the approval checkpoint is on disk. The absent receiver
        // cannot act, so the recorded decision must not claim consent or fence future stops.
        checkpoint(replace(task.decision(id, "EXPIRED", mayAct = false)))
        return false
    }

    /** Acknowledge just this result. The parent conversation and inbox share the same record. */
    suspend fun markRead(taskId: String, runId: String): Boolean = command {
        val task = find(taskId, runId)?.takeIf { it.unread } ?: return@command false
        save(replace(task.copy(unread = false)))
        true
    }

    /** Remove the parent's entire task history only when none of its tasks are active. */
    suspend fun forgetConversation(conversationId: String): Boolean = forgetConversation(conversationId) {}

    /**
     * Remove related app-owned records (plans, local memory, delivery receipts) before dropping
     * task identities. A failing cleanup leaves the history in place for retry. The callback must
     * be idempotent and must not call back into this runtime, which holds admission closed.
     */
    suspend fun forgetConversation(conversationId: String, cleanup: suspend (AgentTask) -> Unit): Boolean = command {
        val owned = snapshots.value.filter { it.conversationId == conversationId }
        if (owned.any { it.isActive || active[it.id]?.job?.isCompleted == false }) return@command false
        owned.forEach { cleanup(it) }
        if (owned.isNotEmpty()) save(snapshots.value.filterNot { it.conversationId == conversationId })
        true
    }

    private suspend fun <T> command(block: suspend () -> T): T = lock.withLock {
        scope.coroutineContext.ensureActive()
        // Once a command owns the lock, a screen disappearing must not split its disk and
        // memory commits (or leave an approved call with no continuation).
        withContext(NonCancellable) {
            if (!loaded) {
                val restored = try {
                    store.load()
                } catch (e: Exception) {
                    storeFailure.value = e.description()
                    throw e
                }
                val reconciled = restored.map { reconcile(it) }
                if (restored != reconciled) save(reconciled) else {
                    snapshots.value = restored
                    storeFailure.value = null
                }
                loaded = true
            }
            val result = block()
            drain()
            result
        }
    }

    private fun reconcile(saved: AgentTask): AgentTask {
        // The inline observer belonged to the previous process.
        val task = if (!saved.inlinePending) saved else saved.copy(
            inlinePending = false, unread = saved.unread || saved.status == AgentTaskStatus.COMPLETED,
        )
        if (!task.isActive) return task
        val last = task.messages.lastOrNull()
        if (task.status == AgentTaskStatus.QUEUED && last?.role != Role.ASSISTANT) return task
        if (mayReconnect(task)) {
            return if (task.status == AgentTaskStatus.QUEUED) task else task.ended(AgentTaskStatus.INTERRUPTED).nextAttempt()
        }
        return task.ended(AgentTaskStatus.INTERRUPTED)
    }

    // Local source annotations alone cannot authorize a remote status poll or prevent a local stop.
    private fun mayReconnect(task: AgentTask): Boolean {
        val last = task.messages.lastOrNull() ?: return false
        return last.role == Role.ASSISTANT && last.hasReceiptMetadata() &&
            runCatching { canReconnect(task) }.getOrDefault(false)
    }

    private fun settle(task: AgentTask) {
        waiters.remove(task.id to task.runId)?.complete(task)
    }

    /**
     * Reserve all keys atomically. A blocked earlier task also reserves its other keys so a
     * steady stream of smaller jobs cannot starve it. Unrelated work may still proceed.
     */
    private suspend fun nextReady(): Pair<AgentTask, TaskPolicy>? {
        val reserved = active.values.flatMap { it.limits.resources }.groupingBy { it }.eachCount().toMutableMap()
        val full = if (conversationLimits.isEmpty()) emptySet() else active.values
            .groupingBy { it.conversationId }.eachCount()
            .filter { (owner, count) -> count >= (conversationLimits[owner]?.active ?: maxConcurrent) }.keys
        for (task in orderedQueued()) {
            if ((task.id to task.runId) in stoppingRemote) continue
            // A conversation without capacity must not reserve keys needed by other chats.
            if (task.conversationId in full) continue
            val limits = try {
                if (task.messages.lastOrNull()?.role == Role.ASSISTANT) check(mayReconnect(task))
                val selected = policy(task)
                check(task.currentAttempt().restartedFrom == null || selected.allowLocalRestart)
                val remaining = selected.remaining(task)
                if ((policy as? GatedPolicy)?.waitingFor?.invoke(task) != null) continue
                remaining
            } catch (e: Exception) {
                val reason = (e as? RunLimit)?.reason ?: RunFailure.POLICY
                val failed = task.ended(AgentTaskStatus.FAILED, reason).copy(
                    followUps = listOfNotNull(task.unstartedFollowUp()) + task.followUps,
                    error = if (e is RunLimit) e.message else "Cannot resolve task policy",
                )
                checkpoint(replace(failed))
                settle(failed)
                report(RunMetrics(task.id, task.runId, failed.status, task.queuedMillis(), 0, 0, 0, reason))
                if (storeFailure.value != null) return null
                continue
            }
            if (task.id !in active && limits.resources.all { (reserved[it] ?: 0) < capacity(it) }) return task to limits
            for (key in limits.resources) reserved[key] = (reserved[key] ?: 0) + 1
        }
        return null
    }

    /** Caller holds [lock]. Publish the running checkpoint before touching the backend. */
    private suspend fun drain() {
        while (scope.isActive && active.size < maxConcurrent && storeFailure.value == null) {
            val (task, limits) = nextReady() ?: return
            val running = task.record(task.currentAttempt().copy(
                status = AgentTaskStatus.RUNNING, startedAt = System.currentTimeMillis(),
            )).copy(restartable = limits.allowLocalRestart && task.messages.lastOrNull()?.role == Role.USER)
            try {
                save(replace(running))
            } catch (_: Exception) {
                return // Still queued. The host can retry via restore().
            }
            val run = Run(running, limits)
            active[task.id] = run
            // Register the handle before execution, including fast/synchronous backends.
            run.job = scope.launch(start = CoroutineStart.LAZY) { run.execute() }
            run.job.invokeOnCompletion {
                scope.launch {
                    lock.withLock {
                        active.remove(task.id)?.setGrant(null)
                        withContext(NonCancellable) { drain() }
                    }
                    report(run.metrics())
                }
            }
            run.job.start()
        }
    }

    private fun report(metrics: RunMetrics) {
        try {
            onRunFinished(metrics)
        } catch (_: Exception) {
            // A host's telemetry sink must never cause a duplicate dispatch.
        }
    }

    private fun AgentTask.queuedMillis(): Long =
        (System.currentTimeMillis() - currentAttempt().queuedAt).coerceAtLeast(0)

    private inner class Run(private val task: AgentTask, val limits: TaskPolicy) : ToolApprover {
        val conversationId = task.conversationId
        private val queuedMillis = task.queuedMillis()
        private val started = System.nanoTime()
        private val budget = RunBudget(
            task.id, task.runId,
            limits,
            if (task.currentAttempt().restartedFrom != null) {
                task.messages.getOrNull(task.historyStart - 1)?.parts?.filterIsInstance<ToolPart>().orEmpty()
            } else emptyList(),
            ::beforeTool,
        )
        init {
            if ((policy as? GatedPolicy)?.grant != null) {
                budget.guard {
                    if (!hasExecutionGrant()) throw RunLimit(RunFailure.TOOL_NOT_ALLOWED, "Task authorization changed")
                }
            }
        }

        fun hasExecutionGrant(): Boolean = try {
            (policy as? GatedPolicy)?.grant?.invoke(task) != false
        } catch (_: Exception) {
            false
        }

        private fun allGrantsValid(): Boolean = try {
            budget.verifyGrants()
        } catch (_: Exception) {
            false
        }

        private var terminal = AgentTaskStatus.CANCELLED
        private var reason: RunFailure? = null

        fun metrics() = RunMetrics(
            task.id, task.runId, terminal, queuedMillis, (System.nanoTime() - started) / 1_000_000,
            budget.toolCalls, budget.tokens, reason,
        )
        lateinit var job: Job
        var approval: CompletableDeferred<ToolDecision>? = null
        var approvalCall: ToolPart? = null
        var grant: Grant? = null
            private set
        fun setGrant(next: Grant?) {
            grant = next
            val key = TaskDependency(task.id, task.runId)
            scopeLabels.value = if (next == null) scopeLabels.value - key else scopeLabels.value + (key to next.label)
        }
        var answer: CompletableDeferred<InputResponse>? = null
        private val questions = Mutex()
        private val seenApprovals = mutableSetOf<String>()
        private val seenInputs = mutableSetOf<String>()

        fun accountForRevision(snapshot: AgentTask): AgentTask = snapshot.accounted()

        private fun AgentTask.accounted(): AgentTask = record(currentAttempt().copy(
            toolCalls = budget.toolCalls, tokens = budget.tokens, status = status,
        ))

        // Only one unedited, approved read can temporarily close a previously safe run.
        // This candidate never survives process death. A second grant, a write or an input
        // response while fenced cannot be made restartable by a later tool result.
        private var approvedRead: ToolPart? = null
        private var approvalObserved = false

        fun trackApprovedRead(before: AgentTask, id: String, decision: ToolDecision?) {
            approvedRead = null
            approvalObserved = false
            if (!before.restartable || !limits.allowLocalRestart || decision?.approved != true ||
                decision.editedInput != null || limits.allowedTools != limits.readOnlyTools) return
            approvedRead = before.messages.lastOrNull()?.takeIf { it.role == Role.ASSISTANT }
                ?.parts?.filterIsInstance<ToolPart>()?.singleOrNull {
                    it.id == id && it.state == ToolState.APPROVAL_REQUESTED && it.name in limits.readOnlyTools
                }
        }

        private fun completedApprovedRead(event: ChatEvent, reply: Message): Boolean {
            val read = approvedRead ?: return false
            when (event) {
                is ChatEvent.ToolApproved -> if (event.id == read.id) approvalObserved = true
                is ChatEvent.ToolError -> if (event.id == read.id) approvedRead = null
                is ChatEvent.ToolDenied -> if (event.id == read.id) approvedRead = null
                is ChatEvent.ToolInputAvailable -> if (event.id == read.id) approvedRead = null
                else -> Unit
            }
            if (event !is ChatEvent.ToolOutput || event.preliminary || event.id != read.id) return false
            approvedRead = null
            val part = reply.parts.filterIsInstance<ToolPart>().singleOrNull { it.id == read.id } ?: return false
            return approvalObserved && part.name == read.name && part.input == read.input && part.state == ToolState.OUTPUT_AVAILABLE &&
                !part.preliminary && !part.output.isNullOrBlank()
        }

        /** Persist the safety boundary before a tool can produce a side effect. */
        private suspend fun beforeTool(name: String): Unit = lock.withLock {
            budget.verifyGrants()
            val current = current()
            if (name !in limits.readOnlyTools) approvedRead = null
            val next = current.accounted().copy(restartable = current.restartable && name in limits.readOnlyTools)
            if (next != current) save(replace(next))
            budget.verifyGrants()
        }

        override suspend fun approve(toolCallId: String): Boolean = decide(toolCallId).approved

        // A backend may ask on a different dispatcher, even from parallel tool calls.
        // Present one question at a time without holding the runtime lock across user input.
        override suspend fun decide(toolCallId: String): ToolDecision = questions.withLock {
            // A stale tap is indistinguishable from a fresh one if a backend recycles IDs.
            if (!seenApprovals.add(toolCallId)) return@withLock ToolDecision(false)
            val pending = CompletableDeferred<ToolDecision>(currentCoroutineContext()[Job])
            try {
                lock.withLock {
                    val current = current()
                    val call = currentToolApproval()?.takeIf { it.id == toolCallId }
                    val permit = grant
                    val mode = call?.let { reviewRead(current, it) }
                    if (call != null && mode == ReadReview.AUTOMATIC) {
                        setGrant(null)
                        resolve(current, toolCallId, "AUTO_APPROVED", true, pending, ToolDecision(true)) {
                            reviewRead(it, call) == ReadReview.AUTOMATIC
                        }
                    } else if (call != null && mode != ReadReview.INDIVIDUAL && permit != null && permit.matches(current, call)) {
                        val ok = resolve(current, toolCallId, "AUTO_APPROVED", true, pending, ToolDecision(true)) {
                            reviewRead(it, call) != ReadReview.INDIVIDUAL && permit.matches(it, call)
                        }
                        if (!ok || --permit.remaining == 0) setGrant(null)
                    } else {
                        // A scope change always falls back to the normal human interaction.
                        if (permit != null) setGrant(null)
                        approvalCall = call
                        approval = pending
                        save(replace(current.copy(status = AgentTaskStatus.WAITING_APPROVAL, approvalId = toolCallId, input = null).accounted()))
                    }
                }
                pending.await().also { budget.verifyGrants() }
            } finally {
                clearQuestion(pending)
            }
        }

        override suspend fun input(request: InputRequest): InputResponse = questions.withLock {
            if (!seenInputs.add(request.id)) return@withLock InputResponse.Cancel
            val pending = CompletableDeferred<InputResponse>(currentCoroutineContext()[Job])
            try {
                lock.withLock {
                    val current = current()
                    answer = pending
                    save(replace(current.copy(status = AgentTaskStatus.WAITING_INPUT, input = request, approvalId = null).accounted()))
                }
                pending.await().also { budget.verifyGrants() }
            } finally {
                clearQuestion(pending)
            }
        }

        // A provider can abandon a prompt (e.g. withTimeoutOrNull) and keep the run alive.
        // Revoke its handle before releasing the question slot, even on cancellation.
        private suspend fun clearQuestion(pending: CompletableDeferred<*>) {
            pending.cancel()
            withContext(NonCancellable) {
                lock.withLock {
                    val current = find(task.id, task.runId) ?: return@withLock
                    val abandoned = when {
                        pending === approval -> {
                            approval = null
                            approvalCall = null
                            current.status == AgentTaskStatus.WAITING_APPROVAL
                        }
                        pending === answer -> {
                            answer = null
                            current.status == AgentTaskStatus.WAITING_INPUT
                        }
                        else -> false
                    }
                    if (abandoned) {
                        val running = current.copy(status = AgentTaskStatus.RUNNING, approvalId = null, input = null)
                        checkpoint(replace(running.accounted()))
                    }
                }
            }
        }

        private fun current(): AgentTask = find(task.id, task.runId)?.takeIf { it.isActive }
            ?: throw CancellationException("Task is no longer active")

        // A provider can reuse a text part ID across tool steps. Check event order,
        // not just the order of parts in the final projection.
        private var finalText = false

        private suspend fun collectReply(): Message {
            val checkpoint = task.messages.lastOrNull()?.takeIf { it.role == Role.ASSISTANT }
            val history = if (checkpoint == null) task.messages else task.messages.dropLast(1)
            var reply = checkpoint?.copy(parts = emptyList(), usage = null)
                ?: Message(newId(), Role.ASSISTANT, createdAt = System.currentTimeMillis())
            withContext(budget) {
                budget.verifyGrants()
                val bound = backend(task, this@Run).withDeliveryCheck(budget::verifyGrants)
                bound.stream(if (checkpoint == null) history.drop(task.historyStart) else emptyList()).collect { event ->
                    budget.observe(event)
                    when (event) {
                        is ChatEvent.TextDelta -> if (event.delta.isNotBlank()) finalText = true
                        is ChatEvent.ToolInputStart, is ChatEvent.ToolInputDelta, is ChatEvent.ToolInputAvailable,
                        is ChatEvent.ToolOutput, is ChatEvent.ToolError, is ChatEvent.ToolDenied,
                        is ChatEvent.ToolApprovalRequest, is ChatEvent.ToolApproved, is ChatEvent.SubagentUpdate ->
                            finalText = false
                        else -> Unit
                    }
                    if (event is ChatEvent.Error) throw IllegalStateException(event.message)
                    reply = reply.reduce(event, System.currentTimeMillis())
                    val durable = event is ChatEvent.Metadata || event is ChatEvent.Usage ||
                        event is ChatEvent.ToolInputAvailable || event is ChatEvent.ToolError || event is ChatEvent.ToolDenied ||
                        (event is ChatEvent.ToolOutput && !event.preliminary)
                    if (reply.parts.isNotEmpty() || durable) lock.withLock {
                        budget.verifyGrants()
                        val row = current()
                        val updated = row.copy(messages = history + reply,
                            restartable = row.restartable || completedApprovedRead(event, reply))
                        val next = replace(if (durable) updated.accounted() else updated)
                        snapshots.value = next
                        if (durable) save(next)
                        if (event is ChatEvent.ToolOutput && !event.preliminary) budget.outputSaved(event.id)
                    }
                }
            }
            return reply
        }

        suspend fun execute() {
            var readFailure: ReadFailure? = null
            var turnStop: TurnStop? = null
            val failure = try {
                val reply = limits.timeoutMillis?.let { withTimeout(it) { collectReply() } } ?: collectReply()
                val strict = (policy as? GatedPolicy)?.requiresFinalText?.invoke(task, reply) == true
                if (strict && (!finalText || reply.parts.filterIsInstance<ToolPart>().any { it.isStreaming || it.preliminary })) {
                    reason = RunFailure.EMPTY_REPLY
                    "The provider did not return a final answer."
                } else if (reply.parts.all { it is ReasoningPart || (it is TextPart && it.text.isBlank()) }) {
                    reason = RunFailure.EMPTY_REPLY
                    "The provider returned an empty response."
                } else null
            } catch (e: RunLimit) {
                reason = e.reason
                e.description()
            } catch (e: ToolLoopException) {
                reason = RunFailure.TOOL_LIMIT
                e.description()
            } catch (_: TimeoutCancellationException) {
                reason = RunFailure.TIMEOUT
                "Run timed out"
            } catch (e: Exception) {
                if (e !is CancellationException) {
                    reason = RunFailure.BACKEND
                    readFailure = e as? ReadFailure
                    turnStop = e.turnStop()
                }
                e.description()
            }
            val interrupted = !currentCoroutineContext().isActive
            withContext(NonCancellable) {
                lock.withLock {
                    val current = find(task.id, task.runId)?.takeIf { it.isActive } ?: return@withLock
                    // A backend can finish normally after a tool error. Keep pending turns for
                    // explicit, isolated resume instead of giving the model another chance to write.
                    val pauseFollowUps = current.followUps.isNotEmpty() &&
                        current.messages.lastOrNull()?.takeIf { it.role == Role.ASSISTANT }?.parts?.any {
                            it is ToolPart && it.category in DEFAULT_WRITE_CATEGORIES &&
                                it.state != ToolState.OUTPUT_DENIED &&
                                (it.state != ToolState.OUTPUT_AVAILABLE || it.preliminary)
                        } == true
                    // A provider may close without emitting Finish after its final token.
                    val revoked = !interrupted && failure == null && !allGrantsValid()
                    if (revoked) reason = RunFailure.TOOL_NOT_ALLOWED
                    val status = when {
                        revoked -> AgentTaskStatus.FAILED
                        interrupted -> AgentTaskStatus.INTERRUPTED
                        pauseFollowUps && failure == null -> AgentTaskStatus.INTERRUPTED
                        failure != null -> AgentTaskStatus.FAILED
                        else -> AgentTaskStatus.COMPLETED
                    }
                    val accounted = current.accounted()
                    val ended = (if (pauseFollowUps || revoked) accounted.copy(restartable = false) else accounted)
                        .ended(status, reason, readFailure, turnStop).copy(error = if (revoked) "Task authorization changed" else failure.takeUnless { interrupted })
                    terminal = status
                    val next = if (status == AgentTaskStatus.COMPLETED && current.followUps.isNotEmpty()) {
                        if (coalesceFollowUpsEnabled && current.followUps.size > 1) {
                            val pending = current.followUps.map(String::trim).filter(String::isNotEmpty)
                            if (pending.isEmpty()) replace(ended)
                            else enqueueTurn(ended, formatCoalescedFollowUps(pending), emptyList())
                        } else {
                            enqueueTurn(ended, current.followUps.first(), current.followUps.drop(1))
                        }
                    } else replace(ended)
                    checkpoint(next)
                    settle(ended)
                }
            }
        }
    }

    // External work has already happened or a waiter is gone. Retain the true result even
    // if writing failed. New admissions pause until the latest snapshot can be flushed.
    private suspend fun checkpoint(next: List<AgentTask>) {
        try {
            save(next)
        } catch (_: Exception) {
            snapshots.value = next
        }
    }

    private suspend fun save(next: List<AgentTask>) {
        persist(next)
        snapshots.value = next
    }

    private suspend fun persist(next: List<AgentTask>) {
        try {
            store.save(next)
        } catch (e: Exception) {
            storeFailure.value = e.description()
            throw e
        }
        storeFailure.value = null
    }

    private fun find(id: String, runId: String) = snapshots.value.firstOrNull { it.id == id && it.runId == runId }

    private fun replace(task: AgentTask) = snapshots.value.map { if (it.id == task.id) task else it }

    private fun atTail(task: AgentTask) = snapshots.value.filterNot { it.id == task.id } + task

    private fun enqueueTurn(task: AgentTask, text: String, rest: List<String> = emptyList()): List<AgentTask> =
        atTail(task.nextAttempt().copy(messages = task.messages + userMessage(text), followUps = rest))

    private fun AgentTask.ended(
        status: AgentTaskStatus,
        failure: RunFailure? = null,
        readFailure: ReadFailure? = null,
        turnStop: TurnStop? = null,
    ): AgentTask {
        val finished = System.currentTimeMillis()
        val completed = status == AgentTaskStatus.COMPLETED
        val current = currentAttempt()
        // A reconnect can replace its checkpoint in place with the same message ID. Only
        // link partial replies for local turns with their own prompt and no remote receipt.
        val reply = messages.lastOrNull()?.takeIf { it.role == Role.ASSISTANT }
        val localPartial = current.startedAt != null && reply != null && !reply.hasReceiptMetadata() &&
            messages.getOrNull(messages.lastIndex - 1)?.role == Role.USER
        val attempt = current.copy(
            status = status, finishedAt = finished,
            // finishStreaming closes the live tool. Keep the wait phase, never the approval handle.
            failure = if (status == AgentTaskStatus.INTERRUPTED && this.status == AgentTaskStatus.WAITING_APPROVAL)
                INTERRUPTED_AT_APPROVAL else turnStop?.name ?: readFailure?.code ?: failure?.name,
            reportMessageId = if (completed || localPartial) reply?.id else null,
            continued = completed && followUps.isNotEmpty(),
        )
        val resumable = status == AgentTaskStatus.INTERRUPTED || status == AgentTaskStatus.FAILED
        return record(attempt).copy(
            approvalId = null, input = null, followUps = if (resumable) followUps else emptyList(),
            restartable = resumable && restartable,
            unread = resumable || (status == AgentTaskStatus.COMPLETED && !inlinePending),
            finishedAt = finished,
            messages = messages.map { if (it.isStreaming) it.finishStreaming(finished) else it },
        )
    }

    private fun userMessage(text: String) = Message(
        newId(), Role.USER, listOf(TextPart(newId(), text)), System.currentTimeMillis(),
    )

    private fun newId() = UUID.randomUUID().toString()

    private fun Exception.description() = message ?: javaClass.simpleName
}
