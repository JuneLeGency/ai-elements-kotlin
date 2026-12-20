package dev.ai.elements.demo

import android.os.Bundle
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.demo.data.TaskSpendSettings
import dev.ai.elements.harness.runtime.DeliveryChannel
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Disposable emulator build only. No API key is stored on Android. */
class LiveWorkEvaluationTest {
    @Test fun scheduledModelReturnsToOriginalChat() = evaluate(true)
    @Test fun chatTaskTriggersExactlyOneBrief() = evaluate(false)

    private fun evaluate(scheduled: Boolean) = runBlocking<Unit> {
        val instrument = InstrumentationRegistry.getInstrumentation()
        val args = InstrumentationRegistry.getArguments()
        val port = args.getString("evalPort")?.toIntOrNull()
        val model = args.getString("evalModel").orEmpty()
        assumeTrue(port != null && port in 1024..65535 && model.isNotBlank())
        check(instrument.targetContext.packageName == "dev.ai.elements.demo.eval")
        val profile = ProviderProfile(UUID.randomUUID().toString(), "Live eval", ProviderKind.OPENAI,
            "http://127.0.0.1:$port/v1", model, useTools = true)
        val app = resetDemoApp(profile).also { it.leanAgent() }
        val runtime = app.runtime
        val automation = app.personalAutomation
        val original = automation.policy.value
        val owner = runtime.routeOwner(profile)
        val pricing = TaskSpendSettings(owner, "1", "2", "0.10", "1", "2")
        val chat = UUID.randomUUID().toString()
        val prompt = "Use calculate exactly once to evaluate 317 * 29 + 13. Return the integer only."
        var scheduleId: String? = null
        var lag = 0L
        val started = SystemClock.elapsedRealtime()
        val name = if (scheduled) "schedule" else "brief"
        fun current() = app.tasks.tasks.value.singleOrNull { it.conversationId == chat }
        try {
            assertTrue(app.agents.saveSpending(profile.id, null, pricing))
            automation.configure(DeliveryPreferences(channels = setOf(DeliveryChannel.CHAT),
                briefOwner = owner, briefConsent = UUID.randomUUID().toString()))
            withTimeout(150_000) {
                if (scheduled) {
                    app.settings.setPersonalMode(true)
                    val tool = runtime.scheduler.forConversation(chat, "scheduled:${runtime.localTaskAgent}")
                        .tools().single { it.name == "schedule_task" }
                    assertTrue(tool.requiresApproval)
                    val due = Instant.now().plusSeconds(12)
                    scheduleId = tool.execute(buildJsonObject {
                        put("title", "Scheduled evaluation")
                        put("prompt", prompt)
                        put("at", due.toString())
                    }).substringAfter("(id ").substringBefore(")")
                    app.settings.setPersonalMode(false)
                    assertNull(current())
                    val result = runtime.scheduler.tasks.first { rows ->
                        rows.any { it.id == scheduleId && (it.lastRunAt != null || it.lastError != null) }
                    }.single { it.id == scheduleId }
                    assertNull(result.lastError)
                    assertTrue("9206" in result.lastResult.orEmpty())
                    lag = requireNotNull(current()).createdAt - due.toEpochMilli()
                    assertTrue(lag >= -100)
                } else {
                    app.tasks.submit(chat, runtime.chatTaskAgent(), prompt)
                }
                val report = automation.reports.first { list -> list.any { it.conversationId == chat } }
                    .single { it.conversationId == chat }
                val task = requireNotNull(current())
                assertEquals(task.runId, report.runId)
                assertEquals(AgentTaskStatus.COMPLETED, task.status)
                assertEquals(1, task.attempts.size)
                assertTrue("9206" in report.summary)
                val tool = task.messages.flatMap { it.parts }.filterIsInstance<ToolPart>().single()
                assertEquals("calculate", tool.name)
                assertEquals("9206", tool.output)
                if (scheduled) {
                    assertFalse(runtime.mayWake(task))
                    assertEquals(2, runtime.spendEntries(task).size)
                } else {
                    withTimeout(55_000) {
                        automation.briefs.first { list -> list.any { it.runId == task.runId && it.text.isNotBlank() } }
                    }
                    automation.generateBriefs()
                    assertEquals(3, runtime.spendEntries(task).size)
                    assertEquals(1, automation.briefs.value.count { it.runId == task.runId })
                }

            }
        } finally {
            val elapsed = SystemClock.elapsedRealtime() - started
            scheduleId?.let { runtime.scheduler.cancel(it) }
            val task = current()
            val rows = task?.let { runtime.spendEntries(it) }.orEmpty()
            val tools = task?.messages.orEmpty().flatMap { it.parts }.filterIsInstance<ToolPart>()
                .joinToString(",") { if (it.name == "calculate") it.name else "other" }.ifEmpty { "none" }
            instrument.sendStatus(2, Bundle().apply {
                putString("harnessEval", "case=$name tools=$tools requests=${rows.size} " +
                    "unknown=${rows.count { it.estimatedUsd == null }} input=${rows.sumOf { it.inputTokens ?: 0L }} " +
                    "output=${rows.sumOf { it.outputTokens ?: 0L }} delayMs=$lag elapsedMs=$elapsed")
            })
            if (task != null) {
                if (task.isActive) app.tasks.cancel(task.id, task.runId)
                app.tasks.forgetConversation(chat) { runtime.clearTaskData(listOf(it)) }
                automation.forget(task.id)
            }
            automation.configure(original)
            app.settings.setPersonalMode(false)
            app.agents.update { it.copy(spending = emptyMap()) }
            app.providers.remove(profile.id)
        }
    }
}
