package dev.ai.elements.samples.documents

import com.sun.net.httpserver.HttpServer
import dev.ai.elements.core.agent.ToolResultObserver
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.FilePart
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.TextPart
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class DocumentBoundaryTest {
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val requests = CopyOnWriteArrayList<String>()
    private val profile get() = ProviderProfile("one", "shared", ProviderKind.OLLAMA, "http://127.0.0.1:${server.address.port}", "approved")
    private val prompt = listOf(Message("u", Role.USER, listOf(TextPart("t", "read notes.txt"))))
    private val a = Project(profile, "A-private")
    private val b = Project(profile, "B-private")

    @Before fun start() {
        server.createContext("/") { exchange ->
            exchange.use {
                val body = it.requestBody.bufferedReader().readText()
                requests += body
                val message = if ("\"role\":\"tool\"" in body) """{"content":"done"}""" else
                    """{"tool_calls":[{"id":"call","function":{"name":"read_excerpt","arguments":{}}}]}"""
                val bytes = """{"message":$message,"done":true}""".encodeToByteArray()
                it.responseHeaders.add("Content-Type", "application/x-ndjson")
                it.sendResponseHeaders(200, bytes.size.toLong())
                it.responseBody.write(bytes)
            }
        }
        server.start()
    }

    @After fun stop() = server.stop(0)

    @Test fun sameNamesAndParametersStayWithTheirBoundSourceWhenThePageChanges() = runBlocking<Unit> {
        val fetched = CompletableDeferred<Unit>()
        val deliver = CompletableDeferred<Unit>()
        val bound = a.bind(profile, { fetched.complete(Unit); deliver.await() })
        val old = async { bound.stream(prompt).toList() }
        withTimeout(5_000) { fetched.await() }
        val pageB = b.bind(profile).stream(prompt).toList()
        deliver.complete(Unit)
        val pageA = old.await()
        assertTrue("A-private" in pageA.toString() && "B-private" !in pageA.toString())
        assertTrue("B-private" in pageB.toString() && "A-private" !in pageB.toString())
        assertEquals(4, requests.size)
        assertTrue(requests.none { "A-private" in it && "B-private" in it })
    }

    @Test fun revocationAfterReadBlocksEveryNewOutputAndTheNextRequest() = runBlocking<Unit> {
        val fetched = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val observed = CopyOnWriteArrayList<String>()
        val events = mutableListOf<ChatEvent>()
        val old = a.bind(profile, { fetched.complete(Unit); release.await() }) { value ->
            progress(value)
            data("p", "fixture", JsonPrimitive(value))
            source("https://example.org/a", value)
            content("image/png", "data:image/png;base64,$value")
            subagent(Message("child", Role.ASSISTANT, listOf(TextPart("t", value))))
        }
        val result = async {
            runCatching {
                old.stream(prompt).flowOn(ToolResultObserver { _, _, output, _ -> observed += output.text }).toList(events)
            }
        }
        withTimeout(5_000) { fetched.await() }
        a.renew()
        release.complete(Unit)
        assertTrue(result.await().isFailure)
        assertEquals(1, requests.size)
        assertTrue("A-private" !in events.toString())
        assertTrue(observed.isEmpty())
        assertTrue(runCatching { old.stream(prompt).toList() }.isFailure)
        assertEquals(1, requests.size)
        assertTrue("A-private" in a.bind(profile).stream(prompt).toList().toString())
    }

    @Test fun destinationAndAttachmentAccessAreIndependentOfModelFeatures() = runBlocking<Unit> {
        assertTrue(runCatching { a.bind(profile.copy(baseUrl = profile.baseUrl + "/other")) }.isFailure)
        assertTrue(runCatching { a.bind(profile.copy(model = "vision")) }.isFailure)
        val image = Message("other", Role.USER, listOf(FilePart("img", "image/png", "data:image/png;base64,AA==")))
        assertTrue(runCatching { a.bind(profile).stream(listOf(image)).toList() }.isFailure)
        assertTrue(runCatching { a.bind(profile).stream(prompt + prompt).toList() }.isFailure)
        assertTrue(requests.isEmpty())
        val observed = mutableListOf<String>()
        val events = a.bind(profile) { value -> progress(value) }.stream(prompt)
            .flowOn(ToolResultObserver { _, _, output, _ -> observed += output.text }).toList()
        assertTrue(events.filterIsInstance<ChatEvent.ToolOutput>().any { it.preliminary })
        assertEquals(listOf("A-private"), observed)
        assertEquals(2, requests.size)
    }
}
