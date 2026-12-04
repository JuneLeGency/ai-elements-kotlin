package dev.ai.elements.demo

import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.platform.app.InstrumentationRegistry
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

class ReasoningEffortFlowTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun selectSendAndSwitchModel() {
        ServerSocket(0, 8, InetAddress.getByName("127.0.0.1")).use { server ->
            val profile = ProviderProfile("effort-test", "Effort test", ProviderKind.OPENAI_RESPONSES,
                "http://127.0.0.1:${server.localPort}/v1", "reasoner")
            val app = resetDemoApp(profile)
            app.leanAgent()
            app.runtime.setSupportedEfforts(profile, listOf("low", "high"))
            val requests = CopyOnWriteArrayList<String>()
            val peer = thread(isDaemon = true) {
                while (!server.isClosed) {
                    val socket = try { server.accept() } catch (_: java.net.SocketException) { break }
                    socket.use {
                        val reader = it.getInputStream().bufferedReader(Charsets.ISO_8859_1)
                        val request = reader.readLine() ?: return@use
                        val headers = generateSequence { reader.readLine()?.takeIf(String::isNotEmpty) }.toList()
                        val size = headers.firstOrNull { h -> h.startsWith("Content-Length:", true) }
                            ?.substringAfter(':')?.trim()?.toInt() ?: 0
                        val body = CharArray(size)
                        var offset = 0
                        while (offset < size) {
                            val n = reader.read(body, offset, size - offset)
                            check(n > 0)
                            offset += n
                        }
                        val (type, response) = if (request.startsWith("GET /v1/models ")) {
                            "application/json" to """{"data":[{"id":"reasoner"},{"id":"basic"}]}"""
                        } else {
                            check(request.startsWith("POST /v1/responses "))
                            requests += String(body)
                            "text/event-stream" to "data: {\"type\":\"response.completed\",\"response\":{}}\n\n"
                        }
                        val bytes = response.toByteArray()
                        it.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Type: $type\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
                        it.getOutputStream().write(bytes)
                    }
                }
            }
            try {
                val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
                android.os.ParcelFileDescriptor.AutoCloseInputStream(
                    automation.executeShellCommand("am start -W -n dev.ai.elements.demo/.MainActivity")
                ).use { check(it.bufferedReader().readText().contains("Status: ok")) }
                compose.onNodeWithTag("model-chip").performClick()
                compose.onNodeWithText("high").performClick()
                compose.onNodeWithTag("prompt-input").performTextReplacement("Hello")
                compose.onNodeWithTag("send-button").performClick()
                compose.waitUntil(15000) { requests.size == 1 }
                val first = Json.parseToJsonElement(requests[0]).jsonObject
                assertEquals("high", first["reasoning"]!!.jsonObject["effort"]!!.jsonPrimitive.content)
                compose.onNodeWithTag("model-chip").performClick()
                compose.onNodeWithText("basic").performClick()
                compose.onNodeWithTag("prompt-input").performTextReplacement("Again")
                compose.onNodeWithTag("send-button").performClick()
                compose.waitUntil(15000) { requests.size == 2 }
                val second = Json.parseToJsonElement(requests[1]).jsonObject
                assertEquals("basic", second["model"]!!.jsonPrimitive.content)
                assertNull(second["reasoning"])
            } finally {
                server.close()
                peer.join(2000)
            }
        }
    }
}
