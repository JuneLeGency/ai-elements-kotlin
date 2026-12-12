package dev.ai.elements.scheduler

import android.content.Context
import android.os.Process
import android.os.SystemClock
import android.util.AtomicFile
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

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
        // Diagnostics must never cause an otherwise valid job to be dropped or replayed.
        withContext(Dispatchers.IO) {
            try {
                RunHistory.append(applicationContext, run)
            } catch (e: IOException) {
                Log.w(TAG, "Cannot persist worker start", e)
            }
        }
        val host = applicationContext as? ScheduledWorkHost ?: return Result.failure()
        return host.runScheduledWork(run)
    }
}

/** Single-process history for the default WorkManager process. Newest entry first. */
internal object RunHistory {
    private const val LIMIT = 100
    private fun file(context: Context) = AtomicFile(File(context.noBackupFilesDir, "ai-elements-work-starts.json"))

    @Synchronized
    fun read(context: Context): List<WorkRun> {
        val source = file(context)
        if (!source.baseFile.exists()) return emptyList()
        return try {
            val values = JSONArray(source.readFully().decodeToString())
            List(values.length()) { index ->
                val item = values.getJSONObject(index)
                WorkRun(
                    item.getString("name"), item.getString("id"), WorkMode.valueOf(item.getString("mode")),
                    item.getLong("enqueued"), item.getLong("started"), item.getLong("processStart"),
                    item.getInt("pid"), item.getInt("attempt"),
                )
            }
        } catch (_: JSONException) {
            emptyList()
        } catch (_: IllegalArgumentException) {
            emptyList()
        }
    }

    @Synchronized
    fun append(context: Context, run: WorkRun) {
        val records = JSONArray()
        for (item in listOf(run) + read(context).take(LIMIT - 1)) {
            records.put(JSONObject().apply {
                put("name", item.name)
                put("id", item.workId)
                put("mode", item.mode.name)
                put("enqueued", item.enqueuedAt)
                put("started", item.startedAt)
                put("processStart", item.processStartedAt)
                put("pid", item.pid)
                put("attempt", item.attempt)
            })
        }
        val target = file(context)
        val stream = target.startWrite()
        try {
            stream.write(records.toString().encodeToByteArray())
            target.finishWrite(stream)
        } catch (e: IOException) {
            target.failWrite(stream)
            throw e
        }
    }

    @Synchronized
    fun clear(context: Context) = file(context).delete()
}
