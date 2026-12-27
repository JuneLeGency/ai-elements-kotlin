package dev.ai.elements.harness.scheduler

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Optional wake-up for an account/destination generation. Only opaque scope and deadline enter
 * WorkManager. Resolve the original account again at each wake. Return null for retired scopes,
 * no pending work, or human review. A late or duplicate wake must rescan durable state.
 */
abstract class EffectRecoveryWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    /** Run one bounded journal checkDue sweep and return its next absolute deadline. */
    protected abstract suspend fun checkEffects(scope: String): Long?

    final override suspend fun doWork(): Result {
        val scope = inputData.getString(SCOPE) ?: return Result.failure()
        if (!valid(scope)) return Result.failure()
        return try {
            val next = checkEffects(scope) ?: return Result.success()
            require(next >= 0)
            // A busy owner or a full batch can leave an already-due entry. Avoid a hot loop.
            val previous = inputData.getLong(DEADLINE, 0L)
            val due = maxOf(next, System.currentTimeMillis() + 1_000L)
            if (due == previous) return Result.retry()
            enqueue(applicationContext, javaClass, scope, due)
            Result.success()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (runAttemptCount < 2) Result.retry() else Result.failure()
        }
    }

    companion object {
        private const val SCOPE = "scope"
        private const val DEADLINE = "deadline"
        private fun valid(scope: String) = scope.isNotBlank() && scope.length <= 128
        private fun tag(worker: Class<out EffectRecoveryWorker>, scope: String): String {
            require(valid(scope))
            return "ai-elements-effects:${worker.name}:$scope"
        }

        /** Schedule after registration and rescan on startup. Equal deadlines coalesce. */
        suspend fun enqueue(
            context: Context,
            worker: Class<out EffectRecoveryWorker>,
            scope: String,
            dueAtMs: Long,
        ) = withContext(Dispatchers.IO) {
            require(dueAtMs >= 0)
            val tag = tag(worker, scope)
            val request = OneTimeWorkRequest.Builder(worker)
                .setInputData(workDataOf(SCOPE to scope, DEADLINE to dueAtMs))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setInitialDelay((dueAtMs - System.currentTimeMillis()).coerceAtLeast(0), TimeUnit.MILLISECONDS)
                .addTag(tag)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork("$tag:$dueAtMs", ExistingWorkPolicy.KEEP, request).result.get()
            Unit
        }

        /** Invalidate the host grant first. Cancellation never settles or erases an intent. */
        suspend fun cancel(context: Context, worker: Class<out EffectRecoveryWorker>, scope: String) =
            withContext(Dispatchers.IO) {
                WorkManager.getInstance(context).cancelAllWorkByTag(tag(worker, scope)).result.get()
                Unit
            }
    }
}
