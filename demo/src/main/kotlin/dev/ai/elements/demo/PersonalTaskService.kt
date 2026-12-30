package dev.ai.elements.demo

import android.app.ActivityManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.harness.runtime.DeliveryBlockReason
import dev.ai.elements.harness.runtime.DeliveryChannel
import dev.ai.elements.harness.runtime.DeliveryFailure
import dev.ai.elements.harness.runtime.DeliveryOutcome
import dev.ai.elements.harness.runtime.DeliveryVerdict
import dev.ai.elements.harness.runtime.TaskOutbox
import dev.ai.elements.harness.runtime.TaskDelivery
import dev.ai.elements.harness.runtime.deliveryFor
import dev.ai.elements.harness.runtime.reviewBeforeDelivery
import dev.ai.elements.harness.runtime.runSnapshot
import dev.ai.elements.harness.runtime.verifyPostWriteObservation
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.notifications.AgentRunNotifications
import dev.ai.elements.ui.chat.AgentProgress
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.ZonedDateTime
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

private const val RUNNING_ID = 4103
private const val ACTION_STOP_PREFIX = "dev.ai.elements.demo.STOP_TASK."
internal const val EXTRA_PERSONAL_CONVERSATION = "dev.ai.elements.demo.PERSONAL_CONVERSATION"
internal const val EXTRA_PERSONAL_TASK = "dev.ai.elements.demo.PERSONAL_TASK"
internal const val EXTRA_PERSONAL_RUN = "dev.ai.elements.demo.PERSONAL_RUN"

/**
 * Select the single highest-priority active task for the ongoing Live Update notification while
 * at least one task is actively `RUNNING` (keeping the `dataSync` foreground service strictly
 * scoped to executing work). Prioritizes `WAITING_APPROVAL` > `WAITING_INPUT` > `RUNNING` >
 * `QUEUED` so a blocked decision is never hidden behind a background job.
 */
internal fun prioritizeActiveTask(tasks: List<AgentTask>): AgentTask? {
    if (tasks.none { it.status == AgentTaskStatus.RUNNING }) return null
    return tasks.filter { it.isActive }.minByOrNull { task ->
        when (task.status) {
            AgentTaskStatus.WAITING_APPROVAL -> 0
            AgentTaskStatus.WAITING_INPUT -> 1
            AgentTaskStatus.RUNNING -> 2
            AgentTaskStatus.QUEUED -> 3
            else -> 4
        }
    }
}

internal fun parseStopAction(action: String?, taskId: String?, runId: String?): Pair<String, String>? {
    if (action?.startsWith(ACTION_STOP_PREFIX) != true) return null
    if (taskId.isNullOrBlank() || runId.isNullOrBlank()) return null
    return taskId to runId
}

internal fun shouldStopImmediately(observerActive: Boolean, head: AgentTask?): Boolean =
    observerActive && head == null

private fun Context.taskStopIntent(task: AgentTask): PendingIntent =
    PendingIntent.getService(
        this,
        "$ACTION_STOP_PREFIX${task.id}:${task.runId}".hashCode(),
        Intent(this, PersonalTaskService::class.java)
            .setAction("$ACTION_STOP_PREFIX${task.id}.${task.runId}")
            .putExtra(EXTRA_PERSONAL_TASK, task.id)
            .putExtra(EXTRA_PERSONAL_RUN, task.runId),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

// Android compares PendingIntents by their action, ignoring extras. Never update a held
// attention intent in place when another question arrives in the same run.
internal const val ATTENTION_PREFIX = "dev.ai.elements.demo.ATTENTION."
internal fun AgentTask.attentionAction(): String? = if (needsAttention) {
    ATTENTION_PREFIX + deliveryFor(DeliveryChannel.REQUIRE_ATTENTION).key
} else null

internal fun Context.taskNotificationIntent(task: AgentTask): Intent =
    Intent(this, MainActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK)
        .setAction(task.attentionAction() ?: "dev.ai.elements.demo.OPEN_TASK.${task.id}.${task.runId}")
        .putExtra(EXTRA_PERSONAL_CONVERSATION, task.conversationId)
        .putExtra(EXTRA_PERSONAL_TASK, task.id)
        .putExtra(EXTRA_PERSONAL_RUN, task.runId)

private fun Context.openTask(task: AgentTask): PendingIntent =
    PendingIntent.getActivity(this, 0, taskNotificationIntent(task), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

/** The Application owns the runs. Only keep the service while work is actually executing. */
class PersonalTaskService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observer: Job? = null
    @Volatile private var latestStartId: Int = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latestStartId = startId
        val notifications = AgentRunNotifications(this).also { it.ensureChannel() }
        val app = application as DemoApplication
        val runtime = app.tasks
        val tasks = runtime.tasks
        val runningCount = tasks.value.count { it.status == AgentTaskStatus.RUNNING }
        val first = prioritizeActiveTask(tasks.value)
        ServiceCompat.startForeground(
            this, RUNNING_ID,
            notifications.running(
                first?.let { AgentProgress.of(it.asView()) } ?: AgentProgress(AgentProgress.Phase.WORKING),
                getString(R.string.personal_running, runningCount),
                first?.let { openTask(it) },
                first?.let { taskStopIntent(it) },
                startedAtMs = first?.createdAt ?: System.currentTimeMillis(),
            ),
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
        )
        parseStopAction(
            intent?.action,
            intent?.getStringExtra(EXTRA_PERSONAL_TASK),
            intent?.getStringExtra(EXTRA_PERSONAL_RUN),
        )?.let { (stopTaskId, stopRunId) ->
            // Dispatch on the application scope so immediate stopSelf()/onDestroy() cannot abort cancellation.
            app.cancelTask(stopTaskId, stopRunId)
        }
        // Promote before checking for completion, even if a fast backend finished during startup.
        // If an active observer already settled on null, distinctUntilChanged will not re-emit for this startId.
        if (shouldStopImmediately(observer != null, first)) {
            stopSelf(latestStartId)
        }
        // Keep the Live Update notification synchronized with redacted task progress while active.
        if (observer == null) {
            observer = scope.launch {
                tasks.map { list ->
                    val count = list.count { it.status == AgentTaskStatus.RUNNING }
                    val head = prioritizeActiveTask(list)
                    Triple(count, head?.let { AgentProgress.of(it.asView()) }, head)
                }.distinctUntilChanged { a, b ->
                    a.first == b.first && a.second == b.second && a.third?.id == b.third?.id && a.third?.runId == b.third?.runId
                }.collect { (count, progress, head) ->
                    if (count == 0 || head == null) {
                        stopSelf(latestStartId)
                    } else {
                        notifications.post(
                            RUNNING_ID,
                            notifications.running(
                                progress ?: AgentProgress(AgentProgress.Phase.WORKING),
                                getString(R.string.personal_running, count),
                                openTask(head),
                                taskStopIntent(head),
                                startedAtMs = head.createdAt,
                            ),
                        )
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}

/** Foreground service promotion cannot wait for a notification receipt to hit disk. */
internal suspend fun DemoApplication.observeTaskNotifications() = coroutineScope {
    launch {
        val app = this@observeTaskNotifications
        tasks.tasks.map { list ->
            list.filter { it.status == AgentTaskStatus.RUNNING }.map { it.id to it.runId }
        }.distinctUntilChanged().collect { running ->
            if (running.isNotEmpty()) {
                try {
                    ContextCompat.startForegroundService(app, Intent(app, PersonalTaskService::class.java))
                } catch (_: IllegalStateException) {
                    // Android may disallow promotion when restoring tasks from the background.
                } catch (_: SecurityException) {
                    // The persisted inbox remains available without foreground privileges.
                }
            }
        }
    }
    personalAutomation.alerts.observe(taskAlertResumes)
}

internal fun DemoApplication.newTaskAlertDelivery(): TaskAlertDelivery {
    val notifications = AgentRunNotifications(this).also { it.ensureChannel() }
    val manager = getSystemService(NotificationManager::class.java)
    return TaskAlertDelivery(
        tasks.tasks, TaskOutbox(filesDir.resolve("personal-alerts.json")), personalAutomation.policy,
        cancel = { manager.cancel(it, 0) },
        post = { task, retry, key -> deliverAlert(task, retry, key, notifications, manager) },
        report = personalAutomation::report, forget = personalAutomation::forget, wake = personalAutomation::wakeAt,
        currentGrant = runtime::hasParentGrant,
        reports = personalAutomation.reports,
        permits = personalAutomation::permitsDelivery,
        retryDelayMillis = 30_000L, busyDelayMillis = 5_000L,
        briefDeadline = personalAutomation::refreshBriefs,
        reviewDelivery = { task ->
            reviewBeforeDelivery(
                task = task,
                currentGrant = { runtime.hasParentGrant(task) && DeliveryChannel.CHAT in personalAutomation.policy.value.channels },
                verifyEvidence = { candidate, _ ->
                    !personalAutomation.policy.value.requirePostWriteObservation ||
                        verifyPostWriteObservation(candidate).verified
                },
            )
        },
    )
}

/** Map [reviewBeforeDelivery] verdicts on completed chat reports to retry/stop outcomes. */
internal fun classifyChatDelivery(task: AgentTask, review: (AgentTask) -> DeliveryVerdict): DeliveryOutcome {
    // Non-completed terminal reports (FAILED / INTERRUPTED) still surface honestly in chat.
    if (task.status != AgentTaskStatus.COMPLETED) return DeliveryOutcome.ACCEPTED
    val verdict = review(task)
    if (verdict.mayDeliver) return DeliveryOutcome.ACCEPTED
    return when {
        DeliveryBlockReason.AUTHORIZATION_CHANGED in verdict.reasons -> DeliveryOutcome.AUTHORIZATION_REVOKED
        DeliveryBlockReason.WRITE_UNCONFIRMED in verdict.reasons ||
            DeliveryBlockReason.EXECUTION_INCOMPLETE in verdict.reasons ||
            DeliveryBlockReason.EVIDENCE_UNVERIFIED in verdict.reasons -> DeliveryOutcome.PERMANENT_FAILURE
        DeliveryBlockReason.FOLLOW_UP_PENDING in verdict.reasons -> DeliveryOutcome.PARENT_BUSY
        else -> DeliveryOutcome.TRANSIENT_FAILURE
    }
}

/** One owner for task changes, Android resume signals and WorkManager deadline wake-ups. */
internal class TaskAlertDelivery(
    private val snapshots: StateFlow<List<AgentTask>>,
    private val outbox: TaskOutbox,
    private val policy: StateFlow<DeliveryPreferences>,
    private val cancel: (String) -> Unit,
    private val post: (task: AgentTask, retry: Boolean, deliveryKey: String) -> Boolean,
    private val report: suspend (AgentTask) -> Unit,
    private val forget: suspend (String) -> Unit,
    private val wake: suspend (Long) -> Unit,
    private val briefDeadline: suspend () -> Long? = { null },
    private val clock: () -> ZonedDateTime = { ZonedDateTime.now() },
    private val reviewDelivery: (AgentTask) -> DeliveryVerdict = { task ->
        reviewBeforeDelivery(task, currentGrant = { true })
    },
    private val retryDelayMillis: Long = 0L,
    private val maxDeliveryAttempts: Int = 5,
    private val busyDelayMillis: Long = 0L,
    private val currentGrant: (AgentTask) -> Boolean = { true },
    private val reports: StateFlow<List<TaskReport>> = MutableStateFlow(emptyList()),
    private val permits: (AgentTask, DeliveryChannel) -> Boolean = { _, _ -> true },
) {
    private val lock = Mutex()
    private val outstanding = MutableStateFlow(0)
    val pending = outstanding.asStateFlow()
    private val blocked = MutableStateFlow<List<DeliveryFailure>>(emptyList())
    val failures: StateFlow<List<DeliveryFailure>> = blocked.asStateFlow()
    private var previous = emptyMap<String, AgentTask>()
    private var lastPolicy: DeliveryPreferences? = null
    private var scheduledWake: Long? = null

    suspend fun observe(resumes: StateFlow<Long>) {
        val changes = snapshots.map { list ->
            list.map { task -> task.copy(messages = emptyList(), followUps = emptyList()) }
        }.distinctUntilChanged()
        combine(changes, resumes, policy, reports) { _, _, _, _ -> Unit }.collect {
            try {
                reconcile()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // A disk error can be retried manually, on resume or on the next state change.
                outstanding.value = -1
            }
        }
    }

    suspend fun reconcile(): Long? = lock.withLock {
        val current = snapshots.value.associateBy { it.id }
        // The empty projection before task restoration cannot invalidate old receipts.
        if (current.isEmpty() && previous.isEmpty()) return@withLock null
        val config = policy.value
        val now = clock()
        val millis = now.toInstant().toEpochMilli()
        val quietUntil = config.quietUntil(now)
        // A pending alert can belong to an earlier process. Mark it due now outside of
        // quiet hours, before admitting new alerts, so the old item is still a retry.
        if (quietUntil > 0 || lastPolicy?.quiet != config.quiet || lastPolicy?.endHour != config.endHour ||
            lastPolicy?.startHour != config.startHour
        ) outbox.rescheduleAlerts(quietUntil.takeIf { it > 0 } ?: millis)
        for (id in previous.keys - current.keys) {
            cancel(id)
            outbox.forget(id)
            forget(id)
        }
        for ((id, task) in current) {
            val old = previous[id]
            if (old == task && lastPolicy == config) continue
            // StateFlow can coalesce a finished run and an immediate follow-up. Recreate
            // only chat receipts from the original message IDs, never an old human request.
            if (old == null || old.runId != task.runId || old.attempts.size != task.attempts.size) {
                for (attempt in task.attempts) {
                    val historical = task.previousReport(attempt.runId) ?: continue
                    outbox.enqueue(historical, config.allowedDestinations(historical))
                }
            }
            val channels = config.allowedDestinations(task)
            if (task.needsAttention && DeliveryChannel.REQUIRE_ATTENTION !in channels ||
                !task.needsAttention && (DeliveryChannel.NOTIFY !in channels || old?.needsAttention == true ||
                    task.status == AgentTaskStatus.INTERRUPTED)
            ) cancel(id)
            outbox.enqueue(task, channels, quietUntil)
        }
        var crossedIntoQuietHours = 0L
        val left = outbox.flushClassified(
            nowMs = millis,
            maxAttempts = maxDeliveryAttempts,
            retryDelayMillis = retryDelayMillis,
            busyDelayMillis = busyDelayMillis,
        ) { item ->
            currentCoroutineContext().ensureActive()
            // A stale request can be answered or removed while the file write suspends.
            val owner = snapshots.value.firstOrNull { it.id == item.taskId } ?: return@flushClassified DeliveryOutcome.ACCEPTED
            val task = when {
                item.matches(owner) -> owner
                item.channel == DeliveryChannel.CHAT -> owner.previousReport(item.runId)?.takeIf(item::matches)
                else -> null
            } ?: return@flushClassified DeliveryOutcome.ACCEPTED
            if (item.channel !in policy.value.destinations(task)) return@flushClassified DeliveryOutcome.ACCEPTED
            if (!permits(task, item.channel)) return@flushClassified DeliveryOutcome.ACCEPTED
            if (!currentGrant(task)) return@flushClassified DeliveryOutcome.AUTHORIZATION_REVOKED
            when (item.channel) {
                DeliveryChannel.CHAT -> {
                    // The task link exposes all files. The host does not copy them into the chat.
                    if (item.attachmentId != null) {
                        DeliveryOutcome.ACCEPTED
                    } else {
                        val outcome = classifyChatDelivery(task, reviewDelivery)
                        if (outcome == DeliveryOutcome.ACCEPTED) report(task)
                        outcome
                    }
                }
                DeliveryChannel.INBOX -> DeliveryOutcome.ACCEPTED // The persisted unread flag is the inbox item.
                else -> {
                    // A file write or a long batch may have crossed the start of quiet hours.
                    val until = policy.value.quietUntil(clock())
                    if (until > 0) {
                        crossedIntoQuietHours = until
                        DeliveryOutcome.TRANSIENT_FAILURE
                    } else if (post(task, previous[task.id] == task || item.notBeforeMs > 0, item.key)) {
                        DeliveryOutcome.ACCEPTED
                    } else {
                        DeliveryOutcome.TRANSIENT_FAILURE
                    }
                }
            }
        }
        blocked.value = reconcileCommittedReports()
        if (crossedIntoQuietHours > 0) outbox.rescheduleAlerts(crossedIntoQuietHours)
        outstanding.value = left.size
        // Quiet hours only defer alerts. A chat retry may be due long before morning.
        val alertDeadline = left.map { item ->
            when (item.channel) {
                DeliveryChannel.NOTIFY, DeliveryChannel.REQUIRE_ATTENTION -> maxOf(item.notBeforeMs, crossedIntoQuietHours)
                else -> item.notBeforeMs
            }
        }.filter { it > millis }.minOrNull()
        // An unreadable optional model ledger must not strand a pending system alert.
        val brief = try {
            briefDeadline()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            outstanding.value = -1
            null
        }
        val deadline = listOfNotNull(alertDeadline, brief).minOrNull()
        if (deadline != null && deadline != scheduledWake) wake(deadline)
        scheduledWake = deadline
        previous = current
        lastPolicy = config
        deadline
    }

    /** Reopen only the local receipt, never the model, tools or notification destination. */
    private suspend fun reconcileCommittedReports(): List<DeliveryFailure> {
        val failures = outbox.failures()
        if (failures.isEmpty() || reports.value.isEmpty()) return failures
        var changed = false
        for (failure in failures) {
            if (failure.channel != DeliveryChannel.CHAT || failure.reason != DeliveryOutcome.TRANSIENT_FAILURE) continue
            val proof = reports.value.singleOrNull { it.taskId == failure.taskId && it.runId == failure.runId } ?: continue
            val item = TaskDelivery(proof.taskId, proof.runId, proof.conversationId, DeliveryChannel.CHAT,
                proof.status, requestId = null, attachmentId = null, notBeforeMs = 0L)
            fun allowed(): Boolean {
                val owner = snapshots.value.singleOrNull { it.id == proof.taskId } ?: return false
                val task = if (owner.runId == proof.runId) owner else owner.previousReport(proof.runId) ?: return false
                return item.matches(task) && DeliveryChannel.CHAT in policy.value.destinations(task) &&
                    currentGrant(task) && permits(task, DeliveryChannel.CHAT)
            }
            if (outbox.confirmLocalDelivery(failure, item, ::allowed) {
                    reports.value.singleOrNull { it.taskId == proof.taskId && it.runId == proof.runId } == proof
                }) changed = true
        }
        return if (changed) outbox.failures() else failures
    }

    private fun DeliveryPreferences.allowedDestinations(task: AgentTask) =
        destinations(task).filterTo(mutableSetOf()) { permits(task, it) }

    private fun DeliveryPreferences.destinations(task: AgentTask): Set<DeliveryChannel> = when {
        task.needsAttention -> channels.filterTo(mutableSetOf()) { it == DeliveryChannel.REQUIRE_ATTENTION }
        task.isActive || task.reportedInline || task.inlinePending ||
            task.status == AgentTaskStatus.CANCELLED -> emptySet()
        !task.unread -> channels.intersect(setOf(DeliveryChannel.CHAT))
        else -> channels - DeliveryChannel.REQUIRE_ATTENTION
    }

    private fun AgentTask.previousReport(previousRun: String): AgentTask? {
        if (previousRun == runId) return null
        val attempt = attempts.firstOrNull { it.runId == previousRun } ?: return null
        if (attempt.status != AgentTaskStatus.COMPLETED || attempt.continued || attempt.reportedInline) return null
        val snapshot = runSnapshot(previousRun) ?: return null
        val reply = snapshot.messages.singleOrNull() ?: return null
        return copy(
            goal = snapshot.goal,
            runId = previousRun, status = attempt.status, finishedAt = attempt.finishedAt, messages = listOf(reply),
            historyStart = 0, followUps = emptyList(),
            unread = false, approvalId = null, input = null, error = null, inlinePending = false, reportedInline = false,
        )
    }
}

private fun DemoApplication.deliverAlert(
    task: AgentTask,
    retry: Boolean,
    deliveryKey: String,
    notifications: AgentRunNotifications,
    manager: NotificationManager,
): Boolean {
    if (!retry && !task.needsAttention && isVisible()) return true
    if (!manager.areNotificationsEnabled()) return false
    if (Build.VERSION.SDK_INT >= 26 &&
        manager.getNotificationChannel(notifications.channelId)?.importance == NotificationManager.IMPORTANCE_NONE
    ) return false
    if (Build.VERSION.SDK_INT >= 33 &&
        checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
    ) return false

    // A process can die between posting and committing its receipt. Reuse only a matching
    // active alert. A newer approval in the same task needs its own notification.
    if (manager.activeNotifications.any {
        it.tag == task.id && it.id == 0 && it.notification.extras.getString(DELIVERY_KEY) == deliveryKey
    }) return true
    // Keep prompts, tool arguments and generated content out of the system notification.
    val title = getString(R.string.personal_center)
    val progress = AgentProgress.of(task.asView(), includeContent = false)
    val alert = when {
        task.needsAttention -> notifications.running(progress, title, openTask(task))
        task.status == AgentTaskStatus.COMPLETED ||
            task.status == AgentTaskStatus.FAILED ||
            task.status == AgentTaskStatus.INTERRUPTED -> notifications.finished(progress, title, openTask(task))
        else -> return true
    }
    alert.extras.putString(DELIVERY_KEY, deliveryKey)
    manager.notify(task.id, 0, alert)
    return true
}

private const val DELIVERY_KEY = "dev.ai.elements.demo.DELIVERY_KEY"

private fun isVisible(): Boolean = ActivityManager.RunningAppProcessInfo().also { ActivityManager.getMyMemoryState(it) }
    .importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
