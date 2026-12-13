package dev.ai.elements.harness

import com.sun.net.httpserver.HttpServer
import dev.ai.elements.core.agent.AgentTool
import dev.ai.elements.core.agent.ToolCallContext
import dev.ai.elements.core.agent.runTool
import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.chat.ToolApprover
import dev.ai.elements.core.chat.ToolDecision
import dev.ai.elements.core.provider.ollama.OllamaBackend
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.*
import org.junit.Test

class ToolLoopDetectionTest {
    private fun tool(
        name: String = "lookup",
        approval: Boolean = false,
        action: suspend (JsonObject) -> String = { "same" },
    ) = object : AgentTool {
        override val name = name
        override val requiresApproval = approval
        override val description = "Lookup"
        override val parameters = JsonObject(emptyMap())
        override suspend fun execute(arguments: JsonObject) = action(arguments)
    }

    private fun script(block: suspend FlowCollector<ChatEvent>.() -> Unit) = ChatBackend { flow(block) }

    private suspend fun ChatBackend.stop(events: MutableList<ChatEvent> = mutableListOf()): ToolLoopException {
        val error = runCatching { stream(emptyList()).toList(events) }.exceptionOrNull()
        assertTrue("Expected loop stop, got $error", error is ToolLoopException)
        return error as ToolLoopException
    }

    @Test fun canonicalObjectsRespectArrayOrderAndPreserveTheLastOutput() = runTest {
        var invoked = 0
        val tools = listOf(tool {
            ToolCallContext.current()!!.progress("working")
            if (++invoked % 2 == 0) """{"b":false,"a":"private-result"}""" else """{"a":"private-result","b":false}"""
        })
        val events = mutableListOf<ChatEvent>()
        val backend = script {
            repeat(8) { index ->
                val args = when (index) {
                    0 -> """{"a":[2,1],"b":"private-input"}"""
                    2 -> """{"b":"private-input","a":[1,2]}"""
                    else -> """{"a":[1,2],"b":"private-input"}"""
                }
                runTool(tools, ToolApprover.AlwaysApprove, "reused", "lookup", args)
            }
        }
        val error = backend.withToolLoopDetection().stop(events)
        assertEquals(ToolLoopPattern.REPEATED_RESULT, error.pattern)
        assertFalse(error.stackTraceToString().contains("private-"))
        assertEquals(4, invoked)
        assertEquals(4, events.filterIsInstance<ChatEvent.ToolOutput>().count { !it.preliminary })
        assertTrue(events.last() is ChatEvent.ToolOutput)
        assertTrue(events.none { it is ChatEvent.ToolError })
    }

    @Test fun repeatedCallsChangingResultsAlternationAndWindowEviction() = runTest {
        var i = 0
        val tools = listOf("a", "b", "c").map { name -> tool(name) { (++i).toString() } }
        fun series(names: String) = script {
            names.forEachIndexed { index, name -> runTool(tools, ToolApprover.AlwaysApprove, "$index", "$name", "{}") }
        }
        assertEquals(ToolLoopPattern.REPEATED_CALL, series("aabaaac").withToolLoopDetection().stop().pattern)
        assertEquals(ToolLoopPattern.ALTERNATING_CALLS, series("cababab").withToolLoopDetection().stop().pattern)
        series("abcabcabc").withToolLoopDetection(4, 3, 3, null).stream(emptyList()).toList()
        series("aaaaaa").withToolLoopDetection(repeatedCallThreshold = null).stream(emptyList()).toList()
        series("abababa").withToolLoopDetection(tools = setOf("c")).stream(emptyList()).toList()
        series("aaaaaa").stream(emptyList()).toList()
    }

    @Test fun deniedCallsProviderEventsAndEditedInputsAreNotConfused() = runTest {
        var calls = 0
        val tools = listOf(tool(approval = true) { calls++; "same" })
        val approve = object : ToolApprover {
            override suspend fun approve(toolCallId: String) = true
            override suspend fun decide(toolCallId: String) =
                ToolDecision(true, editedInput = JsonObject(mapOf("id" to JsonPrimitive(toolCallId))))
        }
        script {
            repeat(7) {
                emit(ChatEvent.ToolInputAvailable("$it", "provider", "{}"))
                emit(ChatEvent.ToolOutput("$it", "same"))
                runTool(tools, ToolApprover { false }, "reused", "lookup", "{}")
                runTool(tools, approve, "$it", "lookup", "{}")
            }
        }.withToolLoopDetection().stream(emptyList()).toList()
        assertEquals(7, calls)
    }

    @Test fun failuresCountButDoNotCollideWithSuccessfulTextOrFiles() = runTest {
        var calls = 0
        val tools = listOf(tool {
            when (++calls) {
                1, 2, 3 -> {
                    ToolCallContext.current()!!.content("image/png", "data:image/png;base64,$calls")
                    "Error: missing"
                }
                4 -> "Error: missing"
                else -> error("missing")
            }
        })
        val events = mutableListOf<ChatEvent>()
        val backend = script { repeat(9) { runTool(tools, ToolApprover.AlwaysApprove, "$it", "lookup", "{}") } }
        assertEquals(ToolLoopPattern.REPEATED_RESULT, backend.withToolLoopDetection(repeatedCallThreshold = null).stop(events).pattern)
        assertEquals(7, calls)
        assertEquals(3, events.filterIsInstance<ChatEvent.ToolError>().size)
        assertEquals(3, events.filterIsInstance<ChatEvent.File>().size)
    }

    @Test fun parallelCollectionsAndFollowUpsNeverShareHistory() = runTest {
        val tools = listOf(tool { yield(); "ok" })
        val backend = script {
            repeat(2) { runTool(tools, ToolApprover.AlwaysApprove, "$it", "lookup", "{}") }
            emit(ChatEvent.Finish)
        }.withToolLoopDetection()
        val stream = backend.stream(emptyList())
        List(8) { async { stream.toList().last() } }.awaitAll().forEach { assertEquals(ChatEvent.Finish, it) }
        assertEquals(ChatEvent.Finish, stream.toList().last())
    }

    @Test fun stopsAtExecutionBoundaryAcrossDispatchersAndBufferedProviders() = runTest {
        for (buffered in listOf(false, true)) {
            var count = 0
            val tools = listOf(tool { count++; "unchanged" })
            suspend fun FlowCollector<ChatEvent>.loop() {
                repeat(10) { runTool(tools, ToolApprover.AlwaysApprove, "$it", "lookup", "{}") }
            }
            val backend = ChatBackend {
                if (buffered) channelFlow { FlowCollector<ChatEvent> { send(it) }.loop() }
                else flow { loop() }.flowOn(Dispatchers.Default)
            }
            val events = mutableListOf<ChatEvent>()
            backend.withToolLoopDetection().stop(events)
            assertEquals(3, count)
            assertEquals(3, events.filterIsInstance<ChatEvent.ToolOutput>().size)
        }
    }

    @Test fun ollamaDoesNotSendAFourthRequestAfterThreeIdenticalResults() = runBlocking<Unit> {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val requests = AtomicInteger()
        server.createContext("/api/chat") { exchange ->
            requests.incrementAndGet()
            exchange.requestBody.use { it.readBytes() }
            val chunk = """{"message":{"role":"assistant","content":"","tool_calls":[{"function":{"name":"lookup","arguments":{}}}]},"done":true}"""
            val bytes = (chunk + "\n").encodeToByteArray()
            exchange.responseHeaders.add("Content-Type", "application/x-ndjson")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val backend = OllamaBackend("http://127.0.0.1:${server.address.port}", "local", tools = listOf(tool()))
            val events = mutableListOf<ChatEvent>()
            assertEquals(ToolLoopPattern.REPEATED_RESULT, backend.withToolLoopDetection().stop(events).pattern)
            assertEquals(3, requests.get())
            assertEquals(3, events.filterIsInstance<ChatEvent.ToolOutput>().size)
        } finally {
            server.stop(0)
        }
    }

    @Test fun invalidThresholdsAreRejectedAndCancellationPropagates() = runTest {
        val cancel = CancellationException("stopped")
        val backend = script { runTool(listOf(tool { throw cancel }), ToolApprover.AlwaysApprove, "one", "lookup", "{}") }
        assertTrue(runCatching { backend.withToolLoopDetection(window = 1) }.isFailure)
        assertTrue(runCatching { backend.withToolLoopDetection(alternatingCallsThreshold = 6) }.isFailure)
        assertTrue(runCatching { backend.withToolLoopDetection(repeatedResultThreshold = 1) }.isFailure)
        assertTrue(runCatching { backend.withToolLoopDetection(repeatedCallThreshold = 11) }.isFailure)
        val failure = runCatching { backend.withToolLoopDetection().stream(emptyList()).toList() }.exceptionOrNull()
        // Coroutines may recover the stack trace by copying CancellationException.
        assertTrue(failure is CancellationException)
        assertEquals(cancel.message, failure?.message)
    }
}
