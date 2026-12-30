package dev.ai.elements.demo

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.os.Process
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.ToolDecision
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.core.model.ToolState
import dev.ai.elements.demo.data.ExecutionMode
import dev.ai.elements.harness.runtime.AgentTask
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.util.UUID
import java.util.concurrent.FutureTask
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/** Run prepare and recover in different processes on a disposable, notification-enabled fixture. */
@OptIn(ExperimentalTestApi::class)
class ApprovalRestartTest {
    @get:Rule val compose = createEmptyComposeRule()

    private fun tap(tag: String) {
        compose.waitUntilAtLeastOneExists(hasTestTag(tag), 15_000)
        val node = compose.onNodeWithTag(tag, useUnmergedTree = true)
        if (tag == "deny" || tag == "restart-task" || tag.startsWith("respond-run-")) node.performScrollTo()
        node.assertIsDisplayed().performClick()
    }

    @Test fun approvalSurvivesAsAnInterruptedRun() {
        val phase = InstrumentationRegistry.getArguments().getString("approvalPhase")
        assumeTrue(phase == "prepare" || phase == "recover")
        val app = ApplicationProvider.getApplicationContext<DemoApplication>()
        check(app.packageName.startsWith("dev.ai.elements.demo.recovery.start"))
        val probe = app.getSharedPreferences("approval-restart", Context.MODE_PRIVATE)
        val manager = app.getSystemService(NotificationManager::class.java)
        check(manager.areNotificationsEnabled())
        // MOCK has no parent grant. Keep the exact same direct provider across the process boundary.
        val preparing = phase == "prepare"
        val port = if (preparing) 0 else probe.getInt("port", -1).also { check(it in 1024..65535) }
        ServerSocket().use { server ->
            server.reuseAddress = true
            server.bind(InetSocketAddress("127.0.0.1", port))
            server.soTimeout = 45_000
            if (preparing) {
                resetDemoApp(ProviderProfile(UUID.randomUUID().toString(), "Fixture", ProviderKind.OLLAMA,
                    "http://127.0.0.1:${server.localPort}", "primary"))
                app.leanAgent()
                app.settings.setExecutionMode(ExecutionMode.BACKGROUND)
                check(probe.edit().putInt("port", server.localPort).commit())
            }
            val calls = FutureTask {
                val write = """{"message":{"role":"assistant","tool_calls":[{"id":"private-call","function":{"name":"copy_to_clipboard","arguments":{"text":"private-value"}}}]},"done":true}"""
                server.ollamaReply(200, write)
                if (!preparing) {
                    val answer = """{"message":{"role":"assistant","content":"Request declined."},"done":true}"""
                    check("denied" in server.ollamaReply(200, answer).toString().lowercase())
                }
            }
            Thread(calls).start()
            exercise(app, preparing, probe, manager)
            calls.get()
        }
    }

    private fun exercise(
        app: DemoApplication,
        preparing: Boolean,
        probe: android.content.SharedPreferences,
        manager: NotificationManager,
    ) {
        val prompt = "Copy a private draft to my clipboard ${Process.myPid()}"
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var vm: ChatViewModel
            scenario.onActivity { vm = ViewModelProvider(it)[ChatViewModel::class.java] }
            fun capture(name: String) {
                compose.waitForIdle()
                app.filesDir.resolve("approval-$name.png").outputStream().use {
                    check(compose.onRoot().captureToImage().asAndroidBitmap()
                        .compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
                }
            }
            fun alert(task: AgentTask) = manager.activeNotifications.singleOrNull {
                it.tag == task.id && it.id == 0 && it.notification.flags and Notification.FLAG_ONGOING_EVENT != 0
            }?.notification
            fun inspect(task: AgentTask) {
                compose.waitUntil(15_000) { alert(task) != null }
                val notice = requireNotNull(alert(task))
                for (key in listOf(Notification.EXTRA_TITLE, Notification.EXTRA_TEXT, Notification.EXTRA_BIG_TEXT)) {
                    assertFalse(notice.extras.getCharSequence(key).toString().contains("private draft", true))
                }
                requireNotNull(notice.contentIntent).send()
                compose.waitUntil(15_000) {
                    vm.taskPanel.value == TaskPanel(task.id, task.conversationId, task.runId, allowLive = true,
                        attentionAction = task.attentionAction())
                }
                tap("close-tasks")
                compose.waitUntil(5_000) { vm.taskPanel.value == null }
            }
            if (preparing) {
                val owner = vm.conversationId.value
                compose.submitTaskText(prompt)
                scenario.hideKeyboard()
                fun pending() = app.tasks.tasks.value.singleOrNull {
                    it.conversationId == owner && it.goal == prompt && it.status == AgentTaskStatus.WAITING_APPROVAL
                }
                compose.waitUntil(20_000) { pending() != null }
                val task = requireNotNull(pending())
                inspect(task)
                check(probe.edit().putInt("pid", Process.myPid()).putString("task", task.id)
                    .putString("run", task.runId).putString("approval", requireNotNull(task.approvalId)).commit())
                capture("prepared")
                if (InstrumentationRegistry.getArguments().getString("awaitKill") == "true") {
                    InstrumentationRegistry.getInstrumentation().sendStatus(2, android.os.Bundle().apply {
                        putString("approvalReady", Process.myPid().toString())
                    })
                    Thread.sleep(30_000)
                    error("Host did not stop the fixture")
                }
            } else {
                val oldPid = probe.getInt("pid", -1)
                assertTrue(oldPid > 0 && oldPid != Process.myPid())
                val id = requireNotNull(probe.getString("task", null))
                val run = requireNotNull(probe.getString("run", null))
                val approval = requireNotNull(probe.getString("approval", null))
                fun current() = app.tasks.tasks.value.single { it.id == id }
                runBlocking { app.tasks.restore() }
                val old = current()
                assertEquals(run, old.runId)
                assertEquals(AgentTaskStatus.INTERRUPTED, old.status)
                // Multi-chat intentionally starts on an empty thread. Reopen the exact task from history.
                if (vm.conversationId.value != old.conversationId) {
                    tap("history-open")
                    compose.waitUntilAtLeastOneExists(hasText(old.goal), 15_000)
                    compose.onNodeWithText(old.goal).performClick()
                    compose.waitUntil(10_000) { vm.conversationId.value == old.conversationId }
                }
                assertEquals(old.conversationId, vm.conversationId.value)
                assertFalse(runBlocking { app.tasks.decide(id, run, approval, ToolDecision(true)) })
                compose.waitUntil(10_000) { alert(old) == null }
                compose.waitUntil(10_000) { app.personalAutomation.reports.value.any { it.runId == run } }
                compose.waitUntilAtLeastOneExists(hasText(app.getString(dev.ai.elements.ui.R.string.ai_steps_incomplete, 1)), 10_000)
                capture("interrupted")
                check(old.restartable) { "Restart disabled" }
                check(app.personalAutomation.permitsChat(old)) { "No chat route" }
                check(app.runtime.hasParentGrant(old)) { "Grant changed" }
                check(app.runtime.ownsChatTask(old)) { "Different parent" }
                tap("restart-task")
                tap("confirm-task-recovery")
                compose.waitUntil(20_000) { current().status == AgentTaskStatus.WAITING_APPROVAL }
                val fresh = current()
                assertNotEquals(run, fresh.runId)
                assertFalse(runBlocking { app.tasks.decide(id, run, approval, ToolDecision(true)) })
                inspect(fresh)
                tap("respond-run-${fresh.runId}")
                compose.waitUntilAtLeastOneExists(hasText("\"private-value\""), 10_000)
                compose.onNodeWithTag("timeline-issues-$run", useUnmergedTree = true).assertIsDisplayed()
                capture("fresh")
                tap("deny")
                compose.waitUntil(20_000) {
                    current().status == AgentTaskStatus.COMPLETED && alert(fresh) == null &&
                        app.personalAutomation.reports.value.count { it.runId == fresh.runId } == 1
                }
                assertNull(vm.taskPanel.value)
                assertEquals(2, current().attempts.size)
                val original = old.messages.flatMap { it.parts }.filterIsInstance<dev.ai.elements.core.model.ToolPart>().single()
                assertEquals(ToolState.OUTPUT_ERROR, original.state)
                assertEquals("Interrupted", original.errorText)
                assertEquals("INTERRUPTED_AT_APPROVAL", old.attempts.last().failure)
                current().messages.assertToolTrace(listOf(ToolState.OUTPUT_ERROR, ToolState.OUTPUT_DENIED))
                val trace = current().messages.flatMap { it.parts }.filterIsInstance<dev.ai.elements.core.model.ToolPart>()
                assertEquals(listOf(original, trace.last()), trace)
                assertEquals(ToolState.OUTPUT_DENIED, trace.last().state)
                capture("denied")
                InstrumentationRegistry.getInstrumentation().sendStatus(2, android.os.Bundle().apply {
                    putString("approvalRecovered", "previous=$oldPid current=${Process.myPid()} attempts=2 denied=1")
                })
                check(probe.edit().clear().commit())
            }
        }
    }
}
