package dev.ai.elements.demo

import java.net.ServerSocket
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/** Read one HTTP POST from the loopback test client and serve a single Ollama response. */
internal fun ServerSocket.ollamaReply(status: Int, body: String, beforeReply: () -> Unit = {}): JsonObject =
    serveOllamaRequest(status) { beforeReply(); body }

internal fun ServerSocket.serveOllamaRequest(status: Int, response: (JsonObject) -> String): JsonObject =
    // Two requests can arrive together. Android may wake both timed accept calls for
    // one socket, leaving one with EAGAIN. Only serialize accept, never the response.
    synchronized(this) { accept() }.use { socket ->
        socket.soTimeout = 10_000
        val reader = socket.getInputStream().bufferedReader(Charsets.ISO_8859_1)
        val headers = generateSequence { reader.readLine()?.takeIf(String::isNotEmpty) }.toList()
        check(headers.first().startsWith("POST /api/chat "))
        val size = headers.single { it.startsWith("Content-Length:", true) }.substringAfter(':').trim().toInt()
        val payload = CharArray(size)
        var offset = 0
        while (offset < size) {
            val n = reader.read(payload, offset, size - offset)
            check(n > 0)
            offset += n
        }
        val request = Json.parseToJsonElement(String(String(payload).toByteArray(Charsets.ISO_8859_1), Charsets.UTF_8)).jsonObject
        val bytes = (response(request) + "\n").encodeToByteArray()
        val header = "HTTP/1.1 $status Fixture\r\nContent-Type: application/x-ndjson\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
        socket.getOutputStream().write(header.encodeToByteArray() + bytes)
        request
    }
