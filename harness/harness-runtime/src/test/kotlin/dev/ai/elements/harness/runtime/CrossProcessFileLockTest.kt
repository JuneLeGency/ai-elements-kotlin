package dev.ai.elements.harness.runtime

import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.RandomAccessFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

object AdvisoryLockHolder {
    @JvmStatic
    fun main(args: Array<String>) {
        val lockFile = File(args[0])
        val holdMillis = args[1].toLong()
        lockFile.parentFile?.mkdirs()
        RandomAccessFile(lockFile, "rw").use { raf ->
            val fileLock = raf.channel.lock()
            try {
                println("LOCKED")
                System.out.flush()
                Thread.sleep(holdMillis)
            } finally {
                fileLock.release()
            }
        }
    }
}

class CrossProcessFileLockTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun replaceSnapshotBlocksUntilAnotherOsProcessReleasesSidecarLock() {
        val target = File(temp.root, "tasks.json")
        val lockFile = File(temp.root, ".tasks.json.lock")
        val javaBin = File(System.getProperty("java.home"), "bin/java").absolutePath
        val classpath = System.getProperty("java.class.path")
        val holdMillis = 500L

        val child = ProcessBuilder(
            javaBin,
            "-cp",
            classpath,
            AdvisoryLockHolder::class.java.name,
            lockFile.absolutePath,
            holdMillis.toString(),
        ).redirectErrorStream(true).start()

        try {
            val ready = BufferedReader(InputStreamReader(child.inputStream)).readLine()
            assertEquals("LOCKED", ready)

            val startNs = System.nanoTime()
            target.replaceSnapshot("parent-write")
            val waitedMillis = (System.nanoTime() - startNs) / 1_000_000L

            assertTrue("Expected cross-process wait >= 300ms, got ${waitedMillis}ms", waitedMillis >= 300L)
            assertEquals("parent-write", target.readText())
            assertEquals(0, child.waitFor())
        } finally {
            child.destroyForcibly()
        }
    }
}
