package dev.ai.elements.harness.scheduler

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.ai.elements.harness.runtime.ReadRecoveryResult
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Optional WorkManager entry point for a dedicated read-only queue. Implement [recoverRead] in
 * the host and reconstruct the original grant, budget and read runner after process death.
 * Never put credentials, prompts or backend configuration into the work request.
 *
 * Work is unique for an exact task/run pair. Connectivity only wakes the host. It neither proves
 * a transient failure nor authorizes replay. If recovery advances to another run that goes offline,
 * enqueue that new run explicitly after checking its identity. An old wake cannot follow it.
 */
abstract class ReadRecoveryWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    /** Return the decision for this exact run. Persist any follow-up scheduling before returning. */
    protected abstract suspend fun recoverRead(taskId: String, runId: String): ReadRecoveryResult

    final override suspend fun doWork(): Result {
        val task = inputData.getString(TASK) ?: return Result.failure()
        val run = inputData.getString(RUN) ?: return Result.failure()
        if (!validId(task) || !validId(run) || runAttemptCount >= MAX_WAKE_ATTEMPTS) return Result.failure()
        val outcome = try {
            recoverRead(task, run)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return Result.failure()
        }
        return when (wakeDecision(outcome, runAttemptCount)) {
            WakeDecision.DONE -> Result.success()
            WakeDecision.WAIT -> Result.retry()
            WakeDecision.STOP -> Result.failure()
        }
    }

    companion object {
        private const val TASK = "task"
        private const val RUN = "run"
        private fun validId(id: String) = id.isNotBlank() && id.length <= 256
        internal fun workName(task: String, run: String): String {
            require(validId(task) && validId(run))
            return "ai-elements-read:${task.length}:$task:$run"
        }

        /** Enqueue using opaque IDs. Wait for durable admission, not for inference or completion. */
        suspend fun enqueue(
            context: Context,
            worker: Class<out ReadRecoveryWorker>,
            taskId: String,
            runId: String,
            initialDelayMillis: Long = 0,
        ) = schedule(context, worker, taskId, runId, initialDelayMillis, NetworkType.CONNECTED)

        /** For on-device reads only. No network constraint, with the same unique run and retry limits. */
        suspend fun enqueueLocal(
            context: Context,
            worker: Class<out ReadRecoveryWorker>,
            taskId: String,
            runId: String,
            initialDelayMillis: Long = 0,
        ) = schedule(context, worker, taskId, runId, initialDelayMillis, NetworkType.NOT_REQUIRED)

        private suspend fun schedule(
            context: Context, worker: Class<out ReadRecoveryWorker>, taskId: String,
            runId: String, initialDelayMillis: Long, network: NetworkType,
        ) = withContext(Dispatchers.IO) {
            require(initialDelayMillis >= 0)
            val name = workName(taskId, runId)
            val request = OneTimeWorkRequest.Builder(worker)
                .setInputData(androidx.work.workDataOf(TASK to taskId, RUN to runId))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(network).build())
                .setInitialDelay(initialDelayMillis, TimeUnit.MILLISECONDS)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(name, ExistingWorkPolicy.KEEP, request).result.get()
            Unit
        }

        /** Cancel the wake only. Revoke the host grant separately and cancel any live task explicitly. */
        suspend fun cancel(context: Context, taskId: String, runId: String) = withContext(Dispatchers.IO) {
            WorkManager.getInstance(context).cancelUniqueWork(workName(taskId, runId)).result.get()
            Unit
        }
    }
}

private const val MAX_WAKE_ATTEMPTS = 3
internal enum class WakeDecision { DONE, WAIT, STOP }

internal fun wakeDecision(outcome: ReadRecoveryResult, attempt: Int): WakeDecision = when (outcome) {
    ReadRecoveryResult.STALE, ReadRecoveryResult.COMPLETED -> WakeDecision.DONE
    ReadRecoveryResult.WAIT_FOR_NETWORK ->
        if (attempt in 0 until MAX_WAKE_ATTEMPTS - 1) WakeDecision.WAIT else WakeDecision.STOP
    ReadRecoveryResult.NEEDS_REVIEW, ReadRecoveryResult.POLICY_BLOCKED,
    ReadRecoveryResult.RETRY_LIMIT -> WakeDecision.STOP
}
