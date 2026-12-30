package dev.ai.elements.demo

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.harness.runtime.TaskBrief
import dev.ai.elements.harness.runtime.TaskWakeups
import dev.ai.elements.harness.runtime.reportSources
import dev.ai.elements.harness.runtime.reportSourceDetails
import dev.ai.elements.core.model.SourceDetails
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.SourcePart
import dev.ai.elements.harness.runtime.DeliveryChannel
import dev.ai.elements.harness.scheduler.EventSignal
import dev.ai.elements.harness.scheduler.EventTriageRule
import dev.ai.elements.harness.scheduler.ExecutionWindow
import dev.ai.elements.harness.scheduler.MissedWindowPolicy
import dev.ai.elements.harness.scheduler.TaskMonitor
import dev.ai.elements.harness.scheduler.TaskWatch
import dev.ai.elements.harness.scheduler.WindowAction
import dev.ai.elements.harness.scheduler.evaluateEventTriage
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
internal data class DeliveryPreferences(
    val channels: Set<DeliveryChannel> = DeliveryChannel.entries.toSet(),
    val quiet: Boolean = false,
    val startHour: Int = 22,
    val endHour: Int = 8,
    val briefOwner: String? = null,
    val briefConsent: String? = null,
    val windowEnabled: Boolean = false,
    val windowStartHour: Int = 9,
    val windowEndHour: Int = 18,
    val missedPolicy: MissedWindowPolicy = MissedWindowPolicy.RUN_ONCE_COALESCE,
    val minWatchIntervalMinutes: Int = 15,
    val requirePostWriteObservation: Boolean = false,
    @Transient val excludedInbox: Set<String> = emptySet(),
    @Transient val excludedChat: Set<String> = emptySet(),
) {
    init {
        require(startHour in 0..23 && endHour in 0..23 && startHour != endHour)
        require(windowStartHour in 0..23 && windowEndHour in 0..23 && windowStartHour != windowEndHour)
        require(minWatchIntervalMinutes >= 0)
    }

    fun executionWindow(): ExecutionWindow? = if (!windowEnabled) null else ExecutionWindow(
        allowedStartHour = windowStartHour,
        allowedEndHour = windowEndHour,
        missedPolicy = missedPolicy,
    )

    fun triageRule(watchId: String): EventTriageRule = EventTriageRule(
        id = "watch-$watchId",
        sources = setOf("system.power"),
        minIntervalMillis = minWatchIntervalMinutes * 60_000L,
    )

    fun consentFor(owner: String): String? =
        briefConsent?.takeIf { it.isNotBlank() && owner == briefOwner && DeliveryChannel.CHAT in channels }

    fun reportsToChat(runId: String): Boolean = DeliveryChannel.CHAT in channels && runId !in excludedChat

    fun forDisplay(tasks: List<AgentTask>): List<AgentTask> = tasks.map { task ->
        if (task.unread && (DeliveryChannel.INBOX !in channels || task.runId in excludedInbox)) {
            task.copy(unread = false)
        } else task
    }

    /** Local civil time accounts for a clock change before the next morning. */
    fun quietUntil(now: ZonedDateTime): Long {
        if (!quiet) return 0
        val crossesMidnight = startHour > endHour
        val inside = if (crossesMidnight) now.hour >= startHour || now.hour < endHour
            else now.hour in startHour until endHour
        if (!inside) return 0
        val date = if (crossesMidnight && now.hour >= startHour) now.toLocalDate().plusDays(1) else now.toLocalDate()
        return date.atTime(endHour, 0).atZone(now.zone).toInstant().toEpochMilli()
    }
}

@Serializable
internal data class TaskReport(
    val taskId: String,
    val runId: String,
    val conversationId: String,
    val status: AgentTaskStatus,
    val goal: String,
    val summary: String,
    val finishedAt: Long,
    val sources: List<SourcePart> = emptyList(),
    val sourceDetails: List<SourceDetails> = emptyList(),
    val recoveredPublication: String? = null,
    // Older receipts have no proof of completeness.
    val summaryTruncated: Boolean? = null,
)

internal enum class PowerCondition {
    CONNECTED, DISCONNECTED, LOW_BATTERY;

    fun matches(plugged: Boolean, percent: Int): Boolean = when (this) {
        CONNECTED -> plugged
        DISCONNECTED -> !plugged
        LOW_BATTERY -> !plugged && percent in 0..20
    }
}

/** A single app-private owner of the monitor and outbox, shared by UI and WorkManager. */
internal class PersonalAutomation(private val app: DemoApplication) {
    private val preferences = app.getSharedPreferences("personal-automation", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    private val monitor = TaskMonitor(app.filesDir.resolve("power-watches.json"), app.tasks)
    private val work get() = WorkManager.getInstance(app)
    private val gate = Mutex()
    // A sticky broadcast can win the race with the periodic worker at process startup.
    private val powerRuns = mutableMapOf<String, String>()
    private val rules = MutableStateFlow<List<TaskWatch>>(emptyList())
    val watches = rules.asStateFlow()
    private val routeGate = Mutex()
    private val delivery = MutableStateFlow(
        preferences.all.let { routes ->
            val saved = when (val raw = routes["delivery"]) {
                null -> DeliveryPreferences()
                is String -> runCatching { json.decodeFromString<DeliveryPreferences>(raw) }
                    .getOrElse { DeliveryPreferences(emptySet()) }
                else -> DeliveryPreferences(emptySet())
            }
            saved.copy(
                excludedInbox = excludedRuns(routes, DeliveryChannel.INBOX),
                excludedChat = excludedRuns(routes, DeliveryChannel.CHAT),
            )
        },
    )
    val policy = delivery.asStateFlow()
    private val history = MutableStateFlow<List<TaskReport>>(emptyList())
    val reports = history.asStateFlow()
    private val reportGate = Mutex()
    private var historyLoaded = false
    private val notes = MutableStateFlow<List<TaskBrief>>(emptyList())
    val briefs = notes.asStateFlow()
    private val wakeups by lazy {
        TaskWakeups(
            app.filesDir.resolve("personal-briefs.json"), { app.tasks.tasks.value },
            allowed = { task ->
                val config = policy.value
                val bound = route("route:${task.id}:${task.runId}").orEmpty()
                config.briefConsent != null && DeliveryChannel.CHAT.name in bound &&
                    (!task.needsAttention || DeliveryChannel.REQUIRE_ATTENTION in config.channels &&
                        DeliveryChannel.REQUIRE_ATTENTION.name in bound) && app.runtime.mayWake(task)
            },
            model = app.runtime::briefModel,
        )
    }

    suspend fun refreshBriefs(): Long? {
        if (policy.value.briefConsent == null) {
            notes.value = emptyList()
            return null
        }
        val consent = policy.value.briefConsent
        val restored = wakeups.reports()
        notes.value = if (policy.value.briefConsent == consent) restored else emptyList()
        val due = wakeups.nextAt() ?: return null
        return maxOf(1L, due, policy.value.quietUntil(ZonedDateTime.now()))
    }

    suspend fun generateBriefs() {
        fun canWake(): Boolean {
            val config = policy.value
            return config.briefConsent != null && config.quietUntil(ZonedDateTime.now()) == 0L
        }
        repeat(4) {
            if (!canWake() || !wakeups.runNext(System.currentTimeMillis(), ::canWake)) return
        }
    }

    val alerts by lazy { app.newTaskAlertDelivery() }
    private val problem = MutableStateFlow(false)
    val failed = problem.asStateFlow()

    // Only absence allows a new binding. Keep malformed or newer records intact but inert.
    private fun validRoute(value: Any?): Set<*> =
        if (value is Set<*> && value.all { name -> DeliveryChannel.entries.any { it.name == name } }) value
        else emptySet<String>()

    private fun route(key: String): Set<*>? = try {
        preferences.getStringSet(key, null)?.let(::validRoute)
    } catch (_: ClassCastException) {
        emptySet<String>()
    }

    private fun excludedRuns(routes: Map<String, *>, channel: DeliveryChannel): Set<String> =
        routes.mapNotNullTo(mutableSetOf()) { (key, value) ->
            if (key.startsWith("route:") && channel.name !in validRoute(value)) {
                key.substringAfterLast(':')
            } else null
        }

    suspend fun start() {
        try {
            gate.withLock { refresh() }
            reportGate.withLock { loadHistory() }
            // Restored tasks may arrive before their chat receipts.
            if (policy.value.briefConsent != null) app.retryTaskAlerts()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            problem.value = true
        }
        watches.map { list -> list.any { it.enabled } }.distinctUntilChanged().collectLatest { enabled ->
            if (!enabled) {
                // Disabling a one-shot rule must not kill the worker that owns its issued run.
                awaitPowerRuns()
                work.cancelUniqueWork(BATTERY_WORK)
                return@collectLatest
            }
            // Dynamic broadcasts handle live changes. Periodic work rechecks the sticky state
            // after process death; transitions entirely between samples may go unobserved.
            work.enqueueUniquePeriodicWork(
                BATTERY_WORK, ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<PowerWatchWorker>(15, TimeUnit.MINUTES).build(),
            )
            callbackFlow {
                val receiver = object : BroadcastReceiver() {
                    override fun onReceive(context: Context, intent: Intent) {
                        trySend(Unit)
                    }
                }
                ContextCompat.registerReceiver(app, receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
                trySend(Unit)
                awaitClose { app.unregisterReceiver(receiver) }
            }.conflate().collect { checkPower() }
        }
    }

    /** A committed rule must survive a failed first sample without inviting a duplicate add. */
    suspend fun checkPower() {
        try {
            sampleBattery()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            problem.value = true
        }
    }

    fun configure(request: DeliveryPreferences) {
        val next = if (DeliveryChannel.CHAT in request.channels) request else
            request.copy(briefOwner = null, briefConsent = null)
        if (next.briefConsent != delivery.value.briefConsent) notes.value = emptyList()
        preferences.edit().putString("delivery", json.encodeToString(next)).apply()
        delivery.update { next.copy(excludedInbox = it.excludedInbox, excludedChat = it.excludedChat) }
    }

    internal suspend fun awaitReportHistory() = reportGate.withLock { loadHistory() }

    private suspend fun loadHistory() {
        if (historyLoaded) return
        history.value = withContext(Dispatchers.IO) {
            preferences.getString("reports", null)?.let { json.decodeFromString<List<TaskReport>>(it) }.orEmpty()
        }
        historyLoaded = true
    }

    private suspend fun saveHistory(next: List<TaskReport>, authorized: () -> Boolean = { true }) {
        withContext(Dispatchers.IO) {
            val encoded = json.encodeToString(next)
            check(authorized()) { "Report grant revoked before commit" }
            check(preferences.edit().putString("reports", encoded).commit())
            // A cancelled caller may never resume after the dispatcher handoff.
            history.value = next
        }
    }

    suspend fun report(task: AgentTask) = reportGate.withLock {
        loadHistory()
        if (history.value.any { it.runId == task.runId }) return@withLock
        check(permitsChat(task) && app.runtime.hasParentGrant(task)) { "Report delivery unavailable" }
        val reply = task.messages.lastOrNull()?.takeIf { it.role == Role.ASSISTANT }
        // Keep the incomplete transcript for inspection only. Never put preliminary prose
        // into a delivered summary or conversation preview when the final answer was missing.
        val missing = task.missingAnswer()
        val text = when {
            missing || reply == null -> ""
            task.investigates -> maskText(reply.investigationAnswer())
            else -> maskText(reply.text)
        }
        val summary = text.take(600).dropLastWhile { it.isHighSurrogate() }
        // Persist the delivered turn's evidence in the same record as its summary. A later
        // follow-up may replace the active turn before this report is opened again.
        val sources = task.reportSources()
        // Carry the selected references in the same commit as the final report. A link is
        // provenance, not a claim that the reviewer independently fetched the page.
        val upstream = if (task.isFinalStage && task.autoReview && task.status == AgentTaskStatus.COMPLETED)
            task.dependencies().required.mapNotNull { ref ->
                history.value.singleOrNull {
                    it.taskId == ref.taskId && it.runId == ref.runId &&
                        it.conversationId == task.conversationId && it.status == AgentTaskStatus.COMPLETED
                }
            } else emptyList()
        val links = (sources + upstream.flatMap { it.sources }).distinctBy { it.url }.take(6)
        val metadata = (task.reportSourceDetails() + upstream.flatMap { it.sourceDetails }).associateBy { it.url }
        val title = when {
            task.isDraftStage -> app.getString(R.string.stage_draft) + " · " + task.goal
            task.isFinalStage -> app.getString(R.string.stage_verify) + " · " + task.goal
            else -> task.goal
        }
        val recovery = app.reconcilePublication(task)
        val record = TaskReport(
            task.id, task.runId, task.conversationId, task.status, maskText(title), summary,
            task.finishedAt ?: System.currentTimeMillis(), links, links.mapNotNull { metadata[it.url] }, recovery,
            summaryTruncated = summary.length < text.length,
        )
        saveHistory(history.value + record) {
            permitsChat(task) && app.runtime.hasParentGrant(task) &&
                (recovery == null || app.publicationAllowed(task))
        }
    }

    internal fun permitsChat(task: AgentTask): Boolean = permitsDelivery(task, DeliveryChannel.CHAT)

    internal fun permitsDelivery(task: AgentTask, channel: DeliveryChannel): Boolean {
        val config = policy.value
        if (channel !in config.channels || channel == DeliveryChannel.CHAT && !config.reportsToChat(task.runId)) return false
        return channel.name in route("route:${task.id}:${task.runId}").orEmpty()
    }

    /** Never backfill a previously silent run when a user enables another destination. */
    suspend fun bindResult(task: AgentTask, channels: Set<DeliveryChannel>) = routeGate.withLock {
        val key = "route:${task.id}:${task.runId}"
        val original = route(key) ?: channels.mapTo(mutableSetOf()) { it.name }.also { names ->
            withContext(Dispatchers.IO) {
                check(preferences.edit().putStringSet(key, names).commit())
            }
        }
        val inbox = DeliveryChannel.INBOX.name in original
        val chat = DeliveryChannel.CHAT.name in original
        if (!inbox || !chat) delivery.update {
            it.copy(
                excludedInbox = if (inbox || task.runId in it.excludedInbox) it.excludedInbox else it.excludedInbox + task.runId,
                excludedChat = if (chat || task.runId in it.excludedChat) it.excludedChat else it.excludedChat + task.runId,
            )
        }
    }

    suspend fun forget(taskId: String) = reportGate.withLock {
        wakeups.forget(taskId)
        app.taskBudgets.forget(taskId)
        notes.update { list -> list.filterNot { it.taskId == taskId } }
        loadHistory()
        val retained = history.value.filterNot { it.taskId == taskId }
        if (retained.size != history.value.size) saveHistory(retained)
        routeGate.withLock {
            val removed = withContext(Dispatchers.IO) {
                val edit = preferences.edit()
                val keys = preferences.all.keys.filter { it.startsWith("route:$taskId:") }
                keys.forEach { edit.remove(it) }
                check(edit.commit())
                keys.map { it.substringAfterLast(':') }.toSet()
            }
            delivery.update { it.copy(excludedInbox = it.excludedInbox - removed, excludedChat = it.excludedChat - removed) }
        }
    }

    suspend fun save(
        id: String?, conversationId: String, goal: String, condition: PowerCondition,
        expiresAtMs: Long?, once: Boolean,
    ) {
        gate.withLock {
            if (id == null) {
                check(app.runtime.canScheduleLocally)
                monitor.add(conversationId, "scheduled:${app.runtime.localTaskAgent}", goal, expiresAtMs, once, condition.name)
            } else {
                check(monitor.edit(id, goal, condition.name, expiresAtMs, once))
            }
            refresh()
        }
        checkPower()
    }

    suspend fun enable(id: String, enabled: Boolean) {
        gate.withLock {
            check(monitor.setEnabled(id, enabled))
            refresh()
        }
        if (enabled) checkPower()
    }

    suspend fun remove(id: String) = gate.withLock {
        monitor.remove(id)
        refresh()
    }

    /** A future event must not resurrect a chat the user deleted. */
    suspend fun hasSubscriptions(conversationId: String): Boolean {
        if (monitor.watches().any { it.conversationId == conversationId }) return true
        val scheduler = app.runtime.scheduler
        return scheduler.tasks.value.any { scheduler.destination(it.id)?.conversationId == conversationId }
    }

    private suspend fun refresh() {
        rules.value = monitor.watches()
        problem.value = false
    }

    suspend fun sampleBattery() = gate.withLock {
        val watches = monitor.watches()
        if (watches.none { it.enabled }) {
            rules.value = watches
            return@withLock
        }
        val state = app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return@withLock
        val level = state.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = state.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        val plugged = state.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1)
        if (level < 0 || scale <= 0 || plugged < 0) return@withLock
        val active = app.tasks.tasks.value.filter { it.isActive }.associate { it.id to it.runId }
        powerRuns.entries.removeAll { (id, run) -> active[id] != run }
        val config = policy.value
        val nowMs = System.currentTimeMillis()
        val window = config.executionWindow()
        val zone = ZoneId.systemDefault()
        for (watch in watches.filter { it.enabled }) {
            val condition = PowerCondition.entries.find { it.name == watch.condition } ?: continue
            val matches = condition.matches(plugged != 0, level * 100 / scale)
            val sequence = (watch.lastSequence ?: 0L) + 1L
            if (matches) {
                if (window != null) {
                    val decision = window.evaluate(nowMs, nowMs, zone, "watch:${watch.id}:$sequence")
                    if (decision.action != WindowAction.RUN_NOW) continue
                }
                val signal = EventSignal(
                    source = "system.power",
                    category = watch.condition.lowercase(),
                    sequence = sequence,
                    fingerprint = "${watch.id}:$sequence:${watch.condition}",
                    observedAtMs = nowMs,
                )
                val recent = listOfNotNull(watch.lastDispatchedAtMs)
                if (!evaluateEventTriage(config.triageRule(watch.id), signal, recent)) continue
            }
            val id = monitor.observe(watch.id, sequence, watch.condition, matches) ?: continue
            app.tasks.tasks.value.firstOrNull { it.id == id }?.let { task ->
                powerRuns[id] = task.attempts.firstOrNull()?.runId ?: task.runId
            }
        }
        refresh()
    }

    suspend fun awaitPowerRuns() {
        val issued = gate.withLock { powerRuns.toMap() }
        for ((id, run) in issued) {
            app.tasks.await(id, run)
            gate.withLock { if (powerRuns[id] == run) powerRuns.remove(id) }
        }
        if (issued.isNotEmpty()) {
            // Flush before a one-shot watch cancels its now-unused periodic worker.
            try {
                alerts.reconcile()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                app.retryTaskAlerts()
            }
        }
    }

    suspend fun wakeAt(deadlineMs: Long) = withContext(Dispatchers.IO) {
        val delay = (deadlineMs - System.currentTimeMillis()).coerceAtLeast(0)
        val input = Data.Builder().putLong(ALERT_DEADLINE, deadlineMs).build()
        // Confirm durable enqueue before WorkManager can release this process.
        work.enqueueUniqueWork(
            "personal-alerts-$deadlineMs", ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<AlertDeliveryWorker>().setInputData(input)
                .setInitialDelay(delay, TimeUnit.MILLISECONDS).build(),
        ).result.get()
        Unit
    }

    companion object {
        const val BATTERY_WORK = "personal-power-watches"
        const val ALERT_DEADLINE = "alert-deadline"
    }
}

class PowerWatchWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as DemoApplication
        return try {
            app.tasks.restore()
            app.personalAutomation.sampleBattery()
            app.personalAutomation.awaitPowerRuns()
            app.personalAutomation.alerts.reconcile()
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            Result.retry()
        }
    }
}

class AlertDeliveryWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as DemoApplication
        return try {
            app.tasks.restore()
            val deadline = inputData.getLong(PersonalAutomation.ALERT_DEADLINE, -1L)
            // KEEP cannot enqueue a replacement of this same work while it is running.
            // A clock rollback can make a real wake-up early in local civil time.
            val automation = app.personalAutomation
            var next = automation.alerts.reconcile()
            if (automation.policy.value.briefConsent != null && next != null && next <= System.currentTimeMillis()) {
                automation.generateBriefs()
                next = automation.alerts.reconcile()
            }
            val retryPending = next == null && app.personalAutomation.alerts.pending.value > 0
            if (next == deadline || retryPending && runAttemptCount < 2) Result.retry() else Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            Result.retry()
        }
    }
}
