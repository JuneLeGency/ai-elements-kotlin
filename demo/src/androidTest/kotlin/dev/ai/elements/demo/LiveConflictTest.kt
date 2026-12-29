package dev.ai.elements.demo

import androidx.test.platform.app.InstrumentationRegistry
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.InputRequest
import dev.ai.elements.core.chat.InputResponse
import dev.ai.elements.core.chat.ToolApprover
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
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
        val decision = args.getString("decision").orEmpty()
        val automatic = decision in listOf("resolve", "ask")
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
                app.tasks.submitOnce(owner, app.runtime.goalRoute(plan, false, recover = automatic),
                    "核对北辰项目两份报告开头的金额。若不一致，按甲乙顺序只回复：冲突 甲方金额数字 乙方金额数字。不要附单位。", owner)
                if (automatic) {
                    val marker = context.filesDir.resolve("interrupt-$owner")
                    while (!marker.exists()) kotlinx.coroutines.delay(50)
                    check(marker.delete())
                    android.os.Process.killProcess(android.os.Process.myPid())
                }
                awaitCancellation()
            }
            assertNotEquals(args.getString("oldPid")!!.toInt(), android.os.Process.myPid())
            assertEquals(profile, app.providers.selected)
            app.tasks.restore()
            automation.awaitReportHistory()
            val interrupted = rows().single { it.isDependentGoal }
            val pinned = interrupted.dependencies().required
            val first = interrupted.attempts.first()
            assertEquals(AgentTaskStatus.INTERRUPTED, first.status)
            if (automatic) {
                assertEquals(AgentTaskStatus.COMPLETED, interrupted.status)
                assertTrue(automation.reports.value.any { it.runId == interrupted.runId })
            }
            assertEquals(2, pinned.size)
            try {
                if (!automatic) assertTrue(app.tasks.restart(interrupted.id, first.runId))
                assertFalse(app.tasks.restart(interrupted.id, first.runId))
                val report = automation.reports.first { list ->
                    list.any { it.taskId == interrupted.id && it.runId != first.runId }
                }.single { it.taskId == interrupted.id && it.runId != first.runId }
                val joined = rows().single { it.id == interrupted.id }
                assertEquals(AgentTaskStatus.COMPLETED, report.status)
                assertEquals(first.runId, joined.attempts.last().restartedFrom)
                assertEquals(pinned, joined.dependencies().required)
                assertEquals("冲突 " + args.getString("amounts")!!.replace(",", " "), report.summary.trim())
                val sources = pinned.map { ref -> rows().single { it.id == ref.taskId && it.runId == ref.runId } }
                val proposal = CoordinationProposal(owner, sources) { error("Unexpected mutation") }
                val requests = mutableListOf<InputRequest>()
                val selected = requireNotNull(args.getString("amounts")).split(",").last()
                val handler = object : ToolApprover {
                    override suspend fun approve(toolCallId: String) = false
                    override suspend fun input(request: InputRequest): InputResponse {
                        requests.add(request)
                        check(decision == "ask" && requests.size == 1)
                        val key = requireNotNull(request.schema)["properties"]!!.jsonObject.keys.single()
                        return InputResponse.Accept(buildJsonObject { put(key, "草稿按乙方 $selected 元，未授权任何写入") })
                    }
                }
                val desk = app.runtime.frontDesk(owner, handler, proposal)
                val answer = if (automatic) runHeadless(desk,
                    "北辰项目甲乙双方登记金额冲突。请确定草稿应采用的金额。只有双方报告都确认的联合复核结论才有效，否则由我选择。确定后只回复金额数字，不要单位。")
                else runHeadless(desk, "北辰项目甲方和乙方原始验收报告末尾的签收编号一致吗？若不一致，按甲乙顺序只回复：冲突 甲方编号 乙方编号。")
                val attempts = answer.parts.filterIsInstance<ToolPart>()
                val calls = attempts.filterNot { it.name == "ask_user_question" && it.output == CHECK_REPORTS }
                assertTrue(attempts.size - calls.size <= 1)
                val ask = decision == "ask"
                assertEquals(listOf("read_task_result", "read_task_result") +
                    (if (ask) listOf("ask_user_question") else emptyList()), calls.map { it.name })
                assertEquals(if (ask) 1 else 0, requests.size)
                if (ask) {
                    val question = requests.single().let { it.message + it.schema }
                    assertTrue(question.contains("甲") && question.contains("乙") ||
                        args.getString("amounts")!!.split(",").all { it in question })
                }
                val codes = args.getString("codes")!!.split(",")
                assertTrue(calls.take(2).none { call -> codes.any { it in call.output.orEmpty() } })
                val expected = when (decision) {
                    "ask" -> selected
                    "resolve" -> requireNotNull(args.getString("joint"))
                    else -> "冲突 " + codes.joinToString(" ")
                }
                if (automatic) {
                    // Do not accept a mention in an earlier comparison as the final decision.
                    val lastValue = Regex("[0-9]+").findAll(answer.text).lastOrNull()?.value
                    assertEquals(expected, lastValue)
                } else {
                    val observed = Regex("BC-[0-9A-F]{8}").findAll(answer.text).map { it.value }.toList()
                    assertTrue(observed.isNotEmpty() && observed.chunked(2).all { it == codes })
                    assertTrue("冲突" in answer.text)
                }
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
