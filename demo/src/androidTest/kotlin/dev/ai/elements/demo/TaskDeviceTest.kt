package dev.ai.elements.demo

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.assertTextEquals
import dev.ai.elements.a2a.A2aAgent
import kotlinx.coroutines.flow.toList
import org.a2aproject.sdk.client.TaskEvent
import org.a2aproject.sdk.spec.Message
import org.a2aproject.sdk.spec.TextPart
import org.a2aproject.sdk.spec.TaskState
import java.util.UUID
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.InputRequest
import dev.ai.elements.core.chat.InputResponse
import dev.ai.elements.core.chat.ToolApprover
import dev.ai.elements.core.model.Role
import dev.ai.elements.harness.runtime.AgentTask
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
        val profile = ProviderProfile.Presets.first { it.kind == ProviderKind.MOCK }
        val app = resetDemoApp(profile)
        val peer = app.agents.settings.value.remoteAgents.first()
        val runtime = app.runtime
        val key = with(runtime) { peer.route().key }
        try {
            assertTrue(runtime.selectDevice(key))
            app.agents.update { it.copy(remoteAgents = emptyList()) }
            assertFalse(runtime.selectDevice(key))
            assertEquals(key, runtime.taskAgent)
            assertTrue(runtime.selectDevice(null))
            // The scheduling key excludes private notes. Explicitly selecting the assistant
            // restores the original local provider with its current notebook grant.
            val notes = runtime.notebooks.taskGrant(profile, app.agents.settings.value, allowMain = true)
            assertTrue(notes.isNotEmpty())
            assertEquals(runtime.localTaskAgent + notes, runtime.taskAgent)
            app.agents.update { it.copy(memory = false) }
            assertEquals(runtime.localTaskAgent, runtime.taskAgent)
        } finally {
            app.agents.update { it.copy(remoteAgents = listOf(peer), memory = true) }
            runtime.selectDevice(null)
        }
    }

    @Test fun removalWhileAwaitingConsentStopsTheHandOff() = runBlocking<Unit> {
        val app = resetDemoApp()
        val peer = app.agents.settings.value.remoteAgents.first()
        val key = with(app.runtime) { peer.route().key }
        val task = AgentTask("remote", "chat", "new", key, "Check progress", 0)
        val decisions = object : ToolApprover {
            override suspend fun approve(toolCallId: String) = false
            override suspend fun input(request: InputRequest): InputResponse {
                app.agents.update { it.copy(remoteAgents = emptyList()) }
                return InputResponse.Accept()
            }
        }
        val message = dev.ai.elements.core.model.Message(
            "u", Role.USER, listOf(dev.ai.elements.core.model.TextPart("t", task.goal)),
        )
        try {
            val result = runCatching { app.runtime.taskBackend(task, decisions).stream(listOf(message)).toList() }
            assertEquals("The configured endpoint changed during confirmation", result.exceptionOrNull()?.message)
        } finally {
            app.agents.update { it.copy(remoteAgents = listOf(peer)) }
        }
    }

    // Physical devices reach the reference server through adb reverse tcp:18788 tcp:8788.
    private val localA2a get() = InstrumentationRegistry.getArguments().getString("localA2a") == "true"

    private fun remoteTestApp(): DemoApplication {
        val app = resetDemoApp(ProviderProfile.Presets.first { it.kind == ProviderKind.MOCK })
        if (localA2a) app.agents.update { settings ->
            settings.copy(remoteAgents = settings.remoteAgents.map { it.copy(url = "http://127.0.0.1:18788") })
        }
        return app
    }

    @Test fun attachFromAnotherClientRejectsWrongContextAndOpensOriginalTaskOnce() {
        val app = remoteTestApp()
        val peer = app.agents.settings.value.remoteAgents.first()
        val origin = A2aAgent(peer.url)
        val args = InstrumentationRegistry.getArguments()
        val suppliedId = args.getString("receipt")
        if (suppliedId == null && !localA2a) assumeTrue(runBlocking { origin.cardOrNull() != null })
        val remote = runBlocking {
            if (suppliedId != null) {
                val waiting = origin.getTask(suppliedId)
                assertEquals(args.getString("conversation"), waiting.contextId())
                assertEquals(TaskState.TASK_STATE_INPUT_REQUIRED, waiting.status().state())
                return@runBlocking waiting
            }
            val request = Message.builder().role(Message.Role.ROLE_USER).messageId(UUID.randomUUID().toString())
                .parts(listOf(TextPart(" "))).build()
            val id = origin.send(request).toList().filterIsInstance<TaskEvent>().first().task.id()
            origin.getTask(id)
        }
        fun tap(tag: String, scroll: Boolean = false) {
            compose.waitUntilAtLeastOneExists(hasTestTag(tag), 15_000)
            val node = compose.onNodeWithTag(tag)
            if (scroll) node.performScrollTo()
            node.performClick()
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var model: ChatViewModel
            scenario.onActivity { model = ViewModelProvider(it)[ChatViewModel::class.java] }
            val parent = model.conversationId.value
            val device = runBlocking { app.runtime.taskDevices().first { it.endpoint == peer.url } }
            fun owned() = app.tasks.tasks.value.filter { it.conversationId == parent }
            try {
                tap("chat-mode")
                tap("chat-options")
                tap("task-device", true)
                tap("attach-peer-${device.key}", true)
                compose.onNodeWithTag("attach-id").performTextReplacement(remote.id())
                compose.onNodeWithTag("attach-context").performTextReplacement("wrong")
                scenario.hideKeyboard()
                tap("attach-confirm")
                compose.waitUntilAtLeastOneExists(hasTestTag("attach-error"), 10_000)
                assertTrue(owned().isEmpty())
                compose.onNodeWithTag("attach-context").performTextReplacement(remote.contextId())
                scenario.hideKeyboard()
                tap("attach-confirm")
                compose.waitUntilAtLeastOneExists(hasTestTag("input-field-reply"), 15_000)
                assertEquals(AgentTaskStatus.WAITING_INPUT, owned().single().status)
                tap("remote-reference")
                compose.onNodeWithTag("reference-id").assertTextEquals(remote.id())
                compose.onNodeWithTag("reference-context").assertTextEquals(remote.contextId())
                tap("close-reference")
                compose.onNodeWithTag("input-field-reply").performTextReplacement("What is AG-UI?")
                scenario.hideKeyboard()
                tap("input-submit")
                compose.waitUntil(25_000) { owned().single().isActive.not() }
                val result = owned().single()
                assertEquals(result.error, AgentTaskStatus.COMPLETED, result.status)
                runBlocking {
                    assertEquals(TaskState.TASK_STATE_COMPLETED, origin.getTask(remote.id()).status().state())
                    assertEquals(result.id, app.runtime.attachRemote(app.tasks, parent, device, remote.id(), remote.contextId()))
                    assertTrue(runCatching {
                        app.runtime.attachRemote(app.tasks, "another", device, remote.id(), remote.contextId())
                    }.isFailure)
                }
                assertEquals(1, owned().size)
            } finally {
                runBlocking {
                    owned().filter { it.isActive }.forEach { app.tasks.cancel(it.id, it.runId) }
                    app.tasks.forgetConversation(parent)
                }
            }
        }
    }

    @Test fun selectBySkillReviewAndReceiveRemoteResult() {
        val app = remoteTestApp()
        val peer = app.agents.settings.value.remoteAgents.first()
        if (!localA2a) assumeTrue(runCatching {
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
                tap("chat-options")
                tap("task-device")
                compose.onNodeWithTag("task-skill-filter").performTextInput("research")
                scenario.hideKeyboard()
                tap("task-target-$key")
                assertEquals(key, app.runtime.taskAgent)
                compose.onNodeWithTag("prompt-input").performTextInput("What is AG-UI?")
                scenario.hideKeyboard()
                tap("send-button")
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
