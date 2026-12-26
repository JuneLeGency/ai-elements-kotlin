package dev.ai.elements.demo

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.harness.runtime.ReadRecoveryResult
import dev.ai.elements.harness.scheduler.ReadRecoveryWorker
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.retry

internal fun connectedTextRemaining(createdAt: Long, now: Long): Long {
    if (createdAt <= 0 || now < createdAt) return 0
    return (86_400_000L - (now - createdAt)).coerceAtLeast(0)
}

internal val AgentTask.isConnectedText: Boolean get() = "/connected:" in agent

/** Only WorkManager can release a specific unstarted turn. No task text enters work data. */
internal class ConnectedTextQueue(private val app: DemoApplication) {
    private val released = ConcurrentHashMap.newKeySet<Pair<String, String>>()

    fun waitingFor(task: AgentTask): String? =
        if (task.isConnectedText && (task.id to task.runId) !in released) RESOURCE else null

    suspend fun observe() {
        val queued = app.tasks.tasks.map { tasks ->
            tasks.filter { it.isConnectedText && it.status == AgentTaskStatus.QUEUED }
                .map { it.id to it.runId }.toSet()
        }.distinctUntilChanged()
        var registered = emptySet<Pair<String, String>>()
        combine(queued, app.agents.settings, app.settings.personalMode, app.providers.selectedId) { pending, _, _, _ ->
            for ((id, run) in registered - pending) {
                WorkManager.getInstance(app).cancelUniqueWork(expiryName(id, run))
                val current = app.tasks.tasks.value.singleOrNull { it.id == id && it.runId == run }
                if (current == null || current.status == AgentTaskStatus.CANCELLED ||
                    current.status == AgentTaskStatus.FAILED && current.attempts.lastOrNull()?.startedAt == null) {
                    ReadRecoveryWorker.cancel(app, id, run)
                }
            }
            registered = pending
            if (pending.isNotEmpty()) {
                // Recheck revocation even while the OS is waiting for a network.
                app.tasks.restore()
                for ((id, run) in pending) {
                    val task = pendingTask(id, run)
                    if (task != null) {
                        scheduleExpiry(task)
                        ReadRecoveryWorker.enqueue(app, ConnectedTextWorker::class.java, id, run)
                    }
                }
            }
        }.retry { failure ->
            if (failure is CancellationException || failure !is Exception) throw failure
            delay(30_000)
            true
        }.collect {}
    }

    private fun expiryName(id: String, run: String) = "text-expiry:${id.length}:$id:$run"

    private suspend fun scheduleExpiry(task: AgentTask) = withContext(Dispatchers.IO) {
        val delay = connectedTextRemaining(task.createdAt, System.currentTimeMillis())
        val request = OneTimeWorkRequestBuilder<ConnectedTextExpiryWorker>()
            .setInitialDelay(delay, TimeUnit.MILLISECONDS)
            .build()
        WorkManager.getInstance(app).enqueueUniqueWork(
            expiryName(task.id, task.runId), ExistingWorkPolicy.KEEP, request,
        ).result.get()
        Unit
    }

    private fun pendingTask(id: String, run: String) = app.tasks.tasks.value.singleOrNull {
        it.id == id && it.runId == run && it.isConnectedText && it.status == AgentTaskStatus.QUEUED
    }

    suspend fun release(id: String, run: String): ReadRecoveryResult {
        val runtime = app.tasks
        runtime.restore()
        val key = id to run
        if (pendingTask(id, run) == null || !released.add(key)) return ReadRecoveryResult.STALE
        return try {
            runtime.restore()
            when (runtime.await(id, run)?.status) {
                AgentTaskStatus.COMPLETED -> ReadRecoveryResult.COMPLETED
                null, AgentTaskStatus.CANCELLED -> ReadRecoveryResult.STALE
                else -> ReadRecoveryResult.NEEDS_REVIEW
            }
        } finally {
            released.remove(key)
        }
    }

    companion object {
        const val RESOURCE = "network:connected-text"
    }
}

/** Re-evaluate expired grants even if the device stays offline. This never releases the gate. */
class ConnectedTextExpiryWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        return try {
            (applicationContext as DemoApplication).tasks.restore()
            Result.success()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (runAttemptCount < 2) Result.retry() else Result.failure()
        }
    }
}

class ConnectedTextWorker(context: Context, params: WorkerParameters) : ReadRecoveryWorker(context, params) {
    override suspend fun recoverRead(taskId: String, runId: String) =
        (applicationContext as DemoApplication).connectedText.release(taskId, runId)
}
