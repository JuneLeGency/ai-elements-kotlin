package dev.ai.elements.demo

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.assertIsDisplayed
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
