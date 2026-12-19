package dev.ai.elements.harness

import java.util.Locale
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient

/** One image returned by an [ImageGenerationProvider], carrying decoded bytes and/or a validated URL. */
class GeneratedImage(
    val bytes: ByteArray? = null,
    val url: String? = null,
    val mediaType: String = "image/png",
    val revisedPrompt: String? = null,
) {
    init {
        require((bytes != null && bytes.isNotEmpty()) || !url.isNullOrBlank()) {
            "GeneratedImage must contain non-empty bytes or a URL."
        }
        require(mediaType.isNotBlank() && mediaType.all { it.code in 32..126 && it != '\r' && it != '\n' }) {
            "Invalid image mediaType."
        }
    }
}

/** Generates images from a text prompt. Storage and retention belong to the host application. */
interface ImageGenerationProvider {
    suspend fun generate(
        prompt: String,
        size: String? = null,
        count: Int = 1,
        format: String = "b64_json",
    ): List<GeneratedImage>
}

/**
 * OpenAI-compatible `/images/generations` client reusing [ProviderEndpoint] and [ProviderHttp].
 * Supports `b64_json` (decoded in memory with a strict byte cap) and `url` (validated for HTTPS
 * without embedded credentials; loopback HTTP requires [allowInsecureLocalhost]).
 * Adds no manifest permissions and no new dependencies.
 */
class OpenAiImageGeneration(
    baseUrl: String,
    private val model: String,
    private val apiKey: suspend () -> String = { "" },
    private val providerId: String = "openai-images",
    private val allowInsecureLocalhost: Boolean = false,
    client: OkHttpClient? = null,
    private val maxPromptChars: Int = 4_000,
    private val maxCount: Int = 4,
    private val maxImageBytes: Long = 8_388_608L,
    private val maxResponseBytes: Long = 12_582_880L,
    private val callTimeoutMs: Long = 60_000L,
    private val requireApiKey: Boolean = true,
    private val sendResponseFormat: Boolean = true,
) : ImageGenerationProvider {
    private val endpoint = ProviderEndpoint.validate(
        url = baseUrl.trimEnd('/') + "/images/generations",
        allowInsecureLocalhost = allowInsecureLocalhost,
    )
    private val transport = ProviderHttp.newClient(callTimeoutMs = callTimeoutMs, base = client)

    init {
        require(model.isNotBlank() && model == model.trim()) { "Image model must not be blank." }
        require(providerId.isNotBlank()) { "providerId must not be blank." }
        require(maxPromptChars in 1..16_384) { "maxPromptChars out of safe range." }
        require(maxCount in 1..10) { "maxCount must be 1..10." }
        require(maxImageBytes in 1_024L..16_777_216L) { "maxImageBytes out of safe range." }
        require(maxResponseBytes in 1_024L..16_777_216L) { "maxResponseBytes out of safe range." }
    }

    @OptIn(ExperimentalEncodingApi::class)
    override suspend fun generate(
        prompt: String,
        size: String?,
        count: Int,
        format: String,
    ): List<GeneratedImage> {
        require(prompt.isNotBlank() && prompt.length <= maxPromptChars) {
            "Prompt must be 1..$maxPromptChars characters."
        }
        require(count in 1..maxCount) { "count must be 1..$maxCount." }
        val normalizedFormat = format.trim().lowercase(Locale.ROOT)
        require(normalizedFormat == "b64_json" || normalizedFormat == "url") {
            "Unsupported image response format: $normalizedFormat"
        }
        val cleanSize = size?.trim()?.takeIf { it.isNotEmpty() }
        require(cleanSize == null || SIZE_PATTERN.matches(cleanSize)) { "Invalid image size." }

        val key = if (requireApiKey) apiKey() else apiKey().takeIf { it.isNotBlank() }
        if (requireApiKey && key.isNullOrBlank()) {
            throw ProviderCallFailure(ProviderErrorKind.AUTHENTICATION, providerId)
        }
        val body = buildJsonObject {
            put("model", model)
            put("prompt", prompt)
            put("n", count)
            if (cleanSize != null) put("size", cleanSize)
            if (sendResponseFormat) put("response_format", normalizedFormat)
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
        if (data.isEmpty() || data.size > count) {
            throw ProviderCallFailure(ProviderErrorKind.INVALID_RESPONSE, providerId)
        }
        val mediaType = resolveMediaType((json["output_format"] as? JsonPrimitive)?.contentOrNull)
        return data.map { element ->
            val obj = element as? JsonObject
                ?: throw ProviderCallFailure(ProviderErrorKind.INVALID_RESPONSE, providerId)
            val revised = (obj["revised_prompt"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
            val b64 = (obj["b64_json"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
            val rawUrl = (obj["url"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
            when {
                b64 != null -> {
                    val bytes = try {
                        Base64.Default.decode(b64)
                    } catch (_: IllegalArgumentException) {
                        throw ProviderCallFailure(ProviderErrorKind.INVALID_RESPONSE, providerId)
                    }
                    if (bytes.isEmpty()) {
                        throw ProviderCallFailure(ProviderErrorKind.INVALID_RESPONSE, providerId)
                    }
                    if (bytes.size.toLong() > maxImageBytes) {
                        throw ProviderCallFailure(ProviderErrorKind.RESPONSE_TOO_LARGE, providerId)
                    }
                    GeneratedImage(bytes = bytes, mediaType = mediaType, revisedPrompt = revised)
                }
                rawUrl != null -> {
                    val safeUrl = validateImageUrl(rawUrl)
                    GeneratedImage(url = safeUrl, mediaType = mediaType, revisedPrompt = revised)
                }
                else -> throw ProviderCallFailure(ProviderErrorKind.INVALID_RESPONSE, providerId)
            }
        }
    }

    private fun validateImageUrl(rawUrl: String): String {
        val parsed = rawUrl.trim().toHttpUrlOrNull()
            ?: throw ProviderCallFailure(ProviderErrorKind.INVALID_RESPONSE, providerId)
        val scheme = parsed.scheme.lowercase(Locale.ROOT)
        val loopback = allowInsecureLocalhost && scheme == "http" && parsed.host.lowercase(Locale.ROOT) in LOOPBACK_HOSTS
        if (scheme != "https" && !loopback) {
            throw ProviderCallFailure(ProviderErrorKind.INVALID_RESPONSE, providerId)
        }
        if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) {
            throw ProviderCallFailure(ProviderErrorKind.INVALID_RESPONSE, providerId)
        }
        return parsed.toString()
    }

    private fun resolveMediaType(outputFormat: String?): String = when (outputFormat?.trim()?.lowercase(Locale.ROOT)) {
        "jpeg", "jpg" -> "image/jpeg"
        "webp" -> "image/webp"
        else -> "image/png"
    }

    private companion object {
        val SIZE_PATTERN = Regex("""\d{2,5}x\d{2,5}""")
        val LOOPBACK_HOSTS = setOf("127.0.0.1", "localhost", "::1")
    }
}
