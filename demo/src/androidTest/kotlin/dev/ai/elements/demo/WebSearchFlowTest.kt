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
import dev.ai.elements.core.chat.ToolDecision
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.core.model.SourcePart
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.model.ToolState
import dev.ai.elements.demo.data.AgentsStore
import dev.ai.elements.demo.data.SearchService
import dev.ai.elements.demo.data.SearchSettings
import dev.ai.elements.demo.ui.SettingsPage
import dev.ai.elements.harness.runHeadless
import dev.ai.elements.harness.search.SearchMode
import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.harness.runtime.FileTaskStore
import dev.ai.elements.harness.runtime.TaskRuntime
import dev.ai.elements.harness.runtime.reportSourceDetails
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WebSearchFlowTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val mock = ProviderProfile.Presets.first { it.kind == ProviderKind.MOCK }
    private val query = """web_search {"query":"Agent"}"""
    private val sampleUrl = "https://junelegency.github.io/ai-elements-kotlin/guides/harness/"

    @Test fun configureOfflineThenSearchInChatAndInAnIndependentTask() {
        val app = resetDemoApp(mock)
        app.leanAgent()
        val oldKey = app.runtime.taskAgent
        assertFalse(app.agents.settings.value.search.enabled)
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.onNodeWithTag("capabilities-button").performClick()
            compose.onNodeWithTag("capabilities-manage").performClick()
            val page = "settings-${SettingsPage.DEVICE}"
            compose.onNodeWithTag("settings-list").performScrollToNode(hasTestTag(page))
            compose.onNodeWithTag(page).performClick()
            compose.onNodeWithTag("settings-page").performScrollToNode(hasTestTag("cap-search"))
            compose.onNodeWithTag("cap-search").performClick()
            fun toggle(tag: String) = compose.onNodeWithTag(tag).performScrollTo().performClick()
            toggle("search-enabled")
            toggle("search-test")
            compose.onNodeWithTag("search-status").assertExists()
            toggle("search-confirm")
            toggle("search-tasks")
            saveSearch()
            assertNotNull(AgentsStore(app).settings.value.search.taskGrant)
        }

        val runtime = app.runtime
        val probe = AgentTask("id", "chat", "run", oldKey, query, 0)
        assertFalse("web_search" in runtime.taskPolicy(probe).allowedTools.orEmpty())
        val key = runtime.taskAgent
        assertNotEquals(oldKey, key)
        val policy = runtime.taskPolicy(probe.copy(agent = key))
        assertTrue("web_search" in policy.allowedTools.orEmpty())
        assertFalse("web_search" in policy.readOnlyTools)
        assertFalse("web_search" in runtime.taskPolicy(probe.copy(agent = "scheduled:$key")).allowedTools.orEmpty())
        runBlocking {
            val chat = runHeadless(runtime.backend(ToolApprover.AlwaysApprove), query)
            assertTrue(chat.parts.filterIsInstance<SourcePart>().any { it.url == sampleUrl })
            val scheduled = runHeadless(app.scheduledBackend(ToolApprover.AlwaysApprove), query)
            assertFalse(scheduled.parts.filterIsInstance<ToolPart>().any { it.name == "web_search" })
            val store = FileTaskStore(app.cacheDir.resolve("search-${System.nanoTime()}.json"))
            val tasks = TaskRuntime(this, store, policy = runtime::taskPolicy, backend = runtime::taskBackend)
            val id = tasks.submit("owner", key, query)
            val run = tasks.tasks.value.single().runId
            val task = withTimeout(30_000) { requireNotNull(tasks.await(id, run)) }
            assertEquals(AgentTaskStatus.COMPLETED, task.status)
            assertEquals(1, task.attempts.single().toolCalls)
            assertTrue(store.load().single().reportSourceDetails().any { it.providerId == "offline" && !it.cited })
            assertTrue(store.load().single().messages.flatMap { it.parts }.filterIsInstance<SourcePart>().any { it.url == sampleUrl })
            app.agents.update { it.copy(search = it.search.copy(service = SearchService.TAVILY)) }
            assertTrue(tasks.followUp(id, run, query))
            val next = tasks.tasks.value.single().runId
            val refused = withTimeout(10_000) { requireNotNull(tasks.await(id, next)) }
            assertEquals(AgentTaskStatus.FAILED, refused.status)
            assertEquals(0, refused.attempts.last().toolCalls)
        }
    }

    @Test fun aPendingTaskApprovalCannotOutliveItsSearchGrant() = runBlocking<Unit> {
        val app = resetDemoApp(mock)
        app.leanAgent()
        app.agents.update { it.copy(search = SearchSettings(enabled = true, tasks = true)) }
        val runtime = app.runtime
        val search = app.agents.settings.value
        val researcher = TaskToolProfile.forWorker("researcher", search, false, search.search.taskGrant)
        assertTrue("web_search" in researcher.policy().allowedTools.orEmpty())
        assertTrue(runCatching { TaskToolProfile.forWorker("writer", search, false, search.search.taskGrant) }.isFailure)
        val store = FileTaskStore(app.cacheDir.resolve("approval-${System.nanoTime()}.json"))
        val tasks = TaskRuntime(this, store, policy = runtime::taskPolicy, backend = runtime::taskBackend)
        val id = tasks.submit("owner", runtime.taskAgent, query)
        val paused = withTimeout(30_000) { tasks.tasks.first { it.singleOrNull()?.approvalId != null }.single() }
        app.agents.update { it.copy(search = it.search.copy(tasks = false)) }
        assertTrue(tasks.decide(id, paused.runId, requireNotNull(paused.approvalId), ToolDecision(true)))
        val ended = withTimeout(10_000) { requireNotNull(tasks.await(id, paused.runId)) }
        assertEquals(AgentTaskStatus.FAILED, ended.status)
        assertEquals("TOOL_NOT_ALLOWED", ended.attempts.single().failure)
        assertFalse(ended.messages.flatMap { it.parts }.filterIsInstance<SourcePart>().any { it.url == sampleUrl })
    }

    @Test fun changingAuthorizationDuringApprovalBlocksThePreparedCall() = runBlocking<Unit> {
        val app = resetDemoApp(mock)
        app.leanAgent()
        app.agents.update { it.copy(search = SearchSettings(enabled = true, tasks = true)) }
        val key = app.runtime.taskAgent
        val answer = runHeadless(app.runtime.backend(ToolApprover {
            app.agents.update { it.copy(search = it.search.copy(enabled = false)) }
            app.agents.update { it.copy(search = it.search.copy(enabled = true)) }
            true
        }), query)
        assertNotEquals(key, app.runtime.taskAgent)
        assertEquals(ToolState.OUTPUT_ERROR, answer.parts.filterIsInstance<ToolPart>().single().state)
        assertFalse(answer.parts.filterIsInstance<SourcePart>().any { it.url == sampleUrl })
    }

    private fun saveSearch() {
        compose.onNodeWithTag("search-save").performClick()
        // Saving runs on Dispatchers.IO. Compose can be idle before the dialog actually closes.
        compose.waitUntil(15_000) {
            compose.onAllNodes(hasTestTag("search-save")).fetchSemanticsNodes().isEmpty()
        }
    }

    private fun choose(service: String) {
        compose.onNodeWithTag("search-service").performScrollTo().performClick()
        compose.onNodeWithTag("search-service-$service").performScrollTo().performClick()
    }

    @Test fun hostedSearchRequiresExplicitConsentAndCannotBeRetargeted() {
        val profile = ProviderProfile("live-shape", "Official", ProviderKind.OPENAI_RESPONSES, "https://api.openai.com/v1", "gpt-5.4")
        val app = resetDemoApp(profile)
        val initial = app.agents.settings.value.search
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.onNodeWithTag("capabilities-button").performClick()
            compose.onNodeWithTag("capabilities-manage").performClick()
            val page = "settings-${SettingsPage.DEVICE}"
            compose.onNodeWithTag("settings-list").performScrollToNode(hasTestTag(page))
            compose.onNodeWithTag(page).performClick()
            compose.onNodeWithTag("settings-page").performScrollToNode(hasTestTag("cap-search"))
            compose.onNodeWithTag("cap-search").performClick()
            fun click(tag: String) = compose.onNodeWithTag(tag).performScrollTo().performClick()
            click("search-enabled")
            click("search-mode")
            click("search-mode-NATIVE")
            compose.onNodeWithTag("search-save").assertIsNotEnabled()
            compose.onNodeWithTag("search-key").assertDoesNotExist()
            compose.onNodeWithTag("search-test").assertDoesNotExist()
            click("search-confirm")
            click("search-tasks")
            saveSearch()
            compose.waitUntil(10_000) { app.agents.settings.value.search.mode == SearchMode.NATIVE }
        }
        val saved = AgentsStore(app).settings.value.search
        assertFalse(saved.confirm)
        assertTrue(saved.tasks)
        assertFalse(runBlocking { app.agents.saveSearch(initial, initial.copy(enabled = true)) })
        val key = app.runtime.taskAgent
        val probe = AgentTask("id", "owner", "run", key, "search", 0)
        assertTrue("web_search" in app.runtime.taskPolicy(probe).allowedTools.orEmpty())
        app.agents.update { it.copy(koogRuntime = true) }
        assertTrue(runCatching { app.runtime.taskPolicy(probe) }.isFailure)
        assertFalse("web_search" in app.runtime.taskPolicy(probe.copy(agent = "scheduled:$key")).allowedTools.orEmpty())
    }

    @Test fun enginesLimitsAndSelfHostedSettingsAreSeparateFromCredentials() {
        val app = resetDemoApp(mock)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            compose.onNodeWithTag("capabilities-button").performClick()
            compose.onNodeWithTag("capabilities-manage").performClick()
            val page = "settings-${SettingsPage.DEVICE}"
            compose.onNodeWithTag("settings-list").performScrollToNode(hasTestTag(page))
            compose.onNodeWithTag(page).performClick()
            compose.onNodeWithTag("settings-page").performScrollToNode(hasTestTag("cap-search"))
            fun click(tag: String) = compose.onNodeWithTag(tag).performScrollTo().performClick()
            compose.onNodeWithTag("cap-search").performClick()
            click("search-enabled")
            choose("SEARCH_API")
            click("search-engine")
            click("search-engine-baidu")
            compose.onNodeWithTag("search-save").assertIsNotEnabled()
            choose("WIKIPEDIA")
            click("search-language")
            click("search-language-zh")
            compose.onNodeWithTag("search-key").assertDoesNotExist()
            click("search-uses")
            click("search-uses-1")
            click("search-results")
            click("search-results-3")
            click("search-tasks")
            saveSearch()
            val wiki = AgentsStore(app).settings.value.search
            assertEquals("zh", wiki.wikiLanguage)
            assertEquals(1, wiki.maxUses)
            assertEquals(3, wiki.maxResults)
            assertNotNull(wiki.taskGrant)
            compose.onNodeWithTag("cap-search").performClick()
            choose("SEARXNG")
            compose.onNodeWithTag("search-instance").performTextReplacement("http://example.org")
            compose.onNodeWithTag("search-save").assertIsNotEnabled()
            compose.onNodeWithTag("search-instance").performTextReplacement("https://example.org/meta")
            compose.onNodeWithTag("search-engines").performTextReplacement("duckduckgo,bing")
            scenario.hideKeyboard()
            saveSearch()
            val meta = AgentsStore(app).settings.value.search
            assertEquals("https://example.org/meta", meta.searxUrl)
            assertEquals("duckduckgo,bing", meta.searxEngines)
            assertNull(meta.taskGrant)
            assertTrue(meta.keyIds.isEmpty())
            compose.onNodeWithTag("cap-search").performClick()
            choose("DUCKDUCKGO")
            compose.onNodeWithTag("search-key").assertDoesNotExist()
            saveSearch()
            assertEquals(SearchService.DUCKDUCKGO, AgentsStore(app).settings.value.search.service)
        }
    }

    @Test fun dualSearchRequiresConsentAndKeepsCredentialsSeparate() {
        val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<DemoApplication>()
        if (app.packageName.startsWith("dev.ai.elements.demo.recovery.")) {
            check(app.agents.settings.value.search == SearchSettings())
            app.getSharedPreferences("demo-permissions", android.content.Context.MODE_PRIVATE)
                .edit().putBoolean("asked-notifications", true).commit()
            app.providers.upsert(mock)
            app.providers.select(mock.id)
        } else {
            resetDemoApp(mock)
        }
        app.leanAgent()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            compose.waitUntil(20_000) {
                compose.onAllNodes(hasTestTag("capabilities-button"))
                    .fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
            }
            compose.onNodeWithTag("capabilities-button").performClick()
            compose.onNodeWithTag("capabilities-manage").performClick()
            val page = "settings-${SettingsPage.DEVICE}"
            compose.onNodeWithTag("settings-list").performScrollToNode(hasTestTag(page))
            compose.onNodeWithTag(page).performClick()
            compose.onNodeWithTag("settings-page").performScrollToNode(hasTestTag("cap-search"))
            fun click(tag: String) = compose.onNodeWithTag(tag).performScrollTo().performClick()
            fun enter(tag: String, value: String) {
                compose.onNodeWithTag(tag).performScrollTo().performTextReplacement(value)
                scenario.hideKeyboard()
            }
            compose.onNodeWithTag("cap-search").performClick()
            click("search-enabled")
            choose("TAVILY")
            enter("search-key", "test-left")
            click("search-backup")
            compose.onNodeWithTag("search-backup-TAVILY").assertDoesNotExist()
            click("search-backup-BOCHA")
            compose.onNodeWithTag("search-save").assertIsNotEnabled()
            enter("search-backup-key", "test-right")
            compose.onNodeWithTag("search-save").assertIsNotEnabled()
            compose.onNodeWithTag("search-confirm").assertIsNotEnabled()
            click("search-backup-consent")
            click("search-tasks")
            saveSearch()
            val first = AgentsStore(app).settings.value.search
            assertTrue(first.enabled && first.confirm && first.tasks)
            assertEquals(SearchService.BOCHA, first.backup)
            val left = first.keyIds.getValue("TAVILY")
            val right = first.keyIds.getValue("BOCHA")
            assertNotEquals(left, right)
            assertEquals("test-left", app.providers.secrets.get("search:$left"))
            assertEquals("test-right", app.providers.secrets.get("search:$right"))
            assertFalse(first.toString().contains("test-"))
            val agent = app.runtime.taskAgent
            val probe = AgentTask("id", "owner", "run", agent, query, 0)
            assertTrue("web_search" in app.runtime.taskPolicy(probe).allowedTools.orEmpty())

            compose.onNodeWithTag("cap-search").performClick()
            enter("search-backup-key", "test-rotated")
            compose.onNodeWithTag("search-save").assertIsNotEnabled()
            click("search-backup-consent")
            saveSearch()
            val second = AgentsStore(app).settings.value.search
            val replacement = second.keyIds.getValue("BOCHA")
            assertNotEquals(first.revision, second.revision)
            assertFalse(second.tasks)
            assertNull(second.taskGrant)
            assertNotEquals(right, replacement)
            assertEquals("", app.providers.secrets.get("search:$right"))
            assertEquals("test-rotated", app.providers.secrets.get("search:$replacement"))
            assertEquals(left, second.keyIds.getValue("TAVILY"))
            assertTrue(runCatching { app.runtime.taskPolicy(probe) }.isFailure)
            assertFalse(runBlocking { app.agents.saveSearch(first, first) })

            compose.onNodeWithTag("cap-search").performClick()
            click("search-backup-remove")
            saveSearch()
            val last = AgentsStore(app).settings.value.search
            assertNull(last.backup)
            assertFalse(last.enabled)
            assertNull(last.taskGrant)
            assertEquals("", app.providers.secrets.get("search:$replacement"))
            assertEquals("test-left", app.providers.secrets.get("search:$left"))
        }
    }

    @Test fun searchKeyIsNotSerializedAndDoesNotMoveBetweenProviders() {
        val app = resetDemoApp(mock)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            compose.onNodeWithTag("capabilities-button").performClick()
            compose.onNodeWithTag("capabilities-manage").performClick()
            val page = "settings-${SettingsPage.DEVICE}"
            compose.onNodeWithTag("settings-list").performScrollToNode(hasTestTag(page))
            compose.onNodeWithTag(page).performClick()
            compose.onNodeWithTag("settings-page").performScrollToNode(hasTestTag("cap-search"))
            compose.onNodeWithTag("cap-search").performClick()
            choose("TAVILY")
            compose.onNodeWithTag("search-key").performTextReplacement("test-fixture-key")
            scenario.hideKeyboard()
            saveSearch()
            compose.waitUntil(10_000) { app.agents.settings.value.search.keyIds.isNotEmpty() }
            val settings = AgentsStore(app).settings.value.search
            val id = settings.keyIds.getValue("TAVILY")
            assertEquals("test-fixture-key", app.providers.secrets.get("search:$id"))
            assertFalse(settings.toString().contains("test-fixture-key"))
            compose.onNodeWithTag("cap-search").performClick()
            choose("BOCHA")
            compose.onNodeWithTag("search-key").assertExists()
            compose.onNodeWithTag("search-remove").assertDoesNotExist()
            choose("BRAVE")
            compose.onNodeWithTag("search-remove").assertDoesNotExist()
            choose("TAVILY")
            compose.onNodeWithTag("search-remove").performScrollTo().performClick()
            saveSearch()
            compose.waitUntil(10_000) { app.agents.settings.value.search.keyIds.isEmpty() }
            assertEquals("", app.providers.secrets.get("search:$id"))
        }
    }
}
