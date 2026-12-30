package dev.ai.elements.demo

import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.demo.data.ExecutionMode
import java.net.InetAddress
import java.net.ServerSocket
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** Hold the worker behind a latch. Only the front desk can send the acknowledgement. */
@OptIn(ExperimentalTestApi::class)
class PersonalHandoffTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun silentHandoffOpensOnlyTheOriginalRunWithoutBackfillingResults() = runBlocking<Unit> {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        org.junit.Assume.assumeTrue(context.packageName.startsWith("dev.ai.elements.demo.recovery.start"))
        ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 30000
            val app = resetDemoApp(ProviderProfile(UUID.randomUUID().toString(), "本机回放", ProviderKind.OLLAMA,
                "http://127.0.0.1:${server.localPort}", "primary", useTools = true))
            app.leanAgent()
            app.settings.selectChatMode(true)
            app.settings.setExecutionMode(ExecutionMode.AUTO)
            val old = app.personalAutomation.policy.value
            app.personalAutomation.configure(DeliveryPreferences(emptySet()))
            val gate = CountDownLatch(1)
            val worker = async(Dispatchers.IO) {
                server.serveOllamaRequest(200) {
                    check(gate.await(30, TimeUnit.SECONDS))
                    """{"message":{"role":"assistant","content":"PRIVATE_TASK_RESULT"},"done":true}"""
                }
            }
            try {
                ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                    lateinit var vm: ChatViewModel
                    scenario.onActivity { vm = ViewModelProvider(it)[ChatViewModel::class.java] }
                    val owner = vm.conversationId.value
                    fun tasks() = app.tasks.tasks.value.filter { it.conversationId == owner }
                    try {
                        compose.submitTaskText("后台：整理这次行程")
                        scenario.hideKeyboard()
                        compose.waitUntil(12000) { tasks().size == 1 && !vm.chatState.value.isBusy }
                        val task = tasks().single()
                        val tag = "chat-task-center-${task.runId}"
                        check(!app.personalAutomation.permitsChat(task))
                        assertEquals(app.getString(R.string.handoff_center), vm.chatState.value.messages.last().text)
                        compose.waitUntilAtLeastOneExists(hasTestTag(tag), 10000)
                        app.personalAutomation.configure(DeliveryPreferences())
                        compose.waitForIdle()
                        compose.onNodeWithTag(tag).assertIsDisplayed()
                        compose.onNodeWithTag("chat-run-${task.runId}").assertDoesNotExist()
                        compose.onNodeWithTag(tag).performClick()
                        compose.waitUntil(10000) { vm.taskPanel.value?.runId == task.runId }
                        compose.onNodeWithTag("close-tasks").performClick()
                        gate.countDown()
                        worker.await()
                        compose.waitUntil(12000) { tasks().single().status == AgentTaskStatus.COMPLETED }
                        app.personalAutomation.alerts.reconcile()
                        val restored = PersonalAutomation(app)
                        restored.awaitReportHistory()
                        assertFalse(restored.permitsChat(task))
                        assertFalse(restored.reports.value.any { it.taskId == task.id })
                        scenario.onActivity { vm.newChat() }
                        compose.waitUntil(10000) { vm.conversationId.value != owner }
                        compose.onNodeWithTag(tag).assertDoesNotExist()
                        scenario.onActivity { vm.openCenterRun(owner, task.id, task.runId) }
                        assertNull(vm.taskPanel.value)
                        scenario.onActivity { vm.open(owner) }
                        compose.waitUntil(10000) { vm.conversationId.value == owner }
                        scenario.onActivity { vm.openCenterRun(owner, task.id, "stale") }
                        assertNull(vm.taskPanel.value)
                        compose.waitUntilAtLeastOneExists(hasTestTag(tag), 10000)
                        compose.onAllNodesWithTag(tag).assertCountEquals(1)
                        compose.onAllNodes(hasText(app.getString(R.string.handoff_center)) and
                            hasAnyAncestor(hasTestTag("conversation")), true).assertCountEquals(1)
                        compose.onNodeWithTag("chat-report-${task.runId}").assertDoesNotExist()
                        compose.onNodeWithText("PRIVATE_TASK_RESULT", substring = true, useUnmergedTree = true).assertDoesNotExist()
                        assertTrue(vm.chatState.value.messages.none { "PRIVATE_TASK_RESULT" in it.text })
                        compose.waitForIdle()
                        app.filesDir.resolve("audit-silent.png").outputStream().use {
                            check(compose.onRoot().captureToImage().asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
                        }
                        compose.onNodeWithTag(tag).performClick()
                        compose.waitUntilAtLeastOneExists(hasTestTag("run-detail-${task.runId}"), 10000)
                        compose.onNodeWithText("PRIVATE_TASK_RESULT", substring = true, useUnmergedTree = true).assertIsDisplayed()
                    } finally {
                        gate.countDown()
                        tasks().forEach {
                            if (it.isActive) app.tasks.cancel(it.id, it.runId)
                            app.personalAutomation.forget(it.id)
                        }
                        app.tasks.forgetConversation(owner)
                    }
                }
            } finally {
                gate.countDown()
                server.close()
                worker.cancel()
                app.restoreFixtureDelivery(old)
                app.settings.selectChatMode(false)
            }
        }
    }

    @Test fun regeneratingAnExplicitHandoffNeverDispatchesTheSameUserMessageTwice() = runBlocking<Unit> {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        org.junit.Assume.assumeTrue(context.packageName.startsWith("dev.ai.elements.demo.recovery.start"))
        ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 30000
            val app = resetDemoApp(ProviderProfile(UUID.randomUUID().toString(), "本机回放", ProviderKind.OLLAMA,
                "http://127.0.0.1:${server.localPort}", "primary", useTools = true))
            app.leanAgent()
            app.settings.selectChatMode(true)
            app.settings.setExecutionMode(ExecutionMode.AUTO)
            val gate = CountDownLatch(1)
            val prompt = "后台：整理这两笔费用"
            val answer = "已核对两笔费用。"
            val worker = async(Dispatchers.IO) {
                server.serveOllamaRequest(200) { request ->
                    check(prompt in request.toString())
                    check(gate.await(30, TimeUnit.SECONDS))
                    """{"message":{"role":"assistant","content":"$answer"},"done":true}"""
                }
            }
            try {
                ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                    lateinit var vm: ChatViewModel
                    scenario.onActivity { vm = ViewModelProvider(it)[ChatViewModel::class.java] }
                    val owner = vm.conversationId.value
                    fun rows() = app.tasks.tasks.value.filter { it.conversationId == owner }
                    try {
                        compose.submitTaskText(prompt)
                        scenario.hideKeyboard()
                        val ack = app.getString(R.string.handoff_accepted)
                        compose.waitUntil(15000) { vm.chatState.value.messages.lastOrNull()?.text == ack && !vm.chatState.value.isBusy }
                        val first = rows().single()
                        val original = vm.chatState.value.messages.first().id
                        fun regenerate() {
                            val previous = vm.chatState.value.messages.last().id
                            scenario.onActivity { vm.regenerate() }
                            compose.waitUntil(10000) {
                                val state = vm.chatState.value
                                !state.isBusy && state.messages.last().id != previous && state.messages.last().text == ack
                            }
                            assertEquals(original, vm.chatState.value.messages.first().id)
                            assertEquals(first.runId, rows().single().runId)
                            val index = dev.ai.elements.harness.runtime.taskReceiptIndex(owner, rows())
                            val linked = dev.ai.elements.demo.ui.acknowledgedHandoffs(vm.chatState.value.messages, index)
                            assertEquals(first.runId, linked.values.single().runId)
                        }
                        regenerate()
                        compose.onNode(hasText(ack) and hasAnyAncestor(hasTestTag("conversation")), true).assertIsDisplayed()
                        gate.countDown()
                        worker.await()
                        compose.waitUntil(15000) { app.personalAutomation.reports.value.any { it.runId == first.runId } }
                        regenerate()
                        assertEquals(1, rows().single().attempts.size)
                        assertEquals(1, app.personalAutomation.reports.value.count { it.runId == first.runId })
                        compose.waitUntilAtLeastOneExists(hasTestTag("chat-report-${first.runId}"), 10000)
                        compose.onAllNodesWithTag("chat-report-${first.runId}").assertCountEquals(1)
                        compose.onNodeWithText(answer, useUnmergedTree = true).assertIsDisplayed()
                        compose.waitForIdle()
                        app.filesDir.resolve("audit-regenerated.png").outputStream().use {
                            check(compose.onRoot().captureToImage().asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
                        }
                        compose.onNode(hasText(ack) and hasAnyAncestor(hasTestTag("conversation")), true).assertDoesNotExist()
                        val userMessage = hasText(prompt) and hasAnyAncestor(hasTestTag("conversation"))
                        compose.onAllNodes(userMessage, useUnmergedTree = true).assertCountEquals(1)
                        compose.onNode(userMessage, useUnmergedTree = true).assertIsDisplayed()
                    } finally {
                        gate.countDown()
                        rows().forEach {
                            if (it.isActive) app.tasks.cancel(it.id, it.runId)
                            app.personalAutomation.forget(it.id)
                        }
                        app.tasks.forgetConversation(owner)
                    }
                }
            } finally {
                gate.countDown()
                server.close()
                worker.cancel()
                app.settings.selectChatMode(false)
            }
        }
    }

    @Test fun modelRetryWithDifferentToolIdsKeepsOneWorkerAndOneReport() = runBlocking<Unit> {
        val appContext = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        org.junit.Assume.assumeTrue(appContext.packageName.startsWith("dev.ai.elements.demo.recovery.start"))
        ServerSocket(0, 6, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 30000
            val app = resetDemoApp(ProviderProfile(UUID.randomUUID().toString(), "本机回放", ProviderKind.OLLAMA,
                "http://127.0.0.1:${server.localPort}", "primary", useTools = true))
            app.leanAgent()
            app.settings.selectChatMode(true)
            app.settings.setExecutionMode(ExecutionMode.AUTO)
            val goal = "整理会议纪要"
            val ack = "我会先把行动项整理出来。"
            val answer = "请确认下周的会议时间。"
            val gate = CountDownLatch(1)
            fun text(value: String) = """{"message":{"role":"assistant","content":"$value"},"done":true}"""
            fun call(id: String) = """{"id":"$id","function":{"name":"delegate_task","arguments":{"agent_name":"assistant","task":"$goal"}}}"""
            fun delegate(vararg ids: String) =
                """{"message":{"role":"assistant","tool_calls":[${ids.joinToString(",") { call(it) }}]},"done":true}"""
            val replay = async(Dispatchers.IO) {
                server.ollamaReply(200, delegate("a", "b"))
                val workers = List(2) {
                    async(Dispatchers.IO) {
                        server.serveOllamaRequest(200) { request ->
                            if ("delegate_task" in request["tools"].toString()) {
                                check("Already accepted" in request.toString())
                                text(ack)
                            } else {
                                check(gate.await(20, TimeUnit.SECONDS))
                                text(answer)
                            }
                        }
                    }
                }.map { it.await() }
                assertEquals(1, workers.count { "delegate_task" !in it["tools"].toString() })
                server.ollamaReply(200, delegate("c"))
                server.serveOllamaRequest(200) { request ->
                    check("delegate_task" in request["tools"].toString() && "Already accepted" in request.toString())
                    text("已整理好，结果见上方。")
                }
            }
            try {
                ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                    lateinit var vm: ChatViewModel
                    scenario.onActivity { vm = ViewModelProvider(it)[ChatViewModel::class.java] }
                    val owner = vm.conversationId.value
                    fun rows() = app.tasks.tasks.value.filter { it.conversationId == owner }
                    try {
                        compose.submitTaskText(goal)
                        scenario.hideKeyboard()
                        compose.waitUntil(15000) { vm.chatState.value.messages.lastOrNull()?.text == ack && !vm.chatState.value.isBusy }
                        val worker = rows().single()
                        val calls = vm.chatState.value.messages.last().parts.filterIsInstance<dev.ai.elements.core.model.ToolPart>()
                        assertEquals(2, calls.size)
                        assertTrue(calls.all { worker.runId in it.output.orEmpty() })
                        vm.chatState.value.messages.assertToolTrace()
                        gate.countDown()
                        compose.waitUntil(15000) { app.personalAutomation.reports.value.any { it.runId == worker.runId } }
                        scenario.onActivity { vm.regenerate() }
                        compose.waitUntil(15000) { vm.chatState.value.messages.lastOrNull()?.text == "已整理好，结果见上方。" && !vm.chatState.value.isBusy }
                        replay.await()
                        vm.chatState.value.messages.assertToolTrace()
                        assertEquals(worker.runId, rows().single().runId)
                        assertEquals(1, rows().single().attempts.size)
                        assertEquals(1, app.personalAutomation.reports.value.count { it.taskId == worker.id })
                        compose.waitUntilAtLeastOneExists(hasTestTag("chat-report-${worker.runId}"), 10000)
                        compose.onAllNodesWithTag("chat-report-${worker.runId}").assertCountEquals(1)
                        compose.onNodeWithText(answer, useUnmergedTree = true).assertIsDisplayed()
                    } finally {
                        gate.countDown()
                        rows().forEach {
                            if (it.isActive) app.tasks.cancel(it.id, it.runId)
                            app.personalAutomation.forget(it.id)
                        }
                        app.tasks.forgetConversation(owner)
                    }
                }
            } finally {
                gate.countDown()
                server.close()
                replay.cancel()
                app.settings.selectChatMode(false)
            }
        }
    }

    @Test fun directAnswerThenAcknowledgementBeforeWorkerDelivery() = runBlocking<Unit> {
        ServerSocket(0, 8, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 45000
            val app = resetDemoApp(ProviderProfile(UUID.randomUUID().toString(), "本机回放", ProviderKind.OLLAMA,
                "http://127.0.0.1:${server.localPort}", "primary", useTools = true))
            app.leanAgent()
            app.settings.selectChatMode(true)
            val old = app.personalAutomation.policy.value
            app.personalAutomation.configure(DeliveryPreferences())
            val gate = CountDownLatch(1)
            val hello = "你可以做什么啊"
            val reply = "我可以帮你比较方案、整理资料，也可以把耗时的工作放到后台。"
            val goal = "把 12 元车费和 8 元餐费按类别整理一下"
            val ack = "我来按类别整理这两笔支出，再算出总额。"
            val result = "交通 12 元，餐饮 8 元，合计 20 元。"
            fun answer(text: String) = """{"message":{"role":"assistant","content":"$text"},"done":true}"""
            val delegate = """{"message":{"role":"assistant","tool_calls":[{"id":"one","function":{"name":"delegate_task","arguments":{"agent_name":"assistant","task":"$goal"}}}]},"done":true}"""
            val fake = async(Dispatchers.IO) {
                val first = server.ollamaReply(200, answer(reply))
                val second = server.ollamaReply(200, delegate)
                val last = List(2) {
                    async(Dispatchers.IO) {
                        server.serveOllamaRequest(200) { request ->
                            if ("delegate_task" in request["tools"].toString()) answer(ack)
                            else {
                                check(gate.await(30, TimeUnit.SECONDS))
                                answer(result)
                            }
                        }
                    }
                }.map { it.await() }
                assertTrue("Do not announce a handoff before a receipt" in first.toString())
                assertTrue("check a calculation" in first.toString())
                assertTrue("report back in this chat" in first.toString())
                assertFalse("publish a file" in first.toString())
                assertTrue(goal in second.toString())
                val receipt = last.single { "delegate_task" in it["tools"].toString() }.toString()
                assertTrue("RUNNING" in receipt || "QUEUED" in receipt)
                assertFalse(result in receipt)
            }
            try {
                ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                    lateinit var vm: ChatViewModel
                    scenario.onActivity { vm = ViewModelProvider(it)[ChatViewModel::class.java] }
                    val owner = vm.conversationId.value
                    fun tasks() = app.tasks.tasks.value.filter { it.conversationId == owner }
                    fun tap(tag: String) {
                        compose.waitUntilAtLeastOneExists(hasTestTag(tag), 12000)
                        compose.onNodeWithTag(tag).performClick()
                    }
                    fun shot(name: String) {
                        if (!app.packageName.startsWith("dev.ai.elements.demo.recovery.start")) return
                        compose.waitForIdle()
                        Thread.sleep(350)
                        app.filesDir.resolve("audit-$name.png").outputStream().use {
                            check(compose.onRoot().captureToImage().asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
                        }
                    }
                    try {
                        tap("chat-mode")
                        tap("personal-auto")
                        assertEquals(ExecutionMode.AUTO, app.settings.executionMode.value)
                        compose.submitTaskText(hello)
                        scenario.hideKeyboard()
                        compose.waitUntil(15000) { vm.chatState.value.messages.lastOrNull()?.text == reply && !vm.chatState.value.isBusy }
                        assertTrue(tasks().isEmpty())
                        compose.onNode(hasText(hello) and hasAnyAncestor(hasTestTag("conversation")), true).assertIsDisplayed()
                        compose.onNode(hasText(reply) and hasAnyAncestor(hasTestTag("conversation")), true).assertIsDisplayed()
                        shot("hello")
                        compose.submitTaskText(goal)
                        scenario.hideKeyboard()
                        compose.waitUntil(15000) { vm.chatState.value.messages.lastOrNull()?.text == ack && !vm.chatState.value.isBusy }
                        val task = tasks().single()
                        assertTrue(task.isActive)
                        val receiptIndex = dev.ai.elements.harness.runtime.taskReceiptIndex(owner, tasks())
                        val linked = dev.ai.elements.demo.ui.acknowledgedHandoffs(vm.chatState.value.messages, receiptIndex)
                        assertEquals(task.runId, linked.values.single().runId)
                        assertFalse(task.inlinePending)
                        assertTrue(app.runtime.waitingConversations.value.none { it == owner })
                        compose.onNode(hasText(ack) and hasAnyAncestor(hasTestTag("conversation")), true).assertIsDisplayed()
                        compose.onNodeWithText(task.id, substring = true, useUnmergedTree = true).assertDoesNotExist()
                        shot("handoff")
                        gate.countDown()
                        compose.waitUntil(15000) { app.personalAutomation.reports.value.any { it.runId == task.runId } }
                        assertEquals(AgentTaskStatus.COMPLETED, tasks().single().status)
                        tasks().single().messages.assertToolTrace()
                        vm.chatState.value.messages.assertToolTrace()
                        assertEquals(1, app.personalAutomation.reports.value.count { it.runId == task.runId })
                        compose.waitUntilAtLeastOneExists(hasTestTag("chat-report-${task.runId}"), 10000)
                        compose.onNode(hasText(result) and hasAnyAncestor(hasTestTag("conversation")), true).assertIsDisplayed()
                        shot("delivery")
                        compose.waitUntil(10000) { vm.conversations.value.any { it.id == owner && it.messages.lastOrNull()?.text == ack } }
                        scenario.onActivity { vm.newChat() }
                        compose.waitUntil(5000) { vm.conversationId.value != owner }
                        scenario.onActivity { vm.open(owner) }
                        compose.waitUntil(5000) { vm.conversationId.value == owner }
                        assertEquals(linked, dev.ai.elements.demo.ui.acknowledgedHandoffs(vm.chatState.value.messages,
                            dev.ai.elements.harness.runtime.taskReceiptIndex(owner, tasks())))
                        compose.onNodeWithText(task.id, substring = true, useUnmergedTree = true).assertDoesNotExist()
                        compose.onNode(hasText(result) and hasAnyAncestor(hasTestTag("conversation")), true)
                            .assertIsDisplayed()
                        assertEquals(1, app.personalAutomation.reports.value.count { it.runId == task.runId })
                        shot("handoff-reopened")
                        fake.await()
                    } catch (failure: Throwable) {
                        runCatching { shot("desk-failure") }
                        throw failure
                    } finally {
                        gate.countDown()
                        tasks().forEach {
                            if (it.isActive) app.tasks.cancel(it.id, it.runId)
                            app.personalAutomation.forget(it.id)
                        }
                        app.tasks.forgetConversation(owner)
                    }
                }
            } finally {
                gate.countDown()
                fake.cancel()
                server.close()
                app.personalAutomation.configure(old)
                app.settings.selectChatMode(false)
            }
        }
    }
}
