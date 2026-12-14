package dev.ai.elements.demo

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class ToolStepsFlowTest {
    @get:Rule val compose = createEmptyComposeRule()

    private fun tap(tag: String) {
        compose.waitUntilAtLeastOneExists(hasTestTag(tag), 15_000)
        compose.onNodeWithTag(tag).performClick()
    }

    @Test fun originalCheckpointCanResumeWithoutRepeatingTheFirstModelTurn() = runBlocking<Unit> {
        ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 45_000
            val profile = ProviderProfile("step-test", "Local", ProviderKind.OLLAMA,
                "http://127.0.0.1:${server.localPort}", "primary")
            val app = resetDemoApp(profile)
            app.leanAgent()
            val runtime = app.runtime
            val parent = UUID.randomUUID().toString()
            val before = runtime.taskAgent
            try {
                ActivityScenario.launch(MainActivity::class.java).use {
                    tap("capabilities-button")
                    tap("capabilities-manage")
                    val page = "settings-${SettingsPage.DEVICE}"
                    compose.onNodeWithTag("settings-list").performScrollToNode(hasTestTag(page))
                    tap(page)
                    compose.onNodeWithTag("settings-page").performScrollToNode(hasTestTag("cap-tool-steps"))
                    tap("cap-tool-steps")
                    compose.waitUntil(10_000) { before != runtime.taskAgent }
                }
                assertTrue(AgentsStore(app).settings.value.toolSteps)
                val grant = runtime.taskAgent
                val requests = async(Dispatchers.IO) {
                    val calls = """[{"id":"a","function":{"name":"calculate","arguments":{"expression":"10+2"}}},{"id":"b","function":{"name":"calculate","arguments":{"expression":"6*7"}}}]"""
                    server.ollamaReply(200, """{"message":{"role":"assistant","tool_calls":$calls},"done":true}""")
                    val afterTools = server.ollamaReply(503, "offline")
                    val resumed = server.ollamaReply(200, """{"message":{"role":"assistant","content":"12 and 42"},"done":true}""")
                    afterTools to resumed
                }
                val id = app.tasks.submit(parent, grant, "Calculate two values")
                fun task() = app.tasks.tasks.value.single { it.id == id }
                val original = withTimeout(20_000) { requireNotNull(app.tasks.await(id, task().runId)) }
                assertEquals(AgentTaskStatus.FAILED, original.status)
                assertEquals(2, runtime.completedReads(original, original.runId))
                app.settings.setPersonalMode(true)
                ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                    scenario.onActivity { ViewModelProvider(it)[ChatViewModel::class.java].openTasks(id) }
                    tap("task-history")
                    tap("open-attempt-${original.runId}")
                    compose.waitUntilAtLeastOneExists(hasTestTag("tool-checkpoint-${original.runId}"), 10_000)
                    tap("open-live-task")
                    tap("restart-task")
                    tap("confirm-task-recovery")
                    compose.waitUntil(20_000) { task().status == AgentTaskStatus.COMPLETED }
                    assertEquals(0, task().attempts.last().toolCalls)
                    assertEquals("12 and 42", task().messages.last().text)
                    scenario.onActivity { ViewModelProvider(it)[ChatViewModel::class.java].openRun(parent, id, task().runId) }
                    tap("open-source-run")
                    compose.waitUntilAtLeastOneExists(hasTestTag("tool-checkpoint-${original.runId}"), 10_000)
                    compose.onNodeWithTag("agent-run-history").performScrollToNode(hasTestTag("tool-calculate"))
                    assertEquals(2, task().attempts.size)
                }
                val (initial, resumed) = requests.await()
                assertEquals(initial, resumed)
                assertTrue(initial.toString().contains("42"))
                assertTrue(runCatching { runtime.taskPolicy(original.copy(agent = before)) }.isSuccess)
                val settings = app.agents.settings.value
                assertTrue(app.agents.saveToolSteps(settings, false))
                assertFalse(app.agents.saveToolSteps(settings, true))
                assertTrue(runCatching { runtime.taskPolicy(original) }.isFailure)
                assertEquals(before, runtime.taskAgent)
            } finally {
                app.tasks.forgetConversation(parent) { runtime.clearTaskData(listOf(it)) }
                app.agents.update { it.copy(toolSteps = false) }
                app.providers.remove(profile.id)
            }
        }
    }

    @Test fun extraRequestConsentIsSeparateAndCannotUpgradeQueuedWork() = runBlocking<Unit> {
        val profile = ProviderProfile("overlap-test", "Local", ProviderKind.OLLAMA, "http://127.0.0.1:1", "primary")
        val app = resetDemoApp(profile)
        app.leanAgent()
        val runtime = app.runtime
        val owner = runtime.routeOwner(profile)
        try {
            assertTrue(app.agents.saveToolSteps(app.agents.settings.value, true))
            val previous = app.agents.settings.value
            val original = runtime.taskAgent
            ActivityScenario.launch(MainActivity::class.java).use {
                tap("capabilities-button")
                tap("capabilities-manage")
                val page = "settings-${SettingsPage.DEVICE}"
                compose.onNodeWithTag("settings-list").performScrollToNode(hasTestTag(page))
                tap(page)
                compose.onNodeWithTag("settings-page").performScrollToNode(hasTestTag("cap-background-reads"))
                tap("cap-background-reads")
                compose.waitUntil(10_000) { runtime.taskAgent != original }
            }
            val grant = runtime.taskAgent
            val state = AgentsStore(app).settings.value
            assertTrue(state.backgroundReads.getValue(owner).enabled)
            assertFalse(app.agents.saveBackgroundReads(previous, owner, true))
            val pending = dev.ai.elements.harness.runtime.AgentTask("t", "chat", "run", grant, "check", 1)
            assertTrue(runCatching { runtime.taskPolicy(pending.copy(agent = original)) }.isSuccess)
            assertTrue(runCatching { runtime.taskPolicy(pending) }.isSuccess)
            assertTrue(app.agents.saveBackgroundReads(state, owner, false))
            assertEquals(original, runtime.taskAgent)
            assertTrue(runCatching { runtime.taskPolicy(pending) }.isFailure)
            assertTrue(app.agents.saveBackgroundReads(app.agents.settings.value, owner, true))
            assertNotEquals(grant, runtime.taskAgent)
            assertTrue(runCatching { runtime.taskPolicy(pending) }.isFailure)
            app.providers.setApiKey(profile.id, UUID.randomUUID().toString())
            assertFalse(runtime.taskAgent.contains("/overlap:"))
            assertTrue(runCatching { runtime.taskPolicy(pending) }.isFailure)
        } finally {
            app.agents.update { it.copy(toolSteps = false) }
            app.providers.remove(profile.id)
        }
    }
}
