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
)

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
    private fun read(): Map<String, EffectReceipt> {
        if (!file.exists()) return emptyMap()
        return Json.decodeFromString<Map<String, EffectReceipt>>(file.readText()).also { rows ->
            require(rows.all { (id, r) -> id == r.operationId && id.isNotBlank() &&
                r.taskId.isNotBlank() && r.runId.isNotBlank() && r.key.isNotBlank() })
            require(rows.values.map { it.key }.distinct().size == rows.size)
        }
    }

    internal suspend fun applied(failure: DeliveryFailure): Boolean = file.recordTransaction {
        val row = read()[failure.key]
        row != null && row.status == EffectStatus.APPLIED && row.taskId == failure.taskId && row.runId == failure.runId
    }

    /** Reopen unresolved work for an authorized host. No network request is made. */
    suspend fun pending(): List<EffectReceipt> = file.recordTransaction {
        read().values.filter { it.status == EffectStatus.UNKNOWN }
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

    suspend fun perform(
        operationId: String,
        taskId: String,
        runId: String,
        authorized: () -> Boolean,
        dispatch: suspend (EffectReceipt) -> EffectStatus,
    ): EffectReceipt {
        require(operationId.isNotBlank() && taskId.isNotBlank() && runId.isNotBlank())
        check(authorized())
        val key = UUID.randomUUID().toString()
        val receipt = file.recordTransaction {
            check(authorized())
            val rows = read()
            val existing = rows[operationId]
            if (existing != null) {
                require(existing.taskId == taskId) { "Operation belongs to another task" }
                existing
            } else {
                val claim = EffectReceipt(operationId, taskId, runId, key, EffectStatus.UNKNOWN, System.currentTimeMillis())
                file.replaceSnapshot(Json.encodeToString(rows + (operationId to claim)))
                claim
            }
        }
        check(authorized())
        if (receipt.key != key) return receipt
        return reconcile(receipt, authorized, dispatch)
    }

    suspend fun reconcile(
        receipt: EffectReceipt,
        authorized: () -> Boolean,
        lookup: suspend (EffectReceipt) -> EffectStatus,
    ): EffectReceipt {
        fun Map<String, EffectReceipt>.owner() = getValue(receipt.operationId).also {
            check(it.key == receipt.key && it.runId == receipt.runId && it.taskId == receipt.taskId)
        }
        check(authorized())
        val original = file.recordTransaction { read().owner() }
        currentCoroutineContext().ensureActive()
        check(authorized())
        if (original.status != EffectStatus.UNKNOWN) return original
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
            val current = file.recordTransaction { read().owner() }
            currentCoroutineContext().ensureActive()
            check(authorized())
            return if (current.status != EffectStatus.UNKNOWN) current
                else settle(current, authorized, lookup(current))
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
            val rows = read()
            val live = rows.getValue(original.operationId)
            check(live.key == original.key && live.taskId == original.taskId && live.runId == original.runId)
            when {
                result == EffectStatus.UNKNOWN || result == live.status -> live
                live.status != EffectStatus.UNKNOWN -> error("Conflicting external receipts")
                else -> {
                    val confirmed = EffectReceipt(live.operationId, live.taskId, live.runId, live.key, result, live.recordedAtMs)
                    file.replaceSnapshot(Json.encodeToString(rows + (live.operationId to confirmed)))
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
