package dev.ai.elements.harness.search

import java.io.IOException
import java.io.InterruptedIOException
import java.time.Duration
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

internal val searchClient by lazy {
    OkHttpClient.Builder()
        .callTimeout(15, TimeUnit.SECONDS)
        .followRedirects(false)
        .retryOnConnectionFailure(false)
        // Stop before OkHttp's follow-up logic, including 503 with Retry-After: 0.
        .addNetworkInterceptor { chain ->
            val response = chain.proceed(chain.request())
            if (!response.isSuccessful) response.use { throw it.failure(it.request.tag(String::class.java) ?: "unknown") }
            response
        }
        .build()
}

internal suspend fun OkHttpClient.post(
    provider: String, url: String, header: String, key: String, body: JsonObject,
): SearchResponse {
    val request = Request.Builder().url(url)
        .credential(provider, header, key)
        .post(body.toString().toRequestBody("application/json".toMediaType()))
        .build()
    return fetch(provider, request)
}

internal fun Request.Builder.credential(provider: String, header: String, key: String): Request.Builder {
    if (key.isBlank() || key.any { it.code !in 33..126 }) throw SearchFailure(SearchError.AUTHENTICATION, provider)
    return header(header, if (header == "Authorization") "Bearer $key" else key)
}

private fun Response.failure(provider: String) =
    SearchFailure(classify(provider, code), provider, code, retryDelay(header("Retry-After"), Instant.now()))

internal suspend fun OkHttpClient.fetch(provider: String, request: Request): SearchResponse =
    suspendCancellableCoroutine { continuation ->
        val call = newCall(request.newBuilder().tag(String::class.java, provider).build())
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            // Never forward a transport exception, suppressed exceptions, server text or JSON parser context.
            private fun fail(e: Exception, status: Int? = null) {
                val failure = when (e) {
                    is SearchFailure -> SearchFailure(e.kind, provider, e.httpStatus, e.retryAfter)
                    is InterruptedIOException -> SearchFailure(SearchError.TIMEOUT, provider, status)
                    is IOException -> SearchFailure(SearchError.NETWORK, provider, status)
                    else -> SearchFailure(SearchError.INVALID_RESPONSE, provider, status)
                }
                continuation.resumeWithException(failure)
            }

            override fun onFailure(call: Call, e: IOException) = fail(e)

            override fun onResponse(call: Call, response: Response) {
                val result = try {
                    response.use {
                        if (!it.isSuccessful) throw it.failure(provider)
                        val input = it.body.source()
                        if (input.request(1_048_577L)) throw SearchFailure(SearchError.RESPONSE_TOO_LARGE, provider, it.code)
                        val json = Json.parseToJsonElement(input.readUtf8()).jsonObject
                        val now = Instant.now()
                        SearchResponse(json, provider, now.toString(), it.code, retryDelay(it.header("Retry-After"), now))
                    }
                } catch (e: Exception) {
                    fail(e, response.code)
                    return
                }
                continuation.resume(result)
            }
        })
    }

/** One retrieval time for the whole response, including records without a publication date. */
internal class SearchResponse(
    private val body: JsonObject,
    val provider: String,
    val retrievedAt: String,
    private val status: Int,
    private val retryAfter: Duration?,
) {
    init {
        // Do not treat an explicit error with an empty result array as a successful search.
        // Bocha supplies its own structured business code.
        if (provider != "bocha" && body["error"]?.let { it != JsonNull } == true) fail(SearchError.UNKNOWN)
    }

    operator fun get(key: String) = body[key]
    fun text(key: String) = body.text(key)

    fun fail(kind: SearchError = SearchError.INVALID_RESPONSE): Nothing =
        throw SearchFailure(kind, provider, status, retryAfter)

    fun references(hits: List<SearchItem>, limit: Int) = hits.bounded(limit).map {
        it.withMetadata(providerId = provider, retrievedAt = retrievedAt)
    }
}
