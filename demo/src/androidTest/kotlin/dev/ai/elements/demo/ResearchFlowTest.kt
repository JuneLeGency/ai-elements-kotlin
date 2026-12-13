package dev.ai.elements.demo

import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.ToolApprover
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.core.model.SourcePart
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.model.ToolState
import dev.ai.elements.demo.data.AgentsStore
import dev.ai.elements.demo.data.ResearchSettings
import dev.ai.elements.demo.ui.SettingsPage
import dev.ai.elements.harness.runHeadless
import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.harness.runtime.reportSources
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ResearchFlowTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val mock = ProviderProfile.Presets.first { it.kind == ProviderKind.MOCK }
    private val lookup = """search_knowledge {"query":"TaskRuntime"}"""

    private fun open(page: String) {
        compose.onNodeWithTag("capabilities-button").performClick()
        compose.onNodeWithTag("capabilities-manage").performClick()
        compose.onNodeWithTag("settings-list").performScrollToNode(hasTestTag("settings-$page"))
        compose.onNodeWithTag("settings-$page").performClick()
    }

    @Test fun historyWindowIsOptInAndDoesNotChangeGrants() {
        val app = resetDemoApp(mock)
        val original = app.agents.settings.value
        assertFalse(original.limitHistory)
        ActivityScenario.launch(MainActivity::class.java).use {
            open(SettingsPage.DEVICE)
            val tag = "cap-history-window"
            compose.onNodeWithTag("settings-page").performScrollToNode(hasTestTag(tag))
            compose.onNodeWithTag(tag).performClick()
            compose.waitUntil(10_000) { app.agents.settings.value.limitHistory }
            assertEquals(original.copy(limitHistory = true), AgentsStore(app).settings.value)
            compose.onNodeWithTag(tag).performClick()
            compose.waitUntil(10_000) { !app.agents.settings.value.limitHistory }
            assertEquals(original, AgentsStore(app).settings.value)
        }
    }

    @Test fun bothConnectionGroupsAndProviderSelectionSurviveLocalResearch() {
        val app = resetDemoApp(mock)
        val original = app.providers.profiles.value
        app.agents.update { it.copy(research = ResearchSettings(web = true, guides = true, tasks = true)) }
        ActivityScenario.launch(MainActivity::class.java).use {
            open(SettingsPage.PROVIDERS)
            val remote = listOf("agent-server", "agent-server-agui", "a2a-research", "acp-agent")
            val local = listOf("ollama", "cliproxy", "openai", "anthropic", "gemini", "openrouter")
            for (id in remote + local) {
                assertEquals(id in remote, original.single { it.id == id }.kind.serverSideAgent)
                val tag = "settings-provider-$id"
                compose.onNodeWithTag("settings-page").performScrollToNode(hasTestTag(tag))
                compose.onNodeWithTag(tag).assertExists()
            }
        }
        assertEquals(original, app.providers.profiles.value)
        assertEquals(mock.id, app.providers.selected.id)
    }

    @Test fun settingsSaveOneValidatedPolicyAndRejectAStaleEditor() {
        val app = resetDemoApp(mock)
        val old = app.agents.settings.value.research
        val oldKey = app.runtime.taskAgent
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            open(SettingsPage.DEVICE)
            compose.onNodeWithTag("settings-page").performScrollToNode(hasTestTag("cap-reading"))
            compose.onNodeWithTag("cap-reading").performClick()
            fun tap(tag: String) = compose.onNodeWithTag(tag).performScrollTo().performClick()
            tap("reading-guides")
            tap("reading-web")
            compose.onNodeWithTag("reading-hosts").performTextReplacement("https://example.org/path")
            compose.onNodeWithTag("reading-save").assertIsNotEnabled()
            assertEquals(old, app.agents.settings.value.research)
            compose.onNodeWithTag("reading-hosts").performTextReplacement("kotlinlang.org")
            scenario.hideKeyboard()
            tap("reading-tasks")
            compose.onNodeWithTag("reading-save").performClick()
            compose.waitUntil(10_000) { app.agents.settings.value.research.taskGrant != null }
        }
        val saved = AgentsStore(app).settings.value.research
        assertEquals(setOf("kotlinlang.org"), saved.hosts)
        assertTrue(saved.guides && saved.web && saved.tasks)
        assertFalse(runBlocking { app.agents.saveResearch(old, old.copy(web = true)) })
        val probe = AgentTask("id", "chat", "run", oldKey, lookup, 0)
        fun tools(key: String) = app.runtime.taskPolicy(probe.copy(agent = key)).allowedTools.orEmpty()
        assertFalse("search_knowledge" in tools(oldKey))
        assertTrue(tools(app.runtime.taskAgent).containsAll(setOf("search_knowledge", "web_fetch")))
        assertFalse("web_fetch" in tools("scheduled:${app.runtime.taskAgent}"))
        assertFalse("web_search" in tools(app.runtime.taskAgent))
        assertFalse(app.agents.settings.value.search.enabled)
    }

    @Test fun ordinaryAndDelegatedGuideSearchPreserveTheDeliveredSources() = runBlocking<Unit> {
        val app = resetDemoApp(mock)
        app.leanAgent()
        app.agents.update { it.copy(research = ResearchSettings(guides = true, tasks = true)) }
        val chat = runHeadless(app.runtime.backend(ToolApprover.AlwaysApprove), lookup)
        val links = chat.parts.filterIsInstance<SourcePart>().map { it.url }
        assertTrue(links.any { it.endsWith("/guides/personal-agent/") })
        assertTrue(links.all { it.startsWith("https://junelegency.github.io/ai-elements-kotlin/") })
        assertFalse(chat.text.contains("Mermaid [3]"))
        val owner = UUID.randomUUID().toString()
        val original = app.personalAutomation.policy.value
        app.personalAutomation.configure(DeliveryPreferences())
        val id = app.tasks.submit(owner, app.runtime.taskAgent, lookup)
        try {
            val run = app.tasks.tasks.value.single { it.id == id }.runId
            val completed = withTimeout(40_000) { requireNotNull(app.tasks.await(id, run)) }
            assertEquals(AgentTaskStatus.COMPLETED, completed.status)
            assertTrue(completed.reportSources().any { it.url.endsWith("/guides/personal-agent/") })
            val report = withTimeout(15_000) {
                app.personalAutomation.reports.first { all -> all.any { it.runId == run } }.single { it.runId == run }
            }
            assertEquals(completed.reportSources(), report.sources)
            assertEquals(report.sources.map { it.url }, report.sourceDetails.map { it.url })
            assertTrue(report.sourceDetails.none { it.cited })
            assertTrue(app.tasks.followUp(id, run, "What is 4 + 4?"))
            val second = app.tasks.tasks.value.single { it.id == id }.runId
            val later = withTimeout(40_000) { requireNotNull(app.tasks.await(id, second)) }
            assertEquals(report.sources, later.copy(runId = run).reportSources())
            assertFalse(later.reportSources().any { it.url.endsWith("/guides/personal-agent/") })
        } finally {
            app.tasks.forgetConversation(owner)
            app.personalAutomation.forget(id)
            app.personalAutomation.configure(original)
        }
    }

    @Test fun revokingWhileWaitingForPageApprovalStopsThePreparedTool() = runBlocking<Unit> {
        val app = resetDemoApp(mock)
        app.leanAgent()
        app.agents.update { it.copy(research = ResearchSettings(web = true, tasks = true)) }
        val key = app.runtime.taskAgent
        val reply = runHeadless(app.runtime.backend(ToolApprover {
            app.agents.update { it.copy(research = ResearchSettings()) }
            true
        }), """web_fetch {"url":"https://kotlinlang.org/docs/"}""")
        val tool = reply.parts.filterIsInstance<ToolPart>().single()
        assertEquals("web_fetch", tool.name)
        assertEquals(ToolState.OUTPUT_ERROR, tool.state)
        assertTrue(tool.errorText.orEmpty().contains("permission changed"))
        assertNotEquals(key, app.runtime.taskAgent)
    }
}
