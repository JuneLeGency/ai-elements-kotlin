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

    @Test fun stageBatchIsAllOrNothingAndReopeningCannotDuplicateIt() = runBlocking<Unit> {
        val file = temp.root.resolve("batch")
        val store = FileTaskStore(file)
        var failWrite = true
        var writes = 0
        val outer = object : TaskStore {
            override suspend fun load() = store.load()
            override suspend fun save(tasks: List<AgentTask>) {
                writes++
                if (failWrite) error("disk full")
                store.save(tasks)
            }
        }
        fun open() = TaskRuntime(this, outer, policy = gatedTaskPolicy({ TaskPolicy() }) { "paused" }) { _, _ ->
            error("unexpected dispatch")
        }
        val rt = open()
        fun stage(index: Int, earlier: List<AgentTask>) =
            TaskStage(if (index == 0) "draft" else earlier.single().runId, "stage $index")
        assertTrue(runCatching { rt.submitStagesOnce("room", "x", 2, build = ::stage) }.isFailure)
        assertTrue(rt.tasks.value.isEmpty())
        assertTrue(store.load().isEmpty())
        failWrite = false
        val refs = rt.submitStagesOnce("room", "x", 2, build = ::stage)
        assertEquals(2, writes)
        val saved = store.load()
        assertEquals(2, saved.size)
        assertEquals(saved.first().runId, saved.last().agent)
        val reopened = open()
        assertEquals(refs, reopened.submitStagesOnce("room", "x", 2, build = ::stage))
        assertTrue(runCatching { reopened.submitStagesOnce("room", "x", 3, build = ::stage) }.isFailure)
        assertTrue(runCatching { reopened.submitStagesOnce("room", "x", 2) { _, _ -> TaskStage("other", "goal") } }.isFailure)
        assertEquals(2, writes)
        reopened.setConversationLimit("room", null, 3)
        assertTrue(runCatching { reopened.submitStagesOnce("room", "y", 2, build = ::stage) }.isFailure)
        assertEquals(saved, store.load())
    }

    @Test fun repairAcknowledgementAndNewAssignmentShareOneCommit() = runBlocking<Unit> {
        var fail = true
        val prior = a.copy(status = AgentTaskStatus.FAILED, unread = true)
        var saved = listOf(prior)
        val store = object : TaskStore {
            override suspend fun load() = saved
            override suspend fun save(tasks: List<AgentTask>) {
                if (fail) error("disk")
                saved = tasks
            }
        }
        val rt = TaskRuntime(this, store, policy = gatedTaskPolicy({ TaskPolicy() }) { "held" }) { _, _ -> error("held") }
        rt.restore()
        suspend fun repair(run: String) = rt.submitStagesOnce("room", "repair", 1, TaskDependency(prior.id, run)) {
            _, _ -> TaskStage("worker", "replacement")
        }
        assertTrue(runCatching { repair(prior.runId) }.isFailure)
        assertTrue(rt.tasks.value.single().unread)
        fail = false
        assertTrue(runCatching { repair("stale") }.isFailure)
        val replacement = repair(prior.runId)
        assertEquals(2, saved.size)
        assertFalse(saved.first().unread)
        assertEquals(replacement, repair(prior.runId))
        assertEquals(2, saved.size)
    }

    @Test fun repairRetainsOnlyApprovedReceiptsAndNeverSubstitutesMatchingNames() {
        val next = a.copy(runId = "other")
        val result = plan.repair(listOf(next, b)) { true }
        assertEquals(listOf(TaskDependency(b.id, b.runId)), result.retained)
        assertEquals(listOf(TaskDependency(a.id, a.runId)), result.unresolved)
        assertTrue(plan.repair(listOf(a, b)) { false }.retained.isEmpty())
        assertTrue(plan.repair(listOf(a.copy(conversationId = "other"), b.copy(followUps = listOf("more")))) { true }
            .retained.isEmpty())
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
