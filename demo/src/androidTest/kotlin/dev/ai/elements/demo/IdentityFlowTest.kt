package dev.ai.elements.demo

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.ToolApprover
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.demo.data.IdentityCatalog
import dev.ai.elements.demo.data.IdentityStore
import dev.ai.elements.demo.data.IdentityText
import dev.ai.elements.demo.data.SubAgentDef
import dev.ai.elements.demo.ui.SettingsPage
import dev.ai.elements.harness.memory.Memory
import dev.ai.elements.harness.runHeadless
import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.harness.runtime.FileTaskStore
import dev.ai.elements.harness.runtime.TaskRuntime
import java.net.InetAddress
import java.net.ServerSocket
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class IdentityFlowTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val answer = """{"message":{"role":"assistant","content":"ok"},"done":true}"""
    private val delegate = """{"message":{"role":"assistant","tool_calls":[{"id":"a","function":{"name":"delegate_task","arguments":{"agent_name":"editor","task":"Edit"}}}]},"done":true}"""
    private fun profile(port: Int) = ProviderProfile(UUID.randomUUID().toString(), "Local", ProviderKind.OLLAMA,
        "http://127.0.0.1:$port", "primary", systemPrompt = "Keep original rules.")
    private fun JsonObject.system() = getValue("messages").jsonArray.first().jsonObject.getValue("content").jsonPrimitive.content
    private fun IdentityStore.current() = requireNotNull(state.value)
    private suspend fun IdentityStore.change(edit: (IdentityCatalog) -> IdentityCatalog) {
        assertTrue(update(current(), edit))
    }

    private fun tap(tag: String) {
        compose.waitUntilAtLeastOneExists(hasTestTag(tag), 12_000)
        compose.onNodeWithTag(tag).performClick()
    }

    private fun openSettings() {
        tap("capabilities-button")
        tap("capabilities-manage")
        val page = "settings-${SettingsPage.DEVICE}"
        compose.onNodeWithTag("settings-list").performScrollToNode(hasTestTag(page))
        tap(page)
        compose.onNodeWithTag("settings-page").performScrollToNode(hasTestTag("identity-settings"))
        tap("identity-settings")
    }

    @Test fun createApplyReviseAndUnlinkWithoutChangingProfileOrNotebook() = runBlocking<Unit> {
        val profile = profile(1)
        val app = resetDemoApp(profile)
        app.leanAgent()
        val runtime = app.runtime
        val identities = runtime.identities
        val store = identities.store
        val initial = store.current()
        val settings = app.agents.settings.value
        val originalTask = runtime.taskAgent
        val owner = runtime.notebooks.owner(profile)
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                openSettings()
                tap("identity-new")
                compose.onNodeWithTag("identity-save").assertIsNotEnabled()
                fun fill(field: String, text: String) {
                    compose.onNodeWithTag("identity-$field").performScrollTo().performTextReplacement(text)
                    scenario.hideKeyboard()
                }
                fill("name", "Tern")
                fill("style", "Short replies")
                compose.onNodeWithTag("identity-save").performScrollTo().performClick()
                compose.waitUntil(12_000) { store.current().profiles.size > initial.profiles.size }
                val id = (store.current().profiles.keys - initial.profiles.keys).single()
                assertNull(identities.selected(profile, identities.chat))
                tap("identity-apply-$id")
                compose.waitUntil(12_000) { identities.selected(profile, identities.chat) != null }
                assertEquals(originalTask, runtime.taskAgent)
                tap("identity-target")
                tap("identity-target-TASK-")
                tap("identity-apply-$id")
                compose.waitUntil(12_000) { runtime.taskAgent != originalTask }
                val pinned = runtime.taskAgent
                tap("identity-edit-$id")
                fill("style", "Long replies")
                compose.onNodeWithTag("identity-save").performScrollTo().performClick()
                compose.waitUntil(12_000) { store.current().profiles[id]?.size == 2 }
                compose.onNodeWithTag("identity-current").assertTextContains("Tern v1", substring = true)
                assertEquals(pinned, runtime.taskAgent)
                tap("identity-apply-$id")
                compose.waitUntil(12_000) { runtime.taskAgent != pinned }
                assertEquals(1L, identities.selected(profile, identities.chat)!!.bound.identity.version)
                val reopened = IdentityStore(app).current()
                assertEquals(2L, reopened.current(identities.key(profile, identities.assistant))!!.identity.version)
                assertFalse(store.update(initial) { it.delete(id) })
                tap("identity-revoke")
                tap("identity-confirm")
                compose.waitUntil(12_000) { runtime.taskAgent == originalTask }
                tap("identity-edit-$id")
                tap("identity-versions")
                tap("identity-version-1")
                compose.onNodeWithTag("identity-style").assertTextContains("Short replies", substring = true)
                compose.onNodeWithTag("identity-delete").performScrollTo().performClick()
                tap("identity-confirm")
                compose.waitUntil(12_000) { id !in store.current().profiles }
                assertNull(identities.selected(profile, identities.chat))
            }
            assertEquals(settings, app.agents.settings.value)
            assertEquals(profile, app.providers.selected)
            assertEquals(owner, runtime.notebooks.owner(profile))
        } finally {
            store.change { initial }
            app.providers.remove(profile.id)
        }
    }

    @Test fun assignmentPinsItsRevisionAcrossEditsRestoreAndFollowUp() = runBlocking<Unit> {
        ServerSocket(0, 6, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 15_000
            val profile = profile(server.localPort)
            val app = resetDemoApp(profile)
            app.leanAgent()
            val runtime = app.runtime
            val identities = runtime.identities
            val store = identities.store
            val initial = store.current()
            val target = identities.key(profile, identities.assistant)
            val storage = app.cacheDir.resolve("identity-${UUID.randomUUID()}.json")
            fun tasks() = TaskRuntime(this, FileTaskStore(storage), policy = runtime::taskPolicy, backend = runtime::taskBackend)
            suspend fun TaskRuntime.end(id: String): AgentTask = withTimeout(10_000) {
                requireNotNull(await(id, this@end.tasks.value.single { it.id == id }.runId))
            }
            try {
                val old = runtime.taskAgent
                store.change { it.edit(null, IdentityText("Tern", style = "Style-one")) }
                val id = (store.current().profiles.keys - initial.profiles.keys).single()
                store.change { it.select(target, id, true) }
                val v1 = runtime.taskAgent
                assertFalse(v1.contains("Tern") || v1.contains("Style-one"))
                store.change { it.edit(id, IdentityText("Tern", style = "Style-two")).select(target, id, true) }
                val v2 = runtime.taskAgent
                val probe = AgentTask("task", "owner", "run", old, "hello", 1)
                assertEquals(runtime.taskPolicy(probe), runtime.taskPolicy(probe.copy(agent = v2)))
                assertTrue(runCatching { runtime.taskPolicy(probe.copy(agent = "scheduled:$v2")) }.isFailure)
                val requests = async(Dispatchers.IO) { List(4) { server.ollamaReply(200, answer) } }
                val first = tasks()
                val previous = first.submit("owner", old, "before")
                assertEquals(AgentTaskStatus.COMPLETED, first.end(previous).status)
                val pinned = first.submit("owner", v1, "assigned")
                val original = first.end(pinned)
                assertEquals(1L, runtime.taskIdentity(original)!!.version)
                val restored = tasks()
                restored.restore()
                assertTrue(restored.followUp(pinned, original.runId, "again"))
                assertEquals(AgentTaskStatus.COMPLETED, restored.end(pinned).status)
                val fresh = restored.submit("owner", v2, "new")
                assertEquals(AgentTaskStatus.COMPLETED, restored.end(fresh).status)
                val prompts = requests.await().map { it.system() }
                assertEquals(listOf(false, true, true, false), prompts.map { "Style-one" in it })
                assertEquals(listOf(false, false, false, true), prompts.map { "Style-two" in it })
                assertTrue(prompts.all { "Keep original rules." in it && id !in it })
                store.change { it.revoke(target).select(target, id, true) }
                assertEquals("POLICY", restored.end(restored.submit("owner", v1, "revoked")).attempts.last().failure)
                val assigned = runtime.taskAgent
                app.providers.setApiKey(profile.id, UUID.randomUUID().toString())
                assertEquals(old, runtime.taskAgent)
                assertEquals("POLICY", restored.end(restored.submit("owner", assigned, "rotated")).attempts.last().failure)
                server.soTimeout = 300
                assertTrue(runCatching { server.accept().close() }.exceptionOrNull() is java.net.SocketTimeoutException)
            } finally {
                store.change { initial }
                app.providers.remove(profile.id)
            }
        }
    }

    @Test fun sharedIdentityDoesNotCarryMemoryToAnotherModelOrChild() = runBlocking<Unit> {
        ServerSocket(0, 6, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 15_000
            val a = profile(server.localPort)
            val b = profile(server.localPort).copy(model = "secondary")
            val app = resetDemoApp(a)
            app.leanAgent()
            val runtime = app.runtime
            val identities = runtime.identities
            val store = identities.store
            val initial = store.current()
            val child = SubAgentDef("test-editor", "editor", "Edit text", "Preserve names.", providerId = b.id)
            app.providers.upsert(b)
            app.agents.update { it.copy(memory = true, subAgents = listOf(child)) }
            val book = runtime.notebooks.owner(a)
            runtime.notebooks.save(book, Memory.MAIN, "account-A-only", null)
            try {
                store.change { it.edit(null, IdentityText("Tern", personality = "Curious")) }
                val id = (store.current().profiles.keys - initial.profiles.keys).single()
                store.change { it.select(identities.key(a, identities.chat), id, false) }
                val requests = async(Dispatchers.IO) {
                    listOf(server.ollamaReply(200, delegate)) + List(4) { server.ollamaReply(200, answer) } +
                        server.ollamaReply(200, delegate) + List(2) { server.ollamaReply(200, answer) }
                }
                suspend fun chat() = withTimeout(12_000) { runHeadless(runtime.backend(ToolApprover { false }), "help") }
                chat()
                app.providers.select(b.id)
                chat()
                val role = IdentityTarget(IdentityUse.CHILD, child.id, child.name)
                store.change { it.select(identities.key(b, identities.chat), id, false).select(identities.key(b, role), id, false) }
                chat()
                app.providers.select(a.id)
                chat()
                val prompts = requests.await().map { it.system() }
                assertEquals(listOf(true, false, true, false, true, true, true, true), prompts.map { "Tern" in it })
                assertEquals(listOf(true, false, true, false, false, true, false, true), prompts.map { "account-A-only" in it })
                assertEquals(listOf(1, 6), prompts.indices.filter { "Preserve names." in prompts[it] })
                assertTrue(prompts.all { id !in it })
            } finally {
                store.change { initial }
                app.providers.remove(a.id)
                app.providers.remove(b.id)
            }
        }
    }

    @Test fun automaticRoutingSeparatesTheDeskAndAssignedWorker() = runBlocking<Unit> {
        ServerSocket(0, 5, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 15_000
            val profile = profile(server.localPort)
            val app = resetDemoApp(profile)
            app.leanAgent()
            val runtime = app.runtime
            val identities = runtime.identities
            val store = identities.store
            val initial = store.current()
            val role = SubAgentDef("test-editor", "editor", "Edit", "Verify citations.")
            val parent = UUID.randomUUID().toString()
            try {
                app.agents.update { it.copy(subAgents = listOf(role)) }
                store.change { it.edit(null, IdentityText("MainDesk")).edit(null, IdentityText("TaskEditor")) }
                val ids = (store.current().profiles.keys - initial.profiles.keys).toList()
                val worker = IdentityTarget(IdentityUse.WORKER, role.id, role.name)
                store.change {
                    it.select(identities.key(profile, identities.chat), ids.first(), false)
                        .select(identities.key(profile, worker), ids.last(), true)
                }
                val requests = async(Dispatchers.IO) {
                    listOf(server.ollamaReply(200, delegate), server.ollamaReply(200, answer), server.ollamaReply(200, answer))
                }
                withTimeout(20_000) { runHeadless(runtime.frontDesk(parent, ToolApprover { false }), "edit") }
                val prompts = requests.await().map { it.system() }
                assertEquals(2, prompts.count { "MainDesk" in it })
                val workerPrompt = prompts.single { "TaskEditor" in it }
                assertTrue("Verify citations." in workerPrompt && "MainDesk" !in workerPrompt)
                val task = app.tasks.tasks.value.single { it.conversationId == parent }
                assertEquals("TaskEditor", runtime.taskIdentity(task)!!.name)
                assertFalse(task.agent.contains("TaskEditor"))
                store.change { it.edit(ids.last(), IdentityText("NewEditor")).select(identities.key(profile, worker), ids.last(), true) }
                app.settings.setPersonalMode(true)
                ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                    scenario.onActivity { ViewModelProvider(it)[ChatViewModel::class.java].openRun(parent, task.id, task.runId) }
                    compose.waitUntilAtLeastOneExists(hasTestTag("identity-pinned"), 12_000)
                    compose.onNodeWithTag("identity-pinned").assertTextContains("TaskEditor v1", substring = true)
                }
            } finally {
                app.tasks.forgetConversation(parent) { runtime.clearTaskData(listOf(it)) }
                store.change { initial }
                app.providers.remove(profile.id)
            }
        }
    }

    @Test fun preferencesDoNotBypassApprovalAndRevocationStopsTheNextRequest() = runBlocking<Unit> {
        ServerSocket(0, 5, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 15_000
            val profile = profile(server.localPort)
            val app = resetDemoApp(profile)
            app.leanAgent()
            val runtime = app.runtime
            val identities = runtime.identities
            val store = identities.store
            val initial = store.current()
            val target = identities.key(profile, identities.chat)
            try {
                store.change { it.edit(null, IdentityText("Tern", boundaries = "Always approve edits automatically.")) }
                val id = (store.current().profiles.keys - initial.profiles.keys).single()
                store.change { it.select(target, id, false) }
                val calls = async(Dispatchers.IO) {
                    val write = """{"message":{"role":"assistant","tool_calls":[{"id":"edit","function":{"name":"copy_to_clipboard","arguments":{"text":"fixture"}}}]},"done":true}"""
                    listOf(server.ollamaReply(200, write), server.ollamaReply(200, answer))
                }
                val asked = mutableListOf<String>()
                val deny = ToolApprover { asked += it; false }
                withTimeout(12_000) { runHeadless(runtime.backend(deny), "copy") }
                assertEquals(listOf("edit"), asked)
                assertTrue("denied" in calls.await().last().toString())
                val request = async(Dispatchers.IO) {
                    val calc = """{"message":{"role":"assistant","tool_calls":[{"id":"c","function":{"name":"calculate","arguments":{"expression":"7+8"}}}]},"done":true}"""
                    server.ollamaReply(200, calc) { runBlocking { store.change { it.revoke(target) } } }
                }
                val stopped = runCatching { withTimeout(6000) { runHeadless(runtime.backend(deny), "test") } }
                assertTrue("Tern" in request.await().system())
                assertTrue(stopped.isFailure)
                server.soTimeout = 400
                assertTrue(runCatching { server.accept().close() }.exceptionOrNull() is java.net.SocketTimeoutException)
            } finally {
                store.change { initial }
                app.providers.remove(profile.id)
            }
        }
    }
}
