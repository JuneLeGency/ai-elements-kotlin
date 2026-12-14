package dev.ai.elements.harness.shell

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test

class ShellBoundsTest {
    private val host = object : ShellRuntime {
        override val description = "local synthetic test"
        override val isolated = false
        override fun start(command: String) = ProcessBuilder("/bin/sh", "-c", command).start()
    }
    private val limit = 64 * 1024
    private val shell = Shell(host, ShellLimits(bytesPerStream = limit, maxProcesses = 2, retainedBackground = 1))

    @Test fun aByteAtATimeDropsThePartialLeadingCharacter() = runBlocking<Unit> {
        val text = "a中🙂尾"
        val runtime = object : ShellRuntime by host {
            override fun start(command: String) = object : Process() {
                override fun getOutputStream() = ByteArrayOutputStream()
                override fun getInputStream() = object : ByteArrayInputStream(text.encodeToByteArray()) {
                    override fun read(buffer: ByteArray, off: Int, len: Int) = super.read(buffer, off, minOf(len, 1))
                }
                override fun getErrorStream() = ByteArrayInputStream("错误".encodeToByteArray())
                override fun waitFor() = 0
                override fun exitValue() = 0
                override fun destroy() {}
            }
        }
        val result = Shell(runtime, ShellLimits(bytesPerStream = 8)).capture("fixture")
        assertEquals("🙂尾", result.stdout.text)
        assertEquals("错误", result.stderr.text)
        assertEquals(7, result.stdout.retainedBytes)
        assertEquals(4L, result.stdout.droppedBytes)
        assertEquals(8, result.stdout.highWaterBytes)
        assertThrows(IllegalStateException::class.java) { result.requireCompleteOutput() }
    }

    @Test fun realForegroundAndBackgroundDrain32MiBPerStream() = runBlocking<Unit> {
        val command = "(head -c 33554432 /dev/zero | tr '\\000' x) & head -c 33554432 /dev/zero | tr '\\000' y >&2; wait"
        fun verify(result: ShellResult) {
            assertEquals(ShellExit.EXITED, result.reason)
            assertEquals(0, result.exitCode)
            for (stream in listOf(result.stdout, result.stderr)) {
                assertEquals(limit, stream.retainedBytes)
                assertEquals(limit, stream.highWaterBytes)
                assertEquals(33554432L - limit, stream.droppedBytes)
                assertTrue(stream.truncated)
            }
            assertTrue(result.stdout.text.all { it == 'x' } && result.stderr.text.all { it == 'y' })
            assertThrows(IllegalStateException::class.java) { result.requireCompleteOutput() }
        }
        withTimeout(30_000) {
            verify(shell.capture(command))
            val id = shell.startCommand(command).substringAfter("ID: ")
            verify(requireNotNull(shell.awaitCommand(id)))
            assertTrue(shell.stopCommand(id).contains("[stopped]"))
        }
        assertEquals("3.1400\n", shell.capture("printf '3.1400\\n'").requireCompleteOutput())
        assertThrows(IllegalStateException::class.java) { runBlocking { shell.capture("exit 7").requireCompleteOutput() } }
    }

    @Test fun foregroundCancellationAndCloseDuringLaunchReapTheOriginalProcess() = runBlocking<Unit> {
        val launched = CompletableDeferred<Process>()
        val release = CountDownLatch(1)
        val runtime = object : ShellRuntime by host {
            override fun start(command: String): Process {
                val process = host.start("exec sleep 20")
                launched.complete(process)
                check(release.await(5, TimeUnit.SECONDS))
                return process
            }
        }
        val instance = Shell(runtime)
        val launch = async(Dispatchers.IO) { runCatching { instance.startCommand("fixture") } }
        val process = withTimeout(5000) { launched.await() }
        instance.close()
        instance.close()
        release.countDown()
        assertTrue(launch.await().isFailure)
        assertTrue(process.waitFor(3, TimeUnit.SECONDS))
        val running = CompletableDeferred<Process>()
        val cancelShell = Shell(object : ShellRuntime by host {
            override fun start(command: String) = host.start("exec sleep 20").also { running.complete(it) }
        })
        val work = async(Dispatchers.Default) { cancelShell.capture("unused") }
        val child = withTimeout(5000) { running.await() }
        withTimeout(3000) { work.cancelAndJoin() }
        assertTrue(child.waitFor(2, TimeUnit.SECONDS))
    }

    @Test fun capacityIncludesStartingJobsAndFinishedRecordsAreEvicted() = runBlocking<Unit> {
        val a = shell.startCommand("exec sleep 10").substringAfter("ID: ")
        val b = shell.startCommand("exec sleep 10").substringAfter("ID: ")
        try {
            assertTrue(runCatching { shell.startCommand("true") }.isFailure)
            shell.stopCommand(a)
            val c = shell.startCommand("echo old").substringAfter("ID: ")
            assertEquals("old\n", shell.awaitCommand(c)!!.requireCompleteOutput())
            val d = shell.startCommand("echo new").substringAfter("ID: ")
            assertEquals("new\n", shell.awaitCommand(d)!!.requireCompleteOutput())
            assertNull(shell.inspectCommand(c))
            assertTrue(shell.checkCommand(b).contains("running"))
        } finally {
            shell.close()
        }
        assertNull(shell.inspectCommand(b))
    }

    @Test fun invalidBytesAndTimeoutCannotBecomeData() = runBlocking<Unit> {
        val bad = shell.capture("printf '\\377'")
        assertFalse(bad.stdout.validUtf8)
        assertThrows(IllegalStateException::class.java) { bad.requireCompleteOutput() }
        val late = shell.capture("exec sleep 10", 0.1)
        assertEquals(ShellExit.TIMED_OUT, late.reason)
        assertNotNull(late.exitCode)
        assertThrows(IllegalStateException::class.java) { late.requireCompleteOutput() }
        assertTrue(Shell.truncateTail("hello", 3).length <= 3)
        assertFalse(Shell.truncateTail("🙂".repeat(100), 60).any { it == '\ufffd' })
    }

    @Test fun inheritedPipeKeepsCaptureIncompleteAndQuarantinesTheInstance() = runBlocking<Unit> {
        val close = CountDownLatch(1)
        val runtime = object : ShellRuntime by host {
            override fun start(command: String) = object : Process() {
                override fun getOutputStream() = ByteArrayOutputStream()
                private val pipe = object : InputStream() {
                    override fun read(): Int { close.await(); return -1 }
                    override fun close() = close.countDown()
                }
                override fun getInputStream() = pipe
                override fun getErrorStream() = ByteArrayInputStream(byteArrayOf())
                override fun waitFor() = 0
                override fun exitValue() = 0
                override fun destroy() = Unit
            }
        }
        val instance = Shell(runtime)
        try {
            val id = instance.startCommand("fixture").substringAfter("ID: ")
            val end = withTimeout(3500) { requireNotNull(instance.awaitCommand(id)) }
            assertTrue(instance.checkCommand(id).contains("[status: unconfirmed]"))
            assertEquals(0, end.exitCode)
            assertFalse(end.streamsDrained)
            assertEquals(ShellExit.UNCONFIRMED, end.reason)
            assertTrue(close.await(1, TimeUnit.SECONDS))
            assertThrows(IllegalStateException::class.java) { end.requireCompleteOutput() }
            assertTrue(runCatching { instance.capture("again") }.isFailure)
        } finally { close.countDown() }
    }

    @Test fun cancelledLaunchKeepsItsSlotUntilTheProcessIsReaped() = runBlocking<Unit> {
        val launched = CompletableDeferred<Process>()
        val release = CountDownLatch(1)
        val runtime = object : ShellRuntime by host {
            override fun start(command: String) = host.start(command).also {
                launched.complete(it)
                check(release.await(5, TimeUnit.SECONDS))
            }
        }
        val instance = Shell(runtime, ShellLimits(maxProcesses = 1))
        val job = async(Dispatchers.IO) { instance.startCommand("exec sleep 10") }
        val child = withTimeout(5000) { launched.await() }
        job.cancel()
        try {
            assertTrue(runCatching { instance.capture("true") }.isFailure)
        } finally { release.countDown() }
        withTimeout(5000) { job.join() }
        assertFalse(child.isAlive)
        assertEquals("fresh", instance.capture("printf fresh").requireCompleteOutput())
        instance.close()
    }

    @Test fun stopReleasesPipesHeldByAnActualChildBeforeReusingTheSlot() = runBlocking<Unit> {
        val limited = Shell(host, ShellLimits(bytesPerStream = 128, maxProcesses = 1))
        try {
            // Keep the parent waiting even on shells that normally exec the final command.
            val id = limited.startCommand("sleep 20 & echo ready; wait").substringAfter("ID: ")
            withTimeout(5000) {
                while (limited.inspectCommand(id)?.stdout?.text != "ready\n") yield()
            }
            val stopped = withTimeout(5000) { limited.stopCommand(id) }
            assertTrue(stopped, "[stopped]" in stopped)
            assertFalse(stopped, "unconfirmed" in stopped)
            assertEquals("new", limited.capture("printf new").requireCompleteOutput())
        } finally {
            limited.close()
        }
    }

    @Test fun pipeClosedByTimeoutEndsTheReaderWithoutClaimingEof() = runBlocking<Unit> {
        verifyInterruptedRead(InterruptedIOException())
        verifyInterruptedRead(IOException("Stream closed"))
    }

    private suspend fun verifyInterruptedRead(failure: IOException) {
        val stopped = CountDownLatch(1)
        val runtime = object : ShellRuntime by host {
            override fun start(command: String) = object : Process() {
                override fun getOutputStream() = ByteArrayOutputStream()
                override fun getInputStream() = object : InputStream() {
                    override fun read(): Int {
                        stopped.await()
                        throw failure
                    }
                }
                override fun getErrorStream() = ByteArrayInputStream(byteArrayOf())
                override fun waitFor(): Int { stopped.await(); return 143 }
                override fun exitValue(): Int {
                    if (stopped.count > 0) throw IllegalThreadStateException()
                    return 143
                }
                override fun destroy() = stopped.countDown()
            }
        }
        val instance = Shell(runtime)
        try {
            val result = withTimeout(4000) { instance.capture("fixture", 0.1) }
            assertEquals(ShellExit.TIMED_OUT, result.reason)
            assertEquals(143, result.exitCode)
            assertFalse(result.streamsDrained)
            assertThrows(IllegalStateException::class.java) { result.requireCompleteOutput() }
        } finally {
            instance.close()
            stopped.countDown()
        }
    }
}
