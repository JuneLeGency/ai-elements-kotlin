package dev.ai.elements.demo

import androidx.test.platform.app.InstrumentationRegistry
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.demo.samples.discoverFileTools
import dev.ai.elements.harness.runHeadless
import java.net.InetAddress
import java.net.ServerSocket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

/** Exercise the documented public setup against an offline Ollama fixture on Android. */
class ToolDiscoveryTest {
    @Test fun onlyMatchedSchemasAppearOnTheNextRequest() = runBlocking<Unit> {
        ServerSocket(0, 2, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 15_000
            val profile = ProviderProfile("fixture", "Fixture", ProviderKind.OLLAMA, "http://127.0.0.1:${server.localPort}", "test")
            val workspace = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
            val agent = discoverFileTools(profile, workspace, "")
            val schemas = async(Dispatchers.IO) {
                listOf(
                    """{"message":{"role":"assistant","tool_calls":[{"function":{"name":"search_tools","arguments":{"queries":["find_files"]}}}]},"done":true}""",
                    """{"message":{"role":"assistant","content":"done"},"done":true}""",
                ).map { reply ->
                    server.accept().use { socket ->
                        socket.soTimeout = 10_000
                        val reader = socket.getInputStream().bufferedReader(Charsets.ISO_8859_1)
                        val headers = generateSequence { reader.readLine()?.takeIf(String::isNotEmpty) }.toList()
                        val size = headers.single { it.startsWith("Content-Length:", true) }.substringAfter(':').trim().toInt()
                        val body = CharArray(size)
                        var offset = 0
                        while (offset < size) {
                            val n = reader.read(body, offset, size - offset)
                            check(n > 0)
                            offset += n
                        }
                        val bytes = (reply + "\n").encodeToByteArray()
                        val header = "HTTP/1.1 200 OK\r\nContent-Type: application/x-ndjson\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                        socket.getOutputStream().write(header.encodeToByteArray() + bytes)
                        Json.parseToJsonElement(String(body)).jsonObject.getValue("tools").toString()
                    }
                }
            }
            assertEquals("done", agent.runHeadless("Discover file tools").text)
            val (initial, next) = schemas.await()
            assertTrue("search_tools" in initial)
            assertFalse("find_files" in initial)
            assertTrue("find_files" in next)
            assertFalse("file_info" in next)
        }
    }
}
