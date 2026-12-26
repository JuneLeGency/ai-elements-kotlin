package dev.ai.elements.harness.shell

import java.io.IOException
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

internal const val DEFAULT_MAX_INPUT_BYTES = 16_384

/** Readers must not be structured children of the waiter. A descendant can keep a pipe open indefinitely. */
internal class RunningCommand(
    private val process: Process,
    capacity: Int,
    private val allowInteractiveInput: Boolean = false,
    private val maxInputBytes: Int = DEFAULT_MAX_INPUT_BYTES,
    private val finished: (RunningCommand) -> Unit,
) {
    private val started = System.nanoTime()
    private val out = ByteTail(capacity)
    private val err = ByteTail(capacity)
    private val readers = CountDownLatch(2)
    private val failed = AtomicBoolean()
    private val interruptedByStop = AtomicBoolean()
    private val reason = AtomicReference(ShellExit.RUNNING)
    private val updateSignal = AtomicReference(CompletableDeferred<Unit>())
    private var stdinClosed = false
    private var totalInputBytes = 0L
    val done = CompletableDeferred<Unit>()
    @Volatile private var ended: Long? = null
    @Volatile private var lastOutputNanos = started
    @Volatile private var drained = false
    @Volatile private var code: Int? = null

    fun start() {
        pump(process.inputStream, out)
        pump(process.errorStream, err)
        if (!allowInteractiveInput) {
            // No interactive stdin in the default contract. A host may have redirected it before start.
            closeStdinQuietly()
        }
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
                // A descendant can hold the read end open even after the parent exits.
                if (allowInteractiveInput) thread(isDaemon = true, name = "shell-stdin-close") { closeStdinQuietly() }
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
                notifyUpdate()
            }
        }
    }

    private fun notifyUpdate() {
        updateSignal.getAndSet(CompletableDeferred()).complete(Unit)
    }

    @Synchronized
    private fun closeStdinQuietly() {
        if (stdinClosed) return
        stdinClosed = true
        bestEffortCleanup { process.outputStream.close() }
    }

    private val writing = AtomicBoolean()

    // Pipe writes are blocking and may ignore interrupts. Bound the caller's wait and never
    // queue more input behind an uncertain write. Cancellation also stops the command.
    suspend fun writeInput(input: String, closeStdin: Boolean): Int {
        check(writing.compareAndSet(false, true)) { "Command input already pending." }
        val result = CompletableDeferred<Int>()
        thread(isDaemon = true, name = "shell-input") {
            val outcome = runCatching { writeBlocking(input, closeStdin) }
            writing.set(false)
            outcome.onSuccess { result.complete(it) }.onFailure { result.completeExceptionally(it) }
        }
        try {
            return withTimeoutOrNull(5_000) { result.await() } ?: run {
                stop(ShellExit.TIMED_OUT)
                error("Input delivery unconfirmed. Stop requested. Do not retry.")
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            stop(ShellExit.STOPPED)
            throw e
        }
    }

    @Synchronized
    private fun writeBlocking(input: String, closeStdin: Boolean): Int {
        check(allowInteractiveInput) { "Interactive stdin is disabled on this Shell." }
        check(reason.get() == ShellExit.RUNNING && ended == null) { "Command is not running." }
        check(!stdinClosed) { "Command stdin is already closed." }
        val bytes = input.encodeToByteArray()
        require(bytes.size <= maxInputBytes) { "Input exceeds limit ($maxInputBytes bytes)." }
        val maxTotal = maxInputBytes.toLong() * 4L
        require(totalInputBytes + bytes.size <= maxTotal) { "Cumulative stdin limit reached ($maxTotal bytes)." }
        if (bytes.isNotEmpty()) {
            try {
                process.outputStream.write(bytes)
                process.outputStream.flush()
            } catch (_: IOException) {
                stdinClosed = true
                throw IllegalStateException("Command closed stdin before accepting input.")
            }
            totalInputBytes += bytes.size
        }
        if (closeStdin) closeStdinQuietly()
        return bytes.size
    }

    fun stdoutTotal(): Long = out.total()
    fun stderrTotal(): Long = err.total()

    /**
     * Wait up to [waitMillis] until the process exits or either stream emits bytes past
     * [stdoutAfter]/[stderrAfter]. Adds a brief coalescing window after the first new bytes so
     * multi-line bursts settle in one response.
     */
    suspend fun awaitActivity(stdoutAfter: Long, stderrAfter: Long, waitMillis: Long) {
        if (waitMillis <= 0L) return
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(waitMillis)
        while (!done.isCompleted && out.total() <= stdoutAfter && err.total() <= stderrAfter) {
            val remainingMs = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime())
            if (remainingMs <= 0L) break
            val waiter = updateSignal.get()
            if (done.isCompleted || out.total() > stdoutAfter || err.total() > stderrAfter) break
            withTimeoutOrNull(remainingMs) { waiter.await() }
        }
        if (!done.isCompleted && (out.total() > stdoutAfter || err.total() > stderrAfter)) {
            val remainingMs = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime())
            if (remainingMs > 0L) {
                withTimeoutOrNull(minOf(150L, remainingMs)) { done.await() }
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
                    if (count > 0) {
                        sink.append(chunk, count)
                        lastOutputNanos = System.nanoTime()
                        notifyUpdate()
                    }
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
            // Kill first. A blocked writer can own the stdin monitor until the process exits.
            thread(isDaemon = true, name = "shell-stop") {
                bestEffortCleanup { with(Shell) { if (process.isAlive) process.destroyTree() } }
            }
        }
    }

    fun snapshot(): ShellResult = snapshotSince(null, null)

    fun snapshotSince(stdoutOffset: Long?, stderrOffset: Long?): ShellResult {
        val refEnd = ended ?: System.nanoTime()
        return ShellResult(
            if (ended == null) ShellExit.RUNNING else reason.get(),
            code,
            TimeUnit.NANOSECONDS.toMillis(refEnd - started),
            if (stdoutOffset == null) out.snapshot() else out.snapshotSince(stdoutOffset),
            if (stderrOffset == null) err.snapshot() else err.snapshotSince(stderrOffset),
            drained,
            TimeUnit.NANOSECONDS.toMillis((refEnd - lastOutputNanos).coerceAtLeast(0L)),
        )
    }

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
