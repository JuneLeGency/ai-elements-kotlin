package dev.ai.elements.harness

import java.io.IOException
import java.io.InterruptedIOException
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

/**
 * Stable, payload-free error categories shared across optional harness capability providers.
 * Derived from the C/D review of search, web fetch, and model routing clients.
 */
enum class ProviderErrorKind(val summary: String, val retryable: Boolean?) {
    AUTHENTICATION("Provider authentication failed.", false),
    PERMISSION_DENIED("Provider access denied.", false),
    QUOTA_EXHAUSTED("Provider quota exhausted.", false),
    RATE_LIMITED("Provider rate limited. Try later.", true),
    TIMEOUT("Provider timed out.", true),
    NETWORK("Provider connection failed.", true),
    INVALID_REQUEST("Invalid provider request.", false),
    INVALID_RESPONSE("Invalid provider response.", null),
    RESPONSE_TOO_LARGE("Provider response too large.", false),
    UPSTREAM("Provider service unavailable.", true),
    UNSUPPORTED("Provider option unsupported.", false),
    UNKNOWN("Provider failed. Check settings.", null),
}

/**
 * Sanitized failure from a capability provider. Never carries server response text,
 * headers, credentials, or underlying transport/JSON parser messages.
 * [retryAfterMs] is advisory only and never authorizes automatic replay.
 */
class ProviderCallFailure(
    val kind: ProviderErrorKind,
    val providerId: String?,
    val httpStatus: Int? = null,
    val retryAfterMs: Long? = null,
) : IOException(kind.summary) {
    val retryable: Boolean? get() = kind.retryable
}

/** Shared endpoint, credential-header, and HTTP status helpers for capability providers. */
object ProviderEndpoint {
    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    private val LOOPBACK_HOSTS = setOf("127.0.0.1", "localhost", "::1")

    /**
     * Validate a base or target endpoint URL: requires an HTTP(S) scheme, a non-empty host,
     * and rejects embedded credentials, query strings, and fragments. Requires HTTPS unless
     * [allowInsecureLocalhost] is true and the host is a loopback address.
     */
    fun validate(url: String, allowInsecureLocalhost: Boolean = false): HttpUrl {
        val parsed = url.trim().toHttpUrlOrNull()
            ?: throw IllegalArgumentException("Invalid provider endpoint URL.")
        val scheme = parsed.scheme.lowercase(Locale.ROOT)
        val loopback = allowInsecureLocalhost && scheme == "http" && parsed.host.lowercase(Locale.ROOT) in LOOPBACK_HOSTS
        require(scheme == "https" || loopback) { "Provider endpoint must use HTTPS." }
        require(parsed.username.isEmpty() && parsed.password.isEmpty()) { "Provider endpoint must not include credentials." }
        require(parsed.query == null && parsed.fragment == null) { "Provider endpoint must not include a query or fragment." }
        return parsed
    }

    /**
     * Format a credential header safely, rejecting blank or non-printable-ASCII keys.
     * Uses `Bearer <key>` when [headerName] is `Authorization`.
     */
    fun credentialHeader(
        providerId: String,
        apiKey: String,
        headerName: String = "Authorization",
    ): Pair<String, String> {
        require(headerName.isNotBlank() && headerName.all { it.code in 33..126 && it != ':' }) {
            "Invalid credential header name."
        }
        if (apiKey.isBlank() || apiKey.any { it.code !in 33..126 }) {
            throw ProviderCallFailure(ProviderErrorKind.AUTHENTICATION, providerId)
        }
        val value = if (headerName.equals("Authorization", ignoreCase = true)) "Bearer $apiKey" else apiKey
        return headerName to value
    }

    /** Standard RFC 9110 classification shared by capability providers. */
    fun classifyHttp(code: Int): ProviderErrorKind = when (code) {
        401 -> ProviderErrorKind.AUTHENTICATION
        402 -> ProviderErrorKind.QUOTA_EXHAUSTED
        403 -> ProviderErrorKind.PERMISSION_DENIED
        429 -> ProviderErrorKind.RATE_LIMITED
        408, 504 -> ProviderErrorKind.TIMEOUT
        501 -> ProviderErrorKind.UNSUPPORTED
        in 500..599 -> ProviderErrorKind.UPSTREAM
        400, 404, 405, 413, 414, 415, 422 -> ProviderErrorKind.INVALID_REQUEST
        else -> ProviderErrorKind.UNKNOWN
    }

    /**
     * Parse an RFC 9110 §10.2.3 `Retry-After` header into non-negative milliseconds.
     * Returns `null` for missing or unusable values. Compatible with Android API 24+.
     */
    fun parseRetryAfterMs(header: String?, nowMs: Long): Long? {
        val value = header?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (value.all { it in '0'..'9' }) {
            val seconds = value.toLongOrNull() ?: return null
            return if (seconds > Long.MAX_VALUE / 1_000L) null else seconds * 1_000L
        }
        return try {
            val format = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US).apply {
                isLenient = false
                timeZone = TimeZone.getTimeZone("GMT")
            }
            val target = format.parse(value)?.time ?: return null
            (target - nowMs).coerceAtLeast(0L)
        } catch (_: Exception) {
            null
        }
    }

    internal fun jsonMediaType() = JSON_MEDIA
}

/** Bounded raw binary response from a capability provider HTTP call. */
class ProviderBinaryResponse(
    val bytes: ByteArray,
    val contentType: String?,
)

/** Shared cancellable, no-redirect, no-retry, size-bounded HTTP transport for capability providers. */
object ProviderHttp {
    const val DEFAULT_TIMEOUT_MS = 15_000L
    const val DEFAULT_MAX_RESPONSE_BYTES = 1_048_576L
    private const val MAX_JSON_RESPONSE_BYTES = 16_777_216L
    private const val MAX_BINARY_RESPONSE_BYTES = 33_554_432L

    /** Build an [OkHttpClient] enforcing timeouts and disabling redirects and automatic retries. */
    fun newClient(callTimeoutMs: Long = DEFAULT_TIMEOUT_MS, base: OkHttpClient? = null): OkHttpClient {
        require(callTimeoutMs > 0) { "callTimeoutMs must be positive." }
        return (base?.newBuilder() ?: OkHttpClient.Builder())
            .callTimeout(callTimeoutMs, TimeUnit.MILLISECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .build()
    }

    /**
     * Send one JSON POST request and decode a bounded JSON object response.
     * Cancelling the calling coroutine cancels the HTTP call immediately.
     */
    suspend fun postJson(
        client: OkHttpClient,
        providerId: String,
        url: HttpUrl,
        body: JsonObject,
        headerName: String = "Authorization",
        apiKey: String? = null,
        maxResponseBytes: Long = DEFAULT_MAX_RESPONSE_BYTES,
        nowMs: () -> Long = { System.currentTimeMillis() },
    ): JsonObject {
        require(maxResponseBytes in 1_024L..MAX_JSON_RESPONSE_BYTES) { "maxResponseBytes out of safe range." }
        val request = buildPostRequest(
            providerId = providerId,
            url = url,
            body = body.toString().toRequestBody(ProviderEndpoint.jsonMediaType()),
            accept = "application/json",
            headerName = headerName,
            apiKey = apiKey,
        )
        return decodeJsonObject(providerId, execute(client, providerId, request, maxResponseBytes, nowMs))
    }

    /**
     * Send one JSON POST request and return a bounded raw binary response (for example, TTS audio).
     * Cancelling the calling coroutine cancels the HTTP call immediately.
     */
    suspend fun postBytes(
        client: OkHttpClient,
        providerId: String,
        url: HttpUrl,
        body: JsonObject,
        accept: String = "*/*",
        headerName: String = "Authorization",
        apiKey: String? = null,
        maxResponseBytes: Long = DEFAULT_MAX_RESPONSE_BYTES,
        nowMs: () -> Long = { System.currentTimeMillis() },
    ): ProviderBinaryResponse {
        require(maxResponseBytes in 1_024L..MAX_BINARY_RESPONSE_BYTES) { "maxResponseBytes out of safe range." }
        require(accept.isNotBlank() && accept.all { it.code in 32..126 }) { "Invalid Accept header." }
        val request = buildPostRequest(
            providerId = providerId,
            url = url,
            body = body.toString().toRequestBody(ProviderEndpoint.jsonMediaType()),
            accept = accept,
            headerName = headerName,
            apiKey = apiKey,
        )
        return execute(client, providerId, request, maxResponseBytes, nowMs)
    }

    /**
     * Send one multipart/binary POST request and decode a bounded JSON object response
     * (for example, audio transcription or document OCR).
     * Cancelling the calling coroutine cancels the HTTP call immediately.
     */
    suspend fun postMultipart(
        client: OkHttpClient,
        providerId: String,
        url: HttpUrl,
        body: RequestBody,
        headerName: String = "Authorization",
        apiKey: String? = null,
        maxResponseBytes: Long = DEFAULT_MAX_RESPONSE_BYTES,
        nowMs: () -> Long = { System.currentTimeMillis() },
    ): JsonObject {
        require(maxResponseBytes in 1_024L..MAX_JSON_RESPONSE_BYTES) { "maxResponseBytes out of safe range." }
        val request = buildPostRequest(
            providerId = providerId,
            url = url,
            body = body,
            accept = "application/json",
            headerName = headerName,
            apiKey = apiKey,
        )
        return decodeJsonObject(providerId, execute(client, providerId, request, maxResponseBytes, nowMs))
    }

    private fun buildPostRequest(
        providerId: String,
        url: HttpUrl,
        body: RequestBody,
        accept: String,
        headerName: String,
        apiKey: String?,
    ): Request {
        val builder = Request.Builder()
            .url(url)
            .header("Accept", accept)
            .post(body)
        if (apiKey != null) {
            val (name, value) = ProviderEndpoint.credentialHeader(providerId, apiKey, headerName)
            builder.header(name, value)
        }
        return builder.build()
    }

    private fun decodeJsonObject(providerId: String, response: ProviderBinaryResponse): JsonObject = try {
        Json.parseToJsonElement(response.bytes.toString(Charsets.UTF_8)).jsonObject
    } catch (_: Exception) {
        throw ProviderCallFailure(ProviderErrorKind.INVALID_RESPONSE, providerId)
    }

    private suspend fun execute(
        client: OkHttpClient,
        providerId: String,
        request: Request,
        maxResponseBytes: Long,
        nowMs: () -> Long,
    ): ProviderBinaryResponse = suspendCancellableCoroutine { continuation ->
        val call = client.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            private fun fail(error: Exception, status: Int? = null) {
                val sanitized = when (error) {
                    is ProviderCallFailure -> error
                    is InterruptedIOException -> ProviderCallFailure(ProviderErrorKind.TIMEOUT, providerId, status)
                    is IOException -> ProviderCallFailure(ProviderErrorKind.NETWORK, providerId, status)
                    else -> ProviderCallFailure(ProviderErrorKind.INVALID_RESPONSE, providerId, status)
                }
                continuation.resumeWithException(sanitized)
            }

            override fun onFailure(call: Call, e: IOException) = fail(e)

            override fun onResponse(call: Call, response: Response) {
                val result = try {
                    response.use { res ->
                        if (!res.isSuccessful) {
                            val delay = ProviderEndpoint.parseRetryAfterMs(res.header("Retry-After"), nowMs())
                            throw ProviderCallFailure(ProviderEndpoint.classifyHttp(res.code), providerId, res.code, delay)
                        }
                        val source = res.body.source()
                        if (source.request(maxResponseBytes + 1L)) {
                            throw ProviderCallFailure(ProviderErrorKind.RESPONSE_TOO_LARGE, providerId, res.code)
                        }
                        ProviderBinaryResponse(source.readByteArray(), res.header("Content-Type"))
                    }
                } catch (e: Exception) {
                    fail(e, response.code)
                    return
                }
                continuation.resume(result)
            }
        })
    }
}
