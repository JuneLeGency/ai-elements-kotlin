package dev.ai.elements.samples.personalagent

import android.app.Application
import android.view.inputmethod.InputMethodManager
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.model.ToolState
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class PersonalAgentSampleTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun chatStaysAvailableWhileANoteAwaitsApprovalAndRunsItsFollowUp() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val file = app.filesDir.resolve("tasks.json").toPath()
        val backup = app.filesDir.resolve("tasks-${UUID.randomUUID()}.bak").toPath()
        val notes = app.getSharedPreferences("notes", Application.MODE_PRIVATE)
        val before = notes.getString("latest", null)
        // Keep any existing sample tasks out of this first-launch scenario.
        if (Files.exists(file)) Files.move(file, backup)
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var assistant: Assistant
                scenario.onActivity { assistant = ViewModelProvider(it)[Assistant::class.java] }
                fun task() = assistant.runtime.tasks.value.singleOrNull()
                fun type(text: String) {
                    compose.onNode(hasSetTextAction()).performClick().performTextInput(text)
                    scenario.onActivity {
                        it.getSystemService(InputMethodManager::class.java)
                            .hideSoftInputFromWindow(it.window.decorView.windowToken, 0)
                    }
                    compose.waitForIdle()
                }

                compose.onNodeWithText("Save a note in the background").performClick()
                compose.waitUntil(20_000) { task()?.status == AgentTaskStatus.WAITING_APPROVAL }
                val first = requireNotNull(task())
                type("What is 12 * 8?")
                compose.onNodeWithTag("send-button").performClick()
                compose.waitUntil(30_000) {
                    val chat = assistant.chat.state.value
                    !chat.isBusy && chat.messages.size == 2
                }
                val conversation = assistant.chat.state.value.messages
                assertEquals("96", conversation.last().parts.filterIsInstance<ToolPart>().single().output)
                assertEquals(first.approvalId, task()?.approvalId)

                compose.onNodeWithText("Inbox (1)").performClick()
                compose.onNodeWithTag("agent-task-${first.id}").performClick()
                compose.onNodeWithText("View run 1").performClick()
                compose.onNodeWithTag("agent-run-progress").assertExists()
                compose.onNodeWithTag("deny", useUnmergedTree = true).assertDoesNotExist()
                assertEquals(first.approvalId, task()?.approvalId)
                compose.onNodeWithText("Back").performClick()
                val next = "What is 6 * 7?"
                type(next)
                compose.onNodeWithText("Queue").performClick()
                compose.waitUntil(5_000) { task()?.followUps == listOf(next) }
                assertEquals(first.runId, task()?.runId)
                compose.waitUntil(10_000) { compose.onAllNodesWithTag("deny", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
                compose.onNodeWithTag("deny", useUnmergedTree = true).performClick()
                compose.waitUntil(45_000) {
                    val result = task() ?: return@waitUntil false
                    result.runId != first.runId && result.status == AgentTaskStatus.COMPLETED && !result.unread
                }
                val result = requireNotNull(task())
                assertEquals(first.id, result.id)
                assertEquals(2, result.attempts.size)
                val tools = result.messages.flatMap { it.parts }.filterIsInstance<ToolPart>()
                assertEquals(ToolState.OUTPUT_DENIED, tools.single { it.name == "save_note" }.state)
                assertEquals("42", tools.single { it.name == "calculate" }.output)
                assertEquals(before, notes.getString("latest", null))
                assertEquals(conversation, assistant.chat.state.value.messages)
                assertFalse(assistant.chat.state.value.isBusy)
                compose.onNodeWithText("View run 2").performClick()
                compose.onNodeWithTag("agent-run-history").assertExists()
                compose.onNodeWithTag("tool-calculate").assertExists()
                compose.onNodeWithTag("tool-save_note").assertDoesNotExist()
                compose.onNodeWithText("Back").performClick()
                compose.onNodeWithText("Back").performClick()
                compose.onNodeWithTag("agent-inbox").assertExists()
                compose.onNodeWithTag("agent-task-${first.id}").assertDoesNotExist()
            }
        } finally {
            if (Files.exists(backup)) Files.move(backup, file, StandardCopyOption.REPLACE_EXISTING)
            else Files.deleteIfExists(file)
        }
    }

    @Test fun switchingModeToBackgroundQueuesTaskImmediatelyAndKeepsInlineChatClean() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val file = app.filesDir.resolve("tasks.json").toPath()
        val backup = app.filesDir.resolve("tasks-${UUID.randomUUID()}.bak").toPath()
        if (Files.exists(file)) Files.move(file, backup)
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var assistant: Assistant
                scenario.onActivity { assistant = ViewModelProvider(it)[Assistant::class.java] }
                fun type(text: String) {
                    compose.onNode(hasSetTextAction()).performClick().performTextInput(text)
                    scenario.onActivity {
                        it.getSystemService(InputMethodManager::class.java)
                            .hideSoftInputFromWindow(it.window.decorView.windowToken, 0)
                    }
                    compose.waitForIdle()
                }

                compose.onNodeWithTag("mode-background").performClick()
                type("What is 6 * 7?")
                compose.onNodeWithTag("send-button").performClick()
                compose.waitUntil(20_000) {
                    val chat = assistant.chat.state.value
                    !chat.isBusy && chat.messages.size == 2 &&
                        assistant.runtime.tasks.value.singleOrNull()?.status == AgentTaskStatus.COMPLETED
                }
                assertTrue(assistant.chat.state.value.messages.last().text.startsWith("Queued task "))
                val queued = assistant.runtime.tasks.value.single()
                assertEquals("42", queued.messages.flatMap { it.parts }.filterIsInstance<ToolPart>().single().output)

                compose.onNodeWithTag("mode-inline").performClick()
                type("What is 12 * 8?")
                compose.onNodeWithTag("send-button").performClick()
                compose.waitUntil(20_000) {
                    val chat = assistant.chat.state.value
                    !chat.isBusy && chat.messages.size == 4
                }
                assertEquals("96", assistant.chat.state.value.messages.last().parts.filterIsInstance<ToolPart>().single().output)
                assertEquals(1, assistant.runtime.tasks.value.size)

                compose.onNodeWithTag("mode-auto").performClick()
                type("""delegate_task {"agent_name":"helper","task":"What is 9 * 9?"}""")
                compose.onNodeWithTag("send-button").performClick()
                compose.waitUntil(25_000) {
                    val chat = assistant.chat.state.value
                    !chat.isBusy && chat.messages.size == 6 &&
                        assistant.runtime.tasks.value.size == 2 &&
                        assistant.runtime.tasks.value.all { it.status == AgentTaskStatus.COMPLETED }
                }
                val delegated = assistant.runtime.tasks.value.last()
                assertEquals("81", delegated.messages.flatMap { it.parts }.filterIsInstance<ToolPart>().single().output)
            }
        } finally {
            if (Files.exists(backup)) Files.move(backup, file, StandardCopyOption.REPLACE_EXISTING)
            else Files.deleteIfExists(file)
        }
    }
}
