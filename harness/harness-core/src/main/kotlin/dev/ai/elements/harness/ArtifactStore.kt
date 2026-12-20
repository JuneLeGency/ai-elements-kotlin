package dev.ai.elements.harness

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * Immutable metadata for one locally persisted binary artifact (such as a generated image,
 * synthesized audio clip, or exported document). Content bytes stay on disk outside logs.
 */
data class ArtifactHandle(
    val id: String,
    val mediaType: String,
    val sizeBytes: Long,
    val sha256: String,
    val createdAt: Long,
    val label: String? = null,
)

/**
 * Host-owned local storage contract for scoped binary artifacts.
 * Every operation accepts a `stillAuthorized` predicate so revoked scopes fail closed.
 */
interface ArtifactStore {
    suspend fun put(
        bytes: ByteArray,
        mediaType: String,
        label: String? = null,
        stillAuthorized: () -> Boolean = { true },
    ): ArtifactHandle

    suspend fun read(
        id: String,
        stillAuthorized: () -> Boolean = { true },
    ): ByteArray?

    suspend fun list(
        stillAuthorized: () -> Boolean = { true },
    ): List<ArtifactHandle>

    suspend fun delete(
        id: String,
        stillAuthorized: () -> Boolean = { true },
    ): Boolean

    suspend fun clear(
        stillAuthorized: () -> Boolean = { true },
    )
}

/** Convenience helper to persist decoded bytes from a [GeneratedImage] into an [ArtifactStore]. */
suspend fun GeneratedImage.saveTo(
    store: ArtifactStore,
    label: String? = null,
    stillAuthorized: () -> Boolean = { true },
): ArtifactHandle {
    val payload = requireNotNull(bytes) { "GeneratedImage has no inline bytes to save." }
    return store.put(
        bytes = payload,
        mediaType = mediaType,
        label = label,
        stillAuthorized = stillAuthorized,
    )
}

/**
 * Scoped, quota-bounded, SHA-256-verified file-backed [ArtifactStore].
 *
 * - Isolates each opaque [scopeId] in its own SHA-256-hashed subdirectory under [root].
 * - Uses generated UUID filenames (`<uuid>.bin`) and atomic `fd.sync()` + rename writes for
 *   both payloads and `index.json` (API 24 compatible, zero new dependencies, zero permissions).
 * - Verifies byte length and SHA-256 on every [read], failing closed on corruption or tampering.
 */
class FileArtifactStore(
    root: File,
    scopeId: String,
    private val maxArtifactBytes: Long = 16_777_216L,
    private val maxTotalBytes: Long = 134_217_728L,
    private val maxArtifacts: Int = 256,
    private val clock: () -> Long = System::currentTimeMillis,
) : ArtifactStore {
    init {
        require(scopeId.isNotBlank()) { "scopeId must not be blank." }
        require(maxArtifactBytes in 1L..268_435_456L) { "maxArtifactBytes out of safe range." }
        require(maxTotalBytes >= maxArtifactBytes) { "maxTotalBytes must be >= maxArtifactBytes." }
        require(maxArtifacts in 1..4_096) { "maxArtifacts out of safe range." }
    }

    private val directory = File(root, "scope-${sha256Hex(scopeId.toByteArray(Charsets.UTF_8))}")
    private val indexFile = File(directory, "index.json")
    private val lock = locks[directory.canonicalPath.hashCode().and(Int.MAX_VALUE) % locks.size]

    override suspend fun put(
        bytes: ByteArray,
        mediaType: String,
        label: String?,
        stillAuthorized: () -> Boolean,
    ): ArtifactHandle {
        require(bytes.isNotEmpty() && bytes.size.toLong() <= maxArtifactBytes) {
            "Artifact size must be 1..$maxArtifactBytes bytes."
        }
        val cleanType = mediaType.trim()
        require(MEDIA_TYPE_PATTERN.matches(cleanType)) { "Invalid artifact mediaType." }
        val cleanLabel = label?.replace(Regex("[\\p{Cntrl}\\u2028\\u2029]+"), " ")
            ?.trim()
            ?.take(MAX_LABEL_CHARS)
            ?.ifEmpty { null }
        authorize(stillAuthorized)
        return lock.withLock {
            withContext(Dispatchers.IO) {
                authorize(stillAuthorized)
                val entries = readIndex()
                check(entries.size < maxArtifacts) { "Artifact limit reached ($maxArtifacts)." }
                val usedBytes = entries.sumOf { it.sizeBytes }
                check(usedBytes + bytes.size.toLong() <= maxTotalBytes) {
                    "Artifact quota exceeded ($maxTotalBytes bytes)."
                }
                val id = UUID.randomUUID().toString()
                val handle = ArtifactHandle(
                    id = id,
                    mediaType = cleanType,
                    sizeBytes = bytes.size.toLong(),
                    sha256 = sha256Hex(bytes),
                    createdAt = clock(),
                    label = cleanLabel,
                )
                val payloadFile = resolvePayload(id)
                ensureDirectory()
                writeAtomically(payloadFile, bytes)
                try {
                    authorize(stillAuthorized)
                    writeAtomically(indexFile, encodeIndex(entries + handle))
                } catch (e: Exception) {
                    payloadFile.delete()
                    throw e
                }
                handle
            }
        }
    }

    override suspend fun read(id: String, stillAuthorized: () -> Boolean): ByteArray? {
        require(ID_PATTERN.matches(id)) { "Invalid artifact id." }
        return lock.withLock {
            withContext(Dispatchers.IO) {
                authorize(stillAuthorized)
                val handle = readIndex().firstOrNull { it.id == id } ?: return@withContext null
                val payloadFile = resolvePayload(id)
                check(payloadFile.isFile) { "Artifact payload is missing: $id" }
                val length = payloadFile.length()
                check(length == handle.sizeBytes && length <= maxArtifactBytes) {
                    "Artifact size mismatch for $id."
                }
                val data = payloadFile.readBytes()
                check(sha256Hex(data) == handle.sha256) { "Artifact checksum mismatch for $id." }
                authorize(stillAuthorized)
                data
            }
        }
    }

    override suspend fun list(stillAuthorized: () -> Boolean): List<ArtifactHandle> = lock.withLock {
        withContext(Dispatchers.IO) {
            authorize(stillAuthorized)
            val entries = readIndex()
            authorize(stillAuthorized)
            entries
        }
    }

    override suspend fun delete(id: String, stillAuthorized: () -> Boolean): Boolean {
        require(ID_PATTERN.matches(id)) { "Invalid artifact id." }
        return lock.withLock {
            withContext(Dispatchers.IO) {
                authorize(stillAuthorized)
                val entries = readIndex()
                val next = entries.filterNot { it.id == id }
                if (next.size == entries.size) return@withContext false
                val payloadFile = resolvePayload(id)
                if (payloadFile.exists() && !payloadFile.delete()) {
                    throw IOException("Cannot delete artifact payload: $id")
                }
                writeAtomically(indexFile, encodeIndex(next))
                true
            }
        }
    }

    override suspend fun clear(stillAuthorized: () -> Boolean) {
        lock.withLock {
            withContext(Dispatchers.IO) {
                authorize(stillAuthorized)
                if (directory.exists() && !directory.deleteRecursively()) {
                    throw IOException("Cannot clear artifact store.")
                }
            }
        }
    }

    private fun encodeIndex(entries: List<ArtifactHandle>): ByteArray = buildJsonArray {
        for (entry in entries) {
            add(
                buildJsonObject {
                    put("id", entry.id)
                    put("mediaType", entry.mediaType)
                    put("sizeBytes", entry.sizeBytes)
                    put("sha256", entry.sha256)
                    put("createdAt", entry.createdAt)
                    if (entry.label != null) put("label", entry.label)
                },
            )
        }
    }.toString().toByteArray(Charsets.UTF_8)

    private fun readIndex(): List<ArtifactHandle> {
        if (!indexFile.exists()) return emptyList()
        check(indexFile.isFile) { "Artifact index is not a regular file." }
        val root = Json.parseToJsonElement(indexFile.readText()) as? JsonArray
            ?: error("Artifact index must be a JSON array.")
        val seen = mutableSetOf<String>()
        return root.map { item ->
            val obj = item as? JsonObject ?: error("Artifact index entry must be an object.")
            val id = (obj["id"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
                ?: error("Missing artifact id in index.")
            val mediaType = (obj["mediaType"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
                ?: error("Missing artifact mediaType in index.")
            val sizeBytes = (obj["sizeBytes"] as? JsonPrimitive)?.longOrNull
                ?: error("Missing artifact sizeBytes in index.")
            val sha256 = (obj["sha256"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
                ?: error("Missing artifact sha256 in index.")
            val createdAt = (obj["createdAt"] as? JsonPrimitive)?.longOrNull
                ?: error("Missing artifact createdAt in index.")
            val label = (obj["label"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
            check(ID_PATTERN.matches(id) && seen.add(id)) { "Invalid artifact index id." }
            check(MEDIA_TYPE_PATTERN.matches(mediaType)) { "Invalid artifact mediaType in index." }
            check(sizeBytes in 1L..maxArtifactBytes) { "Invalid artifact size in index." }
            check(SHA256_PATTERN.matches(sha256)) { "Invalid artifact checksum in index." }
            ArtifactHandle(id, mediaType, sizeBytes, sha256, createdAt, label)
        }
    }

    private fun resolvePayload(id: String): File {
        val root = directory.canonicalPath + File.separator
        val file = File(directory, "$id.bin")
        check(file.canonicalPath.startsWith(root)) { "Artifact path escapes scope directory." }
        return file
    }

    private fun ensureDirectory() {
        if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) {
            throw IOException("Cannot create artifact directory.")
        }
    }

    private fun writeAtomically(target: File, bytes: ByteArray) {
        ensureDirectory()
        val tmp = File.createTempFile("artifact-", ".tmp", directory)
        try {
            FileOutputStream(tmp).use { output ->
                output.write(bytes)
                output.fd.sync()
            }
            if (!tmp.renameTo(target)) throw IOException("Cannot replace artifact file.")
        } finally {
            tmp.delete()
        }
    }

    private fun authorize(stillAuthorized: () -> Boolean) {
        check(stillAuthorized()) { "Artifact store access is no longer authorized." }
    }

    companion object {
        private const val MAX_LABEL_CHARS = 120
        private val ID_PATTERN = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
        private val SHA256_PATTERN = Regex("[0-9a-f]{64}")
        private val MEDIA_TYPE_PATTERN = Regex("[A-Za-z0-9][A-Za-z0-9!#$&^_.+-]*/[A-Za-z0-9][A-Za-z0-9!#$&^_.+-]*")
        private val locks = Array(64) { Mutex() }

        private fun sha256Hex(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}
