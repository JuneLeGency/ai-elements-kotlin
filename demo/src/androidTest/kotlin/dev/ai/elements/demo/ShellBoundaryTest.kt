package dev.ai.elements.demo

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.ai.elements.harness.sandbox.AlpineSandbox
import dev.ai.elements.harness.shell.AndroidShellRuntime
import dev.ai.elements.harness.shell.Shell
import dev.ai.elements.harness.shell.ShellExit
import dev.ai.elements.harness.shell.ShellLimits
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ShellBoundaryTest {
    private fun pidIsLive(pid: Int): Boolean {
        val stat = runCatching { File("/proc/$pid/stat").readText() }.getOrNull() ?: return false
        val close = stat.lastIndexOf(')')
        if (close < 0 || close + 2 >= stat.length) return false
        val state = stat.substring(close + 1).trimStart().firstOrNull() ?: return false
        return state != 'Z' && state != 'X'
    }

    @Test fun stopsNestedGrandchildIgnoringSigtermAndKeepsShellUsable() = runBlocking<Unit> {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val workspace = app.cacheDir.resolve("shell-tree-test").apply { deleteRecursively(); mkdirs() }
        val shell = Shell(AndroidShellRuntime(workspace), defaultTimeoutSeconds = 30.0)
        try {
            // Compound subshell spawns a grandchild that ignores SIGTERM and holds stdout open.
            val cmd = """/system/bin/sh -c 'trap "" TERM; echo "READY:$$"; sleep 30' & wait"""
            val id = shell.startCommand(cmd).substringAfter("ID: ").trim()
            var grandchildPid: Int? = null
            repeat(30) {
                if (grandchildPid == null) {
                    val output = shell.checkCommand(id)
                    grandchildPid = Regex("""READY:(\d+)""").find(output)?.groupValues?.get(1)?.toIntOrNull()
                    if (grandchildPid == null) delay(100)
                }
            }
            val pid = requireNotNull(grandchildPid) { "Grandchild did not report READY: ${shell.checkCommand(id)}" }
            assertTrue("Expected grandchild $pid to be running before stop", pidIsLive(pid))

            val stopped = shell.stopCommand(id)
            assertFalse("Unexpected unconfirmed stop: $stopped", stopped.contains("unconfirmed", ignoreCase = true))
            var alive = pidIsLive(pid)
            repeat(10) {
                if (alive) {
                    delay(50)
                    alive = pidIsLive(pid)
                }
            }
            assertFalse("Grandchild $pid survived stopCommand", alive)
            assertEquals("ok", shell.capture("printf ok").requireCompleteOutput())

            // Timeout on a nested grandchild must also kill the subtree and keep Shell usable.
            val timedOut = shell.capture("""/system/bin/sh -c 'trap "" TERM; sleep 30' & wait""", timeoutSeconds = 0.6)
            assertEquals("reason=${timedOut.reason}, code=${timedOut.exitCode}, eof=${timedOut.streamsDrained}", ShellExit.TIMED_OUT, timedOut.reason)
            assertEquals("after-timeout", shell.capture("printf after-timeout").requireCompleteOutput())
        } finally {
            shell.close()
        }
    }
    @Test fun realToyboxPipesAndApprovalDefaults() = runBlocking<Unit> {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val workspace = app.cacheDir.resolve("shell-test")
        val shell = Shell(AndroidShellRuntime(workspace), ShellLimits(bytesPerStream = 65536))
        val alpine = Shell(AlpineSandbox(app, workspace))
        try {
            for (runtime in listOf(shell, alpine)) {
                assertTrue(runtime.tools().filter { it.name in setOf("run_command", "start_command") }.all { it.requiresApproval })
            }
            val cmd = "head -c 33554432 /dev/zero & head -c 33554432 /dev/zero >&2; wait"
            val id = shell.startCommand(cmd).substringAfter("ID: ")
            for (result in listOf(shell.capture(cmd), requireNotNull(shell.awaitCommand(id)))) {
                assertEquals(ShellExit.EXITED, result.reason)
                assertEquals(0, result.exitCode)
                for (stream in listOf(result.stdout, result.stderr)) {
                    assertEquals(65536, stream.highWaterBytes)
                    assertEquals(33488896L, stream.droppedBytes)
                }
            }
            val timeout = shell.capture("exec sleep 15", timeoutSeconds = 0.5)
            assertEquals("code=${timeout.exitCode}, eof=${timeout.streamsDrained}, ms=${timeout.elapsedMillis}", ShellExit.TIMED_OUT, timeout.reason)
            assertNotNull(timeout.exitCode)
            assertTrue(runCatching { timeout.requireCompleteOutput() }.isFailure)
            assertEquals("ok", shell.capture("printf ok").requireCompleteOutput())
        } finally {
            shell.close()
            alpine.close()
        }
    }
}
