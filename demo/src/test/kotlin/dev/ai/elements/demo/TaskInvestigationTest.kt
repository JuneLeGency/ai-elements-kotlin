package dev.ai.elements.demo

import dev.ai.elements.core.agent.AskUser
import dev.ai.elements.harness.runtime.TaskRouter
import dev.ai.elements.harness.runtime.TaskRuntime
import dev.ai.elements.harness.runtime.TaskStore
import dev.ai.elements.core.agent.runTool
import dev.ai.elements.core.chat.InputRequest
import dev.ai.elements.core.chat.InputResponse
import dev.ai.elements.core.chat.ToolApprover
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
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

    @Test fun deliveredInvestigationExcludesProseBeforeTheFormButKeepsTheTrace() {
        val question = dev.ai.elements.core.model.ToolPart("q", AskUser.TOOL_NAME,
            dev.ai.elements.core.model.ToolState.OUTPUT_AVAILABLE, "{}", output = "choice")
        val reply = Message("m", Role.ASSISTANT, listOf(TextPart("start", "preliminary"), question, TextPart("end", "42")))
        assertEquals("42", reply.investigationAnswer())
        assertTrue("preliminary" in reply.text)
        assertTrue(reply.copy(parts = reply.parts.dropLast(1)).investigationAnswer().isEmpty())
    }

    @Test fun ordinaryAnswersAndUnrelatedEventsSurvive() {
        for (events in listOf(listOf(draft), listOf(draft, ChatEvent.Finish),
            listOf(draft, ask, reminder.copy(id = "other")), listOf(draft, ask, ChatEvent.ToolError("q", "error")),
            listOf(draft, ask, ChatEvent.ToolOutput("q", "answer"), answer),
            listOf(draft, ask.copy(name = "other"), reminder), listOf(draft, ChatEvent.Error("offline")))) {
            assertEquals(events, collect(events))
        }
    }

    @Test fun firstValidQuestionAfterEveryReadReachesTheUserExactlyOnce() = runBlocking<Unit> {
        val store = object : TaskStore {
            override suspend fun load() = emptyList<AgentTask>()
            override suspend fun save(tasks: List<AgentTask>) = Unit
        }
        val runtime = TaskRuntime(this, store) { task, _ ->
            ChatBackend { flow { emit(ChatEvent.TextDelta("a", "original-${task.goal}")) } }
        }
        val router = TaskRouter(runtime)
        val tasks = listOf("a", "b").map { router.dispatch("room", "worker", it, 5000) }
        val plan = TaskDependencies.capture("room", tasks)
        var secondGranted = false
        val source = pinnedReportReader(router.resultReader("room") {
            it.id == tasks.first().id || secondGranted
        }, plan.required)
        val args = Json.parseToJsonElement(
            """{"questions":[{"header":"Source","question":"Which?","options":[{"label":"A"},{"label":"B"}]}]}""",
        ).jsonObject
        val tools = taskInvestigation(source, requiredResultsRead = { router.hasReadResults(plan) }) { true }.tools()
        val read = tools.single { it.name == source.name }
        var forms = 0
        val approver = object : ToolApprover {
            override suspend fun approve(toolCallId: String) = false
            override suspend fun input(request: InputRequest): InputResponse {
                forms++
                return InputResponse.Decline
            }
        }
        var call = 0
        suspend fun attempt(): String {
            var reply = ""
            flow<ChatEvent> {
                reply = runTool(tools, approver, "ask-${++call}", AskUser.TOOL_NAME, args.toString())
            }.toList()
            return reply
        }
        val backend = ChatBackend { flow {
            suspend fun consult(index: Int) = read.execute(JsonObject(mapOf("source" to JsonPrimitive(index))))
            assertTrue("original-a" in consult(1))
            assertFalse("original-a" in consult(1))
            assertEquals(CHECK_REQUIRED_REPORTS, attempt())
            assertFalse("original-b" in consult(2))
            assertEquals(CHECK_REQUIRED_REPORTS, attempt())
            secondGranted = true
            assertTrue("original-b" in consult(2))
            val question = tools.single { it.name == AskUser.TOOL_NAME }
            assertTrue(runCatching { question.execute(JsonObject(emptyMap())) }.isFailure)
            assertEquals(0, forms)
            assertEquals(AskUser.DECLINED, attempt())
            assertTrue(attempt().startsWith("No further question"))
            assertEquals(1, forms)
            emit(ChatEvent.Finish)
        } }
        router.withRequiredResults(plan, backend) { true }.stream(
            listOf(Message("m", Role.USER, listOf(TextPart("p", "compare")))),
        ).toList()
        val ordinary = taskInvestigation(source) { false }.tools().single { it.name == AskUser.TOOL_NAME }
        assertEquals(AskUser.DECLINED, ordinary.execute(args))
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
