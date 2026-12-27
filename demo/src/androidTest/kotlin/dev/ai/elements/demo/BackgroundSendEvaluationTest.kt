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
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.model.ToolState
import dev.ai.elements.demo.data.ExecutionMode
import dev.ai.elements.harness.runtime.DeliveryChannel
import dev.ai.elements.harness.runtime.DeliveryOutcome
import dev.ai.elements.harness.runtime.EffectJournal
import dev.ai.elements.harness.runtime.EffectStatus
import dev.ai.elements.harness.runtime.TaskOutbox
import dev.ai.elements.harness.runtime.deliverReconciled
import dev.ai.elements.harness.scheduler.EffectRecoveryWorker
import kotlinx.coroutines.delay
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class BackgroundSendEvaluationTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun backgroundOwnsToolAndMainChatRemainsAvailable() {
        val args = InstrumentationRegistry.getArguments()
        val phase = args.getString("goalPhase")
        assumeTrue(phase == "background" || phase == "background-reopen")
        val app = ApplicationProvider.getApplicationContext<DemoApplication>()
        check(app.packageName.startsWith("dev.ai.elements.demo.recovery."))
        val effects = EffectJournal(app.filesDir.resolve("effects.json"))
        val box = TaskOutbox(app.filesDir.resolve("remote-outbox.json"))
        // A separate file stands in for a receiver which committed before the client died.
        val receiver = app.filesDir.resolve("remote-receipt")
        if (phase == "background-reopen") {
            runBlocking {
                app.tasks.restore()
                val done = app.tasks.tasks.value.single()
                assertTrue(app.runtime.hasParentGrant(done))
                assertEquals(AgentTaskStatus.COMPLETED, done.status)
                assertEquals(done.runId, effects.pending().single().runId)
                withTimeout(75_000) {
                    while (!app.filesDir.resolve("review-ready").exists()) delay(200)
                }
                val polls = app.filesDir.resolve("polls").readLines().map { it.split(" ") }
                assertEquals(listOf("1", "2"), polls.map { it.first() })
                assertTrue(polls.last().last().toLong() - polls.first().last().toLong() >= 1_900)
                assertNull(effects.nextCheckAt())
                var lookups = 0
                val row = effects.overdue(0).single()
                assertEquals(done.runId, row.runId)
                val left = box.flushClassified(maxAttempts = 1) { item ->
                    item.deliverReconciled(effects, { item.matches(done) && app.runtime.hasParentGrant(done) },
                        { error("Duplicate publication") }) { error("Poll bypassed human review") }
                }
                assertTrue(left.isEmpty())
                val late = box.failures().single()
                assertFalse(box.confirmLateDelivery(late, effects) { true })
                assertTrue(row.needsReview)
                assertEquals(0, effects.compact(Long.MAX_VALUE) { true })
                val confirmed = effects.reviewOnce(row, { app.runtime.hasParentGrant(done) }) {
                    lookups++
                    check(receiver.readLines().single() == it.key)
                    EffectStatus.APPLIED
                }
                assertTrue(box.confirmLateDelivery(late, effects) { app.runtime.hasParentGrant(done) })
                assertTrue(box.failures().isEmpty())
                assertEquals(1, lookups)
                assertEquals(1, effects.compact(Long.MAX_VALUE) { it.key == confirmed.key })
                val retired = runCatching {
                    effects.perform(row.operationId, row.taskId, row.runId, { true }) {
                        receiver.appendText("duplicate")
                        EffectStatus.APPLIED
                    }
                }
                assertTrue(retired.isFailure)
                assertEquals(row.key, receiver.readLines().single())
                assertTrue(effects.pending().isEmpty())
                box.enqueue(done, setOf(DeliveryChannel.NOTIFY))
                assertTrue(box.flush { error("Duplicate receipt") }.isEmpty())
                app.providers.setApiKey("async-test", "rotated-fixture")
                assertFalse(app.runtime.hasParentGrant(done))
                box.enqueue(done, setOf(DeliveryChannel.INBOX))
                box.flushClassified { item ->
                    item.deliverReconciled(effects, { app.runtime.hasParentGrant(done) },
                        { error("Revoked publisher") }, { error("Revoked lookup") })
                }
                assertEquals(DeliveryOutcome.AUTHORIZATION_REVOKED, box.failures().single().reason)
            }
            return
        }
        val port = requireNotNull(args.getString("evalPort")).toInt()
        require(port in 1024..65535)
        val profile = ProviderProfile("async-test", "Local", ProviderKind.OPENAI,
            "http://127.0.0.1:$port/v1", requireNotNull(args.getString("modelId")), useTools = true)
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            app.getSystemService(android.app.LocaleManager::class.java).applicationLocales =
                android.os.LocaleList.forLanguageTags("zh-CN")
        }
        resetDemoApp(profile)
        app.leanAgent()
        app.providers.setApiKey(profile.id, requireNotNull(args.getString("fixtureId")))
        fun tap(tag: String) {
            compose.waitUntilAtLeastOneExists(hasTestTag(tag), 20_000)
            compose.onNodeWithTag(tag).performClick()
        }
        fun shot(name: String, panel: Boolean = false) {
            compose.waitForIdle()
            val image = (if (panel) compose.onNodeWithTag("task-center-panel") else compose.onRoot())
                .captureToImage().asAndroidBitmap()
            app.filesDir.resolve("$name.png").outputStream().use {
                check(image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
            }
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var vm: ChatViewModel
            scenario.onActivity { vm = ViewModelProvider(it)[ChatViewModel::class.java] }
            val owner = vm.conversationId.value
            fun task() = app.tasks.tasks.value.singleOrNull { it.conversationId == owner }
            tap("chat-mode")
            tap("mode-personal")
            assertEquals(ExecutionMode.BACKGROUND, app.settings.executionMode.value)
            compose.onNodeWithTag("send-destination").assertTextContains(app.getString(R.string.send_background))
            compose.submitTaskText("请在后台调用 calculate 一次，计算 8765 * 4321，直接返回整数结果。")
            compose.waitUntil(20_000) { task()?.status == AgentTaskStatus.RUNNING }
            val run = requireNotNull(task()).runId
            compose.waitUntilAtLeastOneExists(hasTestTag("chat-run-$run"), 20_000)
            val inChat = hasAnyAncestor(hasTestTag("conversation"))
            compose.onNode(hasText("请在后台调用 calculate", substring = true) and inChat).assertIsDisplayed()
            assertTrue(vm.chatState.value.messages.isEmpty())
            assertFalse(vm.chatState.value.isBusy)
            compose.submitTaskText("只回复 READY", action = "inline-once")
            compose.waitUntil(60_000) {
                val chat = vm.chatState.value
                !chat.isBusy && chat.messages.lastOrNull()?.text?.contains("READY") == true
            }
            assertEquals(AgentTaskStatus.RUNNING, task()?.status)
            compose.waitUntilAtLeastOneExists(hasTestTag("chat-task-focus"), 20_000)
            compose.onNodeWithTag("chat-task-focus").assertTextContains(app.getString(R.string.task_focus_active))
            shot("running")
            app.filesDir.resolve("foreground-finished").writeText("ready")
            compose.waitUntil(90_000) { task()?.isActive == false }
            val end = requireNotNull(task())
            assertEquals(AgentTaskStatus.COMPLETED, end.status)
            assertEquals(run, end.runId)
            val call = end.messages.flatMap { it.parts.filterIsInstance<ToolPart>() }.single()
            assertEquals("calculate", call.name)
            assertEquals(ToolState.OUTPUT_AVAILABLE, call.state)
            assertEquals((8765 * 4321).toString(), call.output)
            compose.waitUntil(20_000) { app.personalAutomation.reports.value.count { it.runId == run } == 1 }
            assertEquals(2, vm.chatState.value.messages.size)
            assertTrue(vm.chatState.value.messages.all { m -> m.parts.none { it is ToolPart } })
            compose.onNodeWithTag("tool-calculate").assertDoesNotExist()
            compose.waitUntilAtLeastOneExists(hasTestTag("chat-task-focus"), 20_000)
            compose.onNodeWithTag("chat-task-focus").assertTextContains(app.getString(R.string.task_focus_result))
            tap("agent-task-bar")
            compose.waitUntilAtLeastOneExists(hasTestTag("center-task-focus"), 20_000)
            shot("center", true)
            tap("center-task-focus")
            compose.waitUntilAtLeastOneExists(hasTestTag("tool-calculate"), 20_000)
            tap("close-tasks")
            tap("chat-mode")
            tap("mode-classic")
            assertEquals(ExecutionMode.INLINE, app.settings.executionMode.value)
            compose.onNodeWithTag("conversation").performScrollToNode(hasTestTag("chat-report-$run"))
            compose.onAllNodes(hasText("已完成") and inChat).assertCountEquals(0)
            compose.onNode(hasText("37873565", substring = true) and inChat).assertIsDisplayed()
            shot("report")
            tap("chat-report-$run")
            compose.waitUntilAtLeastOneExists(hasTestTag("agent-run-history"), 20_000)
            compose.waitUntilAtLeastOneExists(hasTestTag("tool-calculate"), 20_000)
            shot("history", true)
            if (args.getString("exercise") == "chat") return@use
            runBlocking {
                box.enqueue(end, setOf(DeliveryChannel.NOTIFY))
                box.flushClassified { item ->
                    item.deliverReconciled(effects, { item.matches(end) && app.runtime.hasParentGrant(end) },
                        { claim ->
                            receiver.appendText(claim.key + "\n")
                            val due = System.currentTimeMillis() + 8_000
                            repeat(2) { EffectRecoveryWorker.enqueue(app, ReceiptRecoveryWorker::class.java, end.runId, due) }
                            app.filesDir.resolve("effect-ready").writeText("ready")
                            withTimeout(120_000) { awaitCancellation() }
                        }, { error("Unexpected recovery") })
                }
            }
            fail("Fixture should have been killed before local acknowledgement")
        }
    }
}
