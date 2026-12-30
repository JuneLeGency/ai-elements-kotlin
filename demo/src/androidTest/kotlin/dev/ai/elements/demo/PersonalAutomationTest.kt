package dev.ai.elements.demo

import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.core.app.ApplicationProvider
import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.harness.runtime.TaskAttempt
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.TextPart
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.harness.runtime.DeliveryChannel
import dev.ai.elements.harness.runtime.TaskOutbox
import dev.ai.elements.harness.scheduler.Scheduler
import java.time.ZonedDateTime
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PersonalAutomationTest {
    private val app = ApplicationProvider.getApplicationContext<DemoApplication>()

    @Test fun powerWatch_usesRealBatteryState_andStopsAfterFirstMatchingObservation() = runBlocking<Unit> {
        resetDemoApp(ProviderProfile.Presets.first { it.kind == ProviderKind.MOCK })
        val automation = app.personalAutomation
        val parent = UUID.randomUUID().toString()
        val battery = requireNotNull(app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)))
        val plugged = battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        val condition = if (plugged) PowerCondition.CONNECTED else PowerCondition.DISCONNECTED
        val initial = automation.policy.value
        try {
            automation.configure(DeliveryPreferences())
            automation.save(null, parent, "Calculate 4 + 5", condition, System.currentTimeMillis() + 60_000L, true)
            val watch = automation.watches.value.single { it.conversationId == parent }
            assertTrue(automation.hasSubscriptions(parent))
            assertFalse(watch.enabled)
            assertNotNull(watch.lastObservedAtMs)
            assertNotNull(watch.lastDispatchedAtMs)
            automation.sampleBattery()
            // A periodic worker arriving after the broadcast should still hold the original run.
            withTimeout(60_000) { automation.awaitPowerRuns() }
            val task = app.tasks.tasks.value.single { it.conversationId == parent }
            assertFalse(task.isActive)
            val completed = withTimeout(60_000) { app.tasks.await(task.id, task.runId) }
            assertEquals(AgentTaskStatus.COMPLETED, completed?.status)
            withTimeout(10_000) { automation.reports.first { list -> list.any { it.runId == task.runId } } }
            automation.alerts.reconcile()
            assertEquals(1, automation.reports.value.count { it.runId == task.runId })
            automation.save(watch.id, parent, "Edited", condition, null, false)
            assertFalse(automation.watches.value.single { it.id == watch.id }.enabled)
            automation.enable(watch.id, true)
            automation.enable(watch.id, false)
            assertEquals("Edited", automation.watches.value.single { it.id == watch.id }.goal)
        } finally {
            automation.watches.value.filter { it.conversationId == parent }.forEach { automation.remove(it.id) }
            automation.configure(initial)
            app.tasks.forgetConversation(parent)
        }
    }

    @Test fun scheduleCreatedByTheAssistant_isPinnedAndReturnsToItsParent() = runBlocking<Unit> {
        resetDemoApp(ProviderProfile.Presets.first { it.kind == ProviderKind.MOCK })
        val scheduler = Scheduler(app)
        val parent = UUID.randomUUID().toString()
        val agent = "scheduled:${app.runtime.localTaskAgent}"
        val settings = app.personalAutomation.policy.value
        app.personalAutomation.configure(DeliveryPreferences())
        val tools = scheduler.forConversation(parent, agent).tools().associateBy { it.name }
        val result = tools.getValue("schedule_task").execute(buildJsonObject {
            put("title", "Review")
            put("prompt", "Calculate 5 * 4")
            put("in_minutes", 0)
        })
        val id = result.substringAfter("(id ").substringBefore(")")
        try {
            assertEquals(parent, Scheduler(app).destination(id)?.conversationId)
            assertEquals(agent, app.scheduledRoute(scheduler.tasks.value.single { it.id == id })?.agent)
            val foreign = scheduler.forConversation("other", agent).tools().associateBy { it.name }
            assertFalse(foreign.getValue("list_scheduled_tasks").execute(buildJsonObject { }).contains(id))
            assertTrue(runCatching {
                foreign.getValue("cancel_scheduled_task").execute(buildJsonObject { put("id", id) })
            }.isFailure)
            withTimeout(60_000) {
                app.personalAutomation.reports.first { reports -> reports.any { it.conversationId == parent } }
            }
            assertEquals(1, app.tasks.tasks.value.count { it.conversationId == parent })
        } finally {
            scheduler.cancel(id)
            app.personalAutomation.configure(settings)
            app.tasks.forgetConversation(parent)
        }
    }

    @Test fun quietAlerts_surviveRestart_andChatDeliveryDoesNotDependOnUnread() = runBlocking<Unit> {
        val file = app.cacheDir.resolve("outbox-${UUID.randomUUID()}.json")
        val result = AgentTask("task", "parent", "run", "assistant", "Work", 0, AgentTaskStatus.COMPLETED, unread = true)
        val tasks = MutableStateFlow(listOf(result))
        var now = ZonedDateTime.parse("2026-04-10T23:30:00+08:00[Asia/Shanghai]")
        val policy = MutableStateFlow(DeliveryPreferences(quiet = true))
        val reports = mutableListOf<String>()
        val alerts = mutableListOf<String>()
        val wakes = mutableListOf<Long>()
        fun owner() = TaskAlertDelivery(
            tasks, TaskOutbox(file), policy, cancel = {}, post = { task, _, _ -> alerts += task.runId; true },
            report = { reports += it.runId }, forget = {}, wake = { wakes += it }, clock = { now },
        )
        try {
            owner().reconcile()
            assertEquals(listOf("run"), reports)
            assertTrue(alerts.isEmpty())
            now = now.plusDays(1).withHour(8).withMinute(0)
            assertEquals(listOf(now.toInstant().toEpochMilli()), wakes)
            val restored = owner()
            restored.reconcile()
            assertEquals(listOf("run"), reports)
            assertEquals(listOf("run"), alerts)
            tasks.value = listOf(result.copy(runId = "already-read", unread = false))
            restored.reconcile()
            assertEquals(listOf("run", "already-read"), reports)
            assertEquals(listOf("run"), alerts)
            policy.value = DeliveryPreferences(emptySet())
            tasks.value = listOf(result.copy(runId = "silent"))
            restored.reconcile()
            assertEquals(listOf("run", "already-read"), reports)
            assertEquals(listOf("run"), alerts)
        } finally {
            file.delete()
        }
    }

    @Test fun rapidFollowUp_restoresTheOriginalAnswerOnceWithoutReplayingIntermediateTurns() = runBlocking<Unit> {
        val file = app.cacheDir.resolve("outbox-${UUID.randomUUID()}.json")
        val done = TaskAttempt("one", AgentTaskStatus.COMPLETED, 1L, finishedAt = 2L, reportMessageId = "m1")
        val current = AgentTask(
            "task", "parent", "current", "assistant", "Work", 1L, AgentTaskStatus.RUNNING,
            attempts = listOf(
                done,
                done.copy(runId = "inline", reportedInline = true, reportMessageId = "m2"),
                done.copy(runId = "continued", continued = true, reportMessageId = "m3"),
            ),
            messages = (1..4).map { Message("m$it", Role.ASSISTANT, listOf(TextPart("body", "answer $it"))) },
        )
        val reports = mutableListOf<String>()
        fun observer() = TaskAlertDelivery(
            MutableStateFlow(listOf(current)), TaskOutbox(file), MutableStateFlow(DeliveryPreferences()),
            cancel = {}, post = { _, _, _ -> error("No system alert expected") },
            report = { reports += it.messages.last().text }, forget = {}, wake = {},
        )
        try {
            observer().reconcile()
            observer().reconcile()
            assertEquals(listOf("answer 1"), reports)
        } finally {
            file.delete()
        }
    }

    @Test fun staleOutboxCannotDeliverMissingMalformedOrNarrowedRoutes() = runBlocking<Unit> {
        val file = app.cacheDir.resolve("outbox-${UUID.randomUUID()}.json")
        val prefs = app.getSharedPreferences("personal-automation", android.content.Context.MODE_PRIVATE)
        val tasks = List(5) {
            AgentTask(UUID.randomUUID().toString(), "parent", UUID.randomUUID().toString(), "local",
                "Private", 1, AgentTaskStatus.COMPLETED, unread = true)
        }
        fun key(i: Int) = "route:${tasks[i].id}:${tasks[i].runId}"
        val sent = mutableListOf<String>()
        val before = app.personalAutomation.policy.value
        try {
            app.personalAutomation.configure(DeliveryPreferences())
            val queue = TaskOutbox(file)
            for (task in tasks) queue.enqueue(task, setOf(DeliveryChannel.CHAT, DeliveryChannel.NOTIFY))
            check(prefs.edit().putString(key(1), "CHAT")
                .putStringSet(key(2), setOf("CHAT", "UNKNOWN"))
                .putStringSet(key(3), emptySet())
                .putStringSet(key(4), setOf("CHAT")).commit())
            val owner = PersonalAutomation(app)
            val observer = TaskAlertDelivery(
                MutableStateFlow(tasks), TaskOutbox(file), owner.policy, cancel = {},
                post = { item, _, _ -> sent += "alert:${item.runId}"; true },
                report = { sent += it.runId }, forget = {}, wake = {}, permits = owner::permitsDelivery,
            )
            observer.reconcile()
            assertEquals(listOf(tasks.last().runId), sent)
            assertFalse(prefs.contains(key(0)))
            for (task in tasks) owner.bindResult(task, emptySet())
            val reopened = PersonalAutomation(app)
            assertEquals(listOf(tasks.last()), tasks.filter(reopened::permitsChat))
            assertTrue(reopened.policy.value.forDisplay(tasks).none { it.unread })
            assertEquals("CHAT", prefs.getString(key(1), null))
        } finally {
            tasks.forEach { app.personalAutomation.forget(it.id) }
            app.restoreFixtureDelivery(before)
            file.delete()
        }
    }

    @Test fun enablingChatCannotExposeTheProgressOfAnOriginallySilentRun() = runBlocking<Unit> {
        val automation = app.personalAutomation
        val before = automation.policy.value
        val run = UUID.randomUUID().toString()
        val task = AgentTask(UUID.randomUUID().toString(), "parent", run, "local", "private", 1L,
            attempts = listOf(TaskAttempt(run, AgentTaskStatus.QUEUED, 1L)))
        try {
            automation.configure(DeliveryPreferences(emptySet()))
            automation.bindResult(task, emptySet())
            automation.configure(DeliveryPreferences())
            val reopened = PersonalAutomation(app)
            for (owner in listOf(automation, reopened)) {
                assertFalse(owner.permitsChat(task))
                assertTrue(owner.policy.value.backgroundRuns("parent", listOf(task)).isEmpty())
                assertTrue(runCatching { owner.report(task.copy(status = AgentTaskStatus.COMPLETED)) }.isFailure)
                assertTrue(owner.reports.value.none { it.taskId == task.id })
            }
        } finally {
            automation.forget(task.id)
            app.restoreFixtureDelivery(before)
        }
    }

    @Test fun silentRunIsNotBackfilledWhenSettingsChangeBeforeCompletionOrAfterRestart() = runBlocking<Unit> {
        val file = app.cacheDir.resolve("outbox-${UUID.randomUUID()}.json")
        val task = AgentTask(UUID.randomUUID().toString(), "parent", UUID.randomUUID().toString(), "local", "Private", 1)
        val tasks = MutableStateFlow(listOf(task))
        val sent = mutableListOf<String>()
        val config = MutableStateFlow(DeliveryPreferences(emptySet()))
        fun observer(owner: PersonalAutomation) = TaskAlertDelivery(
            tasks, TaskOutbox(file), config, cancel = {}, post = { item, _, _ -> sent += item.runId; true },
            report = { sent += it.runId }, forget = {}, wake = {}, permits = owner::permitsDelivery,
        )
        try {
            app.personalAutomation.bindResult(task, config.value.channels)
            observer(app.personalAutomation).reconcile()
            config.value = DeliveryPreferences()
            tasks.value = listOf(task.copy(status = AgentTaskStatus.COMPLETED, unread = true))
            val restored = PersonalAutomation(app)
            observer(restored).reconcile()
            assertTrue(sent.isEmpty())
            assertFalse(restored.policy.value.forDisplay(tasks.value).single().unread)
            val next = tasks.value.single().copy(runId = UUID.randomUUID().toString())
            restored.bindResult(next, config.value.channels)
            tasks.value = listOf(next)
            observer(restored).reconcile()
            assertEquals(listOf(next.runId, next.runId), sent)
        } finally {
            app.personalAutomation.forget(task.id)
            file.delete()
        }
    }

    @Test fun quietHoursBeginningDuringDeliveryDeferOnlyTheAlertAndColdStartRetriesOnce() = runBlocking<Unit> {
        val file = app.cacheDir.resolve("outbox-${UUID.randomUUID()}.json")
        val result = AgentTask("task", "parent", "run", "assistant", "Work", 0, AgentTaskStatus.COMPLETED, unread = true)
        val tasks = MutableStateFlow(listOf(result))
        var now = ZonedDateTime.parse("2026-04-10T21:59:59+08:00[Asia/Shanghai]")
        val policy = MutableStateFlow(DeliveryPreferences(linkedSetOf(DeliveryChannel.CHAT, DeliveryChannel.NOTIFY), quiet = true))
        val reports = mutableListOf<String>()
        val alerts = mutableListOf<Pair<Boolean, String>>()
        val wakes = mutableListOf<Long>()
        fun owner() = TaskAlertDelivery(
            tasks, TaskOutbox(file), policy, cancel = {}, post = { _, retry, key ->
                alerts += retry to key
                alerts.size > 1
            },
            report = { reports += it.runId; now = now.plusSeconds(1) },
            forget = {}, wake = { wakes += it }, clock = { now },
        )
        try {
            val first = owner()
            val deadline = first.reconcile()
            first.reconcile()
            assertEquals(listOf("run"), reports)
            assertEquals(1, wakes.size)
            assertEquals(policy.value.quietUntil(now), deadline)
            assertTrue(alerts.isEmpty())
            now = now.plusHours(10)
            val restored = owner()
            restored.reconcile()
            assertEquals(1, restored.pending.value)
            restored.reconcile()
            restored.reconcile()
            assertEquals(0, restored.pending.value)
            assertEquals(listOf("run"), reports)
            assertEquals(2, alerts.size)
            assertTrue(alerts.all { it.first })
            assertEquals(1, alerts.map { it.second }.distinct().size)
        } finally {
            file.delete()
        }
    }
}
