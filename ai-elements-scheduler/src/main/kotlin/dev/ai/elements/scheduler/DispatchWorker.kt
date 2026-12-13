package dev.ai.elements.scheduler

import android.content.Context
import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal class DispatchWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val name = inputData.getString(KEY_NAME) ?: return Result.failure()
        val mode = WorkMode.entries.firstOrNull { it.name == inputData.getString(KEY_MODE) } ?: return Result.failure()
        val now = System.currentTimeMillis()
        val run = WorkRun(
            name, id.toString(), mode, inputData.getLong(KEY_ENQUEUED, now), now,
            now - (SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime()),
            Process.myPid(), runAttemptCount,
        )
        val execution = UUID.randomUUID().toString()
        val started = SystemClock.elapsedRealtime()
        var outcome = WorkOutcome.UNKNOWN
        try {
            record { RunHistory.start(applicationContext, run, execution) }
            currentCoroutineContext().ensureActive()
            val host = applicationContext as? ScheduledWorkHost
            val result = host?.runScheduledWork(run) ?: Result.failure()
            currentCoroutineContext().ensureActive()
            // The concrete WorkManager result classes are library-restricted. Compare public
            // factory types instead of comparing output data or parsing diagnostic strings.
            outcome = when (result.javaClass) {
                Result.success().javaClass -> WorkOutcome.SUCCEEDED
                Result.failure().javaClass -> WorkOutcome.FAILED
                Result.retry().javaClass -> WorkOutcome.RETRY
                else -> WorkOutcome.UNKNOWN
            }
            return result
        } catch (e: CancellationException) {
            outcome = WorkOutcome.CANCELLED
            throw e
        } catch (e: Exception) {
            outcome = WorkOutcome.FAILED
            throw e
        } finally {
            val finished = System.currentTimeMillis()
            val elapsed = SystemClock.elapsedRealtime() - started
            record { RunHistory.finish(applicationContext, execution, outcome, finished, elapsed) }
        }
    }

    // Diagnostics cannot discard a job, replay it, or swallow host cancellation.
    private suspend fun record(write: () -> Unit) = withContext(NonCancellable + Dispatchers.IO) {
        try {
            write()
        } catch (_: Exception) {
            Log.w(TAG, "Cannot persist worker receipt")
        }
    }
}
