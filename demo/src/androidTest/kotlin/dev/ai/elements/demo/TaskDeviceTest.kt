package dev.ai.elements.demo

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.demo.data.CapabilitySettings
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class TaskDeviceTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun rolePoliciesRestrictToolsAndReserveSharedResources() {
        val settings = CapabilitySettings()
        val reader = TaskToolProfile.forWorker("researcher", settings, false)
        val writer = TaskToolProfile.forWorker("writer", settings, false)
        val monitor = TaskToolProfile.forWorker("assistant", settings, true)
        assertTrue("browser" in reader.groups)
        assertFalse("browser" in writer.groups)
        assertFalse("write_file" in reader.policy().allowedTools.orEmpty())
        assertTrue("write_file" in writer.policy().allowedTools.orEmpty())
        assertTrue(reader.policy().resources.intersect(writer.policy().resources).isNotEmpty())
        assertFalse("questions" in monitor.groups)
        assertFalse(monitor.policy().allowLocalRestart)
    }

    @Test fun removedDestinationDoesNotSilentlyUseTheNewProvider() {
        val app = resetDemoApp()
        val peer = app.agents.settings.value.remoteAgents.first()
        val runtime = app.runtime
        val key = with(runtime) { peer.route().key }
        try {
            assertTrue(runtime.selectDevice(key))
            app.agents.update { it.copy(remoteAgents = emptyList()) }
            assertFalse(runtime.selectDevice(key))
            assertEquals(key, runtime.taskAgent)
            assertTrue(runtime.selectDevice(null))
            assertEquals(runtime.localTaskAgent, runtime.taskAgent)
        } finally {
            app.agents.update { it.copy(remoteAgents = listOf(peer)) }
            runtime.selectDevice(null)
        }
    }

    @Test fun selectBySkillReviewAndReceiveRemoteResult() {
        val app = resetDemoApp(ProviderProfile.Presets.first { it.kind == ProviderKind.MOCK })
        val peer = app.agents.settings.value.remoteAgents.first()
        assumeTrue(runCatching {
            val connection = URL(peer.url + "/health").openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = 2000
                connection.readTimeout = 2000
                connection.responseCode == 200
            } finally { connection.disconnect() }
        }.getOrDefault(false))
        val key = with(app.runtime) { peer.route().key }
        fun tap(tag: String) {
            compose.waitUntilAtLeastOneExists(hasTestTag(tag), 15_000)
            val node = compose.onNodeWithTag(tag)
            if (tag == "task-device" || tag.startsWith("task-target-")) node.performScrollTo()
            node.performClick()
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var model: ChatViewModel
            scenario.onActivity { model = ViewModelProvider(it)[ChatViewModel::class.java] }
            val parent = model.conversationId.value
            fun task() = app.tasks.tasks.value.singleOrNull { it.conversationId == parent }
            try {
                tap("chat-mode")
                tap("mode-personal")
                tap("chat-mode")
                tap("task-device")
                compose.onNodeWithTag("task-skill-filter").performTextInput("research")
                scenario.hideKeyboard()
                tap("task-target-$key")
                assertEquals(key, app.runtime.taskAgent)
                compose.onNodeWithTag("prompt-input").performTextInput("What is AG-UI?")
                scenario.hideKeyboard()
                tap("delegate-task")
                compose.waitUntil(15_000) { task()?.status == AgentTaskStatus.WAITING_INPUT }
                val pending = requireNotNull(task())
                assertEquals(key, pending.agent)
                assertTrue(pending.input!!.message.contains(peer.url))
                assertTrue(pending.input!!.message.contains("What is AG-UI?"))
                app.runtime.selectDevice(null)
                tap("agent-task-${pending.id}")
                tap("input-submit")
                compose.waitUntil(30_000) { task()?.isActive == false }
                val result = requireNotNull(task())
                assertEquals(result.error, AgentTaskStatus.COMPLETED, result.status)
                assertTrue(result.messages.last().text.contains("Agent run complete"))
                assertTrue(result.messages.last().metadata!!.containsKey("a2a"))
            } finally {
                app.runtime.selectDevice(null)
                app.settings.setPersonalMode(false)
                runBlocking {
                    task()?.takeIf { it.isActive }?.let { app.tasks.cancel(it.id, it.runId) }
                    app.tasks.forgetConversation(parent)
                }
            }
        }
    }
}
