package dev.ai.elements.demo

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.ai.elements.core.agent.StaticCapability
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.chat.ToolApprover
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.TextPart
import dev.ai.elements.harness.AgentHarness
import dev.ai.elements.harness.ModelCandidate
import dev.ai.elements.harness.ModelRouter
import dev.ai.elements.harness.browser.WebBrowser
import dev.ai.elements.harness.filesystem.FileSystem
import dev.ai.elements.harness.planning.InMemoryPlanStore
import dev.ai.elements.harness.planning.Planning
import dev.ai.elements.harness.planning.TaskStatus
import dev.ai.elements.harness.sandbox.AlpineSandbox
import dev.ai.elements.harness.sandbox.RootfsImage
import dev.ai.elements.harness.shell.Shell
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Opt-in end-to-end Android AgentHarness evaluation: a real OpenAI-compatible model chains
 * `Planning`, `FileSystem`, and `Shell(AlpineSandbox)` to build, serve with Python, verify,
 * and report a demo website inside the real Android app process.
 *
 * Run with `-e runWebsiteEval true -e liveOpenAiBase http://127.0.0.1:11434/v1 -e liveOpenAiModel qwen3:4b`.
 */
@RunWith(AndroidJUnit4::class)
class SandboxWebsiteEvalTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    private fun status(key: String, value: String) {
        val bundle = android.os.Bundle().apply { putString(key, value.take(3500)) }
        InstrumentationRegistry.getInstrumentation().sendStatus(0, bundle)
    }

    private fun httpGet(url: String, timeoutMs: Int = 3_000): Pair<Int, String> {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = timeoutMs
        conn.readTimeout = timeoutMs
        return try {
            val code = conn.responseCode
            val stream = if (code in 200..399) conn.inputStream else conn.errorStream
            code to (stream?.bufferedReader()?.readText().orEmpty())
        } finally {
            conn.disconnect()
        }
    }

    @Test fun agentBuildsAndServesPythonDemoWebsite() = runBlocking<Unit> {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(
            "Pass -e runWebsiteEval true to run the live end-to-end website harness evaluation.",
            args.getString("runWebsiteEval") == "true",
        )
        val baseUrl = requireNotNull(args.getString("liveOpenAiBase")?.trim()?.takeIf { it.isNotEmpty() }) {
            "Set -e liveOpenAiBase"
        }
        val modelName = requireNotNull(args.getString("liveOpenAiModel")?.trim()?.takeIf { it.isNotEmpty() }) {
            "Set -e liveOpenAiModel"
        }
        val prompt = args.getString("prompt") ?: "帮我创建一个演示网站（包含 index.html、style.css 和用 Python 提供的 HTTP 服务），在沙箱后台用 Python 启动它（端口 18880），验证页面能访问，最后汇报结果。不要停止服务，我还要检查端口。"
        val checkPort = args.getString("checkPort")?.toIntOrNull() ?: 18880
        val abi = android.os.Build.SUPPORTED_ABIS.first()
        assumeTrue(abi == "arm64-v8a" || abi == "x86_64")

        val workspace = File(context.cacheDir, "website-eval-ws").apply { deleteRecursively(); mkdirs() }
        val home = kotlin.io.path.createTempDirectory(context.cacheDir.toPath(), "website-eval-rootfs-").toFile()
        val pinned = requireNotNull(RootfsImage.forDevice())
        val alpineBase = args.getString("alpineImageBase")
        val image = if (alpineBase == null) pinned else pinned.copy(url = "$alpineBase/${pinned.url.substringAfterLast('/')}")
        val sandbox = AlpineSandbox(context, workspace, image = image, home = home)
        val shell = Shell(sandbox, defaultTimeoutSeconds = 120.0)
        val files = FileSystem(workspace)
        val planStore = InMemoryPlanStore()
        val planning = Planning(planStore)
        val includeBrowser = args.getString("includeBrowser") == "true"
        val browser = if (includeBrowser) WebBrowser(context) else null
        val expectTitle = args.getString("expectTitle")?.takeIf { it.isNotBlank() }
        val expectJs = args.getString("expectJs") == "true"
        val requireStop = args.getString("requireStop") == "true"
        val requirePlanDone = args.getString("requirePlanDone") == "true"
        val profile = ProviderProfile(
            id = "website-eval",
            name = "Website Eval",
            kind = ProviderKind.OPENAI,
            baseUrl = baseUrl,
            model = modelName,
            useTools = true,
        )
        val binding = ModelRouter(listOf(ModelCandidate(modelName, supportsTools = true)))
            .model(profile, stillAuthorized = { true }, apiKey = { "" })

        val calls = mutableMapOf<String, Pair<String, String>>()
        val trace = mutableListOf<String>()
        val finalText = StringBuilder()
        var reasoningChars = 0
        var modelSteps = 0
        var totalIn = 0
        var totalOut = 0
        var toolErrors = 0
        var streamErrors = 0
        val startNs = System.nanoTime()

        try {
            val caps = buildList {
                add(files)
                add(shell)
                add(StaticCapability(instructions = WORKSPACE_BRIDGE_INSTRUCTIONS))
                add(planning)
                if (browser != null) add(browser)
            }
            val harness = AgentHarness(
                model = binding,
                capabilities = { caps },
            )
            val backend = harness.backend(ToolApprover { toolCallId ->
                val line = "APPROVE:$toolCallId"
                synchronized(trace) { trace += line }
                status("web_step", line)
                true
            })

            withTimeout(420_000) {
                backend.stream(listOf(Message("u1", Role.USER, listOf(TextPart("p1", prompt))))).collect { event ->
                    when (event) {
                        is ChatEvent.ReasoningDelta -> reasoningChars += event.delta.length
                        is ChatEvent.Usage -> {
                            modelSteps++
                            totalIn += event.inputTokens
                            totalOut += event.outputTokens
                            status("web_usage", "step=$modelSteps in=${event.inputTokens} out=${event.outputTokens}")
                        }
                        is ChatEvent.ToolInputAvailable -> {
                            calls[event.id] = event.name to event.input
                            val line = "CALL:${event.name} ${event.input.replace('\n', ' ').take(300)}"
                            synchronized(trace) { trace += line }
                            status("web_step", line)
                        }
                        is ChatEvent.ToolOutput -> if (!event.preliminary) {
                            val name = calls[event.id]?.first ?: event.id
                            val line = "OUT:$name ${event.output.replace('\n', ' ').take(350)}"
                            synchronized(trace) { trace += line }
                            status("web_step", line)
                        }
                        is ChatEvent.ToolError -> {
                            toolErrors++
                            val name = calls[event.id]?.first ?: event.id
                            val line = "TOOL_ERR:$name ${event.error.replace('\n', ' ').take(350)}"
                            synchronized(trace) { trace += line }
                            status("web_step", line)
                        }
                        is ChatEvent.TextDelta -> finalText.append(event.delta)
                        is ChatEvent.Error -> {
                            streamErrors++
                            val line = "STREAM_ERR:${event.message.replace('\n', ' ').take(350)}"
                            synchronized(trace) { trace += line }
                            status("web_step", line)
                        }
                        else -> Unit
                    }
                }
            }

            val elapsedSec = (System.nanoTime() - startNs) / 1_000_000_000.0
            val createdFiles = workspace.walkTopDown()
                .filter { it.isFile }
                .map { it.relativeTo(workspace).path }
                .sorted()
                .toList()
            val probeBody = runCatching { httpGet("http://127.0.0.1:$checkPort/") }
            val probe = probeBody.fold({ "HTTP ${it.first} len=${it.second.length} snippet=${it.second.replace('\n', ' ').take(160)}" }, { "DOWN: ${it.message}" })
            val planItems = planStore.get()
            val planIncomplete = planItems.filter { it.status != TaskStatus.COMPLETED && it.status != TaskStatus.CANCELLED }
            val stopCalls = calls.values.count { it.first == "stop_command" }
            val startCalls = calls.values.count { it.first == "start_command" }
            val browserCalls = calls.values.count { it.first == "navigate" || it.first == "get_text" || it.first == "snapshot" || it.first == "click" }

            status("web_elapsed_s", "%.1f".format(elapsedSec))
            status("web_model_steps", modelSteps.toString())
            status("web_total_tokens", "in=$totalIn out=$totalOut")
            status("web_reasoning_chars", reasoningChars.toString())
            status("web_tool_calls", calls.size.toString())
            status("web_tool_errors", toolErrors.toString())
            status("web_stream_errors", streamErrors.toString())
            status("web_start_stop_browser", "start=$startCalls stop=$stopCalls browser=$browserCalls")
            status("web_plan_incomplete", planIncomplete.joinToString { "${it.id}:${it.status}" })
            status("web_files", createdFiles.joinToString(", "))
            status("web_probe_$checkPort", probe)
            status("web_final", finalText.toString().replace('\n', ' ').take(800))

            assertTrue("Stream errors occurred ($streamErrors).\nTrace:\n${trace.joinToString("\n")}", streamErrors == 0)
            assertTrue("Expected index.html, CSS, and Python files, got: $createdFiles\nTrace:\n${trace.joinToString("\n")}", createdFiles.any { it.endsWith("index.html") } && createdFiles.any { it.endsWith(".css") } && createdFiles.any { it.endsWith(".py") })
            if (expectJs) assertTrue("Expected JS file, got: $createdFiles", createdFiles.any { it.endsWith(".js") })
            assertTrue("Expected HTTP 200 on port $checkPort, got: $probe\nTrace:\n${trace.joinToString("\n")}", probe.startsWith("HTTP 200"))
            if (expectTitle != null) {
                val html = probeBody.getOrThrow().second
                assertTrue("Expected title '$expectTitle' in response HTML", html.contains(expectTitle))
            }
            if (requireStop) assertTrue("Expected at least one stop_command call for restart (got $stopCalls)", stopCalls >= 1)
            if (requirePlanDone) assertTrue("Expected all plan steps completed, incomplete: $planIncomplete", planItems.isNotEmpty() && planIncomplete.isEmpty())
            if (includeBrowser) assertTrue("Expected WebBrowser tool usage, got $browserCalls calls", browserCalls >= 1)
        } finally {
            browser?.close()
            shell.close()
            var afterClose = "UNKNOWN"
            repeat(15) {
                afterClose = runCatching { httpGet("http://127.0.0.1:$checkPort/", 500) }
                    .fold({ "STILL_UP HTTP ${it.first}" }, { "CLOSED" })
                if (afterClose == "CLOSED") return@repeat
                kotlinx.coroutines.delay(100)
            }
            status("web_after_close", afterClose)
            home.deleteRecursively()
        }
    }
}
