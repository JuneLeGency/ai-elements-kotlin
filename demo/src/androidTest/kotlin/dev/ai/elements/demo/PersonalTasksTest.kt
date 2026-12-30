package dev.ai.elements.demo

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.graphics.asAndroidBitmap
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
import java.util.UUID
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

    private fun awaitFrame(tag: String) = compose.waitUntil(15_000) {
        compose.mainClock.advanceTimeByFrame()
        compose.onAllNodesWithTag(tag).fetchSemanticsNodes().size == 1
    }

    // A report emits every 18 ms. Drive frames until the requested transition rather than
    // waiting for a continuously changing report to go idle before the close button can fire.
    private fun closeStreamingPanel(afterClose: () -> Unit = {}, interact: () -> Unit) {
        val clock = compose.mainClock
        val original = clock.autoAdvance
        clock.autoAdvance = false
        try {
            interact()
            awaitFrame("close-tasks")
            compose.onNodeWithTag("close-tasks").performClick()
            compose.waitUntil(15_000) {
                clock.advanceTimeByFrame()
                compose.onAllNodesWithTag("close-tasks").fetchSemanticsNodes().isEmpty()
            }
            afterClose()
        } finally {
            clock.autoAdvance = original
        }
    }

    /** Explicitly opt in on a disposable Demo installation with a loopback model. */
    @Test fun liveModelSwitchesClassicAndPersonalWhileKeepingTheOriginalRun() = runBlocking<Unit> {
        val args = androidx.test.platform.app.InstrumentationRegistry.getArguments()
        val port = args.getString("liveSwitchPort")?.toIntOrNull()
        val model = args.getString("liveSwitchModel").orEmpty()
        org.junit.Assume.assumeTrue(port != null && port in 1024..65535 && model.isNotBlank())
        val profile = ProviderProfile(UUID.randomUUID().toString(), "Local test", ProviderKind.OPENAI,
            "http://127.0.0.1:$port/v1", model, useTools = true)
        val app = resetDemoApp(profile).also { it.leanAgent() }
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var vm: ChatViewModel
                scenario.onActivity { vm = ViewModelProvider(it)[ChatViewModel::class.java] }
                val owner = vm.conversationId.value
                fun tasks() = app.tasks.tasks.value.filter { it.conversationId == owner }
                fun select(tag: String) {
                    tap("chat-mode")
                    compose.onNodeWithTag(tag).performScrollTo().performClick()
                }
                fun say(word: String) {
                    compose.submitTaskText("Reply with the single word $word.")
                    compose.waitUntil(90000) {
                        val state = vm.chatState.value
                        !state.isBusy && state.messages.lastOrNull()?.let {
                            it.role == Role.ASSISTANT && word in it.text
                        } == true
                    }
                }
                try {
                    say("PEACH")
                    assertTrue(tasks().isEmpty())
                    select("mode-personal")
                    assertEquals(ExecutionMode.BACKGROUND, app.settings.executionMode.value)
                    compose.submitTaskText("Reply with the single word ORCHID.")
                    compose.waitUntil(90000) { tasks().singleOrNull()?.status == AgentTaskStatus.COMPLETED }
                    val run = tasks().single()
                    assertTrue("ORCHID" in run.messages.last().text)
                    select("mode-classic")
                    assertEquals(ExecutionMode.INLINE, app.settings.executionMode.value)
                    say("PLUM")
                    assertEquals(owner, vm.conversationId.value)
                    assertEquals(run.runId, tasks().single().runId)
                    tap("chat-report-${run.runId}")
                    compose.onNodeWithTag("agent-run-history").assertExists()
                } finally {
                    tasks().filter { it.isActive }.forEach { app.tasks.cancel(it.id, it.runId) }
                    app.tasks.forgetConversation(owner) { app.runtime.clearTaskData(listOf(it)) }
                }
            }
        } finally {
            app.settings.setExecutionMode(ExecutionMode.INLINE)
            app.settings.setPersonalMode(false)
            app.providers.remove(profile.id)
        }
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
                tap("chat-options")
                tap("mode-single")
                tap("chat-mode")
                tap("chat-options")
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
                tap("chat-options")
                compose.onNodeWithTag("execution-auto").performScrollTo().performClick()
                compose.submitTaskText("wait: long report")
                tap("detach-task")
                compose.waitUntil(10_000) { !vm.chatState.value.isBusy }
                val active = app.tasks.tasks.value.single { it.conversationId == parent && it.goal == "long report" && it.isActive }
                closeStreamingPanel(afterClose = {
                    // The stream is deliberately still active. Drive the foreground send
                    // through its enabled button without waiting for the whole UI to go idle.
                    awaitFrame("prompt-input")
                    compose.onNodeWithTag("prompt-input").performTextReplacement("What is 2 + 2")
                    compose.waitUntil(15_000) {
                        compose.mainClock.advanceTimeByFrame()
                        compose.onAllNodes(hasTestTag("send-button") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
                    }
                    compose.onNodeWithTag("send-button").performSemanticsAction(SemanticsActions.OnClick) { assertTrue(it()) }
                }) {
                    val row = "chat-run-${active.runId}"
                    awaitFrame(row)
                    // A streaming row can move as the foreground answer finishes.
                    compose.onNodeWithTag(row).performSemanticsAction(SemanticsActions.OnClick) { assertTrue(it()) }
                    awaitFrame("run-detail-${active.runId}")
                    awaitFrame("agent-run-progress")
                    compose.onNodeWithTag("agent-run-progress").assertExists()
                    compose.onNodeWithTag("task-followup").assertDoesNotExist()
                }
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

    @Test fun chatOptionsAreSecondaryAndBackPreservesTheMode() {
        val app = resetDemoApp(ProviderProfile.Presets.first { it.kind == ProviderKind.MOCK })
        fun capture(name: String) {
            if (!app.packageName.startsWith("dev.ai.elements.demo.recovery.")) return
            val inst = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
            compose.waitForIdle()
            app.filesDir.resolve("$name.png").outputStream().use {
                check(inst.uiAutomation.takeScreenshot().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
            }
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            tap("chat-mode")
            compose.onNodeWithTag("mode-classic").assertIsSelected()
            compose.onNodeWithTag("mode-single").assertDoesNotExist()
            compose.onNodeWithTag("task-device").assertDoesNotExist()
            capture("modes")
            tap("chat-options")
            compose.onNodeWithTag("mode-classic").assertDoesNotExist()
            compose.onNodeWithTag("execution-inline").assertIsSelected()
            capture("options")
            tap("chat-options-back")
            compose.onNodeWithTag("mode-classic").assertIsSelected()
            tap("mode-personal")
            tap("chat-mode")
            compose.onNodeWithTag("mode-personal").assertIsSelected()
            tap("mode-classic")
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
                tap("chat-options")
                tap("mode-single")
                compose.onNodeWithTag("new-chat").assertDoesNotExist()
                tap("chat-mode")
                tap("chat-options")
                compose.onNodeWithTag("execution-background").performScrollTo().performClick()
                compose.submitTaskText("Copy a pinned task")
                compose.waitUntil(20_000) { app.tasks.tasks.value.any { it.conversationId == origin && it.needsAttention } }
                assertTrue(vm.chatState.value.messages.isEmpty())
                tap("chat-mode")
                tap("chat-options")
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

    @Test fun composerMessageSurvivesTaskDeliveryAndReopeningWithoutParentGrant() {
        val app = resetDemoApp(ProviderProfile.Presets.first { it.kind == ProviderKind.MOCK })
        app.settings.selectChatMode(true)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var vm: ChatViewModel
            scenario.onActivity { vm = ViewModelProvider(it)[ChatViewModel::class.java] }
            val owner = vm.conversationId.value
            val prompt = "你能做什么呀"
            fun task() = app.tasks.tasks.value.singleOrNull { it.conversationId == owner }
            try {
                compose.submitTaskText(prompt)
                scenario.hideKeyboard()
                compose.waitUntil(30000) { task()?.status == AgentTaskStatus.COMPLETED }
                val row = requireNotNull(task())
                assertFalse("/composed" in row.agent)
                compose.waitUntil(15000) { app.personalAutomation.reports.value.any { it.runId == row.runId } }
                val tag = "submitted-${row.runId}"
                fun checkPrompt() {
                    compose.onNodeWithTag("conversation").performScrollToNode(hasTestTag(tag))
                    compose.onNode(hasText(prompt) and hasAnyAncestor(hasTestTag(tag)), true).assertIsDisplayed()
                    assertTrue(vm.chatState.value.messages.isEmpty())
                }
                checkPrompt()
                scenario.onActivity { vm.newChat() }
                compose.waitUntil(5000) { vm.conversationId.value != owner }
                compose.onNodeWithTag(tag).assertDoesNotExist()
                scenario.onActivity { vm.open(owner) }
                compose.waitUntil(5000) { vm.conversationId.value == owner }
                checkPrompt()
                if (app.packageName.startsWith("dev.ai.elements.demo.recovery.start")) {
                    app.filesDir.resolve("composer-reopened.png").outputStream().use {
                        compose.onRoot().captureToImage().asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
                    }
                }
            } finally {
                runBlocking { app.tasks.forgetConversation(owner) }
                app.settings.setPersonalMode(false)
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
            fun delegate(prompt: String): AgentTask {
                compose.submitTaskText(prompt)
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
                assertTrue(vm.chatState.value.messages.isEmpty())
                compose.submitTaskText("What is 2 + 2", action = "inline-once")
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
                compose.submitTaskText(addition, action = "task-followup-send", field = "task-followup")
                compose.waitUntil(5_000) { tasks().any { it.id == first.id && it.followUps == listOf(addition) } }
                compose.waitUntil(10_000) {
                    compose.onAllNodesWithTag("deny", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
                }
                // The queued follow-up can move the approval row under the keyboard.
                // Locate it after layout and dispatch the action on that exact node.
                scenario.hideKeyboard()
                val deny = compose.onNodeWithTag("deny", useUnmergedTree = true)
                    .performScrollTo().assertIsDisplayed().assertIsEnabled()
                closeStreamingPanel {
                    deny.performSemanticsAction(SemanticsActions.OnClick) { assertTrue(it()) }
                    compose.waitUntil(15_000) {
                        compose.mainClock.advanceTimeByFrame()
                        tasks().single { it.id == first.id }.approvalId == null
                    }
                }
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
