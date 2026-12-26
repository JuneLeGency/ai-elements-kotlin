package dev.ai.elements.harness.shell

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShellTest {
    /** The host's POSIX shell stands in for Android's / the sandbox's in JVM tests. */
    private val host = object : ShellRuntime {
        override val description = "a test shell"
        override val isolated = true
        override fun start(command: String): Process = ProcessBuilder("/bin/sh", "-c", command).start()
    }
    private val shell = Shell(host)

    @Test
    fun cancellingBlockedInputStopsTheProcessWithoutWaitingForStdin() = runBlocking<Unit> {
        val process = ProcessBuilder("/bin/sleep", "20").start()
        val command = RunningCommand(process, 1024, allowInteractiveInput = true, maxInputBytes = 2_000_000) {}
        command.start()
        try {
            val bytes = "x".repeat(2_000_000)
            val result = kotlinx.coroutines.withTimeoutOrNull(500) { command.writeInput(bytes, false) }
            assertEquals(null, result)
            kotlinx.coroutines.withTimeout(5_000) { command.done.await() }
            assertFalse(process.isAlive)
            assertEquals(ShellExit.STOPPED, command.snapshot().reason)
        } finally {
            if (process.isAlive) process.destroyForcibly()
        }
    }

    @Test
    fun runCommand_labelsStreams_andReportsFailures() = runBlocking<Unit> {
        assertEquals("[stdout]\nhi\n", shell.runCommand("echo hi"))
        assertEquals("[stdout]\nout\n\n[stderr]\nerr\n\n[exit code: 3]", shell.runCommand("echo out; echo err >&2; exit 3"))
        assertEquals("(no output)", shell.runCommand("true"))
        assertEquals("[Command timed out after 0.5s]", shell.runCommand("sleep 5", timeoutSeconds = 0.5))
        val partialTimeout = shell.runCommand("echo HANG_START; echo HANG_ERR >&2; sleep 5", timeoutSeconds = 0.5)
        assertTrue(partialTimeout, partialTimeout.contains("HANG_START") && partialTimeout.contains("HANG_ERR") && partialTimeout.endsWith("[Command timed out after 0.5s]"))
        val badTimeout = runCatching { shell.runCommand("true", timeoutSeconds = -1.0) }.exceptionOrNull()
        assertTrue(badTimeout is IllegalArgumentException && badTimeout.message.orEmpty().contains("positive"))
    }

    @Test
    fun terminalOutput_readsAsTheTerminalShowsIt() = runBlocking<Unit> {
        // Colors and a progress bar redrawn with \r: the model gets the final text only.
        val out = shell.runCommand("printf '\\033[32mok\\033[0m\\n 10%%\\r 50%%\\r100%%\\n'")
        assertEquals("[stdout]\nok\n100%", out)
    }

    @Test
    fun longOutput_keepsTheTail() {
        val text = "x".repeat(100) + "END"
        val cut = Shell.truncateTail(text, 60)
        assertTrue(cut.length <= 60)
        assertTrue(cut.startsWith("[... output truncated, showing last "))
        assertTrue(cut.endsWith("END"))
    }

    @Test
    fun backgroundCommands_startCheckStop() = runBlocking<Unit> {
        val started = shell.startCommand("echo ready; sleep 30")
        val id = started.substringAfter("ID: ")
        assertTrue(started.startsWith("Started background command: 'echo ready; sleep 30'"))
        delay(300)
        assertEquals("[stdout]\nready\n\n[status: running]", shell.checkCommand(id))
        val stopped = shell.stopCommand(id)
        assertTrue(stopped, stopped.startsWith("[stdout]\nready\n\n[stopped]"))
        assertEquals("[Error: unknown command ID '$id']", shell.checkCommand(id))
    }

    @Test
    fun tools_approvalFollowsIsolation() = runBlocking<Unit> {
        assertFalse(shell.tools().single { it.name == "run_command" }.requiresApproval)
        val unsandboxed = Shell(AndroidShellRuntime(java.io.File("/tmp")))
        assertTrue(unsandboxed.tools().single { it.name == "run_command" }.requiresApproval)
        assertEquals(listOf("run_command", "start_command", "check_command", "stop_command"), shell.tools().map { it.name })
        assertTrue(shell.instructions.contains("nohup"))
        assertTrue(shell.instructions.contains("start_command"))
        assertTrue(shell.tools().single { it.name == "run_command" }.description.contains("fresh shell"))
        assertTrue(shell.tools().single { it.name == "start_command" }.description.contains("127.0.0.1:<port>"))
        assertTrue(shell.tools().none { it.name == "send_input" })
    }

    @Test
    fun nonInteractiveEnv_containsPromptSuppressingDefaults() {
        val env = Shell.NON_INTERACTIVE_ENV
        assertEquals("dumb", env["TERM"])
        assertEquals("1", env["NO_COLOR"])
        assertEquals("true", env["CI"])
        assertEquals("cat", env["PAGER"])
        assertEquals("cat", env["GIT_PAGER"])
        assertEquals("0", env["GIT_TERMINAL_PROMPT"])
        assertEquals("noninteractive", env["DEBIAN_FRONTEND"])
        assertEquals("1", env["PIP_NO_INPUT"])
        assertEquals("true", env["NPM_CONFIG_YES"])
    }

    @Test
    fun runOrYield_finishesShortInlineAndPromotesSlowWithIncrementalCursor() = runBlocking<Unit> {
        val quick = shell.runOrYieldCommand("echo fast", timeoutSeconds = 5.0, yieldSeconds = 2.0)
        assertEquals("[stdout]\nfast\n", quick)
        assertFalse(quick.contains("promoted to background"))

        val promoted = shell.runOrYieldCommand(
            "echo part1; sleep 0.6; echo part2; echo err2 >&2",
            timeoutSeconds = 10.0,
            yieldSeconds = 0.25,
        )
        assertTrue(promoted, promoted.contains("part1") && promoted.contains("promoted to background"))
        val id = promoted.substringAfter("ID: ").lineSequence().first().trim()
        val firstOut = promoted.substringAfter("stdout=").substringBefore(" ").toLong()
        val firstErr = promoted.substringAfter("stderr=").substringBefore("]").toLong()

        val delta = shell.checkCommand(id, waitSeconds = 5.0, stdoutOffset = firstOut, stderrOffset = firstErr)
        assertTrue(delta, delta.contains("part2"))
        assertFalse("Delta must not repeat part1: $delta", delta.contains("part1"))
        assertTrue(delta, delta.contains("err2"))
        assertTrue(delta, delta.contains("[status: finished]"))
        assertTrue(delta, delta.contains("[next_offset stdout="))

        val empty = shell.checkCommand(id, waitSeconds = 0.0, stdoutOffset = 10_000L, stderrOffset = 10_000L)
        assertTrue(empty, empty.contains("(no new output)"))
        assertTrue(runCatching { shell.checkCommand(id, waitSeconds = 31.0, stdoutOffset = null, stderrOffset = null) }.isFailure)
        assertTrue(runCatching { shell.checkCommand(id, waitSeconds = 0.0, stdoutOffset = -1L, stderrOffset = null) }.isFailure)
    }

    @Test
    fun byteTail_snapshotSinceReportsDroppedBytesWhenRolled() {
        val tail = ByteTail(capacity = 5)
        val payload = "abcdefgh".encodeToByteArray()
        tail.append(payload, payload.size)
        val since0 = tail.snapshotSince(0L)
        assertEquals("defgh", since0.text)
        assertEquals(3L, since0.droppedBytes)
        assertEquals(8L, since0.totalBytes)
        val since5 = tail.snapshotSince(5L)
        assertEquals("fgh", since5.text)
        assertEquals(0L, since5.droppedBytes)
        assertEquals(8L, since5.totalBytes)
    }

    @Test
    fun defaultShell_closesStdinForFastEofAndHidesSendInput() = runBlocking<Unit> {
        val out = shell.runCommand("read line || echo EOF_RECEIVED", timeoutSeconds = 5.0)
        assertTrue(out, out.contains("EOF_RECEIVED"))
        assertTrue(runCatching { shell.sendInput("missing", "y\n") }.isFailure)
    }

    @Test
    fun interactiveShell_sendInputAnswersBenignPromptWithoutEchoingInput() = runBlocking<Unit> {
        val interactive = Shell(
            host,
            ShellLimits(),
            defaultTimeoutSeconds = 10.0,
            maxOutputChars = 50_000,
            approveCommands = true,
            allowInteractiveInput = true,
        )
        val sendTool = interactive.tools().single { it.name == "send_input" }
        assertTrue(sendTool.requiresApproval)
        assertEquals(dev.ai.elements.core.model.ToolCategory.EXECUTE,
            sendTool.categoryFor(kotlinx.serialization.json.buildJsonObject {}))
        assertTrue(interactive.instructions.contains("send_input"))

        // Tool wrapper appends a single newline by default when press_enter is omitted.
        val toolId = interactive.startCommand("printf 'Go? '; read ans; echo \"GO=\$ans\"").substringAfter("ID: ").trim()
        try {
            val prompt0 = interactive.checkCommand(toolId, waitSeconds = 3.0, stdoutOffset = 0L, stderrOffset = 0L)
            assertTrue(prompt0, prompt0.contains("Go?"))
            val out0 = sendTool.execute(
                kotlinx.serialization.json.buildJsonObject {
                    put("command_id", kotlinx.serialization.json.JsonPrimitive(toolId))
                    put("input", kotlinx.serialization.json.JsonPrimitive("y"))
                },
            )
            assertTrue(out0, out0.contains("GO=y") && out0.contains("[sent 2 bytes]"))
        } finally {
            interactive.stopCommand(toolId)
        }

        val id = interactive.startCommand(
            "printf 'Proceed? [y/n] '; read ans; echo \"ANSWER=\$ans\"",
        ).substringAfter("ID: ").trim()
        try {
            val prompt = interactive.checkCommand(id, waitSeconds = 3.0, stdoutOffset = 0L, stderrOffset = 0L)
            assertTrue(prompt, prompt.contains("Proceed? [y/n]"))
            assertTrue(prompt, prompt.contains("[status: running]"))

            val reply = interactive.sendInput(id, "SECRET_TOKEN_NO_ECHO\n", closeStdin = true, waitSeconds = 3.0)
            assertTrue(reply, reply.contains("ANSWER=SECRET_TOKEN_NO_ECHO"))
            assertTrue(reply, reply.contains("stdin closed"))
            assertTrue(reply, reply.contains("[status: finished]"))
            assertFalse("Command exited; subsequent input must fail cleanly", interactive.sendInput(id, "x\n").contains("[sent"))
        } finally {
            interactive.close()
        }
    }

    @Test
    fun jvmDestroyTree_sendsSigtermBeforeSigkill() = runBlocking<Unit> {
        val id = shell.startCommand(
            "trap 'echo TERM_CAUGHT; exit 0' TERM; echo READY; sleep 30 & wait \$!",
        ).substringAfter("ID: ").trim()
        val ready = shell.checkCommand(id, waitSeconds = 3.0, stdoutOffset = 0L, stderrOffset = 0L)
        assertTrue(ready, ready.contains("READY"))
        val stopped = shell.stopCommand(id)
        assertTrue(stopped, stopped.contains("TERM_CAUGHT"))
        assertFalse(stopped, stopped.contains("unconfirmed"))
    }
}
