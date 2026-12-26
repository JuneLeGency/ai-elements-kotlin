package dev.ai.elements.harness.runtime

import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ToolApprover
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.model.ToolState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.first

/** Host evidence for a specific failed run. A connection coming back does not prove a failure was transient. */
enum class ReadRecoverySignal { AVAILABLE, OFFLINE, TRANSIENT_FAILURE, STOP }

/** A stop reason, never a model response or provider error. */
enum class ReadRecoveryResult {
    COMPLETED, WAIT_FOR_NETWORK, NEEDS_REVIEW, RETRY_LIMIT, POLICY_BLOCKED, STALE,
}

/**
 * Optional owner of a dedicated local, read-only queue. Do not share [store] with another runtime.
 * Supply only deterministic, non-mutating tools, guarded by [selectedCapabilities]. The host owns
 * billing consent, grant checks and signal classification. [policy] must recheck grants and limits
 * at each admission, including after process death. Return an explicit allowedTools set.
 *
 * Call [recover] on host wake-up. No timer, Android dependency or implicit network observer is installed.
 * Neither cancelling the observer nor losing connectivity cancels already dispatched work.
 */
class ReadOnlyTaskRunner(
    scope: CoroutineScope,
    store: TaskStore,
    private val policy: (AgentTask) -> TaskPolicy,
    private val signal: (AgentTask) -> ReadRecoverySignal,
    private val maxRetries: Int = 2,
    private val initialDelayMillis: Long = 1_000,
    backend: (AgentTask, ToolApprover) -> ChatBackend,
) {
    init {
        require(maxRetries in 0..8)
        require(initialDelayMillis in 1..60_000)
    }

    private fun restricted(task: AgentTask): TaskPolicy {
        val limits = policy(task)
        val allowed = requireNotNull(limits.allowedTools).toSet()
        val reads = limits.readOnlyTools.toSet()
        require(reads.containsAll(allowed) && !limits.confirmRemoteCancel)
        return limits.copy(allowedTools = allowed, readOnlyTools = reads)
    }

    // On process loss the transient approval/input handle disappears. Preserve that boundary
    // before TaskRuntime normalizes the stored attempt to INTERRUPTED.
    private val guarded = object : TaskStore by store {
        override suspend fun load() = store.load().map {
            if (it.needsAttention) it.copy(restartable = false) else it
        }
    }

    private val owner = scope.coroutineContext[Job]
    val runtime = TaskRuntime(scope, guarded, policy = ::restricted) { task, approver ->
        ChatBackend { history ->
            // A collector or checkpoint failure must never be mistaken for a provider rejection.
            flow { emitAll(backend(task, approver).stream(history)) }.catch { error ->
                if (error is CancellationException) throw error
                throw (error.classifyReadFailure() ?: error)
            }
        }
    }

    /**
     * Observe a named execution through bounded retries. Recheck after every delay. The original
     * run ID fences concurrent callers, and persisted restart attempts consume the lifetime limit.
     * On WAIT_FOR_NETWORK, resume using the latest run ID after connectivity and grants are checked.
     */
    suspend fun recover(taskId: String, runId: String): ReadRecoveryResult = coroutineScope {
        val observer = coroutineContext.job
        val handle = owner?.invokeOnCompletion { observer.cancel() }
        try {
            observe(taskId, runId)
        } finally {
            handle?.dispose()
        }
    }

    private suspend fun observe(taskId: String, runId: String): ReadRecoveryResult {
        runtime.restore()
        var expected = runId
        while (true) {
            val (task, error) = runtime.tasks.combine(runtime.storageError) { tasks, error ->
                tasks.singleOrNull { it.id == taskId } to error
            }.first { (row, error) ->
                error != null || row == null || row.runId != expected || !row.isActive || row.needsAttention
            }
            if (error != null) return ReadRecoveryResult.NEEDS_REVIEW
            val row = task?.takeIf { it.runId == expected } ?: return ReadRecoveryResult.STALE
            val stop = checkRecovery(row)
            if (stop != null) return stop
            val used = row.attempts.count { it.restartedFrom != null }
            val attempt = row.currentAttempt()
            val minimum = attempt.readRetryAfterMillis ?: 0L
            val elapsed = (System.currentTimeMillis() - (attempt.finishedAt ?: System.currentTimeMillis())).coerceAtLeast(0)
            val remaining = (minimum - elapsed).coerceAtLeast(0)
            // Never truncate a long provider delay into a premature retry.
            if (remaining > 60_000) return ReadRecoveryResult.NEEDS_REVIEW
            delay(maxOf(remaining, (initialDelayMillis shl used).coerceAtMost(60_000L)))
            val current = runtime.tasks.value.singleOrNull { it.id == taskId && it.runId == expected }
                ?: return ReadRecoveryResult.STALE
            checkRecovery(current)?.let { return it }
            if (!runtime.restart(taskId, expected)) return ReadRecoveryResult.STALE
            val successor = runtime.tasks.value.singleOrNull { it.id == taskId } ?: return ReadRecoveryResult.STALE
            if (successor.currentAttempt().restartedFrom != expected) return ReadRecoveryResult.STALE
            expected = successor.runId
        }
    }

    private fun checkRecovery(task: AgentTask): ReadRecoveryResult? {
        if (task.status == AgentTaskStatus.COMPLETED) return ReadRecoveryResult.COMPLETED
        if (task.status != AgentTaskStatus.INTERRUPTED && task.status != AgentTaskStatus.FAILED) {
            return ReadRecoveryResult.NEEDS_REVIEW
        }
        val attempt = task.attempts.lastOrNull() ?: return ReadRecoveryResult.NEEDS_REVIEW
        if (!task.restartable || task.followUps.isNotEmpty() || attempt.runId != task.runId ||
            attempt.startedAt == null || attempt.decisions.isNotEmpty() ||
            task.historyStart !in task.messages.indices) return ReadRecoveryResult.NEEDS_REVIEW
        if (task.attempts.count { it.restartedFrom != null } >= maxRetries) return ReadRecoveryResult.RETRY_LIMIT
        val kind = attempt.readFailureKind
        if ((kind != null && kind.retryable != true) || (task.status == AgentTaskStatus.FAILED &&
                kind == null && attempt.failure != RunFailure.BACKEND.name)) {
            return ReadRecoveryResult.POLICY_BLOCKED
        }
        return try {
            val limits = restricted(task)
            if (!limits.allowLocalRestart) return ReadRecoveryResult.POLICY_BLOCKED
            limits.remaining(task.nextAttempt(restartedFrom = task.runId))
            val messages = task.messages.drop(task.historyStart)
            val tools = messages.flatMap { it.parts.filterIsInstance<ToolPart>() }
            if (messages.count { it.role == Role.USER } != 1 || tools.any {
                    it.name !in limits.allowedTools.orEmpty() || it.category in DEFAULT_WRITE_CATEGORIES ||
                        it.state != ToolState.OUTPUT_AVAILABLE || it.preliminary
                }) return ReadRecoveryResult.NEEDS_REVIEW
            when (signal(task)) {
                ReadRecoverySignal.OFFLINE -> ReadRecoveryResult.WAIT_FOR_NETWORK
                ReadRecoverySignal.STOP -> ReadRecoveryResult.POLICY_BLOCKED
                ReadRecoverySignal.AVAILABLE ->
                    if (task.status == AgentTaskStatus.INTERRUPTED) null else ReadRecoveryResult.NEEDS_REVIEW
                ReadRecoverySignal.TRANSIENT_FAILURE -> null
            }
        } catch (_: RunLimit) {
            ReadRecoveryResult.POLICY_BLOCKED
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            ReadRecoveryResult.POLICY_BLOCKED
        }
    }
}
