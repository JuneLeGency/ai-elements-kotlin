package dev.ai.elements.harness.runtime

import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.model.FilePart
import dev.ai.elements.core.model.Role
import java.io.File
import java.io.RandomAccessFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Select any combination per run. An empty set means silent. */
enum class DeliveryChannel { INBOX, CHAT, NOTIFY, REQUIRE_ATTENTION }

/** Delivery attempt outcome used by [TaskOutbox.flushClassified] to choose retry vs stop. */
enum class DeliveryOutcome {
    /** Destination accepted (or host intentionally discarded) the item; stop retrying. */
    ACCEPTED,

    /** Parent conversation is temporarily busy; retry soon with the same idempotency key. */
    PARENT_BUSY,

    /** Temporary transport or storage failure; retry with bounded exponential backoff. */
    TRANSIENT_FAILURE,

    /** Grant or recipient authorization changed; stop retrying permanently and record reason. */
    AUTHORIZATION_REVOKED,

    /** Unrecoverable destination error; stop retrying permanently and record reason. */
    PERMANENT_FAILURE,
}

/** Payload-free record of a delivery that stopped retrying. */
@Serializable
data class DeliveryFailure(
    val key: String,
    val taskId: String,
    val runId: String,
    val channel: DeliveryChannel,
    val reason: DeliveryOutcome,
    val attempts: Int,
    val atMs: Long,
)

/**
 * Reference to a result or question in the host's task history. [attachmentId] identifies one
 * file in the final assistant message. A null ID identifies the main result or request.
 * Use [key] for idempotent delivery if the receiver may have acted before a process crash.
 */
@Serializable
data class TaskDelivery(
    val taskId: String,
    val runId: String,
    val conversationId: String,
    val channel: DeliveryChannel,
    val status: AgentTaskStatus,
    val requestId: String?,
    val attachmentId: String?,
    val notBeforeMs: Long,
) {
    /** The same receipt survives retries, including changes to quiet hours. */
    val key: String get() {
        val identity = listOf(taskId, runId, conversationId, channel.name, status.name, requestId, attachmentId)
        return UUID.nameUUIDFromBytes(Json.encodeToString(identity).toByteArray()).toString()
    }

    /** Check at delivery time, especially before displaying an actionable notification. */
    fun matches(task: AgentTask): Boolean =
        task.id == taskId && task.runId == runId && task.conversationId == conversationId &&
            task.status == status && task.requestId() == requestId
}

/**
 * Capture a stable main delivery reference for a host link or local receipt.
 * Check host policy before sending. This identity does not authorize a decision.
 * Capture the live [interactionFor] handle separately when rendering a question.
 */
fun AgentTask.deliveryFor(channel: DeliveryChannel, notBeforeMs: Long = 0L): TaskDelivery =
    TaskDelivery(id, runId, conversationId, channel, status, requestId(), null, notBeforeMs)

private fun AgentTask.requestId(): String? = when (status) {
    AgentTaskStatus.WAITING_INPUT -> input?.id
    AgentTaskStatus.WAITING_APPROVAL -> approvalId
    else -> null
}

@Serializable
private data class DeliveryClaim(
    val key: String,
    val startedAtMs: Long,
    // Null for the legacy boolean flush, which has no attempt budget.
    val maxAttempts: Int?,
    val retryDelayMillis: Long,
)

@Serializable
private data class Receipts(
    val pending: Map<String, TaskDelivery> = emptyMap(),
    val delivered: Map<String, String> = emptyMap(), // idempotency key to task ID, for retention
    val attempts: Map<String, Int> = emptyMap(),
    val failed: Map<String, DeliveryFailure> = emptyMap(),
    val active: DeliveryClaim? = null,
    val alertRetryAt: Map<String, Long> = emptyMap(),
)

/**
 * Use one app-private [file] per account, separate from [FileTaskStore]. Snapshot updates are
 * serialized across handles and processes. Flush ownership is released on process exit. Deduplicate
 * by [TaskDelivery.key] at the destination, including after a crash before acknowledgement.
 * Only references and receipts are stored. Keep referenced artifacts until delivery or [forget].
 * Call [flush] on startup after task recovery, when connectivity returns and after quiet hours.
 * The host owns the wake-up mechanism and the implementation of each destination.
 */
class TaskOutbox(private val file: File) {
    private val target = file.canonicalFile
    private val flushing = sharedFlush(target.path)

    // Separate from snapshot transactions so enqueue and quiet-hour edits can proceed during I/O.
    private suspend fun <T> withOwner(block: suspend () -> T): T = flushing.withLock {
        var handle: RandomAccessFile? = null
        try {
            withContext(Dispatchers.IO) {
                val dir = requireNotNull(target.parentFile)
                check(dir.isDirectory || dir.mkdirs() || dir.isDirectory)
                val opened = RandomAccessFile(dir.resolve(".${target.name}.delivery.lock"), "rw")
                handle = opened
                while (opened.channel.tryLock() == null) delay(50)
            }
            currentCoroutineContext().ensureActive()
            block()
        } finally {
            withContext(NonCancellable + Dispatchers.IO) { handle?.close() }
        }
    }

    private companion object {
        private val locks = mutableMapOf<String, java.lang.ref.WeakReference<Mutex>>()
        @Synchronized fun sharedFlush(path: String): Mutex {
            locks.entries.removeAll { it.value.get() == null }
            return locks[path]?.get() ?: Mutex().also { locks[path] = java.lang.ref.WeakReference(it) }
        }
    }

    /**
     * Register a snapshot before attempting any delivery. Chat receives a main report and one
     * independently acknowledged item per attachment. [quietUntilMs] defers notifications and
     * attention alerts to the supplied epoch time. Inbox and chat stay available immediately.
     * Ongoing computation and cancellations do not produce results.
     */
    suspend fun enqueue(task: AgentTask, channels: Set<DeliveryChannel>, quietUntilMs: Long = 0L) {
        if (channels.isEmpty() || task.status == AgentTaskStatus.CANCELLED) return
        if (!task.needsAttention && (task.inlinePending || task.reportedInline)) return
        if (task.isActive && (!task.needsAttention || task.requestId() == null)) return
        val items = buildList {
            for (channel in channels) {
                if (channel == DeliveryChannel.REQUIRE_ATTENTION && !task.needsAttention) continue
                val alert = channel == DeliveryChannel.NOTIFY || channel == DeliveryChannel.REQUIRE_ATTENTION
                val main = task.deliveryFor(channel, if (alert) quietUntilMs else 0L)
                add(main)
                if (channel == DeliveryChannel.CHAT && !task.isActive) {
                    val reply = task.messages.lastOrNull()?.takeIf { it.role == Role.ASSISTANT }
                    reply?.parts?.filterIsInstance<FilePart>()?.forEach { add(main.copy(attachmentId = it.id)) }
                }
            }
        }
        file.recordTransaction {
            val current = read()
            val next = current.pending.toMutableMap()
            for (item in items) {
                val key = item.key
                if (key !in current.delivered && key !in current.failed && key !in next) next[key] = item
            }
            if (next.size != current.pending.size) save(current.copy(pending = next))
        }
    }

    /** Recalculate outstanding alert deadlines after a time zone or quiet-hours preference change. */
    suspend fun rescheduleAlerts(notBeforeMs: Long) = file.recordTransaction {
        require(notBeforeMs >= 0)
        val current = read()
        val revised = current.pending.mapValues { (key, item) ->
            when (item.channel) {
                DeliveryChannel.NOTIFY, DeliveryChannel.REQUIRE_ATTENTION -> item.copy(notBeforeMs = maxOf(notBeforeMs, current.alertRetryAt[key] ?: 0L))
                else -> item
            }
        }
        if (revised != current.pending) save(current.copy(pending = revised))
    }

    /**
     * Attempt each due item once. Returning true acknowledges it, including an obsolete request
     * intentionally discarded by the host. A false result or exception leaves that item for retry.
     * Returns all unresolved items, including deferred alerts. Cancellation and storage failures
     * propagate. Concurrent flushes are serialized; [deliver] must not call [flush] recursively.
     */
    suspend fun flush(nowMs: Long = System.currentTimeMillis(), deliver: suspend (TaskDelivery) -> Boolean): List<TaskDelivery> =
        drain(nowMs, null, 0L, 0L) {
            if (deliver(it)) DeliveryOutcome.ACCEPTED else DeliveryOutcome.TRANSIENT_FAILURE
        }

    /**
     * Attempt each due item once using classified outcomes so permanent or authorization failures
     * stop immediately, busy parents retry briefly, and transient errors back off within [maxAttempts].
     * Admission consumes an attempt before I/O. Cancellation propagates. The next flush resolves a
     * process-interrupted attempt as transient using the original budget and retry delay.
     * All non-accepted outcomes keep the original [TaskDelivery.key] for idempotency.
     */
    suspend fun flushClassified(
        nowMs: Long = System.currentTimeMillis(),
        maxAttempts: Int = 5,
        retryDelayMillis: Long = 30_000L,
        busyDelayMillis: Long = 5_000L,
        deliver: suspend (TaskDelivery) -> DeliveryOutcome,
    ): List<TaskDelivery> {
        require(maxAttempts >= 1 && retryDelayMillis >= 0L && busyDelayMillis >= 0L)
        return drain(nowMs, maxAttempts, retryDelayMillis, busyDelayMillis, deliver)
    }

    private suspend fun drain(
        nowMs: Long,
        maxAttempts: Int?,
        retryDelayMillis: Long,
        busyDelayMillis: Long,
        deliver: suspend (TaskDelivery) -> DeliveryOutcome,
    ): List<TaskDelivery> = withOwner {
        // Only a new flush owner knows the previous sender can no longer acknowledge.
        val batch = file.recordTransaction {
            val state = read()
            if (state.active == null) state.pending.keys
            else state.finish(DeliveryOutcome.TRANSIENT_FAILURE).also { save(it) }.pending.keys
        }
        for (key in batch) {
            currentCoroutineContext().ensureActive()
            val claim = DeliveryClaim(key, nowMs, maxAttempts, retryDelayMillis)
            val item = file.recordTransaction {
                val state = read()
                val live = state.pending[key] ?: return@recordTransaction null
                if (live.notBeforeMs > nowMs) return@recordTransaction null
                val count = state.attempts[key] ?: 0
                if (maxAttempts != null && count >= maxAttempts) {
                    // A host may lower the budget between wake-ups.
                    save(state.copy(active = claim).finish(DeliveryOutcome.TRANSIENT_FAILURE))
                    return@recordTransaction null
                }
                val attempts = if (maxAttempts == null) state.attempts else state.attempts + (key to count + 1)
                save(state.copy(active = claim, attempts = attempts))
                live
            } ?: continue
            var outcome = DeliveryOutcome.TRANSIENT_FAILURE
            try {
                currentCoroutineContext().ensureActive()
                outcome = deliver(item)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // No acknowledgement. The destination may have acted.
            } finally {
                withContext(NonCancellable) {
                    file.recordTransaction {
                        val state = read()
                        // forget invalidates this claim, even if the same key was enqueued again.
                        if (state.active == claim) save(state.finish(outcome, busyDelayMillis))
                    }
                }
            }
        }
        file.recordTransaction { read().pending.values.toList() }
    }

    private fun Receipts.finish(outcome: DeliveryOutcome, busyDelayMillis: Long = 0L): Receipts {
        val claim = requireNotNull(active)
        val key = claim.key
        val item = pending.getValue(key)
        val count = attempts[key] ?: 0
        val remaining = copy(active = null)
        if (outcome == DeliveryOutcome.ACCEPTED || outcome == DeliveryOutcome.AUTHORIZATION_REVOKED ||
            outcome == DeliveryOutcome.PERMANENT_FAILURE || (claim.maxAttempts != null && count >= claim.maxAttempts)
        ) {
            val closed = remaining.copy(pending = pending - key, attempts = attempts - key, alertRetryAt = alertRetryAt - key)
            if (outcome == DeliveryOutcome.ACCEPTED) return closed.copy(delivered = delivered + (key to item.taskId))
            val failure = DeliveryFailure(key, item.taskId, item.runId, item.channel, outcome, count, claim.startedAtMs)
            return closed.copy(failed = failed + (key to failure))
        }
        if (claim.maxAttempts == null) return remaining
        val multiplier = 1L shl (count - 1).coerceAtMost(5)
        val delay = when {
            outcome == DeliveryOutcome.PARENT_BUSY -> busyDelayMillis
            claim.retryDelayMillis > Long.MAX_VALUE / multiplier -> Long.MAX_VALUE
            else -> claim.retryDelayMillis * multiplier
        }
        val next = claim.startedAtMs.coerceAtMost(Long.MAX_VALUE - delay) + delay
        val alert = item.channel == DeliveryChannel.NOTIFY || item.channel == DeliveryChannel.REQUIRE_ATTENTION
        return remaining.copy(
            pending = pending + (key to item.copy(notBeforeMs = maxOf(item.notBeforeMs, next))),
            alertRetryAt = if (alert) alertRetryAt + (key to next) else alertRetryAt,
        )
    }

    /** Inspect deliveries that stopped retrying, together with their failure reason and attempt count. */
    suspend fun failures(): List<DeliveryFailure> = file.recordTransaction { read().failed.values.toList() }

    /**
     * Close an exhausted transient delivery only after the original journal confirms application.
     * No network I/O or resend. Supply the same account/destination journal and a live grant check.
     * A crash between reconciliation and this step is safe: the terminal journal entry is retained.
     */
    suspend fun confirmLateDelivery(
        failure: DeliveryFailure,
        journal: EffectJournal,
        authorized: () -> Boolean,
    ): Boolean {
        if (failure.reason != DeliveryOutcome.TRANSIENT_FAILURE || !authorized()) return false
        if (!journal.applied(failure)) return false
        return closeFailure(failure, authorized)
    }

    /**
     * Close an exhausted transient send to an app-owned **local** destination, e.g. chat history.
     * Supply the exact [delivery] reconstructed from the committed record. [committed] must check
     * a durable receipt for this account and delivery, never a task status, preview or pending write.
     * Both callbacks must be fast local checks and must not re-enter this queue. The grant is checked
     * again after reading the receipt. Remote effects require [confirmLateDelivery] and a journal.
     */
    suspend fun confirmLocalDelivery(
        failure: DeliveryFailure,
        delivery: TaskDelivery,
        authorized: () -> Boolean,
        committed: (TaskDelivery) -> Boolean,
    ): Boolean {
        if (failure.reason != DeliveryOutcome.TRANSIENT_FAILURE ||
            failure.key != delivery.key || failure.taskId != delivery.taskId ||
            failure.runId != delivery.runId || failure.channel != delivery.channel
        ) return false
        return closeFailure(failure) { authorized() && committed(delivery) && authorized() }
    }

    private suspend fun closeFailure(failure: DeliveryFailure, verified: () -> Boolean): Boolean {
        return file.recordTransaction {
            val state = read()
            if (state.failed[failure.key] != failure || !verified()) return@recordTransaction false
            save(state.copy(
                failed = state.failed - failure.key,
                delivered = state.delivered + (failure.key to failure.taskId),
            ))
            true
        }
    }

    /** Remove pending items, retry counters, failures and receipts when the host deletes a task. */
    suspend fun forget(taskId: String) = file.recordTransaction {
        val current = read()
        val removed = current.pending.filterValues { it.taskId == taskId }.keys
        val next = Receipts(
            current.pending.filterValues { it.taskId != taskId },
            current.delivered.filterValues { it != taskId },
            current.attempts - removed,
            current.failed.filterValues { it.taskId != taskId },
            current.active?.takeUnless { it.key in removed },
            current.alertRetryAt - removed,
        )
        if (next != current) save(next)
    }

    private fun read(): Receipts {
        if (!file.exists()) return Receipts()
        return Json.decodeFromString<Receipts>(file.readText()).also { state ->
            state.active?.let { claim ->
                require(claim.key in state.pending && claim.retryDelayMillis >= 0 &&
                    (claim.maxAttempts == null || (state.attempts[claim.key] ?: 0) in 1..claim.maxAttempts))
            }
            require(state.alertRetryAt.all { (key, at) -> state.pending[key]?.let { at <= it.notBeforeMs } == true } &&
                state.pending.all { (key, item) -> key == item.key && key !in state.delivered && key !in state.failed } &&
                state.failed.all { (key, item) -> key == item.key && key !in state.delivered } &&
                state.attempts.all { (key, count) -> key in state.pending && count >= 0 }) {
                "Inconsistent task delivery snapshot"
            }
        }
    }

    private fun save(next: Receipts) {
        file.replaceSnapshot(Json.encodeToString(next))
    }
}
