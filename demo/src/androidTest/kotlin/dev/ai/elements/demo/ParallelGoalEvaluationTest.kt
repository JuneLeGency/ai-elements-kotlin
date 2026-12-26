package dev.ai.elements.demo

import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.core.model.ToolPart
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
                "http://127.0.0.1:$port/v1", "qwen3.6-flash", useTools = true)
            app.getSharedPreferences("demo-permissions", android.content.Context.MODE_PRIVATE)
                .edit().putBoolean("asked-notifications", true).commit()
            app.providers.upsert(profile)
            app.providers.select(profile.id)
            app.providers.setApiKey(profile.id, requireNotNull(args.getString("fixtureId")))
            app.settings.setPersonalMode(true)
            val limits = TaskSpendSettings(app.runtime.routeOwner(profile), "1", "2", "0.1", "1", "2")
            runBlocking { assertTrue(app.agents.saveSpending(profile.id, null, limits)) }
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
                enter("a", "Rail: calculate 3 * 86 once. Reply with the integer only.")
                enter("b", "Hotel: calculate 2 * 175 once. Reply with the integer only.")
                enter("join", "Calculate the sum of A and B minus 40. Reply with the integer only.")
                tap("parallel-start")
                waitFor("parallel-dependencies")
                val parent = app.tasks.tasks.value.single()
                val journal = app.runtime.parallelGoal(parent.id)
                val rows = runBlocking {
                    withTimeout(120_000) {
                        journal.children.first { list ->
                            list?.any { it.agent == "a" && it.parallelResult() != null } == true &&
                                list.any { it.agent == "b" && it.isActive } && list.none { it.agent == "join" }
                        }!!
                    }
                }
                val rail = rows.single { it.agent == "a" }
                rail.checkCalculator("258")
                waitFor("parallel-count-1")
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
                tap("parallel-step-a")
                show("parallel-call-a-1-0")
                snapshot("parallel-interrupted")
                tap("restart-task")
                tap("confirm-task-recovery")
                // The dialog launches recovery on Compose's dispatcher. Advance the test clock
                // until the new run is admitted before waiting for its background model work.
                compose.waitUntil(20_000) { app.tasks.tasks.value.single().runId != original.runId }
                compose.waitUntil(120_000) { !app.tasks.tasks.value.single().isActive }
                val done = app.tasks.tasks.value.single()
                assertEquals(AgentTaskStatus.COMPLETED, done.status)
                assertEquals(2, done.attempts.size)
                val rows = requireNotNull(journal.children.value)
                val rail = rows.single { it.agent == "a" }
                assertEquals(app.filesDir.resolve("rail-execution").readText(), rail.runId)
                rail.checkCalculator("258")
                assertEquals(2, rows.count { it.agent == "b" })
                rows.last { it.agent == "b" }.checkCalculator("350")
                rows.single { it.agent == "join" }.checkCalculator("568")
                show("parallel-count-3")
                snapshot("parallel-completed")
                show("parallel-step-b")
                tap("parallel-step-b")
                show("parallel-history-b-1")
                show("parallel-call-b-2-0")
                snapshot("parallel-history")
                show("parallel-step-join")
                tap("parallel-step-join")
                show("parallel-call-join-1-0")
                show("parallel-final")
                compose.onNodeWithTag("parallel-final").assertTextContains("568", substring = true)
                snapshot("parallel-total")
                val spend = runBlocking { app.runtime.spendEntries(done) }
                assertEquals(7, spend.size)
                assertEquals(1, spend.count { it.estimatedUsd == null })
            }
        }
    }
}
