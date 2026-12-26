package dev.ai.elements.harness.knowledge

import dev.ai.elements.harness.ProviderCallFailure
import dev.ai.elements.harness.ProviderEndpoint
import dev.ai.elements.harness.ProviderErrorKind
import dev.ai.elements.harness.ProviderHttp
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.OkHttpClient

/** Produces fixed-order dense float embeddings for a batch of texts. */
fun interface EmbeddingProvider {
    suspend fun embed(texts: List<String>): List<FloatArray>
}

/** Reorders a bounded pool of authorized [KnowledgeDocument] candidates for a query. */
fun interface RerankProvider {
    /** Reorder [documents] for [query], returning at most [topK] entries from the supplied pool. */
    suspend fun rerank(query: String, documents: List<KnowledgeDocument>, topK: Int): List<KnowledgeDocument>
}

/**
 * OpenAI-compatible `/embeddings` client reusing [ProviderEndpoint] and [ProviderHttp].
 * Works with OpenAI, Ollama (`/v1`), vLLM, LiteLLM, and any compatible HTTPS endpoint.
 * Adds no manifest permissions and no new dependencies. Only loopback hosts may opt into HTTP.
 */
class OpenAiEmbeddings(
    baseUrl: String,
    private val model: String,
    private val apiKey: suspend () -> String = { "" },
    private val providerId: String = "openai-embeddings",
    allowInsecureLocalhost: Boolean = false,
    client: OkHttpClient? = null,
    private val dimensions: Int? = null,
    private val maxBatchSize: Int = 32,
    private val maxTextChars: Int = 8_000,
    private val requireApiKey: Boolean = true,
    private val maxResponseBytes: Long = 4_194_304L,
) : EmbeddingProvider {
    private val endpoint = ProviderEndpoint.validate(
        url = baseUrl.trimEnd('/') + "/embeddings",
        allowInsecureLocalhost = allowInsecureLocalhost,
    )
    private val transport = ProviderHttp.newClient(base = client)

    init {
        require(model.isNotBlank() && model == model.trim()) { "Embedding model must not be blank." }
        require(providerId.isNotBlank()) { "providerId must not be blank." }
        require(dimensions == null || dimensions > 0) { "dimensions must be positive." }
        require(maxBatchSize in 1..256 && maxTextChars in 64..65_536)
    }

    override suspend fun embed(texts: List<String>): List<FloatArray> {
        if (texts.isEmpty()) return emptyList()
        require(texts.all { it.isNotBlank() && it.length <= maxTextChars }) {
            "Each text must be 1..$maxTextChars characters."
        }
        val key = if (requireApiKey) apiKey() else apiKey().takeIf { it.isNotBlank() }
        if (requireApiKey && key.isNullOrBlank()) {
            throw ProviderCallFailure(ProviderErrorKind.AUTHENTICATION, providerId)
        }
        val all = mutableListOf<FloatArray>()
        var expectedDims: Int? = null
        for (batch in texts.chunked(maxBatchSize)) {
            val body = buildJsonObject {
                put("model", model)
                putJsonArray("input") { batch.forEach(::add) }
                if (dimensions != null) put("dimensions", dimensions)
            }
            val json = ProviderHttp.postJson(
                client = transport,
                providerId = providerId,
                url = endpoint,
                body = body,
                apiKey = key,
                maxResponseBytes = maxResponseBytes,
            )
            val data = (json["data"] as? JsonArray)
                ?: throw ProviderCallFailure(ProviderErrorKind.INVALID_RESPONSE, providerId)
            if (data.size != batch.size) {
                throw ProviderCallFailure(ProviderErrorKind.INVALID_RESPONSE, providerId)
            }
            val indexed = Array<FloatArray?>(batch.size) { null }
            for (item in data) {
                val obj = item as? JsonObject ?: throw ProviderCallFailure(ProviderErrorKind.INVALID_RESPONSE, providerId)
                val idx = (obj["index"] as? JsonPrimitive)?.intOrNull
                    ?: throw ProviderCallFailure(ProviderErrorKind.INVALID_RESPONSE, providerId)
                if (idx !in indexed.indices || indexed[idx] != null) {
                    throw ProviderCallFailure(ProviderErrorKind.INVALID_RESPONSE, providerId)
                }
                val rawVec = obj["embedding"] as? JsonArray
                    ?: throw ProviderCallFailure(ProviderErrorKind.INVALID_RESPONSE, providerId)
                if (rawVec.isEmpty()) throw ProviderCallFailure(ProviderErrorKind.INVALID_RESPONSE, providerId)
                val vector = FloatArray(rawVec.size) { i ->
                    val value = (rawVec[i] as? JsonPrimitive)?.floatOrNull
                        ?: throw ProviderCallFailure(ProviderErrorKind.INVALID_RESPONSE, providerId)
                    if (!value.isFinite()) throw ProviderCallFailure(ProviderErrorKind.INVALID_RESPONSE, providerId)
                    value
                }
                if (expectedDims == null) expectedDims = vector.size
                if (vector.size != expectedDims) throw ProviderCallFailure(ProviderErrorKind.INVALID_RESPONSE, providerId)
                indexed[idx] = vector
            }
            indexed.forEach { vec ->
                all += vec ?: throw ProviderCallFailure(ProviderErrorKind.INVALID_RESPONSE, providerId)
            }
        }
        return all
    }
}

/**
 * Pure-Kotlin exact cosine-similarity retriever over an immutable, scope-bound document set.
 * Keeps zero vector-database or native dependencies. Supply one instance per access scope.
 * Pass [precomputed] vectors when embeddings are persisted externally by the host; otherwise
 * documents are embedded lazily once under a mutex on the first query.
 */
class VectorKnowledge(
    documents: List<KnowledgeDocument>,
    private val embedder: EmbeddingProvider,
    precomputed: List<FloatArray>? = null,
) : KnowledgeProvider {
    private val docs = documents.toList()
    private val mutex = Mutex()
    private var indexed: List<FloatArray>? = precomputed?.map { it.copyOf() }

    init {
        if (indexed != null) {
            require(indexed!!.size == docs.size) { "precomputed vector count must match documents." }
            validateUniform(indexed!!)
        }
    }

    override suspend fun search(query: String, limit: Int) = retrieve(query, limit) {}

    /**
     * Opt into local lexical lookup over these exact documents after an explicit provider rejection.
     * Create a wrapper per approved scope. Once switched it stays local for its lifetime. The host
     * must check provider identity, billing and permission to use the alternate retrieval method.
     * No automatic retry of embeddings. This does not authorize external reranking or delivery.
     */
    fun withLocalFallback(
        stillAuthorized: () -> Boolean,
        allowLocal: (ProviderCallFailure) -> Boolean,
    ): KnowledgeProvider {
        val route = Mutex()
        var local: LocalKnowledge? = null
        fun allowed(decide: () -> Boolean): Boolean = try {
            decide()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
        fun authorized() {
            if (!allowed(stillAuthorized)) throw ProviderCallFailure(ProviderErrorKind.PERMISSION_DENIED, null)
        }
        return KnowledgeProvider { query, limit ->
            withContext(Dispatchers.Default) {
                route.withLock {
                    ensureActive()
                    authorized()
                    val current = local
                    val hits = if (current != null) current.search(query, limit) else try {
                        retrieve(query, limit, ::authorized)
                    } catch (failure: ProviderCallFailure) {
                        ensureActive()
                        authorized()
                        val rejected = when (failure.kind) {
                            ProviderErrorKind.RATE_LIMITED -> failure.httpStatus == 429
                            ProviderErrorKind.UPSTREAM -> failure.httpStatus == 503
                            ProviderErrorKind.QUOTA_EXHAUSTED -> failure.httpStatus == 402
                            else -> false
                        }
                        if (!rejected || failure.providerId.isNullOrBlank() || !allowed { allowLocal(failure) }) throw failure
                        ensureActive()
                        authorized()
                        LocalKnowledge(docs).also { local = it }.search(query, limit)
                    }
                    ensureActive()
                    authorized()
                    hits
                }
            }
        }
    }

    private suspend fun retrieve(query: String, limit: Int, authorize: () -> Unit): List<KnowledgeDocument> =
        withContext(Dispatchers.Default) {
            require(query.isNotBlank() && query.length <= 400 && limit in 1..20)
            if (docs.isEmpty()) return@withContext emptyList()
            val vectors = mutex.withLock {
                authorize()
                indexed ?: embedder.embed(docs.map { listOf(it.title, it.text).filter(String::isNotBlank).joinToString("\n") })
                    .also { built ->
                        require(built.size == docs.size) { "Embedding count mismatch." }
                        validateUniform(built)
                        indexed = built.map { it.copyOf() }
                    }
            }
            ensureActive()
            authorize()
            val queryVec = embedder.embed(listOf(query)).singleOrNull()
                ?: error("Embedding provider returned no query vector.")
            require(queryVec.isNotEmpty() && queryVec.size == vectors.first().size && queryVec.all(Float::isFinite)) {
                "Query embedding dimension mismatch or non-finite values."
            }
            val queryNorm = norm(queryVec)
            if (queryNorm == 0.0) return@withContext emptyList()

            val scored = mutableListOf<Pair<Double, Int>>()
            for ((index, vector) in vectors.withIndex()) {
                ensureActive()
                val docNorm = norm(vector)
                if (docNorm == 0.0 || !docNorm.isFinite()) continue
                var dot = 0.0
                for (d in vector.indices) dot += queryVec[d].toDouble() * vector[d].toDouble()
                val score = dot / (queryNorm * docNorm)
                if (score.isFinite()) scored += score to index
            }
            scored.sortedWith(compareByDescending<Pair<Double, Int>> { it.first }.thenBy { it.second })
                .take(limit)
                .map { docs[it.second] }
        }

    private fun validateUniform(vectors: List<FloatArray>) {
        if (vectors.isEmpty()) return
        val dims = vectors.first().size
        require(dims > 0 && vectors.all { it.size == dims && it.all(Float::isFinite) }) {
            "All embeddings must be non-empty, finite, and share the same dimension."
        }
    }

    private fun norm(vector: FloatArray): Double {
        var sum = 0.0
        for (v in vector) sum += v.toDouble() * v.toDouble()
        return sqrt(sum)
    }
}

/**
 * Standard `/rerank` REST client (Cohere v1/v2, Jina, vLLM, LiteLLM, SiliconFlow, Qwen3-Reranker).
 * Reuses [ProviderEndpoint] and [ProviderHttp]. Rejects out-of-range indices, duplicate indices,
 * and non-finite scores so a reranker response cannot inject passages or silently misrank results.
 * Adds no manifest permissions and no new dependencies; only loopback hosts may opt into HTTP.
 */
class HttpReranker(
    baseUrl: String,
    private val model: String,
    private val apiKey: suspend () -> String = { "" },
    private val providerId: String = "http-reranker",
    allowInsecureLocalhost: Boolean = false,
    client: OkHttpClient? = null,
    private val path: String = "/rerank",
    private val maxDocChars: Int = 4_000,
    private val maxResponseBytes: Long = ProviderHttp.DEFAULT_MAX_RESPONSE_BYTES,
    private val requireApiKey: Boolean = true,
) : RerankProvider {
    private val endpoint = run {
        require(path.startsWith("/") && path.none { it == '?' || it == '#' || it.isWhitespace() }) {
            "Invalid rerank path."
        }
        ProviderEndpoint.validate(
            url = baseUrl.trimEnd('/') + path,
            allowInsecureLocalhost = allowInsecureLocalhost,
        )
    }
    private val transport = ProviderHttp.newClient(base = client)

    init {
        require(model.isNotBlank() && model == model.trim()) { "Rerank model must not be blank." }
        require(providerId.isNotBlank()) { "providerId must not be blank." }
        require(maxDocChars in 64..32_768) { "maxDocChars out of safe range." }
    }

    override suspend fun rerank(query: String, documents: List<KnowledgeDocument>, topK: Int): List<KnowledgeDocument> {
        require(query.isNotBlank() && query.length <= 400 && topK in 1..20)
        if (documents.size <= 1) return documents.take(topK)
        val key = if (requireApiKey) apiKey() else apiKey().takeIf { it.isNotBlank() }
        if (requireApiKey && key.isNullOrBlank()) {
            throw ProviderCallFailure(ProviderErrorKind.AUTHENTICATION, providerId)
        }
        val body = buildJsonObject {
            put("model", model)
            put("query", query)
            put("top_n", topK.coerceAtMost(documents.size))
            putJsonArray("documents") {
                documents.forEach { doc ->
                    val text = listOf(doc.title, doc.text).filter(String::isNotBlank).joinToString("\n").take(maxDocChars)
                    add(text)
                }
            }
        }
        val json = ProviderHttp.postJson(
            client = transport,
            providerId = providerId,
            url = endpoint,
            body = body,
            apiKey = key,
            maxResponseBytes = maxResponseBytes,
        )
        val results = (json["results"] as? JsonArray)
            ?: throw ProviderCallFailure(ProviderErrorKind.INVALID_RESPONSE, providerId)
        val seen = mutableSetOf<Int>()
        val scored = mutableListOf<Pair<Double, Int>>()
        for (item in results) {
            val obj = item as? JsonObject
                ?: throw ProviderCallFailure(ProviderErrorKind.INVALID_RESPONSE, providerId)
            val idx = (obj["index"] as? JsonPrimitive)?.intOrNull
                ?: throw ProviderCallFailure(ProviderErrorKind.INVALID_RESPONSE, providerId)
            if (idx !in documents.indices || !seen.add(idx)) {
                throw ProviderCallFailure(ProviderErrorKind.INVALID_RESPONSE, providerId)
            }
            val score = (obj["relevance_score"] as? JsonPrimitive)?.doubleOrNull
                ?: throw ProviderCallFailure(ProviderErrorKind.INVALID_RESPONSE, providerId)
            if (!score.isFinite()) {
                throw ProviderCallFailure(ProviderErrorKind.INVALID_RESPONSE, providerId)
            }
            scored += score to idx
        }
        return scored.sortedWith(compareByDescending<Pair<Double, Int>> { it.first }.thenBy { it.second })
            .take(topK)
            .map { documents[it.second] }
    }
}

/**
 * Wrap any [KnowledgeProvider] with a [RerankProvider].
 * Pulls up to `min(limit * candidateMultiplier, 20)` authorized candidates, asks [reranker]
 * to rank them, and drops any item not present in the original authorized candidate list so
 * a reranker cannot inject unauthorized or fabricated passages.
 */
fun KnowledgeProvider.withRerank(
    reranker: RerankProvider,
    candidateMultiplier: Int = 3,
): KnowledgeProvider {
    require(candidateMultiplier in 1..10) { "candidateMultiplier must be 1..10." }
    val origin = this
    return KnowledgeProvider { query, limit ->
        require(query.isNotBlank() && query.length <= 400 && limit in 1..20)
        val poolSize = (limit * candidateMultiplier).coerceAtMost(20)
        val candidates = origin.search(query, poolSize)
        if (candidates.size <= 1) return@KnowledgeProvider candidates.take(limit)
        val allowed = candidates.mapTo(linkedSetOf()) { Triple(it.title, it.text, it.url) }
        val ranked = reranker.rerank(query, candidates, limit)
        val seen = mutableSetOf<Triple<String, String, String?>>()
        ranked.filter { doc ->
            val key = Triple(doc.title, doc.text, doc.url)
            key in allowed && seen.add(key)
        }.take(limit)
    }
}
