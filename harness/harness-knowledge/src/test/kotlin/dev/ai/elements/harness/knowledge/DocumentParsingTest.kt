package dev.ai.elements.harness.knowledge

import dev.ai.elements.harness.ProviderCallFailure
import dev.ai.elements.harness.ProviderErrorKind
import java.net.InetAddress
import java.net.ServerSocket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentParsingTest {
    private data class Captured(val path: String, val auth: String?, val body: String)

    @Test fun textParserNormalizesTruncatesAndRejectsBinaryOrUnsupportedFiles() = runBlocking<Unit> {
        val parser = TextDocumentParser(maxBytes = 1_024L)
        val parsed = parser.parse(
            DocumentInput("\uFEFFLine 1\r\nLine 2\rLine 3".toByteArray(Charsets.UTF_8), "text/markdown; charset=utf-8", "notes.md"),
            maxChars = 13,
        )
        assertEquals("notes", parsed.title)
        assertEquals("Line 1\nLine 2", parsed.text)
        assertEquals("text/markdown", parsed.contentType)
        assertTrue(parsed.truncated)
        assertEquals("notes", parsed.toKnowledgeDocument("https://example.com/notes").title)

        // Unsupported MIME, binary NUL byte, invalid UTF-8, oversized input, bad filename
        assertTrue(runCatching { parser.parse(DocumentInput(byteArrayOf(1, 2), "application/pdf", "a.pdf")) }.isFailure)
        assertTrue(runCatching { parser.parse(DocumentInput(byteArrayOf(0x41, 0x00, 0x42), "text/plain", "a.txt")) }.isFailure)
        assertTrue(runCatching { parser.parse(DocumentInput(byteArrayOf(0xff.toByte(), 0xfe.toByte()), "text/plain", "a.txt")) }.isFailure)
        assertTrue(runCatching { parser.parse(DocumentInput(ByteArray(2_048) { 0x41 }, "text/plain", "big.txt")) }.isFailure)
        assertTrue(runCatching { DocumentInput(byteArrayOf(0x41), "text/plain", "../escape.txt") }.isFailure)
    }

    @Test fun openAiVisionOcrSendsDataUriWithZeroToolsAndSanitizesErrors() = runBlocking<Unit> {
        ServerSocket(0, 6, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 5_000
            val base = "http://127.0.0.1:${server.localPort}/v1"
            val captured = mutableListOf<Captured>()
            val job = async(Dispatchers.IO) {
                captured += serve(server, "200 OK", """{"choices":[{"message":{"content":"Invoice #42\nTotal: $18.00"}}]}""")
                captured += serve(server, "200 OK", """{"choices":[{"message":{"content":123}}]}""")
                captured += serve(server, "500 Internal Server Error", """{"error":"ocr-internal-secret"}""")
            }

            val ocr = OpenAiVisionOcr(base, "gpt-4o-mini", apiKey = { "sk-ocr" }, allowInsecureLocalhost = true)
            val png = DocumentInput(byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47), "image/png", "receipt.png")
            val doc = ocr.extractText(png)
            assertEquals("receipt", doc.title)
            assertEquals("Invoice #42\nTotal: $18.00", doc.text)
            assertEquals("image/png", doc.contentType)

            val badResp = runCatching { ocr.extractText(png) }.exceptionOrNull() as ProviderCallFailure
            assertEquals(ProviderErrorKind.INVALID_RESPONSE, badResp.kind)

            val err = runCatching { ocr.extractText(png) }.exceptionOrNull() as ProviderCallFailure
            assertEquals(ProviderErrorKind.UPSTREAM, err.kind)
            assertEquals(500, err.httpStatus)
            assertFalse("ocr-internal-secret" in err.message.orEmpty())

            job.await()
            assertEquals("/v1/chat/completions", captured[0].path)
            assertEquals("Bearer sk-ocr", captured[0].auth)
            val req = Json.parseToJsonElement(captured[0].body).jsonObject
            assertFalse("tools" in req)
            val content = req.getValue("messages").jsonArray.first().jsonObject.getValue("content").jsonArray
            val imageUrl = content[1].jsonObject.getValue("image_url").jsonObject.getValue("url").jsonPrimitive.content
            assertTrue(imageUrl.startsWith("data:image/png;base64,"))

            assertTrue(runCatching { OpenAiVisionOcr("http://api.openai.com/v1", "m") }.isFailure)
            assertTrue(runCatching { ocr.extractText(DocumentInput(byteArrayOf(1), "application/pdf", "a.pdf")) }.isFailure)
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
