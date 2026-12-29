package dev.ai.elements.demo

import androidx.test.platform.app.InstrumentationRegistry
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.ToolApprover
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.harness.runHeadless
import dev.ai.elements.harness.runtime.TaskDependencies
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** The host stops only the isolated fixture at the first synthesis request. */
class LiveConflictTest {
    @Test fun reconcileAcrossRestart() = runBlocking<Unit> {
        val args = InstrumentationRegistry.getArguments()
        val phase = args.getString("conflictPhase")
        assumeTrue(phase == "seed" || phase == "resume")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        check(context.packageName.startsWith("dev.ai.elements.demo.recovery.start"))
        val owner = requireNotNull(args.getString("session"))
        val model = requireNotNull(args.getString("modelId"))
        val port = requireNotNull(args.getString("readPort")).toInt()
        require(port in 1024..65535 && owner.matches(Regex("[a-f0-9]{24}")))
        val profile = ProviderProfile(owner, "Reader", ProviderKind.OPENAI,
            "http://127.0.0.1:$port/v1", model, useTools = true)
        val app = if (phase == "seed") resetDemoApp(profile) else context.applicationContext as DemoApplication
        fun rows() = app.tasks.tasks.value.filter { it.conversationId == owner }
        val automation = app.personalAutomation
        withTimeout(135000) {
            if (phase == "seed") {
                app.leanAgent()
                app.settings.setPersonalMode(true)
                automation.configure(DeliveryPreferences())
                val sources = listOf("甲", "乙").map { label ->
                    val id = app.tasks.submit(owner, app.runtime.chatTaskAgent(), "READER-FIXTURE 北辰项目${label}方验收报告")
                    automation.reports.first { list -> list.any { it.taskId == id && it.summaryTruncated == true } }
                    rows().single { it.id == id }
                }
                val plan = TaskDependencies.capture(owner, sources)
                app.tasks.submitOnce(owner, app.runtime.goalRoute(plan, false),
                    "核对北辰项目两份报告开头的金额。若不一致，按甲乙顺序只回复：冲突 甲方金额数字 乙方金额数字。不要附单位。", owner)
                awaitCancellation()
            }
            assertNotEquals(args.getString("oldPid")!!.toInt(), android.os.Process.myPid())
            assertEquals(profile, app.providers.selected)
            app.tasks.restore()
            automation.awaitReportHistory()
            val interrupted = rows().single { it.isDependentGoal }
            val pinned = interrupted.dependencies().required
            assertEquals(AgentTaskStatus.INTERRUPTED, interrupted.status)
            assertEquals(2, pinned.size)
            try {
                assertTrue(app.tasks.restart(interrupted.id, interrupted.runId))
                assertFalse(app.tasks.restart(interrupted.id, interrupted.runId))
                val report = automation.reports.first { list ->
                    list.any { it.taskId == interrupted.id && it.runId != interrupted.runId }
                }.single { it.taskId == interrupted.id && it.runId != interrupted.runId }
                val joined = rows().single { it.id == interrupted.id }
                assertEquals(AgentTaskStatus.COMPLETED, report.status)
                assertEquals(interrupted.runId, joined.attempts.last().restartedFrom)
                assertEquals(pinned, joined.dependencies().required)
                assertEquals("冲突 " + args.getString("amounts")!!.replace(",", " "), report.summary.trim())
                val sources = pinned.map { ref -> rows().single { it.id == ref.taskId && it.runId == ref.runId } }
                val proposal = CoordinationProposal(owner, sources) { error("Unexpected mutation") }
                val desk = app.runtime.frontDesk(owner, ToolApprover { false }, proposal)
                val answer = runHeadless(desk, "北辰项目甲方和乙方原始验收报告末尾的签收编号一致吗？若不一致，按甲乙顺序只回复：冲突 甲方编号 乙方编号。")
                val calls = answer.parts.filterIsInstance<ToolPart>()
                assertEquals(listOf("read_task_result", "read_task_result"), calls.map { it.name })
                val codes = args.getString("codes")!!.split(",")
                assertTrue(calls.none { call -> codes.any { it in call.output.orEmpty() } })
                val expected = "冲突 " + codes.joinToString(" ")
                // Distinguish correct attribution repeated in prose from exact output.
                // Keep the full-string assertion below as the strict pass gate.
                val observed = Regex("BC-[0-9A-F]{8}").findAll(answer.text).map { it.value }.toList()
                assertTrue(observed.isNotEmpty() && observed.chunked(2).all { it == codes })
                assertTrue("冲突" in answer.text)
                assertEquals(3, rows().size)
                assertTrue(sources.all { source -> rows().single { it.id == source.id } == source && source.attempts.size == 1 })
                assertEquals(2, joined.attempts.size)
                assertEquals(1, automation.reports.value.count { it.taskId == joined.id && it.status == AgentTaskStatus.COMPLETED })
                InstrumentationRegistry.getInstrumentation().sendStatus(2, android.os.Bundle().apply {
                    putString("conflictRead", "verified=true exact=${answer.text.trim() == expected}")
                })
                assertEquals(expected, answer.text.trim())
            } finally {
                for (task in rows()) {
                    if (task.isActive) app.tasks.cancel(task.id, task.runId)
                    automation.forget(task.id)
                }
                app.tasks.forgetConversation(owner) { app.runtime.clearTaskData(listOf(it)) }
                app.settings.setPersonalMode(false)
                app.providers.remove(profile.id)
            }
        }
    }
}
