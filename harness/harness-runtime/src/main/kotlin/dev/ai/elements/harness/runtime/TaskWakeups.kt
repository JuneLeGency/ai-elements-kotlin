package dev.ai.elements.harness.runtime

import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.chat.ToolApprover
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.TextPart
import dev.ai.elements.harness.ModelBinding
import java.io.File
import java.util.Locale
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Even a provider that unexpectedly enters a second tool step must stop before billing it. */
internal class BriefRequest : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<BriefRequest>
    private val unused = java.util.concurrent.atomic.AtomicBoolean(true)
    fun claim() = unused.compareAndSet(true, false)
}

/** A merged, non-actionable chat note. Open the referenced original run to act. */
class TaskBrief internal constructor(
    val conversationId: String, val taskId: String, val runId: String, val text: String, val at: Long,
)

@Serializable
private data class WakeRecord(
    val tasks: Map<String, String>, // task ID to opaque event key, ordered by priority
    val at: Long,
    val text: String? = null,
)

/**
 * One owner per app-private file. Supply current snapshots and a fail-closed [allowed] predicate
 * bound at dispatch to one account, destination and consent generation. [model] must use that
 * account's primary model and check its supplied guard before sending (see [FileTaskSpend.model]).
 * Host owns scheduling and quiet hours. A committed claim survives cancellation and process loss.
 * Unknown remote outcomes are never retried. Ordinary task receipts remain independently available.
 */
class TaskWakeups(
    private val file: File,
    private val snapshots: () -> List<AgentTask>,
    private val allowed: (AgentTask) -> Boolean,
    private val model: (AgentTask, () -> Boolean) -> ModelBinding,
) {
    // A replacement host and its retiring worker can briefly coexist. Hold this lock
    // only for ledger operations. Model inference always runs outside the critical section.
    private val lock = locks[file.canonicalPath.hashCode().and(Int.MAX_VALUE) % locks.size]

    private companion object {
        val locks = Array(64) { Mutex() }
    }

    private fun AgentTask.event(): TaskDelivery? {
        if (inlinePending || reportedInline || status == AgentTaskStatus.CANCELLED) return null
        val request = when (status) {
            AgentTaskStatus.WAITING_APPROVAL -> approvalId ?: return null
            AgentTaskStatus.WAITING_INPUT -> input?.id ?: return null
            AgentTaskStatus.FAILED, AgentTaskStatus.INTERRUPTED, AgentTaskStatus.COMPLETED -> null
            else -> return null
        }
        return TaskDelivery(id, runId, conversationId, DeliveryChannel.CHAT, status, request, null, 0)
    }

    private fun pending(records: List<WakeRecord>): List<AgentTask> {
        val claimed = records.flatMap { it.tasks.values }.toHashSet()
        return snapshots().filter { task ->
            val event = task.event()
            event != null && event.key !in claimed && allowed(task)
        }.sortedWith(compareBy<AgentTask> {
            when {
                it.needsAttention -> 0
                it.status == AgentTaskStatus.COMPLETED -> 2
                else -> 1
            }
        }.thenBy { it.finishedAt ?: it.createdAt })
    }

    private fun AgentTask.due() = if (status == AgentTaskStatus.COMPLETED) (finishedAt ?: createdAt) + 5_000 else 0L

    /** Epoch milliseconds. Urgent events are due immediately. Successes allow five seconds to merge. */
    suspend fun nextAt(): Long? = lock.withLock { pending(read()).firstOrNull()?.due() }

    /** Read only still-current batches. A decision or follow-up invalidates a stale note. */
    suspend fun reports(): List<TaskBrief> = lock.withLock {
        val current = snapshots().associateBy { it.id }
        read().mapNotNull { record ->
            val text = record.text ?: return@mapNotNull null
            val lead = current[record.tasks.keys.first()] ?: return@mapNotNull null
            if (!record.valid(current)) return@mapNotNull null
            TaskBrief(lead.conversationId, lead.id, lead.runId, text, record.at)
        }
    }

    private fun WakeRecord.valid(current: Map<String, AgentTask>) = tasks.all { (id, key) ->
        val task = current[id]
        task != null && task.event()?.key == key && allowed(task)
    }

    /** Claim up to eight events in one conversation. Charge the highest priority task once.
     * Return false when nothing is due. Failed or invalidated calls consume their claim. */
    suspend fun runNext(nowMs: Long, canWake: () -> Boolean): Boolean {
        val (lead, record) = lock.withLock {
            if (!canWake()) return false
            val records = read()
            val candidates = pending(records)
            val first = candidates.firstOrNull() ?: return false
            if (first.due() > nowMs) return false
            val group = candidates.filter { it.conversationId == first.conversationId }.take(8)
            val claim = WakeRecord(group.associate { it.id to requireNotNull(it.event()).key }, nowMs)
            save(records + claim)
            first to claim
        }
        fun valid() = canWake() && record.valid(snapshots().associateBy { it.id })
        if (!valid()) return true
        val current = snapshots().associateBy { it.id }
        if (!record.valid(current)) return true
        val counts = record.tasks.keys.groupingBy { current.getValue(it).status }.eachCount()
        val prompt = Message("status", Role.USER, listOf(TextPart("counts", counts.toString())))
        val budget = RunBudget(lead.id, lead.runId, TaskPolicy(maxToolCalls = 0), emptyList()) { error("No tools") }
        val result = try {
            withTimeoutOrNull(30_000) {
                withContext(budget + BriefRequest()) {
                    val backend = model(lead, ::valid).backend(emptyList(),
                        "Give a short status update and next step in ${Locale.getDefault().language}. Only use the supplied " +
                            "status counts. Refer the user to the pending request controls. Never claim consent or invent details.",
                        ToolApprover { false })
                    val response = StringBuilder()
                    backend.stream(listOf(prompt)).collect { event ->
                        when (event) {
                            is ChatEvent.TextDelta -> {
                                check(response.length + event.delta.length <= 2048)
                                response.append(event.delta)
                            }
                            is ChatEvent.ToolInputStart,
                            is ChatEvent.ToolInputDelta,
                            is ChatEvent.ToolInputAvailable,
                            is ChatEvent.ToolApprovalRequest,
                            -> error("Unexpected tool call in status brief")
                            is ChatEvent.Error -> error("Brief unavailable")
                            else -> Unit
                        }
                    }
                    response.toString().trim().ifBlank { null }
                }
            }
        } catch (_: RunLimit) {
            // A refused reservation ends this batch only. Keep other conversations eligible.
            null
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        if (result != null) lock.withLock {
            val records = read()
            if (record in records && valid()) save(records.map { if (it == record) it.copy(text = result) else it })
        }
        return true
    }

    /** Delete the note but retain other tasks' claims so a merged call cannot be replayed. */
    suspend fun forget(taskId: String) = lock.withLock {
        val records = read()
        val next = records.mapNotNull {
            if (taskId !in it.tasks) it else if (it.tasks.size == 1) null else it.copy(tasks = it.tasks - taskId, text = null)
        }
        if (next != records) save(next)
    }

    private suspend fun read(): List<WakeRecord> = withContext(Dispatchers.IO) {
        if (file.exists()) Json.decodeFromString<List<WakeRecord>>(file.readText()) else emptyList()
    }

    private suspend fun save(records: List<WakeRecord>) = withContext(Dispatchers.IO + NonCancellable) {
        file.replaceSnapshot(Json.encodeToString(records))
    }
}
