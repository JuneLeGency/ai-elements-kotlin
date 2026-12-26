package dev.ai.elements.demo

import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.demo.data.ModelFallback
import dev.ai.elements.demo.data.TaskSpendSettings
import dev.ai.elements.harness.runtime.AgentTask
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

class ParallelGoalEvaluationTest {
    @get:Rule val compose = createEmptyComposeRule()

    private fun waitFor(tag: String) = compose.waitUntil(30_000) {
        compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
    }

    private fun tap(tag: String) {
        waitFor(tag)
        compose.onNodeWithTag(tag).performClick()
    }

    private fun show(tag: String) {
        compose.onNodeWithTag("parallel-detail").performScrollToNode(hasTestTag(tag))
        waitFor(tag)
    }

    private fun AgentTask.checkCalculator(result: String) {
        assertEquals(AgentTaskStatus.COMPLETED, status)
        val tool = messages.single().parts.filterIsInstance<ToolPart>().single()
        assertEquals("calculate", tool.name)
        assertEquals(result, tool.output)
        assertTrue(requireNotNull(parallelResult()).contains(result))
    }

    @Test fun reopenFromTaskCenter() {
        val args = InstrumentationRegistry.getArguments()
        val cost = args.getString("cost") == "true"
        val dag = args.getString("dag") == "true"
        val phase = args.getString("goalPhase")
        assumeTrue(phase == "parallel-start" || phase == "parallel-resume")
        val app = ApplicationProvider.getApplicationContext<DemoApplication>()
        check(app.packageName.startsWith("dev.ai.elements.demo.recovery."))
        val ready = app.filesDir.resolve("parallel-ready")
        fun snapshot(name: String) {
            compose.waitForIdle()
            val image = compose.onNodeWithTag("task-center-panel").captureToImage().asAndroidBitmap()
            app.filesDir.resolve("$name.png").outputStream().use {
                check(image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
            }
        }
        if (phase == "parallel-start") {
            // Only this isolated package uses the Chinese UI. The shared system locale is unchanged.
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                app.getSystemService(android.app.LocaleManager::class.java).applicationLocales =
                    android.os.LocaleList.forLanguageTags("zh-CN")
            }
            val port = requireNotNull(args.getString("evalPort")).toInt()
            require(port in 1024..65535)
            val profile = ProviderProfile("parallel-eval", "Parallel", ProviderKind.OPENAI,
                "http://127.0.0.1:$port/v1", args.getString("modelId") ?: "qwen3.6-flash", useTools = true)
            app.getSharedPreferences("demo-permissions", android.content.Context.MODE_PRIVATE)
                .edit().putBoolean("asked-notifications", true).commit()
            app.providers.upsert(profile)
            app.providers.select(profile.id)
            app.providers.setApiKey(profile.id, requireNotNull(args.getString("fixtureId")))
            app.settings.setPersonalMode(true)
            val limits = TaskSpendSettings(app.runtime.routeOwner(profile), "1", "2", "0.1", "1", "2")
            runBlocking {
                if (dag) assertTrue(app.agents.saveFallback(app.agents.settings.value.fallback,
                    ModelFallback(limits.owner, "qwen-plus", tasks = true)))
                assertTrue(app.agents.saveSpending(profile.id, null, if (dag)
                    limits.copy(backup = "qwen-plus", backupInput = "1", backupOutput = "2") else limits))
            }
        }
        runBlocking { app.tasks.restore() }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            tap("chat-mode")
            tap("open-task-center")
            if (phase == "parallel-start") {
                tap("parallel-new")
                fun enter(tag: String, text: String) {
                    compose.onNodeWithTag("parallel-input-$tag").performScrollTo().performTextReplacement(text)
                    scenario.hideKeyboard()
                }
                if (cost) {
                    tap("cost-mode")
                    enter("goal", "合计差旅费，车票 3 张每张 86 元，住宿 2 晚每晚 175 元。")
                } else {
                    enter("a", "Rail: calculate 3 * 86 once. Reply with the integer only.")
                    enter("b", "Hotel: calculate 2 * 175 once. Reply with the integer only.")
                    if (dag) {
                        fun select(tag: String) = compose.onNodeWithTag("parallel-$tag").performScrollTo().performClick()
                        select("add")
                        enter("c", "Check: calculate the sum of the two supplied costs once. Reply with the integer only.")
                        select("edge-a-c")
                        select("edge-b-c")
                        select("role-c")
                        tap("parallel-role-c-REVIEWER")
                        select("alt-c")
                        enter("join", "Calculate A + B minus 40. C is only a cross-check. Reply with the integer only.")
                    } else enter("join", "Calculate the sum of A and B minus 40. Reply with the integer only.")
                }
                tap("parallel-start")
                waitFor("parallel-dependencies")
                val parent = app.tasks.tasks.value.single()
                val journal = app.runtime.parallelGoal(parent.id)
                val rows = runBlocking {
                    withTimeout(120_000) {
                        journal.children.first { list ->
                            list?.firstOrNull { it.status == AgentTaskStatus.FAILED }?.let { failed ->
                                error("Failed step ${failed.agent}, tools: " +
                                    failed.messages.flatMap { it.parts.filterIsInstance<ToolPart>() }.map { it.name to it.state })
                            }
                            list?.any { it.agent == "a" && it.parallelResult() != null } == true &&
                                list.any { it.agent == "b" && it.isActive } && list.none { it.agent == "c" || it.agent == "join" }
                        }!!
                    }
                }
                val rail = rows.single { it.agent == "a" }
                rail.checkCalculator("258")
                waitFor("parallel-count-1")
                if (dag) show("parallel-node-c")
                show("parallel-step-a")
                tap("parallel-step-a")
                show("parallel-call-a-1-0")
                snapshot("parallel-running")
                app.filesDir.resolve("rail-execution").writeText(rail.runId)
                ready.writeText("ready")
                runBlocking<Unit> { withTimeout(120_000) { awaitCancellation() } }
            } else {
                val original = app.tasks.tasks.value.single()
                assertEquals(AgentTaskStatus.INTERRUPTED, original.status)
                assertTrue(original.restartable)
                tap("agent-task-${original.id}")
                waitFor("parallel-count-1")
                val journal = app.runtime.parallelGoal(original.id)
                assertEquals(AgentTaskStatus.INTERRUPTED, journal.children.value!!.single { it.agent == "b" }.status)
                if (dag) {
                    tap("parallel-advice")
                    waitFor("parallel-suggestion")
                    compose.onNodeWithTag("parallel-suggestion").assertTextContains("B", substring = true)
                    assertEquals(original.runId, app.tasks.tasks.value.single().runId)
                    assertEquals(2, journal.children.value!!.size)
                }
                show("parallel-step-a")
                tap("parallel-step-a")
                show("parallel-call-a-1-0")
                snapshot("parallel-interrupted")
                tap("restart-task")
                waitFor("confirm-task-recovery")
                assertTrue(app.runtime.taskPolicy(original).allowLocalRestart)
                compose.onNodeWithTag("confirm-task-recovery").performSemanticsAction(SemanticsActions.OnClick)
                // The dialog launches recovery on Compose's dispatcher. Advance the test clock
                // until the new run is admitted before waiting for its background model work.
                compose.waitUntil(20_000) { app.tasks.tasks.value.single().runId != original.runId }
                compose.waitUntil(120_000) { !app.tasks.tasks.value.single().isActive }
                val done = app.tasks.tasks.value.single()
                assertEquals(journal.children.value?.map { it.agent to it.status }.toString(), AgentTaskStatus.COMPLETED, done.status)
                assertEquals(2, done.attempts.size)
                val rows = requireNotNull(journal.children.value)
                val rail = rows.single { it.agent == "a" }
                assertEquals(app.filesDir.resolve("rail-execution").readText(), rail.runId)
                rail.checkCalculator("258")
                assertEquals(2, rows.count { it.agent == "b" })
                rows.last { it.agent == "b" }.checkCalculator("350")
                val total = rows.single { it.agent == "join" }
                if (cost) {
                    val plan = requireNotNull(journal.costPlan.value)
                    assertTrue(plan.audit && plan.verified(total))
                    assertEquals("608", total.parallelResult())
                    show("cost-audit")
                    show("cost-verified")
                } else total.checkCalculator("568")
                if (dag || cost) rows.single { it.agent == "c" }.checkCalculator("608")
                show(if (dag || cost) "parallel-count-4" else "parallel-count-3")
                snapshot("parallel-completed")
                show("parallel-step-b")
                tap("parallel-step-b")
                show("parallel-history-b-1")
                show("parallel-call-b-2-0")
                snapshot("parallel-history")
                if (dag || cost) {
                    show("parallel-step-c")
                    tap("parallel-step-c")
                    show("parallel-call-c-1-0")
                    snapshot("parallel-review")
                }
                show("parallel-step-join")
                tap("parallel-step-join")
                show("parallel-call-join-1-0")
                show("parallel-final")
                compose.onNodeWithTag("parallel-final").assertTextContains(if (cost) "608" else "568", substring = true)
                snapshot("parallel-total")
                val spend = runBlocking { app.runtime.spendEntries(done) }
                if (cost) {
                    val tools = rows.flatMap { row -> row.messages.flatMap { it.parts.filterIsInstance<ToolPart>() } }
                    assertEquals(4, tools.size)
                    assertEquals(9 - tools.count { it.id.startsWith("local-check-") }, spend.size)
                } else assertEquals(if (dag) 10 else 7, spend.size)
                if (dag) {
                    assertEquals(2, spend.count { it.model == "qwen-plus" })
                    runBlocking { assertTrue(app.agents.saveFallback(app.agents.settings.value.fallback, ModelFallback())) }
                    assertTrue(runCatching { app.runtime.taskPolicy(done) }.isFailure)
                }
                assertEquals(1, spend.count { it.estimatedUsd == null })
            }
        }
    }
}
