package dev.ai.elements.harness

import com.sun.net.httpserver.HttpServer
import dev.ai.elements.core.agent.AgentTool
import dev.ai.elements.core.chat.ChatBackendException
import dev.ai.elements.core.provider.withStreamCompletionCheck
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.chat.ToolApprover
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.core.provider.ModelRequestObserver
import dev.ai.elements.core.provider.ToolStepPolicy
import dev.ai.elements.core.provider.ToolStepSnapshot
import dev.ai.elements.core.model.FilePart
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.TextPart
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class ModelRouterTest {
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val base get() = "http://127.0.0.1:${server.address.port}"
    private val profile get() = ProviderProfile("local", "fixture", ProviderKind.OLLAMA, base, "first")
    private val history = listOf(Message("u", Role.USER, listOf(TextPart("t", "private-prompt"))))
    private val candidates = listOf("first", "second", "third").map { ModelCandidate(it, supportsTools = true) }
    private val router = ModelRouter(candidates, setOf(429, 503))
    private val finish = """{"message":{"role":"assistant","content":"ok"},"done":true}""" + "\n"
    private val invoke = """{"message":{"role":"assistant","tool_calls":[{"function":{"name":"change","arguments":{}}}]},"done":true}""" + "\n"
    private class Reply(val status: Int, val body: String = "private-upstream", val retry: String? = null)
    private val replies = ConcurrentLinkedQueue<Reply>()
    private val models = CopyOnWriteArrayList<String>()
    private val requests = CopyOnWriteArrayList<JsonObject>()
    private val connections = CopyOnWriteArrayList<Int>()
    private val attempts = mutableListOf<ModelAttempt>()
    private val called = CompletableDeferred<Unit>()
    private val release = CountDownLatch(1)
    private var effects = 0
    private val tool = object : AgentTool {
        override val name = "change"
        override val description = "Change"
        override val requiresApproval = true
        override val parameters = JsonObject(emptyMap())
        override suspend fun execute(arguments: JsonObject): String {
            effects++
            return "done"
        }
    }

    @Before fun start() {
        server.createContext("/") { exchange ->
            exchange.use {
                val body = Json.parseToJsonElement(it.requestBody.bufferedReader().use { reader -> reader.readText() }).jsonObject
                connections += it.remoteAddress.port
                requests += body
                models += body["model"]?.jsonPrimitive?.content
                    ?: it.requestURI.path.substringAfter("/models/").substringBefore(":")
                val reply = replies.poll() ?: Reply(500)
                called.complete(Unit)
                if (reply.status == -1) return@use // Response lost after the server accepted the request.
                if (reply.status == -2 || reply.status == -3) {
                    if (reply.status == -3) {
                        it.responseHeaders.add("Content-Type", "application/x-ndjson")
                        it.sendResponseHeaders(200, 0)
                        it.responseBody.write(finish.replace("true", "false").encodeToByteArray())
                        it.responseBody.flush()
                    }
                    release.await(6, TimeUnit.SECONDS)
                    return@use
                }
                val bytes = reply.body.encodeToByteArray()
                it.responseHeaders.set("Content-Type", if (it.requestURI.path == "/api/chat") "application/x-ndjson" else "text/event-stream")
                reply.retry?.let { delay -> it.responseHeaders.set("Retry-After", delay) }
                if (reply.status == 307) it.responseHeaders.set("Location", "$base/redirect")
                it.sendResponseHeaders(reply.status, bytes.size.toLong())
                it.responseBody.use { output -> output.write(bytes) }
            }
        }
        server.start()
    }

    @After fun stop() {
        release.countDown()
        server.stop(0)
    }

    private fun ModelBinding.run(approver: ToolApprover = ToolApprover.AlwaysApprove, tools: List<AgentTool> = emptyList()) =
        backend(tools, "host instructions", approver).stream(history)

    private suspend fun ModelBinding.failure(tools: List<AgentTool> = emptyList()): ChatBackendException {
        val ex = runCatching { run(tools = tools).toList() }.exceptionOrNull()
        assertTrue("Unexpected failure type: ${ex?.javaClass}", ex is ChatBackendException)
        assertNull(ex!!.cause)
        assertFalse(ex.stackTraceToString().contains("private-"))
        return ex as ChatBackendException
    }

    @Test fun anUnconfirmedReplyNeverSelectsTheNextProvider() = runBlocking<Unit> {
        replies.add(Reply(200, finish.replace("true", "false")))
        val backend = router.model(profile, { true }).backend(emptyList(), "", ToolApprover.AlwaysApprove)
        val error = runCatching { backend.withStreamCompletionCheck().stream(history).toList() }.exceptionOrNull()
        assertTrue(error is ChatBackendException && error.isStreamIncomplete)
        assertEquals(listOf("first"), models)
    }

    @Test fun explicitOutputLimitNeverFallsBackOrLosesItsType() = runBlocking<Unit> {
        replies.add(Reply(200, """{"message":{"content":"partial"},"done":true,"done_reason":"length"}""" + "\n"))
        val failure = router.model(profile, { true }).failure()
        assertTrue(failure.isOutputTruncated)
        assertEquals(listOf("first"), models)
    }

    @Test fun aLaterTurnDoesNotInheritThePreviousTurnsIdleSocket() = runBlocking<Unit> {
        val binding = router.model(profile, { true })
        replies.addAll(listOf(Reply(200, finish), Reply(200, finish)))
        repeat(2) { assertEquals(ChatEvent.Finish, binding.run().toList().last()) }
        assertEquals(2, requests.size)
        assertEquals(2, connections.distinct().size)
    }

    @Test fun firstRejectionSwitchesOnceWithoutRetryingAnEndpointOrReadingTheKeyTwice() = runBlocking<Unit> {
        var reads = 0
        val binding = router.model(profile, { true }, { reads++; "private-key" }, attempts::add)
        val stream = binding.run()
        assertEquals(0, reads)
        replies.addAll(listOf(Reply(503, retry = "0"), Reply(200, finish), Reply(200, finish)))
        repeat(2) { assertEquals(ChatEvent.Finish, stream.toList().last()) }
        assertEquals(listOf("first", "second", "first"), models)
        assertEquals(2, reads)
        assertEquals(listOf(0, 1, 0), attempts.map { it.candidateIndex })
        assertEquals(listOf(503, null, null), attempts.map { it.httpStatus })
        assertEquals(requests[0]["messages"], requests[1]["messages"])
    }

    @Test fun eachDirectClientReportsOneCompleteUsagePairPerRequest() = runBlocking<Unit> {
        val responses = mapOf(
            ProviderKind.OLLAMA to """{"message":{"content":"ok"},"done":true,"prompt_eval_count":11,"eval_count":7}""",
            ProviderKind.OPENAI to """data: {"choices":[],"usage":{"prompt_tokens":11,"completion_tokens":7}}""",
            ProviderKind.OPENAI_RESPONSES to """data: {"type":"response.completed","response":{"usage":{"input_tokens":11,"output_tokens":7}}}""",
            ProviderKind.GEMINI to """data: {"usageMetadata":{"promptTokenCount":11,"candidatesTokenCount":4,"thoughtsTokenCount":3}}""",
            ProviderKind.ANTHROPIC to """data: {"type":"message_start","message":{"usage":{"input_tokens":11}}}

data: {"type":"message_delta","usage":{"output_tokens":7}}""",
        )
        for ((kind, response) in responses) {
            val usage = mutableListOf<Triple<String, Long, Long>>()
            val observer = ModelRequestObserver { name ->
                { input, output -> usage += Triple(name, input, output) }
            }
            replies += Reply(200, response + "\n\n")
            val events = router.model(profile.copy(kind = kind), { true }).run().flowOn(observer).toList()
            assertEquals(kind.name, ChatEvent.Finish, events.last())
            assertEquals(kind.name, listOf(Triple("first", 11L, 7L)), usage)
        }
    }

    @Test fun allFiveDirectClientsKeepTheirWireFormatAndUseOnlyTheApprovedPair() = runBlocking<Unit> {
        for (kind in listOf(ProviderKind.OPENAI, ProviderKind.OPENAI_RESPONSES, ProviderKind.ANTHROPIC, ProviderKind.GEMINI, ProviderKind.OLLAMA)) {
            models.clear()
            requests.clear()
            replies += Reply(429)
            replies += Reply(200, when (kind) {
                ProviderKind.OLLAMA -> finish
                ProviderKind.OPENAI_RESPONSES -> "data: {\"type\":\"response.completed\",\"response\":{}}\n\n"
                else -> "data: [DONE]\n\n"
            })
            val events = router.model(profile.copy(kind = kind), { true }).run(tools = listOf(tool)).toList()
            assertEquals(kind.name, ChatEvent.Finish, events.last())
            assertEquals(kind.name, listOf("first", "second"), models)
            assertEquals(requests.first() - "model", requests.last() - "model")
            assertTrue(requests.all { "change" in it["tools"].toString() })
        }
    }

    @Test fun toolDiscoveryRetainsActualWrappersAfterSwitching() = runBlocking<Unit> {
        val catalog = ToolSearch(setOf("change"))
        val discover = """{"message":{"role":"assistant","tool_calls":[{"function":{"name":"search_tools","arguments":{"queries":["change"]}}}]},"done":true}""" + "\n"
        val binding = router.model(profile, { true }, toolSearch = catalog)
        replies.addAll(listOf(Reply(503), Reply(200, discover), Reply(200, invoke), Reply(200, finish)))
        val events = binding.run(ToolApprover { false }, catalog.tools() + tool).toList()
        assertEquals(listOf("first", "second", "second", "second"), models)
        assertEquals(1, events.filterIsInstance<ChatEvent.ToolDenied>().size)
        assertTrue(requests.take(2).none { "change" in it["tools"].toString() })
        assertTrue("change" in requests[2]["tools"].toString())
        assertEquals(0, effects)
    }

    @Test fun neverCyclesOrSilentlyRetriesAResponse() = runBlocking<Unit> {
        val binding = router.model(profile, { true }, onAttempt = { error("observer failed") })
        replies.addAll(listOf(Reply(429), Reply(503, retry = "0"), Reply(200, finish)))
        assertEquals(503, binding.failure().statusCode)
        assertEquals(listOf("first", "second"), models)
    }

    @Test fun noDefaultFallbackForAuthRedirectsAmbiguousFailuresAndRetryAfter() = runBlocking<Unit> {
        val single = ModelRouter(candidates).model(profile, { true })
        replies += Reply(429)
        assertEquals(429, single.failure().statusCode)
        val binding = router.model(profile, { true })
        for (status in listOf(400, 401, 403, 408, 500, 502, 504, 307, -1)) {
            replies += Reply(status)
            assertEquals(status.takeIf { it > 0 }, binding.failure().statusCode)
        }
        for (value in listOf("40", "Thu, 01 Jan 2037 00:00:00 GMT", "invalid")) {
            replies += Reply(429, retry = value)
            val error = binding.failure()
            assertEquals(429, error.statusCode)
            when (value) {
                "40" -> assertEquals(40_000L, error.retryAfterMillis)
                "invalid" -> assertEquals(Long.MAX_VALUE, error.retryAfterMillis)
                else -> assertNotNull(error.retryAfterMillis)
            }
        }
        assertEquals(List(13) { "first" }, models)
    }

    @Test fun capabilitySelectionAndStrictPreflightHappenBeforeSecretsOrNetwork() = runBlocking<Unit> {
        var reads = 0
        val routes = ModelRouter(listOf(ModelCandidate("text"), ModelCandidate("vision", supportsImages = true)))
        val image = Message("image", Role.USER, listOf(FilePart("f", "image/png", "data:image/png;base64,AA==")))
        val binding = routes.model(profile, { true }, { reads++; "" })
        binding.failure(listOf(tool))
        val unsupported = image.copy(parts = listOf(FilePart("f", "application/pdf", "https://example.org/ignored")))
        val failure = runCatching {
            binding.backend(emptyList(), "", ToolApprover.AlwaysApprove).stream(listOf(unsupported)).toList()
        }.exceptionOrNull()
        assertTrue(failure is ChatBackendException)
        assertEquals(0, reads)
        replies += Reply(200, finish)
        binding.backend(emptyList(), "", ToolApprover.AlwaysApprove).stream(listOf(image)).toList()
        assertEquals(listOf("vision"), models)
        assertEquals(1, reads)
        assertTrue(runCatching { ModelRouter(candidates, setOf(401)) }.isFailure)
        assertTrue(runCatching { ModelRouter(candidates + candidates.first()) }.isFailure)
        for (kind in ProviderKind.entries.filter { it.serverSideAgent || it == ProviderKind.MOCK }) {
            assertTrue(runCatching { router.model(profile.copy(kind = kind), { true }) }.isFailure)
        }
    }

    @Test fun revocationAfterCredentialReadOrRejectionStopsBeforeTheNextRequest() = runBlocking<Unit> {
        var allowed = true
        router.model(profile, { allowed }, { allowed = false; "" }).failure()
        assertTrue(models.isEmpty())
        allowed = true
        replies += Reply(429)
        router.model(profile, { allowed }, onAttempt = { allowed = false }).failure()
        assertEquals(listOf("first"), models)
    }

    @Test fun aToolStepCommitsTheChosenModelAndTheActionIsNeverReplayed() = runBlocking<Unit> {
        replies.addAll(listOf(Reply(200, invoke), Reply(503), Reply(200, finish)))
        val binding = router.model(profile, { true })
        assertEquals(503, binding.failure(listOf(tool)).statusCode)
        assertEquals(listOf("first", "first"), models)
        assertEquals(1, effects)
    }

    @Test fun changingPermissionDuringApprovalPreventsTheEffect() = runBlocking<Unit> {
        var granted = true
        replies.addAll(listOf(Reply(200, invoke), Reply(200, finish)))
        val binding = router.model(profile, { granted })
        val error = runCatching { binding.run(ToolApprover { granted = false; true }, listOf(tool)).toList() }.exceptionOrNull()
        assertTrue(error is ChatBackendException)
        assertEquals(0, effects)
        assertEquals(listOf("first"), models)
    }

    @Test fun noSwitchAfterPartialOutputOrDownstreamFailure() = runBlocking<Unit> {
        val binding = router.model(profile, { true })
        repeat(120) {
            replies += Reply(200, finish.replace("true", "false") + """{"error":"private-upstream"}""" + "\n")
            binding.failure()
        }
        replies += Reply(200, finish)
        val ex = ChatBackendException("host stopped", statusCode = 503)
        val failure = runCatching { binding.run().collect { throw ex } }.exceptionOrNull()
        assertSame(ex, failure)
        assertEquals(List(121) { "first" }, models)
    }

    @Test fun cancellingAfterTheFirstChunkUnblocksTheReader() = runBlocking<Unit> {
        replies += Reply(-3)
        val started = CompletableDeferred<Unit>()
        val client = launch {
            router.model(profile, { true }, onAttempt = attempts::add).run().collect { started.complete(Unit) }
        }
        try {
            withTimeout(5_000) { started.await() }
            withTimeout(2_500) { client.cancelAndJoin() }
            assertEquals(ModelAttemptOutcome.CANCELLED, attempts.single().outcome)
            assertEquals(listOf("first"), models)
        } finally {
            release.countDown()
        }
    }

    @Test fun cancellationUnblocksAnInFlightCallAndDoesNotSwitch() = runBlocking<Unit> {
        replies += Reply(-2)
        val client = launch { router.model(profile, { true }).run().toList() }
        try {
            withTimeout(5_000) { called.await() }
            withTimeout(2_500) { client.cancelAndJoin() }
            assertTrue(client.isCancelled)
            assertEquals(listOf("first"), models)
        } finally {
            release.countDown()
        }
    }

    @Test fun providerContinuationUsesTheExactOriginalWireItemsAfterRestart() = runBlocking<Unit> {
        val read = object : AgentTool {
            override val name = "read"
            override val description = "Independent read"
            override val parameters = JsonObject(emptyMap())
            override suspend fun execute(arguments: JsonObject): String {
                effects++
                return "saved-value"
            }
        }
        for ((kind, body) in readResponses()) {
            requests.clear()
            effects = 0
            val model = router.model(profile.copy(kind = kind), { true })
            val saved = mutableMapOf<String, ToolStepSnapshot>()
            val rules = ToolStepPolicy(setOf("read"), restore = { saved[it] }, save = { key, snapshot -> saved[key] = snapshot })
            replies += Reply(200, body + "\n\n")
            replies += Reply(500)
            assertTrue(runCatching { model.run(tools = listOf(read)).flowOn(rules).toList() }.isFailure)
            assertEquals(kind.name, 1, saved.size)
            replies += Reply(200, if (kind == ProviderKind.OLLAMA) finish else "data: [DONE]\n\n")
            model.run(tools = listOf(read)).flowOn(rules).toList()
            assertEquals(kind.name, 1, effects)
            assertEquals(kind.name, 3, requests.size)
            assertEquals(kind.name, requests[1], requests[2])
            assertTrue(kind.name, "saved-value" in requests[2].toString())
            if (kind == ProviderKind.GEMINI || kind == ProviderKind.OPENAI_RESPONSES) {
                assertTrue(kind.name, "opaque" in requests[2].toString())
            }
        }
    }

    private fun readResponses() = mapOf(
        ProviderKind.OLLAMA to """{"message":{"tool_calls":[{"id":"a","function":{"name":"read","arguments":{}}}]},"done":true}""",
        ProviderKind.OPENAI to """data: {"choices":[{"delta":{"tool_calls":[{"id":"a","function":{"name":"read","arguments":"{}"}}]}}]}""",
        ProviderKind.OPENAI_RESPONSES to """data: {"type":"response.output_item.done","item":{"type":"reasoning","id":"r","encrypted_content":"opaque"}}

data: {"type":"response.output_item.done","item":{"id":"i","type":"function_call","call_id":"a","name":"read","arguments":"{}"}}

data: {"type":"response.completed","response":{}}""",
        ProviderKind.ANTHROPIC to """data: {"type":"content_block_start","index":0,"content_block":{"type":"tool_use","id":"a","name":"read","input":{}}}

data: {"type":"content_block_delta","index":0,"delta":{"type":"input_json_delta","partial_json":"{}"}}""",
        ProviderKind.GEMINI to """data: {"candidates":[{"content":{"parts":[{"thoughtSignature":"opaque","functionCall":{"id":"a","name":"read","args":{}}}]}}]}""",
    )

    @Test fun backgroundReadsKeepTheNativeExchangeOnEachDirectClient() = runBlocking<Unit> {
        for ((kind, body) in readResponses()) {
            requests.clear()
            val next = CompletableDeferred<Unit>()
            fun toolFor(id: String) = object : AgentTool {
                override val name = id
                override val description = id
                override val parameters = JsonObject(emptyMap())
                override suspend fun execute(arguments: JsonObject): String {
                    if (id == "read") withTimeout(4000) { next.await() } else next.complete(Unit)
                    return "settled-$id"
                }
            }
            val model = router.model(profile.copy(kind = kind), { true })
            val saved = mutableListOf<ToolStepSnapshot>()
            val policy = ToolStepPolicy(setOf("read", "other"), save = { _, row -> saved += row })
                .withBackgroundReads(20)
            replies += Reply(200, body + "\n\n")
            replies += Reply(200, body.replace("\"read\"", "\"other\"").replace("\"a\"", "\"b\"")
                .replace("\"i\"", "\"i2\"").replace("\"r\"", "\"r2\"") + "\n\n")
            replies += Reply(200, if (kind == ProviderKind.OLLAMA) finish else "data: [DONE]\n\n")
            val events = model.run(tools = listOf(toolFor("read"), toolFor("other"))).flowOn(policy).toList()
            assertEquals(kind.name, 3, requests.size)
            assertTrue(kind.name, "pending" in requests[1].toString())
            val last = requests[2].toString()
            assertTrue(kind.name, "settled-read" in last && "settled-other" in last && "pending" !in last)
            assertEquals(listOf("a", "b"), saved.single().calls.keys.toList())
            assertFalse(saved.single().items.toString().contains("pending"))
            assertEquals(2, events.filterIsInstance<ChatEvent.ToolOutput>().count { !it.preliminary })
            assertEquals(ChatEvent.Finish, events.last())
        }
    }

    @Test fun missingReceiptIsDistinctFromReportedZeroAndCacheIsNotAddedTwice() = runBlocking<Unit> {
        val direct = router.model(profile.copy(kind = ProviderKind.OPENAI), { true })
        val receipts = mutableListOf<Pair<Long, Long>>()
        val observer = ModelRequestObserver { _ ->
            { input, output -> receipts += input to output }
        }
        val cases = listOf(
            """{"choices":[]}""",
            """{"choices":[],"usage":{"prompt_tokens":0,"completion_tokens":0}}""",
            """{"choices":[],"usage":{"prompt_tokens":11,"completion_tokens":7,"prompt_tokens_details":{"cached_tokens":8}}}""",
        )
        val reported = cases.map { response ->
            replies += Reply(200, "data: $response\n\ndata: [DONE]\n\n")
            direct.run().flowOn(observer).toList().filterIsInstance<ChatEvent.Usage>().singleOrNull()
        }
        assertEquals(listOf(null, ChatEvent.Usage(0, 0), ChatEvent.Usage(11, 7)), reported)
        // The legacy observer alone cannot distinguish the first two. Both keep a spend hold.
        assertEquals(listOf(0L to 0L, 0L to 0L, 11L to 7L), receipts)
    }

    @Test fun accountingFailureNeverReplaysAnAcceptedRequest() = runBlocking<Unit> {
        val direct = router.model(profile, { true }, onAttempt = { error("private-telemetry") })
        replies += Reply(200, finish)
        val observer = ModelRequestObserver { _ -> { _, _ -> error("private-accounting") } }
        val error = runCatching { direct.run().flowOn(observer).toList() }.exceptionOrNull()
        assertTrue(error is ChatBackendException)
        assertFalse(error.toString().contains("private-"))
        assertEquals(listOf("first"), models)
    }
}
