package dev.ai.elements.demo

import dev.ai.elements.harness.ProviderCallFailure
import dev.ai.elements.harness.ProviderErrorKind
import dev.ai.elements.harness.speech.OpenAiSpeechSynthesis
import dev.ai.elements.harness.speech.OpenAiTranscription
import java.net.InetAddress
import java.net.ServerSocket
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechProvidersFlowTest {
    private data class CapturedRequest(val path: String, val auth: String?, val contentType: String?)

    @Test fun synthesizesAndTranscribesAudioOverLoopbackWithSanitizedFailures() = runBlocking<Unit> {
        ServerSocket(0, 6, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 10_000
            val base = "http://127.0.0.1:${server.localPort}/v1"
            val fakeMp3 = byteArrayOf(0x49, 0x44, 0x33, 0x04, 0x00, 0x00, 0x11, 0x22)
            val captured = mutableListOf<CapturedRequest>()
            val job = async(Dispatchers.IO) {
                captured += serve(server, "200 OK", "audio/mpeg", fakeMp3)
                captured += serve(server, "200 OK", "application/json", """{"text":"Device speech round trip","language":"en","duration":2.0}""".toByteArray())
                captured += serve(server, "200 OK", "text/html", "<html>oops</html>".toByteArray())
                captured += serve(server, "500 Internal Server Error", "application/json", """{"error":"speech-stack-leak"}""".toByteArray())
            }

            val token = "loopback-${UUID.randomUUID()}"
            val tts = OpenAiSpeechSynthesis(base, "tts-fixture", apiKey = { token }, allowInsecureLocalhost = true)
            val stt = OpenAiTranscription(base, "stt-fixture", apiKey = { token }, allowInsecureLocalhost = true)

            val clip = tts.synthesize("Device speech round trip", format = "mp3")
            assertArrayEquals(fakeMp3, clip.bytes)
            assertEquals("audio/mpeg", clip.contentType)

            val transcription = stt.transcribe(clip, language = "en")
            assertEquals("Device speech round trip", transcription.text)
            assertEquals("en", transcription.language)

            val htmlFailure = runCatching { tts.synthesize("proxy html") }.exceptionOrNull() as ProviderCallFailure
            assertEquals(ProviderErrorKind.INVALID_RESPONSE, htmlFailure.kind)

            val serverFailure = runCatching { stt.transcribe(clip) }.exceptionOrNull() as ProviderCallFailure
            assertEquals(ProviderErrorKind.UPSTREAM, serverFailure.kind)
            assertEquals(500, serverFailure.httpStatus)
            assertFalse("speech-stack-leak" in serverFailure.message.orEmpty())

            assertTrue(runCatching { OpenAiTranscription("http://api.example.com/v1", "m") }.isFailure)
            assertTrue(runCatching { OpenAiSpeechSynthesis("http://api.example.com/v1", "m") }.isFailure)

            job.await()
            assertEquals("/v1/audio/speech", captured[0].path)
            assertEquals("/v1/audio/transcriptions", captured[1].path)
            assertTrue(captured.all { it.auth == "Bearer $token" })
            assertTrue(captured[1].contentType.orEmpty().startsWith("multipart/form-data"))
        }
    }

    private fun serve(server: ServerSocket, status: String, contentType: String, body: ByteArray): CapturedRequest {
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
            var remaining = contentLength
            val drain = ByteArray(1024)
            while (remaining > 0) {
                val read = input.read(drain, 0, minOf(remaining, drain.size))
                if (read <= 0) break
                remaining -= read
            }
            val headers = buildString {
                append("HTTP/1.1 ").append(status).append("\r\n")
                append("Content-Type: ").append(contentType).append("\r\n")
                append("Content-Length: ").append(body.size).append("\r\n")
                append("Connection: close\r\n\r\n")
            }
            socket.getOutputStream().apply {
                write(headers.toByteArray(Charsets.ISO_8859_1))
                write(body)
                flush()
            }
            return CapturedRequest(path, auth, reqContentType)
        }
    }
}
