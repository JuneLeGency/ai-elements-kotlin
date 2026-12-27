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
import dev.ai.elements.harness.runtime.interactionFor
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class CoordinationEvaluationTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun coordinate() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("goalPhase") == "coord")
        val app = ApplicationProvider.getApplicationContext<DemoApplication>()
        check(app.packageName.startsWith("dev.ai.elements.demo.recovery."))
        val port = requireNotNull(args.getString("evalPort")).toInt()
        require(port in 1024..65535)
        val profile = ProviderProfile("coord-test", "Local", ProviderKind.OPENAI,
            "http://127.0.0.1:$port/v1", requireNotNull(args.getString("modelId")), useTools = true)
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            app.getSystemService(android.app.LocaleManager::class.java).applicationLocales =
                android.os.LocaleList.forLanguageTags("zh-CN")
        }
        resetDemoApp(profile)
        app.leanAgent()
        app.agents.update { it.copy(search = SearchSettings(enabled = true, tasks = true)) }
        app.providers.setApiKey(profile.id, requireNotNull(args.getString("fixtureId")))
        app.settings.selectChatMode(true)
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
            fun reported(id: String, old: String = "") {
                compose.waitUntil(50_000) {
                    val task = row(id)
                    task.runId != old && !task.isActive &&
                        app.personalAutomation.reports.value.any { it.taskId == id && it.runId == task.runId }
                }
            }
            submit("旧目标 OLD_ONLY：请调用一次 web_search 搜索 Kotlin。")
            compose.waitUntil(45_000) { tasks().singleOrNull()?.approvalId != null }
            val before = tasks().single()
            val old = requireNotNull(before.interactionFor(owner))
            val replacement = "新目标：调用一次 web_search 搜索 Android，完成后仅回复 ORCHID71。"
            submit("把刚才那个任务改成$replacement")
            node("coord-goal").assertTextContains(replacement)
            shot("change", true)
            node("task-command-confirm").performClick()
            compose.waitUntil(45_000) { row(before.id).let { it.runId != before.runId && it.approvalId != null } }
            assertFalse(runBlocking { app.tasks.decideFromParent(old, true) { true } })
            assertEquals(AgentTaskStatus.CANCELLED, row(before.id).attempts.first().status)
            assertEquals(replacement, row(before.id).goal)
            node("approve").performScrollTo().performClick()
            reported(before.id)
            val orchid = row(before.id)
            assertTrue(orchid.messages.last().text.contains("ORCHID71"))
            submit("第二份报告：请仅回复 CEDAR42，不要使用工具。")
            compose.waitUntil(20_000) { tasks().size == 2 }
            val second = tasks().single { it.id != orchid.id }
            reported(second.id)
            assertTrue(row(second.id).messages.last().text.contains("CEDAR42"))
            val otherRun = row(second.id).runId
            submit("汇总一下任务结果")
            node("coord-row-${orchid.runId}")
            node("coord-row-$otherRun")
            shot("summary", true)
            node("coord-close").performClick()
            app.settings.setExecutionMode(ExecutionMode.AUTO)
            scenario.onActivity { assertTrue(vm.send("Combine both report codes from task results. No tools. Only the two codes.")) }
            compose.waitUntil(50_000) { !vm.chatState.value.isBusy && vm.chatState.value.messages.size == 2 }
            val answer = vm.chatState.value.messages.last().text
            assertTrue(answer.contains("CEDAR42") && answer.contains("ORCHID71"))
            app.settings.setExecutionMode(ExecutionMode.BACKGROUND)
            submit("追问：请只回复 UPDATED83")
            node("task-choice-${orchid.id}")
            node("task-choice-${second.id}")
            shot("clarify", true)
            assertEquals(2, tasks().size)
            node("task-choice-${orchid.id}").performClick()
            node("task-command-confirm").performClick()
            reported(orchid.id, orchid.runId)
            assertEquals(otherRun, row(second.id).runId)
            assertTrue(row(orchid.id).messages.last().text.contains("UPDATED83"))
            submit("故障验证 COORD_FAILURE")
            compose.waitUntil(20_000) { tasks().size == 3 }
            val problem = tasks().single { it.goal.contains("COORD_FAILURE") }
            reported(problem.id)
            assertEquals(AgentTaskStatus.FAILED, row(problem.id).status)
            val alert = hasTestTag("coord-summary") and hasText("故障验证", substring = true)
            compose.waitUntilAtLeastOneExists(alert, 15_000)
            compose.onNode(alert).assertIsDisplayed()
            compose.onAllNodesWithText("DOCTYPE", substring = true).assertCountEquals(0)
            shot("alert")
            node("coord-summary").performClick()
            node("coord-row-${problem.runId}")
            shot("failures", true)
            assertNull(vm.taskPanel.value)
            assertEquals(3, tasks().size)
        }
    }
}
