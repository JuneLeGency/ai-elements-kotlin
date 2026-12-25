package dev.ai.elements.harness.scheduler

import dev.ai.elements.harness.runtime.TaskRuntime
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * One app-owned event or condition subscription. A disabled rule ignores new observations.
 * [lastValue] should be a small non-sensitive fingerprint, not a raw notification body.
 */
@Serializable
@ConsistentCopyVisibility
data class TaskWatch internal constructor(
    val id: String,
    val conversationId: String,
    val agent: String,
    val goal: String,
    val enabled: Boolean = true,
    val lastSequence: Long? = null,
    val lastValue: String? = null,
    val lastMatched: Boolean = false,
    val lastObservedAtMs: Long? = null,
    val lastDispatchedAtMs: Long? = null,
    val expiresAtMs: Long? = null,
    val stopAfterMatch: Boolean = false,
    /** Host-defined condition identifier, never interpreted by the model. */
    val condition: String = "",
)

/**
 * Persistent change detection for host-supplied events. The app owns the event source and
 * evaluates the condition locally before calling [observe]. Share one monitor per private file.
 * Disabling or removing a watch stops future dispatches. Already issued runs belong to the
 * task center and can be stopped separately.
 */
class TaskMonitor(
    private val file: File,
    private val runtime: TaskRuntime,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val lock = Mutex()
    private val serializer = ListSerializer(TaskWatch.serializer())
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun watches(): List<TaskWatch> = lock.withLock { activeSnapshot(clock()) }

    /** Persist the first observed expiry so a clock correction cannot silently rearm it. */
    private suspend fun activeSnapshot(now: Long): List<TaskWatch> {
        val watches = read()
        if (watches.none { it.enabled && it.expired(now) }) return watches
        val current = watches.map { if (it.enabled && it.expired(now)) it.copy(enabled = false) else it }
        write(current)
        return current
    }

    /**
     * Call after user consent, using a worker with an explicit unattended tool policy.
     * Use [expiresAtMs] for a hard deadline (epoch milliseconds), [stopAfterMatch] for a
     * one-shot watch. Neither requires a wake-up to disable dispatch.
     */
    suspend fun add(
        conversationId: String,
        agent: String,
        goal: String,
        expiresAtMs: Long? = null,
        stopAfterMatch: Boolean = false,
        condition: String = "",
    ): TaskWatch = lock.withLock {
        require(conversationId.isNotBlank() && agent.isNotBlank() && goal.isNotBlank())
        require(expiresAtMs == null || expiresAtMs > clock()) { "Watch deadline must be in the future" }
        val watch = TaskWatch(
            UUID.randomUUID().toString(), conversationId, agent, goal,
            expiresAtMs = expiresAtMs, stopAfterMatch = stopAfterMatch, condition = condition,
        )
        write(read() + watch)
        watch
    }

    /** Preserve ownership, observed sequence and pause state. A new condition starts a fresh comparison. */
    suspend fun edit(
        id: String,
        goal: String,
        condition: String,
        expiresAtMs: Long?,
        stopAfterMatch: Boolean,
    ): Boolean = lock.withLock {
        require(goal.isNotBlank())
        val now = clock()
        require(expiresAtMs == null || expiresAtMs > now) { "Watch deadline must be in the future" }
        val watches = read()
        val previous = watches.firstOrNull { it.id == id } ?: return@withLock false
        val edited = previous.copy(
            goal = goal, enabled = previous.enabled && !previous.expired(now),
            condition = condition, expiresAtMs = expiresAtMs, stopAfterMatch = stopAfterMatch,
            lastMatched = previous.condition == condition && previous.lastMatched,
        )
        write(watches.map { if (it.id == id) edited else it })
        true
    }

    suspend fun setEnabled(id: String, enabled: Boolean): Boolean = lock.withLock {
        val now = clock()
        val watches = activeSnapshot(now)
        val watch = watches.firstOrNull { it.id == id } ?: return@withLock false
        if (enabled && watch.expired(now)) return@withLock false
        write(watches.map { if (it.id == id) it.copy(enabled = enabled) else it })
        true
    }

    suspend fun remove(id: String): Boolean = lock.withLock {
        val watches = read()
        if (watches.none { it.id == id }) return@withLock false
        write(watches.filterNot { it.id == id })
        true
    }

    /**
     * [sequence] must increase at the source and remain stable on redelivery. Record a new
     * observation regardless of [matches]. Return a task ID only when the condition becomes
     * true or the matching value changes. Use a distinct value for each event to wake on every
     * event. A repeated observation after a failed write reuses the same task ID.
     */
    suspend fun observe(id: String, sequence: Long, value: String, matches: Boolean = true): String? = lock.withLock {
        val now = clock()
        val watches = activeSnapshot(now)
        val watch = watches.firstOrNull { it.id == id && it.enabled } ?: return@withLock null
        if (watch.lastSequence != null && sequence <= watch.lastSequence) return@withLock null
        val taskId = if (matches && (!watch.lastMatched || watch.lastValue != value)) {
            runtime.submitOnce(watch.conversationId, watch.agent, watch.goal, "watch:$id:$sequence")
        } else null
        val updated = watch.copy(
            lastSequence = sequence, lastValue = value, lastMatched = matches,
            lastObservedAtMs = now,
            lastDispatchedAtMs = if (taskId != null) now else watch.lastDispatchedAtMs,
            enabled = !(taskId != null && watch.stopAfterMatch),
        )
        // submitOnce may have completed while the caller was cancelled. Always finish its cursor.
        withContext(NonCancellable) { write(watches.map { if (it.id == id) updated else it }) }
        taskId
    }

    private fun TaskWatch.expired(now: Long) = expiresAtMs != null && now >= expiresAtMs

    private suspend fun read() = withContext(Dispatchers.IO) {
        if (file.exists()) json.decodeFromString(serializer, file.readText()) else emptyList()
    }

    private suspend fun write(watches: List<TaskWatch>) = withContext(Dispatchers.IO) {
        val canonical = file.canonicalFile
        val directory = requireNotNull(canonical.parentFile)
        Files.createDirectories(directory.toPath())
        val stripe = watchLocks[canonical.path.hashCode().and(Int.MAX_VALUE) % watchLocks.size]
        synchronized(stripe) {
            RandomAccessFile(directory.resolve(".${canonical.name}.lock"), "rw").use { raf ->
                val fileLock = raf.channel.lock()
                try {
                    val temp = File.createTempFile("watches-", ".tmp", directory)
                    try {
                        FileOutputStream(temp).use { output ->
                            output.write(json.encodeToString(serializer, watches).toByteArray())
                            output.fd.sync()
                        }
                        Files.move(temp.toPath(), canonical.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                    } finally {
                        temp.delete()
                    }
                } finally {
                    fileLock.release()
                }
            }
        }
        Unit
    }

    private companion object {
        val watchLocks = Array(64) { Any() }
    }
}
