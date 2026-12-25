package dev.ai.elements.demo.samples

import dev.ai.elements.harness.ArtifactHandle
import dev.ai.elements.harness.FileArtifactStore
import dev.ai.elements.harness.GeneratedImage
import dev.ai.elements.harness.knowledge.DocumentInput
import dev.ai.elements.harness.knowledge.EmbeddingProvider
import dev.ai.elements.harness.knowledge.FileVectorIndex
import dev.ai.elements.harness.knowledge.KnowledgeDocument
import dev.ai.elements.harness.knowledge.TextDocumentParser
import dev.ai.elements.harness.saveTo
import java.io.File

/**
 * Host example composing Stage F local storage primitives without coupling modules:
 * [TextDocumentParser] -> [FileVectorIndex] (scope/model/dimension-bound exact cosine search)
 * and [GeneratedImage.saveTo] -> [FileArtifactStore] (scoped, quota-bounded, SHA-256 verified).
 */
internal suspend fun indexLocalDocument(
    indexFile: File,
    scopeId: String,
    embeddingModel: String,
    embedder: EmbeddingProvider,
    input: DocumentInput,
    docId: String,
    sourceUrl: String? = null,
    stillAuthorized: () -> Boolean = { true },
): FileVectorIndex {
    val parsed = TextDocumentParser().parse(input)
    val index = FileVectorIndex(indexFile, scopeId, embeddingModel, embedder)
    val document: KnowledgeDocument = parsed.toKnowledgeDocument(sourceUrl)
    index.upsert(docId, document, stillAuthorized = stillAuthorized)
    return index
}

internal suspend fun saveGeneratedArtifact(
    rootDir: File,
    scopeId: String,
    image: GeneratedImage,
    label: String? = null,
    stillAuthorized: () -> Boolean = { true },
): ArtifactHandle {
    val store = FileArtifactStore(rootDir, scopeId)
    return image.saveTo(store, label = label, stillAuthorized = stillAuthorized)
}
