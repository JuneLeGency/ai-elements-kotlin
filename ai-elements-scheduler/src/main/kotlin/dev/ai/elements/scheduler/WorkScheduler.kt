package dev.ai.elements.scheduler

import android.content.Context
import android.os.Build
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ListenableWorker
import androidx.work.OneTimeWorkRequest
import androidx.work.Operation
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import java.time.Duration
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

/**
 * Implement on Application so Android can recreate the handler after process death.
 * Look up current authorization and business data by [WorkRun.name]. Use retry for
 * transient errors and make side effects idempotent across interrupted attempts.
 */
fun interface ScheduledWorkHost {
    suspend fun runScheduledWork(run: WorkRun): ListenableWorker.Result
}

/** Requested mode. Android may run an expedited request as ordinary work. */
enum class WorkMode { ONCE, EXPEDITED, PERIODIC }

/** A worker start, not a receipt for completion or notification delivery. Times are epoch millis. */
data class WorkRun(
    val name: String,
    val workId: String,
    val mode: WorkMode,
    val enqueuedAt: Long,
    val startedAt: Long,
    val processStartedAt: Long,
    val pid: Int,
    val attempt: Int,
)

/** Host result for one invocation. A retry is a completed attempt, not a new schedule. */
enum class WorkOutcome { RUNNING, SUCCEEDED, FAILED, RETRY, CANCELLED, UNKNOWN }

/**
 * One host invocation. [executionId] is unique across retries and periodic runs, null for
 * legacy starts. [run] retains the WorkManager ID and zero-based attempt. [finishedAt] is
 * epoch milliseconds, [elapsedMillis] uses the monotonic clock. Neither proves delivery of
 * a notification or any other external side effect.
 */
class WorkReceipt internal constructor(
    val executionId: String?,
    val run: WorkRun,
    val outcome: WorkOutcome,
    val finishedAt: Long?,
    val elapsedMillis: Long?,
)

/**
 * Schedule named work without an agent, UI or model. Use opaque names: WorkManager
 * persists them and the local diagnostic history retains the most recent 100 starts.
 * One-time and recurring names are independent. Operations report enqueue/cancel
 * completion; observe [work] for actual execution.
 */
class WorkScheduler(context: Context) {
    private val app = context.applicationContext
    private val manager get() = WorkManager.getInstance(app)

    /** WorkManager records for this scheduler, including recently finished work. */
    val work: Flow<List<WorkInfo>> get() = manager.getWorkInfosByTagFlow(TAG)

    /** Replace any unfinished one-time request of this name. The delay is a minimum. */
    fun once(name: String, delay: Duration = Duration.ZERO, constraints: Constraints = Constraints.NONE): Operation {
        require(!delay.isNegative) { "Negative delay" }
        val request = OneTimeWorkRequest.Builder(DispatchWorker::class.java)
            .setInitialDelay(delay.toMillis(), TimeUnit.MILLISECONDS)
            .setConstraints(constraints)
        return enqueue(name, WorkMode.ONCE, request)
    }

    /**
     * Immediate, user-initiated work. Falls back to ordinary work when quota is
     * depleted or on API 26–30, where expedited work would require a foreground service.
     */
    fun expedited(name: String): Operation {
        val request = OneTimeWorkRequest.Builder(DispatchWorker::class.java)
        if (Build.VERSION.SDK_INT >= 31) {
            request.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
        }
        return enqueue(name, WorkMode.EXPEDITED, request)
    }

    private fun enqueue(name: String, mode: WorkMode, builder: OneTimeWorkRequest.Builder): Operation {
        val key = uniqueName(name, recurring = false)
        val request = builder.setInputData(input(name, mode)).addTag(TAG).addTag(key).build()
        return manager.enqueueUniqueWork(key, ExistingWorkPolicy.REPLACE, request)
    }

    /** Keep the original cadence when registered again. Cancel before changing a schedule. */
    fun periodic(
        name: String,
        interval: Duration,
        initialDelay: Duration = Duration.ZERO,
        constraints: Constraints = Constraints.NONE,
    ): Operation {
        require(interval >= Duration.ofMinutes(15)) { "The minimum interval is 15 minutes" }
        require(!initialDelay.isNegative) { "Negative initial delay" }
        val key = uniqueName(name, recurring = true)
        val request = PeriodicWorkRequest.Builder(DispatchWorker::class.java, interval.toMillis(), TimeUnit.MILLISECONDS)
            .setInitialDelay(initialDelay.toMillis(), TimeUnit.MILLISECONDS)
            .setConstraints(constraints)
            .setInputData(input(name, WorkMode.PERIODIC))
            .addTag(TAG).addTag(key).build()
        return manager.enqueueUniquePeriodicWork(key, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    /** Observe the same unique work after restarting the app. */
    fun observe(name: String, recurring: Boolean): Flow<List<WorkInfo>> =
        manager.getWorkInfosForUniqueWorkFlow(uniqueName(name, recurring))

    fun cancel(name: String, recurring: Boolean): Operation =
        manager.cancelUniqueWork(uniqueName(name, recurring))

    /** Cancels only requests issued by this module. */
    fun cancelAll(): Operation = manager.cancelAllWorkByTag(TAG)

    suspend fun history(): List<WorkRun> = receipts().map { it.run }

    /** Up to 100 starts, newest first. Missing completion evidence after process death means UNKNOWN. */
    suspend fun receipts(): List<WorkReceipt> = withContext(Dispatchers.IO) { RunHistory.read(app) }

    suspend fun clearHistory(): Unit = withContext(Dispatchers.IO) { RunHistory.clear(app) }

    private fun uniqueName(name: String, recurring: Boolean): String {
        require(name.isNotBlank() && name.length <= 128) { "Use a non-blank name up to 128 characters" }
        val kind = if (recurring) "periodic" else "once"
        return "$TAG:$kind:$name"
    }

    private fun input(name: String, mode: WorkMode) = workDataOf(
        KEY_NAME to name,
        KEY_MODE to mode.name,
        KEY_ENQUEUED to System.currentTimeMillis(),
    )
}

internal const val TAG = "dev.ai.elements.scheduler"
internal const val KEY_NAME = "name"
internal const val KEY_MODE = "mode"
internal const val KEY_ENQUEUED = "enqueued"
