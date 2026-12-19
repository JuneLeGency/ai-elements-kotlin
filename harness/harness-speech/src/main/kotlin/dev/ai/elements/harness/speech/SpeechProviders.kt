package dev.ai.elements.harness.speech

import dev.ai.elements.harness.ProviderCallFailure
import dev.ai.elements.harness.ProviderEndpoint
import dev.ai.elements.harness.ProviderErrorKind
import dev.ai.elements.harness.ProviderHttp
import java.util.Locale
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody

/** Raw encoded audio clip exchanged with speech-to-text and text-to-speech providers. */
class AudioClip(
    val bytes: ByteArray,
    val contentType: String,
    val fileName: String = "audio.wav",
) {
    init {
        require(bytes.isNotEmpty()) { "Audio bytes must not be empty." }
        require(contentType.isNotBlank() && contentType.all { it.code in 32..126 && it != '\r' && it != '\n' }) {
            "Invalid audio contentType."
        }
        require(
            fileName.isNotBlank() &&
                fileName.length <= 128 &&
                fileName.none { it.code !in 32..126 || it in setOf('"', '\\', '/', '\r', '\n') },
        ) {
            "Invalid audio fileName."
        }
    }
}

/** Result returned by a [SpeechToTextProvider]. */
class TranscriptionResult(
    val text: String,
    val language: String? = null,
    val durationSeconds: Double? = null,
)

/** Transcribes an encoded [AudioClip] into plain text. */
interface SpeechToTextProvider {
    suspend fun transcribe(audio: AudioClip, language: String? = null, prompt: String? = null): TranscriptionResult
}

/** Synthesizes spoken audio bytes from plain text. */
interface TextToSpeechProvider {
    suspend fun synthesize(text: String, voice: String? = null, format: String = "mp3", speed: Double? = null): AudioClip
}

/**
 * OpenAI-compatible `/audio/transcriptions` client reusing [ProviderEndpoint] and [ProviderHttp].
 * Works with OpenAI Whisper / `gpt-4o-transcribe`, Groq, LiteLLM, vLLM, and compatible HTTPS servers.
 * Adds no manifest permissions and no new dependencies. Only loopback hosts may opt into HTTP.
 */
class OpenAiTranscription(
    baseUrl: String,
    private val model: String,
    private val apiKey: suspend () -> String = { "" },
    private val providerId: String = "openai-stt",
    allowInsecureLocalhost: Boolean = false,
    client: OkHttpClient? = null,
    private val maxAudioBytes: Long = 26_214_400L,
    private val maxResponseBytes: Long = ProviderHttp.DEFAULT_MAX_RESPONSE_BYTES,
    private val callTimeoutMs: Long = 60_000L,
    private val requireApiKey: Boolean = true,
) : SpeechToTextProvider {
    private val endpoint = ProviderEndpoint.validate(
        url = baseUrl.trimEnd('/') + "/audio/transcriptions",
        allowInsecureLocalhost = allowInsecureLocalhost,
    )
    private val transport = ProviderHttp.newClient(callTimeoutMs = callTimeoutMs, base = client)

    init {
        require(model.isNotBlank() && model == model.trim()) { "Transcription model must not be blank." }
        require(providerId.isNotBlank()) { "providerId must not be blank." }
        require(maxAudioBytes in 1L..52_428_800L) { "maxAudioBytes out of safe range." }
    }

    override suspend fun transcribe(audio: AudioClip, language: String?, prompt: String?): TranscriptionResult {
        require(audio.bytes.size.toLong() <= maxAudioBytes) { "Audio exceeds $maxAudioBytes bytes." }
        val mediaType = audio.contentType.toMediaTypeOrNull()
            ?: throw IllegalArgumentException("Invalid audio contentType.")
        val cleanLang = language?.trim()?.takeIf { it.isNotEmpty() }
        require(cleanLang == null || (cleanLang.length <= 32 && cleanLang.all { it.isLetterOrDigit() || it == '-' || it == '_' })) {
            "Invalid language tag."
        }
        val cleanPrompt = prompt?.trim()?.takeIf { it.isNotEmpty() }
        require(cleanPrompt == null || cleanPrompt.length <= 2_000) { "Prompt exceeds 2000 characters." }

        val key = resolveApiKey(requireApiKey, apiKey, providerId)
        val form = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("model", model)
            .addFormDataPart("response_format", "json")
            .apply {
                if (cleanLang != null) addFormDataPart("language", cleanLang)
                if (cleanPrompt != null) addFormDataPart("prompt", cleanPrompt)
            }
            .addFormDataPart("file", audio.fileName, audio.bytes.toRequestBody(mediaType))
            .build()

        val json = ProviderHttp.postMultipart(
            client = transport,
            providerId = providerId,
            url = endpoint,
            body = form,
            apiKey = key,
            maxResponseBytes = maxResponseBytes,
        )
        val textPrimitive = json["text"] as? JsonPrimitive
            ?: throw ProviderCallFailure(ProviderErrorKind.INVALID_RESPONSE, providerId)
        if (!textPrimitive.isString) {
            throw ProviderCallFailure(ProviderErrorKind.INVALID_RESPONSE, providerId)
        }
        val detectedLang = (json["language"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
        val duration = (json["duration"] as? JsonPrimitive)?.doubleOrNull?.takeIf { it.isFinite() && it >= 0.0 }
        return TranscriptionResult(text = textPrimitive.content, language = detectedLang, durationSeconds = duration)
    }
}

/**
 * OpenAI-compatible `/audio/speech` client reusing [ProviderEndpoint] and [ProviderHttp].
 * Rejects unexpected JSON/HTML responses returned with HTTP 200 so non-audio payloads are never
 * handed to a player. Adds no manifest permissions and no new dependencies.
 */
class OpenAiSpeechSynthesis(
    baseUrl: String,
    private val model: String,
    private val defaultVoice: String = "alloy",
    private val apiKey: suspend () -> String = { "" },
    private val providerId: String = "openai-tts",
    allowInsecureLocalhost: Boolean = false,
    client: OkHttpClient? = null,
    private val maxTextChars: Int = 4_096,
    private val maxAudioBytes: Long = 10_485_760L,
    private val callTimeoutMs: Long = 60_000L,
    private val requireApiKey: Boolean = true,
) : TextToSpeechProvider {
    private val endpoint = ProviderEndpoint.validate(
        url = baseUrl.trimEnd('/') + "/audio/speech",
        allowInsecureLocalhost = allowInsecureLocalhost,
    )
    private val transport = ProviderHttp.newClient(callTimeoutMs = callTimeoutMs, base = client)

    init {
        require(model.isNotBlank() && model == model.trim()) { "Speech model must not be blank." }
        require(defaultVoice.isNotBlank() && defaultVoice == defaultVoice.trim()) { "defaultVoice must not be blank." }
        require(providerId.isNotBlank()) { "providerId must not be blank." }
        require(maxTextChars in 1..16_384) { "maxTextChars out of safe range." }
        require(maxAudioBytes in 1_024L..33_554_432L) { "maxAudioBytes out of safe range." }
    }

    override suspend fun synthesize(text: String, voice: String?, format: String, speed: Double?): AudioClip {
        require(text.isNotBlank() && text.length <= maxTextChars) { "Text must be 1..$maxTextChars characters." }
        val normalizedFormat = format.trim().lowercase(Locale.ROOT)
        val expectedMime = FORMAT_MIME[normalizedFormat]
            ?: throw IllegalArgumentException("Unsupported audio format: $normalizedFormat")
        val selectedVoice = (voice ?: defaultVoice).trim()
        require(selectedVoice.isNotEmpty() && selectedVoice.length <= 128) { "Voice must not be blank." }
        require(speed == null || (speed.isFinite() && speed in 0.25..4.0)) { "Speed must be between 0.25 and 4.0." }

        val key = resolveApiKey(requireApiKey, apiKey, providerId)
        val body = buildJsonObject {
            put("model", model)
            put("input", text)
            put("voice", selectedVoice)
            put("response_format", normalizedFormat)
            if (speed != null) put("speed", speed)
        }
        val response = ProviderHttp.postBytes(
            client = transport,
            providerId = providerId,
            url = endpoint,
            body = body,
            accept = "$expectedMime, audio/*;q=0.8",
            apiKey = key,
            maxResponseBytes = maxAudioBytes,
        )
        if (response.bytes.isEmpty()) {
            throw ProviderCallFailure(ProviderErrorKind.INVALID_RESPONSE, providerId)
        }
        val headerType = response.contentType?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT)
        if (headerType != null && !headerType.startsWith("audio/") && headerType != "application/octet-stream") {
            throw ProviderCallFailure(ProviderErrorKind.INVALID_RESPONSE, providerId)
        }
        val resolvedType = headerType?.takeIf { it.startsWith("audio/") } ?: expectedMime
        return AudioClip(bytes = response.bytes, contentType = resolvedType, fileName = "speech.$normalizedFormat")
    }

    private companion object {
        val FORMAT_MIME = mapOf(
            "mp3" to "audio/mpeg",
            "opus" to "audio/ogg",
            "aac" to "audio/aac",
            "flac" to "audio/flac",
            "wav" to "audio/wav",
            "pcm" to "audio/pcm",
        )
    }
}

private suspend fun resolveApiKey(
    requireApiKey: Boolean,
    apiKey: suspend () -> String,
    providerId: String,
): String? {
    val key = if (requireApiKey) apiKey() else apiKey().takeIf { it.isNotBlank() }
    if (requireApiKey && key.isNullOrBlank()) {
        throw ProviderCallFailure(ProviderErrorKind.AUTHENTICATION, providerId)
    }
    return key
}
