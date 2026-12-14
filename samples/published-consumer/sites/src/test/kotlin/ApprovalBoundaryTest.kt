package dev.ai.elements.samples.sites

import dev.ai.elements.core.agent.AgentTool
import dev.ai.elements.core.agent.StaticCapability
import dev.ai.elements.core.agent.collectTools
import dev.ai.elements.core.agent.runTool
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.chat.ToolDecision
import dev.ai.elements.harness.runtime.FileTaskStore
import dev.ai.elements.harness.runtime.TaskRuntime
import dev.ai.elements.harness.runtime.selectedCapabilities
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ApprovalBoundaryTest {
    @get:Rule val directory = TemporaryFolder()

    @Test fun onlyCurrentRequestAndFinalValidatedArgumentsCanWriteOnce() = runBlocking<Unit> {
        val site = Site("source", "original", "ref")
        val registry = Registry(6).apply { add(site) }
        val applied = mutableSetOf<String>()
        var revision = 1
        var writes = 0
        val runtime = TaskRuntime(this, FileTaskStore(directory.root.resolve("state"))) { task, approver ->
            val bound = registry.resolve(task.agent)
            val expected = revision
            val mutation = object : AgentTool {
                override val name = "acknowledge"
                override val description = name
                override val requiresApproval = true
                override val parameters = JsonObject(emptyMap())
                override suspend fun execute(arguments: JsonObject): String = synchronized(registry) {
                    // The host owns this transaction. Never derive ownership from edited arguments.
                    check(registry.valid(bound) && revision == expected)
                    require(arguments == buildJsonObject { put("confirmed", true) })
                    if (applied.add(task.id)) {
                        writes++
                        revision++
                    }
                    "recorded"
                }
            }
            ChatBackend { flow {
                val groups = selectedCapabilities(setOf("write"), mapOf("write" to {
                    StaticCapability(tools = listOf(mutation))
                })) { registry.valid(bound) }
                runTool(collectTools(groups), approver, "same", mutation.name, "{}")
                emit(ChatEvent.TextDelta("t", "done"))
            } }
        }
        val id = runtime.submit("site", site.ticket, "review")
        suspend fun waiting() = withTimeout(5000) {
            runtime.tasks.first { it.single().status == AgentTaskStatus.WAITING_APPROVAL }.single().runId
        }
        val previous = waiting()
        val edited = ToolDecision(true, editedInput = buildJsonObject { put("confirmed", true); put("target", "B") })
        val valid = ToolDecision(true, editedInput = buildJsonObject { put("confirmed", true) })
        assertTrue(runtime.decide(id, previous, "same", edited))
        runtime.await(id, previous)
        assertEquals(0, writes)
        assertTrue(runtime.followUp(id, previous, "again"))
        val next = waiting()
        assertFalse(runtime.decide(id, previous, "same", valid))
        assertTrue(runtime.decide(id, next, "same", valid))
        assertFalse(runtime.decide(id, next, "same", valid))
        runtime.await(id, next)
        assertEquals(1, writes)
        assertTrue(runtime.followUp(id, next, "changed"))
        val changed = waiting()
        synchronized(registry) { revision++ }
        assertTrue(runtime.decide(id, changed, "same", valid))
        runtime.await(id, changed)
        assertEquals(1, writes)
        val old = runtime.submit("site", site.ticket, "late")
        val oldRun = withTimeout(5000) {
            runtime.tasks.first { tasks -> tasks.any { it.id == old && it.status == AgentTaskStatus.WAITING_APPROVAL } }
                .single { it.id == old }.runId
        }
        registry.remove(site.ticket)
        runtime.decide(old, oldRun, "same", valid)
        assertEquals(AgentTaskStatus.FAILED, runtime.await(old, oldRun)?.status)
        assertEquals(1, writes)
    }
}
