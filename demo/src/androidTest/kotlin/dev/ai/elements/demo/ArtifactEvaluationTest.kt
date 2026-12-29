package dev.ai.elements.demo

import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.model.ToolState
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assume.assumeTrue

@OptIn(ExperimentalTestApi::class)
class ArtifactEvaluationTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun createAndPlay() {
        val args = InstrumentationRegistry.getArguments()
        val phase = args.getString("goalPhase")
        val revise = phase == "revision" || phase == "revision-reopen"
        val reopen = phase == "artifact-reopen" || phase == "revision-reopen"
        assumeTrue((revise || reopen || args.getString("goalPhase") == "artifact") && android.os.Build.VERSION.SDK_INT >= 33)
        val app = ApplicationProvider.getApplicationContext<DemoApplication>()
        check(app.packageName.startsWith("dev.ai.elements.demo.recovery."))
        if (reopen) runBlocking { app.tasks.restore() } else {
            val port = requireNotNull(args.getString("evalPort")).toInt()
            require(port in 1024..65535)
            val profile = ProviderProfile("cube-test", "Bailian", ProviderKind.OPENAI,
                "http://127.0.0.1:$port/v1", requireNotNull(args.getString("modelId")), useTools = true)
            app.getSystemService(android.app.LocaleManager::class.java).applicationLocales =
                android.os.LocaleList.forLanguageTags("zh-CN")
            resetDemoApp(profile)
            app.leanAgent()
            app.agents.update { it.copy(workspaceFiles = true) }
            app.providers.setApiKey(profile.id, requireNotNull(args.getString("fixtureId")))
        }
        val inst = InstrumentationRegistry.getInstrumentation()
        fun tap(tag: String) {
            compose.waitUntilAtLeastOneExists(hasTestTag(tag), 20000)
            compose.onNodeWithTag(tag).performClick()
        }
        fun shot(name: String) {
            Thread.sleep(500)
            app.filesDir.resolve("$name.png").outputStream().use {
                check(inst.uiAutomation.takeScreenshot().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
            }
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            fun task() = app.tasks.tasks.value.singleOrNull()
            if (reopen) {
                lateinit var vm: ChatViewModel
                it.onActivity { a -> vm = androidx.lifecycle.ViewModelProvider(a)[ChatViewModel::class.java] }
                val owner = requireNotNull(task()).conversationId
                compose.waitUntil(15000) { vm.conversations.value.any { chat -> chat.id == owner } }
                it.onActivity { vm.open(owner) }
            } else {
                tap("chat-mode")
                tap("mode-personal")
                compose.submitTaskText("帮我制作一个网页，使用 Three.js 做个魔方游戏吧。手机上能拖动视角，点击 U、U′ 等按钮转动各层，显示步数，支持打乱和重置。请使用标准 button，按钮文字用 U、U′、重置，计数用“步数：0”。")
                compose.waitUntil(30000) { task()?.status == AgentTaskStatus.RUNNING }
                val run = requireNotNull(task()).runId
                tap("progress-$run")
                compose.waitUntilAtLeastOneExists(hasTestTag("run-detail-$run"), 10000)
                shot("progress")
                tap("close-tasks")
                compose.waitUntil(300000) { task()?.isActive == false }
            }
            val first = requireNotNull(task()).attempts.first().runId
            if (revise && !reopen) {
                tap("edit-$first")
                compose.onNodeWithTag("revision-input").performTextReplacement(
                    "给这个魔方加一个始终可见的计时器，元素 id 为 timer，打开网页就开始每秒更新。不要遮挡按钮，保留所有功能。"
                )
                tap("revision-submit")
                compose.waitUntil(20000) { task()?.runId != first }
                compose.waitUntil(260000) { task()?.isActive == false }
                it.hideKeyboard()
                shot("revision")
            }
            val run = requireNotNull(task()).runId
            if (revise) check(first != run)
            compose.waitUntilAtLeastOneExists(hasTestTag("preview-$run"), 20000)
            it.hideKeyboard()
            val done = requireNotNull(task())
            shot("answer")
            if (revise) {
                tap("earlier-$first")
                compose.waitUntilAtLeastOneExists(hasTestTag("preview-$first"), 10000)
                tap("earlier-$first")
            }
            check(done.status == AgentTaskStatus.COMPLETED) { "Status: ${done.status}" }
            val calls = done.messages.flatMap { it.parts.filterIsInstance<ToolPart>() }
            check(calls.any { it.name == "publish_artifact" && it.state == ToolState.OUTPUT_AVAILABLE }) { "No successful artifact tool" }
            runBlocking {
                val store = artifactStore(app.filesDir, done.id, run)
                val saved = store.list().single { it.mediaType == "text/html" }
                val html = requireNotNull(store.read(saved.id)).decodeToString()
                check("THREE." in html)
                app.filesDir.resolve("game.html").writeText(html)
                app.filesDir.resolve("verified").writeText("${saved.sizeBytes} ${saved.sha256} ${calls.size}")
            }
            compose.onNodeWithTag("preview-$run").assertIsDisplayed()
            val note = if (revise) app.getString(R.string.art_revised, 1, 2) else app.getString(R.string.art_page_ready)
            compose.waitUntilAtLeastOneExists(hasText(note), 10000)
            compose.onNode(hasText(note) and
                hasAnyAncestor(hasTestTag("chat-report-$run"))).assertIsDisplayed()
            if (compose.onAllNodesWithTag("instructions-$run").fetchSemanticsNodes().isNotEmpty()) {
                tap("instructions-$run")
                compose.onNodeWithTag("instructions-$run").assertTextContains(app.getString(R.string.art_less))
                tap("instructions-$run")
            }
            val count = done.attempts.single { it.runId == run }.toolCalls
            // The timeline labels a single action by its purpose. Run metrics still show the exact count.
            if (count == 1) compose.onNode(hasText(app.getString(R.string.step_file)) and
                hasAnyAncestor(hasTestTag("chat-report-$run"))).assertExists()
            compose.onNode(hasTestTag("agent-task-${done.id}") and
                hasAnyAncestor(hasTestTag("chat-report-$run"))).performClick()
            compose.waitUntilAtLeastOneExists(hasTestTag("agent-run-history"), 10000)
            tap("run-metrics-$run")
            compose.onNodeWithText(app.getString(R.string.route_usage_counts, count, done.attempts.last().tokens)).assertExists()
            tap("run-metrics-$run")
            tap("history-preview-$run")
            compose.waitUntilAtLeastOneExists(hasTestTag("offline-page"), 10000)
            tap("close-preview")
            compose.onNodeWithTag("agent-run-history").performScrollToNode(hasTestTag("tool-publish_artifact"))
            tap("tool-publish_artifact")
            shot("history")
            tap("close-tasks")
            tap("preview-$run")
            compose.waitUntilAtLeastOneExists(hasTestTag("offline-page"), 10000)
            fun find(v: View): WebView? = when (v) {
                is WebView -> v
                is ViewGroup -> (0 until v.childCount).firstNotNullOfOrNull { find(v.getChildAt(it)) }
                else -> null
            }
            fun js(code: String): String {
                val result = java.util.concurrent.ArrayBlockingQueue<String>(1)
                inst.runOnMainSync {
                    val page = android.view.inspector.WindowInspector.getGlobalWindowViews().firstNotNullOf { find(it) }
                    page.evaluateJavascript(code) { result.offer(it) }
                }
                return requireNotNull(result.poll(10, java.util.concurrent.TimeUnit.SECONDS))
            }
            compose.waitUntil(15000) {
                js("typeof THREE==='object' && [...document.querySelectorAll('canvas')].some(c=>c.width>0 && c.height>0)") == "true"
            }
            if (revise) {
                runBlocking {
                    val root = artifactStore(app.filesDir, done.id, first)
                    val old = root.list().single()
                    val current = artifactStore(app.filesDir, done.id, run).list().single()
                    check(old.sha256 != current.sha256 && old.label == current.label)
                    check(root.read(old.id) != null)
                    app.filesDir.resolve("summary.txt").writeText("${old.sha256}\n${current.sha256}")
                }
                val initial = js("document.getElementById('timer')?.innerText")
                check(initial != "null")
                compose.waitUntil(8000) { js("document.getElementById('timer')?.innerText") != initial }
                shot("timer")
                tap("close-preview")
                tap("version-$run")
                compose.onNodeWithText(app.getString(R.string.art_viewing, 1)).assertIsDisplayed()
                tap("preview-$run")
                compose.waitUntilAtLeastOneExists(hasTestTag("offline-page"), 10000)
                compose.waitUntil(15000) { js("!!document.querySelector('canvas') && !document.getElementById('timer')") == "true" }
                shot("original")
                tap("close-preview")
                tap("version-$run")
                tap("preview-$run")
                compose.waitUntilAtLeastOneExists(hasTestTag("offline-page"), 10000)
                compose.waitUntil(15000) { js("!!document.getElementById('timer') && !!document.querySelector('canvas')") == "true" }
            }
            shot("game")
            fun touch(pattern: String) {
                val target = js("""(()=>{
                    const b=[...document.querySelectorAll('button,[role=button]')].find(x=>/$pattern/.test(x.innerText.trim()));
                    if(!b)return null;
                    const r=b.getBoundingClientRect();
                    return [(r.x+r.width/2)/innerWidth,(r.y+r.height/2)/innerHeight]
                })()""")
                check(target != "null") { "Missing control: $pattern" }
                val xy = target.removeSurrounding("[", "]").split(",").map { it.toFloat() }
                check(xy.size == 2 && xy.all { it > 0f && it < 1f })
                val loc = IntArray(2)
                inst.runOnMainSync {
                    val page = android.view.inspector.WindowInspector.getGlobalWindowViews().firstNotNullOf { find(it) }
                    page.getLocationOnScreen(loc)
                    loc[0] += (page.width * xy[0]).toInt()
                    loc[1] += (page.height * xy[1]).toInt()
                }
                val down = android.os.SystemClock.uptimeMillis()
                for (action in listOf(android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP)) {
                    val event = android.view.MotionEvent.obtain(down, android.os.SystemClock.uptimeMillis(),
                        action, loc[0].toFloat(), loc[1].toFloat(), 0)
                    event.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
                    check(inst.uiAutomation.injectInputEvent(event, true))
                    event.recycle()
                    Thread.sleep(80)
                }
            }
            fun steps(n: Int) {
                compose.waitUntil(10000) {
                    js("""/(步数|Moves|步)[\s:：]*$n\b/i.test(document.body.innerText.replace(/\s+/g,''))""") == "true"
                }
            }
            steps(0)
            touch("^U$")
            steps(1)
            shot("turned")
            touch("^U[′'’]$")
            steps(2)
            shot("inverse")
            touch("重置")
            steps(0)
            shot("reset")
            tap("preview-edit")
            compose.waitUntilAtLeastOneExists(hasTestTag("revision-input"), 10000)
            compose.onNodeWithText(app.getString(R.string.close)).performClick()
            tap("close-preview")
            compose.waitUntilAtLeastOneExists(hasTestTag("thumbnail-$run"), 10000)
            shot("after-play")
            // Intercept only the picker, then check real bytes written via the Android resolver.
            val downloads = android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI
            val destination = requireNotNull(app.contentResolver.insert(downloads, android.content.ContentValues().apply {
                put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, "preview-${java.util.UUID.randomUUID()}.html")
                put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "text/html")
                put(android.provider.MediaStore.MediaColumns.IS_PENDING, 1)
            }))
            val monitor = inst.addMonitor(android.content.IntentFilter(android.content.Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(android.content.Intent.CATEGORY_OPENABLE)
                addDataType("text/html")
            }, android.app.Instrumentation.ActivityResult(android.app.Activity.RESULT_OK,
                android.content.Intent().setData(destination)), true)
            try {
                tap("export-$run")
                compose.waitUntil(10000) {
                    try {
                        app.contentResolver.openInputStream(destination)?.bufferedReader()?.use { reader ->
                            val html = reader.readText()
                            html.contains("Three.js Authors") && html.trimEnd().endsWith("</html>", true) &&
                                "https://cdnjs.cloudflare.com/ajax/libs/three.js/r128" !in html
                        } == true
                    } catch (_: java.io.FileNotFoundException) {
                        // A pending Downloads entry has no file until the app opens its stream.
                        false
                    }
                }
                check(monitor.hits == 1)
            } finally {
                inst.removeMonitor(monitor)
                // Only this test's pending item was created, never the user's documents.
                app.contentResolver.delete(destination, null, null)
            }
            tap("agent-task-bar")
            compose.waitUntilAtLeastOneExists(hasTestTag("task-center-panel"), 10000)
            shot("center")
            tap("open-artifacts")
            compose.waitUntilAtLeastOneExists(hasTestTag("history-preview-$run"), 10000)
            shot("library")
            tap("history-preview-$run")
            compose.waitUntilAtLeastOneExists(hasTestTag("offline-page"), 10000)
            tap("close-preview")
            tap("artifact-chat-$run")
            compose.waitUntil(10000) { compose.onAllNodesWithTag("task-center-panel").fetchSemanticsNodes().isEmpty() }
            compose.onNodeWithTag("preview-$run").assertExists()
        }
    }
}
