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
import kotlinx.coroutines.awaitCancellation
import dev.ai.elements.demo.data.SearchSettings
import dev.ai.elements.harness.runtime.AgentTask
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class StageEvaluationTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun coordinate() {
        val args = InstrumentationRegistry.getArguments()
        val phase = args.getString("goalPhase")
        assumeTrue(phase == "staged" || phase == "staged-reopen")
        val app = ApplicationProvider.getApplicationContext<DemoApplication>()
        check(app.packageName.startsWith("dev.ai.elements.demo.recovery."))
        val port = requireNotNull(args.getString("evalPort")).toInt()
        require(port in 1024..65535)
        val profile = ProviderProfile("staged-test", "Local", ProviderKind.OPENAI,
            "http://127.0.0.1:$port/v1", requireNotNull(args.getString("modelId")), useTools = true)
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            app.getSystemService(android.app.LocaleManager::class.java).applicationLocales =
                android.os.LocaleList.forLanguageTags("zh-CN")
        }
        if (phase == "staged") {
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

            val marker = app.filesDir.resolve("stage-ready")
            if (phase == "staged") {
                app.settings.setSingleChat(owner)
                submit("Source one. Reply only RIVER73. Do not call tools.")
                compose.waitUntil(20_000) { tasks().size == 1 }
                val first = tasks().single()
                reported(first.id)
                submit("Source two. Reply only PINE42. Do not call tools.")
                compose.waitUntil(20_000) { tasks().size == 2 }
                val second = tasks().single { it.id != first.id }
                reported(second.id)
                submit("/after Report both codes and suggest a next step.")
                node("stage-enable").performScrollTo().performClick()
                node("stage-tomorrow").performScrollTo().performClick()
                node("goal-source-${first.id}").performScrollTo().performClick()
                node("goal-source-${second.id}").performScrollTo().performClick()
                shot("plan", true)
                // Only this isolated test shortens the absolute deadline. The worker and clock are real.
                val draft = requireNotNull(vm.goalDraft.value)
                val due = System.currentTimeMillis() + 35_000
                scenario.onActivity {
                    vm.confirmGoal(draft, setOf(first.id, second.id), draft.text, false, true, due)
                }
                compose.waitUntil(15_000) { tasks().size == 4 }
                val draftRow = tasks().single { it.isDraftStage }
                val final = tasks().single { it.isFinalStage }
                reported(draftRow.id)
                assertEquals(AgentTaskStatus.QUEUED, row(final.id).status)
                assertEquals(3, final.dependencies().required.size)
                node("coord-summary").performClick()
                node("stage-due").performScrollTo()
                shot("schedule", true)
                check(System.currentTimeMillis() < due)
                marker.writeText(listOf(draftRow.id, final.id, final.runId, due.toString()).joinToString("\n"))
                runBlocking { kotlinx.coroutines.withTimeout(90_000) { awaitCancellation() } }
            } else {
                val (draftId, finalId, run, due) = marker.readLines()
                runBlocking { app.tasks.restore() }
                val final = row(finalId)
                assertEquals(run, final.runId)
                assertEquals(AgentTaskStatus.COMPLETED, final.status)
                assertTrue(requireNotNull(final.attempts.single().startedAt) >= due.toLong())
                assertEquals(1, row(draftId).attempts.size)
                assertFalse(final.nextSuggestion().isNullOrBlank())
                assertTrue(final.messages.last().text.contains("RIVER73") && final.messages.last().text.contains("PINE42"))
                reported(finalId)
                submit("汇总任务")
                node("stage-next").performScrollTo().assertIsDisplayed()
                node("stage-adopt-$finalId").performScrollTo()
                shot("next", true)
                node("stage-adopt-$finalId").performClick()
                node("goal-instruction").assertTextContains(requireNotNull(final.nextSuggestion()))
                assertEquals(4, tasks().size)
                scenario.onActivity { vm.dismissGoal() }
                val first = tasks().single { it.goal.startsWith("Source one") }
                val second = tasks().single { it.goal.startsWith("Source two") }
                submit("FAULT_SOURCE: Call web_search once to search Android. Wait for approval.")
                compose.waitUntil(45_000) { tasks().any { it.approvalId != null } }
                val source = tasks().single { it.approvalId != null }
                submit("/after REPAIR_CASE List both codes.")
                node("goal-source-${first.id}").performScrollTo().performClick()
                node("goal-source-${source.id}").performScrollTo().performClick()
                node("goal-commit").performClick()
                compose.waitUntil(20_000) { tasks().size == 6 }
                val failed = tasks().single { it.goal.startsWith("REPAIR_CASE") }
                node("approve").performScrollTo().performClick()
                compose.waitUntil(25_000) { row(source.id).status == AgentTaskStatus.FAILED }
                compose.waitUntil(20_000) { app.personalAutomation.reports.value.any { it.runId == failed.runId } }
                assertEquals(AgentTaskStatus.FAILED, row(failed.id).status)
                assertNull(row(failed.id).attempts.single().startedAt)
                node("coord-summary").performClick()
                node("coord-results").performScrollToNode(hasTestTag("stage-repair-${failed.id}"))
                node("stage-repair-${failed.id}").performClick()
                node("stage-repair-info")
                node("goal-source-${first.id}").assertIsOn()
                node("goal-commit").assertIsNotEnabled()
                node("goal-source-${second.id}").performScrollTo().performClick()
                shot("repair", true)
                node("goal-commit").performClick()
                compose.waitUntil(20_000) { tasks().size == 7 }
                val repaired = tasks().single { it.id != failed.id && it.goal.startsWith("REPAIR_CASE") }
                reported(repaired.id)
                assertEquals(setOf(first.id, second.id), repaired.dependencies().required.map { it.taskId }.toSet())
                assertFalse(row(failed.id).unread)
                assertEquals(1, row(first.id).attempts.size)
                assertEquals(1, row(second.id).attempts.size)
                assertEquals(1, app.personalAutomation.reports.value.count { it.runId == run })
                shot("repaired")
            }
        }
    }
}
