package dev.ai.elements.demo

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.demo.data.AgentsStore
import dev.ai.elements.demo.ui.SettingsPage
import java.net.InetAddress
import java.net.ServerSocket
import java.util.UUID
import dev.ai.elements.demo.data.ExecutionMode
import dev.ai.elements.demo.data.SearchSettings
import dev.ai.elements.demo.data.TaskSpendSettings
import dev.ai.elements.harness.runtime.ToolSpendStatus
import dev.ai.elements.harness.runtime.UsageKind
import dev.ai.elements.harness.runtime.VendorCharge
import java.math.BigDecimal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class TaskSpendFlowTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun chatSearchIsMeteredOnlyAfterApprovalAndShowsTheOriginalRunFee() = runBlocking<Unit> {
        ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 45000
            val profile = ProviderProfile(UUID.randomUUID().toString(), "Local", ProviderKind.OLLAMA,
                "http://127.0.0.1:${server.localPort}", "primary")
            val app = resetDemoApp(profile)
            app.leanAgent()
            val runtime = app.runtime
            val settings = TaskSpendSettings(runtime.routeOwner(profile), "1", "2", "0.001", "0.02", "0.10",
                revision = "demo-test", toolPerCall = "0.015", toolTask = "0.02", toolAccount = "0.05")
            app.agents.update { it.copy(search = SearchSettings(enabled = true, tasks = true)) }
            assertTrue(app.agents.saveSpending(profile.id, null, settings))
            app.settings.setExecutionMode(ExecutionMode.BACKGROUND)
            val responses = async(Dispatchers.IO) {
                runCatching {
                    server.ollamaReply(200, """{"message":{"role":"assistant","tool_calls":[{"id":"lookup","function":{"name":"web_search","arguments":{"query":"Agent"}}}]},"done":true,"prompt_eval_count":10,"eval_count":5}""")
                    server.ollamaReply(200, """{"message":{"role":"assistant","content":"Research complete"},"done":true,"prompt_eval_count":20,"eval_count":10}""")
                }
            }
            try {
                ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                    lateinit var vm: ChatViewModel
                    scenario.onActivity { vm = ViewModelProvider(it)[ChatViewModel::class.java] }
                    val chat = vm.conversationId.value
                    fun current() = app.tasks.tasks.value.singleOrNull { it.conversationId == chat }
                    try {
                        compose.submitTaskText("Search for Agent")
                        compose.waitUntil(20000) { current()?.approvalId != null }
                        val pending = requireNotNull(current())
                        assertTrue(runtime.toolSpendEntries(pending).isEmpty())
                        scenario.hideKeyboard()
                        compose.onNodeWithTag("respond-run-${pending.runId}").performClick()
                        compose.waitUntil(15000) {
                            compose.onAllNodesWithTag("approve", useUnmergedTree = true).fetchSemanticsNodes().size == 1
                        }
                        assertNull(vm.taskPanel.value)
                        compose.onNodeWithTag("approve", useUnmergedTree = true).performScrollTo().performClick()
                        // The Compose clock must advance to dispatch the approval callback.
                        compose.waitUntil(25000) { current()?.isActive == false }
                        val end = requireNotNull(current())
                        assertEquals(pending.runId, end.runId)
                        assertEquals(AgentTaskStatus.COMPLETED, end.status)
                        assertTrue("web_search" in responses.await().getOrThrow().toString())
                        val fee = runtime.toolSpendEntries(end).single()
                        assertEquals(ToolSpendStatus.SETTLED, fee.status)
                        assertEquals("web_search", fee.toolName)
                        assertEquals(2, runtime.spendEntries(end).size)
                        val report = runtime.reconcileAccountUsage(profile, listOf(
                            VendorCharge("tool", fee.callId, UsageKind.TOOL, BigDecimal("0.015"))))
                        assertEquals(1, report.matchedCount)
                        assertEquals(0, report.estimatedTotalUsd.compareTo(BigDecimal("0.01506")))
                        scenario.onActivity { vm.openRun(chat, end.id, end.runId) }
                        val tag = "tool-spend-summary-${end.runId}"
                        compose.waitUntilAtLeastOneExists(hasTestTag(tag), 15000)
                        compose.onNodeWithTag(tag).assertTextContains("0.015", substring = true)
                    } finally {
                        current()?.let { if (it.isActive) app.tasks.cancel(it.id, it.runId) }
                        app.tasks.forgetConversation(chat) { runtime.clearTaskData(listOf(it)) }
                    }
                }
            } finally {
                server.close()
                app.settings.setExecutionMode(ExecutionMode.INLINE)
                app.agents.update { it.copy(search = SearchSettings(), spending = emptyMap()) }
                app.providers.remove(profile.id)
            }
        }
    }

    @Test fun configureSpendReadOriginalReceiptAndRejectStaleGrants() = runBlocking<Unit> {
        ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 25_000
            val profile = ProviderProfile(UUID.randomUUID().toString(), "Local", ProviderKind.OLLAMA,
                "http://127.0.0.1:${server.localPort}", "primary")
            val app = resetDemoApp(profile)
            app.leanAgent()
            val runtime = app.runtime
            val before = runtime.taskAgent
            val parent = UUID.randomUUID().toString()
            try {
                ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                    compose.onNodeWithTag("capabilities-button").performClick()
                    compose.onNodeWithTag("capabilities-manage").performClick()
                    val page = "settings-${SettingsPage.DEVICE}"
                    compose.onNodeWithTag("settings-list").performScrollToNode(hasTestTag(page))
                    compose.onNodeWithTag(page).performClick()
                    compose.onNodeWithTag("settings-page").performScrollToNode(hasTestTag("task-spend"))
                    compose.onNodeWithTag("task-spend").performClick()
                    compose.onNodeWithTag("spend-save").assertIsNotEnabled()
                    for ((tag, amount) in listOf("input" to "1.25", "output" to "3.50", "request" to "0.001",
                        "task" to "0.001", "account" to "0.01")) {
                        compose.onNodeWithTag("spend-$tag").performScrollTo().performTextReplacement(amount)
                        scenario.hideKeyboard()
                    }
                    compose.onNodeWithTag("spend-save").performClick()
                    compose.waitUntil(15_000) { runtime.taskAgent != before }
                }
                val saved = AgentsStore(app).settings.value.spending.getValue(profile.id)
                assertFalse(app.agents.saveSpending(profile.id, null, saved))
                val request = async(Dispatchers.IO) {
                    server.ollamaReply(200, """{"message":{"role":"assistant","content":"finished"},"done":true,"prompt_eval_count":2,"eval_count":1}""")
                }
                val id = app.tasks.submit(parent, runtime.taskAgent, "hello")
                fun current() = app.tasks.tasks.value.single { it.id == id }
                val first = withTimeout(25_000) { requireNotNull(app.tasks.await(id, current().runId)) }
                assertEquals(AgentTaskStatus.COMPLETED, first.status)
                request.await()
                assertTrue(app.tasks.followUp(id, first.runId, "another"))
                val second = withTimeout(10_000) { requireNotNull(app.tasks.await(id, current().runId)) }
                assertEquals("POLICY", second.attempts.last().failure)
                app.settings.setPersonalMode(true)
                ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                    scenario.onActivity { ViewModelProvider(it)[ChatViewModel::class.java].openRun(parent, id, first.runId) }
                    val tag = "spend-summary-${first.runId}"
                    compose.waitUntilAtLeastOneExists(hasTestTag(tag), 15_000)
                    compose.onNodeWithTag(tag).assertTextContains("0.000006", substring = true)
                }
                assertTrue(app.agents.saveSpending(profile.id, saved, saved.copy(task = "0.002")))
                assertTrue(runCatching { runtime.taskPolicy(first) }.isFailure)
                assertTrue(runtime.spendEntries(first).isNotEmpty())
                app.providers.setApiKey(profile.id, UUID.randomUUID().toString())
                assertTrue(runtime.spendEntries(first).isEmpty())
                assertTrue(runCatching { runtime.taskPolicy(first.copy(agent = runtime.taskAgent)) }.isFailure)
            } finally {
                app.tasks.forgetConversation(parent) { runtime.clearTaskData(listOf(it)) }
                app.agents.update { it.copy(spending = emptyMap()) }
                app.providers.remove(profile.id)
            }
        }
    }
}
