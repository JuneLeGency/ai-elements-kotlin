package dev.ai.elements.demo

import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.harness.runtime.AgentTask
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PersonalTaskPriorityTest {
    private fun task(id: String, status: AgentTaskStatus) = AgentTask(
        id = id,
        conversationId = "c1",
        runId = "r-$id",
        agent = "helper",
        goal = "Task $id",
        createdAt = 1L,
        status = status,
    )

    @Test fun returnsNullWhenNoTaskIsActivelyRunning() {
        assertNull(prioritizeActiveTask(emptyList()))
        assertNull(prioritizeActiveTask(listOf(task("a", AgentTaskStatus.QUEUED))))
        assertNull(prioritizeActiveTask(listOf(task("b", AgentTaskStatus.WAITING_APPROVAL))))
        assertNull(prioritizeActiveTask(listOf(task("c", AgentTaskStatus.COMPLETED))))
    }

    @Test fun prioritizesWaitingApprovalThenInputThenRunningOverQueuedAndTerminal() {
        val completed = task("done", AgentTaskStatus.COMPLETED)
        val failed = task("fail", AgentTaskStatus.FAILED)
        val queued = task("q", AgentTaskStatus.QUEUED)
        val running = task("run", AgentTaskStatus.RUNNING)
        val input = task("in", AgentTaskStatus.WAITING_INPUT)
        val approval = task("appr", AgentTaskStatus.WAITING_APPROVAL)

        assertEquals("run", prioritizeActiveTask(listOf(completed, failed, queued, running))?.id)
        assertEquals("in", prioritizeActiveTask(listOf(running, input, queued))?.id)
        assertEquals("appr", prioritizeActiveTask(listOf(running, input, approval, queued))?.id)
    }

    @Test fun parseStopActionRequiresPrefixAndNonBlankIds() {
        assertNull(parseStopAction(null, "t1", "r1"))
        assertNull(parseStopAction("other.action", "t1", "r1"))
        assertNull(parseStopAction("dev.ai.elements.demo.STOP_TASK.t1.r1", "", "r1"))
        assertNull(parseStopAction("dev.ai.elements.demo.STOP_TASK.t1.r1", "t1", " "))
        assertEquals(
            "t1" to "r1",
            parseStopAction("dev.ai.elements.demo.STOP_TASK.t1.r1", "t1", "r1"),
        )
    }

    @Test fun shouldStopImmediatelyOnlyWhenObserverIsActiveAndNoTaskIsRunning() {
        val running = task("run", AgentTaskStatus.RUNNING)
        assertEquals(false, shouldStopImmediately(observerActive = false, head = null))
        assertEquals(false, shouldStopImmediately(observerActive = true, head = running))
        assertEquals(true, shouldStopImmediately(observerActive = true, head = null))
    }
}
