package dev.ai.elements.harness.runtime

import java.io.File
import java.io.RandomAccessFile
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val recordLocks = Array(64) { Any() }

/** Serialize read/modify/replace across handles and cooperating processes. No suspending I/O in [body]. */
internal suspend fun <T> File.recordTransaction(body: () -> T): T = withContext(Dispatchers.IO) {
    val target = canonicalFile
    val dir = requireNotNull(target.parentFile)
    check(dir.isDirectory || dir.mkdirs() || dir.isDirectory)
    synchronized(recordLocks[target.path.hashCode().and(Int.MAX_VALUE) % recordLocks.size]) {
        RandomAccessFile(dir.resolve(".${target.name}.transaction.lock"), "rw").use { handle ->
            val lock = handle.channel.lock()
            try {
                coroutineContext.ensureActive()
                body()
            } finally {
                lock.release()
            }
        }
    }
}

/** A negative verdict requires authoritative proof of non-application, not a timeout or missing reply. */
enum class EffectStatus { UNKNOWN, APPLIED, NOT_APPLIED }

/** Opaque identifiers only. Do not put arguments, access tokens or user content into this record. */
@Serializable
class EffectReceipt internal constructor(
    val operationId: String,
    val taskId: String,
    val runId: String,
    val key: String,
    val status: EffectStatus,
    /** First durable intent, in epoch milliseconds. Absent in legacy records. */
    val recordedAtMs: Long? = null,
    val checks: Int = 0,
    val nextCheckAtMs: Long = 0,
    val needsReview: Boolean = false,
    val settledAtMs: Long? = null,
)

@Serializable
private data class EffectState(val rows: Map<String, EffectReceipt>, val retired: Set<String>)

private fun fingerprint(id: String): String = java.security.MessageDigest.getInstance("SHA-256")
    .digest(id.toByteArray()).joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }

/**
 * One private file per account and destination. A stable host operation ID identifies the same
 * intended effect across retries. Persist UNKNOWN before dispatch and pass [EffectReceipt.key]
 * to a destination supporting idempotency and status lookup. Cancellation or an exception leaves
 * an unresolved claim. A subsequent [perform] never dispatches that operation again, even after
 * NOT_APPLIED. Use a separately authorized, new operation for an intentional new attempt.
 * [reconcile] is for read-only authoritative lookup; coordinate with the original worker first.
 * This ledger cannot make a remote effect and a local file one transaction.
 */
class EffectJournal(private val file: File) {
    private fun save(state: EffectState) = file.replaceSnapshot(Json.encodeToString(state))

    private fun read(): EffectState {
        if (!file.exists()) return EffectState(emptyMap(), emptySet())
        val text = file.readText()
        val root = Json.parseToJsonElement(text) as kotlinx.serialization.json.JsonObject
        val state = if (root["retired"] is kotlinx.serialization.json.JsonArray) Json.decodeFromString<EffectState>(text)
            else EffectState(Json.decodeFromString(text), emptySet())
        return state.also {
            val rows = it.rows
            require(rows.values.all { row -> row.checks >= 0 && row.nextCheckAtMs >= 0 })
            require(rows.all { (id, r) -> id == r.operationId && id.isNotBlank() &&
                r.taskId.isNotBlank() && r.runId.isNotBlank() && r.key.isNotBlank() })
            require(rows.values.map { it.key }.distinct().size == rows.size)
        }
    }

    internal suspend fun applied(failure: DeliveryFailure): Boolean = file.recordTransaction {
        val row = read().rows[failure.key]
        row != null && row.status == EffectStatus.APPLIED && row.taskId == failure.taskId && row.runId == failure.runId
    }

    /** Reopen unresolved work for an authorized host. No network request is made. */
    suspend fun pending(): List<EffectReceipt> = file.recordTransaction {
        read().rows.values.filter { it.status == EffectStatus.UNKNOWN }
    }

    /**
     * Oldest unresolved intents first. Legacy or future timestamps require immediate review.
     * Age alone never authorizes a new dispatch, deletion or a negative verdict.
     */
    suspend fun overdue(maxAgeMillis: Long, nowMs: Long = System.currentTimeMillis()): List<EffectReceipt> {
        require(maxAgeMillis >= 0 && nowMs >= 0)
        fun age(row: EffectReceipt): Long {
            val at = row.recordedAtMs ?: return Long.MAX_VALUE
            return if (at in 0..nowMs) nowMs - at else Long.MAX_VALUE
        }
        return pending().filter { age(it) >= maxAgeMillis }.sortedByDescending(::age)
    }

    /** Earliest epoch deadline for a read-only sweep. Null leaves only human review or settled rows. */
    suspend fun nextCheckAt(): Long? = pending().filterNot { it.needsReview }.minOfOrNull { it.nextCheckAtMs }

    /**
     * One bounded pass over due intents, oldest deadline first. The host schedules the next wake,
     * bounds each read and supplies a fresh account/run grant. Reserve the attempt before I/O:
     * cancellation, a crash or an unknown response cannot reset the allowance or replay a write.
     */
    suspend fun checkDue(
        nowMs: Long,
        intervalMillis: Long,
        maxChecks: Int,
        batchSize: Int,
        authorized: (EffectReceipt) -> Boolean,
        lookup: suspend (EffectReceipt) -> EffectStatus,
    ): Long? {
        require(nowMs >= 0 && intervalMillis > 0 && maxChecks > 0 && batchSize > 0)
        val due = pending().filter { !it.needsReview && it.nextCheckAtMs <= nowMs }
            .sortedBy { it.nextCheckAtMs }
        var processed = 0
        for (row in due) {
            if (processed >= batchSize) break
            currentCoroutineContext().ensureActive()
            val next = nowMs + minOf(intervalMillis, Long.MAX_VALUE - nowMs)
            val after = checkOnce(row, nowMs, next, maxChecks, false, { authorized(row) }, lookup)
            // Busy rows keep their old revision and must not starve later entries.
            if (after.checks != row.checks || after.needsReview || after.status != EffectStatus.UNKNOWN) processed++
        }
        return nextCheckAt()
    }

    /**
     * After explicit human approval, authorize one fresh read of the exact reviewed revision.
     * Never applies a human verdict directly. A still-unknown result requires a fresh decision.
     */
    suspend fun reviewOnce(
        receipt: EffectReceipt,
        authorized: () -> Boolean,
        lookup: suspend (EffectReceipt) -> EffectStatus,
    ): EffectReceipt {
        require(receipt.needsReview)
        return checkOnce(receipt, 0, 0, 0, true, authorized, lookup)
    }

    private suspend fun checkOnce(
        row: EffectReceipt, now: Long, next: Long, limit: Int, manual: Boolean,
        authorized: () -> Boolean, lookup: suspend (EffectReceipt) -> EffectStatus,
    ): EffectReceipt = withClaim(row) { current ->
        if (current.checks != row.checks || current.needsReview != manual ||
            (!manual && current.nextCheckAtMs > now)) return@withClaim current
        val permitted = try {
            authorized()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
        val allowed = permitted && (manual || current.checks < limit)
        val count = if (allowed) Math.addExact(current.checks, 1) else current.checks
        val review = manual || !allowed || count >= limit || next <= now
        val reserved = EffectReceipt(current.operationId, current.taskId, current.runId, current.key,
            EffectStatus.UNKNOWN, current.recordedAtMs, count, if (review) 0 else next, review)
        file.recordTransaction {
            val state = read()
            save(state.copy(rows = state.rows + (row.operationId to reserved)))
        }
        currentCoroutineContext().ensureActive()
        if (!allowed || !authorized()) return@withClaim reserved
        val result = try {
            lookup(reserved)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            EffectStatus.UNKNOWN
        }
        if (result == EffectStatus.UNKNOWN || !authorized()) reserved else settle(reserved, authorized, result)
    }

    /**
     * Remove aged terminal metadata after the host verifies downstream acknowledgement and retention.
     * Keep only a fingerprint of each opaque operation ID to permanently fence dispatch in this journal.
     * Legacy rows without a known settlement time and unresolved intents are retained.
     */
    suspend fun compact(settledBeforeMs: Long, canRemove: (EffectReceipt) -> Boolean): Int = file.recordTransaction {
        require(settledBeforeMs >= 0)
        val state = read()
        val remove = state.rows.filterValues {
            it.status != EffectStatus.UNKNOWN && it.settledAtMs != null &&
                it.settledAtMs < settledBeforeMs && canRemove(it)
        }
        if (remove.isNotEmpty()) {
            save(EffectState(state.rows - remove.keys, state.retired + remove.keys.map(::fingerprint)))
            // Terminal operations cannot dispatch again. Only remove obsolete per-operation handles.
            for (row in remove.values) {
                val target = file.canonicalFile
                File(target.parentFile, ".${target.name}.${UUID.fromString(row.key)}.claim").delete()
            }
        }
        remove.size
    }

    suspend fun perform(
        operationId: String,
        taskId: String,
        runId: String,
        authorized: () -> Boolean,
        dispatch: suspend (EffectReceipt) -> EffectStatus,
    ): EffectReceipt {
        require(operationId.isNotBlank() && taskId.isNotBlank() && runId.isNotBlank())
        check(authorized())
        fun EffectState.existing(): EffectReceipt? {
            check(fingerprint(operationId) !in retired) { "This operation has been retired" }
            return rows[operationId]?.also {
                require(it.taskId == taskId) { "Operation belongs to another task" }
            }
        }
        val existing = file.recordTransaction { read().existing() }
        check(authorized())
        if (existing != null) return existing
        val claim = EffectReceipt(operationId, taskId, runId, UUID.randomUUID().toString(),
            EffectStatus.UNKNOWN, System.currentTimeMillis())
        // Acquire the per-key lock before exposing the row to periodic recovery.
        return lockedClaim(claim) {
            val receipt = file.recordTransaction {
                check(authorized())
                val state = read()
                state.existing() ?: claim.also {
                    save(state.copy(rows = state.rows + (operationId to claim)))
                }
            }
            currentCoroutineContext().ensureActive()
            check(authorized())
            if (receipt.key != claim.key) receipt else settle(claim, authorized, dispatch(claim))
        }
    }

    /** One ad hoc read before scheduled checks take ownership. Never bypass backoff or review. */
    suspend fun reconcile(
        receipt: EffectReceipt,
        authorized: () -> Boolean,
        lookup: suspend (EffectReceipt) -> EffectStatus,
    ): EffectReceipt {
        check(authorized())
        return withClaim(receipt) { current ->
            check(authorized())
            if (current.checks != 0 || current.needsReview) current
            else settle(current, authorized, lookup(current))
        }
    }

    private suspend fun withClaim(
        receipt: EffectReceipt,
        action: suspend (EffectReceipt) -> EffectReceipt,
    ): EffectReceipt {
        fun Map<String, EffectReceipt>.owner() = getValue(receipt.operationId).also {
            check(it.key == receipt.key && it.runId == receipt.runId && it.taskId == receipt.taskId)
        }
        val original = file.recordTransaction { read().rows.owner() }
        currentCoroutineContext().ensureActive()
        if (original.status != EffectStatus.UNKNOWN) return original
        return lockedClaim(original) {
            val current = file.recordTransaction { read().rows.owner() }
            currentCoroutineContext().ensureActive()
            if (current.status != EffectStatus.UNKNOWN) current else action(current)
        }
    }

    private suspend fun lockedClaim(
        original: EffectReceipt,
        action: suspend () -> EffectReceipt,
    ): EffectReceipt {
        // The process registry prevents overlapping channels for one operation. File locks
        // also fence other processes. No transaction lock is held during network I/O.
        val claimFile = withContext(Dispatchers.IO) {
            val target = file.canonicalFile
            File(target.parentFile, ".${target.name}.${UUID.fromString(original.key)}.claim")
        }
        if (!inFlight.add(claimFile)) return original
        var handle: RandomAccessFile? = null
        try {
            val locked = withContext(Dispatchers.IO) {
                val opened = RandomAccessFile(claimFile, "rw")
                handle = opened
                opened.channel.tryLock() != null
            }
            if (!locked) return original
            return action()
        } finally {
            try {
                withContext(NonCancellable + Dispatchers.IO) { handle?.close() }
            } finally {
                inFlight.remove(claimFile)
            }
        }
    }

    private companion object {
        val inFlight = java.util.concurrent.ConcurrentHashMap.newKeySet<File>()
    }

    private suspend fun settle(
        original: EffectReceipt,
        authorized: () -> Boolean,
        result: EffectStatus,
    ): EffectReceipt {
        currentCoroutineContext().ensureActive()
        check(authorized())
        return file.recordTransaction {
            check(authorized())
            val state = read()
            val rows = state.rows
            val live = rows.getValue(original.operationId)
            check(live.key == original.key && live.taskId == original.taskId && live.runId == original.runId)
            when {
                result == EffectStatus.UNKNOWN || result == live.status -> live
                live.status != EffectStatus.UNKNOWN -> error("Conflicting external receipts")
                else -> {
                    val confirmed = EffectReceipt(live.operationId, live.taskId, live.runId, live.key, result,
                        live.recordedAtMs, live.checks, settledAtMs = System.currentTimeMillis())
                    save(state.copy(rows = rows + (live.operationId to confirmed)))
                    confirmed
                }
            }
        }.also { check(authorized()) }
    }
}

/**
 * Publish at most once through [journal]. The host checks the current task, destination and
 * grant in [authorized]. Pass the receipt key to the receiver. After an ambiguous send only
 * [lookup] runs. A proven rejection is terminal; a new send requires explicit authorization.
 */
suspend fun TaskDelivery.deliverReconciled(
    journal: EffectJournal,
    authorized: () -> Boolean,
    publish: suspend (EffectReceipt) -> EffectStatus,
    lookup: suspend (EffectReceipt) -> EffectStatus,
): DeliveryOutcome {
    fun permitted() = try {
        authorized()
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        false
    }
    if (!permitted()) return DeliveryOutcome.AUTHORIZATION_REVOKED
    return try {
        var sent = false
        val original = journal.perform(key, taskId, runId, ::permitted) {
            sent = true
            publish(it)
        }
        val result = if (sent || original.status != EffectStatus.UNKNOWN) original
            else journal.reconcile(original, ::permitted, lookup)
        if (!permitted()) DeliveryOutcome.AUTHORIZATION_REVOKED else when (result.status) {
            EffectStatus.APPLIED -> DeliveryOutcome.ACCEPTED
            EffectStatus.NOT_APPLIED -> DeliveryOutcome.PERMANENT_FAILURE
            EffectStatus.UNKNOWN -> DeliveryOutcome.TRANSIENT_FAILURE
        }
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        if (permitted()) DeliveryOutcome.TRANSIENT_FAILURE else DeliveryOutcome.AUTHORIZATION_REVOKED
    }
}
