package dev.ai.elements.harness.speech

import dev.ai.elements.harness.ProviderCallFailure
import dev.ai.elements.harness.ProviderErrorKind
import java.net.InetAddress
import java.net.ServerSocket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechProvidersTest {
    private data class Captured(val path: String, val auth: String?, val contentType: String?, val body: ByteArray)

    @Test fun transcriptionUploadsMultipartParsesOptionalFieldsAndValidatesInputs() = runBlocking<Unit> {
        ServerSocket(0, 6, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 5_000
            val base = "http://127.0.0.1:${server.localPort}/v1"
            val captured = mutableListOf<Captured>()
            val job = async(Dispatchers.IO) {
                captured += serve(server, "200 OK", "application/json", """{"text":"Hello world","language":"en","duration":1.5}""".toByteArray())
                captured += serve(server, "200 OK", "application/json", """{"text":"No key needed"}""".toByteArray())
                captured += serve(server, "200 OK", "application/json", """{"text":123}""".toByteArray())
                captured += serve(server, "401 Unauthorized", "application/json", """{"error":"stt-secret-key"}""".toByteArray())
            }

            val stt = OpenAiTranscription(base, "whisper-1", apiKey = { "sk-stt" }, allowInsecureLocalhost = true)
            val clip = AudioClip(byteArrayOf(1, 2, 3, 4), "audio/wav", "sample.wav")
            val result = stt.transcribe(clip, language = "en", prompt = "AI Elements")
            assertEquals("Hello world", result.text)
            assertEquals("en", result.language)
            assertEquals(1.5, result.durationSeconds!!, 0.0001)

            val localNoKey = OpenAiTranscription(base, "whisper-tiny", requireApiKey = false, allowInsecureLocalhost = true)
            assertEquals("No key needed", localNoKey.transcribe(clip).text)

            val badPayload = runCatching { stt.transcribe(clip) }.exceptionOrNull() as ProviderCallFailure
            assertEquals(ProviderErrorKind.INVALID_RESPONSE, badPayload.kind)

            val authErr = runCatching { stt.transcribe(clip) }.exceptionOrNull() as ProviderCallFailure
            assertEquals(ProviderErrorKind.AUTHENTICATION, authErr.kind)
            assertEquals(401, authErr.httpStatus)
            assertFalse("stt-secret-key" in authErr.message.orEmpty())

            job.await()
            assertEquals("/v1/audio/transcriptions", captured[0].path)
            assertEquals("Bearer sk-stt", captured[0].auth)
            assertTrue(captured[0].contentType.orEmpty().startsWith("multipart/form-data"))
            val bodyText = captured[0].body.toString(Charsets.ISO_8859_1)
            assertTrue("whisper-1" in bodyText && "sample.wav" in bodyText && "AI Elements" in bodyText)
            assertNull(captured[1].auth)

            assertTrue(runCatching { OpenAiTranscription("http://api.openai.com/v1", "whisper-1") }.isFailure)
            assertTrue(runCatching { AudioClip(byteArrayOf(1), "audio/wav", "../evil.wav") }.isFailure)
            assertTrue(runCatching { AudioClip(byteArrayOf(1), "audio/wav", "a\"b.wav") }.isFailure)
            assertTrue(runCatching { AudioClip(byteArrayOf(), "audio/wav") }.isFailure)
            assertTrue(
                runCatching {
                    OpenAiTranscription(base, "m", maxAudioBytes = 2L, allowInsecureLocalhost = true).transcribe(clip)
                }.isFailure,
            )
        }
    }

    @Test fun synthesisReturnsAudioBytesBlocksSpoofedHtmlAndSanitizesRateLimits() = runBlocking<Unit> {
        ServerSocket(0, 6, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 5_000
            val base = "http://127.0.0.1:${server.localPort}/v1"
            val audioBytes = byteArrayOf(0x49, 0x44, 0x33, 0x03, 0x00, 0x01)
            val captured = mutableListOf<Captured>()
            val job = async(Dispatchers.IO) {
                captured += serve(server, "200 OK", "audio/mpeg", audioBytes)
                captured += serve(server, "200 OK", "text/html; charset=utf-8", "<html>login</html>".toByteArray())
                captured += serve(server, "200 OK", "audio/mpeg", ByteArray(0))
                captured += serve(server, "429 Too Many Requests", "application/json", """{"error":"tts-secret"}""".toByteArray(), listOf("Retry-After: 7"))
            }

            val tts = OpenAiSpeechSynthesis(base, "gpt-4o-mini-tts", defaultVoice = "nova", apiKey = { "sk-tts" }, allowInsecureLocalhost = true)
            val synthesized = tts.synthesize("Testing one two", format = "mp3", speed = 1.25)
            assertArrayEquals(audioBytes, synthesized.bytes)
            assertEquals("audio/mpeg", synthesized.contentType)
            assertEquals("speech.mp3", synthesized.fileName)

            val htmlErr = runCatching { tts.synthesize("hello") }.exceptionOrNull() as ProviderCallFailure
            assertEquals(ProviderErrorKind.INVALID_RESPONSE, htmlErr.kind)

            val emptyErr = runCatching { tts.synthesize("hello") }.exceptionOrNull() as ProviderCallFailure
            assertEquals(ProviderErrorKind.INVALID_RESPONSE, emptyErr.kind)

            val rateErr = runCatching { tts.synthesize("hello") }.exceptionOrNull() as ProviderCallFailure
            assertEquals(ProviderErrorKind.RATE_LIMITED, rateErr.kind)
            assertEquals(429, rateErr.httpStatus)
            assertEquals(7_000L, rateErr.retryAfterMs)
            assertFalse("tts-secret" in rateErr.message.orEmpty())

            job.await()
            assertEquals("/v1/audio/speech", captured[0].path)
            assertEquals("Bearer sk-tts", captured[0].auth)
            val reqJson = Json.parseToJsonElement(captured[0].body.decodeToString()).jsonObject
            assertEquals("gpt-4o-mini-tts", reqJson.getValue("model").jsonPrimitive.content)
            assertEquals("nova", reqJson.getValue("voice").jsonPrimitive.content)
            assertEquals("mp3", reqJson.getValue("response_format").jsonPrimitive.content)
            assertEquals(1.25, reqJson.getValue("speed").jsonPrimitive.doubleOrNull!!, 0.0001)

            assertTrue(runCatching { OpenAiSpeechSynthesis("http://api.openai.com/v1", "m") }.isFailure)
            assertTrue(runCatching { tts.synthesize("hello", format = "exe") }.isFailure)
            assertTrue(runCatching { tts.synthesize("hello", speed = 5.0) }.isFailure)
            assertTrue(runCatching { tts.synthesize("hello", speed = Double.NaN) }.isFailure)
            assertTrue(runCatching { tts.synthesize("   ") }.isFailure)
        }
    }

    private fun serve(
        server: ServerSocket,
        status: String,
        contentType: String,
        body: ByteArray,
        extraHeaders: List<String> = emptyList(),
    ): Captured {
        server.accept().use { socket ->
            val input = socket.getInputStream().buffered()
            var contentLength = 0
            var path = ""
            var auth: String? = null
            var reqContentType: String? = null
            var firstLine = true
            while (true) {
                val line = StringBuilder()
                while (true) {
                    val b = input.read()
                    if (b == -1 || b == '\n'.code) break
                    if (b != '\r'.code) line.append(b.toChar())
                }
                if (line.isEmpty()) break
                val text = line.toString()
                if (firstLine) {
                    path = text.split(' ').getOrElse(1) { "" }
                    firstLine = false
                }
                if (text.startsWith("Content-Length:", ignoreCase = true)) {
                    contentLength = text.substringAfter(':').trim().toIntOrNull() ?: 0
                } else if (text.startsWith("Authorization:", ignoreCase = true)) {
                    auth = text.substringAfter(':').trim()
                } else if (text.startsWith("Content-Type:", ignoreCase = true)) {
                    reqContentType = text.substringAfter(':').trim()
                }
            }
            val reqBytes = ByteArray(contentLength)
            var offset = 0
            while (offset < contentLength) {
                val read = input.read(reqBytes, offset, contentLength - offset)
                if (read <= 0) break
                offset += read
            }
            val headers = buildString {
                append("HTTP/1.1 ").append(status).append("\r\n")
                append("Content-Type: ").append(contentType).append("\r\n")
                append("Content-Length: ").append(body.size).append("\r\n")
                append("Connection: close\r\n")
                extraHeaders.forEach { append(it).append("\r\n") }
                append("\r\n")
            }
            socket.getOutputStream().apply {
                write(headers.toByteArray(Charsets.ISO_8859_1))
                write(body)
                flush()
            }
            return Captured(path, auth, reqContentType, reqBytes.copyOf(offset))
        }
    }
}
