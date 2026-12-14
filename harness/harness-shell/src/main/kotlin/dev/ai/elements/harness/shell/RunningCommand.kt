package dev.ai.elements.harness.shell

import java.io.IOException
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlinx.coroutines.CompletableDeferred

/** Readers must not be structured children of the waiter. A descendant can keep a pipe open indefinitely. */
internal class RunningCommand(
    private val process: Process,
    capacity: Int,
    private val finished: (RunningCommand) -> Unit,
) {
    private val started = System.nanoTime()
    private val out = ByteTail(capacity)
    private val err = ByteTail(capacity)
    private val readers = CountDownLatch(2)
    private val failed = AtomicBoolean()
    private val interruptedByStop = AtomicBoolean()
    private val reason = AtomicReference(ShellExit.RUNNING)
    val done = CompletableDeferred<Unit>()
    @Volatile private var ended: Long? = null
    @Volatile private var drained = false
    @Volatile private var code: Int? = null

    fun start() {
        pump(process.inputStream, out)
        pump(process.errorStream, err)
        // No interactive stdin in this contract. A host may have redirected it before start.
        process.outputStream.close()
        thread(isDaemon = true, name = "shell-wait") {
            var readersDone = false
            try {
                while (!process.waitFor(100, TimeUnit.MILLISECONDS)) {
                    if (reason.get() != ShellExit.RUNNING) {
                        process.waitFor(2, TimeUnit.SECONDS)
                        break
                    }
                }
                code = runCatching { process.exitValue() }.getOrNull()
                readersDone = readers.await(1, TimeUnit.SECONDS)
                drained = readersDone && !failed.get() && !interruptedByStop.get()
            } catch (_: Exception) {
                stop(ShellExit.UNCONFIRMED)
            } finally {
                if (code == null || !readersDone || failed.get()) {
                    reason.set(ShellExit.UNCONFIRMED)
                    // Process pipe close can itself block on a reader's monitor.
                    thread(isDaemon = true, name = "shell-close") {
                        bestEffortCleanup { process.inputStream.close() }
                        bestEffortCleanup { process.errorStream.close() }
                    }
                }
                ended = System.nanoTime()
                reason.compareAndSet(ShellExit.RUNNING, ShellExit.EXITED)
                finished(this)
                done.complete(Unit)
            }
        }
    }

    private fun pump(stream: InputStream, sink: ByteTail) = thread(isDaemon = true, name = "shell-drain") {
        try {
            stream.use {
                val chunk = ByteArray(8192)
                while (true) {
                    val count = try {
                        it.read(chunk)
                    } catch (error: IOException) {
                        // Destroy closes the pipe. Android can interrupt a blocked read and
                        // the JDK can close it between reads. Neither constitutes EOF.
                        val cause = reason.get()
                        if (cause != ShellExit.STOPPED && cause != ShellExit.TIMED_OUT) throw error
                        interruptedByStop.set(true)
                        break
                    }
                    if (count < 0) break
                    sink.append(chunk, count)
                }
            }
        } catch (_: Exception) {
            // Unexpected read errors and close failures still quarantine the instance.
            failed.set(true)
            stop(ShellExit.UNCONFIRMED)
        } finally {
            readers.countDown()
        }
    }

    fun stop(cause: ShellExit) {
        if (reason.compareAndSet(ShellExit.RUNNING, cause)) {
            thread(isDaemon = true, name = "shell-stop") {
                bestEffortCleanup { with(Shell) { if (process.isAlive) process.destroyTree() } }
            }
        }
    }

    fun snapshot() = ShellResult(
        if (ended == null) ShellExit.RUNNING else reason.get(), code,
        TimeUnit.NANOSECONDS.toMillis((ended ?: System.nanoTime()) - started),
        out.snapshot(), err.snapshot(), drained,
    )

    val unconfirmed get() = reason.get() == ShellExit.UNCONFIRMED
}

/** A cleanup request is never proof of cleanup. Only the process waiter and pipe readers attest it. */
internal inline fun bestEffortCleanup(action: () -> Unit) {
    try {
        action()
    } catch (_: Exception) {
        // The instance is quarantined if exit or drainage cannot be confirmed.
    }
}
