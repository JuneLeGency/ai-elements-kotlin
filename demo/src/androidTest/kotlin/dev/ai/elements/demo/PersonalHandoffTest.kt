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
