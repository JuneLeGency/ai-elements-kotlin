package dev.ai.elements.demo

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.demo.data.TaskSpendSettings
import java.net.InetAddress
import java.net.ServerSocket
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class ProactiveBriefTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun aNewBudgetedChatAssignmentWakesOnceWithoutASecondUserTurn() = runBlocking<Unit> {
        ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 40000
            val profile = ProviderProfile(UUID.randomUUID().toString(), "Local", ProviderKind.OLLAMA,
                "http://127.0.0.1:${server.localPort}", "primary", systemPrompt = "private instructions")
            val app = resetDemoApp(profile)
            app.leanAgent()
            val old = app.personalAutomation.policy.value
            val owner = app.runtime.routeOwner(profile)
            val spend = TaskSpendSettings(owner, "1", "1", "0.001", "0.01", "0.1", revision = "one")
            assertTrue(app.agents.saveSpending(profile.id, null, spend))
            val automation = app.personalAutomation
            automation.configure(DeliveryPreferences())
            val before = app.runtime.chatTaskAgent()
            automation.configure(DeliveryPreferences(briefOwner = owner, briefConsent = "test"))
            assertFalse("/wake:" in before)
            assertTrue("/wake:" in app.runtime.chatTaskAgent())
            val requests = async(Dispatchers.IO) {
                listOf("private result", "One task completed").map { text ->
                    server.ollamaReply(200, """{"message":{"role":"assistant","content":"$text"},"done":true,"prompt_eval_count":2,"eval_count":1}""")
                }
            }
            try {
                ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                    lateinit var vm: ChatViewModel
                    scenario.onActivity { vm = ViewModelProvider(it)[ChatViewModel::class.java] }
                    val chat = vm.conversationId.value
                    val id = app.tasks.submit(chat, app.runtime.chatTaskAgent(), "private goal")
                    val task = app.tasks.tasks.value.single { it.id == id }
                    try {
                        val end = withTimeout(15000) { requireNotNull(app.tasks.await(id, task.runId)) }
                        assertEquals(AgentTaskStatus.COMPLETED, end.status)
                        compose.waitUntilAtLeastOneExists(hasTestTag("brief-${task.runId}"), 45000)
                        compose.onNodeWithTag("brief-${task.runId}").assertTextContains("One task completed")
                        val data = requests.await().last().toString()
                        assertTrue("COMPLETED" in data)
                        assertFalse("private" in data || "tools" in data || task.runId in data)
                        automation.generateBriefs()
                        assertEquals(2, app.runtime.spendEntries(end).size)
                        assertTrue(vm.chatState.value.messages.isEmpty())
                        automation.configure(DeliveryPreferences())
                        assertTrue(automation.briefs.value.isEmpty())
                        assertFalse(app.runtime.mayWake(end))
                    } finally {
                        app.tasks.forgetConversation(chat) { app.runtime.clearTaskData(listOf(it)) }
                        automation.forget(id)
                    }
                }
            } finally {
                automation.configure(old)
                app.agents.saveSpending(profile.id, spend, null)
                app.providers.remove(profile.id)
                server.close()
            }
        }
    }
}
