package dev.ai.elements.demo

import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.model.ToolState
import dev.ai.elements.demo.data.ResearchSettings
import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.harness.runtime.outputTruncated
import dev.ai.elements.harness.runtime.streamIncomplete
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class LiveChatLoopTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun comparePublicSourcesFromChat() {
        val args = InstrumentationRegistry.getArguments()
        val port = args.getString("chatPort")?.toIntOrNull()
        assumeTrue(port != null && port in 1024..65535)
        val inst = InstrumentationRegistry.getInstrumentation()
        check(inst.targetContext.packageName.startsWith("dev.ai.elements.demo.recovery.start"))
        val page = "https://raw.githubusercontent.com/androidx/androidx/androidx-main/work/work-runtime/src/main/java/androidx/work/PeriodicWorkRequest.kt"
        val handoff = args.getString("handoff") == "yes"
        val direct = args.getString("direct") == "yes"
        val automatic = args.getString("automatic") == "yes"
        val model = requireNotNull(args.getString("modelId"))
        val label = args.getString("modelLabel")?.takeIf { it.isNotBlank() } ?: model
        val profile = ProviderProfile("live-chat-loop", label, ProviderKind.OPENAI, "http://127.0.0.1:$port/v1", model, useTools = true)
        val app = resetDemoApp(profile)
        app.filesDir.listFiles()?.filter { it.name.startsWith("loop-") && it.extension == "png" }?.forEach { it.delete() }
        app.leanAgent()
        if (!handoff && args.getString("truncate") != "yes" && args.getString("disconnect") != "yes") app.agents.update { it.copy(research = ResearchSettings(
            web = true, guides = !direct, tasks = !direct, automaticInChat = direct, hosts = setOf("raw.githubusercontent.com"),
            automaticPages = if (direct) setOf(page) else if (automatic) setOf(page, page.replace("PeriodicWorkRequest", "OneTimeWorkRequest")) else emptySet())) }
        app.settings.selectChatMode(!direct)
        fun node(tag: String): SemanticsNodeInteraction {
            compose.waitUntil(18000) { compose.onAllNodesWithTag(tag, true).fetchSemanticsNodes().size == 1 }
            return compose.onNodeWithTag(tag, true)
        }
        fun tap(tag: String) { node(tag).performScrollTo().assertIsDisplayed().performClick() }
        fun shot(name: String, dialog: Boolean = false) {
            compose.onNodeWithTag("task-center-panel").assertDoesNotExist()
            val root = when {
                name == "group" -> compose.onNode(isDialog())
                dialog -> node("goal-editor")
                else -> compose.onRoot()
            }
            app.filesDir.resolve("loop-$name.png").outputStream().use {
                check(root.captureToImage().asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
            }
        }
        val scoped = args.getString("scoped") == "yes"
        val previous = java.net.ProxySelector.getDefault()
        val tunnel = args.getString("sourceRelay") == "yes"
        val tomorrow = args.getString("tomorrow") == "yes"
        val zone = java.time.ZoneId.of("Asia/Shanghai")
        val start = java.time.Instant.parse("2026-12-31T15:59:00Z")
        if (tomorrow) app.dependentGoals.useFixtureClock(java.time.Clock.fixed(start, zone))
        if (tunnel) java.net.ProxySelector.setDefault(object : java.net.ProxySelector() {
            override fun select(uri: java.net.URI): List<java.net.Proxy> =
                if (uri.scheme == "https" && uri.host == "raw.githubusercontent.com")
                    listOf(java.net.Proxy(java.net.Proxy.Type.HTTP, java.net.InetSocketAddress("127.0.0.1", port!!)))
                else previous?.select(uri) ?: listOf(java.net.Proxy.NO_PROXY)
            override fun connectFailed(uri: java.net.URI, sa: java.net.SocketAddress, ioe: java.io.IOException) = Unit
        })
        val originalPolicy = app.personalAutomation.policy.value
        val centerOnly = args.getString("centerOnly") == "yes"
        if (centerOnly) app.personalAutomation.configure(DeliveryPreferences(emptySet()))
        try {
            runChatActivity(app, page, ::node, ::tap, ::shot, tomorrow, scoped, automatic)
        } finally {
            if (centerOnly) app.restoreFixtureDelivery(originalPolicy)
            if (tomorrow) app.dependentGoals.useFixtureClock(null)
            if (tunnel) java.net.ProxySelector.setDefault(previous)
        }
    }

    private fun runChatActivity(
        app: DemoApplication, page: String, node: (String) -> SemanticsNodeInteraction,
        tap: (String) -> Unit, capture: (String, Boolean) -> Unit, tomorrow: Boolean, scoped: Boolean, automatic: Boolean,
    ) {
        fun shot(name: String, dialog: Boolean = false) = capture(name, dialog)
        val otherPage = page.replace("PeriodicWorkRequest.kt", "OneTimeWorkRequest.kt")
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var vm: ChatViewModel
            scenario.onActivity { vm = ViewModelProvider(it)[ChatViewModel::class.java] }
            val owner = vm.conversationId.value
            fun rows() = app.tasks.tasks.value.filter { it.conversationId == owner }
            fun row(id: String) = rows().single { it.id == id }
            fun submit(text: String): String {
                val count = rows().size
                compose.submitTaskText(text)
                scenario.hideKeyboard()
                compose.waitUntil(15000) { rows().size > count }
                return rows().last().id
            }
            fun report(id: String): TaskReport {
                compose.waitUntil(90000) {
                    row(id).needsAttention || app.personalAutomation.reports.value.any { it.taskId == id }
                }
                check(row(id).status == AgentTaskStatus.COMPLETED) { "Task status: ${row(id).status}, ${row(id).error}" }
                row(id).messages.assertToolTrace()
                return app.personalAutomation.reports.value.single { it.taskId == id }
            }
            fun calls(task: AgentTask) = task.messages.last().parts.filterIsInstance<ToolPart>()
            fun verifySource(id: String, tool: String): TaskReport {
                val result = report(id)
                val reads = calls(row(id)).filter { it.name == tool }
                if (tool == "search_knowledge") {
                    // The local guide can be queried again with a distinct phrase.
                    assertTrue(reads.size in 1..3)
                    assertEquals(reads.size, reads.map { Json.parseToJsonElement(it.input) }.distinct().size)
                } else if (scoped) {
                    assertEquals(2, reads.size)
                    assertEquals(setOf(page, otherPage), reads.map {
                        Json.parseToJsonElement(it.input).jsonObject.getValue("url").jsonPrimitive.content
                    }.toSet())
                    assertEquals(listOf(if (automatic) "AUTO_APPROVED" else "APPROVED_SCOPE", "AUTO_APPROVED"),
                        row(id).attempts.single().decisions.map { it.outcome })
                    compose.waitUntil(8000) { app.tasks.approvalScopes.value.isEmpty() }
                } else assertEquals(1, reads.size)
                check(reads.all { it.state == ToolState.OUTPUT_AVAILABLE }) { "$tool: failed read" }
                check(reads.any { "15" in it.output.orEmpty() }) { "No interval in $tool result" }
                assertTrue("15" in result.summary && result.sources.isNotEmpty())
                return result
            }
            try {
                node("prompt-input")
                shot("home")
                val disconnect = InstrumentationRegistry.getArguments().getString("disconnect") == "yes"
                if (disconnect || InstrumentationRegistry.getArguments().getString("truncate") == "yes") {
                    val prompt = "按顺序写出 1 到 100 的所有整数，不使用工具。"
                    val id = submit(prompt)
                    compose.waitUntil(45000) { !row(id).isActive }
                    val stopped = row(id)
                    assertEquals(AgentTaskStatus.FAILED, stopped.status)
                    assertEquals(disconnect, stopped.attempts.single().streamIncomplete)
                    assertEquals(!disconnect, stopped.attempts.single().outputTruncated)
                    assertEquals(0, stopped.attempts.single().toolCalls)
                    assertEquals(dev.ai.elements.core.model.Role.ASSISTANT, stopped.messages.last().role)
                    assertTrue(stopped.messages.last().text.isNotBlank())
                    compose.waitUntil(15000) { app.personalAutomation.reports.value.any { it.taskId == id } }
                    assertTrue(app.personalAutomation.reports.value.single { it.taskId == id }.summary.isEmpty())
                    node("chat-report-${stopped.runId}").performScrollTo().assertIsDisplayed()
                    compose.onNodeWithText(app.getString(if (disconnect) R.string.reply_incomplete else R.string.reply_truncated), useUnmergedTree = true).assertIsDisplayed()
                    compose.waitForIdle()
                    Thread.sleep(450)
                    shot("cut-task")
                    tap("details-${stopped.runId}")
                    node("run-markdown").performScrollTo().assertIsDisplayed()
                    compose.onNodeWithText(app.getString(if (disconnect) R.string.detail_incomplete else R.string.detail_truncated), useUnmergedTree = true).assertIsDisplayed()
                    app.filesDir.resolve("loop-cut-detail.png").outputStream().use {
                        check(node("task-center-panel").captureToImage().asAndroidBitmap()
                            .compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
                    }
                    node("close-tasks").performClick()
                    compose.waitUntilDoesNotExist(hasTestTag("task-center-panel"), 10000)
                    scenario.onActivity { vm.newChat() }
                    app.settings.selectChatMode(false)
                    compose.waitUntil(8000) { vm.conversationId.value != owner && !vm.settings.personalMode.value }
                    compose.waitForIdle()
                    compose.submitTaskText(prompt)
                    scenario.hideKeyboard()
                    compose.waitUntil(45000) { vm.chatState.value.status == dev.ai.elements.core.model.ChatStatus.ERROR }
                    assertEquals(app.getString(if (disconnect) R.string.chat_incomplete else R.string.chat_truncated), vm.chatState.value.error)
                    val partial = vm.chatState.value.messages.last()
                    assertEquals(dev.ai.elements.core.model.Role.ASSISTANT, partial.role)
                    assertTrue(partial.text.isNotBlank())
                    node("chat-error").performScrollTo().assertIsDisplayed()
                    compose.waitUntil(8000) {
                        compose.onAllNodes(hasText(partial.text.trim(), substring = true) and hasAnyAncestor(hasTestTag("conversation")) and
                            !hasAnyAncestor(hasTestTag("user-message")), true).fetchSemanticsNodes().isNotEmpty()
                    }
                    compose.waitForIdle()
                    Thread.sleep(450)
                    shot("cut-chat")
                    return
                }
                if (InstrumentationRegistry.getArguments().getString("handoff") == "yes") {
                    node("chat-mode").performClick()
                    node("personal-auto").performClick()
                    fun say(text: String) {
                        val count = vm.chatState.value.messages.size
                        compose.submitTaskText(text)
                        scenario.hideKeyboard()
                        compose.waitUntil(45000) {
                            val state = vm.chatState.value
                            !state.isBusy && state.messages.size >= count + 2
                        }
                        val reply = vm.chatState.value.messages.last()
                        check(reply.text.isNotBlank())
                        vm.chatState.value.messages.assertToolTrace()
                        compose.waitForIdle()
                        Thread.sleep(500)
                    }
                    say("你可以做什么啊？请用一句中文介绍。")
                    check(rows().isEmpty())
                    val intro = vm.chatState.value.messages.last()
                    check(intro.parts.none { it is ToolPart })
                    check("后台" in intro.text && listOf("计算", "核算", "核对", "整理", "总结", "分析", "起草", "费用", "算账").any { it in intro.text })
                    check(listOf("联网搜索", "浏览网页", "生成文件", "访问文件").none { it in intro.text })
                    shot("hello")
                    val explicit = InstrumentationRegistry.getArguments().getString("explicit") == "yes"
                    say(if (explicit) "请在后台帮我整理两项费用，车费 12 元、餐费 8 元。请按类别列出费用，并算出合计。"
                        else "请交给独立助理整理两项费用，车费 12 元、餐费 8 元。请按类别列出费用，并算出合计。")
                    val accepted = rows().single()
                    val parent = vm.chatState.value.messages.last()
                    val dispatched = parent.parts.filterIsInstance<ToolPart>().count { it.name == "delegate_task" }
                    assertEquals(if (explicit) 0 else 1, dispatched)
                    val centerOnly = InstrumentationRegistry.getArguments().getString("centerOnly") == "yes"
                    if (explicit) assertEquals(app.getString(if (centerOnly) R.string.handoff_center else R.string.handoff_accepted), parent.text)
                    check(accepted.isActive && !accepted.inlinePending)
                    val index = dev.ai.elements.harness.runtime.taskReceiptIndex(owner, rows())
                    val links = dev.ai.elements.demo.ui.acknowledgedHandoffs(vm.chatState.value.messages, index)
                    assertEquals(accepted.runId, links.values.single().runId)
                    check(accepted.id !in parent.text && accepted.runId !in parent.text)
                    shot("handoff")
                    if (centerOnly) {
                        val tag = "chat-task-center-${accepted.runId}"
                        check(!app.personalAutomation.permitsChat(accepted))
                        node(tag).performScrollTo().assertIsDisplayed()
                        compose.waitUntil(90000) { !row(accepted.id).isActive }
                        val finished = row(accepted.id)
                        check(finished.status == AgentTaskStatus.COMPLETED && finished.attempts.size == 1)
                        finished.messages.assertToolTrace()
                        check("20" in finished.messages.last().text)
                        check(app.personalAutomation.reports.value.none { it.runId == accepted.runId })
                        check("20" !in parent.text)
                        check(listOf("发回对话", "发回聊天", "在这里汇报", "在此汇报").none { it in parent.text })
                        compose.onAllNodesWithTag(tag).assertCountEquals(1)
                        compose.onNodeWithTag("chat-report-${accepted.runId}").assertDoesNotExist()
                        node(tag).performScrollTo().assertIsDisplayed()
                        compose.waitForIdle()
                        shot("delivery")
                        node(tag).performClick()
                        node("run-detail-${accepted.runId}").assertIsDisplayed()
                        return
                    }
                    val delivered = report(accepted.id)
                    val values = Regex("""(?<![0-9.])[0-9]+(?:[.]0+)?(?![0-9]|[.][0-9])""")
                        .findAll(delivered.summary).map { it.value.substringBefore('.') }.toSet()
                    check(values.containsAll(setOf("12", "8", "20")) && rows().size == 1)
                    check(rows().single().attempts.size == 1)
                    check(app.personalAutomation.reports.value.count { it.runId == accepted.runId } == 1)
                    node("chat-report-${accepted.runId}").performScrollTo().assertIsDisplayed()
                    compose.waitForIdle()
                    Thread.sleep(500)
                    shot("delivery")
                    if (InstrumentationRegistry.getArguments().getString("overview") == "yes") {
                        node("chat-mode").performClick()
                        node("mode-classic").performClick()
                        val profile = app.providers.selected
                        try {
                            for (tools in listOf(true, false)) {
                                val previous = vm.conversationId.value
                                scenario.onActivity {
                                    app.providers.upsert(profile.copy(useTools = tools))
                                    vm.newChat()
                                }
                                compose.waitUntil(10000) { vm.conversationId.value != previous &&
                                    !app.settings.personalMode.value && app.providers.selected.useTools == tools &&
                                    vm.chatState.value.messages.isEmpty() }
                                compose.waitForIdle()
                                say("你可以做什么啊？请用一句中文介绍。")
                                val response = vm.chatState.value.messages.last()
                                check(response.parts.none { it is ToolPart })
                                check(app.tasks.tasks.value.none { it.conversationId == vm.conversationId.value })
                                check(listOf("后台", "联网搜索", "浏览网页", "生成文件").none { it in response.text })
                                if (!tools) check("调用工具" !in response.text && "访问设备" !in response.text)
                                shot(if (tools) "classic" else "plain")
                            }
                        } finally {
                            scenario.onActivity { app.providers.upsert(profile) }
                        }
                    }
                    return
                }
                if (InstrumentationRegistry.getArguments().getString("direct") == "yes") {
                    fun reads() = vm.chatState.value.messages.flatMap { callsFor -> callsFor.parts.filterIsInstance<ToolPart>() }
                        .filter { it.name == "web_fetch" }
                    compose.submitTaskText("仅调用一次 web_fetch 读取 $page ，仅根据返回内容，用 Markdown 二级标题和两条短列表说明类名和用途。不要追加调查。")
                    scenario.hideKeyboard()
                    compose.waitUntil(60000) { !vm.chatState.value.isBusy && reads().isNotEmpty() }
                    assertEquals(page, reads().single().location)
                    assertEquals(ToolState.OUTPUT_AVAILABLE, reads().single().state)
                    assertTrue("PeriodicWorkRequest" in vm.chatState.value.messages.last().text)
                    assertTrue(rows().isEmpty())
                    compose.waitForIdle()
                    Thread.sleep(700)
                    shot("sources")
                    compose.submitTaskText("仅调用一次 web_fetch 读取 $otherPage ，仅根据该页简述一次性任务用途。不要追加调查。")
                    scenario.hideKeyboard()
                    compose.waitUntil(45000) { reads().last().state == ToolState.APPROVAL_REQUESTED }
                    assertEquals(otherPage, reads().last().location)
                    node("approve").performScrollTo().assertIsDisplayed()
                    shot("approval")
                    tap("approve")
                    compose.waitUntil(60000) { !vm.chatState.value.isBusy }
                    assertEquals(2, reads().size)
                    assertTrue(reads().all { it.state == ToolState.OUTPUT_AVAILABLE })
                    vm.chatState.value.messages.assertToolTrace()
                    assertTrue(rows().isEmpty())
                    return
                }
                if (InstrumentationRegistry.getArguments().getString("grouped") == "yes") {
                    val a = submit("请阅读 AndroidX 公开源码 $page ，用一句话回答周期任务的最短间隔。")
                    compose.waitUntil(45000) { row(a).needsAttention }
                    val b = submit("请阅读 AndroidX 公开源码 $otherPage ，用一句话说明一次性任务的用途。")
                    compose.waitUntil(45000) { row(b).needsAttention }
                    tap("review-pages")
                    compose.onNode(isDialog()).assertExists()
                    compose.waitForIdle()
                    Thread.sleep(500)
                    shot("group")
                    node("approve-pages").performClick()
                    compose.waitUntil(10000) { !row(a).needsAttention && !row(b).needsAttention }
                    for ((id, target) in listOf(a to page, b to otherPage)) {
                        assertTrue(report(id).sources.any { it.url == target })
                        val read = calls(row(id)).single { it.name == "web_fetch" }
                        assertEquals(ToolState.OUTPUT_AVAILABLE, read.state)
                        assertEquals(target, read.location)
                        assertEquals("GROUP_APPROVED", row(id).attempts.single().decisions.single().outcome)
                    }
                    shot("sources")
                    return
                }
                val guide = submit("在知识库搜索「重复计划的最短间隔」，用一句话告诉我结果。")
                val first = verifySource(guide, "search_knowledge")
                val online = submit(if (scoped)
                    "请先读取 $page 再读取 $otherPage ，两份公开源码分别读取一次。比较后只用一句话回答周期任务的最短间隔。"
                    else "请阅读 AndroidX 公开源码 $page ，用一句话回答周期任务的最短间隔。")
                if (!automatic) {
                    compose.waitUntil(45000) { row(online).needsAttention || !row(online).isActive }
                    node("approve")
                    compose.onNodeWithText(page, useUnmergedTree = true).performScrollTo().assertIsDisplayed()
                    val pending = row(online)
                    val call = calls(pending).single { it.id == pending.approvalId }
                    assertEquals("web_fetch", call.name)
                    assertEquals(page, Json.parseToJsonElement(call.input).jsonObject.getValue("url").jsonPrimitive.content)
                    compose.waitForIdle()
                    Thread.sleep(550)
                    if (scoped) node("scope-site").performScrollTo().assertIsDisplayed()
                    shot("approval")
                    tap(if (scoped) "scope-site" else "approve")
                    compose.waitUntil(10000) { !row(online).needsAttention }
                }
                val second = verifySource(online, "web_fetch")
                assertTrue(second.sources.any { it.url == page })
                if (scoped) {
                    assertTrue(second.sources.any { it.url == otherPage })
                    node("details-auto-${second.runId}").performScrollTo().assertIsDisplayed()
                }
                val compare = "chat-compare-${second.runId}"
                node(compare).performScrollTo()
                shot("sources")
                tap(compare)
                node("goal-investigate").assertIsSelected()
                tap("goal-summary")
                node("goal-summary").assertIsSelected()
                tap("goal-investigate")
                tap("goal-source-$online")
                node("goal-commit").assertIsNotEnabled()
                node("goal-count").assertTextEquals("1 / 2")
                tap("goal-source-$online")
                node("goal-commit").assertIsEnabled()
                node("goal-source-$guide").assertIsOn()
                node("goal-source-$online").assertIsOn()
                node("goal-instruction").performTextReplacement("核对两份资料，用一句中文说明 WorkManager 重复任务的最短间隔，写出数字。")
                scenario.hideKeyboard()
                tap("goal-loop")
                if (tomorrow) tap("stage-tomorrow")
                node("goal-instruction").performScrollTo()
                compose.waitForIdle()
                Thread.sleep(650)
                shot("goal", true)
                node("goal-commit").assertIsEnabled().assertIsDisplayed().performClick()
                compose.waitUntil(15000) { rows().size == 4 }
                val investigation = rows().single { it.investigates }
                val final = rows().single { it.isFinalStage }
                assertTrue(final.autoReview)
                assertEquals(setOf(first.runId, second.runId), investigation.dependencies().required.map { it.runId }.toSet())
                val check = report(investigation.id)
                check(calls(row(investigation.id)).count { it.name == "read_task_result" && it.state == ToolState.OUTPUT_AVAILABLE } == 2)

                assertTrue("15" in check.summary)
                if (tomorrow) {
                    val goals = app.dependentGoals
                    val zone = goals.clock().zone
                    val due = java.time.Instant.parse("2027-01-01T01:00:00Z")
                    assertEquals(due.toEpochMilli(), final.stageDeadline)
                    fun wake(at: java.time.Instant): dev.ai.elements.harness.runtime.ReadRecoveryResult {
                        goals.useFixtureClock(java.time.Clock.fixed(at, zone))
                        return kotlinx.coroutines.runBlocking { goals.recoverDeadline(final.id, final.runId) }
                    }
                    assertEquals(dev.ai.elements.harness.runtime.ReadRecoveryResult.WAIT_FOR_NETWORK, wake(due.minusMillis(1)))
                    assertEquals(AgentTaskStatus.QUEUED, row(final.id).status)
                    val time = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT,
                        java.text.DateFormat.SHORT).format(java.util.Date(final.stageDeadline))
                    node("chat-run-${final.runId}").performScrollTo()
                    compose.onNodeWithText(app.getString(R.string.stage_time, time), useUnmergedTree = true).assertIsDisplayed()
                    shot("waiting")
                    assertEquals(dev.ai.elements.harness.runtime.ReadRecoveryResult.COMPLETED, wake(due))
                    assertEquals(dev.ai.elements.harness.runtime.ReadRecoveryResult.STALE, wake(due.plusMillis(1)))
                }
                val result = report(final.id)
                assertTrue(result.sources.any { it.url == page })
                assertTrue(result.sources.any { it.url == first.sources.first().url })
                assertNotNull(row(final.id).nextSuggestion())
                assertTrue("15" in result.summary)
                assertTrue(rows().all { it.attempts.size == 1 })
                assertNull(vm.taskPanel.value)
                val receipt = "review-${final.runId}"
                val bounds = node(receipt).performScrollTo().assertIsDisplayed().fetchSemanticsNode().boundsInRoot
                val quote = node("quote-task-${final.runId}").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
                check(quote.center.y in bounds.top..bounds.bottom && !quote.overlaps(bounds)) {
                    "Review and quote must share a row without overlapping"
                }
                node(receipt).performClick()
                node("review-detail-${final.runId}").performScrollTo().assertIsDisplayed()
                compose.waitForIdle()
                Thread.sleep(450)
                app.filesDir.resolve("loop-audit.png").outputStream().use {
                    check(compose.onNodeWithTag("task-center-panel").captureToImage().asAndroidBitmap()
                        .compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
                }
                node("close-tasks").performClick()
                compose.waitUntilDoesNotExist(hasTestTag("task-center-panel"), 10000)
                val next = "chat-next-${final.runId}"
                node(next).performScrollTo()
                shot("result")
                tap(next)
                node("goal-source-${final.id}").assertIsOn()
                assertEquals(4, rows().size)
                rows().forEach { it.messages.assertToolTrace() }
                shot("proposal", true)
                tap("goal-advanced")
                node("goal-recover").assertIsOff()
                tap("goal-recover")
                node("goal-recover").assertIsOn()
                tap("goal-recover")
                node("goal-recover").assertIsOff()
                tap("goal-advanced")
                tap("goal-all")
                node("goal-source-$online").assertIsOff()
                node("goal-close").performClick()
                compose.waitUntilDoesNotExist(hasTestTag("goal-selection"), 10000)
                assertEquals(4, rows().size)
                node("coord-summary").performClick()
                val sheet = node("coord-sheet")
                val details = "goal-progress-${final.id}"
                tap(details)
                node("goal-links-${final.id}").assertExists()
                tap(details)
                compose.onNodeWithTag("goal-links-${final.id}", true).assertDoesNotExist()
                compose.onNodeWithTag("coord-row-${investigation.runId}", true).assertDoesNotExist()
                node("goal-create").assertIsDisplayed()
                compose.waitForIdle()
                Thread.sleep(550)
                app.filesDir.resolve("loop-overview.png").outputStream().use {
                    check(sheet.captureToImage().asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
                }
                node("coord-close").performClick()
                compose.waitUntilDoesNotExist(hasTestTag("coord-sheet"), 10000)
                val choice = submit("用单选表单让我选提醒时段，标题为时段，选项为上午、下午。选完后只回复所选时段，先不设提醒。")
                compose.waitUntil(40000) { row(choice).needsAttention || !row(choice).isActive }
                assertEquals(AgentTaskStatus.WAITING_INPUT, row(choice).status)
                tap("input-option-时段-下午")
                node("input-option-时段-下午").assertIsSelected()
                compose.waitForIdle()
                Thread.sleep(550)
                shot("question")
                tap("input-submit")
                compose.waitUntil(15000) { !row(choice).needsAttention }
                val ack = report(choice)
                assertTrue("下午" in ack.summary)
                assertEquals("INPUT_ACCEPTED", row(choice).attempts.single().decisions.single().outcome)
                node("chat-report-${ack.runId}").performScrollTo()
                shot("answered")
                assertNull(vm.taskPanel.value)
                node("history-open").performClick()
                node("drawer-settings").performClick()
                node("settings-list")
                compose.waitForIdle()
                Thread.sleep(650)
                shot("settings")
                val appearance = app.settings.appearance.value
                try {
                    compose.runOnIdle {
                        app.settings.update(appearance.copy(
                            themeMode = dev.ai.elements.demo.data.ThemeMode.DARK,
                            textSize = dev.ai.elements.demo.data.TextSize.EXTRA_LARGE,
                        ))
                    }
                    compose.waitForIdle()
                    Thread.sleep(650)
                    shot("dark-settings")
                    node("settings-list").performScrollToNode(hasTestTag("settings-page:diagrams"))
                    node("settings-page:diagrams").assertIsDisplayed()
                    node("settings-list").performScrollToNode(hasTestTag("settings-page:providers"))
                } finally {
                    compose.runOnIdle { app.settings.update(appearance) }
                }
                compose.waitForIdle()
                node("settings-page:providers").performClick()
                node("settings-page")
                compose.waitForIdle()
                Thread.sleep(650)
                shot("providers")
            } catch (e: Throwable) {
                runCatching { shot("failure") }
                throw e
            } finally {
                scenario.onActivity { vm.dismissGoal() }
                app.settings.setPersonalMode(false)
            }
        }
    }
}
