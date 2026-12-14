package dev.ai.elements.harness.scheduler

import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.harness.runtime.FileTaskStore
import dev.ai.elements.harness.runtime.TaskRuntime
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TaskTriggersTest {
    @get:Rule val folder = TemporaryFolder()
    private val start = Instant.parse("2026-11-17T12:30:00Z")
    private val schedule = ScheduledTask("test", "Watch", "Check status", start.toString(), everyMinutes = 15)
    private var calls = 0

    private fun CoroutineScope.runtime() = TaskRuntime(this, FileTaskStore(folder.root.resolve("tasks.json"))) { _, _ ->
        ChatBackend {
            calls++
            flowOf(ChatEvent.TextDelta("answer", "Ready"), ChatEvent.TextEnd("answer"), ChatEvent.Finish)
        }
    }

    @Test
    fun cancelledBeforeDispatch_doesNotStartAnAgent() = runTest {
        val route = ScheduledRoute(runtime(), "parent", "assistant")
        val error = runCatching { route.execute(schedule, "window:0") { false } }.exceptionOrNull()
        assertTrue(error is IllegalStateException)
        assertTrue(route.runtime.tasks.value.isEmpty())
        assertEquals(0, calls)
    }

    @Test
    fun scheduledOccurrence_reusesOriginalResult_afterProcessRestart() = runTest {
        val route = ScheduledRoute(runtime(), "parent", "assistant")
        assertEquals("Ready", route.execute(schedule, "window:0") { true }.text)
        val restarted = ScheduledRoute(runtime(), "parent", "assistant")
        assertEquals("Ready", restarted.execute(schedule, "window:0") { true }.text)
        assertEquals(1, calls)
        assertEquals("Ready", restarted.execute(schedule, "window:1") { true }.text)
        assertEquals(2, calls)
        assertEquals(2, restarted.runtime.tasks.value.count { it.unread })
    }

    @Test
    fun sameWindowCannotExposeTheOriginalReplyToAReplacementWorker() = runTest {
        val original = ScheduledRoute(runtime(), "parent", "A")
        val result = original.execute(schedule, "window:0") { true }
        val other = ScheduledRoute(runtime(), "parent", "B")
        assertTrue(runCatching { other.execute(schedule, "window:0") { true } }.isFailure)
        assertEquals(result, original.execute(schedule, "window:0") { true })
        assertEquals(1, calls)
    }

    @Test
    fun retriedWindowDoesNotConsumeOrCancelAHumanFollowUp() = runTest {
        val finish = CompletableDeferred<Unit>()
        val runtime = TaskRuntime(this, FileTaskStore(folder.root.resolve("tasks.json"))) { _, _ ->
            ChatBackend { history ->
                flow {
                    if (history.size > 1) finish.await()
                    emit(ChatEvent.TextDelta("answer", history.last().text))
                }
            }
        }
        val route = ScheduledRoute(runtime, "parent", "assistant")
        val original = route.execute(schedule, "window:0") { true }
        val task = runtime.tasks.value.single()
        assertTrue(runtime.followUp(task.id, task.runId, "next"))
        val followUp = runtime.tasks.first { it.single().status == AgentTaskStatus.RUNNING }.single()
        var checks = 0
        val retry = route.execute(schedule, "window:0") { ++checks <= 2 }
        assertEquals(original, retry)
        assertTrue(runtime.tasks.value.single().isActive)
        finish.complete(Unit)
        val completed = requireNotNull(runtime.await(task.id, followUp.runId))
        assertEquals("next", completed.messages.last().text)
        assertEquals(original.id, completed.attempts.first().reportMessageId)
        assertEquals(original, route.execute(schedule, "window:0") { true })
    }

    @Test
    fun watch_deadlineAndOneShot_surviveReopen_withoutLosingLastDispatchTime() = runTest {
        val tasks = runtime()
        val file = folder.root.resolve("watches.json")
        var now = 10L
        val monitor = TaskMonitor(file, tasks) { now }
        val once = monitor.add("one", "helper", "First match", stopAfterMatch = true)
        val expires = monitor.add("two", "helper", "Before cutoff", expiresAtMs = 30)
        assertNotNull(monitor.observe(once.id, 1, "changed"))
        assertNotNull(monitor.observe(expires.id, 1, "first"))
        now = 20
        assertNull(monitor.observe(expires.id, 2, "first"))
        val reopened = TaskMonitor(file, tasks) { now }
        assertNull(reopened.observe(once.id, 2, "second"))
        val stopped = reopened.watches().single { it.id == once.id }
        assertFalse(stopped.enabled)
        assertEquals(10L, stopped.lastObservedAtMs)
        val active = reopened.watches().single { it.id == expires.id }
        assertEquals(20L, active.lastObservedAtMs)
        assertEquals(10L, active.lastDispatchedAtMs)
        now = 30
        assertFalse(reopened.watches().single { it.id == expires.id }.enabled)
        assertFalse(reopened.setEnabled(expires.id, true))
        assertNull(reopened.observe(expires.id, 3, "second"))
        now = 25
        val adjusted = TaskMonitor(file, tasks) { now }
        assertNull(adjusted.observe(expires.id, 4, "after-clock-change"))
        assertFalse(adjusted.watches().single { it.id == expires.id }.enabled)
        assertEquals(2, tasks.tasks.value.size)
    }

    @Test
    fun editingAPausedRule_preservesItsOwnerAndCursor_butReevaluatesANewCondition() = runTest {
        val runtime = runtime()
        val file = folder.root.resolve("rules.json")
        var now = 10L
        val monitor = TaskMonitor(file, runtime) { now }
        val first = monitor.add("parent", "analyst", "Read", condition = "connected")
        assertNotNull(monitor.observe(first.id, 1L, "yes"))
        assertTrue(monitor.setEnabled(first.id, false))
        now = 20
        assertTrue(monitor.edit(first.id, "Updated", "disconnected", 40L, true))
        val reopened = TaskMonitor(file, runtime) { now }
        val edited = reopened.watches().single()
        assertEquals("parent", edited.conversationId)
        assertEquals("analyst", edited.agent)
        assertEquals("disconnected", edited.condition)
        assertEquals(10L, edited.lastDispatchedAtMs)
        assertNull(reopened.observe(first.id, 2L, "yes"))
        assertTrue(reopened.setEnabled(first.id, true))
        assertNull(reopened.observe(first.id, 1L, "yes"))
        val task = reopened.observe(first.id, 2L, "yes")
        assertEquals("Updated", runtime.tasks.value.single { it.id == task }.goal)
        assertFalse(reopened.watches().single().enabled)
        assertFalse(reopened.edit("unknown", "Other", "connected", null, false))
        assertTrue(runCatching { reopened.edit(first.id, "Expired", "connected", 19L, false) }.isFailure)
    }

    @Test
    fun watch_filtersChangesBeforeCallingModel_andPersistsCursor() = runTest {
        val tasks = runtime()
        val file = folder.root.resolve("watches.json")
        val monitor = TaskMonitor(file, tasks)
        val watch = monitor.add("parent", "assistant", "Check price")
        assertNull(monitor.observe(watch.id, 1, "high", matches = false))
        assertEquals(0, calls)
        val first = requireNotNull(monitor.observe(watch.id, 2, "low"))
        val run = tasks.tasks.value.single()
        assertEquals(AgentTaskStatus.COMPLETED, tasks.await(first, run.runId)?.status)
        val restored = TaskMonitor(file, tasks)
        assertNull(restored.observe(watch.id, 1, "out of order"))
        assertNull(restored.observe(watch.id, 2, "duplicate"))
        assertNull(restored.observe(watch.id, 3, "low"))
        assertEquals(3L, restored.watches().single().lastSequence)
        assertEquals(1, calls)
        assertTrue(restored.setEnabled(watch.id, false))
        assertNull(restored.observe(watch.id, 4, "ignored"))
        assertFalse(restored.watches().single().enabled)
        assertTrue(restored.setEnabled(watch.id, true))
        assertNull(restored.observe(watch.id, 5, "low", matches = false))
        assertNotNull(restored.observe(watch.id, 6, "low"))
        assertEquals(2, tasks.tasks.value.size)
        assertTrue(restored.remove(watch.id))
        assertNull(restored.observe(watch.id, 7, "gone"))
        assertTrue(restored.watches().isEmpty())
    }
}
