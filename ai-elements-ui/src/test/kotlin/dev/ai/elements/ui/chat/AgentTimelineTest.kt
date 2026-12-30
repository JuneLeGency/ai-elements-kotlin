package dev.ai.elements.ui.chat

import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.model.ToolState
import org.junit.Assert.*
import org.junit.Test

class AgentTimelineTest {
    @Test fun collapsedProgressUsesTheLastNonBlankLineWithoutExposingStructuredFields() {
        assertEquals("halfway", shortToolText("reading file\nhalfway"))
        assertEquals("reading file\nhalfway", shortToolText("reading file\nhalfway", progress = false))
        assertEquals("done", shortToolText("\"loading\\ndone\""))
        assertEquals("", shortToolText("   "))
        assertEquals("正在整理", shortToolText("启动\r\n  正在整理  \n  "))
        assertEquals("", shortToolText("{\n  \"private\": \"value\"\n}"))
        assertEquals("", shortToolText("[\n  \"private\"\n]"))
        assertEquals("", shortToolText("start\n{\"private\":true}"))
        assertEquals("", shortToolText("start\n[1,2]"))
    }

    @Test fun lateSuccessCannotHideAnEarlierFailedStepOrRetargetItsId() {
        val steps = List(9) { AgentTimelineStep("call-$it", "read", ToolState.OUTPUT_AVAILABLE) }
        val completed = AgentTaskStatus.COMPLETED
        assertEquals((3..8).toList(), steps.previewIndices(completed))
        for (state in listOf(ToolState.OUTPUT_ERROR, ToolState.OUTPUT_DENIED, ToolState.INPUT_STREAMING)) {
            val mixed = steps.toMutableList()
            mixed[1] = mixed[1].copy(state = state)
            assertEquals(listOf(1, 4, 5, 6, 7, 8), mixed.previewIndices(completed))
        }
    }

    @Test fun unfinishedToolsAndApprovalsNeverBecomeSuccessfulByEndingTheRun() {
        for (step in listOf(
            AgentTimelineStep("a", "A", ToolState.APPROVAL_REQUESTED),
            AgentTimelineStep("b", "B", ToolState.INPUT_STREAMING),
            AgentTimelineStep("c", "C", ToolState.OUTPUT_AVAILABLE, preliminary = true),
        )) {
            assertEquals(AgentTaskStatus.INTERRUPTED, step.displayStatus(AgentTaskStatus.COMPLETED))
            assertEquals(AgentTaskStatus.INTERRUPTED, step.displayStatus(AgentTaskStatus.INTERRUPTED))
        }
        val call = AgentTimelineStep("d", "D", ToolState.APPROVAL_REQUESTED)
        assertEquals(AgentTaskStatus.WAITING_APPROVAL, call.displayStatus(AgentTaskStatus.WAITING_APPROVAL))
        assertEquals(AgentTaskStatus.COMPLETED, call.copy(state = ToolState.OUTPUT_AVAILABLE).displayStatus(AgentTaskStatus.FAILED))
        assertEquals(AgentTaskStatus.FAILED, call.copy(state = ToolState.OUTPUT_ERROR).displayStatus(AgentTaskStatus.COMPLETED))
        assertEquals(AgentTaskStatus.CANCELLED, call.copy(state = ToolState.OUTPUT_DENIED).displayStatus(AgentTaskStatus.COMPLETED))
    }
}
