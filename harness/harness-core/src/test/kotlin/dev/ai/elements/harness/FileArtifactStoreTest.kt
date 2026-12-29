package dev.ai.elements.harness

import java.io.File
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

object PublicationProcess {
    @JvmStatic fun main(args: Array<String>) = kotlinx.coroutines.runBlocking {
        val store = FileArtifactStore(File(args.single()), "shared")
        println(store.putOnce(byteArrayOf(12), "text/plain", "receipt").id)
    }
}

class FileArtifactStoreTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun savesReadsReopensIsolatesScopesAndDeletesGeneratedImages() = runTest {
        val root = temp.newFolder("artifacts")
        val scopeA = FileArtifactStore(root, "acct-1:chat-a", clock = { 1_700_000_000_000L })
        val scopeB = FileArtifactStore(root, "acct-1:chat-b")
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 1, 2, 3, 4)

        val handle = GeneratedImage(bytes = png, mediaType = "image/png").saveTo(scopeA, label = "diagram\n\t1")
        assertEquals("diagram 1", handle.label)
        assertEquals(png.size.toLong(), handle.sizeBytes)
        assertEquals(1_700_000_000_000L, handle.createdAt)

        // Separate scope cannot see or read the artifact.
        assertTrue(scopeB.list().isEmpty())
        assertNull(scopeB.read(handle.id))

        val reopenedA = FileArtifactStore(root, "acct-1:chat-a")
        assertEquals(listOf(handle), reopenedA.list())
        assertArrayEquals(png, reopenedA.read(handle.id))

        assertTrue(reopenedA.delete(handle.id))
        assertFalse(reopenedA.delete(handle.id))
        assertNull(reopenedA.read(handle.id))
        assertTrue(reopenedA.list().isEmpty())

        val second = scopeA.put(byteArrayOf(9, 8, 7), "audio/mpeg")
        assertEquals(1, scopeA.list().size)
        scopeA.clear()
        assertTrue(scopeA.list().isEmpty())
        assertNull(scopeA.read(second.id))
    }

    @Test fun enforcesQuotasInvalidIdsMediaTypesAndTamperDetection() = runTest {
        val root = temp.newFolder("artifact-guards")
        val store = FileArtifactStore(root, "scope-1", maxArtifactBytes = 8, maxTotalBytes = 12, maxArtifacts = 2)

        assertTrue(runCatching { store.put(ByteArray(9), "image/png") }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { store.put(byteArrayOf(1), "image/png\r\nX-Evil: 1") }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { store.read("../escape") }.exceptionOrNull() is IllegalArgumentException)

        val first = store.put(ByteArray(6) { 1 }, "application/octet-stream")
        assertTrue(runCatching { store.put(ByteArray(7) { 2 }, "application/octet-stream") }.exceptionOrNull() is IllegalStateException)
        val second = store.put(ByteArray(6) { 3 }, "application/octet-stream")
        assertEquals(2, store.list().size)
        assertTrue(runCatching { store.put(byteArrayOf(4), "application/octet-stream") }.exceptionOrNull() is IllegalStateException)

        // Flip one byte in payload file and confirm SHA-256 detects corruption.
        val payload = root.walkTopDown().first { it.isFile && it.name == "${first.id}.bin" }
        payload.writeBytes(ByteArray(6) { 9 })
        assertTrue(runCatching { store.read(first.id) }.exceptionOrNull() is IllegalStateException)
        assertEquals(6, store.read(second.id)?.size)
    }

    @Test fun publicationIsIdempotentEvenAtQuotaAndRejectsChangedReceipts() = runTest {
        val root = temp.newFolder("publication")
        fun reopen() = FileArtifactStore(root, "one", maxArtifacts = 1)
        val bytes = "report".toByteArray()
        val handles = List(16) {
            async(Dispatchers.IO) { reopen().putOnce(bytes, "text/plain", "receipt") }
        }.awaitAll()
        val saved = handles.distinct().single()
        assertEquals(saved, reopen().list().single())
        assertEquals(1, root.walk().count { it.extension == "bin" })
        assertTrue(runCatching { reopen().putOnce(bytes, "text/plain", " receipt") }.isFailure)
        assertTrue(runCatching { reopen().putOnce(bytes, "text/html", "receipt") }.isFailure)
        assertTrue(runCatching { reopen().putOnce("change".toByteArray(), "text/plain", "receipt") }.isFailure)
        assertTrue(runCatching { reopen().putOnce(bytes, "text/plain", "receipt") { false } }.isFailure)
        root.walk().single { it.extension == "bin" }.writeText("broken")
        assertTrue(runCatching { reopen().putOnce(bytes, "text/plain", "receipt") }.isFailure)
        assertEquals(saved, reopen().list().single())
    }

    @Test fun twoIndependentProcessesCommitOnlyOnePayload() = runTest {
        val root = temp.newFolder("workers")
        val javaBin = File(System.getProperty("java.home"), "bin/java")
        fun worker() = ProcessBuilder(javaBin.absolutePath, "-cp", System.getProperty("java.class.path"),
            PublicationProcess::class.java.name, root.absolutePath).redirectErrorStream(true).start()
        val workers = listOf(worker(), worker())
        try {
            val results = workers.map { process ->
                assertTrue(process.waitFor(30, java.util.concurrent.TimeUnit.SECONDS))
                val out = process.inputStream.bufferedReader().readText().trim()
                assertEquals(out, 0, process.exitValue())
                out.lines().last()
            }
            assertEquals(listOf(FileArtifactStore(root, "shared").list().single().id), results.distinct())
            assertEquals(1, root.walk().count { it.extension == "bin" })
        } finally { workers.forEach { it.destroyForcibly() } }
    }

    @Test fun missingScopeReadsLeaveNoFiles() = runTest {
        val root = File(temp.root, "absent")
        assertTrue(FileArtifactStore(root, "x").list().isEmpty())
        assertFalse(root.exists())
    }

    @Test fun legacyDuplicatesAreNotCollapsed() = runTest {
        val store = FileArtifactStore(temp.newFolder(), "legacy")
        repeat(2) { store.put(byteArrayOf(1), "text/plain", "note") }
        assertTrue(runCatching { store.putOnce(byteArrayOf(1), "text/plain", "note") }.isFailure)
        assertEquals(2, store.list().size)
    }

    @Test fun revocationBlocksPutAndRemovesUncommittedPayload() = runTest {
        val root = temp.newFolder("artifact-revoke")
        val store = FileArtifactStore(root, "scope-a")
        var allowed = true
        var calls = 0
        val err = runCatching {
            store.put(
                byteArrayOf(1, 2, 3),
                "image/png",
                stillAuthorized = {
                    calls++
                    if (calls >= 3) {
                        allowed = false
                    }
                    allowed
                },
            )
        }.exceptionOrNull()
        assertTrue(err is IllegalStateException)
        assertTrue(root.walkTopDown().none { it.isFile && it.extension == "bin" })
        assertTrue(store.list().isEmpty())
    }
}
