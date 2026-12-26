package dev.ai.elements.demo

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.ai.elements.harness.scheduler.ReadRecoveryWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Registered by the isolated evaluation manifest only. Normal builds have no boot receiver here. */
class TripBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED ||
            !context.packageName.startsWith("dev.ai.elements.demo.recovery.")) return
        val app = context.applicationContext
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val prefs = app.getSharedPreferences("trip-wake", Context.MODE_PRIVATE)
                val task = prefs.getString("id", null) ?: return@launch
                val run = prefs.getString("run", null) ?: return@launch
                if (System.currentTimeMillis() >= prefs.getLong("expires", 0L)) return@launch
                val marker = app.filesDir.resolve("trip/boot-observed")
                marker.writeText("received")
                // Reuse the exact key. KEEP preserves any already rescheduled work.
                ReadRecoveryWorker.enqueue(app, TripRecoveryWorker::class.java, task, run)
                marker.writeText("registered")
            } catch (_: Exception) {
                // Leave the original durable request intact for the next host reconciliation.
            } finally {
                pending.finish()
            }
        }
    }
}
