package dev.ai.elements.harness

import java.net.InetAddress
import java.net.ServerSocket
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageGenerationTest {
    private data class Captured(val path: String, val auth: String?, val body: String)

    @OptIn(ExperimentalEncodingApi::class)
    @Test fun decodesBase64ValidatesUrlsAndSanitizesErrors() = runBlocking<Unit> {
        ServerSocket(0, 6, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 5_000
            val base = "http://127.0.0.1:${server.localPort}/v1"
            val samplePng = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)
            val encoded = Base64.Default.encode(samplePng)
            val captured = mutableListOf<Captured>()
            val job = async(Dispatchers.IO) {
                captured += serve(
                    server,
                    "200 OK",
                    """{"output_format":"webp","data":[{"b64_json":"$encoded","revised_prompt":"A quiet desk"}]}""",
                )
                captured += serve(
                    server,
                    "200 OK",
                    """{"data":[{"url":"https://cdn.example.com/img.png?sig=abc"}]}""",
                )
                captured += serve(
                    server,
                    "200 OK",
                    """{"data":[{"url":"http://insecure.example.com/img.png"}]}""",
                )
                captured += serve(
                    server,
                    "200 OK",
                    """{"data":[{"b64_json":"not!valid!base64"}]}""",
                )
                captured += serve(
                    server,
                    "401 Unauthorized",
                    """{"error":"img-secret-leak"}""",
                )
            }

            val client = OpenAiImageGeneration(base, "gpt-image-1", apiKey = { "sk-img" }, allowInsecureLocalhost = true)
            val first = client.generate("minimal desk", size = "1024x1024", count = 1).single()
            assertArrayEquals(samplePng, first.bytes)
            assertNull(first.url)
            assertEquals("image/webp", first.mediaType)
            assertEquals("A quiet desk", first.revisedPrompt)

            val second = client.generate("minimal desk", format = "url").single()
            assertEquals("https://cdn.example.com/img.png?sig=abc", second.url)
            assertEquals("image/png", second.mediaType)

            val insecureUrlErr = runCatching { client.generate("x", format = "url") }.exceptionOrNull() as ProviderCallFailure
            assertEquals(ProviderErrorKind.INVALID_RESPONSE, insecureUrlErr.kind)

            val badB64Err = runCatching { client.generate("x") }.exceptionOrNull() as ProviderCallFailure
            assertEquals(ProviderErrorKind.INVALID_RESPONSE, badB64Err.kind)

            val authErr = runCatching { client.generate("x") }.exceptionOrNull() as ProviderCallFailure
            assertEquals(ProviderErrorKind.AUTHENTICATION, authErr.kind)
            assertEquals(401, authErr.httpStatus)
            assertFalse("img-secret-leak" in authErr.message.orEmpty())

            job.await()
            assertEquals("/v1/images/generations", captured[0].path)
            assertEquals("Bearer sk-img", captured[0].auth)
            val req = Json.parseToJsonElement(captured[0].body).jsonObject
            assertEquals("gpt-image-1", req.getValue("model").jsonPrimitive.content)
            assertEquals("1024x1024", req.getValue("size").jsonPrimitive.content)
            assertEquals(1, req.getValue("n").jsonPrimitive.int)
            assertEquals("b64_json", req.getValue("response_format").jsonPrimitive.content)

            assertTrue(runCatching { OpenAiImageGeneration("http://api.openai.com/v1", "m") }.isFailure)
            assertTrue(runCatching { client.generate("x", size = "huge") }.isFailure)
            assertTrue(runCatching { client.generate("x", count = 5) }.isFailure)
            assertTrue(runCatching { client.generate("x", format = "svg") }.isFailure)
            assertTrue(runCatching { GeneratedImage(bytes = ByteArray(0)) }.isFailure)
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
