package dev.ai.elements.demo

import android.content.Context
import android.provider.Settings
import androidx.work.WorkerParameters
import dev.ai.elements.core.agent.CalculatorTool
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.model.ToolState
import dev.ai.elements.core.provider.openai.OpenAiChatBackend
import dev.ai.elements.harness.ProviderErrorKind
import dev.ai.elements.harness.planning.ClaimTransfer
import dev.ai.elements.harness.planning.GoalPlanDraft
import dev.ai.elements.harness.planning.TaskPlanStore
import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.harness.runtime.FileTaskStore
import dev.ai.elements.harness.runtime.ReadOnlyTaskRunner
import dev.ai.elements.harness.runtime.ReadRecoveryResult
import dev.ai.elements.harness.runtime.ReadRecoverySignal
import dev.ai.elements.harness.runtime.TaskPolicy
import dev.ai.elements.harness.runtime.readFailureKind
import dev.ai.elements.harness.runtime.queuedRetryParent
import dev.ai.elements.harness.scheduler.ReadRecoveryWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/** Synthetic travel fixture only. No normal Demo account or release backend is reachable here. */
class TripRecoveryWorker(context: Context, params: WorkerParameters) : ReadRecoveryWorker(context, params) {
    private fun relayAvailable(port: Int): Boolean {
        val connection = java.net.URL("http://127.0.0.1:$port/ready").openConnection() as java.net.HttpURLConnection
        return try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 2_000
            connection.readTimeout = 2_000
            connection.responseCode == 204
        } catch (_: java.io.IOException) {
            false
        } finally {
            connection.disconnect()
        }
    }

    override suspend fun recoverRead(taskId: String, runId: String): ReadRecoveryResult = withContext(Dispatchers.IO) {
        val app = applicationContext
        check(app.packageName.startsWith("dev.ai.elements.demo.recovery."))
        val root = app.filesDir.resolve("trip")
        val stage = root.resolve("wake-stage")
        stage.writeText("started")
        val prefs = app.getSharedPreferences("trip-wake", Context.MODE_PRIVATE)
        val fixture = requireNotNull(prefs.getString("relay", null))
        val port = prefs.getInt("port", -1)
        require(port in 1024..65535)
        fun valid() = prefs.getString("id", null) == taskId && prefs.getString("run", null) == runId &&
            System.currentTimeMillis() < prefs.getLong("expires", 0L)
        if (!valid()) return@withContext ReadRecoveryResult.STALE
        val boot = Settings.Global.getInt(app.contentResolver, Settings.Global.BOOT_COUNT)
        if (boot <= prefs.getInt("boot", Int.MAX_VALUE) || !relayAvailable(port)) {
            stage.writeText("waiting")
            return@withContext ReadRecoveryResult.WAIT_FOR_NETWORK
        }
        stage.writeText("checking")
        val journal = FileTaskStore(root.resolve("tasks.json"))
        val rows = journal.load()
        val target = rows.singleOrNull { it.id == taskId && it.agent == "hotel" && it.conversationId == "trip" }
            ?: return@withContext ReadRecoveryResult.STALE
        val queued = target.runId != runId
        val prior = if (queued) target.queuedRetryParent() else target.attempts.lastOrNull()
        if (prior == null || prior.runId != runId || prior.status != AgentTaskStatus.FAILED ||
            prior.readFailureKind != ProviderErrorKind.NETWORK || target.attempts.getOrNull(1) != prior ||
            rows.any { it.isActive && it.id != taskId }) return@withContext ReadRecoveryResult.STALE
        val approved = tripDraft(root.resolve("approved.json").readText())
        val plan = approved.approve(true) { id, owner, reference ->
            valid() && tripProof(rows, id, owner, reference)
        }
        val owner = TaskPlanStore(root, "trip", "hotel-3")
        // The original wake may attach only to its immediate, still-unstarted successor.
        if (queued && owner.executionFor("hotel") != "hotel-3") return@withContext ReadRecoveryResult.STALE
        val transfer = plan.transferInterrupted(owner, "hotel", "hotel-2", runId, valid())
        root.resolve("transfer-result").writeText(transfer.name)
        if (transfer == ClaimTransfer.REJECTED || queued && transfer != ClaimTransfer.ALREADY_ACQUIRED) {
            return@withContext ReadRecoveryResult.NEEDS_REVIEW
        }
        stage.writeText("running")
        val outcome = withTimeout(150_000L) {
            val runner = ReadOnlyTaskRunner(this, journal, maxRetries = 3, policy = { task ->
                check(valid() && task.id == taskId && task.agent == "hotel")
                TaskPolicy(allowLocalRestart = true, allowedTools = setOf("calculate"),
                    readOnlyTools = setOf("calculate"), maxToolCalls = 1)
            }, signal = { task ->
                val evidence = task.queuedRetryParent() ?: task.attempts.last()
                if (valid() && evidence.readFailureKind in
                    setOf(ProviderErrorKind.NETWORK, ProviderErrorKind.RATE_LIMITED)) ReadRecoverySignal.TRANSIENT_FAILURE
                else ReadRecoverySignal.STOP
            }) { _, approver ->
                stage.writeText("model")
                OpenAiChatBackend("http://127.0.0.1:$port/v1", "qwen3.6-flash",
                    tools = listOf(CalculatorTool), approver = approver, extraHeaders = mapOf("X-Evaluation" to fixture))
            }
            if (queued) {
                stage.writeText("checking-stale")
                val oldWake = runner.recover(taskId, runId)
                stage.writeText("old-" + oldWake.name.lowercase().replace('_', '-'))
                check(oldWake == ReadRecoveryResult.STALE)
                check(runner.runtime.tasks.value.single { it.id == taskId }.queuedRetryParent()?.runId == runId)
                root.resolve("reused-queue").writeText("verified")
            }
            stage.writeText("resuming")
            runner.recover(taskId, target.runId)
        }
        stage.writeText(outcome.name.lowercase().replace('_', '-'))
        if (outcome != ReadRecoveryResult.COMPLETED) return@withContext outcome
        val saved = journal.load()
        val result = saved.single { it.id == taskId }
        val refreshed = approved.approve(true) { id, worker, ref -> valid() && tripProof(saved, id, worker, ref) }
        check(refreshed.complete(owner, "hotel", result.runId))
        // KTX edit returns Unit. The test must see a successful durable revocation before publishing its marker.
        @Suppress("UseKtx")
        check(prefs.edit().remove("relay").remove("id").commit())
        root.resolve("worker-done").writeText("verified $boot ${android.os.Process.myPid()}")
        outcome
    }
}

internal fun tripDraft(raw: String, last: String = "total"): GoalPlanDraft {
    val draft = GoalPlanDraft.parseJson(raw, maxSteps = 3)
    require(draft.steps.map { it.id } == listOf("rail", "hotel", last))
    require(draft.prerequisites() == mapOf(last to setOf("rail", "hotel")))
    return draft
}

internal fun tripReceipt(row: AgentTask): String? {
    val expected = mapOf("rail" to "258", "hotel" to "350", "net" to "568")
    val call = row.messages.flatMap { it.parts }.filterIsInstance<ToolPart>().singleOrNull() ?: return null
    return call.output?.takeIf { row.status == AgentTaskStatus.COMPLETED && call.name == "calculate" &&
        call.state == ToolState.OUTPUT_AVAILABLE && !call.preliminary && it == expected[row.agent] }
}

internal fun tripProof(rows: List<AgentTask>, id: String, writer: String, reference: String): Boolean {
    val row = rows.singleOrNull { it.agent == id && it.conversationId == "trip" } ?: return false
    val expectedWriter = if (id == "hotel") "hotel-3" else "$id-1"
    return row.runId == reference && writer == expectedWriter && tripReceipt(row) != null
}
