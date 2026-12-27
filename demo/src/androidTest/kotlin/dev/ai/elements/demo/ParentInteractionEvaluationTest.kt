package dev.ai.elements.demo

import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.ToolDecision
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.model.ToolState
import dev.ai.elements.demo.data.SearchSettings
import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.harness.runtime.interactionFor
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class ParentInteractionEvaluationTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun parentOnly() {
        val args = InstrumentationRegistry.getArguments()
        val phase = args.getString("goalPhase")
        assumeTrue(phase == "parent" || phase == "parent-reopen")
        val app = ApplicationProvider.getApplicationContext<DemoApplication>()
        check(app.packageName.startsWith("dev.ai.elements.demo.recovery."))
        if (phase == "parent") {
            val port = requireNotNull(args.getString("evalPort")).toInt()
            require(port in 1024..65535)
            val profile = ProviderProfile("parent-test", "Local", ProviderKind.OPENAI,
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
        }
        fun locate(tag: String): SemanticsNodeInteraction {
            compose.waitUntil(25_000) { compose.onAllNodesWithTag(tag, true).fetchSemanticsNodes().size == 1 }
            return compose.onNodeWithTag(tag, true)
        }
        fun tap(tag: String) = locate(tag).performScrollTo().performClick()
        fun shot(name: String) {
            compose.onNodeWithTag("task-center-panel").assertDoesNotExist()
            val image = compose.onRoot().captureToImage().asAndroidBitmap()
            app.filesDir.resolve("$name.png").outputStream().use {
                check(image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
            }
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var vm: ChatViewModel
            scenario.onActivity { vm = ViewModelProvider(it)[ChatViewModel::class.java] }
            val chat = vm.conversationId.value
            fun rows() = app.tasks.tasks.value.filter { it.conversationId == chat }
            fun row(id: String) = rows().single { it.id == id }
            fun submit(text: String, status: AgentTaskStatus): AgentTask {
                compose.waitForIdle()
                compose.submitTaskText(text)
                scenario.hideKeyboard()
                try {
                    compose.waitUntil(10000) { rows().any { it.goal == text } }
                } catch (e: Throwable) {
                    shot("submission-failed")
                    error("No task admitted, existing rows=${rows().map { it.status }}, command=${vm.command.value != null}")
                }
                compose.waitUntil(55_000) { rows().any { it.goal == text && it.status == status } }
                return rows().single { it.goal == text }
            }
            fun done(id: String, decision: String): AgentTask {
                compose.waitUntil(55_000) { !row(id).isActive }
                val task = row(id)
                assertEquals(AgentTaskStatus.COMPLETED, task.status)
                assertEquals(decision, task.attempts.last().decisions.single().outcome)
                assertTrue(vm.chatState.value.messages.isEmpty())
                assertNull(vm.taskPanel.value)
                return task
            }
            if (phase == "parent") {
                app.settings.setSingleChat(chat)
                val question = submit("Call ask_user_question exactly once. Ask Which color? with header Color and labels Blue and Red. Then return my selected label only.",
                    AgentTaskStatus.WAITING_INPUT)
                val search = submit("Call web_search once with query Kotlin. Then summarize the result in one sentence.",
                    AgentTaskStatus.WAITING_APPROVAL)
                val request = requireNotNull(search.interactionFor(chat))
                locate("parent-next")
                tap("input-option-Color-Blue")
                shot("question")
                tap("parent-next")
                locate("approve")
                compose.onNodeWithTag("respond-run-${question.runId}").performClick()
                locate("input-option-Color-Blue").assertIsSelected()
                shot("return")
                compose.onNodeWithTag("respond-run-${search.runId}").performClick()
                locate("approve")
                shot("approval")
                tap("approve")
                val accepted = done(search.id, "APPROVED")
                assertEquals(search.runId, accepted.runId)
                assertEquals(ToolState.OUTPUT_AVAILABLE, accepted.messages.flatMap { it.parts.filterIsInstance<ToolPart>() }.single().state)
                assertFalse(runBlocking { app.tasks.decideFromParent(request, true) { true } })
                assertEquals(AgentTaskStatus.WAITING_INPUT, row(question.id).status)
                locate("input-option-Color-Blue").assertIsSelected()
                tap("input-submit")
                val answered = done(question.id, "INPUT_ACCEPTED")
                assertEquals(question.runId, answered.runId)
                assertTrue(answered.messages.last().text.contains("Blue", ignoreCase = true))
                val deny = submit("Call web_search once for query Compose. If denied do not retry. Answer briefly.",
                    AgentTaskStatus.WAITING_APPROVAL)
                tap("deny")
                done(deny.id, "DENIED")
                val old = submit("Call web_search once with query Android. Answer briefly after the search.",
                    AgentTaskStatus.WAITING_APPROVAL)
                locate("approve")
                shot("waiting")
                app.filesDir.resolve("parent-ready").writeText(listOf(old.id, old.runId, old.approvalId).joinToString("\n"))
                runBlocking { withTimeout(90_000) { awaitCancellation() } }
            } else {
                val (id, run, call) = app.filesDir.resolve("parent-ready").readLines()
                runBlocking { app.tasks.restore() }
                assertEquals(AgentTaskStatus.INTERRUPTED, row(id).status)
                assertNull(row(id).interactionFor(chat))
                assertFalse(runBlocking { app.tasks.decide(id, run, call, ToolDecision(true)) })
                compose.onNodeWithTag("approve", true).assertDoesNotExist()
                val interrupted = row(id)
                check(interrupted.restartable) { "Interrupted before consent, but policy disallows restart" }
                check(interrupted.unread && app.runtime.hasParentGrant(interrupted)) { "Unbound recovery" }
                try {
                    locate("restart-task")
                } catch (e: Throwable) {
                    val posted = app.personalAutomation.reports.value.any { it.runId == run }
                    error("Recovery missing: posted=$posted authorized=${vm.runtime.ownsChatTask(interrupted)}")
                }
                compose.onNodeWithText(app.getString(R.string.route_recovery_awaiting_approval)).assertExists()
                shot("interrupted")
                tap("restart-task")
                locate("confirm-task-recovery").performClick()
                compose.waitUntil(55_000) { row(id).status == AgentTaskStatus.WAITING_APPROVAL }
                assertNotEquals(run, row(id).runId)
                assertFalse(runBlocking { app.tasks.decide(id, run, call, ToolDecision(true)) })
                tap("approve")
                val result = done(id, "APPROVED")
                assertEquals(run, result.attempts.last().restartedFrom)
                compose.waitUntil(20_000) { app.personalAutomation.reports.value.count { it.runId == result.runId } == 1 }
                shot("resumed")
            }
        }
    }
}
