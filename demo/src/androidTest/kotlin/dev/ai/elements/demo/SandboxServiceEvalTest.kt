package dev.ai.elements.demo

import android.content.Context
import android.os.Bundle
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.ai.elements.harness.sandbox.AlpineSandbox
import dev.ai.elements.harness.sandbox.RootfsImage
import dev.ai.elements.harness.shell.Shell
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Opt-in Alpine PRoot service lifecycle eval (downloads `python3` and `nodejs` via `apk`).
 * Run explicitly with `-e runSandboxServiceEval true` (and optional `-e alpineImageBase ...`).
 */
@RunWith(AndroidJUnit4::class)
class SandboxServiceEvalTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    private fun status(key: String, value: String) {
        val b = Bundle().apply { putString("eval_$key", value) }
        InstrumentationRegistry.getInstrumentation().sendStatus(0, b)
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

    @Test fun evaluateSandboxServiceLifecycle() = runBlocking<Unit> {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(
            "Pass -e runSandboxServiceEval true to run the Alpine python3/nodejs service eval.",
            args.getString("runSandboxServiceEval") == "true",
        )
        val abi = android.os.Build.SUPPORTED_ABIS.first()
        assumeTrue(abi == "arm64-v8a" || abi == "x86_64")

        val workspace = File(context.cacheDir, "sandbox-service-eval-ws").apply { deleteRecursively(); mkdirs() }
        val home = kotlin.io.path.createTempDirectory(context.cacheDir.toPath(), "sandbox-service-eval-rootfs-").toFile()
        val pinned = requireNotNull(RootfsImage.forDevice())
        val base = InstrumentationRegistry.getArguments().getString("alpineImageBase")
        val image = if (base == null) pinned else pinned.copy(url = "$base/${pinned.url.substringAfterLast('/')}")
        val sandbox = AlpineSandbox(context, workspace, image = image, home = home)
        val shell = Shell(sandbox, defaultTimeoutSeconds = 90.0)
        val report = mutableListOf<String>()

        fun record(name: String, detail: String) {
            val clean = detail.replace('\n', ' ').take(500)
            report += "$name: $clean"
            status(name, clean)
        }

        try {
            // 1. Install python3 + verify multi-process tree stop & same-port restart
            val apkPy = shell.runCommand("apk add --no-cache python3", timeoutSeconds = 90.0)
            record("E1_apk_python3", apkPy.takeLast(200))
            assertFalse("apk add python3 failed: $apkPy", apkPy.contains("[exit code:") || apkPy.contains("unconfirmed", ignoreCase = true))

            // Use unique high port to avoid conflict if an earlier orphan survived in same process
            val pyPort = 18811
            File(workspace, "app.py").writeText(
                """
                from http.server import BaseHTTPRequestHandler, HTTPServer
                class H(BaseHTTPRequestHandler):
                    def do_GET(self):
                        self.send_response(200)
                        self.end_headers()
                        self.wfile.write(b'ok-py')
                    def log_message(self, *args):
                        pass
                print("PYTHON_READY", flush=True)
                HTTPServer(("127.0.0.1", $pyPort), H).serve_forever()
                """.trimIndent() + "\n",
            )
            // Compound command guarantees /bin/sh does NOT exec python3 (real grandchild!).
            val pyId = shell.startCommand("cd /workspace && python3 app.py").substringAfter("ID: ").trim()
            delay(1_200)
            val pyGet = httpGet("http://127.0.0.1:$pyPort/").let { "HTTP ${it.first}: ${it.second}" }
            val pyStop = shell.stopCommand(pyId)
            val pyAfter = shell.runCommand("echo alive")
            val pyOrphan = runCatching { httpGet("http://127.0.0.1:$pyPort/", 1_000) }.fold({ "STILL_UP HTTP ${it.first}" }, { "CLOSED" })
            record("E2_py_get", pyGet)
            record("E2_py_stop", pyStop)
            record("E2_py_after", pyAfter)
            record("E2_py_orphan", pyOrphan)
            assertEquals("HTTP 200: ok-py", pyGet)
            assertFalse("E2 stop unconfirmed: $pyStop", pyStop.contains("unconfirmed", ignoreCase = true))
            assertTrue("E2 follow-up failed: $pyAfter", pyAfter.contains("alive"))
            assertEquals("CLOSED", pyOrphan)

            // Restart same port (proves stop freed the port AND shell is still healthy)
            val pyId2 = shell.startCommand("cd /workspace && python3 app.py").substringAfter("ID: ").trim()
            delay(1_000)
            val pyRestartGet = httpGet("http://127.0.0.1:$pyPort/").let { "HTTP ${it.first}: ${it.second}" }
            val pyRestartStop = shell.stopCommand(pyId2)
            val pyRestartOrphan = runCatching { httpGet("http://127.0.0.1:$pyPort/", 1_000) }.fold({ "STILL_UP HTTP ${it.first}" }, { "CLOSED" })
            record("E2_py_restart_get", pyRestartGet)
            record("E2_py_restart_stop", pyRestartStop)
            record("E2_py_restart_orphan", pyRestartOrphan)
            assertEquals("HTTP 200: ok-py", pyRestartGet)
            assertFalse("E2 restart stop unconfirmed: $pyRestartStop", pyRestartStop.contains("unconfirmed", ignoreCase = true))
            assertEquals("CLOSED", pyRestartOrphan)

            // 2. Test Node.js HTTP server inside PRoot
            val apkNode = shell.runCommand("apk add --no-cache nodejs", timeoutSeconds = 90.0)
            record("E3_apk_node", apkNode.takeLast(200))
            assertFalse("apk add nodejs failed: $apkNode", apkNode.contains("[exit code:") || apkNode.contains("unconfirmed", ignoreCase = true))
            val nodePort = 18812
            File(workspace, "app.js").writeText(
                """
                const http = require('http');
                http.createServer((req, res) => { res.writeHead(200); res.end('ok-node'); })
                  .listen($nodePort, '127.0.0.1', () => console.log('NODE_READY'));
                """.trimIndent() + "\n",
            )
            val nodeId = shell.startCommand("cd /workspace && node app.js").substringAfter("ID: ").trim()
            delay(1_500)
            val nodeCheck = shell.checkCommand(nodeId)
            val nodeGet = httpGet("http://127.0.0.1:$nodePort/").let { "HTTP ${it.first}: ${it.second}" }
            val nodeStop = shell.stopCommand(nodeId)
            val nodeAfter = shell.runCommand("echo alive-node")
            val nodeOrphan = runCatching { httpGet("http://127.0.0.1:$nodePort/", 1_000) }.fold({ "STILL_UP HTTP ${it.first}" }, { "CLOSED" })
            record("E3_node_check", nodeCheck)
            record("E3_node_get", nodeGet)
            record("E3_node_stop", nodeStop)
            record("E3_node_after", nodeAfter)
            record("E3_node_orphan", nodeOrphan)
            assertTrue("E3 node not running: $nodeCheck", nodeCheck.contains("[status: running]"))
            assertEquals("HTTP 200: ok-node", nodeGet)
            assertFalse("E3 stop unconfirmed: $nodeStop", nodeStop.contains("unconfirmed", ignoreCase = true))
            assertTrue("E3 follow-up failed: $nodeAfter", nodeAfter.contains("alive-node"))
            assertEquals("CLOSED", nodeOrphan)

            // 3. Test Python process that IGNORES SIGTERM (proves SIGKILL fallback kills full subtree!)
            val pyShell3 = Shell(sandbox, defaultTimeoutSeconds = 30.0)
            try {
                val ignPort = 18813
                File(workspace, "ignore_term.py").writeText(
                    """
                    import signal
                    from http.server import BaseHTTPRequestHandler, HTTPServer
                    signal.signal(signal.SIGTERM, signal.SIG_IGN)
                    class H(BaseHTTPRequestHandler):
                        def do_GET(self):
                            self.send_response(200); self.end_headers(); self.wfile.write(b'stubborn')
                        def log_message(self, *args): pass
                    print("STUBBORN_READY", flush=True)
                    HTTPServer(("127.0.0.1", $ignPort), H).serve_forever()
                    """.trimIndent() + "\n",
                )
                val ignId = pyShell3.startCommand("cd /workspace && python3 ignore_term.py").substringAfter("ID: ").trim()
                delay(1_200)
                val ignGet = httpGet("http://127.0.0.1:$ignPort/").let { "HTTP ${it.first}: ${it.second}" }
                val ignStop = pyShell3.stopCommand(ignId)
                val ignAfter = pyShell3.runCommand("echo alive-stubborn")
                val ignOrphan = runCatching { httpGet("http://127.0.0.1:$ignPort/", 1_000) }.fold({ "STILL_UP HTTP ${it.first}" }, { "CLOSED" })
                record("E4_stubborn_get", ignGet)
                record("E4_stubborn_stop", ignStop)
                record("E4_stubborn_after", ignAfter)
                record("E4_stubborn_orphan", ignOrphan)
                assertEquals("HTTP 200: stubborn", ignGet)
                assertFalse("E4 stop unconfirmed: $ignStop", ignStop.contains("unconfirmed", ignoreCase = true))
                assertTrue("E4 follow-up failed: $ignAfter", ignAfter.contains("alive-stubborn"))
                assertEquals("CLOSED", ignOrphan)
            } finally {
                pyShell3.close()
            }

            // 4. Test timeout on a grandchild server run via run_command (should kill subtree AND leave Shell usable)
            val pyShell4 = Shell(sandbox, defaultTimeoutSeconds = 30.0)
            try {
                val tPort = 18814
                File(workspace, "timeout_srv.py").writeText(
                    """
                    from http.server import BaseHTTPRequestHandler, HTTPServer
                    class H(BaseHTTPRequestHandler):
                        def do_GET(self):
                            self.send_response(200); self.end_headers(); self.wfile.write(b'timeout-srv')
                        def log_message(self, *args): pass
                    HTTPServer(("127.0.0.1", $tPort), H).serve_forever()
                    """.trimIndent() + "\n",
                )
                val timeoutRun = pyShell4.runCommand("cd /workspace && python3 timeout_srv.py", timeoutSeconds = 1.5)
                val timeoutAfter = pyShell4.runCommand("echo alive-after-timeout")
                val timeoutOrphan = runCatching { httpGet("http://127.0.0.1:$tPort/", 1_000) }.fold({ "STILL_UP HTTP ${it.first}" }, { "CLOSED" })
                record("E5_timeout_run", timeoutRun)
                record("E5_timeout_after", timeoutAfter)
                record("E5_timeout_orphan", timeoutOrphan)
                assertEquals("[Command timed out after 1.5s]", timeoutRun)
                assertTrue("E5 follow-up failed: $timeoutAfter", timeoutAfter.contains("alive-after-timeout"))
                assertEquals("CLOSED", timeoutOrphan)
            } finally {
                pyShell4.close()
            }
        } finally {
            shell.close()
            home.deleteRecursively()
        }
        status("SUMMARY", report.joinToString(" || "))
    }
}
