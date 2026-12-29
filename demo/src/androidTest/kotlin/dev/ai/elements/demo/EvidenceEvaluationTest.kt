package dev.ai.elements.demo

import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.demo.data.TaskSpendSettings
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ToolDecision
import dev.ai.elements.harness.planning.GoalDraftStep
import dev.ai.elements.harness.planning.GoalPlanDraft
import dev.ai.elements.harness.planning.TaskPlanStore
import dev.ai.elements.harness.planning.prepareGoal
import dev.ai.elements.harness.runtime.FileTaskStore
import dev.ai.elements.harness.runtime.TaskRuntime
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.emitAll
import dev.ai.elements.core.model.ToolState
import dev.ai.elements.demo.data.ResearchSettings
import dev.ai.elements.demo.data.SearchSettings

class EvidenceEvaluationTest {
    @get:Rule val compose = createEmptyComposeRule()

    private fun waitFor(tag: String) = compose.waitUntil(30_000) {
        compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
    }

    private fun tap(tag: String) {
        waitFor(tag)
        compose.onNodeWithTag(tag).performClick()
    }

    // Seed a deliberately malformed expression before dispatch. The actual calculator,
    // model, policy, receipts and spending ledger all use the normal Demo implementation.
    private suspend fun repairFixture(app: DemoApplication) = kotlinx.coroutines.coroutineScope {
        val runtime = TaskRuntime(this, FileTaskStore(app.filesDir.resolve("repair-fixture.json")),
            policy = app.runtime::taskPolicy) { task, approver ->
            ChatBackend { history -> flow {
                val plan = TaskPlanStore(app.filesDir.resolve("task-data/plans"), task.id, task.runId)
                plan.prepareGoal({ true }, { true }, { _, _, _ -> false }) {
                    GoalPlanDraft(listOf(GoalDraftStep("a",
                        """{"tool":"calculate","arguments":{"expression":"(37 * 9"}}""",
                        activeForm = "calculator product")))
                }
                emitAll(app.runtime.taskBackend(task, approver).stream(history))
            } }
        }
        val id = runtime.submit("test", app.runtime.interpretedAgent(), "Calculate (37 * 9) with the calculator.")
        val run = runtime.tasks.value.single().runId
        val done = withTimeout(90_000) { requireNotNull(runtime.await(id, run)) }
        val parts = done.messages.flatMap { it.parts.filterIsInstance<ToolPart>() }
        assertEquals(AgentTaskStatus.COMPLETED, done.status)
        assertEquals(listOf(ToolState.OUTPUT_ERROR, ToolState.OUTPUT_AVAILABLE), parts.map { it.state })
        assertNotEquals(parts.first().id, parts.last().id)
        assertEquals("333", parts.last().output)
        assertTrue(done.messages.last().text.startsWith(app.getString(R.string.goal_supported)))
        val plan = TaskPlanStore(app.filesDir.resolve("task-data/plans"), id, run)
        assertEquals(parts.last().id, plan.executionFor("a"))
        assertEquals(2, app.runtime.spendEntries(done).size)
    }

    @Test fun recoverLocalGuideMiss() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("goalPhase") == "guide-repair")
        val app = ApplicationProvider.getApplicationContext<DemoApplication>()
        check(app.packageName.startsWith("dev.ai.elements.demo.recovery.workspace"))
        val stamp = requireNotNull(args.getString("evidenceId"))
        require(stamp.matches(Regex("[a-f0-9]{12}")))
        val port = requireNotNull(args.getString("evalPort")).toInt()
        require(port in 1024..65535)
        val profile = ProviderProfile("guide-repair", "Bailian", ProviderKind.OPENAI,
            "http://127.0.0.1:$port/v1", requireNotNull(args.getString("modelId")), useTools = true)
        resetDemoApp(profile)
        app.leanAgent()
        app.providers.setApiKey(profile.id, requireNotNull(args.getString("fixtureId")))
        app.settings.selectChatMode(true)
        runBlocking {
            check(app.agents.saveResearch(app.agents.settings.value.research, ResearchSettings(guides = true, tasks = true)))
            app.tasks.restore()
        }
        val existing = app.tasks.tasks.value.map { it.id }.toSet()
        fun row() = app.tasks.tasks.value.singleOrNull { it.id !in existing }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            tap("agent-task-bar")
            tap("goal-new")
            waitFor("goal-query")
            compose.onNodeWithTag("goal-query").performTextReplacement(
                "在内置指南中先用完整短语“每项限单行长度上限”检索，查出并行任务每项限单行多少字符。再使用计算器将该字符数乘以 2。")
            scenario.hideKeyboard()
            tap("goal-start")
            compose.waitUntil(140000) { row()?.isActive == false }
            val done = requireNotNull(row())
            val calls = done.messages.flatMap { it.parts.filterIsInstance<ToolPart>() }
            val trail = calls.map { it.name to it.state }.toString()
            app.filesDir.resolve("w1-$stamp-result.png").outputStream().use {
                check(compose.onNodeWithTag("task-center-panel").captureToImage().asAndroidBitmap()
                    .compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
            }
            assertEquals(trail, AgentTaskStatus.COMPLETED, done.status)
            assertEquals(trail, listOf("search_knowledge", GUIDE_FRAGMENTS, "calculate"), calls.map { it.name })
            assertEquals("No matching knowledge.", calls.first().output)
            assertEquals(3, calls.map { it.id }.distinct().size)
            assertTrue(calls[1].output.orEmpty().contains("每项限单行 600 字符"))
            assertEquals("1200", calls.last().output)
            assertTrue(done.messages.last().text.startsWith(app.getString(R.string.goal_supported)))
            assertTrue(done.alternativeReads)
            runBlocking { check(app.agents.saveResearch(app.agents.settings.value.research, ResearchSettings())) }
            assertTrue(runCatching { app.runtime.taskPolicy(done) }.isFailure)
        }
    }

    @Test fun interruptBeforeReadingAndReopen() {
        val args = InstrumentationRegistry.getArguments()
        val phase = args.getString("goalPhase")
        assumeTrue(phase == "interpret" || args.getString("evidence") == "true" && phase in setOf("parallel-start", "parallel-resume"))
        val app = ApplicationProvider.getApplicationContext<DemoApplication>()
        check(app.packageName.startsWith("dev.ai.elements.demo.recovery."))
        fun current() = app.tasks.tasks.value.single()
        fun calls() = current().messages.flatMap { it.parts.filterIsInstance<ToolPart>() }
        fun summary() = calls().map { it.name to it.state }.toString()
        fun shot(name: String) {
            compose.waitForIdle()
            val image = compose.onNodeWithTag("task-center-panel").captureToImage().asAndroidBitmap()
            app.filesDir.resolve("$name.png").outputStream().use {
                check(image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
            }
        }
        if (phase == "parallel-start" || phase == "interpret") {
            // Only this isolated package uses the Chinese UI. The shared system locale is unchanged.
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                app.getSystemService(android.app.LocaleManager::class.java).applicationLocales =
                    android.os.LocaleList.forLanguageTags("zh-CN")
            }
            val port = requireNotNull(args.getString("evalPort")).toInt()
            require(port in 1024..65535)
            val profile = ProviderProfile("evidence-eval", "Evidence", ProviderKind.OPENAI,
                "http://127.0.0.1:$port/v1", args.getString("modelId") ?: "qwen3.6-flash", useTools = true)
            app.getSharedPreferences("demo-permissions", android.content.Context.MODE_PRIVATE)
                .edit().putBoolean("asked-notifications", true).commit()
            app.providers.upsert(profile)
            app.providers.select(profile.id)
            app.providers.setApiKey(profile.id, requireNotNull(args.getString("fixtureId")))
            app.settings.setPersonalMode(true)
            val limits = TaskSpendSettings(app.runtime.routeOwner(profile), "1", "2", "0.1", "1", "2")
            runBlocking {
                assertTrue(app.agents.saveSearch(app.agents.settings.value.search,
                    SearchSettings(enabled = true, tasks = true, confirm = false)))
                assertTrue(app.agents.saveResearch(app.agents.settings.value.research,
                    ResearchSettings(web = true, guides = true, tasks = true)))
                assertTrue(app.agents.saveSpending(profile.id, null, limits.copy(
                    toolPerCall = "0.01", toolTask = "0.1", toolAccount = "0.2")))
            }
        }
        runBlocking { app.tasks.restore() }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            tap("chat-mode")
            tap("open-task-center")
            fun awaitDecision() {
                compose.waitUntil(90_000) {
                    app.tasks.tasks.value.singleOrNull()?.let {
                        it.status == AgentTaskStatus.WAITING_APPROVAL || !it.isActive
                    } == true
                }
                assertEquals(summary(), AgentTaskStatus.WAITING_APPROVAL, current().status)
            }
            if (phase == "interpret") {
                val adaptive = args.getString("adaptive") == "true"
                tap("goal-new")
                waitFor("goal-query")
                compose.onNodeWithTag("goal-query").performTextReplacement(
                    if (adaptive) "先在内置指南中检索“每项限单行”，查出并行任务可设置的子任务数上限，再调用计算器将这个上限乘以 9。"
                    else "查内置指南中 AgentHarness 的用途，并计算 37 * 9。")
                scenario.hideKeyboard()
                tap("goal-start")
                compose.waitUntil(120_000) { app.tasks.tasks.value.singleOrNull()?.isActive == false }
                val done = current()
                assertEquals(summary(), AgentTaskStatus.COMPLETED, done.status)
                assertEquals(listOf("calculate", "search_knowledge"), calls().map { it.name }.sorted())
                assertTrue(calls().all { it.state == ToolState.OUTPUT_AVAILABLE })
                if (adaptive) {
                    assertEquals("search_knowledge", calls().first().name)
                    assertTrue("2–6" in calls().first().output.orEmpty())
                    assertTrue("6" in calls().last().input)
                }
                assertEquals(if (adaptive) "54" else "333", calls().single { it.name == "calculate" }.output)
                assertTrue(done.messages.last().text.startsWith(app.getString(R.string.goal_supported)))
                shot("interpreted")
                runBlocking {
                    assertEquals(if (adaptive) 4 else 2, app.runtime.spendEntries(done).size)
                    if (adaptive) repairFixture(app)
                    assertTrue(app.agents.saveResearch(app.agents.settings.value.research, ResearchSettings()))
                }
                assertTrue(runCatching { app.runtime.taskPolicy(done) }.isFailure)
            } else if (phase == "parallel-start") {
                tap("evidence-new")
                waitFor("evidence-query")
                compose.onNodeWithTag("evidence-query").performTextReplacement("Agent Harness Android")
                scenario.hideKeyboard()
                tap("evidence-start")
                awaitDecision()
                assertEquals(summary(), listOf("search_knowledge", "web_search", "web_search", "web_fetch"),
                    calls().map { it.name })
                assertTrue(calls()[1].output.orEmpty().contains("No web results"))
                assertTrue(calls()[2].output.orEmpty().contains("junelegency.github.io"))
                shot("pending")
                app.filesDir.resolve("parallel-ready").writeText(current().id)
                runBlocking<Unit> { withTimeout(120_000) { awaitCancellation() } }
            } else {
                val old = current()
                assertEquals(app.filesDir.resolve("parallel-ready").readText(), old.id)
                assertEquals(AgentTaskStatus.INTERRUPTED, old.status)
                tap("agent-task-${old.id}")
                tap("restart-task")
                waitFor("confirm-task-recovery")
                compose.onNodeWithTag("confirm-task-recovery").performSemanticsAction(SemanticsActions.OnClick)
                compose.waitUntil(20_000) { current().runId != old.runId }
                awaitDecision()
                val read = calls().last()
                assertEquals("web_fetch", read.name)
                assertEquals("""{"url":"https://junelegency.github.io/ai-elements-kotlin/guides/harness/"}""", read.input)
                assertNotEquals(calls().first { it.name == "web_fetch" }.id, read.id)
                runBlocking { assertTrue(app.tasks.decide(old.id, current().runId, read.id, ToolDecision(true))) }
                compose.waitUntil(90_000) { !current().isActive || current().approvalId?.let { it != read.id } == true }
                assertEquals(summary(), AgentTaskStatus.COMPLETED, current().status)
                assertEquals(1, calls().count { it.name == "search_knowledge" })
                assertEquals(2, calls().count { it.name == "web_search" })
                assertEquals(summary(), ToolState.OUTPUT_AVAILABLE, calls().last().state)
                val text = current().messages.last().text
                assertTrue("Missing validated citations", text.split("https://junelegency.github.io/").size >= 3)
                assertFalse(text.contains(app.getString(R.string.evidence_match)))
                shot("checked")
                val finished = current()
                runBlocking {
                    assertEquals(2, app.runtime.spendEntries(finished).size)
                    assertEquals(3, app.runtime.toolSpendEntries(finished).size)
                    assertTrue(app.agents.saveResearch(app.agents.settings.value.research, ResearchSettings()))
                }
                assertTrue(runCatching { app.runtime.taskPolicy(finished) }.isFailure)
            }
        }
    }
}
