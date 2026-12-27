package dev.ai.elements.demo

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.core.model.ReasoningPart
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class RunTranscriptEvaluationTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun inspectStreamingTranscriptAndOriginalReceipt() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val args = InstrumentationRegistry.getArguments()
        val mode = args.getString("goalPhase")
        assumeTrue(mode in setOf("transcript", "transcript-live") && android.os.Build.VERSION.SDK_INT >= 33)
        val live = mode == "transcript-live"
        val app = ApplicationProvider.getApplicationContext<DemoApplication>()
        check(app.packageName.startsWith("dev.ai.elements.demo.recovery.transcript"))
        val port = requireNotNull(args.getString("evalPort")).toInt()
        require(port in 1024..65535)
        val profile = ProviderProfile("transcript", "Bailian", ProviderKind.OPENAI,
            "http://127.0.0.1:$port/v1", requireNotNull(args.getString("modelId")), useTools = true)
        app.getSystemService(android.app.LocaleManager::class.java).applicationLocales =
            android.os.LocaleList.forLanguageTags("zh-CN")
        resetDemoApp(profile)
        app.leanAgent()
        app.providers.setApiKey(profile.id, requireNotNull(args.getString("fixtureId")))
        app.settings.selectChatMode(true)
        val evidence = args.getString("evidenceId")?.let {
            require(it.matches(Regex("[a-zA-Z0-9]{1,32}")))
            app.filesDir.resolve("proof-$it").also { dir -> check(dir.mkdir()) }
        } ?: app.filesDir
        fun shot(name: String) {
            Thread.sleep(400)
            evidence.resolve("$name.png").outputStream().use {
                check(inst.uiAutomation.takeScreenshot().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
            }
        }
        fun mark(name: String) = evidence.resolve(name).writeText("ok")
        fun waitFor(matcher: SemanticsMatcher, timeout: Long = 15000) {
            compose.waitUntil(timeout) {
                if (!compose.mainClock.autoAdvance) compose.mainClock.advanceTimeBy(50)
                compose.onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            }
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            // A physical test phone may retain earlier runs. Never select or clear them.
            val previous = app.tasks.tasks.value.mapTo(mutableSetOf()) { it.runId }
            fun task() = app.tasks.tasks.value.singleOrNull { it.runId !in previous }
            try {
                compose.submitTaskText("请用 Markdown 简洁介绍周末路线。以二级标题「周末路线」开头，包含加粗文字、一个 mermaid 代码块（flowchart LR，车站到美术馆再到公园）和两行表格。不要调用工具。")
                scenario.hideKeyboard()
                compose.waitUntil(20000) { task() != null }
                val run = requireNotNull(task()).runId
                waitFor(hasTestTag("progress-$run"))
                compose.onNodeWithTag("progress-$run").performClick()
                compose.mainClock.autoAdvance = false
                waitFor(hasTestTag("agent-run-progress"))
                if (!live) {
                    compose.waitUntil(12000) {
                        task()?.messages?.lastOrNull()?.parts?.any { it is ReasoningPart && it.isStreaming } == true
                    }
                    waitFor(hasText("正在梳理行程。", substring = true), 6000)
                    mark("first")
                    waitFor(hasText("接下来整理换乘路线。", substring = true))
                    shot("thinking")
                    mark("second")
                    waitFor(hasText("周末路线"))
                    waitFor(hasTestTag("mermaid"))
                    compose.onNodeWithContentDescription(app.getString(dev.ai.elements.ui.R.string.ai_open_diagram_full)).assertIsNotEnabled()
                    shot("partial")
                    mark("partial")
                    val expand = hasContentDescription(app.getString(dev.ai.elements.ui.R.string.ai_open_diagram_full))
                    compose.waitUntil(12000) {
                        compose.mainClock.advanceTimeBy(64)
                        compose.onAllNodes(expand and isEnabled()).fetchSemanticsNodes().isNotEmpty()
                    }
                    waitFor(hasTestTag("inline-rendered") and hasAnyAncestor(hasTestTag("agent-run-progress")))
                    compose.mainClock.advanceTimeBy(500)
                    Thread.sleep(500)
                    shot("diagram")
                    mark("diagram")
                }
                var sawStreamingSummary = false
                compose.waitUntil(180000) {
                    compose.mainClock.advanceTimeBy(64)
                    if (live && !sawStreamingSummary && task()?.messages?.lastOrNull()?.parts?.any {
                            it is ReasoningPart && it.isStreaming && it.text.isNotBlank()
                        } == true) {
                        sawStreamingSummary = compose.onAllNodes(hasTestTag("reasoning") and
                            hasAnyAncestor(hasTestTag("agent-run-progress")), true).fetchSemanticsNodes().isNotEmpty()
                    }
                    task()?.isActive == false
                }
                compose.mainClock.autoAdvance = true
                check(task()?.status == AgentTaskStatus.COMPLETED)
                if (live) {
                    val supplied = task()?.messages?.lastOrNull()?.parts?.any { it is ReasoningPart && it.text.isNotBlank() } == true
                    evidence.resolve("stream-proof").writeText("supplied=$supplied visible=$sawStreamingSummary")
                }
                waitFor(hasTestTag("agent-run-history"))
                val list = compose.onNodeWithTag("agent-run-history")
                list.performScrollToNode(hasTestTag("mermaid"))
                waitFor(hasTestTag("inline-rendered") and hasAnyAncestor(hasTestTag("agent-run-history")))
                Thread.sleep(800)
                shot("completed")
                compose.onNodeWithTag("close-tasks").performClick()
                val receipt = hasTestTag("agent-task-${requireNotNull(task()).id}") and
                    hasAnyAncestor(hasTestTag("chat-report-$run"))
                waitFor(receipt)
                compose.onNode(receipt).performClick()
                waitFor(hasTestTag("run-detail-$run"))
                waitFor(hasTestTag("agent-run-history"))
                list.performScrollToNode(hasTestTag("mermaid"))
                val inHistory = hasAnyAncestor(hasTestTag("agent-run-history"))
                waitFor(hasTestTag("inline-rendered") and hasAnyAncestor(hasTestTag("mermaid")) and inHistory)
                shot("replay")
                if (!live) {
                    val reason = hasClickAction() and hasAnyAncestor(hasTestTag("reasoning")) and inHistory
                    list.performScrollToNode(hasTestTag("reasoning"))
                    compose.onNode(reason).performClick()
                    waitFor(hasText("接下来整理换乘路线。", substring = true) and inHistory)
                    compose.onNode(reason).performClick()
                    list.performScrollToNode(hasTestTag("mermaid"))
                }
                compose.onNode(hasContentDescription(app.getString(dev.ai.elements.ui.R.string.ai_open_diagram_full)) and inHistory)
                    .performClick()
                waitFor(hasTestTag("mermaid-fullscreen"))
                waitFor(hasTestTag("inline-rendered") and hasAnyAncestor(hasTestTag("mermaid-fullscreen")))
                shot("fullscreen")
                val fit = hasTestTag("diagram-fit")
                waitFor(fit and isNotEnabled())
                val zoomIn = app.getString(dev.ai.elements.ui.R.string.ai_zoom_in)
                compose.onNodeWithContentDescription(zoomIn).performClick()
                waitFor(fit and isEnabled())
                shot("zoomed")
                compose.onNode(fit).performClick()
                waitFor(fit and isNotEnabled())
                val out = compose.onNodeWithContentDescription(app.getString(dev.ai.elements.ui.R.string.ai_zoom_out))
                out.assertIsNotEnabled()
                compose.onNodeWithContentDescription(zoomIn).performClick()
                waitFor(fit and isEnabled())
                out.assertIsEnabled().performClick()
                waitFor(fit and isNotEnabled())
                shot("restored")
                check(task()?.runId == run)
            } catch (e: Throwable) {
                shot("failure")
                throw e
            } finally { compose.mainClock.autoAdvance = true }
        }
    }
}
