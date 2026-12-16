package dev.ai.elements.demo

import android.content.Context
import android.content.ContextWrapper
import androidx.test.core.app.ApplicationProvider
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ActivityScenario
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.ToolApprover
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.demo.data.Detail
import dev.ai.elements.demo.data.ModelFallback
import dev.ai.elements.demo.data.SubAgentDef
import dev.ai.elements.demo.data.UserDetail
import dev.ai.elements.demo.data.UserProfileStore
import dev.ai.elements.demo.ui.SettingsPage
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
class UserProfileFlowTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val answer = """{"message":{"role":"assistant","content":"ok"},"done":true}"""
    private val deny = ToolApprover { false }
    private fun profile(port: Int) = ProviderProfile(UUID.randomUUID().toString(), "Fixture", ProviderKind.OLLAMA,
        "http://127.0.0.1:$port", "primary", systemPrompt = "Keep host rules.")
    private fun JsonObject.system() = getValue("messages").jsonArray.first().jsonObject.getValue("content").jsonPrimitive.content
    private fun UserProfileStore.current() = requireNotNull(state.value)
    private suspend fun UserProfileStore.edit(owner: String, fields: Map<Detail, UserDetail>) =
        assertTrue(save(current(), owner, fields) { true })

    @Test fun staleEditorsAndClearingAcrossCredentialRevisions() = runBlocking<Unit> {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val file = "test-user-${UUID.randomUUID()}"
        val isolated = object : ContextWrapper(app) {
            override fun getSharedPreferences(name: String, mode: Int) = app.getSharedPreferences(file, mode)
        }
        try {
            val store = UserProfileStore(isolated)
            val fields = mapOf(Detail.NAME to UserDetail("Secret", tasks = true))
            store.edit("old", fields)
            val stale = store.current()
            assertFalse(store.save(stale, "wrong", fields) { false })
            store.edit("new", fields)
            assertFalse(store.eraseAll(stale))
            val recent = store.current()
            assertEquals(2, recent.records.size)
            assertTrue(store.eraseAll(recent))
            assertFalse(store.save(recent, "old", fields) { true })
            assertTrue(UserProfileStore(isolated).current().records.isEmpty())
        } finally {
            app.deleteSharedPreferences(file)
        }
    }

    @Test fun confirmCorrectUnshareAndRemove() = runBlocking<Unit> {
        val model = profile(1)
        val app = resetDemoApp(model)
        app.leanAgent()
        val store = app.runtime.userProfiles
        val key = app.runtime.userOwner(model)
        val before = store.current()
        val settings = app.agents.settings.value
        val original = app.runtime.taskAgent
        try {
            ActivityScenario.launch(MainActivity::class.java).use { screen ->
                fun click(tag: String) {
                    compose.waitUntilAtLeastOneExists(hasTestTag(tag), 12000)
                    compose.onNodeWithTag(tag).performClick()
                }
                fun editor() {
                    compose.onNodeWithTag("settings-page").performScrollToNode(hasTestTag("user-profile-settings"))
                    click("user-profile-settings")
                }
                fun fill(value: String) {
                    compose.onNodeWithTag("user-profile-NAME").performScrollTo().performTextReplacement(value)
                    screen.hideKeyboard()
                }
                fun save() {
                    val old = store.current().revision
                    click("user-profile-save")
                    compose.waitUntil(12000) { store.current().revision != old }
                    compose.waitUntilDoesNotExist(hasTestTag("user-profile-save"), 12000)
                }
                click("capabilities-button")
                click("capabilities-manage")
                val page = "settings-${SettingsPage.DEVICE}"
                compose.onNodeWithTag("settings-list").performScrollToNode(hasTestTag(page))
                click(page)
                editor()
                fill("Ada")
                assertNull(store.current().records[key])
                save()
                assertNull(store.current().records.getValue(key).confirmed(false))
                editor()
                click("user-profile-NAME-chat")
                save()
                val first = store.current().records.getValue(key)
                assertEquals("Ada", first.confirmed(false)!!.preferredName)
                assertNull(first.confirmed(true))
                assertEquals(original, app.runtime.taskAgent)
                editor()
                compose.onNodeWithTag("user-profile-NAME-chat").assertIsOn()
                fill("Tess")
                save()
                val current = UserProfileStore(app).current().records.getValue(key)
                assertEquals("Tess", current.confirmed(false)!!.preferredName)
                assertNotEquals(first.chatRevision, current.chatRevision)
                assertFalse(store.save(before, key, emptyMap()) { true })
                editor()
                click("user-profile-NAME-chat")
                save()
                assertNull(store.current().records.getValue(key).chatRevision)
                editor()
                fill("")
                save()
                assertFalse(key in UserProfileStore(app).current().records)
                assertEquals(settings, app.agents.settings.value)
            }
        } finally {
            store.edit(key, emptyMap())
            app.providers.remove(model.id)
        }
    }

    @Test fun onlyAuthorizedFieldsReachTheirRecipientAndOldTasksCannotRefresh() = runBlocking<Unit> {
        ServerSocket(0, 10, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 15000
            val model = profile(server.localPort)
            val app = resetDemoApp(model)
            app.leanAgent()
            val runtime = app.runtime
            val store = runtime.userProfiles
            val owner = runtime.userOwner(model)
            val legacy = runtime.taskAgent
            val file = app.cacheDir.resolve("profile-${UUID.randomUUID()}.json")
            fun tasks() = TaskRuntime(this, FileTaskStore(file), policy = runtime::taskPolicy, backend = runtime::taskBackend)
            val fields = mapOf(Detail.NAME to UserDetail("ChatOnly", chat = true),
                Detail.LANGUAGE to UserDetail("TaskOnly", tasks = true),
                Detail.HABITS to UserDetail("NeverSent"))
            try {
                store.edit(owner, fields)
                val pinned = runtime.taskAgent
                assertTrue("/user:" in pinned && "TaskOnly" !in pinned)
                val probe = AgentTask("test", "chat", "one", legacy, "hello", 0)
                assertEquals(runtime.taskPolicy(probe), runtime.taskPolicy(probe.copy(agent = pinned)))
                assertTrue(runCatching { runtime.taskPolicy(probe.copy(agent = "scheduled:$pinned")) }.isFailure)
                val replies = async(Dispatchers.IO) { List(4) { server.ollamaReply(200, answer) } }
                runHeadless(runtime.backend(deny), "hello")
                val first = tasks()
                suspend fun TaskRuntime.submitAndWait(target: String): AgentTask {
                    val id = submit("chat", target, "hello")
                    val run = tasks.value.single { it.id == id }.runId
                    return withTimeout(10000) { requireNotNull(await(id, run)) }
                }
                assertEquals(AgentTaskStatus.COMPLETED, first.submitAndWait(legacy).status)
                val completed = first.submitAndWait(pinned)
                assertEquals(AgentTaskStatus.COMPLETED, completed.status)
                assertFalse(file.readText().contains("TaskOnly"))
                store.edit(owner, fields + (Detail.LANGUAGE to UserDetail("Corrected", tasks = true)))
                val restored = tasks()
                restored.restore()
                assertTrue(runCatching { runtime.taskPolicy(completed) }.isFailure)
                assertEquals(AgentTaskStatus.COMPLETED, restored.submitAndWait(runtime.taskAgent).status)
                val inputs = replies.await().map { it.system() }
                assertEquals(listOf(true, false, false, false), inputs.map { "ChatOnly" in it })
                assertEquals(listOf(false, false, true, false), inputs.map { "TaskOnly" in it })
                assertEquals(listOf(false, false, false, true), inputs.map { "Corrected" in it })
                assertTrue(inputs.all { "NeverSent" !in it })
                store.edit(owner, emptyMap())
                store.edit(owner, fields)
                assertNotEquals(pinned, runtime.taskAgent)
                app.providers.setApiKey(model.id, "")
                assertNotEquals(owner, runtime.userOwner(model))
                assertEquals(legacy, runtime.taskAgent)
                assertTrue(runCatching { runtime.taskPolicy(completed) }.isFailure)
            } finally {
                store.edit(owner, emptyMap())
                app.providers.remove(model.id)
                file.delete()
            }
        }
    }

    @Test fun childBackupAndOtherConnectionReceiveNoUserFields() = runBlocking<Unit> {
        ServerSocket(0, 8, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 15000
            val a = profile(server.localPort)
            val b = profile(server.localPort)
            val app = resetDemoApp(a)
            app.leanAgent()
            app.providers.upsert(b)
            val runtime = app.runtime
            val owner = runtime.userOwner(a)
            val store = runtime.userProfiles
            try {
                store.edit(owner, mapOf(Detail.NAME to UserDetail("ParentOnly", chat = true)))
                app.agents.update { it.copy(subAgents = listOf(SubAgentDef("editor", "editor", "Edit", "Review"))) }
                val delegate = """{"message":{"tool_calls":[{"id":"a","function":{"name":"delegate_task","arguments":{"agent_name":"editor","task":"Edit"}}}]},"done":true}"""
                val requests = async(Dispatchers.IO) {
                    listOf(server.ollamaReply(200, delegate)) + List(4) { server.ollamaReply(200, answer) }
                }
                runHeadless(runtime.backend(deny), "chat")
                app.providers.select(b.id)
                runHeadless(runtime.backend(deny), "other")
                app.providers.select(a.id)
                app.agents.update { it.copy(fallback = ModelFallback(runtime.routeOwner(a), "secondary", revision = "v")) }
                runHeadless(runtime.backend(deny), "route")
                assertEquals(listOf(true, false, true, false, false), requests.await().map { "ParentOnly" in it.system() })
            } finally {
                store.edit(owner, emptyMap())
                app.providers.remove(a.id)
                app.providers.remove(b.id)
            }
        }
    }

    @Test fun clearingDuringARequestPreventsTheNextExchange() = runBlocking<Unit> {
        ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 12000
            val profile = profile(server.localPort)
            val app = resetDemoApp(profile)
            app.leanAgent()
            val store = app.runtime.userProfiles
            val key = app.runtime.userOwner(profile)
            try {
                store.edit(key, mapOf(Detail.NAME to UserDetail("FirstOnly", chat = true)))
                val request = async(Dispatchers.IO) {
                    val call = """{"message":{"tool_calls":[{"id":"c","function":{"name":"calculate","arguments":{"expression":"7+8"}}}]},"done":true}"""
                    server.ollamaReply(200, call) { runBlocking { store.edit(key, emptyMap()) } }
                }
                val stopped = runCatching { withTimeout(6000) { runHeadless(app.runtime.backend(deny), "test") } }
                assertTrue("FirstOnly" in request.await().system())
                assertTrue(stopped.isFailure)
                server.soTimeout = 400
                assertTrue(runCatching { server.accept().close() }.exceptionOrNull() is java.net.SocketTimeoutException)
            } finally {
                store.edit(key, emptyMap())
                app.providers.remove(profile.id)
            }
        }
    }
}
