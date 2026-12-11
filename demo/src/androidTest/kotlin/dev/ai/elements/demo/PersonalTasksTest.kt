package dev.ai.elements.demo

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.InputRequest
import dev.ai.elements.core.chat.InputResponse
import dev.ai.elements.core.chat.ToolApprover
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.TextPart
import kotlinx.coroutines.flow.toList
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.core.model.FilePart
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.model.ToolState
import dev.ai.elements.demo.data.AppSettings
import dev.ai.elements.demo.data.ExecutionMode
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** A real offline tool pauses two independent runs until an explicitly addressed decision. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class PersonalTasksTest {
    @get:Rule val compose = createEmptyComposeRule()

    private fun tap(tag: String) {
        compose.waitUntilAtLeastOneExists(hasTestTag(tag), 10_000)
        compose.onNodeWithTag(tag).performClick()
    }

    @Test
    fun remoteFollowUpShowsCurrentMessageBeforeDispatch() = runBlocking<Unit> {
        val app = resetDemoApp()
        val target = app.agents.settings.value.remoteAgents.first()
        val key = with(app.runtime) { target.route().key }
        val task = AgentTask("task", "chat", "second-run", key, "Original instruction", 1L)
        val history = listOf(
            Message("first", Role.USER, listOf(TextPart("t", task.goal))),
            Message("done", Role.ASSISTANT, listOf(TextPart("t", "Finished"))),
            Message("second", Role.USER, listOf(TextPart("t", "Revised instruction"))),
        )
        val requests = mutableListOf<InputRequest>()
        val approver = object : ToolApprover {
            override suspend fun approve(toolCallId: String) = false
            override suspend fun input(request: InputRequest): InputResponse {
                requests.add(request)
                return InputResponse.Decline
            }
        }
        val result = runCatching { app.runtime.taskBackend(task, approver).stream(history).toList() }
        assertEquals("Remote handoff declined", result.exceptionOrNull()?.message)
        val request = requests.single()
        assertEquals(task.runId, request.id)
        assertEquals(app.getString(R.string.task_send_remote, target.url, "Revised instruction"), request.message)
    }

    @Test
    fun pinnedChat_reopensWithHistory_andFileInputRemainsInlineInAutoMode() {
        val app = resetDemoApp(ProviderProfile.Presets.first { it.kind == ProviderKind.MOCK })
        val attachment = FilePart("file", "text/plain", "data:text/plain;base64,b2s=", "note.txt")
        lateinit var parent: String
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var vm: ChatViewModel
                scenario.onActivity { vm = ViewModelProvider(it)[ChatViewModel::class.java] }
                parent = vm.conversationId.value
                tap("chat-mode")
                tap("mode-single")
                tap("chat-mode")
                compose.onNodeWithTag("mode-single").assertIsSelected()
                compose.onNodeWithTag("execution-auto").performScrollTo().performClick()
                scenario.onActivity {
                    assertTrue(vm.send("background: attachment stays inline", listOf(attachment)))
                }
                compose.waitUntil(30_000) {
                    vm.conversations.value.any { it.id == parent && it.messages.lastOrNull()?.role == Role.ASSISTANT }
                }
                assertTrue(app.tasks.tasks.value.none { it.conversationId == parent })
                assertEquals(parent, AppSettings(app).singleChat.value)
                assertEquals(ExecutionMode.AUTO, AppSettings(app).executionMode.value)
            }
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var vm: ChatViewModel
                scenario.onActivity { vm = ViewModelProvider(it)[ChatViewModel::class.java] }
                assertEquals(parent, vm.conversationId.value)
                compose.waitUntil(5_000) { vm.chatState.value.messages.isNotEmpty() }
                assertTrue(vm.chatState.value.messages.first().parts.contains(attachment))
                compose.onNodeWithTag("new-chat").assertDoesNotExist()
            }
        } finally {
            app.settings.setSingleChat(null)
            app.settings.setExecutionMode(ExecutionMode.INLINE)
        }
    }

    @Test
    fun automaticRouting_detachesTheWait_andLetsTheParentContinue() {
        val app = resetDemoApp(ProviderProfile.Presets.first { it.kind == ProviderKind.MOCK })
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var vm: ChatViewModel
            scenario.onActivity { vm = ViewModelProvider(it)[ChatViewModel::class.java] }
            val parent = vm.conversationId.value
            try {
                tap("chat-mode")
                compose.onNodeWithTag("execution-auto").performScrollTo().performClick()
                compose.onNodeWithTag("prompt-input").performClick().performTextInput("wait: long report")
                scenario.hideKeyboard()
                tap("send-button")
                tap("detach-task")
                compose.waitUntil(10_000) { !vm.chatState.value.isBusy }
                assertTrue(app.tasks.tasks.value.any { it.conversationId == parent && it.goal == "long report" && it.isActive })
                compose.onNodeWithTag("prompt-input").performClick().performTextInput("What is 2 + 2")
                tap("send-button")
                compose.waitUntil(30_000) {
                    !vm.chatState.value.isBusy && vm.chatState.value.messages.count { it.role == Role.ASSISTANT } == 2
                }
                assertEquals(1, app.tasks.tasks.value.count { it.conversationId == parent })
            } finally {
                vm.settings.setExecutionMode(ExecutionMode.INLINE)
                runBlocking {
                    app.tasks.tasks.value.filter { it.conversationId == parent && it.isActive }
                        .forEach { app.tasks.cancel(it.id, it.runId) }
                    app.tasks.forgetConversation(parent)
                }
            }
        }
    }

    @Test
    fun singleChat_andBackgroundExecution_areIndependentPreferences() {
        val app = resetDemoApp(ProviderProfile.Presets.first { it.kind == ProviderKind.MOCK })
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var vm: ChatViewModel
            scenario.onActivity { vm = ViewModelProvider(it)[ChatViewModel::class.java] }
            val origin = vm.conversationId.value
            try {
                tap("chat-mode")
                tap("mode-single")
                compose.onNodeWithTag("new-chat").assertDoesNotExist()
                tap("chat-mode")
                compose.onNodeWithTag("execution-background").performScrollTo().performClick()
                compose.onNodeWithTag("prompt-input").performClick().performTextInput("Copy a pinned task")
                scenario.hideKeyboard()
                tap("send-button")
                compose.waitUntil(20_000) { app.tasks.tasks.value.any { it.conversationId == origin && it.needsAttention } }
                assertTrue(vm.chatState.value.messages.isEmpty())
                tap("chat-mode")
                tap("mode-multiple")
                tap("new-chat")
                compose.waitUntil(5_000) { vm.conversationId.value != origin }
                assertTrue(app.tasks.tasks.value.any { it.conversationId == origin && it.needsAttention })
            } finally {
                vm.settings.setSingleChat(null)
                vm.settings.setExecutionMode(ExecutionMode.INLINE)
                runBlocking {
                    app.tasks.tasks.value.filter { it.conversationId == origin && it.isActive }
                        .forEach { app.tasks.cancel(it.id, it.runId) }
                    app.tasks.forgetConversation(origin)
                }
            }
        }
    }

    @Test
    fun backgroundTasks_surviveNavigation_andRouteDecisionsByRun() {
        val app = resetDemoApp(ProviderProfile.Presets.first { it.kind == ProviderKind.MOCK })
        val runtime = app.tasks
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var vm: ChatViewModel
            scenario.onActivity { vm = ViewModelProvider(it)[ChatViewModel::class.java] }
            val parent = vm.conversationId.value
            fun tasks() = runtime.tasks.value.filter { it.conversationId == parent }
            fun type(text: String) {
                compose.onNodeWithTag("prompt-input").performClick().performTextInput(text)
                scenario.hideKeyboard()
            }
            fun delegate(prompt: String): AgentTask {
                type(prompt)
                tap("delegate-task")
                compose.waitUntil(20_000) {
                    tasks().any { it.goal == prompt && it.status == AgentTaskStatus.WAITING_APPROVAL }
                }
                return tasks().single { it.goal == prompt }
            }
            try {
                compose.onNodeWithTag("delegate-task").assertDoesNotExist()
                tap("chat-mode")
                tap("mode-personal")
                val first = delegate("Copy first to my clipboard")
                val second = delegate("Copy second to my clipboard")
                type("What is 2 + 2")
                tap("send-button")
                compose.waitUntil(30_000) {
                    val state = vm.chatState.value
                    !state.isBusy && state.messages.lastOrNull()?.role == Role.ASSISTANT
                }
                tap("new-chat")
                compose.waitUntil(5_000) { vm.conversationId.value != parent }
                compose.onNodeWithTag("agent-task-${first.id}").assertDoesNotExist()
                compose.onNodeWithTag("agent-task-${second.id}").assertDoesNotExist()
                tap("agent-task-bar")
                tap("agent-filter-inbox")
                tap("agent-task-${second.id}")
                tap("personal-task-stop")
                compose.waitUntil(5_000) { tasks().any { it.id == second.id && it.status == AgentTaskStatus.CANCELLED } }
                assertTrue(tasks().single { it.id == first.id }.needsAttention)
                tap("close-tasks")
                tap("agent-task-bar")
                tap("agent-task-${first.id}")
                val addition = "What is 6 * 7"
                compose.onNodeWithTag("task-followup").performClick().performTextInput(addition)
                tap("task-followup-send")
                compose.waitUntil(5_000) { tasks().any { it.id == first.id && it.followUps == listOf(addition) } }
                compose.waitUntil(10_000) {
                    compose.onAllNodesWithTag("deny", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
                }
                compose.onNodeWithTag("deny", useUnmergedTree = true).performClick()
                tap("close-tasks")
                compose.waitUntil(40_000) {
                    tasks().any { it.id == first.id && it.runId != first.runId && it.status == AgentTaskStatus.COMPLETED }
                }
                val result = tasks().single { it.id == first.id }
                assertEquals(addition, result.messages.last { it.role == Role.USER }.text)
                assertTrue(result.messages.flatMap { it.parts }.filterIsInstance<ToolPart>().any { it.state == ToolState.OUTPUT_DENIED })
                assertTrue(vm.chatState.value.messages.isEmpty())
                scenario.onActivity { vm.open(parent) }
                tap("agent-task-${first.id}")
                compose.waitUntil(5_000) { tasks().none { it.id == first.id && it.unread } }
                tap("close-tasks")
                tap("chat-mode")
                tap("mode-classic")
                compose.onNodeWithTag("delegate-task").assertDoesNotExist()
                assertFalse(vm.chatState.value.messages.any { it.text == addition })
            } finally {
                runBlocking {
                    tasks().filter { it.isActive }.forEach { runtime.cancel(it.id, it.runId) }
                    runtime.forgetConversation(parent)
                }
                vm.settings.setPersonalMode(false)
            }
        }
    }
}
