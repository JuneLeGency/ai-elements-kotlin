package dev.ai.elements.demo

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ActivityScenario
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.chat.ChatBackendException
import dev.ai.elements.core.chat.ToolApprover
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.demo.data.AgentsStore
import dev.ai.elements.demo.data.ModelFallback
import dev.ai.elements.demo.ui.SettingsPage
import dev.ai.elements.harness.runHeadless
import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.harness.runtime.FileTaskStore
import dev.ai.elements.harness.runtime.TaskRuntime
import java.net.InetAddress
import java.net.ServerSocket
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class ModelRoutingFlowTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun explicitSelectionOnlyAffectsNewAuthorizedTasks() = runBlocking<Unit> {
        ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 25_000
            val profile = ProviderProfile("routing-test", "Local", ProviderKind.OLLAMA,
                "http://127.0.0.1:${server.localPort}", "primary")
            val app = resetDemoApp(profile)
            app.leanAgent()
            val runtime = app.runtime
            val old = runtime.taskAgent
            val initial = app.agents.settings.value.fallback
            try {
                ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                    compose.onNodeWithTag("capabilities-button").performClick()
                    compose.onNodeWithTag("capabilities-manage").performClick()
                    val page = "settings-${SettingsPage.DEVICE}"
                    compose.onNodeWithTag("settings-list").performScrollToNode(hasTestTag(page))
                    compose.onNodeWithTag(page).performClick()
                    compose.onNodeWithTag("settings-page").performScrollToNode(hasTestTag("model-fallback"))
                    compose.onNodeWithTag("model-fallback").performClick()
                    compose.onNodeWithTag("fallback-model").performScrollTo().performTextReplacement("backup")
                    scenario.hideKeyboard()
                    compose.onNodeWithTag("fallback-save").assertIsNotEnabled()
                    compose.onNodeWithTag("fallback-tasks").performScrollTo().performClick()
                    compose.onNodeWithTag("fallback-consent").performScrollTo().performClick()
                    compose.onNodeWithTag("fallback-save").performClick()
                    compose.waitUntil(15_000) { app.agents.settings.value.fallback.tasks }
                }
                val saved = AgentsStore(app).settings.value.fallback
                assertEquals("backup", saved.model)
                assertFalse(app.agents.saveFallback(initial, ModelFallback()))
                val key = runtime.taskAgent
                assertNotEquals(old, key)
                assertFalse(key.contains(saved.model))
                val probe = AgentTask("task", "owner", "run", key, "hello", 1)
                assertTrue(runCatching { runtime.taskPolicy(probe.copy(agent = "scheduled:$key")) }.isFailure)
                val requests = async(Dispatchers.IO) {
                    listOf(
                        server.ollamaReply(503, "offline"),
                        server.ollamaReply(200, """{"message":{"role":"assistant","content":"finished"},"done":true}"""),
                    ).map { it.getValue("model").jsonPrimitive.content }
                }
                val store = FileTaskStore(app.cacheDir.resolve("router-${UUID.randomUUID()}.json"))
                val tasks = TaskRuntime(this, store, policy = runtime::taskPolicy, backend = runtime::taskBackend)
                val id = tasks.submit("owner", key, "hello")
                val done = withTimeout(25_000) { requireNotNull(tasks.await(id, tasks.tasks.value.single().runId)) }
                assertEquals(AgentTaskStatus.COMPLETED, done.status)
                assertEquals("finished", done.messages.last().text)
                assertEquals(1, done.attempts.size)
                assertEquals(listOf("primary", "backup"), requests.await())
                assertEquals(1, runtime.lastModelAttempt.value?.second?.candidateIndex)
                assertEquals(key, store.load().single().agent)
                assertTrue(app.agents.saveFallback(saved, ModelFallback()))
                assertTrue(runCatching { runtime.taskPolicy(probe) }.isFailure)
                assertTrue(app.agents.saveFallback(app.agents.settings.value.fallback, saved))
                assertNotEquals(key, runtime.taskAgent)
                assertTrue(runCatching { runtime.taskPolicy(probe) }.isFailure)
                assertTrue(runCatching { runtime.taskPolicy(probe.copy(agent = old)) }.isSuccess)
                val rotated = probe.copy(agent = runtime.taskAgent)
                app.providers.setApiKey(profile.id, UUID.randomUUID().toString())
                assertEquals(old, runtime.taskAgent)
                assertTrue(runCatching { runtime.taskPolicy(rotated) }.isFailure)
            } finally {
                app.providers.remove(profile.id)
                app.agents.update { it.copy(fallback = ModelFallback()) }
            }
        }
    }

    @Test fun queuedTaskCannotAcquireOrReviveAReplacedRoute() = runBlocking<Unit> {
        val profile = ProviderProfile("queued-test", "Local", ProviderKind.OLLAMA, "http://127.0.0.1:1", "primary")
        val app = resetDemoApp(profile)
        app.leanAgent()
        val runtime = app.runtime
        val release = CompletableDeferred<Unit>()
        try {
            val before = runtime.taskAgent
            app.agents.update { it.copy(fallback = ModelFallback(runtime.routeOwner(profile), "backup", tasks = true)) }
            val assigned = runtime.taskAgent
            val store = FileTaskStore(app.cacheDir.resolve("queued-${UUID.randomUUID()}.json"))
            val dispatched = mutableListOf<String>()
            val tasks = TaskRuntime(this, store, maxConcurrent = 1, policy = runtime::taskPolicy) { task, _ ->
                dispatched += task.id
                ChatBackend { flow {
                    release.await()
                    emit(ChatEvent.TextDelta("a", "done"))
                } }
            }
            val blocker = tasks.submit("owner", before, "block")
            val pending = tasks.submit("owner", assigned, "queued")
            val run = tasks.tasks.value.single { it.id == pending }.runId
            app.agents.update { it.copy(fallback = it.fallback.copy(model = "different")) }
            release.complete(Unit)
            val done = withTimeout(10_000) { requireNotNull(tasks.await(pending, run)) }
            assertEquals("POLICY", done.attempts.single().failure)
            assertEquals(listOf(blocker), dispatched)
            assertEquals(assigned, store.load().single { it.id == pending }.agent)
        } finally {
            release.complete(Unit)
            app.providers.remove(profile.id)
            app.agents.update { it.copy(fallback = ModelFallback()) }
        }
    }

    @Test fun disablingRouteBeforeRejectionStopsTheNextDispatch() = runBlocking<Unit> {
        ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 20_000
            val profile = ProviderProfile("revoke-test", "Local", ProviderKind.OLLAMA,
                "http://127.0.0.1:${server.localPort}", "primary")
            val app = resetDemoApp(profile)
            app.leanAgent()
            val runtime = app.runtime
            try {
                val old = runtime.taskAgent
                app.agents.update { it.copy(fallback = ModelFallback(runtime.routeOwner(profile), "backup")) }
                assertEquals(old, runtime.taskAgent)
                val request = async(Dispatchers.IO) {
                    server.ollamaReply(429, "private-upstream") {
                        app.agents.update { it.copy(fallback = ModelFallback()) }
                    }
                }
                val error = runCatching { runHeadless(runtime.backend(ToolApprover.AlwaysApprove), "hello") }.exceptionOrNull()
                assertTrue(error is ChatBackendException && "authorization" in error.message.orEmpty())
                assertEquals("primary", request.await().getValue("model").jsonPrimitive.content)
                server.soTimeout = 300
                assertTrue(runCatching { server.accept().close() }.exceptionOrNull() is java.net.SocketTimeoutException)
            } finally {
                app.providers.remove(profile.id)
                app.agents.update { it.copy(fallback = ModelFallback()) }
            }
        }
    }
}
