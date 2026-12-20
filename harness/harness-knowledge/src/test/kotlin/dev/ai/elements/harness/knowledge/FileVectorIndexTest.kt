package dev.ai.elements.harness.knowledge

import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FileVectorIndexTest {
    @get:Rule val temp = TemporaryFolder()

    private fun fixedEmbedder(vectors: Map<String, FloatArray>, calls: AtomicInteger = AtomicInteger()) =
        EmbeddingProvider { texts ->
            calls.incrementAndGet()
            texts.map { text ->
                vectors.entries.firstOrNull { (key, _) -> key in text }?.value
                    ?: error("No fixture embedding for: $text")
            }
        }

    @Test fun persistsReopensUpdatesRemovesAndSearchesWithoutReembedding() = runTest {
        val file = File(temp.newFolder("vec"), "index.aiev")
        val embedCalls = AtomicInteger()
        val embedder = fixedEmbedder(
            mapOf(
                "harbor" to floatArrayOf(1f, 0f, 0f),
                "mountain" to floatArrayOf(0f, 1f, 0f),
                "harbor-updated" to floatArrayOf(0.8f, 0.6f, 0f),
                "find-harbor" to floatArrayOf(1f, 0f, 0f),
            ),
            embedCalls,
        )

        val initial = FileVectorIndex(file, "acct-1:proj-a", "text-embed-1", embedder)
        initial.index(
            listOf(
                "d1" to KnowledgeDocument("Harbor", "harbor guide", "https://example.com/harbor"),
                "d2" to KnowledgeDocument("Mountain", "mountain trail", "https://example.com/mountain"),
            ),
        )
        assertEquals(2, initial.size())
        assertEquals(1, embedCalls.get())

        val reopened = FileVectorIndex(file, "acct-1:proj-a", "text-embed-1", embedder)
        assertEquals(2, reopened.size())
        val hits = reopened.search("find-harbor", limit = 2)
        assertEquals(listOf("Harbor", "Mountain"), hits.map { it.title })
        assertEquals(2, embedCalls.get()) // Only query was embedded; documents came from disk.

        // Update d1 and remove d2.
        reopened.upsert("d1", KnowledgeDocument("Harbor v2", "harbor-updated guide", "https://example.com/harbor"))
        assertTrue(reopened.remove("d2"))
        assertFalse(reopened.remove("missing"))
        assertEquals(1, reopened.size())

        val finalHits = FileVectorIndex(file, "acct-1:proj-a", "text-embed-1", embedder).search("find-harbor", limit = 2)
        assertEquals(listOf("Harbor v2"), finalHits.map { it.title })

        reopened.clear()
        assertEquals(0, reopened.size())
        assertFalse(file.exists())
    }

    @Test fun failsClosedOnScopeModelDimensionMismatchOrCorruption() = runTest {
        val file = File(temp.newFolder("vec-guard"), "index.aiev")
        val embedder = fixedEmbedder(mapOf("alpha" to floatArrayOf(1f, 0f)))
        val index = FileVectorIndex(file, "scope-a", "model-1", embedder)
        index.upsert("d1", KnowledgeDocument("A", "alpha"))

        val calls = AtomicInteger()
        val wrongScope = FileVectorIndex(file, "scope-b", "model-1", fixedEmbedder(emptyMap(), calls))
        assertTrue(runCatching { wrongScope.upsert("other", KnowledgeDocument("A", "alpha")) }.isFailure)
        assertEquals(0, calls.get())
        assertTrue(runCatching { wrongScope.clear() }.isFailure)
        assertEquals(1, index.size())
        val scopeErr = runCatching { wrongScope.size() }.exceptionOrNull()
        assertTrue(scopeErr is IllegalStateException)

        val wrongModel = FileVectorIndex(file, "scope-a", "model-2", embedder)
        val modelErr = runCatching { wrongModel.size() }.exceptionOrNull()
        assertTrue(modelErr is IllegalStateException)

        val dimErr = runCatching {
            index.upsert("d2", KnowledgeDocument("B", "beta"), vector = floatArrayOf(1f, 0f, 0f))
        }.exceptionOrNull()
        assertTrue(dimErr is IllegalArgumentException)

        // Flip one byte in the persisted file and confirm checksum catches tampering.
        val bytes = file.readBytes()
        bytes[bytes.size / 2] = (bytes[bytes.size / 2].toInt() xor 0xFF).toByte()
        file.writeBytes(bytes)
        val corruptErr = runCatching { index.size() }.exceptionOrNull()
        assertTrue(corruptErr is IllegalStateException)
    }

    @Test fun revocationStopsIndexingAndSearchWithoutTouchingDisk() = runTest {
        val file = File(temp.newFolder("vec-revoke"), "index.aiev")
        var allowed = true
        val calls = AtomicInteger()
        val embedder = EmbeddingProvider { texts ->
            calls.incrementAndGet()
            allowed = false // Revoke mid-flight before commit.
            texts.map { floatArrayOf(1f, 0f) }
        }
        val index = FileVectorIndex(file, "scope-a", "model-1", embedder)
        val err = runCatching {
            index.upsert("d1", KnowledgeDocument("A", "secret"), stillAuthorized = { allowed })
        }.exceptionOrNull()
        assertTrue(err is IllegalStateException)
        assertEquals(1, calls.get())
        assertFalse(file.exists())

        val searchErr = runCatching {
            index.search("query", limit = 2, stillAuthorized = { allowed })
        }.exceptionOrNull()
        assertTrue(searchErr is IllegalStateException)
    }
}
