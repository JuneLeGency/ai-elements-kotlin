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
        val exercise = args.getString("exercise")
        val cycle = exercise == "loop"
        assumeTrue(phase == "staged" || phase == "staged-reopen")
        val app = ApplicationProvider.getApplicationContext<DemoApplication>()
        check(app.packageName.startsWith("dev.ai.elements.demo.recovery."))
        val zone = java.time.ZoneId.of("Asia/Shanghai")
        fun setTime(ms: Long) = app.dependentGoals.useFixtureClock(
            java.time.Clock.fixed(java.time.Instant.ofEpochMilli(ms), zone))
        val start = java.time.ZonedDateTime.parse("2026-12-31T23:59:58+08:00[Asia/Shanghai]").toInstant().toEpochMilli()
        if (cycle) setTime(start)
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
            app.agents.update {
                if (cycle) it.copy(builtinTools = false) else it.copy(search = SearchSettings(enabled = true, tasks = true))
            }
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
                it.fd.sync()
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
                submit(if (cycle) "周六 9:30 参观河畔展览，预约码 RIVER73。帮我用一句话整理时间和预约码。" else
                    "Source one. Reply only RIVER73. Do not call tools.")
                compose.waitUntil(20_000) { tasks().size == 1 }
                val first = tasks().single()
                reported(first.id)
                submit(if (cycle) "周六下午 2 点去松林公园，入园码 PINE42。帮我用一句话整理这项安排，保留入园码。" else
                    "Source two. Reply only PINE42. Do not call tools.")
                compose.waitUntil(20_000) { tasks().size == 2 }
                val second = tasks().single { it.id != first.id }
                reported(second.id)
                if (exercise == "repair") {
                    val goal = "按所选来源顺序只列出两个预约码，用空格分开。"
                    submit("/after $goal")
                    node("goal-review").performScrollTo().performClick()
                    for (input in listOf(first, second)) {
                        node("goal-source-${input.id}").performScrollTo().performClick()
                    }
                    node("goal-commit").performClick()
                    compose.waitUntil(20000) { tasks().size == 3 }
                    val held = tasks().single { it.isDependentGoal }
                    assertTrue(held.reviewBeforeJoin)
                    assertEquals(AgentTaskStatus.QUEUED, held.status)
                    val links = held.dependencies().required
                    val keep = row(links.first().taskId)
                    val change = row(links.last().taskId)
                    val oldCode = if (change.id == first.id) "RIVER73" else "PINE42"
                    val keptCode = if (keep.id == first.id) "RIVER73" else "PINE42"
                    assertTrue(runBlocking {
                        app.tasks.reviseGoal(change, "新预约已确认。只回复 LAKE88，不要使用工具。", app.runtime::coordinates)
                    })
                    compose.waitUntil(20000) { row(change.id).runId != change.runId }
                    reported(change.id)
                    val updated = row(change.id)
                    compose.waitUntil(20000) {
                        app.personalAutomation.reports.value.any { it.runId == held.runId && it.status == AgentTaskStatus.FAILED }
                    }
                    assertNull(row(held.id).attempts.single().startedAt)
                    node("coord-summary").performClick()
                    node("coord-results").performScrollToNode(hasTestTag("stage-repair-${held.id}"))
                    node("stage-repair-${held.id}").performClick()
                    node("goal-source-${keep.id}").assertIsOn().assertIsNotEnabled()
                    node("goal-source-${updated.id}").assertIsOff()
                    node("goal-commit").assertIsNotEnabled()
                    node("goal-source-${updated.id}").performScrollTo().performClick()
                    node("goal-commit").assertIsEnabled()
                    val a = node("goal-source-${keep.id}").fetchSemanticsNode().boundsInRoot
                    val b = node("goal-source-${updated.id}").fetchSemanticsNode().boundsInRoot
                    assertTrue(a.top < b.top)
                    shot("repair", true)
                    node("goal-commit").performClick()
                    compose.waitUntil(20000) { tasks().size == 4 }
                    val repaired = tasks().single { it.isDependentGoal && it.id != held.id }
                    assertEquals(listOf(keep.runId, updated.runId), repaired.dependencies().required.map { it.runId })
                    assertTrue(repaired.reviewBeforeJoin)
                    assertEquals(AgentTaskStatus.QUEUED, repaired.status)
                    node("coord-summary").performClick()
                    node("coord-results").performScrollToNode(hasTestTag("goal-release"))
                    node("goal-release").performClick()
                    reported(repaired.id)
                    val answer = row(repaired.id).messages.last().text
                    assertTrue(keptCode in answer && answer.indexOf("LAKE88") > answer.indexOf(keptCode))
                    assertFalse(oldCode in answer)
                    assertEquals(1, row(keep.id).attempts.size)
                    assertEquals(2, row(change.id).attempts.size)
                    assertEquals(1, app.personalAutomation.reports.value.count { it.runId == repaired.runId })
                    assertFalse(row(held.id).unread)
                    shot("repaired")
                    app.settings.setSingleChat(null)
                    return@use
                }
                if (cycle) {
                    val book = app.runtime.notebooks
                    val account = book.owner(profile)
                    app.agents.update { it.copy(memory = true) }
                    runBlocking {
                        check(app.agents.saveNotebook(app.agents.settings.value, account, true, true))
                        book.save(account, dev.ai.elements.harness.memory.Memory.MAIN,
                            "FORMAT_842: Prefer a short itinerary in Chinese and 24-hour times. Do not quote this note.", null)
                    }
                    shot("conversation")
                    submit("等这些任务都完成后，整理一份周六行程，保留两个地点、时间和两个预约码。")
                } else submit("/after Report both codes and suggest a next step.")
                node("stage-enable").performScrollTo().performClick()
                node("stage-tomorrow").performScrollTo().performClick()
                if (cycle) {
                    node("goal-advanced").performScrollTo().performClick()
                    node("goal-note").performScrollTo().performClick()
                    node("goal-loop").performScrollTo().performClick()
                }
                node("goal-source-${first.id}").performScrollTo().performClick()
                node("goal-source-${second.id}").performScrollTo().performClick()
                shot("plan", true)
                // Only this isolated test shortens the absolute deadline. The worker and clock are real.
                val draft = requireNotNull(vm.goalDraft.value)
                val due = if (cycle) nextGoalMorning(start, zone) else System.currentTimeMillis() + 35_000
                if (cycle) node("goal-commit").performClick() else scenario.onActivity {
                    vm.confirmGoal(draft, setOf(first.id, second.id), draft.text, false, true, due, cycle, cycle)
                }
                compose.waitUntil(15_000) { tasks().size == 4 }
                val draftRow = tasks().single { it.isDraftStage }
                val final = tasks().single { it.isFinalStage }
                assertEquals(due, final.stageDeadline)
                assertEquals(cycle, final.autoReview)
                assertEquals(cycle, final.notePin.isNotBlank())
                reported(draftRow.id)
                assertEquals(AgentTaskStatus.QUEUED, row(final.id).status)
                assertEquals(3, final.dependencies().required.size)
                node("coord-summary").performClick()
                node("stage-due").performScrollTo()
                shot("schedule", true)
                if (!cycle) compose.waitUntil(15_000) {
                    androidx.work.WorkManager.getInstance(app).getWorkInfosByTag(GoalStageWorker::class.java.name)
                        .get().any { it.state == androidx.work.WorkInfo.State.ENQUEUED }
                }
                marker.outputStream().use {
                    it.write(listOf(draftRow.id, final.id, final.runId, due.toString()).joinToString("\n").toByteArray())
                    it.fd.sync()
                }
                if (!cycle) runBlocking { kotlinx.coroutines.withTimeout(90_000) { awaitCancellation() } }
                node("coord-close").performClick()
                val expected = java.time.ZonedDateTime.parse("2027-01-01T09:00:00+08:00[Asia/Shanghai]")
                assertEquals(expected.toInstant().toEpochMilli(), due)
                val manager = androidx.work.WorkManager.getInstance(app)
                fun wake(ms: Long): dev.ai.elements.harness.runtime.ReadRecoveryResult {
                    setTime(ms)
                    return runBlocking { app.dependentGoals.recoverDeadline(final.id, final.runId) }
                }
                for (early in listOf(start, start + 2_000, due - 1)) {
                    assertEquals(dev.ai.elements.harness.runtime.ReadRecoveryResult.WAIT_FOR_NETWORK, wake(early))
                    assertEquals(AgentTaskStatus.QUEUED, row(final.id).status)
                }
                assertEquals(dev.ai.elements.harness.runtime.ReadRecoveryResult.COMPLETED, wake(due))
                assertEquals(dev.ai.elements.harness.runtime.ReadRecoveryResult.STALE, wake(due + 1))
                assertTrue(manager.getWorkInfosByTag(GoalStageWorker::class.java.name).get().none { !it.state.isFinished })
            }
            if (cycle || phase == "staged-reopen") {
                val (draftId, finalId, run, due) = marker.readLines()
                runBlocking { app.tasks.restore() }
                val final = row(finalId)
                assertEquals(run, final.runId)
                assertEquals(AgentTaskStatus.COMPLETED, final.status)
                assertNotNull(final.attempts.single().startedAt)
                if (!cycle) assertTrue(requireNotNull(final.attempts.single().startedAt) >= due.toLong())
                assertEquals(1, row(draftId).attempts.size)
                assertFalse(final.nextSuggestion().isNullOrBlank())
                assertTrue(final.messages.last().text.contains("RIVER73") && final.messages.last().text.contains("PINE42"))
                reported(finalId)
                submit("汇总任务")
                node("stage-next").performScrollTo().assertIsDisplayed()
                if (cycle) {
                    val account = app.runtime.notebooks.owner(profile)
                    shot("next", true)
                    node("goal-remember").performScrollTo().performClick()
                    compose.waitUntil(15_000) {
                        runBlocking { app.runtime.notebooks.reviewState(account).pending.any { it.source.runId == run } }
                    }
                    runBlocking {
                        assertTrue(app.runtime.notebooks.read(account, dev.ai.elements.harness.memory.Memory.MAIN, false)
                            .content.startsWith("FORMAT_842"))
                        assertTrue(app.agents.saveNotebook(app.agents.settings.value, account, true, false))
                    }
                    assertFalse(app.runtime.validGoalRoute(final))
                    assertEquals(1, app.personalAutomation.reports.value.count { it.runId == run })
                    assertEquals(4, tasks().size)
                    node("coord-close").performClick()
                    shot("answer")
                    return@use
                }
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
