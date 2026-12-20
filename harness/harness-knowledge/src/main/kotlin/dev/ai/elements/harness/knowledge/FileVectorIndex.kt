package dev.ai.elements.harness.knowledge

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.DigestInputStream
import java.security.DigestOutputStream
import java.security.MessageDigest
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Durable, scope-isolated exact cosine-similarity vector index stored in one app-private binary file.
 *
 * - Keeps zero vector-database dependencies and zero library manifest permissions.
 * - Binds every file to an opaque [scopeId], [embeddingModel], and vector dimension header with a
 *   trailing SHA-256 integrity checksum. Opening an index with a different scope, model, or
 *   corrupted payload fails closed instead of silently mixing embeddings or losing entries.
 * - Supports incremental [upsert], [index], [remove], and [clear] persisted atomically via
 *   `fd.sync()` + `ATOMIC_MOVE`. Implements [KnowledgeProvider] so it plugs directly into
 *   [KnowledgeSearch] and [withRerank].
 */
class FileVectorIndex(
    private val file: File,
    private val scopeId: String,
    private val embeddingModel: String,
    private val embedder: EmbeddingProvider,
    private val maxEntries: Int = 4_096,
    private val maxDimensions: Int = 8_192,
    private val maxFileBytes: Long = 33_554_432L,
) : KnowledgeProvider {
    init {
        require(scopeId.isNotBlank()) { "scopeId must not be blank." }
        require(embeddingModel.isNotBlank() && embeddingModel == embeddingModel.trim()) {
            "embeddingModel must not be blank."
        }
        require(maxEntries in 1..100_000) { "maxEntries out of safe range." }
        require(maxDimensions in 1..16_384) { "maxDimensions out of safe range." }
        require(maxFileBytes in 1_024L..268_435_456L) { "maxFileBytes out of safe range." }
    }

    private class StoredEntry(
        val id: String,
        val document: KnowledgeDocument,
        val vector: FloatArray,
    )

    private class IndexState(
        val dimensions: Int?,
        val entries: LinkedHashMap<String, StoredEntry>,
    )

    private val lock = locks[file.canonicalPath.hashCode().and(Int.MAX_VALUE) % locks.size]

    /** Number of indexed entries currently persisted for this scope. */
    suspend fun size(): Int = lock.withLock {
        withContext(Dispatchers.IO) { readState().entries.size }
    }

    /**
     * Add or replace one document by [id]. Calls [embedder] only when [vector] is omitted.
     * Checks [stillAuthorized] before embedding, after embedding, and before writing to disk.
     */
    suspend fun upsert(
        id: String,
        document: KnowledgeDocument,
        vector: FloatArray? = null,
        stillAuthorized: () -> Boolean = { true },
    ) {
        index(
            entries = listOf(id to document),
            precomputed = vector?.let { mapOf(id to it) },
            stillAuthorized = stillAuthorized,
        )
    }

    /**
     * Add or replace a batch of `(id, document)` pairs atomically. Documents without an entry in
     * [precomputed] are embedded together in one [EmbeddingProvider.embed] call.
     */
    suspend fun index(
        entries: List<Pair<String, KnowledgeDocument>>,
        precomputed: Map<String, FloatArray>? = null,
        stillAuthorized: () -> Boolean = { true },
    ) {
        if (entries.isEmpty()) return
        authorize(stillAuthorized)
        val seenIds = mutableSetOf<String>()
        for ((id, doc) in entries) {
            require(id.isNotBlank() && id.length <= MAX_ID_CHARS) { "Invalid entry id." }
            require(seenIds.add(id)) { "Duplicate entry id in batch: $id" }
            require(doc.title.length <= MAX_TITLE_CHARS && doc.text.isNotBlank() && doc.text.length <= MAX_TEXT_CHARS) {
                "Document fields out of safe range for id: $id"
            }
            require(doc.url == null || doc.url.length <= MAX_URL_CHARS) { "Document URL too long for id: $id" }
        }
        val toEmbed = entries.filter { (id, _) -> precomputed == null || id !in precomputed }
        val embeddedVectors = if (toEmbed.isEmpty()) {
            emptyMap()
        } else {
            val texts = toEmbed.map { (_, doc) ->
                listOf(doc.title, doc.text).filter(String::isNotBlank).joinToString("\n")
            }
            // Reject a foreign or damaged index before sending text to a paid provider.
            size()
            authorize(stillAuthorized)
            val result = embedder.embed(texts)
            require(result.size == toEmbed.size) { "Embedding count mismatch." }
            toEmbed.mapIndexed { idx, (id, _) -> id to result[idx].copyOf() }.toMap()
        }
        authorize(stillAuthorized)
        val newEntries = entries.map { (id, doc) ->
            val vec = precomputed?.get(id)?.copyOf() ?: embeddedVectors.getValue(id)
            validateVector(vec, expectedDims = null)
            StoredEntry(id, doc, vec)
        }
        lock.withLock {
            withContext(Dispatchers.IO) {
                authorize(stillAuthorized)
                val state = readState()
                var dims = state.dimensions
                for (entry in newEntries) {
                    if (dims == null) dims = entry.vector.size
                    validateVector(entry.vector, expectedDims = dims)
                    state.entries[entry.id] = entry
                }
                check(state.entries.size <= maxEntries) {
                    "Vector index exceeds maxEntries ($maxEntries)."
                }
                authorize(stillAuthorized)
                writeState(IndexState(dims, state.entries))
            }
        }
    }

    /** Remove an indexed entry by [id]. Returns `true` if the entry existed and was removed. */
    suspend fun remove(id: String, stillAuthorized: () -> Boolean = { true }): Boolean {
        require(id.isNotBlank() && id.length <= MAX_ID_CHARS) { "Invalid entry id." }
        return lock.withLock {
            withContext(Dispatchers.IO) {
                authorize(stillAuthorized)
                val state = readState()
                val removed = state.entries.remove(id) != null
                if (removed) {
                    authorize(stillAuthorized)
                    val nextDims = if (state.entries.isEmpty()) null else state.dimensions
                    writeState(IndexState(nextDims, state.entries))
                }
                removed
            }
        }
    }

    /** Remove all entries in this scope and delete the backing file. */
    suspend fun clear(stillAuthorized: () -> Boolean = { true }) {
        lock.withLock {
            withContext(Dispatchers.IO) {
                authorize(stillAuthorized)
                readState()
                authorize(stillAuthorized)
                if (file.exists() && !file.delete()) {
                    throw IOException("Cannot delete vector index.")
                }
            }
        }
    }

    override suspend fun search(query: String, limit: Int): List<KnowledgeDocument> =
        search(query, limit, stillAuthorized = { true })

    /** Exact cosine search over persisted vectors, checking [stillAuthorized] before embedding and returning. */
    suspend fun search(
        query: String,
        limit: Int,
        stillAuthorized: () -> Boolean,
    ): List<KnowledgeDocument> = withContext(Dispatchers.Default) {
        require(query.isNotBlank() && query.length <= 400 && limit in 1..20)
        authorize(stillAuthorized)
        val snapshot = lock.withLock {
            withContext(Dispatchers.IO) {
                authorize(stillAuthorized)
                readState()
            }
        }
        if (snapshot.entries.isEmpty()) return@withContext emptyList()
        val queryVec = embedder.embed(listOf(query)).singleOrNull()
            ?: error("Embedding provider returned no query vector.")
        authorize(stillAuthorized)
        val dims = checkNotNull(snapshot.dimensions)
        validateVector(queryVec, expectedDims = dims)
        val queryNorm = vectorNorm(queryVec)
        if (queryNorm == 0.0) return@withContext emptyList()

        val items = snapshot.entries.values.toList()
        val scored = mutableListOf<Pair<Double, Int>>()
        for ((index, entry) in items.withIndex()) {
            ensureActive()
            val docNorm = vectorNorm(entry.vector)
            if (docNorm == 0.0 || !docNorm.isFinite()) continue
            var dot = 0.0
            for (d in entry.vector.indices) dot += queryVec[d].toDouble() * entry.vector[d].toDouble()
            val score = dot / (queryNorm * docNorm)
            if (score.isFinite()) scored += score to index
        }
        authorize(stillAuthorized)
        scored.sortedWith(compareByDescending<Pair<Double, Int>> { it.first }.thenBy { it.second })
            .take(limit)
            .map { items[it.second].document }
    }

    private fun readState(): IndexState {
        if (!file.exists()) return IndexState(dimensions = null, entries = LinkedHashMap())
        check(file.isFile) { "Vector index path is not a regular file." }
        val fileLen = file.length()
        check(fileLen in MIN_FILE_BYTES..maxFileBytes) { "Vector index size out of safe bounds." }
        val digest = MessageDigest.getInstance("SHA-256")
        val payloadBytes = fileLen - SHA256_BYTES
        FileInputStream(file).use { raw ->
            val counting = object : java.io.FilterInputStream(BufferedInputStream(raw)) {
                var remaining = payloadBytes
                override fun read(): Int {
                    if (remaining <= 0) return -1
                    val b = super.read()
                    if (b >= 0) remaining--
                    return b
                }

                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    if (remaining <= 0) return -1
                    val allowed = minOf(len.toLong(), remaining).toInt()
                    val n = super.read(b, off, allowed)
                    if (n > 0) remaining -= n
                    return n
                }
            }
            val dis = DataInputStream(DigestInputStream(counting, digest))
            val magic = ByteArray(4)
            dis.readFully(magic)
            check(magic.contentEquals(MAGIC)) { "Invalid vector index magic." }
            val version = dis.readInt()
            check(version == FORMAT_VERSION) { "Unsupported vector index version: $version" }
            val storedScope = dis.readUtf8(MAX_SCOPE_BYTES)
            check(storedScope == scopeId) { "Vector index scope mismatch." }
            val storedModel = dis.readUtf8(MAX_MODEL_BYTES)
            check(storedModel == embeddingModel) { "Vector index model mismatch." }
            val dims = dis.readInt()
            check(dims in 1..maxDimensions) { "Invalid vector index dimensions: $dims" }
            val count = dis.readInt()
            check(count in 0..maxEntries) { "Invalid vector index entry count: $count" }
            val entries = LinkedHashMap<String, StoredEntry>(count)
            repeat(count) {
                val id = dis.readUtf8(MAX_ID_CHARS * 4)
                val title = dis.readUtf8(MAX_TITLE_CHARS * 4)
                val text = dis.readUtf8(MAX_TEXT_CHARS * 4)
                val hasUrl = dis.readBoolean()
                val url = if (hasUrl) dis.readUtf8(MAX_URL_CHARS * 4) else null
                val vector = FloatArray(dims) {
                    val value = dis.readFloat()
                    check(value.isFinite()) { "Non-finite embedding value in index." }
                    value
                }
                check(!entries.containsKey(id)) { "Duplicate entry id in vector index: $id" }
                entries[id] = StoredEntry(id, KnowledgeDocument(title, text, url), vector)
            }
            check(counting.remaining == 0L) { "Trailing unexpected bytes in vector index." }
            val expectedHash = ByteArray(SHA256_BYTES)
            DataInputStream(raw.channel.let { ch ->
                ch.position(payloadBytes)
                raw
            }).readFully(expectedHash)
            check(MessageDigest.isEqual(digest.digest(), expectedHash)) {
                "Vector index checksum mismatch."
            }
            return IndexState(dimensions = if (entries.isEmpty()) null else dims, entries = entries)
        }
    }

    private fun writeState(state: IndexState) {
        if (state.entries.isEmpty()) {
            if (file.exists() && !file.delete()) throw IOException("Cannot delete empty vector index.")
            return
        }
        val dims = checkNotNull(state.dimensions)
        val directory = requireNotNull(file.absoluteFile.parentFile)
        if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) {
            throw IOException("Cannot create vector index directory.")
        }
        val tmp = File.createTempFile(".vec-", ".tmp", directory)
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            FileOutputStream(tmp).use { raw ->
                val buffered = BufferedOutputStream(raw)
                val digestStream = DigestOutputStream(buffered, digest)
                val out = DataOutputStream(digestStream)
                out.write(MAGIC)
                out.writeInt(FORMAT_VERSION)
                out.writeUtf8(scopeId, MAX_SCOPE_BYTES)
                out.writeUtf8(embeddingModel, MAX_MODEL_BYTES)
                out.writeInt(dims)
                out.writeInt(state.entries.size)
                for (entry in state.entries.values) {
                    validateVector(entry.vector, expectedDims = dims)
                    out.writeUtf8(entry.id, MAX_ID_CHARS * 4)
                    out.writeUtf8(entry.document.title, MAX_TITLE_CHARS * 4)
                    out.writeUtf8(entry.document.text, MAX_TEXT_CHARS * 4)
                    val url = entry.document.url
                    out.writeBoolean(url != null)
                    if (url != null) out.writeUtf8(url, MAX_URL_CHARS * 4)
                    for (value in entry.vector) out.writeFloat(value)
                }
                out.flush()
                digestStream.on(false)
                buffered.write(digest.digest())
                buffered.flush()
                check(tmp.length() <= maxFileBytes) { "Vector index exceeds maxFileBytes ($maxFileBytes)." }
                raw.fd.sync()
            }
            Files.move(
                tmp.toPath(),
                file.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
        } finally {
            tmp.delete()
        }
    }

    private fun validateVector(vector: FloatArray, expectedDims: Int?) {
        require(vector.isNotEmpty() && vector.size <= maxDimensions && vector.all(Float::isFinite)) {
            "Embedding must be non-empty, bounded, and finite."
        }
        if (expectedDims != null) {
            require(vector.size == expectedDims) {
                "Embedding dimension mismatch: expected $expectedDims, got ${vector.size}."
            }
        }
    }

    private fun authorize(stillAuthorized: () -> Boolean) {
        check(stillAuthorized()) { "Vector index access is no longer authorized." }
    }

    private fun vectorNorm(vector: FloatArray): Double {
        var sum = 0.0
        for (v in vector) sum += v.toDouble() * v.toDouble()
        return sqrt(sum)
    }

    private fun DataOutputStream.writeUtf8(value: String, maxBytes: Int) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        require(bytes.size <= maxBytes) { "Field exceeds byte cap ($maxBytes)." }
        writeInt(bytes.size)
        write(bytes)
    }

    private fun DataInputStream.readUtf8(maxBytes: Int): String {
        val length = readInt()
        check(length in 0..maxBytes) { "Corrupt string length in vector index." }
        val bytes = ByteArray(length)
        readFully(bytes)
        return bytes.toString(Charsets.UTF_8)
    }

    companion object {
        private val MAGIC = byteArrayOf('A'.code.toByte(), 'I'.code.toByte(), 'E'.code.toByte(), 'V'.code.toByte())
        private const val FORMAT_VERSION = 1
        private const val SHA256_BYTES = 32
        private const val MIN_FILE_BYTES = 4L + 4 + 4 + 4 + 4 + 4 + SHA256_BYTES
        private const val MAX_SCOPE_BYTES = 1_024
        private const val MAX_MODEL_BYTES = 1_024
        private const val MAX_ID_CHARS = 256
        private const val MAX_TITLE_CHARS = 1_024
        private const val MAX_TEXT_CHARS = 65_536
        private const val MAX_URL_CHARS = 2_048
        private val locks = Array(64) { Mutex() }
    }
}
