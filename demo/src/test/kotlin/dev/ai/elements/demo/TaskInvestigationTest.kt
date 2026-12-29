package dev.ai.elements.demo

import dev.ai.elements.core.agent.AskUser
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.TextPart
import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.harness.runtime.TaskDependencies
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class TaskInvestigationTest {
    private val draft = ChatEvent.TextDelta("guess", "No evidence")
    private val ask = ChatEvent.ToolInputAvailable("q", AskUser.TOOL_NAME, "{}")
    private val reminder = ChatEvent.ToolOutput("q", CHECK_REPORTS)
    private val usage = ChatEvent.Usage(15, 3)
    private val answer = ChatEvent.TextDelta("final", "Confirmed")

    private fun collect(events: List<ChatEvent>) = runBlocking {
        ChatBackend { events.asFlow() }.reviewFirstQuestion().stream(emptyList()).toList()
    }

    @Test fun suppressOnlyRejectedQuestionAndItsPrematureClaim() {
        val read = ChatEvent.ToolInputAvailable("read", "read_task_result", "{}")
        val later = listOf(read, ChatEvent.ToolOutput("read", "receipt"), ask,
            ChatEvent.ToolOutput("q", "answer"), answer, ChatEvent.Finish)
        val before = listOf(draft, ChatEvent.TextEnd("guess"), usage,
            ChatEvent.ToolInputStart("q", AskUser.TOOL_NAME), ChatEvent.ToolInputDelta("q", "{}"), ask, reminder)
        assertEquals(listOf(usage) + later, collect(before + later))
    }

    @Test fun ordinaryAnswersAndUnrelatedEventsSurvive() {
        for (events in listOf(listOf(draft), listOf(draft, ChatEvent.Finish),
            listOf(draft, ask, reminder.copy(id = "other")), listOf(draft, ask, ChatEvent.ToolError("q", "error")),
            listOf(draft, ask, ChatEvent.ToolOutput("q", "answer"), answer),
            listOf(draft, ask.copy(name = "other"), reminder), listOf(draft, ChatEvent.Error("offline")))) {
            assertEquals(events, collect(events))
        }
    }

    @Test fun comparisonRequiresBothOriginalPermittedRuns() {
        fun task(id: String, time: Long) = AgentTask(id, "room", "run$id", "worker", "task", time,
            AgentTaskStatus.COMPLETED, listOf(Message("m", Role.ASSISTANT, listOf(TextPart("t", "x".repeat(700))))))
        val a = task("a", 1)
        val b = task("b", 2)
        val join = task("c", 3).copy(agent = "worker" + TaskDependencies.capture("room", listOf(a, b)).routeSuffix())
        val rows = listOf(a, b, join)
        assertTrue(pendingComparison(rows) { true })
        assertFalse(pendingComparison(rows) { it.id != "a" })
        assertFalse(pendingComparison(listOf(a.copy(runId = "changed"), b, join)) { true })
        assertFalse(pendingComparison(listOf(a, b.copy(conversationId = "other"), join)) { true })
        assertFalse(pendingComparison(rows + task("d", 4)) { true })
    }
}
