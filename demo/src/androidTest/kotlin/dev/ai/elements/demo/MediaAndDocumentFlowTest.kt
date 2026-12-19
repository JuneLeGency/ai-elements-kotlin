package dev.ai.elements.demo

import dev.ai.elements.harness.OpenAiImageGeneration
import dev.ai.elements.harness.ProviderCallFailure
import dev.ai.elements.harness.ProviderErrorKind
import dev.ai.elements.harness.knowledge.DocumentInput
import dev.ai.elements.harness.knowledge.LocalKnowledge
import dev.ai.elements.harness.knowledge.OpenAiVisionOcr
import dev.ai.elements.harness.knowledge.TextDocumentParser
import java.net.InetAddress
import java.net.ServerSocket
import java.util.UUID
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaAndDocumentFlowTest {
    private data class Captured(val path: String, val auth: String?, val body: String)

    @OptIn(ExperimentalEncodingApi::class)
    @Test fun generatesImagesParsesTextAndRunsVisionOcrIntoLocalKnowledge() = runBlocking<Unit> {
        ServerSocket(0, 6, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 10_000
            val base = "http://127.0.0.1:${server.localPort}/v1"
            val samplePng = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)
            val b64 = Base64.Default.encode(samplePng)
            val captured = mutableListOf<Captured>()
            val job = async(Dispatchers.IO) {
                captured += serve(server, "200 OK", """{"output_format":"png","data":[{"b64_json":"$b64","revised_prompt":"Desk lamp"}]}""")
                captured += serve(server, "200 OK", """{"data":[{"url":"http://unsafe.example.com/a.png"}]}""")
                captured += serve(server, "401 Unauthorized", """{"error":"img-secret-99"}""")
                captured += serve(server, "200 OK", """{"choices":[{"message":{"content":"Receipt 2026\nTotal: 42 USD"}}]}""")
                captured += serve(server, "500 Internal Server Error", """{"error":"ocr-secret-99"}""")
            }

            val token = "loopback-${UUID.randomUUID()}"
            val images = OpenAiImageGeneration(base, "image-fixture", apiKey = { token }, allowInsecureLocalhost = true)
            val generated = images.generate("desk lamp", size = "512x512").single()
            assertArrayEquals(samplePng, generated.bytes)
            assertEquals("image/png", generated.mediaType)
            assertEquals("Desk lamp", generated.revisedPrompt)

            val badUrl = runCatching { images.generate("x", format = "url") }.exceptionOrNull() as ProviderCallFailure
            assertEquals(ProviderErrorKind.INVALID_RESPONSE, badUrl.kind)

            val imgAuth = runCatching { images.generate("x") }.exceptionOrNull() as ProviderCallFailure
            assertEquals(ProviderErrorKind.AUTHENTICATION, imgAuth.kind)
            assertEquals(401, imgAuth.httpStatus)
            assertFalse("img-secret-99" in imgAuth.message.orEmpty())

            val parser = TextDocumentParser()
            val textDoc = parser.parse(
                DocumentInput("Alpha note\r\nBeta guide".toByteArray(Charsets.UTF_8), "text/markdown", "guide.md"),
            )
            assertEquals("guide", textDoc.title)
            assertEquals("Alpha note\nBeta guide", textDoc.text)

            val ocr = OpenAiVisionOcr(base, "vision-fixture", apiKey = { token }, allowInsecureLocalhost = true)
            val ocrDoc = ocr.extractText(DocumentInput(samplePng, "image/png", "receipt.png"))
            assertEquals("receipt", ocrDoc.title)
            assertEquals("Receipt 2026\nTotal: 42 USD", ocrDoc.text)

            val index = LocalKnowledge(listOf(textDoc.toKnowledgeDocument(), ocrDoc.toKnowledgeDocument()))
            assertEquals("receipt", index.search("42 USD", 1).single().title)

            val ocrErr = runCatching { ocr.extractText(DocumentInput(samplePng, "image/png", "r.png")) }
                .exceptionOrNull() as ProviderCallFailure
            assertEquals(ProviderErrorKind.UPSTREAM, ocrErr.kind)
            assertEquals(500, ocrErr.httpStatus)
            assertFalse("ocr-secret-99" in ocrErr.message.orEmpty())

            assertTrue(runCatching { OpenAiImageGeneration("http://api.example.com/v1", "m") }.isFailure)
            assertTrue(runCatching { OpenAiVisionOcr("http://api.example.com/v1", "m") }.isFailure)

            job.await()
            assertEquals("/v1/images/generations", captured[0].path)
            assertEquals("/v1/chat/completions", captured[3].path)
            assertTrue(captured.all { it.auth == "Bearer $token" })
            assertFalse("tools" in Json.parseToJsonElement(captured[3].body).jsonObject)
        }
    }

    private fun serve(server: ServerSocket, status: String, body: String): Captured {
        server.accept().use { socket ->
            val input = socket.getInputStream().buffered()
            var contentLength = 0
            var path = ""
            var auth: String? = null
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
                }
            }
            val bytes = ByteArray(contentLength)
            var offset = 0
            while (offset < contentLength) {
                val read = input.read(bytes, offset, contentLength - offset)
                if (read <= 0) break
                offset += read
            }
            val payload = body.toByteArray(Charsets.UTF_8)
            val headers = buildString {
                append("HTTP/1.1 ").append(status).append("\r\n")
                append("Content-Type: application/json\r\n")
                append("Content-Length: ").append(payload.size).append("\r\n")
                append("Connection: close\r\n\r\n")
            }
            socket.getOutputStream().apply {
                write(headers.toByteArray(Charsets.ISO_8859_1))
                write(payload)
                flush()
            }
            return Captured(path, auth, bytes.decodeToString(0, offset))
        }
    }
}
