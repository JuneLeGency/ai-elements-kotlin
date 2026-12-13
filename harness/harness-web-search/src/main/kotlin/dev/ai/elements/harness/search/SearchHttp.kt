package dev.ai.elements.harness.search

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

internal class SearchFailure(message: String) : IOException(message)

internal val searchClient by lazy {
    OkHttpClient.Builder()
        .callTimeout(15, TimeUnit.SECONDS)
        .followRedirects(false)
        .retryOnConnectionFailure(false)
        .build()
}

internal suspend fun OkHttpClient.post(url: String, header: String, key: String, body: JsonObject): JsonObject {
    val request = Request.Builder().url(url)
        .credential(header, key)
        .post(body.toString().toRequestBody("application/json".toMediaType()))
        .build()
    return fetch(request)
}

internal fun Request.Builder.credential(header: String, key: String): Request.Builder {
    require(key.isNotBlank() && key.all { it.code in 33..126 }) { "Invalid search key." }
    return header(header, if (header == "Authorization") "Bearer $key" else key)
}

internal suspend fun OkHttpClient.fetch(request: Request): JsonObject =
    suspendCancellableCoroutine { continuation ->
        val call = newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                continuation.resumeWithException(SearchFailure("Search connection failed."))
            }

            override fun onResponse(call: Call, response: Response) {
                val result = try {
                    response.use {
                        if (!it.isSuccessful) throw SearchFailure("Search failed (HTTP ${it.code}).")
                        val input = it.body.source()
                        if (input.request(1_048_577L)) throw SearchFailure("Search response too large.")
                        Json.parseToJsonElement(input.readUtf8()).jsonObject
                    }
                } catch (e: Exception) {
                    continuation.resumeWithException(if (e is SearchFailure) e else SearchFailure("Invalid search response."))
                    return
                }
                continuation.resume(result)
            }
        })
    }
