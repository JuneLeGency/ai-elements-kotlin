package dev.ai.elements.demo

import dev.ai.elements.demo.samples.indexLocalDocument
import dev.ai.elements.demo.samples.saveGeneratedArtifact
import dev.ai.elements.harness.FileArtifactStore
import dev.ai.elements.harness.GeneratedImage
import dev.ai.elements.harness.knowledge.DocumentInput
import dev.ai.elements.harness.knowledge.EmbeddingProvider
import dev.ai.elements.harness.knowledge.FileVectorIndex
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StageFStorageSampleTest {
    @get:Rule val temp = TemporaryFolder()

    private val embedder = EmbeddingProvider { texts ->
        texts.map { text ->
            val lower = text.lowercase()
            floatArrayOf(
                if ("coffee" in lower || "espresso" in lower) 1f else 0.1f,
                if ("train" in lower || "rail" in lower) 1f else 0.1f,
            )
        }
    }

    @Test fun indexLocalDocumentPersistsReopensAndIsolatesScope() = runBlocking<Unit> {
        val indexFile = temp.root.resolve("vectors.aiev")
        indexLocalDocument(
            indexFile = indexFile,
            scopeId = "proj-a",
            embeddingModel = "fixture-v1",
            embedder = embedder,
            input = DocumentInput("Espresso recipe\nExtract at 9 bars".toByteArray(Charsets.UTF_8), "text/plain", "coffee.txt"),
            docId = "d1",
            sourceUrl = "https://example.com/coffee",
        )

        val reopened = FileVectorIndex(indexFile, "proj-a", "fixture-v1", embedder)
        val hits = reopened.search("coffee", limit = 1)
        assertEquals("coffee", hits.single().title)
        assertEquals("https://example.com/coffee", hits.single().url)

        val foreign = FileVectorIndex(indexFile, "proj-b", "fixture-v1", embedder)
        assertTrue(runCatching { foreign.search("coffee", limit = 1) }.isFailure)
    }

    @Test fun saveGeneratedArtifactVerifiesBytesScopeAndRevocation() = runBlocking<Unit> {
        val dir = temp.root.resolve("artifacts")
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)
        val image = GeneratedImage(mediaType = "image/png", bytes = png, url = null, revisedPrompt = "fixture")

        val handle = saveGeneratedArtifact(dir, "scope-a", image, label = "lamp")
        assertArrayEquals(png, FileArtifactStore(dir, "scope-a").read(handle.id))
        assertNull(FileArtifactStore(dir, "scope-b").read(handle.id))
        assertTrue(runCatching { saveGeneratedArtifact(dir, "scope-a", image, stillAuthorized = { false }) }.isFailure)
    }
}
