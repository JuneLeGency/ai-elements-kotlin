package dev.ai.elements.harness.shell

import java.nio.charset.CharacterCodingException

/** Per Shell, across foreground, background and starting commands. Completed records are separate. */
class ShellLimits(
    val bytesPerStream: Int = 200_000,
    val maxProcesses: Int = 4,
    val retainedBackground: Int = 8,
) {
    init {
        require(bytesPerStream > 0 && maxProcesses > 0 && retainedBackground > 0)
    }
}

/** RUNNING includes draining. UNCONFIRMED means wait or pipe cleanup could not be verified. */
enum class ShellExit { RUNNING, EXITED, STOPPED, TIMED_OUT, UNCONFIRMED }

/** Raw UTF-8 tail before terminal rendering. Counts cover bytes actually read, including any partial prefix. */
class ShellOutput internal constructor(
    val text: String,
    val retainedBytes: Int,
    val droppedBytes: Long,
    val highWaterBytes: Int,
    val validUtf8: Boolean,
    /** Cumulative bytes written to this stream since process start (use as the next cursor offset). */
    val totalBytes: Long = droppedBytes + retainedBytes,
) {
    val truncated: Boolean get() = droppedBytes != 0L
}

/** Describes the direct process only. A portable Process never attests to descendant cleanup. */
class ShellResult internal constructor(
    val reason: ShellExit,
    val exitCode: Int?,
    val elapsedMillis: Long,
    val stdout: ShellOutput,
    val stderr: ShellOutput,
    val streamsDrained: Boolean,
    /** Milliseconds since the last stdout/stderr byte was received (or since start if no output yet). */
    val idleMillis: Long = 0L,
) {
    /** Raw stdout for computations. Reject any lossy capture, even on stderr. */
    fun requireCompleteOutput(): String {
        check(reason == ShellExit.EXITED && exitCode == 0 && streamsDrained &&
            !stdout.truncated && !stderr.truncated && stdout.validUtf8 && stderr.validUtf8) {
            "Shell did not return a complete successful result"
        }
        return stdout.text
    }
}

/** Drain bytes regardless of capacity. Only decode bounded snapshots, never a chunk in isolation. */
internal class ByteTail(capacity: Int) {
    private val ring = ByteArray(capacity)
    private var next = 0
    private var total = 0L

    @Synchronized
    fun total(): Long = total

    @Synchronized
    fun append(bytes: ByteArray, length: Int) {
        val n = minOf(length, ring.size)
        val first = minOf(n, ring.size - next)
        bytes.copyInto(ring, next, length - n, length - n + first)
        bytes.copyInto(ring, 0, length - n + first, length)
        next = (next + n.toLong()).rem(ring.size).toInt()
        total += length
    }

    @Synchronized
    fun snapshot(): ShellOutput {
        val size = minOf(total, ring.size.toLong()).toInt()
        val bytes = ByteArray(size)
        val start = if (size == ring.size) next else 0
        val first = minOf(size, ring.size - start)
        ring.copyInto(bytes, 0, start, start + first)
        ring.copyInto(bytes, first, 0, size - first)
        var skip = 0
        if (total > size) {
            while (skip < size && (bytes[skip].toInt() and 0xc0) == 0x80) skip++
        }
        var valid = true
        val text = try {
            bytes.decodeToString(skip, size, throwOnInvalidSequence = true)
        } catch (_: CharacterCodingException) {
            valid = false
            bytes.decodeToString(skip, size)
        }
        return ShellOutput(text, size - skip, total - size + skip, size, valid, total)
    }

    /** Slice retained bytes starting at cumulative byte offset [sinceByte]. */
    @Synchronized
    fun snapshotSince(sinceByte: Long): ShellOutput {
        require(sinceByte >= 0L) { "Byte offset must be non-negative." }
        val size = minOf(total, ring.size.toLong()).toInt()
        if (sinceByte >= total) return ShellOutput("", 0, 0L, size, true, total)
        val oldest = total - size
        val dropped = (oldest - sinceByte).coerceAtLeast(0L)
        val sliceStart = (sinceByte - oldest).coerceAtLeast(0L).toInt()
        val sliceLen = size - sliceStart
        val bytes = ByteArray(sliceLen)
        val ringStart = if (size == ring.size) next else 0
        val readPos = (ringStart + sliceStart) % ring.size
        val first = minOf(sliceLen, ring.size - readPos)
        ring.copyInto(bytes, 0, readPos, readPos + first)
        ring.copyInto(bytes, first, 0, sliceLen - first)
        var skip = 0
        if (dropped > 0L) {
            while (skip < sliceLen && (bytes[skip].toInt() and 0xc0) == 0x80) skip++
        }
        var valid = true
        val text = try {
            bytes.decodeToString(skip, sliceLen, throwOnInvalidSequence = true)
        } catch (_: CharacterCodingException) {
            valid = false
            bytes.decodeToString(skip, sliceLen)
        }
        return ShellOutput(text, sliceLen - skip, dropped + skip, size, valid, total)
    }
}
