package dev.ai.elements.demo

import androidx.test.platform.app.InstrumentationRegistry
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.InputResponse
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.harness.runtime.ReadRecoveryResult
import dev.ai.elements.harness.runtime.TaskDependencies
import dev.ai.elements.harness.runtime.interactionFor
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class LiveBackgroundInvestigationTest {
    @Test fun scheduledInvestigation() = runBlocking<Unit> {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("conflictPhase") == "background")
        val inst = InstrumentationRegistry.getInstrumentation()
        check(inst.targetContext.packageName.startsWith("dev.ai.elements.demo.recovery.start"))
        val owner = requireNotNull(args.getString("session"))
        val port = requireNotNull(args.getString("readPort")).toInt()
        require(port in 1024..65535 && owner.matches(Regex("[a-f0-9]{24}")))
        val ask = args.getString("decision") == "ask"
        val profile = ProviderProfile(owner, "Reader", ProviderKind.OPENAI, "http://127.0.0.1:$port/v1",
            requireNotNull(args.getString("modelId")), useTools = true)
        val app = resetDemoApp(profile)
        val file = args.getString("decision") == "file"
        val agreement = app.runtime.workspace.resolve("agreement-$owner.txt")
        val runtime = app.tasks
        val automation = app.personalAutomation
        val goals = app.dependentGoals
        val zone = ZoneId.of("Asia/Shanghai")
        val start = Instant.parse("2026-12-29T15:59:00Z")
        val due = nextGoalMorning(start.toEpochMilli(), zone)
        val old = automation.policy.value
        fun rows() = runtime.tasks.value.filter { it.conversationId == owner }
        try {
            app.leanAgent()
            if (file) assertTrue(app.agents.saveWorkspace(app.agents.settings.value, true))
            app.settings.setPersonalMode(true)
            automation.configure(DeliveryPreferences())
            goals.useFixtureClock(Clock.fixed(start, zone))
            withTimeout(125000) {
                val sources = listOf("甲", "乙").map { label ->
                    val id = runtime.submit(owner, app.runtime.chatTaskAgent(), "READER-FIXTURE 北辰项目${label}方验收报告")
                    automation.reports.first { list -> list.any { it.taskId == id && it.summaryTruncated == true } }
                    rows().single { it.id == id }
                }
                val links = TaskDependencies.capture(owner, sources)
                val route = app.runtime.goalRoute(links, false, investigateAt = due, extra = file)
                val prompt = if (file) "北辰项目甲乙双方登记金额冲突。先核查双方原始报告。若无共同结论，查工作区 ${agreement.name} 的签章金额。只回复最终金额数字。" else "北辰项目甲乙双方登记金额冲突。请确定草稿应采用的金额。只有双方报告都确认的联合复核结论才有效，否则由我选择。确定后只回复金额数字，不要单位。"
                val id = runtime.submitOnce(owner, route, prompt, owner)
                val queued = rows().single { it.id == id }
                assertEquals(AgentTaskStatus.QUEUED, queued.status)
                assertEquals(ReadRecoveryResult.WAIT_FOR_NETWORK, goals.recoverDeadline(id, queued.runId))
                assertEquals(queued.runId, rows().single { it.id == id }.runId)
                goals.useFixtureClock(Clock.fixed(Instant.ofEpochMilli(due), zone))
                val wake = async {
                    goals.recoverDeadline(id, queued.runId).also { assertEquals(ReadRecoveryResult.COMPLETED, it) }
                }
                val ready = runtime.tasks.first { all -> all.any {
                    it.id == id && (it.needsAttention || !it.isActive)
                } }.single { it.id == id }
                val selected = args.getString("amounts")!!.split(",").last()
                if (!ask && !file) assertEquals(AgentTaskStatus.COMPLETED, ready.status)
                if (file) {
                    assertEquals(AgentTaskStatus.WAITING_APPROVAL, ready.status)
                    val call = ready.messages.last().parts.filterIsInstance<ToolPart>().single { it.id == ready.approvalId }
                    assertEquals("read_file", call.name)
                    val path = kotlinx.serialization.json.Json.parseToJsonElement(call.input).jsonObject["path"]
                    assertEquals(kotlinx.serialization.json.JsonPrimitive(agreement.name), path)
                    assertFalse(agreement.exists())
                    check(agreement.createNewFile())
                    agreement.writeText("双方签章金额为" + args.getString("joint")!! + "元。")
                    val request = requireNotNull(ready.interactionFor(owner))
                    assertTrue(runtime.decideFromParent(request, true, app.runtime::canRespondInChat))
                    assertFalse(runtime.decideFromParent(request, true, app.runtime::canRespondInChat))
                }
                if (ask) {
                    assertEquals(AgentTaskStatus.WAITING_INPUT, ready.status)
                    assertTrue(app.runtime.canRespondInChat(ready))
                    val input = requireNotNull(ready.input)
                    val header = input.schema!!.getValue("properties").jsonObject.keys.single()
                    val response = InputResponse.Accept(buildJsonObject { put(header, "草稿采用乙方 $selected 元") })
                    val request = requireNotNull(ready.interactionFor(owner))
                    assertNull(ready.interactionFor("other"))
                    assertTrue(runtime.answerFromParent(request, response, app.runtime::canRespondInChat))
                    assertFalse(runtime.answerFromParent(request, response, app.runtime::canRespondInChat))
                }
                assertEquals(ReadRecoveryResult.COMPLETED, wake.await())
                assertEquals(ReadRecoveryResult.STALE, goals.recoverDeadline(id, queued.runId))
                val reports = automation.reports.first { all -> all.any { it.taskId == id } }
                val report = reports.single { it.taskId == id }
                val task = rows().single { it.id == id }
                assertEquals(queued.runId, task.runId)
                assertEquals(links.required, task.dependencies().required)
                assertEquals(3, rows().size)
                assertTrue(rows().all { it.attempts.size == 1 })
                assertEquals(AgentTaskStatus.COMPLETED, report.status)
                val deferred = task.messages.flatMap { it.parts }.filterIsInstance<ToolPart>().filter {
                    it.state == dev.ai.elements.core.model.ToolState.OUTPUT_DENIED && it.errorText == CHECK_REQUIRED_REPORTS
                }
                assertTrue(deferred.all { file && it.name == "read_file" && it.output == null })
                sources.forEach { it.messages.assertToolTrace() }
                task.messages.assertToolTrace(deferred.map { it.state })
                val attempts = task.messages.last().parts.filterIsInstance<ToolPart>()
                val paged = args.getString("longReports") == "yes"
                val reads = attempts.filter { it.name == "read_task_result" }
                assertTrue(reads.all { it.output == "Task result consulted for this turn." })
                if (paged) {
                    val order = reads.map { kotlinx.serialization.json.Json.parseToJsonElement(it.input).jsonObject["source"].toString() }
                    val uneven = args.getString("uneven") == "yes"
                    val sizes = sources.map { it.messages.last().text.length }
                    if (uneven) {
                        assertEquals(listOf("1", "1", "1", "2"), order.sorted())
                        assertTrue(sizes[0] in 12001..18000 && sizes[1] in 1..6000)
                    } else {
                        assertEquals(listOf("1", "1", "2", "2"), order.sorted())
                        assertTrue(sizes.all { it in 6001..12000 })
                    }
                }
                val calls = attempts.filterNot { it.output == CHECK_REQUIRED_REPORTS || it in deferred }
                assertEquals(List(if (paged) 4 else 2) { "read_task_result" } +
                    (if (ask) listOf("ask_user_question") else if (file) listOf("read_file") else emptyList()), calls.map { it.name })
                val expected = if (ask) selected else args.getString("joint")!!
                assertEquals(expected, Regex("[0-9]+").findAll(report.summary).lastOrNull()?.value)
                inst.sendStatus(2, android.os.Bundle().apply {
                    putInt("deferredReads", deferred.size)
                    putString("conflictRead", "verified=true exact=${report.summary.trim() == expected}")
                })
                assertEquals(expected, report.summary.trim())
            }
        } finally {
            goals.useFixtureClock(null)
            if (file) app.agents.saveWorkspace(app.agents.settings.value, false)
            rows().forEach {
                if (it.isActive) runtime.cancel(it.id, it.runId)
                automation.forget(it.id)
            }
            runtime.forgetConversation(owner) { app.runtime.clearTaskData(listOf(it)) }
            automation.configure(old)
            app.settings.setPersonalMode(false)
            app.providers.remove(profile.id)
        }
    }
}
