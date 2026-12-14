package dev.ai.elements.harness.runtime

import dev.ai.elements.core.agent.runTool
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.TextPart
import dev.ai.elements.harness.AgentHarness
import dev.ai.elements.harness.ConversationSearch
import dev.ai.elements.harness.HistoryScope
import dev.ai.elements.harness.HistoryWindow
import dev.ai.elements.harness.ModelBinding
import dev.ai.elements.harness.withHistoryWindow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.*
import org.junit.Test

class ConversationSearchTaskTest {
    private fun pair(name: String) = listOf(
        Message("u-$name", Role.USER, listOf(TextPart("q", "keyword $name"))),
        Message("a-$name", Role.ASSISTANT, listOf(TextPart("t", "response $name"))),
    )
    private fun attempt(name: String, status: AgentTaskStatus = AgentTaskStatus.COMPLETED) =
        TaskAttempt(name, status, 1, reportMessageId = "a-$name")

    @Test fun taskProjectionRejectsUnverifiedAttemptsAndPreRecoveryTurns() = runBlocking<Unit> {
        val task = AgentTask(
            "one", "parent", "active", "agent", "goal", 1,
            messages = pair("original") + pair("failed") + pair("ok") + pair("active"),
            attempts = listOf(attempt("original"), attempt("failed", AgentTaskStatus.FAILED),
                attempt("ok"), attempt("active", AgentTaskStatus.RUNNING)),
            historyStart = 2, followUps = listOf("keyword pending"),
        )
        assertTrue(task.copy(attempts = emptyList()).historyTurns("account").isEmpty())
        assertTrue(task.copy(historyStart = -1).historyTurns("account").isEmpty())
        assertTrue(task.copy(messages = task.messages + pair("ok")).historyTurns("account").isEmpty())
        val mixed = task.historyTurns("account") +
            task.copy(id = "two", messages = pair("other"), historyStart = 0, attempts = listOf(attempt("other"))).historyTurns("account")
        val result = ConversationSearch(HistoryScope("account", "parent", "one"), { true }) { mixed }
            .tools().single().execute(JsonObject(mapOf("query" to JsonPrimitive("keyword"))))
        assertEquals("Earlier user: keyword ok", result)
    }

    @Test fun completedTurnOutsideModelWindowCanBeRecalledWithoutRestoringTheTranscript() = runBlocking<Unit> {
        var saved = emptyList<AgentTask>()
        val store = object : TaskStore {
            override suspend fun load() = saved
            override suspend fun save(tasks: List<AgentTask>) { saved = tasks }
        }
        val model = ModelBinding { tools, _, approver ->
            ChatBackend { messages -> flow {
                assertEquals(1, messages.size)
                val text = if (messages.last().text == "recall") {
                    runTool(tools, approver, "lookup", ConversationSearch.TOOL_NAME, """{"query":"ticket"}""")
                } else "done"
                emit(ChatEvent.TextDelta("reply", text))
            } }
        }.withHistoryWindow(HistoryWindow(1, preserveFirstTurn = false))
        fun runtime() = TaskRuntime(this, store, policy = {
            TaskPolicy(allowedTools = setOf(ConversationSearch.TOOL_NAME), maxTaskToolCalls = 1)
        }) { task, approver ->
            val search = ConversationSearch(HistoryScope("owner", task.conversationId, task.id), { true },
                requiresApproval = false) { task.historyTurns("owner") }
            AgentHarness(model, capabilities = {
                selectedCapabilities(setOf("recall"), mapOf("recall" to { search }))
            }).backend(approver)
        }
        val original = runtime()
        val id = original.submit("chat", "agent", "ticket 451")
        suspend fun TaskRuntime.waitForRun() = withTimeout(10_000) {
            requireNotNull(await(id, tasks.value.single().runId))
        }
        val first = original.waitForRun()
        val restored = runtime()
        restored.restore()
        assertTrue(restored.followUp(id, first.runId, "recall"))
        val reply = restored.waitForRun()
        assertEquals("Earlier user: ticket 451", reply.messages.last().text)
        assertEquals(1, reply.attempts.last().toolCalls)
        assertEquals(4, saved.single().messages.size)
        assertTrue(restored.followUp(id, reply.runId, "recall"))
        assertEquals("TOOL_LIMIT", restored.waitForRun().attempts.last().failure)
    }
}
