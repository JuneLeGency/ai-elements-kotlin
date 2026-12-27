package dev.ai.elements.harness.runtime

import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatEvent
import java.io.File
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TaskDependenciesTest {
    @get:Rule val temp = TemporaryFolder()
    private val a = AgentTask("a", "room", "one", "worker", "private-a", 1, AgentTaskStatus.COMPLETED)
    private val b = a.copy(id = "b", runId = "two", goal = "private-b")
    private val plan = TaskDependencies.capture("room", listOf(b, a))

    @Test fun onlyConfirmedDeliveredRunsInTheSameRoomAreExposed() {
        val wire = Json.encodeToString(plan)
        assertFalse(wire.contains("private"))
        val saved = Json.decodeFromString<TaskDependencies>(wire)
        val rows = listOf(a, b)
        assertEquals(listOf("b", "a"), saved.evaluate(rows, { true }, { true }).inputs.map { it.taskId })
        assertEquals(DependencyState.WAITING, saved.evaluate(rows, { true }, { it == a }).state)
        assertEquals(DependencyState.BLOCKED, saved.evaluate(rows, { it == b }, { true }).state)
        assertTrue(runCatching { TaskDependencies.capture("room", listOf(a, a)) }.isFailure)
        assertTrue(runCatching { TaskDependencies.capture("other", rows) }.isFailure)
        assertTrue(runCatching { TaskDependencies.capture("room", emptyList()) }.isFailure)
        for ((row, state) in listOf(
            a.copy(runId = "new") to DependencyState.STALE,
            a.copy(conversationId = "other") to DependencyState.STALE,
            a.copy(status = AgentTaskStatus.FAILED) to DependencyState.BLOCKED,
            a.copy(status = AgentTaskStatus.CANCELLED) to DependencyState.BLOCKED,
            a.copy(followUps = listOf("more")) to DependencyState.BLOCKED,
            a.copy(status = AgentTaskStatus.WAITING_APPROVAL) to DependencyState.WAITING,
        )) {
            val result = saved.evaluate(listOf(row, b), { true }, { true })
            assertEquals(state, result.state)
            assertEquals(1, result.completed)
            assertTrue(result.inputs.isEmpty())
        }
        assertEquals(DependencyState.STALE, saved.evaluate(listOf(b), { true }, { true }).state)
    }

    @Test fun gatedAssignmentSurvivesReopeningAndDuplicateWakeups() = runBlocking<Unit> {
        val file = File(temp.root, "tasks")
        var ready = false
        var requests = 0
        val key = Json.encodeToString(plan)
        fun open() = TaskRuntime(this, FileTaskStore(file), policy = gatedTaskPolicy({ TaskPolicy() }) { task ->
            val restored = Json.decodeFromString<TaskDependencies>(task.agent)
            val progress = restored.evaluate(listOf(a, b), { true }, { ready })
            if (progress.state == DependencyState.READY) null else "receipts"
        }) { _, _ ->
            requests++
            ChatBackend { flowOf(ChatEvent.TextDelta("t", "done")) }
        }
        val original = open()
        val id = original.submitOnce("room", key, "merge", "once")
        val run = original.tasks.value.single().runId
        assertEquals(0, requests)
        val reopened = open()
        reopened.restore()
        assertEquals(AgentTaskStatus.QUEUED, reopened.tasks.value.single().status)
        ready = true
        reopened.restore()
        reopened.restore()
        assertEquals(id, reopened.submitOnce("room", key, "merge", "once"))
        assertEquals(AgentTaskStatus.COMPLETED, withTimeout(5000) { reopened.await(id, run) }?.status)
        assertEquals(1, requests)
    }
}
