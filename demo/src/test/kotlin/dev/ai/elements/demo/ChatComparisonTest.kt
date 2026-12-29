package dev.ai.elements.demo

import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.demo.ui.comparisonPair
import dev.ai.elements.demo.ui.timelineTasks
import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.harness.runtime.TaskDependencies
import org.junit.Assert.*
import org.junit.Test

class ChatComparisonTest {
    private val a = AgentTask("a", "chat", "first", "model", "query", 1, AgentTaskStatus.COMPLETED)
    private val b = a.copy(id = "b", runId = "second")
    private val sources = listOf(a, b)
    private val reports = sources.map { TaskReport(it.id, it.runId, "chat", it.status, it.goal, "answer", 2) }
    private val investigation = a.copy(id = "check", runId = "third",
        agent = "model/investigate:pair:0:grant" + TaskDependencies.capture("chat", sources).routeSuffix())

    @Test fun sourcePreviewsKeepTheClaimAndRespectUnrelatedLinks() {
        val hosts = listOf("example.org")
        assertEquals("指南说明间隔为 15 分钟", dev.ai.elements.demo.ui.goalPreview(
            "指南（example.org/guide/）说明间隔为 **15 分钟**", hosts))
        assertEquals("参考指南", dev.ai.elements.demo.ui.goalPreview("参考[指南](https://example.org/guide)", hosts))
        assertEquals("原文（example.org.other/test）", dev.ai.elements.demo.ui.goalPreview("原文（example.org.other/test）", hosts))
        assertEquals("15×60×1000", dev.ai.elements.demo.ui.goalPreview("15*60*1000", emptyList()))
    }

    @Test fun scheduledTimeOnlyAppearsForTheExactQueuedAttempt() {
        val queued = investigation.copy(status = AgentTaskStatus.QUEUED,
            agent = investigation.agent.replace("pair:0:", "pair:100:"))
        assertEquals(mapOf((queued.id to queued.runId) to 100L),
            dev.ai.elements.demo.ui.queuedDeadlines(listOf(queued, a)))
        assertTrue(dev.ai.elements.demo.ui.queuedDeadlines(listOf(queued.copy(status = AgentTaskStatus.RUNNING))).isEmpty())
    }

    @Test fun markdownCannotJoinNumbersAcrossMultiplicationSigns() {
        assertEquals("15×60×1000, `2*3`, https://example.org/2*3",
            dev.ai.elements.demo.ui.reportProse("15*60*1000, `2*3`, https://example.org/2*3"))
    }

    @Test fun shortcutRequiresCurrentDeliveredRunsInSameConversation() {
        assertEquals(sources, comparisonPair("chat", sources, reports) { true })
        assertTrue(comparisonPair("chat", sources, reports) { it != b }.isEmpty())
        assertTrue(comparisonPair("chat", sources, reports.drop(1)) { true }.isEmpty())
        assertTrue(comparisonPair("chat", listOf(a, b.copy(runId = "new")), reports) { true }.isEmpty())
        assertTrue(comparisonPair("chat", listOf(a, b.copy(conversationId = "other")), reports) { true }.isEmpty())
        assertTrue(comparisonPair("chat", sources + investigation.copy(status = AgentTaskStatus.RUNNING), reports) { true }.isEmpty())
    }

    @Test fun finalReportSupersedesOnlyItsExactSuccessfulInvestigation() {
        val final = a.copy(id = "final", runId = "fourth", agent = "model/stage-final:0" +
            TaskDependencies.capture("chat", sources + investigation).routeSuffix(true))
        val rows = sources + investigation
        assertEquals(sources + final, timelineTasks(rows + final))
        assertTrue(investigation in timelineTasks(rows + final.copy(status = AgentTaskStatus.FAILED)))
        val next = investigation.copy(runId = "new")
        assertTrue(next in timelineTasks(sources + next + final))
    }
}
