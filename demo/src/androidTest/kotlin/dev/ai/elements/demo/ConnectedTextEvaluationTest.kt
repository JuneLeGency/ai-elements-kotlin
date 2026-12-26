package dev.ai.elements.demo

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.demo.data.AgentsStore
import dev.ai.elements.demo.data.TaskSpendSettings
import dev.ai.elements.demo.ui.SettingsPage
import dev.ai.elements.harness.runtime.ReadRecoveryResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

class ConnectedTextEvaluationTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun oneTextOnlyDispatchThroughSettings() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("goalPhase") == "connected")
        val app = ApplicationProvider.getApplicationContext<DemoApplication>()
        check(app.packageName.startsWith("dev.ai.elements.demo.recovery."))
        val port = requireNotNull(args.getString("evalPort")).toInt()
        require(port in 1024..65535)
        val profile = ProviderProfile("connected-eval", "Connected", ProviderKind.OPENAI,
            "http://127.0.0.1:$port/v1", "qwen3.6-flash", useTools = true, systemPrompt = "private fixture rule")
        app.getSharedPreferences("demo-permissions", android.content.Context.MODE_PRIVATE)
            .edit().putBoolean("asked-notifications", true).commit()
        app.providers.upsert(profile)
        app.providers.select(profile.id)
        app.providers.setApiKey(profile.id, requireNotNull(args.getString("fixtureId")))
        app.settings.setPersonalMode(true)
        val pricing = TaskSpendSettings(app.runtime.routeOwner(profile), "1", "2", "0.10", "1", "2")
        runBlocking { assertTrue(app.agents.saveSpending(profile.id, null, pricing)) }
        assertEquals("", app.agents.settings.value.onlineOwner)
        val ordinary = app.runtime.chatTaskAgent()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            fun tap(tag: String) {
                compose.waitUntil(20_000) {
                    compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
                }
                compose.onNodeWithTag(tag).performClick()
            }
            tap("capabilities-button")
            tap("capabilities-manage")
            val page = "settings-${SettingsPage.DEVICE}"
            compose.onNodeWithTag("settings-list").performScrollToNode(hasTestTag(page))
            tap(page)
            compose.onNodeWithTag("settings-page").performScrollToNode(hasTestTag("cap-connected-text"))
            tap("cap-connected-text")
            compose.waitUntil(10_000) { app.agents.settings.value.onlineOwner.isNotEmpty() }
            val saved = AgentsStore(app).settings.value
            assertEquals(app.runtime.onlineOwner(), saved.onlineOwner)
            assertEquals(ordinary, app.runtime.chatTaskAgent())
            val dispatched = CompletableDeferred<Boolean>()
            scenario.onActivity {
                ViewModelProvider(it)[ChatViewModel::class.java].delegate(
                    "How many minutes are in 3 hours? Return only the integer.",
                ) { ok -> dispatched.complete(ok) }
            }
            val original = runBlocking {
                withTimeout(150_000) {
                    assertTrue(dispatched.await())
                    val row = app.tasks.tasks.value.single()
                    assertTrue(row.isConnectedText)
                    assertEquals(emptySet<String>(), app.runtime.taskPolicy(row).allowedTools)
                    val result = requireNotNull(app.tasks.await(row.id, row.runId))
                    assertEquals(AgentTaskStatus.COMPLETED, result.status)
                    assertEquals(1, result.attempts.size)
                    assertEquals(0, result.attempts.single().toolCalls)
                    assertEquals("180", result.messages.last().text.trim())
                    assertEquals(1, app.runtime.spendEntries(result).size)
                    assertEquals(ReadRecoveryResult.STALE, app.connectedText.release(row.id, row.runId))
                    result
                }
            }
            tap("cap-connected-text")
            compose.waitUntil(10_000) { app.agents.settings.value.onlineOwner.isEmpty() }
            assertTrue(runCatching { app.runtime.taskPolicy(original) }.isFailure)
            assertFalse(runBlocking { app.agents.saveOnlineOwner(saved, saved.onlineOwner) })
            runBlocking {
                val stale = app.tasks.submit(original.conversationId, original.agent, "revoked fixture")
                val rejected = app.tasks.tasks.value.single { it.id == stale }
                assertEquals(AgentTaskStatus.FAILED, rejected.status)
                assertNull(rejected.attempts.last().startedAt)
                assertEquals(ReadRecoveryResult.STALE, app.connectedText.release(stale, rejected.runId))
            }
            tap("cap-connected-text")
            compose.waitUntil(10_000) { app.agents.settings.value.onlineOwner.isNotEmpty() }
            assertNotEquals(original.agent, app.runtime.onlineAgent())
            assertTrue(runCatching { app.runtime.taskPolicy(original) }.isFailure)
            val next = original.copy(agent = app.runtime.onlineAgent())
            assertTrue(runCatching { app.runtime.taskPolicy(next.copy(createdAt = 1L)) }.isFailure)
            app.providers.setApiKey(profile.id, "")
            assertTrue(runCatching { app.runtime.taskPolicy(next) }.isFailure)
        }
    }
}
