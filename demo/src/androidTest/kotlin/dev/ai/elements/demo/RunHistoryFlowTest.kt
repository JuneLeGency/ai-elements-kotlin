package dev.ai.elements.demo

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.harness.runtime.interactionFor
import dev.ai.elements.demo.data.ExecutionMode
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.harness.runtime.AgentTask
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class RunHistoryFlowTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val mock = ProviderProfile.Presets.first { it.kind == ProviderKind.MOCK }
    private val prompt = """calculate {"expression":"11+12"}"""

    private fun tap(tag: String) {
        compose.waitUntilAtLeastOneExists(hasTestTag(tag), 15_000)
        compose.onNodeWithTag(tag).performClick()
    }

    private fun checkFirstResult(runId: String) {
        compose.waitUntilAtLeastOneExists(hasTestTag("run-detail-$runId"), 15_000)
        compose.onNodeWithTag("task-followup").assertDoesNotExist()
        compose.onNodeWithTag("personal-task-stop").assertDoesNotExist()
        compose.onNodeWithTag("approve", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag("deny", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag("agent-run-history").performScrollToNode(hasTestTag("tool-calculate"))
        tap("tool-calculate")
        compose.onNodeWithText("23", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("42", useUnmergedTree = true).assertDoesNotExist()
    }

    private suspend fun DemoApplication.completed(parent: String): AgentTask {
        val id = tasks.submit(parent, runtime.localTaskAgent, prompt)
        val run = tasks.tasks.value.single { it.id == id }.runId
        val first = withTimeout(40_000) { requireNotNull(tasks.await(id, run)) }
        withTimeout(15_000) { personalAutomation.reports.first { all -> all.any { it.runId == run } } }
        return first
    }

    private suspend fun DemoApplication.clean(parent: String, id: String) {
        val task = tasks.tasks.value.singleOrNull { it.id == id }
        if (task?.isActive == true) tasks.cancel(id, task.runId)
        tasks.forgetConversation(parent) { runtime.clearTaskData(listOf(it)) }
        personalAutomation.forget(id)
    }

    @Test fun olderReportUsesItsOwnToolsAndCannotApproveThePendingFollowUp() {
        val app = resetDemoApp(mock)
        app.leanAgent()
        app.settings.setPersonalMode(true)
        val original = app.personalAutomation.policy.value
        app.personalAutomation.configure(DeliveryPreferences())
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var vm: ChatViewModel
                scenario.onActivity { vm = ViewModelProvider(it)[ChatViewModel::class.java] }
                val owner = vm.conversationId.value
                val first = runBlocking { app.completed(owner) }
                try {
                    assertTrue(runBlocking { app.tasks.followUp(first.id, first.runId, "Copy this to clipboard") })
                    fun task() = app.tasks.tasks.value.single { it.id == first.id }
                    compose.waitUntil(40_000) { task().status == AgentTaskStatus.WAITING_APPROVAL }
                    val pending = task()
                    val card = hasTestTag("agent-task-${first.id}") and hasAnyAncestor(hasTestTag("chat-report-${first.runId}"))
                    compose.waitUntilAtLeastOneExists(card, 15_000)
                    compose.onNode(card).performClick()
                    checkFirstResult(first.runId)
                    assertEquals(pending, task())
                    assertTrue(vm.chatState.value.messages.isEmpty())
                    tap("open-live-task")
                    tap("task-history")
                    tap("open-attempt-${first.runId}")
                    checkFirstResult(first.runId)
                    assertEquals(pending.approvalId, task().approvalId)
                    assertEquals(2, task().attempts.size)
                    tap("close-tasks")
                } finally {
                    runBlocking { app.clean(owner, first.id) }
                }
            }
        } finally {
            app.personalAutomation.configure(original)
            app.settings.setPersonalMode(false)
        }
    }

    @Test fun notificationAfterFollowUpReopensTheOriginalRunWithoutReadingTheNewOne() =
        launchHistoricalNotification(wrongOwner = false)

    @Test fun notificationForWrongConversationCannotReadEitherRun() =
        launchHistoricalNotification(wrongOwner = true)

    // Each cold Activity launch starts with a fresh fixture. A second launch immediately
    // after closing the first can be blocked as a background start by Android.
    private fun launchHistoricalNotification(wrongOwner: Boolean) {
        val app = resetDemoApp(mock)
        app.leanAgent()
        val original = app.personalAutomation.policy.value
        app.personalAutomation.configure(DeliveryPreferences())
        val owner = UUID.randomUUID().toString()
        val first = runBlocking { app.completed(owner) }
        try {
            val intent = app.taskNotificationIntent(first)
            fun task() = app.tasks.tasks.value.single { it.id == first.id }
            runBlocking {
                assertTrue(app.tasks.followUp(first.id, first.runId, """calculate {"expression":"6*7"}"""))
                withTimeout(40_000) { requireNotNull(app.tasks.await(first.id, task().runId)) }
            }
            val latest = task()
            assertTrue(latest.unread)
            assertNotEquals(first.runId, latest.runId)
            if (wrongOwner) intent.putExtra(EXTRA_PERSONAL_CONVERSATION, "not-the-owner")
            ActivityScenario.launch<MainActivity>(intent).use { scenario ->
                if (wrongOwner) {
                    compose.waitForIdle()
                    compose.onNodeWithTag("agent-run-history").assertDoesNotExist()
                    scenario.onActivity {
                        assertNull(ViewModelProvider(it)[ChatViewModel::class.java].taskPanel.value)
                    }
                } else {
                    checkFirstResult(first.runId)
                    tap("close-tasks")
                }
                assertEquals(latest, task())
                assertTrue(task().unread)
            }
        } finally {
            runBlocking { app.clean(owner, first.id) }
            app.personalAutomation.configure(original)
        }
    }

    @Test fun classicBackgroundRunCanBeInspectedInEitherModeAndStaysOnItsOriginalAttempt() {
        val app = resetDemoApp(mock)
        app.leanAgent()
        val original = app.personalAutomation.policy.value
        app.personalAutomation.configure(DeliveryPreferences())
        app.settings.setExecutionMode(ExecutionMode.BACKGROUND)
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var vm: ChatViewModel
                scenario.onActivity { vm = ViewModelProvider(it)[ChatViewModel::class.java] }
                val owner = vm.conversationId.value
                fun current() = app.tasks.tasks.value.singleOrNull { it.conversationId == owner }
                // Keep pumping Compose frames while the detail page commits its read receipt.
                fun <T> action(block: suspend () -> T): T {
                    val result = vm.viewModelScope.async { block() }
                    compose.waitUntil(15000) { result.isCompleted }
                    return runBlocking { result.await() }
                }
                try {
                    compose.submitTaskText("Copy progress to clipboard")
                    compose.waitUntil(30_000) { current()?.status == AgentTaskStatus.WAITING_APPROVAL }
                    val task = requireNotNull(current())
                    val run = task.runId
                    val request = requireNotNull(task.interactionFor(owner))
                    assertFalse(app.settings.personalMode.value)
                    tap("chat-run-$run")
                    compose.onNodeWithTag("agent-run-progress").performScrollToNode(hasTestTag("tool-copy_to_clipboard"))
                    tap("tool-copy_to_clipboard")
                    for (tag in listOf("approve", "deny", "confirmation", "personal-task-stop", "task-followup")) {
                        compose.onNodeWithTag(tag, useUnmergedTree = true).assertDoesNotExist()
                    }
                    assertEquals(task.approvalId, current()?.approvalId)
                    tap("close-tasks")
                    tap("chat-mode")
                    tap("mode-personal")
                    tap("chat-run-$run")
                    tap("open-live-task")
                    compose.waitUntilAtLeastOneExists(hasTestTag("agent-task-detail"), 10000)
                    tap("task-history")
                    tap("open-attempt-$run")
                    compose.onNodeWithTag("agent-run-progress").assertExists()
                    assertTrue(action {
                        app.tasks.decideFromParent(request, false) { it.conversationId == owner }
                    })
                    // Distinguish a stalled task from a stalled history transition.
                    compose.waitUntil(30000) { current()?.status == AgentTaskStatus.COMPLETED }
                    compose.waitUntilAtLeastOneExists(hasTestTag("agent-run-history"), 30000)
                    compose.onNodeWithTag("run-detail-$run").assertExists()
                    assertEquals(AgentTaskStatus.COMPLETED, current()?.status)
                    compose.waitUntil(10000) { current()?.unread == false }
                    assertTrue(action { app.tasks.followUp(task.id, run, "Copy follow-up to clipboard") })
                    compose.waitUntil(30000) { current()?.status == AgentTaskStatus.WAITING_APPROVAL }
                    val followUp = requireNotNull(current())
                    assertNotEquals(run, followUp.runId)
                    // A delayed tap from the parent must not approve the next attempt.
                    assertFalse(action { app.tasks.decideFromParent(request, true) { it.conversationId == owner } })
                    assertEquals(followUp.approvalId, current()?.approvalId)
                    assertEquals(AgentTaskStatus.WAITING_APPROVAL, current()?.status)
                    compose.onNodeWithTag("run-detail-$run").assertExists()
                    compose.onNodeWithTag("approve", useUnmergedTree = true).assertDoesNotExist()
                    assertTrue(vm.chatState.value.messages.isEmpty())
                    tap("close-tasks")
                } finally {
                    current()?.let { action { app.clean(owner, it.id) } }
                }
            }
        } finally {
            app.settings.setExecutionMode(ExecutionMode.INLINE)
            app.settings.setPersonalMode(false)
            app.personalAutomation.configure(original)
        }
    }
}
