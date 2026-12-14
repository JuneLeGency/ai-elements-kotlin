package dev.ai.elements.harness.shell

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
            try {
                while (!process.waitFor(100, TimeUnit.MILLISECONDS)) {
                    if (reason.get() != ShellExit.RUNNING) {
                        process.waitFor(2, TimeUnit.SECONDS)
                        break
                    }
                }
                code = runCatching { process.exitValue() }.getOrNull()
                drained = readers.await(1, TimeUnit.SECONDS) && !failed.get()
            } catch (_: Exception) {
                stop(ShellExit.UNCONFIRMED)
            } finally {
                if (code == null || !drained) {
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
                    val count = it.read(chunk)
                    if (count < 0) break
                    sink.append(chunk, count)
                }
            }
        } catch (_: Exception) {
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
