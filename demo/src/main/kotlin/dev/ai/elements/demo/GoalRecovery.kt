package dev.ai.elements.demo

import android.content.Context
import androidx.work.WorkerParameters
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.harness.runtime.DependencyState
import dev.ai.elements.harness.runtime.ReadRecoveryResult
import dev.ai.elements.harness.scheduler.ReadRecoveryWorker
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal fun localJoinEndpoint(url: String) = url.toHttpUrlOrNull()?.host in setOf("127.0.0.1", "::1")

internal suspend fun armJoinRecovery(context: Context, task: AgentTask, endpoint: String) {
    if (localJoinEndpoint(endpoint)) {
        ReadRecoveryWorker.enqueueLocal(context, JoinRecoveryWorker::class.java, task.id, task.runId, 15_000L)
    } else {
        ReadRecoveryWorker.enqueue(context, JoinRecoveryWorker::class.java, task.id, task.runId, 15_000L)
    }
}

internal val AgentTask.recoverJoin get() = isDependentGoal && "/recover-join/" in agent

internal fun AgentTask.canRecoverJoin(now: Long): Boolean {
    val attempt = attempts.singleOrNull() ?: return false
    val started = attempt.startedAt ?: return false
    return recoverJoin && !reviewBeforeJoin && !isDraftStage && !isFinalStage && notePin.isEmpty() &&
        status == AgentTaskStatus.INTERRUPTED && restartable && followUps.isEmpty() &&
        attempt.runId == runId && attempt.status == status && attempt.restartedFrom == null &&
        attempt.toolCalls == 0 && attempt.decisions.isEmpty() &&
        now >= started && now - started < 600_000L
}

/** A wake is not a grant. Only the first interrupted, tool-free synthesis can be restarted. */
class JoinRecoveryWorker(context: Context, params: WorkerParameters) : ReadRecoveryWorker(context, params) {
    override suspend fun recoverRead(taskId: String, runId: String): ReadRecoveryResult {
        val app = applicationContext as DemoApplication
        val runtime = app.tasks
        runtime.restore()
        val original = runtime.tasks.value.singleOrNull { it.id == taskId && it.runId == runId && it.recoverJoin }
            ?: return ReadRecoveryResult.STALE
        if (original.isActive) {
            // A slow live request must never race an automatic retry.
            return if (runtime.await(taskId, runId)?.status == AgentTaskStatus.COMPLETED)
                ReadRecoveryResult.COMPLETED else ReadRecoveryResult.STALE
        }
        if (!original.canRecoverJoin(System.currentTimeMillis())) return ReadRecoveryResult.STALE
        app.personalAutomation.awaitReportHistory()
        if (!app.settings.personalMode.value || !app.dependentGoals.valid(original) ||
            app.dependentGoals.progress(original).state != DependencyState.READY ||
            !runtime.restart(taskId, runId)) return ReadRecoveryResult.POLICY_BLOCKED
        val next = runtime.tasks.value.singleOrNull {
            it.id == taskId && it.attempts.lastOrNull()?.restartedFrom == runId
        } ?: return ReadRecoveryResult.STALE
        return withTimeoutOrNull(210_000L) {
            if (runtime.await(taskId, next.runId)?.status == AgentTaskStatus.COMPLETED)
                ReadRecoveryResult.COMPLETED else ReadRecoveryResult.NEEDS_REVIEW
        } ?: ReadRecoveryResult.NEEDS_REVIEW
    }
}
