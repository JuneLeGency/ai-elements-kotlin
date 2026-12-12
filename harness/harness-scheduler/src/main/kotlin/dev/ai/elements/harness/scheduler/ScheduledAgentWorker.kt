package dev.ai.elements.harness.scheduler

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dev.ai.elements.core.chat.ToolApprover
import dev.ai.elements.core.model.TextPart
import dev.ai.elements.harness.runHeadless
import kotlinx.coroutines.CancellationException
import java.time.Instant

/**
 * Run headlessly by default, or submit an occurrence to the app's [ScheduledAgentRoute].
 * Only the headless path posts a notification here. Both update the schedule history.
 */
class ScheduledAgentWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val store = ScheduledTaskStore.get(applicationContext)
        val task = inputData.getString(KEY_TASK)?.let(store::get) ?: return Result.success()
        val host = applicationContext as? ScheduledAgentHost
            ?: return fail(store, task, "The Application does not implement ScheduledAgentHost.")
        var routed = false
        return try {
            val route = (host as? ScheduledTaskRuntimeHost)?.scheduledRoute(task)
            routed = route != null
            val occurrence = store.occurrence(task, runAttemptCount, route) ?: return Result.success()
            val reply = if (route == null) {
                runHeadless(host.scheduledBackend(ToolApprover { false }), task.prompt)
            } else {
                route.execute(task, occurrence) { store.get(task.id) != null }
            }
            val text = reply.parts.filterIsInstance<TextPart>().joinToString("") { it.text }.trim().ifEmpty { "(no answer)" }
            store.update(task.id) { it.copy(lastRunAt = Instant.now().toString(), lastResult = text.take(MAX_RESULT), lastError = null) }
            if (!routed) notify(task, text)
            Result.success()
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            fail(store, task, e.message ?: e.javaClass.simpleName, routed)
        }
    }

    private fun fail(store: ScheduledTaskStore, task: ScheduledTask, message: String, routed: Boolean = false): Result {
        store.update(task.id) { it.copy(lastRunAt = Instant.now().toString(), lastResult = null, lastError = message) }
        if (!routed) notify(task, "Failed: $message")
        return Result.failure()
    }

    private fun notify(task: ScheduledTask, text: String) {
        val context = applicationContext
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Scheduled agent tasks", NotificationManager.IMPORTANCE_DEFAULT))
        val open = context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
            PendingIntent.getActivity(context, task.id.hashCode(), it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
        val icon = context.applicationInfo.icon.takeIf { it != 0 } ?: android.R.drawable.ic_dialog_info
        val notification = android.app.Notification.Builder(context, CHANNEL).setSmallIcon(icon).setContentTitle(task.title)
            .setContentText(text).setStyle(android.app.Notification.BigTextStyle().bigText(text.take(MAX_RESULT)))
            .setContentIntent(open).setAutoCancel(true).build()
        manager.notify(task.id.hashCode(), notification)
    }

    companion object {
        const val KEY_TASK = "task_id"
        /** Notification channel for headless results. Hosts can inspect its system settings. */
        const val CHANNEL = "ai_elements_scheduled_tasks"
        private const val MAX_RESULT = 4_000
    }
}
