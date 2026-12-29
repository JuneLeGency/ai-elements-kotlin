package dev.ai.elements.demo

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
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/** W1. The test proxy pauses the inference after the file read, before the final answer. */
@OptIn(ExperimentalTestApi::class)
class WorkspaceRecoveryEvaluationTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun resumeFromVerifiedFile() {
        val args = InstrumentationRegistry.getArguments()
        val phase = args.getString("goalPhase")
        assumeTrue(phase in setOf("workspace", "workspace-reopen", "workspace-dispatch"))
        val app = ApplicationProvider.getApplicationContext<DemoApplication>()
        check(app.packageName.startsWith("dev.ai.elements.demo.recovery.workspace"))
        val id = requireNotNull(args.getString("evidenceId"))
        require(id.matches(Regex("[a-f0-9]{12}")))
        val marker = app.filesDir.resolve("w1-$id")
        val first = phase == "workspace"
        val handoff = args.getString("handoff") ?: "none"
        val pending = app.filesDir.resolve("w1-$id-queued")
        val gap = args.getString("receiptGap") == "true"
        val committed = CompletableDeferred<Unit>()
        if (first && gap) PublicationProbe.onCommit = {
            committed.complete(Unit)
            awaitCancellation()
        }
        if (first) {
            check(!marker.exists())
            val port = requireNotNull(args.getString("evalPort")).toInt()
            require(port in 1024..65535)
            val profile = ProviderProfile("workspace", "Bailian", ProviderKind.OPENAI,
                "http://127.0.0.1:$port/v1", requireNotNull(args.getString("modelId")), useTools = true)
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                app.getSystemService(android.app.LocaleManager::class.java).applicationLocales =
                    android.os.LocaleList.forLanguageTags("zh-CN")
            }
            resetDemoApp(profile)
            app.leanAgent()
            app.agents.update { it.copy(workspaceFiles = true) }
            app.providers.setApiKey(profile.id, requireNotNull(args.getString("fixtureId")))
            app.settings.selectChatMode(true)
        } else runBlocking { app.tasks.restore() }

        fun tap(tag: String) {
            compose.waitUntilAtLeastOneExists(hasTestTag(tag), 20000)
            compose.onNodeWithTag(tag).performClick()
        }
        fun shot(name: String) {
            compose.waitForIdle()
            app.filesDir.resolve("w1-$id-$name.png").outputStream().use {
                check(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
                    .compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
            }
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var vm: ChatViewModel
            scenario.onActivity { vm = ViewModelProvider(it)[ChatViewModel::class.java] }
            val owner = vm.conversationId.value
            fun rows() = app.tasks.tasks.value.filter { it.conversationId == owner }
            if (first) {
                check(rows().isEmpty())
                app.settings.setSingleChat(owner)
                compose.submitTaskText("出差火车 286 元，住宿每晚 368 元共两晚，打车 58 元。请用计算工具核算，生成 trip.csv，两列 item,amount，行名依次为 train、hotel、taxi、total，金额只写整数。保存后用工具重新读回文件，核对总额后告诉我。")
                scenario.hideKeyboard()
                compose.waitUntil(120000) {
                    val job = rows().singleOrNull()
                    job != null && (!job.isActive || if (gap) committed.isCompleted &&
                        job.messages.lastOrNull()?.parts?.any { it is ToolPart && it.name == "publish_artifact" } == true
                    else job.messages.lastOrNull()?.parts?.any {
                        it is ToolPart && it.name == "read_artifact" && it.state == ToolState.OUTPUT_AVAILABLE
                    } == true)
                }
                val job = rows().single()
                val calls = job.messages.flatMap { it.parts.filterIsInstance<ToolPart>() }
                check(job.isActive) { "No read checkpoint: ${job.status} ${calls.map { it.name to it.state }}" }
                val published = calls.single { it.name == "publish_artifact" }
                assertTrue(calls.takeWhile { it != published }.any { it.name == "calculate" && it.state == ToolState.OUTPUT_AVAILABLE })
                val store = artifactStore(app.filesDir, job.id, job.runId)
                val file = runBlocking { store.list().single() }
                if (gap) {
                    assertTrue(committed.isCompleted)
                    assertNull(published.output)
                    assertEquals(ToolState.INPUT_AVAILABLE, published.state)
                    assertFalse(job.restartable)
                } else {
                    val read = calls.last { it.name == "read_artifact" }
                    assertTrue(calls.indexOf(read) > calls.indexOf(published))
                    assertEquals(file.publicationReceipt(), published.output)
                    assertTrue(read.output.orEmpty().contains(file.sha256))
                }
                val body = runBlocking { requireNotNull(store.read(file.id)).decodeToString() }
                assertEquals(listOf("item,amount", "train,286", "hotel,736", "taxi,58", "total,1080"), body.trim().lines())
                shot("active")
                marker.writeText(listOf(owner, job.id, job.runId, file.id, file.sha256).joinToString("\n"))
                runBlocking { withTimeout(90000) { awaitCancellation() } }
            } else {
                val saved = marker.readLines()
                assertEquals(saved[0], owner)
                val job = rows().single { it.id == saved[1] }
                assertEquals(saved[2], job.runId)
                assertEquals(AgentTaskStatus.INTERRUPTED, job.status)
                assertFalse(job.restartable)
                val docs = app.documentsFor(job, job.runId)
                val file = runBlocking { docs.list().single() }
                assertEquals(saved[3], file.id)
                assertEquals(saved[4], file.sha256)
                assertEquals(!gap, job.hasSavedReceipt(job.runId, file))
                if (gap) {
                    val pending = job.messages.last().parts.filterIsInstance<ToolPart>().single { it.name == "publish_artifact" }
                    assertNull(pending.output)
                    assertEquals(ToolState.OUTPUT_ERROR, pending.state)
                    compose.waitUntil(20000) { app.personalAutomation.reports.value.any { it.runId == job.runId } }
                    val report = app.personalAutomation.reports.value.single { it.runId == job.runId }
                    assertEquals(AgentTaskStatus.INTERRUPTED, report.status)
                    assertEquals(publicationKey(job, job.runId, file), report.recoveredPublication)
                }
                assertFalse(job.hasSavedReceipt(job.runId, file.copy(id = "wrong")))
                val content = runBlocking { docs.sourceText(file) }
                if (phase != "workspace-dispatch") {
                    val quote = "quote-file-${job.runId}"
                    // Restoring the task ledger may finish before the Activity has a Compose root.
                    compose.waitUntil(30000) {
                        try {
                            compose.onAllNodesWithTag(quote).fetchSemanticsNodes().size == 1
                        } catch (missing: IllegalStateException) {
                            if (missing.message?.startsWith("No compose hierarchies") != true) throw missing
                            false
                        }
                    }
                    compose.onNodeWithTag("conversation").performScrollToNode(hasTestTag(quote))
                    compose.onNodeWithTag("restart-task").assertDoesNotExist()
                    shot("recovered")
                    if (gap) {
                        compose.onNodeWithTag("file-note-${job.runId}").assertTextEquals(app.getString(R.string.art_recovered))
                        val items = runBlocking { vm.references().candidates() }.filter { it.key.task == job.id }
                        assertEquals(ReferenceKind.FILE, items.single().key.kind)
                        assertEquals(file, items.single().key.file)
                        tap("agent-task-${job.id}")
                        compose.waitUntilAtLeastOneExists(hasTestTag("history-preview-${job.runId}"), 20000)
                        tap("close-tasks")
                        compose.waitUntilDoesNotExist(hasTestTag("task-center-panel"), 10000)
                        tap("agent-task-bar")
                        tap("open-artifacts")
                        val library = "artifact-chat-${job.runId}"
                        compose.waitUntilAtLeastOneExists(hasTestTag(library), 20000)
                        compose.waitUntilAtLeastOneExists(hasTestTag("history-preview-${job.runId}"), 20000)
                        tap(library)
                        compose.waitUntilDoesNotExist(hasTestTag("task-center-panel"), 10000)
                        compose.waitUntilAtLeastOneExists(hasTestTag(quote), 20000)
                    }
                    tap(quote)
                    compose.waitUntilAtLeastOneExists(hasTestTag("ref-excerpt"), 10000)
                    compose.onNodeWithTag("ref-excerpt").assertTextEquals(content.trim())
                    tap("ref-confirm")
                    assertEquals(1, rows().size)
                    if (handoff != "none") runBlocking {
                        app.tasks.setResourceCapacities(mapOf("local-inference" to 0))
                    }
                    compose.submitTaskText("继续核对引用的差旅表。已预付 800 元，请用计算工具算出还需报销多少。只回复金额，不要创建或修改文件。")
                    scenario.hideKeyboard()
                    if (handoff != "none") {
                        compose.waitUntil(20000) { rows().singleOrNull { it.id != job.id }?.status == AgentTaskStatus.QUEUED }
                        val queued = rows().single { it.id != job.id }
                        val context = queued.messages.first().parts.filterIsInstance<dev.ai.elements.core.model.DataPart>().single()
                        val pins = requireNotNull(context.workspaceBinding(app.agents.settings.value))
                        assertEquals(file.sha256, pins.files.single().digest)
                        assertEquals(job.runId, pins.files.single().run)
                        if (handoff == "revoke") runBlocking {
                            check(app.agents.saveWorkspace(app.agents.settings.value, false))
                            check(app.agents.saveWorkspace(app.agents.settings.value, true))
                            assertFalse(queued.workspaceGrantValid(app.agents.settings.value))
                        }
                        pending.writeText(queued.id)
                        runBlocking { withTimeout(90000) { awaitCancellation() } }
                    }
                }
                compose.waitUntil(90000) { rows().singleOrNull { it.id != job.id }?.isActive == false }
                val next = rows().single { it.id != job.id }
                if (handoff != "none") assertEquals(pending.readText(), next.id)
                if (handoff == "revoke") {
                    assertFalse(next.workspaceGrantValid(app.agents.settings.value))
                    assertTrue(next.status == AgentTaskStatus.FAILED || next.status == AgentTaskStatus.INTERRUPTED)
                    assertTrue(next.messages.flatMap { it.parts.filterIsInstance<ToolPart>() }.isEmpty())
                    assertEquals(file, runBlocking { docs.list().single() })
                    app.settings.setSingleChat(null)
                    return@use
                }
                assertEquals(AgentTaskStatus.COMPLETED, next.status)
                val tools = next.messages.flatMap { it.parts.filterIsInstance<ToolPart>() }
                check(tools.isNotEmpty() && tools.all { it.name == "calculate" })
                assertTrue(tools.any { it.output == "280" })
                assertTrue(next.messages.last().text.contains("280"))
                assertEquals(1, rows().single { it.id == job.id }.attempts.size)
                assertEquals(file, runBlocking { docs.list().single() })
                assertEquals(content, runBlocking { docs.sourceText(file) })
                assertTrue(runBlocking { artifactStore(app.filesDir, next.id, next.runId).list().isEmpty() })
                compose.waitUntilAtLeastOneExists(hasTestTag("chat-report-${next.runId}"), 20000)
                shot("result")
                app.settings.setSingleChat(null)
            }
        }
    }
}
