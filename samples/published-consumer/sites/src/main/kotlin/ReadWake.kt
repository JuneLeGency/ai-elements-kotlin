package dev.ai.elements.samples.sites

import android.content.Context
import androidx.work.WorkerParameters
import dev.ai.elements.harness.runtime.ReadOnlyTaskRunner
import dev.ai.elements.harness.runtime.ReadRecoveryResult
import dev.ai.elements.harness.scheduler.ReadRecoveryWorker
import dev.ai.elements.harness.scheduler.EffectRecoveryWorker

/** Only the host knows how a generation maps to an authorized receiver and private journal. */
fun interface ReceiptOwner {
    suspend fun checkDueForScope(scope: String): Long?
}

class ReceiptWake(context: Context, params: WorkerParameters) : EffectRecoveryWorker(context, params) {
    override suspend fun checkEffects(scope: String): Long? =
        (applicationContext as? ReceiptOwner)?.checkDueForScope(scope)
}

/** The app retains the original recipient and checks consent for this exact task and run. */
fun interface ReadQueueOwner {
    fun authorizedRunner(taskId: String, runId: String): ReadOnlyTaskRunner?
}

class ReadWake(context: Context, params: WorkerParameters) : ReadRecoveryWorker(context, params) {
    override suspend fun recoverRead(taskId: String, runId: String): ReadRecoveryResult {
        val owner = applicationContext as? ReadQueueOwner ?: return ReadRecoveryResult.POLICY_BLOCKED
        val runner = owner.authorizedRunner(taskId, runId) ?: return ReadRecoveryResult.POLICY_BLOCKED
        return runner.recover(taskId, runId)
    }
}

suspend fun wakeWhenConnected(context: Context, taskId: String, runId: String) {
    ReadRecoveryWorker.enqueue(context, ReadWake::class.java, taskId, runId)
}

suspend fun wakeLocalRead(context: Context, taskId: String, runId: String) {
    ReadRecoveryWorker.enqueueLocal(context, ReadWake::class.java, taskId, runId)
}
