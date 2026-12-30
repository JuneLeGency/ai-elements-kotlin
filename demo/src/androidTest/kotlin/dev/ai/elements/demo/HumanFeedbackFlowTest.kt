package dev.ai.elements.demo

import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.TextPart
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotSelected
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.ToolApprover
import dev.ai.elements.core.chat.ToolDecision
import dev.ai.elements.harness.runHeadless
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.core.model.DataPart
import dev.ai.elements.demo.data.ExecutionMode
import java.net.InetAddress
import java.net.ServerSocket
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class HumanFeedbackFlowTest {
    @get:Rule val compose = createEmptyComposeRule()

    private fun tap(tag: String) {
        compose.waitUntilAtLeastOneExists(hasTestTag(tag), 15000)
        compose.onNodeWithTag(tag).performClick()
    }

    /** Requires an isolated, notification-enabled fixture. No real clipboard action is allowed. */
    @Test fun lateNotificationCannotOpenTheNextApprovalInTheSameRun() = withApprovals(false) { app, manager, scenario, vm, owner, calls ->
        fun task() = app.tasks.tasks.value.singleOrNull { it.conversationId == owner }
        fun notice() = manager.activeNotifications.singleOrNull {
            it.tag == task()?.id && it.id == 0
        }?.notification?.contentIntent
        compose.submitTaskText("Ask before copying each draft")
        scenario.hideKeyboard()
        compose.waitUntil(15_000) { task()?.approvalId == "first" && notice() != null }
        val first = requireNotNull(task())
        val old = requireNotNull(notice())
        tap("respond-run-${first.runId}")
        tap("deny")
        compose.waitUntil(15_000) { task()?.approvalId == "second" && notice() != null }
        val second = requireNotNull(task())
        assertEquals(first.runId, second.runId)
        compose.waitUntil(10_000) { notice()?.let { it != old } == true }
        val fresh = requireNotNull(notice())
        assertFalse(app.taskNotificationIntent(first).filterEquals(app.taskNotificationIntent(second)))
        old.send()
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        compose.waitForIdle()
        assertNull(vm.taskPanel.value)
        assertEquals("second", task()?.approvalId)
        fresh.send()
        compose.waitUntil(10_000) { vm.taskPanel.value?.attentionAction == second.attentionAction() }
        tap("close-tasks")
        tap("respond-run-${second.runId}")
        tap("deny")
        compose.waitUntil(15_000) { task()?.status == AgentTaskStatus.COMPLETED }
        val done = requireNotNull(task())
        done.messages.assertToolTrace(listOf(dev.ai.elements.core.model.ToolState.OUTPUT_DENIED,
            dev.ai.elements.core.model.ToolState.OUTPUT_DENIED))
        assertEquals(listOf("DENIED", "DENIED"), done.attempts.single().decisions.map { it.outcome })
        assertTrue(calls.await().drop(1).all { "denied" in it.lowercase() })
    }

    @Test fun parallelTasksWithTheSameCallIdKeepDistinctCardsAndAlerts() = withApprovals(true) { app, manager, scenario, vm, owner, calls ->
        fun rows() = app.tasks.tasks.value.filter { it.conversationId == owner }
        fun notice(id: String) = manager.activeNotifications.singleOrNull {
            it.tag == id && it.id == 0
        }?.notification?.contentIntent
        fun submit(draft: String): String {
            val goal = "Copy $draft to the clipboard"
            compose.submitTaskText(goal)
            scenario.hideKeyboard()
            compose.waitUntil(15_000) {
                rows().any { it.goal == goal && it.approvalId == "shared" && notice(it.id) != null }
            }
            return rows().single { it.goal == goal }.id
        }
        fun visible(draft: String) {
            compose.waitUntilAtLeastOneExists(androidx.compose.ui.test.hasText("\"$draft\""), 10_000)
        }
        val north = submit("north")
        val south = submit("south")
        val first = requireNotNull(notice(north))
        val second = requireNotNull(notice(south))
        assertNotEquals(first, second)
        fun card(id: String) = compose.onNodeWithTag("chat-run-${rows().single { it.id == id }.runId}", true)
        visible("north")
        card(north).assertIsSelected()
        card(south).assertIsNotSelected()
        tap("parent-next")
        visible("south")
        tap("parent-locate")
        compose.mainClock.advanceTimeBy(400)
        card(south).assertIsSelected().assertIsDisplayed()
        card(north).assertIsNotSelected()
        app.filesDir.resolve("parallel-approval.png").outputStream().use {
            check(compose.onRoot().captureToImage().asAndroidBitmap()
                .compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
        }
        first.send()
        compose.waitUntil(10_000) { vm.taskPanel.value?.taskId == north }
        tap("close-tasks")
        visible("south")
        tap("deny")
        compose.waitUntil(15_000) {
            rows().single { it.id == south }.status == AgentTaskStatus.COMPLETED
        }
        assertEquals("shared", rows().single { it.id == north }.approvalId)
        visible("north")
        tap("deny")
        compose.waitUntil(15_000) { rows().all { it.status == AgentTaskStatus.COMPLETED } }
        assertEquals(2, rows().size)
        for (row in rows()) {
            row.messages.assertToolTrace(listOf(dev.ai.elements.core.model.ToolState.OUTPUT_DENIED))
            assertEquals("DENIED", row.attempts.single().decisions.single().outcome)
        }
        val requests = calls.await()
        assertTrue("south" in requests[2] && "north" !in requests[2])
        assertTrue("north" in requests[3] && "south" !in requests[3])
    }

    @Test fun locatingParallelApprovalsAcrossLongHistoryKeepsTheOriginalPrompt() =
        withApprovals(true) { app, _, scenario, vm, owner, calls ->
            fun rows() = app.tasks.tasks.value.filter { it.conversationId == owner }
            fun submit(draft: String): String {
                val prompt = "Copy $draft to the clipboard"
                compose.submitTaskText(prompt)
                scenario.hideKeyboard()
                compose.waitUntil(15_000) { rows().any { it.goal == prompt && it.needsAttention } }
                return rows().single { it.goal == prompt }.runId
            }
            val first = submit("north")
            // A deterministic local history between two real, concurrent tool requests.
            scenario.onActivity {
                val now = System.currentTimeMillis()
                vm.controller.load((1..40).map { i ->
                    Message("history-$i", if (i % 2 == 0) Role.ASSISTANT else Role.USER,
                        listOf(TextPart("part-$i", "History $i")), createdAt = now)
                })
            }
            compose.waitUntilAtLeastOneExists(androidx.compose.ui.test.hasText("History 40"), 10_000)
            val second = submit("south")
            fun card(run: String) = compose.onNodeWithTag("chat-run-$run", true)
            compose.waitUntilAtLeastOneExists(hasTestTag("parent-locate"), 10_000)
            card(first).assertIsNotDisplayed()
            tap("parent-locate")
            compose.waitForIdle()
            card(first).assertIsSelected().assertIsDisplayed()
            compose.onNode(hasText("Copy north to the clipboard") and hasAnyAncestor(hasTestTag("conversation")),
                useUnmergedTree = true).assertIsDisplayed()
            compose.onNodeWithText("\"north\"").assertIsDisplayed()
            card(second).assertIsNotDisplayed()
            compose.mainClock.advanceTimeBy(400)
            app.filesDir.resolve("long-approval.png").outputStream().use {
                check(compose.onRoot().captureToImage().asAndroidBitmap()
                    .compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
            }
            tap("parent-next")
            compose.waitForIdle()
            card(second).assertIsSelected().assertIsDisplayed()
            compose.onNodeWithText("\"south\"").assertIsDisplayed()
            card(first).assertIsNotDisplayed()
            tap("deny")
            compose.waitUntil(15_000) { rows().single { it.runId == second }.status == AgentTaskStatus.COMPLETED }
            assertTrue(rows().single { it.runId == first }.needsAttention)
            tap("deny")
            compose.waitUntil(15_000) { rows().all { it.status == AgentTaskStatus.COMPLETED } }
            rows().forEach { it.messages.assertToolTrace(listOf(dev.ai.elements.core.model.ToolState.OUTPUT_DENIED)) }
            assertEquals(4, calls.await().size)
        }

    private fun withApprovals(
        parallel: Boolean,
        exercise: suspend (DemoApplication, android.app.NotificationManager, ActivityScenario<MainActivity>,
            ChatViewModel, String, kotlinx.coroutines.Deferred<List<String>>) -> Unit,
    ) = runBlocking<Unit> {
        val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<DemoApplication>()
        org.junit.Assume.assumeTrue(app.packageName.startsWith("dev.ai.elements.demo.recovery.start"))
        val manager = app.getSystemService(android.app.NotificationManager::class.java)
        check(manager.areNotificationsEnabled())
        ServerSocket(0, 8, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 45_000
            val profile = ProviderProfile(UUID.randomUUID().toString(), "Fixture", ProviderKind.OLLAMA,
                "http://127.0.0.1:${server.localPort}", "primary")
            resetDemoApp(profile)
            app.leanAgent()
            app.settings.setExecutionMode(ExecutionMode.BACKGROUND)
            val calls = async(Dispatchers.IO) {
                val drafts = if (parallel) listOf("north", "south") else listOf("first", "second")
                val writes = drafts.map { draft ->
                    val id = if (parallel) "shared" else draft
                    """{"message":{"role":"assistant","tool_calls":[{"id":"$id","function":{"name":"copy_to_clipboard","arguments":{"text":"$draft"}}}]},"done":true}"""
                }
                val answer = """{"message":{"role":"assistant","content":"Declined."},"done":true}"""
                (writes + List(if (parallel) 2 else 1) { answer }).map { server.ollamaReply(200, it).toString() }
            }
            try {
                ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                    lateinit var vm: ChatViewModel
                    scenario.onActivity { vm = ViewModelProvider(it)[ChatViewModel::class.java] }
                    val owner = vm.conversationId.value
                    try {
                        exercise(app, manager, scenario, vm, owner, calls)
                    } finally {
                        val created = app.tasks.tasks.value.filter { it.conversationId == owner }
                        created.filter { it.isActive }.forEach { app.tasks.cancel(it.id, it.runId) }
                        app.tasks.forgetConversation(owner) { app.runtime.clearTaskData(listOf(it)) }
                        created.forEach { app.personalAutomation.forget(it.id) }
                    }
                }
            } finally {
                app.settings.setExecutionMode(ExecutionMode.INLINE)
                app.providers.remove(profile.id)
                server.close()
            }
        }
    }

    @Test fun manualTaskReportsBackToTheSameChatWithoutSendingHumanDataOrStartingExtraInference() = runBlocking<Unit> {
        ServerSocket(0, 8, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 30000
            val profile = ProviderProfile(UUID.randomUUID().toString(), "Fixture", ProviderKind.OLLAMA,
                "http://127.0.0.1:${server.localPort}", "primary")
            val app = resetDemoApp(profile)
            app.leanAgent()
            val old = app.personalAutomation.policy.value
            app.personalAutomation.configure(DeliveryPreferences())
            app.settings.setExecutionMode(ExecutionMode.BACKGROUND)
            val write = """{"message":{"role":"assistant","tool_calls":[{"id":"private-call","function":{"name":"copy_to_clipboard","arguments":{"text":"private-value"}}}]},"done":true}"""
            val answer = """{"message":{"role":"assistant","content":"noted"},"done":true}"""
            val calls = async(Dispatchers.IO) {
                listOf(server.ollamaReply(200, write)) + List(4) { server.ollamaReply(200, answer) }
            }
            try {
                ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                    lateinit var vm: ChatViewModel
                    scenario.onActivity { vm = ViewModelProvider(it)[ChatViewModel::class.java] }
                    val owner = vm.conversationId.value
                    fun task() = app.tasks.tasks.value.singleOrNull { it.conversationId == owner }
                    fun ask(text: String) {
                        scenario.onActivity { assertTrue(vm.send(text)) }
                        compose.waitUntil(15000) { !vm.chatState.value.isBusy }
                    }
                    try {
                        compose.submitTaskText("private goal")
                        compose.waitUntil(15000) { task()?.status == AgentTaskStatus.WAITING_APPROVAL }
                        val pending = requireNotNull(task())
                        app.settings.setExecutionMode(ExecutionMode.INLINE)
                        ask("status one")
                        scenario.hideKeyboard()
                        tap("respond-run-${pending.runId}")
                        compose.waitUntilAtLeastOneExists(hasTestTag("deny"), 15000)
                        assertNull(vm.taskPanel.value)
                        compose.onNodeWithTag("deny", useUnmergedTree = true).performScrollTo().assertIsDisplayed().performClick()
                        compose.waitUntil(15000) { task()?.approvalId == null }
                        compose.waitUntil(15000) { app.personalAutomation.reports.value.any { it.runId == pending.runId } }
                        assertNull(vm.taskPanel.value)
                        requireNotNull(task()).messages.assertToolTrace(listOf(dev.ai.elements.core.model.ToolState.OUTPUT_DENIED))
                        compose.waitUntil(15000) {
                            compose.onAllNodesWithTag("timeline-issues-${pending.runId}", true).fetchSemanticsNodes().size == 1
                        }
                        compose.onNodeWithTag("timeline-issues-${pending.runId}", true).assertIsDisplayed()
                        ask("status two")
                        app.providers.setApiKey(profile.id, "")
                        ask("status three")
                        val sent = calls.await().map { it.toString() }
                        assertTrue("private goal" in sent[0])
                        assertTrue("WAITING_APPROVAL" in sent[1] && pending.runId in sent[1])
                        assertTrue("denied" in sent[2].lowercase())
                        assertTrue("DENIED" in sent[3] && "WAITING_APPROVAL" !in sent[3])
                        assertFalse(pending.runId in sent[4])
                        assertTrue(listOf(1, 3, 4).none { "private" in sent[it] })
                        assertTrue(vm.chatState.value.messages.flatMap { it.parts }.filterIsInstance<DataPart>()
                            .none { it.name == DataPart.MODEL_CONTEXT })
                        assertEquals(1, task()!!.attempts.size)
                    } finally {
                        task()?.let {
                            if (it.isActive) app.tasks.cancel(it.id, it.runId)
                            app.tasks.forgetConversation(owner) { entry -> app.runtime.clearTaskData(listOf(entry)) }
                            app.personalAutomation.forget(it.id)
                        }
                    }
                }
            } finally {
                app.personalAutomation.configure(old)
                app.settings.setExecutionMode(ExecutionMode.INLINE)
                app.providers.remove(profile.id)
                server.close()
            }
        }
    }

    @Test fun automaticDelegationYieldsOnApprovalAndReturnsTheDecisionToTheFrontDesk() = runBlocking<Unit> {
        ServerSocket(0, 8, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 15000
            val profile = ProviderProfile(UUID.randomUUID().toString(), "Fixture", ProviderKind.OLLAMA,
                "http://127.0.0.1:${server.localPort}", "primary")
            val app = resetDemoApp(profile)
            app.leanAgent()
            val owner = UUID.randomUUID().toString()
            val old = app.personalAutomation.policy.value
            app.personalAutomation.configure(DeliveryPreferences())
            val delegate = """{"message":{"tool_calls":[{"id":"delegate","function":{"name":"delegate_task","arguments":{"agent_name":"assistant","task":"copy"}}}]},"done":true}"""
            val write = """{"message":{"tool_calls":[{"id":"hidden-call","function":{"name":"copy_to_clipboard","arguments":{"text":"hidden-text"}}}]},"done":true}"""
            val reply = """{"message":{"role":"assistant","content":"noted"},"done":true}"""
            val calls = async(Dispatchers.IO) {
                (listOf(delegate, write) + List(4) { reply }).map { server.ollamaReply(200, it).toString() }
            }
            val desk = app.runtime.frontDesk(owner, ToolApprover { error("wrong approver") })
            try {
                withTimeout(15000) { runHeadless(desk, "start") }
                val pending = withTimeout(10000) {
                    app.tasks.tasks.first { tasks -> tasks.any { it.conversationId == owner && it.needsAttention } }
                        .single { it.conversationId == owner }
                }
                assertTrue(app.tasks.decide(pending.id, pending.runId, "hidden-call", ToolDecision(false, "hidden-reason")))
                withTimeout(15000) { app.personalAutomation.reports.first { list -> list.any { it.runId == pending.runId } } }
                runHeadless(desk, "status")
                app.personalAutomation.configure(DeliveryPreferences(channels = emptySet()))
                runHeadless(desk, "status again")
                val sent = calls.await()
                assertTrue("WAITING_APPROVAL" in sent[2] && pending.runId in sent[2])
                assertTrue("hidden-reason" in sent[3])
                assertTrue("DENIED" in sent[4] && pending.runId in sent[4])
                assertTrue("hidden-" !in sent[2] && "hidden-" !in sent[4])
                assertFalse(pending.runId in sent[5])
            } finally {
                app.personalAutomation.configure(old)
                for (task in app.tasks.tasks.value.filter { it.conversationId == owner }) {
                    if (task.isActive) app.tasks.cancel(task.id, task.runId)
                    app.personalAutomation.forget(task.id)
                }
                app.tasks.forgetConversation(owner) { app.runtime.clearTaskData(listOf(it)) }
                app.providers.remove(profile.id)
                server.close()
            }
        }
    }
}
