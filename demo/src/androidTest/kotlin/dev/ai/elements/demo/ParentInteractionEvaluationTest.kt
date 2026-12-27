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
        val marker = args.getString("evidenceId")?.let {
            require(it.matches(Regex("[a-zA-Z0-9]{1,32}")))
            "parent-ready-$it"
        } ?: "parent-ready"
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
                locate("timeline-toggle-${search.runId}").performClick()
                locate("timeline-step-${search.runId}-0").performClick()
                locate("agent-tool-inspection")
                locate("tool-web_search")
                compose.onNodeWithTag("quote-inspected-tool", true).assertDoesNotExist()
                app.filesDir.resolve("inspect.png").outputStream().use {
                    check(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
                        .compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
                }
                compose.onNodeWithTag("approve", true).assertDoesNotExist()
                compose.onNodeWithTag("deny", true).assertDoesNotExist()
                assertEquals(AgentTaskStatus.WAITING_APPROVAL, row(search.id).status)
                locate("close-tasks").performClick()
                locate("approve")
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
                app.filesDir.resolve(marker).writeText(listOf(old.id, old.runId, old.approvalId).joinToString("\n"))
                runBlocking { withTimeout(90_000) { awaitCancellation() } }
            } else {
                val (id, run, call) = app.filesDir.resolve(marker).readLines()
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
                // Reading the interrupted attempt must not strand a user in the task center.
                compose.onNodeWithTag("conversation").performScrollToNode(hasTestTag("agent-task-$id"))
                locate("agent-task-$id").performClick()
                locate("run-detail-$run")
                compose.waitUntil(15000) { !row(id).unread }
                locate("close-tasks").performClick()
                val retry = hasTestTag("restart-task") and hasAnyAncestor(hasTestTag("chat-report-$run"))
                compose.onNodeWithTag("conversation").performScrollToNode(retry)
                compose.onNode(retry).assertIsDisplayed()
                shot("read-recovery")
                compose.onNode(retry).performClick()
                locate("confirm-task-recovery").performClick()
                compose.waitUntil(55_000) { row(id).status == AgentTaskStatus.WAITING_APPROVAL }
                assertNotEquals(run, row(id).runId)
                assertFalse(runBlocking { app.tasks.decide(id, run, call, ToolDecision(true)) })
                tap("approve")
                val result = done(id, "APPROVED")
                assertEquals(run, result.attempts.last().restartedFrom)
                compose.waitUntil(20_000) { app.personalAutomation.reports.value.count { it.runId == result.runId } == 1 }
                shot("resumed")
                locate("timeline-toggle-${result.runId}").performClick()
                locate("timeline-step-${result.runId}-0")
                shot("timeline")
                locate("timeline-step-${result.runId}-0").performClick()
                locate("agent-tool-inspection")
                val resultCall = result.messages.last().parts.filterIsInstance<ToolPart>().single()
                val quoted = requireNotNull(resultCall.quotable())
                locate("quote-inspected-tool")
                app.filesDir.resolve("quote.png").outputStream().use {
                    check(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
                        .compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
                }
                locate("quote-inspected-tool").performClick()
                locate("ref-excerpt").assertTextEquals(quoted)
                assertNull(vm.taskPanel.value)
                locate("ref-confirm").performClick()
                locate("reference-0")
                assertEquals(2, row(id).attempts.size)
                assertTrue(vm.chatState.value.messages.isEmpty())
                compose.onNodeWithTag("conversation").performScrollToNode(hasTestTag("timeline-step-${result.runId}-0"))
                locate("timeline-step-${result.runId}-0").performClick()
                locate("show-entire-run").performClick()
                locate("agent-run-history")
                locate("close-tasks").performClick()
                locate("chat-mode").performClick()
                locate("mode-classic").performClick()
                compose.submitTaskText("Call calculate once with 8765 * 4321, then return just the number.")
                scenario.hideKeyboard()
                compose.waitUntil(60000) { !vm.chatState.value.isBusy &&
                    vm.chatState.value.messages.any { m -> m.parts.any { it is ToolPart && it.name == "calculate" } } }
                compose.onNodeWithTag("reference-0").assertDoesNotExist()
                compose.onNodeWithTag("conversation").performScrollToNode(hasTestTag("tool-calculate"))
                compose.onNodeWithTag("tool-calculate").performClick()
                val messages = vm.chatState.value.messages.size
                compose.onNodeWithTag("prompt-input").performTextReplacement("保留草稿")
                scenario.hideKeyboard()
                compose.onNodeWithTag("conversation").performScrollToNode(hasTestTag("use-calculation"))
                locate("use-calculation").performClick()
                compose.onNodeWithTag("prompt-input").assertTextContains("保留草稿 37873565", substring = true)
                assertEquals(messages, vm.chatState.value.messages.size)
                assertFalse(vm.chatState.value.isBusy)
                shot("reference")
                compose.submitTaskText("Use calculate twice, once for 1234 * 42, then separately for 6543 * 87. Return just both results.")
                scenario.hideKeyboard()
                compose.waitUntil(85000) {
                    !vm.chatState.value.isBusy && (vm.chatState.value.messages.lastOrNull()?.parts?.count { it is ToolPart } ?: 0) >= 2
                }
                val latest = vm.chatState.value.messages.last()
                compose.onNodeWithTag("conversation").performScrollToNode(hasTestTag("inline-timeline"))
                locate("timeline-toggle-inline-${latest.id}").performClick()
                val step = "timeline-step-inline-${latest.id}-1"
                compose.onNodeWithTag("conversation").performScrollToNode(hasTestTag(step))
                compose.onNodeWithTag(step).assertTextContains("2/2", substring = true)
                shot("inline")
                locate(step).performClick()
                locate("agent-tool-inspection")
                val pair = latest.parts.filterIsInstance<ToolPart>()
                assertEquals(2, pair.size)
                val expected = requireNotNull(pair[1].output)
                val other = requireNotNull(pair[0].output)
                assertNotEquals(other, expected)
                val inside = hasAnyAncestor(hasTestTag("agent-tool-inspection"))
                compose.onNode(inside and hasText(expected, substring = true), true).assertExists()
                compose.onNode(inside and hasText(other, substring = true), true).assertDoesNotExist()
                // The chat behind the dialog may still show the previous single calculation.
                val dialog = hasAnyAncestor(isDialog())
                compose.onNode(dialog and hasTestTag("agent-tool-inspection"), true).assertExists()
                compose.onNode(dialog and hasTestTag("use-calculation"), true).assertDoesNotExist()
                compose.onNode(dialog and hasTestTag("quote-inline-step"), true).assertExists()
                locate("close-inline-timeline").performClick()
                compose.onNodeWithTag("conversation").performScrollToNode(hasTestTag("use-calculation"))
                locate("use-calculation").assertIsDisplayed()
                assertEquals(4, rows().size)
            }
        }
    }
}
