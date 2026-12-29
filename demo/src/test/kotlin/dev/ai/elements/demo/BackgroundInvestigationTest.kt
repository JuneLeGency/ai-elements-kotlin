package dev.ai.elements.demo

import dev.ai.elements.core.agent.AgentTool
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.ToolApprover
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.model.ToolState
import dev.ai.elements.harness.runtime.AgentTask
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.demo.data.CapabilitySettings
import dev.ai.elements.demo.data.ResearchSettings
import dev.ai.elements.demo.data.SearchSettings
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import dev.ai.elements.harness.runtime.TaskDependency
import org.junit.Assert.*
import org.junit.Test

class BackgroundInvestigationTest {
    private val profile = ProviderProfile("p", "model", ProviderKind.OPENAI, "https://example.org/v1", "m", useTools = true)
    private val configured = CapabilitySettings(
        workspaceFiles = true, workspaceRevision = "files",
        research = ResearchSettings(web = true, guides = true, tasks = true, revision = "research"),
        search = SearchSettings(enabled = true, tasks = true, revision = "search"),
    )

    @Test fun explicitSelectionPinsReadPermissionsAndNeverEnablesRestart() {
        val basic = investigationReads(profile, configured, false)
        assertEquals(setOf("read_task_result", "ask_user_question"), basic.policy().allowedTools)
        assertFalse(basic.policy().allowLocalRestart)
        val full = investigationReads(profile, configured, true)
        assertEquals(setOf("read_file", "search_knowledge", "web_fetch", "web_search"), full.names)
        assertNotEquals(full, investigationReads(profile, configured.copy(workspaceRevision = "new"), true))
        assertNotEquals(full, investigationReads(profile, configured.copy(research = configured.research.copy(revision = "new")), true))
        assertFalse("web_search" in investigationReads(profile, configured.copy(search = configured.search.copy(tasks = false)), true).names)
        assertThrows(IllegalArgumentException::class.java) { investigationReads(profile.copy(useTools = false), configured, true) }
    }

    @Test fun selectedReportCannotBeReboundByTheModelOrByListMutation() = runBlocking {
        val refs = mutableListOf(TaskDependency("a", "first"), TaskDependency("b", "second"))
        val observed = mutableListOf<JsonObject>()
        val reader = pinnedReportReader(object : AgentTool {
            override val name = "read_task_result"
            override val description = name
            override val parameters = JsonObject(emptyMap())
            override suspend fun execute(arguments: JsonObject): String {
                observed += arguments
                return "receipt"
            }
        }, refs)
        refs.reverse()
        val first = mapOf("source" to JsonPrimitive(1))
        reader.execute(JsonObject(first))
        reader.execute(JsonObject(mapOf("source" to JsonPrimitive(2))))
        for (bad in listOf(first + ("runId" to JsonPrimitive("other")), mapOf("source" to JsonPrimitive(3)),
            mapOf("source" to JsonPrimitive("1")))) {
            assertTrue(runCatching { reader.execute(JsonObject(bad)) }.isFailure)
        }
        assertEquals(listOf("first", "second").map(::JsonPrimitive), observed.map { it["runId"] })
        assertEquals(listOf("a", "b").map(::JsonPrimitive), observed.map { it["taskId"] })
    }

    @Test fun approvalRequiresTheSameLiveInvocationWithArguments() = runBlocking {
        val task = AgentTask("id", "room", "run", "agent", "goal", 1, AgentTaskStatus.RUNNING)
        val rows = MutableStateFlow(listOf(task))
        var calls = 0
        val gate = investigationApprover(task, rows, ToolApprover { calls++; true })
        val first = async(start = CoroutineStart.UNDISPATCHED) { gate.approve("call") }
        assertFalse(first.isCompleted)
        val part = ToolPart("call", "read_file", ToolState.APPROVAL_REQUESTED, """{"path":"test.txt"}""")
        val populated = task.copy(messages = listOf(Message("m", Role.ASSISTANT, listOf(part))))
        rows.value = listOf(populated)
        assertTrue(first.await())
        val stale = async(start = CoroutineStart.UNDISPATCHED) { gate.approve("other") }
        assertFalse(stale.isCompleted)
        rows.value = listOf(populated.copy(runId = "replaced"))
        assertFalse(stale.await())
        assertEquals(1, calls)
    }

    @Test fun networkAndFilesAlwaysNeedApproval() {
        fun tool(name: String) = object : AgentTool {
            override val name = name
            override val description = name
            override val parameters = JsonObject(emptyMap())
            override suspend fun execute(arguments: JsonObject) = error("not executed")
        }
        for (name in listOf("read_file", "web_search", "web_fetch")) assertTrue(investigationTool(tool(name)).requiresApproval)
        assertFalse(investigationTool(tool("search_knowledge")).requiresApproval)
        assertThrows(IllegalArgumentException::class.java) { investigationTool(tool("write_file")) }
    }
}
