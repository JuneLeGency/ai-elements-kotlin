package dev.ai.elements.demo

import androidx.test.platform.app.InstrumentationRegistry
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.ToolApprover
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.harness.runHeadless
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Synthetic long worker report, live parent. Only run with a disposable evaluation package. */
class LiveTaskReadTest {
    @Test fun parentLooksUpCompletedResult() = runBlocking<Unit> {
        val args = InstrumentationRegistry.getArguments()
        val port = args.getString("readPort")?.toIntOrNull()
        val model = args.getString("modelId").orEmpty()
        val code = args.getString("expectedCode").orEmpty()
        assumeTrue(port != null && port in 1024..65535 && model.isNotBlank() && code.length >= 8)
        check(InstrumentationRegistry.getInstrumentation().targetContext.packageName.startsWith("dev.ai.elements.demo.recovery.start"))
        val profile = ProviderProfile(UUID.randomUUID().toString(), "Reader", ProviderKind.OPENAI,
            "http://127.0.0.1:$port/v1", model, useTools = true)
        val app = resetDemoApp(profile).also { it.leanAgent() }
        val owner = UUID.randomUUID().toString()
        val old = app.personalAutomation.policy.value
        try {
            app.personalAutomation.configure(DeliveryPreferences())
            app.settings.setPersonalMode(true)
            withTimeout(120000) {
                val id = app.tasks.submit(owner, app.runtime.chatTaskAgent(), "READER-FIXTURE 请整理北辰项目的验收报告")
                app.personalAutomation.reports.first { list -> list.any { it.taskId == id } }
                fun current() = app.tasks.tasks.value.single { it.conversationId == owner }
                val task = current()
                assertEquals(AgentTaskStatus.COMPLETED, task.status)
                assertTrue(task.messages.last().text.indexOf(code) > 1200)
                assertTrue(app.runtime.coordinates(task))
                val proposal = CoordinationProposal(owner, listOf(task)) { error("Unexpected task mutation") }
                val desk = app.runtime.frontDesk(owner, ToolApprover { false }, proposal)
                val result = runHeadless(desk, "北辰项目之前那份验收报告末尾的最终签收编号是什么？只回复编号。")
                val calls = result.parts.filterIsInstance<ToolPart>()
                assertEquals(listOf("read_task_result"), calls.map { it.name })
                assertFalse(code in calls.single().output.orEmpty())
                assertEquals(task.runId, current().runId)
                assertEquals(1, current().attempts.size)
                val answer = result.text.trim()
                val codes = Regex("BC-[0-9A-F]{8}").findAll(answer).map { it.value }.toList()
                assertEquals(listOf(code), codes)
                InstrumentationRegistry.getInstrumentation().sendStatus(2, android.os.Bundle().apply {
                    putString("taskRead", "lookup=true exact=${answer == code}")
                })
                assertEquals(code, answer)
            }
        } finally {
            app.tasks.tasks.value.filter { it.conversationId == owner }.forEach {
                if (it.isActive) app.tasks.cancel(it.id, it.runId)
                app.personalAutomation.forget(it.id)
            }
            app.tasks.forgetConversation(owner) { app.runtime.clearTaskData(listOf(it)) }
            app.personalAutomation.configure(old)
            app.settings.setPersonalMode(false)
            app.providers.remove(profile.id)
        }
    }
}
