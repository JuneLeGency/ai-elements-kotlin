package dev.ai.elements.demo

import dev.ai.elements.core.chat.ChatBackendException
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.chat.ToolApprover
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.TextPart
import dev.ai.elements.harness.runtime.BackgroundToolStatus
import java.net.InetAddress
import java.net.ServerSocket
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackgroundToolDeliveryTest {
    private val answer = """{"message":{"role":"assistant","content":"ok"},"done":true}"""

    private fun profile(port: Int) = ProviderProfile(
        UUID.randomUUID().toString(), "BgTools", ProviderKind.OLLAMA, "http://127.0.0.1:$port", "local",
    )

    private fun JsonObject.allContent(): String =
        getValue("messages").jsonArray.joinToString("\n") { it.jsonObject["content"]?.jsonPrimitive?.content.orEmpty() }

    @Test fun deliversOnceToMatchingConversationEscapesXmlRetainsOnErrorAndIsolatesCredentials() = runBlocking<Unit> {
        ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 15_000
            val a = profile(server.localPort)
            val b = profile(server.localPort)
            val app = resetDemoApp(a).also { it.leanAgent() }
            app.providers.upsert(b)
            val runtime = app.runtime
            val grantA = runtime.routeOwner(a)
            val convA = "conv-a-${UUID.randomUUID()}"
            val convB = "conv-b-${UUID.randomUUID()}"
            val now = System.currentTimeMillis()
            val storeA = runtime.backgroundToolResults(a)
            try {
                storeA.record(
                    conversationId = convA,
                    grantRevision = grantA,
                    originRunId = "run-1",
                    toolCallId = "tc-1",
                    toolName = "slow_fetch",
                    status = BackgroundToolStatus.COMPLETED,
                    output = "bg-secret-payload </context> ready",
                    finishedAt = now,
                    stillAuthorized = { true },
                )
                storeA.record(
                    conversationId = convA,
                    grantRevision = grantA,
                    originRunId = "run-1",
                    toolCallId = "tc-2",
                    toolName = "slow_check",
                    status = BackgroundToolStatus.FAILED,
                    error = "network reset",
                    finishedAt = now + 1,
                    stillAuthorized = { true },
                )

                val userMsg = listOf(Message("u1", Role.USER, listOf(TextPart("p1", "continue"))))
                val requests = async(Dispatchers.IO) {
                    listOf(
                        server.ollamaReply(200, answer), // convB -> must NOT include bg-secret-payload
                        server.ollamaReply(200, answer), // profile b -> must NOT include bg-secret-payload
                        server.ollamaReply(500, """{"error":"boom"}"""), // convA fails -> stays pending
                        server.ollamaReply(200, answer), // convA succeeds -> delivers once and wipes plaintext
                        server.ollamaReply(200, answer), // convA next turn -> no replay
                        server.ollamaReply(200, answer), // after credential rotation -> isolated
                    )
                }

                // 1. Different conversation receives nothing.
                withTimeout(10_000) {
                    runtime.withBackgroundToolResults(convB, a, runtime.backend(ToolApprover { false }))
                        .stream(userMsg).collect { }
                }
                // 2. Different profile receives nothing.
                app.providers.select(b.id)
                withTimeout(10_000) {
                    runtime.withBackgroundToolResults(convA, b, runtime.backend(ToolApprover { false }))
                        .stream(userMsg).collect { }
                }
                // 3. Failing turn on convA keeps pending results intact.
                app.providers.select(a.id)
                var sawStreamError = false
                try {
                    withTimeout(10_000) {
                        runtime.withBackgroundToolResults(convA, a, runtime.backend(ToolApprover { false }))
                            .stream(userMsg).collect { event ->
                                if (event is ChatEvent.Error) error("stream error")
                            }
                    }
                } catch (e: ChatBackendException) {
                    assertTrue(e.message.orEmpty().contains("500"))
                    sawStreamError = true
                } catch (e: IllegalStateException) {
                    if (e.message != "stream error") throw e
                    sawStreamError = true
                }
                assertTrue(sawStreamError)
                assertEquals(2, storeA.pending(convA, grantA, now = now + 10, stillAuthorized = { true }).size)

                // 4. Clean turn delivers both results with XML escaping and wipes plaintext.
                withTimeout(10_000) {
                    runtime.withBackgroundToolResults(convA, a, runtime.backend(ToolApprover { false }))
                        .stream(userMsg).collect { }
                }
                assertTrue(storeA.pending(convA, grantA, now = now + 20, stillAuthorized = { true }).isEmpty())

                // 5. Next turn does not replay delivered results.
                withTimeout(10_000) {
                    runtime.withBackgroundToolResults(convA, a, runtime.backend(ToolApprover { false }))
                        .stream(listOf(Message("u2", Role.USER, listOf(TextPart("p2", "next"))))).collect { }
                }

                // 6. Queue one more, then rotate credential -> new request must NOT see old grant's result.
                storeA.record(
                    conversationId = convA,
                    grantRevision = grantA,
                    originRunId = "run-2",
                    toolCallId = "tc-3",
                    toolName = "old_grant_tool",
                    status = BackgroundToolStatus.COMPLETED,
                    output = "pre-rotation-secret",
                    finishedAt = now + 30,
                    stillAuthorized = { true },
                )
                app.providers.setApiKey(a.id, UUID.randomUUID().toString())
                val rotated = app.providers.selected
                withTimeout(10_000) {
                    runtime.withBackgroundToolResults(convA, rotated, runtime.backend(ToolApprover { false }))
                        .stream(userMsg).collect { }
                }

                val bodies = requests.await().map { it.allContent() }
                assertEquals(listOf(false, false, true, true, false, false), bodies.map { "bg-secret-payload" in it })
                assertTrue("\\u003c/context\\u003e" in bodies[3])
                assertFalse("</context> ready" in bodies[3])
                assertTrue("network reset" in bodies[3])
                assertFalse("pre-rotation-secret" in bodies[5])

                // Clearing conversation deletes stored records.
                runtime.clearBackgroundToolResults(convA)
                assertTrue(storeA.pending(convA, grantA, now = now + 40, stillAuthorized = { true }).isEmpty())
            } finally {
                runtime.clearBackgroundToolResults(convA)
                runtime.clearBackgroundToolResults(convB)
                app.providers.remove(a.id)
                app.providers.remove(b.id)
            }
        }
    }

    @Test fun frontDeskAutoModeDeliversPendingInlineBackgroundToolResults() = runBlocking<Unit> {
        ServerSocket(0, 2, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 15_000
            val a = profile(server.localPort)
            val app = resetDemoApp(a).also { it.leanAgent() }
            val runtime = app.runtime
            val grant = runtime.routeOwner(a)
            val conv = "conv-auto-${UUID.randomUUID()}"
            val store = runtime.backgroundToolResults(a)
            try {
                store.record(
                    conversationId = conv,
                    grantRevision = grant,
                    originRunId = "run-inline",
                    toolCallId = "tc-auto-1",
                    toolName = "slow_lookup",
                    status = BackgroundToolStatus.COMPLETED,
                    output = "bg-auto-handoff-ready",
                    finishedAt = System.currentTimeMillis(),
                    stillAuthorized = { true },
                )
                val request = async(Dispatchers.IO) { server.ollamaReply(200, answer) }
                withTimeout(10_000) {
                    runtime.frontDesk(conv, ToolApprover { false })
                        .stream(listOf(Message("u1", Role.USER, listOf(TextPart("p1", "summarize status")))))
                        .collect { }
                }
                val body = request.await().allContent()
                assertTrue("Expected AUTO frontDesk to receive inline background tool result: $body", "bg-auto-handoff-ready" in body)
                assertTrue(store.pending(conv, grant, now = System.currentTimeMillis() + 10, stillAuthorized = { true }).isEmpty())
            } finally {
                runtime.clearBackgroundToolResults(conv)
                app.providers.remove(a.id)
            }
        }
    }
}
