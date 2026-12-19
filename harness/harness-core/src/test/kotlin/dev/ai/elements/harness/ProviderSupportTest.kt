package dev.ai.elements.harness

import java.net.InetAddress
import java.net.ServerSocket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderSupportTest {
    @Test fun validatesEndpointsHeadersAndRetryAfter() {
        assertEquals("https://api.example.com/v1", ProviderEndpoint.validate("https://api.example.com/v1").toString())
        assertTrue(runCatching { ProviderEndpoint.validate("http://api.example.com/v1") }.isFailure)
        assertTrue(runCatching { ProviderEndpoint.validate("http://127.0.0.1:8080/v1") }.isFailure)
        assertEquals("http://127.0.0.1:8080/v1", ProviderEndpoint.validate("http://127.0.0.1:8080/v1", allowInsecureLocalhost = true).toString())
        assertTrue(runCatching { ProviderEndpoint.validate("https://user:pass@api.example.com/v1") }.isFailure)
        assertTrue(runCatching { ProviderEndpoint.validate("https://api.example.com/v1?key=abc") }.isFailure)
        assertTrue(runCatching { ProviderEndpoint.validate("https://api.example.com/v1#frag") }.isFailure)

        assertEquals("Authorization" to "Bearer sk-123", ProviderEndpoint.credentialHeader("test", "sk-123"))
        assertEquals("X-Api-Key" to "abc", ProviderEndpoint.credentialHeader("test", "abc", "X-Api-Key"))
        assertTrue(runCatching { ProviderEndpoint.credentialHeader("test", "bad\nkey") }.exceptionOrNull() is ProviderCallFailure)

        assertEquals(ProviderErrorKind.RATE_LIMITED, ProviderEndpoint.classifyHttp(429))
        assertEquals(ProviderErrorKind.QUOTA_EXHAUSTED, ProviderEndpoint.classifyHttp(402))
        assertEquals(ProviderErrorKind.UPSTREAM, ProviderEndpoint.classifyHttp(503))

        assertEquals(5_000L, ProviderEndpoint.parseRetryAfterMs("5", 1_000L))
        assertNull(ProviderEndpoint.parseRetryAfterMs("not-a-delay", 1_000L))
    }

    @Test fun postJsonSanitizesErrorsBlocksRedirectsAndEnforcesSizeLimit() = runBlocking<Unit> {
        ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 5_000
            val url = ProviderEndpoint.validate("http://127.0.0.1:${server.localPort}/v1/test", allowInsecureLocalhost = true)
            val client = ProviderHttp.newClient(callTimeoutMs = 5_000L)
            var redirectTargetHits = 0

            val job = async(Dispatchers.IO) {
                writeResponse(server, "401 Unauthorized", """{"error":"secret-token-xx"}""")
                writeResponse(
                    server,
                    "302 Found",
                    """{"moved":true}""",
                    extraHeaders = listOf("Location: http://127.0.0.1:${server.localPort}/redirected"),
                )
                val big = """{"data":"${"a".repeat(2_048)}"}"""
                writeResponse(server, "200 OK", big)
                // If OkHttp ever followed the redirect, this fourth accept would be consumed.
                server.soTimeout = 150
                runCatching {
                    server.accept().use { redirectTargetHits++ }
                }
            }

            val err = runCatching {
                ProviderHttp.postJson(client, "svc", url, buildJsonObject { put("x", 1) }, apiKey = "k1")
            }.exceptionOrNull() as ProviderCallFailure
            assertEquals(ProviderErrorKind.AUTHENTICATION, err.kind)
            assertEquals(401, err.httpStatus)
            assertFalse("secret-token-xx" in err.message.orEmpty())

            val redirectErr = runCatching {
                ProviderHttp.postJson(client, "svc", url, buildJsonObject { put("x", 1) })
            }.exceptionOrNull() as ProviderCallFailure
            assertEquals(302, redirectErr.httpStatus)

            val bigErr = runCatching {
                ProviderHttp.postJson(client, "svc", url, buildJsonObject { put("x", 1) }, maxResponseBytes = 1_024L)
            }.exceptionOrNull() as ProviderCallFailure
            assertEquals(ProviderErrorKind.RESPONSE_TOO_LARGE, bigErr.kind)

            job.await()
            assertEquals(0, redirectTargetHits)
        }
    }

    @Test fun postBytesAndPostMultipartEnforceBoundsAndParseJson() = runBlocking<Unit> {
        ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 5_000
            val url = ProviderEndpoint.validate("http://127.0.0.1:${server.localPort}/v1/media", allowInsecureLocalhost = true)
            val client = ProviderHttp.newClient(callTimeoutMs = 5_000L)
            val expectedBytes = byteArrayOf(0x01, 0x02, 0x03, 0x7f)

            val job = async(Dispatchers.IO) {
                writeRawResponse(server, "200 OK", "audio/mpeg", expectedBytes)
                writeRawResponse(server, "200 OK", "application/octet-stream", ByteArray(2_048) { 0x55 })
                writeResponse(server, "200 OK", """{"text":"hello"}""")
                writeResponse(server, "500 Internal Server Error", """{"error":"raw-mp-secret"}""")
            }

            val binary = ProviderHttp.postBytes(
                client = client,
                providerId = "tts",
                url = url,
                body = buildJsonObject { put("text", "hi") },
                accept = "audio/mpeg",
                apiKey = "k-bin",
            )
            assertArrayEquals(expectedBytes, binary.bytes)
            assertEquals("audio/mpeg", binary.contentType)

            val tooBig = runCatching {
                ProviderHttp.postBytes(
                    client = client,
                    providerId = "tts",
                    url = url,
                    body = buildJsonObject { put("text", "hi") },
                    maxResponseBytes = 1_024L,
                )
            }.exceptionOrNull() as ProviderCallFailure
            assertEquals(ProviderErrorKind.RESPONSE_TOO_LARGE, tooBig.kind)

            val form = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart("model", "whisper-1")
                .addFormDataPart("file", "a.wav", byteArrayOf(9, 8).toRequestBody("audio/wav".toMediaType()))
                .build()
            val mpJson = ProviderHttp.postMultipart(client, "stt", url, form, apiKey = "k-mp")
            assertEquals("hello", mpJson.getValue("text").jsonPrimitive.content)

            val mpErr = runCatching {
                ProviderHttp.postMultipart(client, "stt", url, form, apiKey = "k-mp")
            }.exceptionOrNull() as ProviderCallFailure
            assertEquals(ProviderErrorKind.UPSTREAM, mpErr.kind)
            assertFalse("raw-mp-secret" in mpErr.message.orEmpty())

            job.await()
        }
    }

    private fun writeResponse(
        server: ServerSocket,
        status: String,
        body: String,
        extraHeaders: List<String> = emptyList(),
    ) = writeRawResponse(server, status, "application/json", body.toByteArray(Charsets.UTF_8), extraHeaders)

    private fun writeRawResponse(
        server: ServerSocket,
        status: String,
        contentType: String,
        payload: ByteArray,
        extraHeaders: List<String> = emptyList(),
    ) {
        server.accept().use { socket ->
            val input = socket.getInputStream().buffered()
            var contentLength = 0
            while (true) {
                val line = StringBuilder()
                while (true) {
                    val b = input.read()
                    if (b == -1 || b == '\n'.code) break
                    if (b != '\r'.code) line.append(b.toChar())
                }
                if (line.isEmpty()) break
                val text = line.toString()
                if (text.startsWith("Content-Length:", ignoreCase = true)) {
                    contentLength = text.substringAfter(':').trim().toIntOrNull() ?: 0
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
                append("Content-Length: ").append(payload.size).append("\r\n")
                append("Connection: close\r\n")
                extraHeaders.forEach { append(it).append("\r\n") }
                append("\r\n")
            }
            socket.getOutputStream().apply {
                write(headers.toByteArray(Charsets.ISO_8859_1))
                write(payload)
                flush()
            }
        }
    }
}
