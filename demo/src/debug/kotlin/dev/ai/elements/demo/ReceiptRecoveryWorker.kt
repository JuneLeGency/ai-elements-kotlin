package dev.ai.elements.demo

import android.content.Context
import androidx.work.WorkerParameters
import dev.ai.elements.harness.runtime.EffectJournal
import dev.ai.elements.harness.runtime.EffectStatus
import dev.ai.elements.harness.scheduler.EffectRecoveryWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Isolated test receiver. No real external writes or live service credentials. */
class ReceiptRecoveryWorker(context: Context, params: WorkerParameters) : EffectRecoveryWorker(context, params) {
    override suspend fun checkEffects(scope: String): Long? = withContext(Dispatchers.IO) {
        val app = applicationContext as DemoApplication
        check(app.packageName.startsWith("dev.ai.elements.demo.recovery."))
        app.tasks.restore()
        val done = app.tasks.tasks.value.singleOrNull { it.runId == scope } ?: return@withContext null
        val effects = EffectJournal(app.filesDir.resolve("effects.json"))
        val next = effects.checkDue(System.currentTimeMillis(), 2_000, 2, 1, {
            it.runId == scope && it.taskId == done.id && app.runtime.hasParentGrant(done)
        }) {
            check(app.filesDir.resolve("remote-receipt").readLines().single() == it.key)
            app.filesDir.resolve("polls").appendText("${it.checks} ${System.currentTimeMillis()}\n")
            EffectStatus.UNKNOWN
        }
        if (next == null) app.filesDir.resolve("review-ready").writeText("ready")
        next
    }
}
