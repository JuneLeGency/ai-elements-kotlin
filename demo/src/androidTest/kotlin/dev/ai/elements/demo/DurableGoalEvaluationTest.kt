package dev.ai.elements.demo

import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.demo.data.ExecutionMode
import dev.ai.elements.demo.data.SearchSettings
import dev.ai.elements.harness.runtime.AgentTask
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class DurableGoalEvaluationTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun coordinate() {
        val args = InstrumentationRegistry.getArguments()
        val phase = args.getString("goalPhase")
        assumeTrue(phase == "durable" || phase == "durable-reopen")
        val app = ApplicationProvider.getApplicationContext<DemoApplication>()
        check(app.packageName.startsWith("dev.ai.elements.demo.recovery."))
        val port = requireNotNull(args.getString("evalPort")).toInt()
        require(port in 1024..65535)
        val profile = ProviderProfile("durable-test", "Local", ProviderKind.OPENAI,
            "http://127.0.0.1:$port/v1", requireNotNull(args.getString("modelId")), useTools = true)
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            app.getSystemService(android.app.LocaleManager::class.java).applicationLocales =
                android.os.LocaleList.forLanguageTags("zh-CN")
        }
        if (phase == "durable") {
            resetDemoApp(profile)
            app.leanAgent()
            app.agents.update { it.copy(search = SearchSettings(enabled = true, tasks = true)) }
            app.providers.setApiKey(profile.id, requireNotNull(args.getString("fixtureId")))
            app.settings.selectChatMode(true)
        }
        fun node(tag: String): SemanticsNodeInteraction {
            compose.waitUntil(20_000) { compose.onAllNodesWithTag(tag, true).fetchSemanticsNodes().size == 1 }
            return compose.onNodeWithTag(tag, true)
        }
        fun shot(name: String, dialog: Boolean = false) {
            val image = (if (dialog) compose.onNode(isDialog()) else compose.onRoot()).captureToImage().asAndroidBitmap()
            app.filesDir.resolve("$name.png").outputStream().use {
                check(image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
            }
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var vm: ChatViewModel
            scenario.onActivity { vm = ViewModelProvider(it)[ChatViewModel::class.java] }
            val owner = vm.conversationId.value
            fun tasks() = app.tasks.tasks.value.filter { it.conversationId == owner }
            fun row(id: String) = tasks().single { it.id == id }
            fun submit(text: String) {
                compose.submitTaskText(text)
                scenario.hideKeyboard()
            }
            fun reported(id: String) {
                compose.waitUntil(45_000) {
                    app.personalAutomation.reports.value.any { it.runId == row(id).runId && it.taskId == id }
                }
                assertEquals(AgentTaskStatus.COMPLETED, row(id).status)
            }
            val marker = app.filesDir.resolve("durable-ready")
            if (phase == "durable") {
                app.settings.setSingleChat(owner)
                submit("第一份报告，请只回复 SEED73，不调用工具。")
                compose.waitUntil(20_000) { tasks().size == 1 }
                val first = tasks().single()
                reported(first.id)
                submit("第二份报告，调用一次 web_search 搜索 Android，完成后只回复 LAKE42。")
                compose.waitUntil(40_000) { tasks().any { it.approvalId != null } }
                val second = tasks().single { it.approvalId != null }
                fun after(label: String, manual: Boolean): AgentTask {
                    val instruction = "$label 请只列出两个报告里的英文数字代号，不要解释。"
                    // Both commands use the composer. Wait for the previous dialog to leave
                    // the semantics tree before clicking the next send button.
                    compose.waitForIdle()
                    submit("等这些任务都完成后，$instruction")
                    compose.waitUntil(10_000) { vm.goalDraft.value != null }
                    node("goal-source-${first.id}").performScrollTo().performClick()
                    node("goal-source-${second.id}").performScrollTo().performClick()
                    if (manual) node("goal-review").performScrollTo().performClick()
                    if (!manual) shot("selection", true)
                    node("goal-commit").performClick()
                    compose.waitUntil(15_000) { tasks().any { it.goal.startsWith(label) } }
                    compose.waitUntil(10_000) { compose.onAllNodesWithTag("goal-commit").fetchSemanticsNodes().isEmpty() }
                    val task = tasks().single { it.goal.startsWith(label) }
                    assertEquals(AgentTaskStatus.QUEUED, task.status)
                    assertEquals(listOf(first.id, second.id), task.dependencies().required.map { it.taskId })
                    return task
                }
                val auto = after("AUTO_JOIN", false)
                val manual = after("REVIEW_JOIN", true)
                node("coord-summary").performClick()
                node("goal-progress-${auto.id}")
                shot("waiting", true)
                node("coord-close").performClick()
                node("approve").performScrollTo().performClick()
                reported(second.id)
                reported(auto.id)
                assertEquals(AgentTaskStatus.QUEUED, row(manual.id).status)
                val result = row(auto.id).messages.last().text
                assertTrue(result.contains("SEED73") && result.contains("LAKE42"))
                assertTrue(vm.chatState.value.messages.isEmpty())
                marker.writeText(listOf(auto.id, auto.runId, manual.id, manual.runId).joinToString("\n"))
                runBlocking { kotlinx.coroutines.withTimeout(90_000) { kotlinx.coroutines.awaitCancellation() } }
            } else {
                val (autoId, autoRun, manualId, manualRun) = marker.readLines()
                runBlocking { app.tasks.restore() }
                assertEquals(autoRun, row(autoId).runId)
                assertEquals(AgentTaskStatus.COMPLETED, row(autoId).status)
                assertEquals(manualRun, row(manualId).runId)
                assertEquals(AgentTaskStatus.QUEUED, row(manualId).status)
                submit("汇总任务")
                node("goal-release").performScrollTo()
                shot("review", true)
                node("goal-release").performClick()
                reported(manualId)
                assertEquals(manualRun, row(manualId).runId)
                assertEquals(1, row(manualId).attempts.size)
                assertEquals(1, app.personalAutomation.reports.value.count { it.runId == autoRun })
                node("chat-mode").performClick()
                node("mode-classic").performClick()
                assertEquals(ExecutionMode.INLINE, app.settings.executionMode.value)
                submit("CLASSIC_ONLY Reply only READY. No tools.")
                compose.waitUntil(45_000) { !vm.chatState.value.isBusy && vm.chatState.value.messages.lastOrNull()?.text?.contains("READY") == true }
                assertEquals(4, tasks().size)
                shot("classic")
                node("chat-mode").performClick()
                node("mode-personal").performClick()
                app.settings.setExecutionMode(ExecutionMode.AUTO)
                scenario.onActivity {
                    assertTrue(vm.send("第一份报告有点简略，能让它再解释一下代号是什么意思吗？先给我确认一下。"))
                }
                compose.waitUntil(50_000) { vm.command.value != null && !vm.chatState.value.isBusy }
                val proposal = requireNotNull(vm.command.value)
                assertTrue(proposal.proposed)
                assertEquals(4, tasks().size)
                if (proposal.target == null) {
                    node("task-choice-${tasks().first().id}").performScrollTo().performClick()
                }
                node("task-command-confirm")
                assertTrue(vm.command.value?.target?.goal?.startsWith("第一份报告") == true)
                shot("suggestion", true)
                scenario.onActivity { vm.dismissCommand() }
                assertEquals(4, tasks().size)
                assertTrue(tasks().all { it.attempts.size == 1 })
                app.settings.setExecutionMode(ExecutionMode.BACKGROUND)
                val source = tasks().single { it.goal.startsWith("第一份报告") }
                node("coord-summary").performClick()
                node("goal-create").performClick()
                node("goal-instruction").performTextReplacement("STALE_JOIN 请汇总原结果")
                scenario.hideKeyboard()
                node("goal-source-${source.id}").performScrollTo().performClick()
                node("goal-review").performScrollTo().performClick()
                node("goal-commit").performClick()
                compose.waitUntil(15_000) { tasks().any { it.goal.startsWith("STALE_JOIN") } }
                val stale = tasks().single { it.goal.startsWith("STALE_JOIN") }
                assertEquals(AgentTaskStatus.QUEUED, stale.status)
                submit("追问第一份报告：请只回复 NEXT29，不要调用工具。")
                node("task-command-confirm").performClick()
                compose.waitUntil(40_000) { row(source.id).runId != source.runId && row(stale.id).status == AgentTaskStatus.FAILED }
                assertNull(row(stale.id).attempts.single().startedAt)
                reported(source.id)
                assertEquals(1, row(autoId).attempts.size)
                compose.waitUntil(15_000) { app.personalAutomation.reports.value.any { it.runId == stale.runId } }
                node("coord-summary").performClick()
                node("coord-row-${stale.runId}")
                node("goal-progress-${stale.id}").assertTextContains("0/1", substring = true)
                shot("stale", true)
            }
        }
    }
}
