package dev.ai.elements.harness

import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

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
