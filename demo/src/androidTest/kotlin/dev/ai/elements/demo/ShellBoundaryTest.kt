package dev.ai.elements.demo

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.ai.elements.harness.sandbox.AlpineSandbox
import dev.ai.elements.harness.shell.AndroidShellRuntime
import dev.ai.elements.harness.shell.Shell
import dev.ai.elements.harness.shell.ShellExit
import dev.ai.elements.harness.shell.ShellLimits
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ShellBoundaryTest {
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
