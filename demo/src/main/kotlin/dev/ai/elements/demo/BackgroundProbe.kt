package dev.ai.elements.demo

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.work.ListenableWorker
import androidx.work.workDataOf
import dev.ai.elements.notifications.AgentRunNotifications
import dev.ai.elements.scheduler.WorkRun

/** A local opt-in check. Keep model execution, task inboxes and real prompts out of the probe. */
internal object BackgroundProbe {
    const val NAME = "demo-background-probe"
    const val STARTED = "started"
    const val ELAPSED = "elapsed"
    const val RECREATED = "recreated"
    const val POSTED = "posted"
    const val DELAY_SECONDS = 30L

    fun execute(context: Context, run: WorkRun): ListenableWorker.Result {
        if (run.name != NAME) return ListenableWorker.Result.failure()
        val posted = try {
            notify(context)
        } catch (_: SecurityException) {
            false // Notification access can change between the check and notify().
        }
        return ListenableWorker.Result.success(
            workDataOf(
                STARTED to run.startedAt,
                ELAPSED to (run.startedAt - run.enqueuedAt).coerceAtLeast(0L) / 1000,
                RECREATED to (run.processStartedAt > run.enqueuedAt),
                POSTED to posted,
            ),
        )
    }

    private fun notify(context: Context): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (!manager.areNotificationsEnabled()) return false
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return false
        val channel = AgentRunNotifications.CHANNEL
        AgentRunNotifications(context).ensureChannel()
        if (manager.getNotificationChannel(channel)?.importance == NotificationManager.IMPORTANCE_NONE) return false
        val notification = Notification.Builder(context, channel)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle(context.getString(R.string.scheduler_probe_complete))
            .setContentText(context.getString(R.string.scheduler_probe_body))
            .setTimeoutAfter(120_000)
            .build()
        manager.notify(NAME, 0, notification)
        return true
    }
}
