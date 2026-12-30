package dev.ai.elements.demo

import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.harness.runtime.resultPageBudgetExceeded
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.model.ToolState
import java.net.InetAddress
import java.net.ServerSocket
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** Validate the entire trace, including subagents. Never print arguments, outputs or credentials. */
internal fun List<Message>.assertToolTrace(expectedProblems: List<ToolState> = emptyList()) {
    val problems = mutableListOf<ToolState>()
    fun visit(message: Message) {
        for (part in message.parts.filterIsInstance<ToolPart>()) {
            if (part.state != ToolState.OUTPUT_AVAILABLE || part.preliminary || part.errorText != null) {
                problems += part.state
            }
            part.subagent?.let(::visit)
        }
    }
    forEach(::visit)
    assertEquals("Unexpected tool states, even if the final answer looks correct", expectedProblems, problems)
}

@OptIn(ExperimentalTestApi::class)
class TaskAuditFlowTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun oversizedInvestigationOffersNarrowingWithoutSendingAPartialComparison() = runBlocking<Unit> {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        org.junit.Assume.assumeTrue(context.packageName.startsWith("dev.ai.elements.demo.recovery.start"))
        ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 25000
            val app = resetDemoApp(ProviderProfile(UUID.randomUUID().toString(), "本机回放", ProviderKind.OLLAMA,
                "http://127.0.0.1:${server.localPort}", "primary", useTools = true))
            app.leanAgent()
            app.settings.selectChatMode(true)
            val replay = async(Dispatchers.IO) {
                for (size in listOf(12001, 6001)) {
                    val text = "项目记录".repeat(size / 4) + "末尾"
                    server.ollamaReply(200, """{"message":{"role":"assistant","content":"$text"},"done":true}""")
                }
            }
            try {
                ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                    lateinit var vm: ChatViewModel
                    scenario.onActivity { vm = ViewModelProvider(it)[ChatViewModel::class.java] }
                    val owner = vm.conversationId.value
                    fun rows() = app.tasks.tasks.value.filter { it.conversationId == owner }
                    try {
                        val sources = listOf("甲方记录", "乙方记录").map { label ->
                            val id = app.tasks.submit(owner, app.runtime.chatTaskAgent(), label)
                            compose.waitUntil(15000) { app.personalAutomation.reports.value.any { it.taskId == id } }
                            rows().single { it.id == id }
                        }
                        replay.await()
                        val plan = dev.ai.elements.harness.runtime.TaskDependencies.capture(owner, sources)
                        val id = app.tasks.submit(owner, app.runtime.goalRoute(plan, false, investigateAt = 0L), "核对双方的结论")
                        compose.waitUntil(15000) { app.personalAutomation.reports.value.any { it.taskId == id } }
                        val failed = rows().single { it.id == id }
                        assertEquals(AgentTaskStatus.FAILED, failed.status)
                        assertTrue(failed.attempts.single().resultPageBudgetExceeded)
                        assertEquals(0, failed.attempts.single().toolCalls)
                        assertFalse(failed.restartable)
                        val tag = "chat-report-${failed.runId}"
                        compose.onNodeWithTag("conversation").performScrollToNode(hasTestTag(tag))
                        compose.onNodeWithText(app.getString(R.string.reply_read_limit), useUnmergedTree = true).assertIsDisplayed()
                        compose.onNodeWithTag("restart-task").assertDoesNotExist()
                        compose.onNodeWithTag("coord-summary")
                            .assertContentDescriptionEquals(app.getString(R.string.coord_summary)).assertIsDisplayed()
                        compose.onNodeWithText(app.getString(R.string.stage_suggest_repair), substring = true,
                            useUnmergedTree = true).assertDoesNotExist()
                        app.filesDir.resolve("audit-budget.png").outputStream().use {
                            check(compose.onRoot().captureToImage().asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
                        }
                        compose.onNodeWithTag("details-${failed.runId}").performClick()
                        compose.waitUntilAtLeastOneExists(hasTestTag("run-detail-${failed.runId}"), 10000)
                        compose.onNodeWithText(app.getString(R.string.detail_read_limit), useUnmergedTree = true).assertExists()
                    } finally {
                        rows().forEach { app.personalAutomation.forget(it.id) }
                        app.tasks.forgetConversation(owner)
                    }
                }
            } finally {
                server.close()
                replay.cancel()
                app.settings.selectChatMode(false)
            }
        }
    }

    @Test fun unconfirmedChatDeliveryLinksToOriginalRunWithoutExposingAnswer() = runBlocking<Unit> {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        org.junit.Assume.assumeTrue(context.packageName.startsWith("dev.ai.elements.demo.recovery.start"))
        ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 30000
            val app = resetDemoApp(ProviderProfile(UUID.randomUUID().toString(), "本机回放", ProviderKind.OLLAMA,
                "http://127.0.0.1:${server.localPort}", "primary", useTools = true))
            app.leanAgent()
            app.settings.selectChatMode(true)
            val queue = dev.ai.elements.harness.runtime.TaskOutbox(app.filesDir.resolve("personal-alerts.json"))
            val replay = async(Dispatchers.IO) {
                server.ollamaReply(200, """{"message":{"role":"assistant","content":"UNCONFIRMED_BODY"},"done":true}""")
            }
            try {
                ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                    lateinit var vm: ChatViewModel
                    scenario.onActivity { vm = ViewModelProvider(it)[ChatViewModel::class.java] }
                    val owner = vm.conversationId.value
                    fun task() = app.tasks.tasks.value.singleOrNull { it.conversationId == owner }
                    try {
                        compose.submitTaskText("帮我整理一下今天的行程")
                        scenario.hideKeyboard()
                        compose.waitUntil(25000) { task()?.isActive == false }
                        replay.await()
                        val done = requireNotNull(task())
                        assertEquals(AgentTaskStatus.COMPLETED, done.status)
                        assertTrue(done.messages.last().text.contains("UNCONFIRMED_BODY"))
                        // Reconstruct the exhausted queue only after the app has finished its own flush.
                        // A pending terminal receipt for a still-running task would be discarded as stale.
                        val automation = app.personalAutomation
                        automation.alerts.reconcile()
                        check(automation.reports.value.any { it.runId == done.runId })
                        automation.forget(done.id)
                        queue.forget(done.id)
                        automation.bindResult(done, setOf(dev.ai.elements.harness.runtime.DeliveryChannel.CHAT))
                        queue.enqueue(done, setOf(dev.ai.elements.harness.runtime.DeliveryChannel.CHAT))
                        queue.flushClassified(maxAttempts = 1) {
                            check(it.runId == done.runId)
                            dev.ai.elements.harness.runtime.DeliveryOutcome.TRANSIENT_FAILURE
                        }
                        automation.alerts.reconcile()
                        check(automation.alerts.failures.value.any { it.runId == done.runId && it.attempts == 1 })
                        val tag = "chat-undelivered-${done.runId}"
                        compose.waitUntilAtLeastOneExists(hasTestTag(tag), 12000)
                        compose.onAllNodesWithTag(tag).assertCountEquals(1)
                        val prompt = compose.onNodeWithTag("submitted-${done.runId}").assertIsDisplayed().getBoundsInRoot()
                        val viewport = compose.onNodeWithTag("conversation").getBoundsInRoot()
                        assertTrue((prompt.top - viewport.top).value in 0f..48f)
                        compose.onNodeWithText("UNCONFIRMED_BODY", substring = true, useUnmergedTree = true).assertDoesNotExist()
                        assertTrue(app.personalAutomation.reports.value.none { it.runId == done.runId })
                        app.filesDir.resolve("audit-undelivered.png").outputStream().use {
                            check(compose.onRoot().captureToImage().asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
                        }
                        compose.onNodeWithTag(tag).performClick()
                        compose.waitUntilAtLeastOneExists(hasTestTag("run-detail-${done.runId}"), 15000)
                        scenario.onActivity { vm.closeTasks() }
                        // Simulate a late accepted report while the exhausted receipt is still on disk.
                        assertFalse(app.runtime.ownsChatTask(done))
                        check(app.runtime.matchesSelectedParent(done) && app.personalAutomation.permitsChat(done))
                        val plan = dev.ai.elements.harness.runtime.TaskDependencies.capture(owner, listOf(done))
                        val child = app.tasks.submit(owner, app.runtime.goalRoute(plan, review = false), "根据行程提取下一步")
                        fun dependent() = app.tasks.tasks.value.single { it.id == child }
                        app.tasks.restore()
                        assertEquals(AgentTaskStatus.QUEUED, dependent().status)
                        assertEquals("goal:receipts", app.dependentGoals.waitingFor(dependent()))
                        val joined = async(Dispatchers.IO) {
                            server.ollamaReply(200, """{"message":{"role":"assistant","content":"NEXT_STEP"},"done":true}""")
                        }
                        app.personalAutomation.report(done)
                        compose.waitUntil(10000) { automation.alerts.failures.value.none { it.runId == done.runId } }
                        assertTrue(queue.failures().none { it.runId == done.runId })
                        compose.waitUntilAtLeastOneExists(hasTestTag("chat-report-${done.runId}"), 12000)
                        compose.onNodeWithTag(tag).assertDoesNotExist()
                        compose.onAllNodesWithTag("chat-report-${done.runId}").assertCountEquals(1)
                        compose.onNodeWithTag("submitted-${done.runId}").assertIsDisplayed()
                        assertTrue(vm.chatState.value.messages.isEmpty())
                        compose.waitUntil(20000) { !dependent().isActive }
                        assertEquals(AgentTaskStatus.COMPLETED, dependent().status)
                        assertEquals(1, dependent().attempts.size)
                        assertTrue(joined.await().toString().contains("UNCONFIRMED_BODY"))
                        compose.waitUntil(10000) { automation.reports.value.any { it.taskId == child && it.summary == "NEXT_STEP" } }
                        assertEquals(1, automation.reports.value.count { it.taskId == child })
                    } finally {
                        app.tasks.tasks.value.filter { it.conversationId == owner }.forEach {
                            if (it.isActive) app.tasks.cancel(it.id, it.runId)
                            queue.forget(it.id)
                            app.personalAutomation.forget(it.id)
                        }
                        app.tasks.forgetConversation(owner)
                    }
                }
            } finally {
                replay.cancel()
                server.close()
                app.settings.selectChatMode(false)
            }
        }
    }

    @Test fun toolSuccessWithoutFinalTextIsNotAChatAnswer() = runBlocking<Unit> {
        ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 60000
            val app = resetDemoApp(ProviderProfile(UUID.randomUUID().toString(), "本机回放", ProviderKind.OLLAMA,
                "http://127.0.0.1:${server.localPort}", "primary", useTools = true))
            app.leanAgent()
            app.settings.selectChatMode(true)
            val replay = async(Dispatchers.IO) {
                server.ollamaReply(200, """{"message":{"role":"assistant","content":"我先算一下。","tool_calls":[{"id":"cost","function":{"name":"calculate","arguments":{"expression":"12+8"}}}]},"done":true}""")
                server.ollamaReply(200, """{"message":{"role":"assistant","content":""},"done":true}""")
            }
            try {
                ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                    lateinit var vm: ChatViewModel
                    scenario.onActivity { vm = ViewModelProvider(it)[ChatViewModel::class.java] }
                    val owner = vm.conversationId.value
                    fun task() = app.tasks.tasks.value.singleOrNull { it.conversationId == owner }
                    try {
                        compose.submitTaskText("车费 12 元，餐费 8 元，合计多少？")
                        scenario.hideKeyboard()
                        compose.waitUntil(25000) { task()?.isActive == false }
                        val done = requireNotNull(task())
                        val attempt = done.attempts.single()
                        assertEquals(AgentTaskStatus.FAILED, done.status)
                        assertEquals("EMPTY_REPLY", attempt.failure)
                        assertEquals("20", done.messages.last().parts.filterIsInstance<ToolPart>().single().output)
                        assertTrue("我先算一下" in done.messages.last().text)
                        compose.waitUntil(12000) { app.personalAutomation.reports.value.any { it.runId == done.runId } }
                        val report = app.personalAutomation.reports.value.single { it.runId == done.runId }
                        assertTrue(report.summary.isEmpty())
                        compose.waitUntilAtLeastOneExists(hasTestTag("chat-report-${done.runId}"), 12000)
                        compose.onNodeWithText(app.getString(R.string.reply_missing_answer), useUnmergedTree = true).assertIsDisplayed()
                        compose.onNodeWithText("我先算一下。", useUnmergedTree = true).assertDoesNotExist()
                        compose.onNodeWithTag("coord-summary").assertDoesNotExist()
                        compose.onNodeWithTag("chat-task-focus").assertDoesNotExist()
                        compose.onNodeWithTag("timeline-toggle-${done.runId}").performClick()
                        compose.onNodeWithTag("timeline-step-${done.runId}-0").performScrollTo().assertIsDisplayed()
                        if (app.packageName.startsWith("dev.ai.elements.demo.recovery.start")) {
                            compose.waitForIdle()
                            app.filesDir.resolve("audit-unanswered.png").outputStream().use {
                                check(compose.onRoot().captureToImage().asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
                            }
                        }
                        replay.await()
                    } finally {
                        task()?.let {
                            if (it.isActive) app.tasks.cancel(it.id, it.runId)
                            app.personalAutomation.forget(it.id)
                        }
                        app.tasks.forgetConversation(owner)
                    }
                }
            } finally {
                replay.cancel()
                server.close()
                app.settings.selectChatMode(false)
            }
        }
    }

    @Test fun queuedMessagesRemainSeparateWhenOneMergedTurnRuns() = runBlocking<Unit> {
        ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 60000
            val app = resetDemoApp(ProviderProfile(UUID.randomUUID().toString(), "本机回放", ProviderKind.OLLAMA,
                "http://127.0.0.1:${server.localPort}", "primary", useTools = true))
            app.leanAgent()
            app.settings.selectChatMode(true)
            val release = java.util.concurrent.CountDownLatch(1)
            val additions = listOf("只看一年期", "按城市分组")
            fun answer(text: String) = """{"message":{"role":"assistant","content":"$text"},"done":true}"""
            val replay = async(Dispatchers.IO) {
                server.ollamaReply(200, answer("收到，正在整理。")) {
                    check(release.await(45, java.util.concurrent.TimeUnit.SECONDS))
                }
                server.ollamaReply(200, answer("已按城市分组，只保留一年期。"))
            }
            try {
                ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                    lateinit var vm: ChatViewModel
                    scenario.onActivity { vm = ViewModelProvider(it)[ChatViewModel::class.java] }
                    val owner = vm.conversationId.value
                    fun current() = app.tasks.tasks.value.singleOrNull { it.conversationId == owner }
                    fun node(tag: String) = compose.onNodeWithTag(tag, true)
                    fun visible(tag: String, text: String) {
                        node("conversation").performScrollToNode(hasTestTag(tag))
                        compose.onNode(hasText(text) and hasAnyAncestor(hasTestTag(tag)), true).assertIsDisplayed()
                    }
                    fun shot(name: String) {
                        if (!app.packageName.startsWith("dev.ai.elements.demo.recovery.start")) return
                        compose.waitForIdle()
                        Thread.sleep(400)
                        app.filesDir.resolve("audit-$name.png").outputStream().use {
                            check(compose.onRoot().captureToImage().asAndroidBitmap()
                                .compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
                        }
                    }
                    try {
                        val prompt = "帮我整理存款利率"
                        compose.submitTaskText(prompt)
                        scenario.hideKeyboard()
                        compose.waitUntil(15000) { current()?.status == AgentTaskStatus.RUNNING }
                        val initial = requireNotNull(current())
                        val live = "chat-run-${initial.runId}"
                        compose.waitUntil(8000) { compose.onAllNodesWithTag(live, true).fetchSemanticsNodes().size == 1 }
                        node(live).assertIsDisplayed()
                        node("chat-task-focus").assertDoesNotExist()
                        node("send-destination").assertDoesNotExist()
                        compose.onNodeWithText(app.getString(R.string.reply_working), useUnmergedTree = true).assertDoesNotExist()
                        shot("typing")
                        compose.waitUntil(10000) { compose.onAllNodesWithTag("ack-${initial.runId}", true).fetchSemanticsNodes().size == 1 }
                        shot("ack")
                        assertTrue(vm.chatState.value.messages.isEmpty())
                        compose.onNodeWithTag("progress-${initial.runId}").performClick()
                        compose.waitUntilAtLeastOneExists(hasTestTag("open-live-task"), 10000)
                        node("open-live-task").performClick()
                        compose.waitUntilAtLeastOneExists(hasTestTag("task-followup"), 10000)
                        additions.forEachIndexed { index, item ->
                            compose.submitTaskText(item, action = "task-followup-send", field = "task-followup")
                            compose.waitUntil(8000) { current()?.followUps?.size == index + 1 }
                        }
                        node("close-tasks").performClick()
                        compose.waitUntilDoesNotExist(hasTestTag("task-center-panel"), 10000)
                        scenario.hideKeyboard()
                        additions.forEachIndexed { i, text -> visible("waiting-${initial.runId}-$i", text) }
                        shot("queued")
                        release.countDown()
                        compose.waitUntil(20000) { current()?.status == AgentTaskStatus.COMPLETED &&
                            current()?.runId != initial.runId }
                        val done = requireNotNull(current())
                        node(live).assertDoesNotExist()
                        node("ack-${initial.runId}").assertDoesNotExist()
                        assertEquals(2, done.attempts.size)
                        assertTrue(done.followUps.isEmpty())
                        done.messages.assertToolTrace()
                        val merged = dev.ai.elements.harness.runtime.formatCoalescedFollowUps(additions)
                        assertEquals(merged, done.messages.last { it.role == dev.ai.elements.core.model.Role.USER }.text)
                        assertTrue("follow_up_constraints" in replay.await().toString())
                        compose.waitUntil(15000) { app.personalAutomation.reports.value.any { it.runId == done.runId } }
                        scenario.onActivity { vm.newChat() }
                        compose.waitUntil(5000) { vm.conversationId.value != owner }
                        scenario.onActivity { vm.open(owner) }
                        compose.waitUntil(5000) { vm.conversationId.value == owner }
                        visible("submitted-${initial.runId}", prompt)
                        visible("submitted-${done.runId}", additions.first())
                        visible("submitted-${done.runId}-1", additions.last())
                        compose.onNodeWithText("follow_up_constraints", substring = true, useUnmergedTree = true).assertDoesNotExist()
                        compose.onNodeWithTag("waiting-${initial.runId}-0", true).assertDoesNotExist()
                        node("chat-task-focus").assertDoesNotExist()
                        node("send-destination").assertDoesNotExist()
                        shot("merged")
                        scenario.onActivity { vm.openTasks(done.id) }
                        compose.waitUntilAtLeastOneExists(hasTestTag("task-center-panel"), 10000)
                        compose.onNodeWithText("follow_up_constraints", substring = true, useUnmergedTree = true).assertDoesNotExist()
                        compose.onNodeWithText(additions.joinToString("\n"), useUnmergedTree = true).assertExists()
                        node("close-tasks").performClick()
                    } finally {
                        release.countDown()
                        current()?.takeIf { it.isActive }?.let { app.tasks.cancel(it.id, it.runId) }
                        current()?.let { app.personalAutomation.forget(it.id) }
                        app.tasks.forgetConversation(owner)
                    }
                }
            } finally {
                release.countDown()
                replay.cancel()
                server.close()
                app.settings.selectChatMode(false)
            }
        }
    }

    @Test fun repairedQuestionAndFollowUpRetainTheOriginalTrace() = runBlocking<Unit> {
        ServerSocket(0, 8, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 60000
            val profile = ProviderProfile(UUID.randomUUID().toString(), "本机回放", ProviderKind.OLLAMA,
                "http://127.0.0.1:${server.localPort}", "primary", useTools = true)
            val app = resetDemoApp(profile)
            app.leanAgent()
            app.settings.selectChatMode(true)
            val old = app.personalAutomation.policy.value
            app.personalAutomation.configure(DeliveryPreferences())
            fun call(id: String, item: String) =
                """{"message":{"role":"assistant","tool_calls":[{"id":"$id","function":{"name":"ask_user_question","arguments":{"questions":[$item]}}}]},"done":true}"""
            fun answer(text: String) = """{"message":{"role":"assistant","content":"$text"},"done":true}"""
            val replay = async(Dispatchers.IO) {
                server.ollamaReply(200, call("empty", "{}"))
                val repair = server.ollamaReply(200, call("valid",
                    """{"header":"利率类型","question":"你想比较哪种利率？","options":[{"label":"存款"},{"label":"贷款"}]}"""))
                val answered = server.ollamaReply(200, answer("我会按存款利率比较。"))
                val follow = server.ollamaReply(200, answer("范围已更新为一年期定期存款。"))
                assertTrue("No question was shown" in repair.toString())
                assertTrue("存款" in answered.toString())
                assertTrue("只看一年期" in follow.toString())
            }
            try {
                ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                    lateinit var vm: ChatViewModel
                    scenario.onActivity { vm = ViewModelProvider(it)[ChatViewModel::class.java] }
                    val owner = vm.conversationId.value
                    fun current() = app.tasks.tasks.value.singleOrNull { it.conversationId == owner }
                    fun node(tag: String): SemanticsNodeInteraction {
                        compose.waitUntil(12000) { compose.onAllNodesWithTag(tag, true).fetchSemanticsNodes().size == 1 }
                        return compose.onNodeWithTag(tag, true)
                    }
                    fun shot(name: String, dialog: Boolean = false) {
                        if (!app.packageName.startsWith("dev.ai.elements.demo.recovery.start")) return
                        compose.waitForIdle()
                        Thread.sleep(400)
                        val root = if (dialog) node("task-center-panel") else compose.onRoot()
                        app.filesDir.resolve("audit-$name.png").outputStream().use {
                            check(root.captureToImage().asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
                        }
                    }
                    fun bubble(id: String, prompt: String) {
                        val tag = "submitted-$id"
                        node("conversation").performScrollToNode(hasTestTag(tag))
                        compose.onNode(hasText(prompt) and hasAnyAncestor(hasTestTag(tag)), true).assertIsDisplayed()
                    }
                    try {
                        val prompt = "帮我探索一下，看看各大银行的利率情况"
                        compose.submitTaskText(prompt)
                        scenario.hideKeyboard()
                        compose.waitUntil(20000) { current()?.needsAttention == true }
                        val first = requireNotNull(current())
                        assertEquals(AgentTaskStatus.WAITING_INPUT, first.status)
                        bubble(first.runId, prompt)
                        node("input-option-利率类型-存款").performScrollTo().performClick()
                        shot("question")
                        node("input-submit").performScrollTo().performClick()
                        compose.waitUntil(20000) { app.personalAutomation.reports.value.any { it.runId == first.runId } }
                        val done = requireNotNull(current())
                        assertEquals(AgentTaskStatus.COMPLETED, done.status)
                        done.messages.assertToolTrace(listOf(ToolState.OUTPUT_ERROR))
                        val calls = done.messages.last().parts.filterIsInstance<ToolPart>()
                        assertEquals(listOf(ToolState.OUTPUT_ERROR, ToolState.OUTPUT_AVAILABLE), calls.map { it.state })
                        assertEquals(listOf("INPUT_ACCEPTED"), done.attempts.single().decisions.map { it.outcome })
                        node("timeline-issues-${first.runId}").assertIsDisplayed()
                        shot("completed")
                        node("timeline-toggle-${first.runId}").performClick()
                        node("timeline-step-${first.runId}-0").performScrollTo().assertIsDisplayed()
                        shot("expanded")
                        node("timeline-step-${first.runId}-0").performClick()
                        node("question-not-shown").assertIsDisplayed()
                        shot("error", true)
                        node("question-raw").performClick()
                        node("agent-tool-inspection").assertIsDisplayed()
                        node("close-tasks").performClick()
                        compose.waitUntilDoesNotExist(hasTestTag("task-center-panel"), 10000)
                        val more = "只看一年期"
                        assertTrue(app.tasks.followUp(first.id, first.runId, more))
                        compose.waitUntil(20000) { app.personalAutomation.reports.value.any {
                            it.taskId == first.id && it.runId != first.runId
                        } }
                        val second = requireNotNull(current())
                        assertEquals(AgentTaskStatus.COMPLETED, second.status)
                        second.messages.assertToolTrace(listOf(ToolState.OUTPUT_ERROR))
                        scenario.onActivity { vm.newChat() }
                        compose.waitUntil(5000) { vm.conversationId.value != owner }
                        scenario.onActivity { vm.open(owner) }
                        compose.waitUntil(5000) { vm.conversationId.value == owner }
                        bubble(first.runId, prompt)
                        bubble(second.runId, more)
                        shot("reopened")
                        replay.await()
                    } catch (failure: Throwable) {
                        runCatching { shot("failure", vm.taskPanel.value != null) }
                        throw failure
                    } finally {
                        current()?.takeIf { it.isActive }?.let { app.tasks.cancel(it.id, it.runId) }
                        app.tasks.forgetConversation(owner)
                    }
                }
            } finally {
                replay.cancel()
                server.close()
                app.personalAutomation.configure(old)
                app.settings.setPersonalMode(false)
            }
        }
    }
}
