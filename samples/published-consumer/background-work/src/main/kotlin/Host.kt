package dev.ai.elements.samples.backgroundwork

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.work.ListenableWorker
import dev.ai.elements.scheduler.ScheduledWorkHost
import dev.ai.elements.scheduler.WorkRun
import kotlinx.coroutines.awaitCancellation

/** No Activity, agent, model credentials or network required. */
class Host : Application(), ScheduledWorkHost {
    override suspend fun runScheduledWork(run: WorkRun): ListenableWorker.Result {
        // A real host would resolve the opaque key and check current consent before doing the work.
        when (run.name) {
            "test-failure" -> return ListenableWorker.Result.failure()
            "test-retry" -> if (run.attempt == 0) return ListenableWorker.Result.retry()
            "test-block" -> awaitCancellation()
        }
        if (run.name in setOf("once", "urgent", "periodic")) notifyStart(run)
        return ListenableWorker.Result.success()
    }

    private fun notifyStart(run: WorkRun) {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val manager = getSystemService(NotificationManager::class.java)
        if (!manager.areNotificationsEnabled()) return
        val channel = "scheduler_sample"
        manager.createNotificationChannel(NotificationChannel(channel, getString(R.string.title), NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = Notification.Builder(this, channel)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle(getString(R.string.executed))
            .setContentText(getString(R.string.process, run.mode, run.pid))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        manager.notify(run.workId.hashCode(), notification)
    }
}
