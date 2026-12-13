package dev.ai.elements.scheduler

import android.content.Context
import android.util.AtomicFile
import java.io.File
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Single-process history for WorkManager's default process. The on-disk start never implies success. */
internal object RunHistory {
    private const val LIMIT = 100
    private val running = mutableSetOf<String>()
    private fun file(context: Context) = AtomicFile(File(context.noBackupFilesDir, "ai-elements-work-starts.json"))

    @Synchronized
    fun read(context: Context): List<WorkReceipt> {
        val source = file(context)
        if (!source.baseFile.exists()) return emptyList()
        val values = try {
            JSONArray(source.readFully().decodeToString())
        } catch (_: JSONException) {
            return emptyList()
        }
        return (0 until values.length()).mapNotNull { index ->
            val item = values.optJSONObject(index) ?: return@mapNotNull null
            val run = try {
                WorkRun(
                    item.getString("name"), item.getString("id"), WorkMode.valueOf(item.getString("mode")),
                    item.getLong("enqueued"), item.getLong("started"), item.getLong("processStart"),
                    item.getInt("pid"), item.getInt("attempt"),
                )
            } catch (_: JSONException) {
                return@mapNotNull null
            } catch (_: IllegalArgumentException) {
                return@mapNotNull null
            }
            val id = item.optString("execution").takeIf { it.isNotBlank() }
            val finished = item.optLong("finished", -1).takeIf { it >= 0 }
            val elapsed = item.optLong("elapsed", -1).takeIf { it >= 0 }
            val outcome = when {
                id in running -> WorkOutcome.RUNNING
                id == null || finished == null || elapsed == null -> WorkOutcome.UNKNOWN
                else -> WorkOutcome.entries.firstOrNull { it.name == item.optString("outcome") && it != WorkOutcome.RUNNING }
                    ?: WorkOutcome.UNKNOWN
            }
            WorkReceipt(id, run, outcome, finished, elapsed)
        }.take(LIMIT)
    }

    @Synchronized
    fun start(context: Context, run: WorkRun, id: String) {
        val start = WorkReceipt(id, run, WorkOutcome.UNKNOWN, null, null)
        write(context, listOf(start) + read(context).take(LIMIT - 1))
        running.add(id)
    }

    @Synchronized
    fun finish(context: Context, id: String, outcome: WorkOutcome, finished: Long, elapsed: Long) {
        running.remove(id)
        val records = read(context).toMutableList()
        val index = records.indexOfFirst { it.executionId == id }
        if (index < 0) return // Cleared or evicted while running. Never recreate the record.
        records[index] = WorkReceipt(id, records[index].run, outcome, finished, elapsed)
        write(context, records)
    }

    private fun write(context: Context, receipts: List<WorkReceipt>) {
        val records = JSONArray()
        for (receipt in receipts) {
            val item = receipt.run
            records.put(JSONObject().apply {
                put("name", item.name)
                put("id", item.workId)
                put("mode", item.mode.name)
                put("enqueued", item.enqueuedAt)
                put("started", item.startedAt)
                put("processStart", item.processStartedAt)
                put("pid", item.pid)
                put("attempt", item.attempt)
                put("execution", receipt.executionId)
                put("finished", receipt.finishedAt)
                put("elapsed", receipt.elapsedMillis)
                if (receipt.finishedAt != null) put("outcome", receipt.outcome.name)
            })
        }
        val target = file(context)
        val stream = target.startWrite()
        try {
            stream.write(records.toString().encodeToByteArray())
            target.finishWrite(stream)
        } catch (e: Exception) {
            target.failWrite(stream)
            throw e
        }
    }

    @Synchronized
    fun clear(context: Context) {
        file(context).delete()
        running.clear()
    }
}
