package dev.ai.elements.demo

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.demo.data.ExecutionMode
import dev.ai.elements.harness.runtime.TaskAction
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class TaskCommandTest {
    @get:Rule val compose = createEmptyComposeRule()

    private fun tap(tag: String) {
        compose.waitUntilAtLeastOneExists(hasTestTag(tag), 10_000)
        compose.onNodeWithTag(tag).performClick()
    }

    private fun ActivityScenario<MainActivity>.send(text: String) {
        compose.onNodeWithTag("prompt-input").performClick().performTextInput(text)
        hideKeyboard()
        tap("send-button")
    }

    @Test fun onlyAddressedCommandsAreHandledLocally() {
        assertEquals(TaskAction.INSPECT, taskIntent("任务进度")?.action)
        assertEquals(TaskAction.STOP, taskIntent("cancel that task")?.action)
        assertEquals("周报", taskIntent("补充任务 周报：包含价格")?.target)
        assertEquals("include: charts", taskIntent("/follow report | include: charts")?.text)
        assertEquals(TaskAction.CLARIFY, taskIntent("/follow report |")?.action)
        assertNull(taskIntent("Explain how to stop a task"))
        assertNull(taskIntent("/stopwatch"))
    }

    @Test fun chatCommands_confirmSameNameAndRejectStaleAndForeignActions() {
        val app = resetDemoApp(ProviderProfile.Presets.first { it.kind == ProviderKind.MOCK })
        app.settings.setPersonalMode(true)
        val runtime = app.tasks
        val goal = "Copy the brief"
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var vm: ChatViewModel
            scenario.onActivity { vm = ViewModelProvider(it)[ChatViewModel::class.java] }
            val parent = vm.conversationId.value
            try {
                val (first, second) = runBlocking {
                    List(2) { runtime.submit(parent, app.runtime.localTaskAgent, goal) }
                }
                compose.waitUntil(15_000) {
                    runtime.tasks.value.count { it.conversationId == parent && it.needsAttention } == 2
                }
                scenario.send("/follow $goal | include prices")
                tap("task-choice-$first")
                tap("task-command-confirm")
                compose.waitUntil(5_000) { runtime.tasks.value.single { it.id == first }.followUps == listOf("include prices") }
                assertTrue(runtime.tasks.value.single { it.id == second }.followUps.isEmpty())
                tap("close-tasks")
                scenario.send("停止任务 $goal")
                tap("task-choice-$second")
                val prompt = requireNotNull(vm.command.value)
                assertTrue(runtime.tasks.value.single { it.id == second }.isActive)
                tap("task-command-confirm")
                compose.waitUntil(5_000) { runtime.tasks.value.single { it.id == second }.status == AgentTaskStatus.CANCELLED }
                tap("close-tasks")
                scenario.send("/status $first")
                tap("task-history")
                val runId = runtime.tasks.value.single { it.id == first }.runId
                compose.onNodeWithTag("attempt-$runId").assertExists()
                scenario.onActivity {
                    vm.closeTasks()
                    vm.newChat()
                    vm.confirmCommand(prompt)
                    assertTrue(vm.routeCommand("/stop $first"))
                    assertNull(vm.command.value)
                }
                assertTrue(runtime.tasks.value.single { it.id == first }.needsAttention)
                assertTrue(vm.chatState.value.messages.isEmpty())
            } finally {
                app.settings.setPersonalMode(false)
                runBlocking {
                    runtime.tasks.value.filter { it.conversationId == parent && it.isActive }
                        .forEach { runtime.cancel(it.id, it.runId) }
                    runtime.forgetConversation(parent) { app.runtime.clearTaskData(listOf(it)) }
                }
            }
        }
    }

    @Test fun chatReceipts_surviveReadAndReopen_withoutEnteringTheModelHistory() {
        val app = resetDemoApp(ProviderProfile.Presets.first { it.kind == ProviderKind.MOCK })
        app.settings.setPersonalMode(true)
        lateinit var parent: String
        lateinit var resultId: String
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var vm: ChatViewModel
                scenario.onActivity { vm = ViewModelProvider(it)[ChatViewModel::class.java] }
                parent = vm.conversationId.value
                val id = runBlocking { app.tasks.submit(parent, app.runtime.localTaskAgent, "What is 4 + 4") }
                compose.waitUntil(30_000) { app.personalAutomation.reports.value.any { it.taskId == id } }
                resultId = app.personalAutomation.reports.value.single { it.taskId == id }.runId
                tap("agent-task-$id")
                compose.waitUntil(5_000) { app.tasks.tasks.value.none { it.id == id && it.unread } }
                tap("close-tasks")
                assertTrue(vm.chatState.value.messages.isEmpty())
                compose.onNodeWithTag("chat-report-$resultId").assertExists()
            }
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var vm: ChatViewModel
                scenario.onActivity { vm = ViewModelProvider(it)[ChatViewModel::class.java] }
                compose.waitUntil(5_000) { vm.conversations.value.any { it.id == parent } }
                scenario.onActivity { vm.open(parent) }
                compose.waitUntilAtLeastOneExists(hasTestTag("chat-report-$resultId"), 5_000)
                assertTrue(vm.chatState.value.messages.isEmpty())
                app.settings.setExecutionMode(ExecutionMode.AUTO)
                scenario.send("wait: What is 5 + 5")
                compose.waitUntil(30_000) { vm.chatState.value.messages.size == 2 && !vm.chatState.value.isBusy }
                val last = app.tasks.tasks.value.last { it.conversationId == parent }
                assertTrue(last.reportedInline)
                assertFalse(last.unread)
                runBlocking { app.personalAutomation.alerts.reconcile() }
                assertEquals(1, app.personalAutomation.reports.value.count { it.conversationId == parent })
            }
        } finally {
            app.settings.setPersonalMode(false)
            app.settings.setExecutionMode(ExecutionMode.INLINE)
            runBlocking { app.tasks.forgetConversation(parent) { app.runtime.clearTaskData(listOf(it)) } }
        }
    }
}
