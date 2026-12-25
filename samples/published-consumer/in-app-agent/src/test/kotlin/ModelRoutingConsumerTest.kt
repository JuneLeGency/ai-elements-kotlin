package dev.ai.elements.samples.inappagent

import com.sun.net.httpserver.HttpServer
import dev.ai.elements.core.chat.ChatBackendException
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.TextPart
import dev.ai.elements.core.provider.ModelRequestObserver
import dev.ai.elements.core.provider.ModelUsage
import dev.ai.elements.core.provider.openai.OpenAiChatBackend
import dev.ai.elements.harness.runHeadless
import java.io.OutputStream
import java.net.InetSocketAddress
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ModelRoutingConsumerTest {
    @Test fun revokedRouteNeverResolvesCredentialsOrDispatches() = runBlocking<Unit> {
        var reads = 0
        var attempts = 0
        val profile = ProviderProfile("local", "Local", ProviderKind.OLLAMA, "http://127.0.0.1:1", "first")
        val agent = routedAgent(profile, "backup", { false }, { reads++; "" }, { attempts++ })
        val failure = runCatching { agent.runHeadless("test") }.exceptionOrNull()
        assertTrue(failure is ChatBackendException)
        assertEquals(0, reads)
        assertEquals(0, attempts)
    }

    @Test fun detailedUsageObserverDistinguishesZeroFromMissingThroughPublishedCoordinates() = runBlocking<Unit> {
        val replies = ArrayDeque(
            listOf(
                "data: {\"choices\":[]}\n\ndata: [DONE]\n\n",
                "data: {\"choices\":[],\"usage\":{\"prompt_tokens\":0,\"completion_tokens\":0}}\n\ndata: [DONE]\n\n",
                "data: {\"choices\":[],\"usage\":{\"prompt_tokens\":10,\"completion_tokens\":4,\"prompt_tokens_details\":{\"cached_tokens\":6}}}\n\ndata: [DONE]\n\n",
            ),
        )
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            exchange.requestBody.use { it.copyTo(OutputStream.nullOutputStream()) }
            val bytes = synchronized(replies) { replies.removeFirst() }.toByteArray()
            exchange.responseHeaders.add("Content-Type", "text/event-stream")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val backend = OpenAiChatBackend("http://127.0.0.1:${server.address.port}", "m")
            val history = listOf(Message("u1", Role.USER, listOf(TextPart("t1", "hi"))))
            val observed = mutableListOf<ModelUsage>()
            val observer = ModelRequestObserver.detailed { _ -> { usage -> observed += usage } }
            repeat(3) { backend.stream(history).flowOn(observer).toList() }
            assertEquals(
                listOf(
                    ModelUsage(usageReported = false),
                    ModelUsage(inputTokens = 0L, outputTokens = 0L, usageReported = true),
                    ModelUsage(inputTokens = 10L, outputTokens = 4L, cachedInputTokens = 6L, usageReported = true),
                ),
                observed,
            )
        } finally {
            server.stop(0)
        }
    }
}
