package dev.ai.elements.demo

import android.Manifest
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkInfo
import androidx.work.WorkManager
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.model.ToolState
import dev.ai.elements.harness.scheduler.Scheduler
import dev.ai.elements.harness.scheduler.TaskMonitor
import dev.ai.elements.harness.speech.Speech
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant

/** harness-speech on the device's TTS engine; harness-scheduler end to end on the real WorkManager with the offline provider. */
@RunWith(AndroidJUnit4::class)
class SpeechSchedulerTest {
    private val app = ApplicationProvider.getApplicationContext<DemoApplication>()
    private val scheduler = Scheduler(app)
    private var previousProvider: String? = null

    @After
    fun restore() {
        scheduler.tasks.value.forEach { scheduler.cancel(it.id) }
        previousProvider?.let(app.providers::select)
    }

    @Test
    fun speak_waitsUntilSpoken_andStopInterrupts() = runBlocking<Unit> {
        val speech = Speech(app)
        try {
            val tools = speech.tools().associateBy { it.name }
            val result = runCatching { tools.getValue("speak").execute(buildJsonObject { put("text", "Hello from the agent."); put("rate", 1.5) }) }
            assumeTrue("No TTS engine on this device: ${result.exceptionOrNull()?.message}", result.exceptionOrNull()?.message?.contains("No text-to-speech engine") != true)
            assertEquals("Spoke 21 characters.", result.getOrThrow())
            assertEquals("Stopped.", tools.getValue("stop_speaking").execute(buildJsonObject {}))
        } finally {
            speech.close()
        }
    }

    @Test
    fun scheduledTask_runsInTheBackground_withTheAppsAgent() = runBlocking<Unit> {
        InstrumentationRegistry.getInstrumentation().uiAutomation.grantRuntimePermission(app.packageName, Manifest.permission.POST_NOTIFICATIONS)
        previousProvider = app.providers.selectedId.value
        app.providers.select("mock")

        val tools = scheduler.tools().associateBy { it.name }
        assertTrue(tools.getValue("schedule_task").requiresApproval)
        val scheduled = tools.getValue("schedule_task").execute(buildJsonObject {
            put("title", "Morning brief")
            put("prompt", "Say good morning.")
            put("in_minutes", 0)
        })
        val id = scheduled.substringAfter("(id ").substringBefore(")")

        // WorkManager runs it (no delay); the worker records the answer on the task.
        val done = withTimeout(60_000) { scheduler.tasks.first { tasks -> tasks.any { it.id == id && it.lastRunAt != null } } }.single { it.id == id }
        assertNull(done.lastError)
        assertTrue(done.lastResult.orEmpty().isNotBlank())
        val info = withTimeout(10_000) {
            WorkManager.getInstance(app).getWorkInfosForUniqueWorkFlow("${Scheduler.TAG}-$id").first { it.singleOrNull()?.state?.isFinished == true }.single()
        }
        assertEquals(WorkInfo.State.SUCCEEDED, info.state)

        val listed = Json.parseToJsonElement(tools.getValue("list_scheduled_tasks").execute(buildJsonObject {})).jsonArray
        assertEquals(1, listed.size)
        tools.getValue("cancel_scheduled_task").execute(buildJsonObject { put("id", id) })
        assertTrue(scheduler.tasks.value.none { it.id == id })
    }

    @Test
    fun eventWatch_usesTheAppRuntime_andOnlyReportsTheFirstMatch() = runBlocking<Unit> {
        previousProvider = app.providers.selectedId.value
        resetDemoApp(ProviderProfile.Presets.first { it.kind == ProviderKind.MOCK })
        val file = app.filesDir.resolve("watch-test-${java.util.UUID.randomUUID()}.json")
        val monitor = TaskMonitor(file, app.tasks)
        val parent = "watch-${java.util.UUID.randomUUID()}"
        try {
            val watch = monitor.add(parent, "scheduled:${app.runtime.taskAgent}", "Check 3 + 4", stopAfterMatch = true)
            assertNull(monitor.observe(watch.id, 1, "above", matches = false))
            val id = requireNotNull(monitor.observe(watch.id, 2, "below"))
            val reopened = TaskMonitor(file, app.tasks)
            assertNull(reopened.observe(watch.id, 2, "below"))
            assertNull(reopened.observe(watch.id, 3, "further below"))
            val result = withTimeout(30_000) {
                app.tasks.tasks.first { tasks -> tasks.any { it.id == id && !it.isActive } }
            }.single { it.conversationId == parent }
            assertEquals(AgentTaskStatus.COMPLETED, result.status)
            assertTrue(result.unread)
            assertTrue(reopened.watches().single().lastDispatchedAtMs != null)
        } finally {
            app.tasks.tasks.value.filter { it.conversationId == parent && it.isActive }
                .forEach { app.tasks.cancel(it.id, it.runId) }
            app.tasks.forgetConversation(parent) { app.runtime.clearTaskData(listOf(it)) }
            file.delete()
        }
    }

    @Test
    fun personalSchedule_deliversOneInboxTask_andDeniesUnattendedClipboard() = runBlocking<Unit> {
        previousProvider = app.providers.selectedId.value
        resetDemoApp(ProviderProfile.Presets.first { it.kind == ProviderKind.MOCK })
        app.settings.setPersonalMode(true)
        val scheduled = scheduler.schedule("Clipboard", "Copy to clipboard", Instant.now())
        val parent = "schedule-${scheduled.id}"
        try {
            val info = withTimeout(60_000) {
                WorkManager.getInstance(app).getWorkInfosForUniqueWorkFlow("${Scheduler.TAG}-${scheduled.id}")
                    .first { work -> work.singleOrNull()?.state?.isFinished == true }.single()
            }
            assertEquals(WorkInfo.State.SUCCEEDED, info.state)
            val task = app.tasks.tasks.value.single { it.conversationId == parent }
            assertEquals(AgentTaskStatus.COMPLETED, task.status)
            assertTrue(task.unread)
            val clip = task.messages.flatMap { it.parts }.filterIsInstance<ToolPart>().single { it.name == "copy_to_clipboard" }
            assertEquals(ToolState.OUTPUT_DENIED, clip.state)
            val result = scheduler.tasks.value.single { it.id == scheduled.id }
            assertNull(result.lastError)
            assertTrue(result.lastResult.orEmpty().isNotBlank())
        } finally {
            app.settings.setPersonalMode(false)
            scheduler.cancel(scheduled.id)
            app.tasks.tasks.value.filter { it.conversationId == parent && it.isActive }
                .forEach { app.tasks.cancel(it.id, it.runId) }
            app.tasks.forgetConversation(parent) { app.runtime.clearTaskData(listOf(it)) }
        }
    }

    @Test
    fun repeatingTasks_needAtLeast15Minutes() {
        val error = runCatching { scheduler.schedule("x", "y", Instant.now(), everyMinutes = 5) }.exceptionOrNull()
        assertTrue(error is IllegalArgumentException)
    }
}
