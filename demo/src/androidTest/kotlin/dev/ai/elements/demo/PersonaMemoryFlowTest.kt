package dev.ai.elements.demo

import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.ToolApprover
import dev.ai.elements.core.chat.ToolDecision
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.model.ToolState
import dev.ai.elements.demo.data.SubAgentDef
import dev.ai.elements.harness.runHeadless
import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.harness.runtime.FileTaskStore
import dev.ai.elements.harness.runtime.TaskRuntime
import java.net.InetAddress
import java.net.ServerSocket
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Test

class PersonaMemoryFlowTest {
    private val answer = """{"message":{"role":"assistant","content":"ok"},"done":true}"""
    private fun JsonObject.system() = getValue("messages").jsonArray.first().jsonObject.getValue("content").jsonPrimitive.content

    private fun ServerSocket.demo(): DemoApplication {
        soTimeout = 15_000
        val profile = ProviderProfile("memory-test", "Local", ProviderKind.OLLAMA, "http://127.0.0.1:$localPort",
            "primary", systemPrompt = "Speak in short sentences.")
        val app = resetDemoApp(profile)
        app.leanAgent()
        app.agents.update { it.copy(memory = true) }
        return app
    }

    @Test fun profileInstructionsAndLocalRoleAreAppliedAtTheirOwnScope() = runBlocking<Unit> {
        ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).use { server ->
            val app = server.demo()
            try {
                val editor = SubAgentDef("editor", "editor", "Edit the answer", "Preserve proper names.")
                app.agents.update { it.copy(subAgents = listOf(editor)) }
                val requests = async(Dispatchers.IO) {
                    val ask = """{"message":{"role":"assistant","tool_calls":[{"id":"a","function":{"name":"delegate_task","arguments":{"agent_name":"editor","task":"Edit"}}}]},"done":true}"""
                    listOf(server.ollamaReply(200, ask), server.ollamaReply(200, answer), server.ollamaReply(200, answer))
                }
                withTimeout(20_000) { runHeadless(app.runtime.backend(ToolApprover { false }), "Please edit") }
                val prompts = requests.await().map { it.system() }
                assertTrue(prompts.all { "Speak in short sentences." in it })
                assertEquals(listOf(false, true, false), prompts.map { "Preserve proper names." in it })
            } finally {
                app.providers.remove("memory-test")
            }
        }
    }

    @Test fun onlyTheOriginalTaskSeesApprovedMemoryAfterReopening() = runBlocking<Unit> {
        ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).use { server ->
            val app = server.demo()
            val file = app.cacheDir.resolve("memory-${UUID.randomUUID()}.json")
            fun runtime() = TaskRuntime(this, FileTaskStore(file), policy = app.runtime::taskPolicy, backend = app.runtime::taskBackend)
            val first = runtime()
            val reopened = runtime()
            val parent = UUID.randomUUID().toString()
            val note = "fixture-${UUID.randomUUID()}"
            val write = """{"message":{"role":"assistant","tool_calls":[{"id":"save","function":{"name":"write_memory","arguments":{"content":"$note"}}}]},"done":true}"""
            suspend fun TaskRuntime.end(id: String): AgentTask = withTimeout(15_000) {
                requireNotNull(await(id, tasks.value.single { it.id == id }.runId))
            }
            try {
                val requests = async(Dispatchers.IO) {
                    listOf(server.ollamaReply(200, write), server.ollamaReply(200, answer),
                        server.ollamaReply(200, answer), server.ollamaReply(200, answer))
                }
                val key = app.runtime.taskAgent
                val id = first.submit(parent, key, "remember a task preference")
                val pending = withTimeout(10_000) {
                    first.tasks.first { it.single().status == AgentTaskStatus.WAITING_APPROVAL }.single()
                }
                assertTrue(first.decide(id, pending.runId, "save", ToolDecision(true)))
                assertEquals(AgentTaskStatus.COMPLETED, first.end(id).status)
                reopened.restore()
                assertTrue(reopened.followUp(id, pending.runId, "show the preference"))
                assertEquals(AgentTaskStatus.COMPLETED, reopened.end(id).status)
                val other = reopened.submit(parent, key, "new task")
                assertEquals(AgentTaskStatus.COMPLETED, reopened.end(other).status)
                val prompts = requests.await().map { it.system() }
                assertEquals(listOf(false, false, true, false), prompts.map { note in it })
            } finally {
                app.runtime.clearTaskData(reopened.tasks.value.ifEmpty { first.tasks.value })
                app.providers.remove("memory-test")
            }
        }
    }

    @Test fun disablingAndReenablingMemoryCannotReviveAPendingApproval() = runBlocking<Unit> {
        ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).use { server ->
            val app = server.demo()
            val tasks = TaskRuntime(this, FileTaskStore(app.cacheDir.resolve("revoke-${UUID.randomUUID()}.json")),
                policy = app.runtime::taskPolicy, backend = app.runtime::taskBackend)
            try {
                val request = async(Dispatchers.IO) {
                    server.ollamaReply(200, """{"message":{"role":"assistant","tool_calls":[{"id":"save","function":{"name":"write_memory","arguments":{"content":"blocked"}}}]},"done":true}""")
                }
                val id = tasks.submit("chat", app.runtime.taskAgent, "remember")
                val pending = withTimeout(10_000) {
                    // Revoke after both the producer and the visible approval have reached the wait.
                    tasks.tasks.first { list ->
                        val task = list.single()
                        task.status == AgentTaskStatus.WAITING_APPROVAL &&
                            task.messages.last().parts.filterIsInstance<ToolPart>().any { it.state == ToolState.APPROVAL_REQUESTED }
                    }.single()
                }
                request.await()
                app.agents.update { it.copy(memory = false) }
                app.agents.update { it.copy(memory = true) }
                assertTrue(tasks.decide(id, pending.runId, "save", ToolDecision(true)))
                val end = withTimeout(10_000) { requireNotNull(tasks.await(id, pending.runId)) }
                assertEquals("TOOL_NOT_ALLOWED", end.attempts.single().failure)
                server.soTimeout = 300
                assertTrue(runCatching { server.accept().close() }.exceptionOrNull() is java.net.SocketTimeoutException)
            } finally {
                app.runtime.clearTaskData(tasks.tasks.value)
                app.providers.remove("memory-test")
            }
        }
    }
}
