package dev.ai.elements.demo

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.ai.elements.core.auth.OAuthTokens
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.ToolDecision
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.core.config.ProviderStore
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.model.ToolState
import dev.ai.elements.demo.data.AgentsStore
import dev.ai.elements.demo.ui.SettingsPage
import dev.ai.elements.harness.ConversationSearch
import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.harness.runtime.FileTaskStore
import dev.ai.elements.harness.runtime.TaskRuntime
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class ConversationSearchFlowTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val mock = ProviderProfile.Presets.first { it.kind == ProviderKind.MOCK }
    private val query = """search_conversation_history {"query":"iris"}"""

    @Test fun foregroundRecallNeedsTheOriginalThreadProfileAndCredential() {
        val app = resetDemoApp(mock)
        app.leanAgent()
        assertFalse(app.agents.settings.value.historySearch)
        val oldAgent = app.runtime.taskAgent
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var vm: ChatViewModel
            scenario.onActivity { vm = ViewModelProvider(it)[ChatViewModel::class.java] }
            compose.onNodeWithTag("capabilities-button").performClick()
            compose.onNodeWithTag("capabilities-manage").performClick()
            val page = "settings-${SettingsPage.DEVICE}"
            compose.onNodeWithTag("settings-list").performScrollToNode(hasTestTag(page))
            compose.onNodeWithTag(page).performClick()
            compose.onNodeWithTag("settings-page").performScrollToNode(hasTestTag("cap-history-search"))
            compose.onNodeWithTag("cap-history-search").performClick()
            compose.waitUntil(10_000) { app.agents.settings.value.historySearch }
            assertTrue(AgentsStore(app).settings.value.historySearch)
            assertEquals(oldAgent, app.runtime.taskAgent)
            val thread = vm.conversationId.value
            scenario.onActivity { assertTrue(vm.send("iris document 451")) }
            compose.waitUntil(40_000) { !vm.chatState.value.isBusy && vm.conversations.value.any {
                it.id == thread && it.historyOwners.isNotEmpty()
            } }
            fun search(beforeDecision: () -> Unit = {}): ToolPart {
                scenario.onActivity { assertTrue(vm.send(query)) }
                fun tool() = vm.chatState.value.messages.lastOrNull()?.parts?.filterIsInstance<ToolPart>()
                    ?.lastOrNull { it.name == ConversationSearch.TOOL_NAME }
                compose.waitUntil(40_000) { tool()?.state == ToolState.APPROVAL_REQUESTED }
                val id = requireNotNull(tool()).id
                beforeDecision()
                scenario.onActivity { vm.respondToApproval(id, true) }
                compose.waitUntil(40_000) { !vm.chatState.value.isBusy }
                return requireNotNull(tool())
            }
            scenario.onActivity { vm.newChat() }
            assertEquals("No matching conversation history.", search().output)
            scenario.onActivity { vm.open(thread) }
            assertTrue("iris document 451" in search().output.orEmpty())
            val other = mock.copy(id = "mock-second", name = "Second local profile", builtIn = false)
            app.providers.upsert(other)
            try {
                val switched = search { app.providers.select(other.id) }
                assertEquals(ToolState.OUTPUT_ERROR, switched.state)
                assertEquals("No matching conversation history.", search().output)
            } finally {
                app.providers.select(mock.id)
                app.providers.remove(other.id)
            }
            val original = app.providers.credentialRevision(mock.id)
            try {
                val stopped = search { app.providers.setApiKey(mock.id, java.util.UUID.randomUUID().toString()) }
                assertEquals(ToolState.OUTPUT_ERROR, stopped.state)
                assertNotEquals(original, app.providers.credentialRevision(mock.id))
                assertEquals(app.providers.credentialRevision(mock.id), ProviderStore(app).credentialRevision(mock.id))
                assertEquals("No matching conversation history.", search().output)
            } finally {
                app.providers.setApiKey(mock.id, "")
            }
        }
    }

    @Test fun signOutInvalidatesTheStoredGrantAndStaleEditorsCannotReenableIt() = runBlocking<Unit> {
        val app = resetDemoApp(mock)
        val store = app.providers
        val profile = "test-${java.util.UUID.randomUUID()}"
        val tokens = store.tokenStore(profile)
        try {
            tokens.save(OAuthTokens(java.util.UUID.randomUUID().toString()))
            val signedIn = store.credentialRevision(profile)
            assertTrue(signedIn.isNotEmpty())
            tokens.save(null)
            assertNotEquals(signedIn, ProviderStore(app).credentialRevision(profile))
            val initial = app.agents.settings.value
            assertTrue(app.agents.saveHistory(initial, tasks = true, enabled = true))
            assertTrue(app.agents.saveHistory(app.agents.settings.value, tasks = true, enabled = false))
            assertFalse(app.agents.saveHistory(initial, tasks = true, enabled = true))
            assertFalse(AgentsStore(app).settings.value.taskHistorySearch)
        } finally {
            store.remove(profile)
        }
    }

    @Test fun taskRecallIsBoundAtAssignmentAndRevocationWinsOverApproval() = runBlocking<Unit> {
        val app = resetDemoApp(mock)
        app.leanAgent()
        val runtime = app.runtime
        val old = runtime.taskAgent
        assertTrue(app.agents.saveHistory(app.agents.settings.value, tasks = true, enabled = true))
        val fresh = runtime.taskAgent
        assertNotEquals(old, fresh)
        val probe = AgentTask("id", "owner", "run", old, "goal", 0)
        fun eligible(key: String) = ConversationSearch.TOOL_NAME in runtime.taskPolicy(probe.copy(agent = key)).allowedTools.orEmpty()
        assertFalse(eligible(old))
        assertTrue(eligible(fresh))
        assertFalse(eligible("scheduled:$fresh"))
        assertFalse(app.agents.settings.value.historySearch)
        val store = FileTaskStore(app.cacheDir.resolve("history-${System.nanoTime()}.json"))
        val tasks = TaskRuntime(this, store, policy = runtime::taskPolicy, backend = runtime::taskBackend)
        val id = tasks.submit("owner", fresh, "iris document 451")
        val first = withTimeout(30_000) { requireNotNull(tasks.await(id, tasks.tasks.value.single().runId)) }
        assertEquals(AgentTaskStatus.COMPLETED, first.status)
        assertTrue(tasks.followUp(id, first.runId, query))
        val paused = withTimeout(30_000) { tasks.tasks.first { it.single().approvalId != null }.single() }
        assertTrue(app.agents.saveHistory(app.agents.settings.value, tasks = true, enabled = false))
        assertTrue(app.agents.saveHistory(app.agents.settings.value, tasks = true, enabled = true))
        assertNotEquals(fresh, runtime.taskAgent)
        assertTrue(tasks.decide(id, paused.runId, requireNotNull(paused.approvalId), ToolDecision(true)))
        val ended = withTimeout(15_000) { requireNotNull(tasks.await(id, paused.runId)) }
        assertEquals(AgentTaskStatus.FAILED, ended.status)
        assertEquals("TOOL_NOT_ALLOWED", ended.attempts.last().failure)
        assertTrue(ended.messages.last().parts.filterIsInstance<ToolPart>().none { it.output != null })
    }
}
