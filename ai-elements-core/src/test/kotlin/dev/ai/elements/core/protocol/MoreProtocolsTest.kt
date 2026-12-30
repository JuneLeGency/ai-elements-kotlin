package dev.ai.elements.core.protocol

import com.sun.net.httpserver.HttpServer
import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatBackendException
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.agent.AgentTool
import dev.ai.elements.core.agent.BuiltinTools
import dev.ai.elements.core.model.FilePart
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.TextPart
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.flow.flowOn
import dev.ai.elements.core.provider.ModelRequestObserver
import dev.ai.elements.core.provider.withStreamCompletionCheck
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import dev.ai.elements.core.protocol.agui.AgUiBackend
import dev.ai.elements.core.provider.anthropic.AnthropicBackend
import dev.ai.elements.core.provider.gemini.GeminiBackend
import dev.ai.elements.core.provider.ollama.OllamaBackend
import dev.ai.elements.core.provider.openai.OpenAiChatBackend
import dev.ai.elements.core.provider.openai.OpenAiResponsesBackend
import dev.ai.elements.core.protocol.aisdk.UiMessageStreamBackend

/** Fixture tests for the remaining wire protocols and gateway edge cases. */
class MoreProtocolsTest {

    private lateinit var server: HttpServer
    private val responses = ArrayDeque<Triple<Int, String, String>>()
    private val requests = CopyOnWriteArrayList<String>()
    private val base get() = "http://127.0.0.1:${server.address.port}"

    @Before
    fun setUp() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            requests += exchange.requestMethod + " " + exchange.requestURI + "\n" +
                exchange.requestBody.use { String(it.readBytes()) }
            val (code, type, body) = synchronized(responses) { responses.removeFirst() }
            val bytes = body.toByteArray()
            exchange.responseHeaders.add("Content-Type", type)
            exchange.sendResponseHeaders(code, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
    }

    @After
    fun tearDown() = server.stop(0)

    private fun respond(body: String, type: String = "text/event-stream", code: Int = 200) =
        responses.addLast(Triple(code, type, body.trimIndent()))

    private val history = listOf(Message("m1", Role.USER, listOf(TextPart("p1", "Time in Tokyo?"))))
    private fun ChatBackend.events(h: List<Message> = history) = runBlocking { stream(h).toList() }
    private fun List<ChatEvent>.text() = filterIsInstance<ChatEvent.TextDelta>().joinToString("") { it.delta }

    @Test
    fun aiSdkV4DataStream_isDetectedAutomatically() {
        respond(
            """
            f:{"messageId":"step_1"}
            g:"Checking the clock."
            9:{"toolCallId":"c1","toolName":"get_current_time","args":{"timezone":"Asia/Tokyo"}}
            a:{"toolCallId":"c1","result":"12:00 JST"}
            e:{"finishReason":"tool-calls","usage":{"promptTokens":10,"completionTokens":5}}
            0:"It is "
            0:"noon.\n"
            h:{"sourceType":"url","id":"s1","url":"https://time.is","title":"Time.is"}
            d:{"finishReason":"stop"}
            """,
            type = "text/plain; charset=utf-8",
        )
        val events = UiMessageStreamBackend("$base/api/chat").events()
        assertEquals("It is noon.\n", events.text())
        assertTrue(events.contains(ChatEvent.ToolOutput("c1", "12:00 JST")))
        assertTrue(events.contains(ChatEvent.Usage(10, 5)))
        assertTrue(events.contains(ChatEvent.SourceUrl("s1", "https://time.is", "Time.is")))
        // Reasoning (step 0) and text (step 1) are separate parts, in order.
        assertEquals("r0", events.filterIsInstance<ChatEvent.ReasoningDelta>().single().id)
        assertTrue(events.filterIsInstance<ChatEvent.TextDelta>().all { it.id == "t1" })
    }

    @Test
    fun openAiResponses_runsToolLoopAndEchoesItems() {
        respond(
            """
            event: response.output_item.added
            data: {"type":"response.output_item.added","item":{"id":"rs_1","type":"reasoning","summary":[]}}

            event: response.reasoning_summary_text.delta
            data: {"type":"response.reasoning_summary_text.delta","item_id":"rs_1","delta":"Need the tool."}

            event: response.output_item.done
            data: {"type":"response.output_item.done","item":{"id":"rs_1","type":"reasoning","encrypted_content":"enc"}}

            event: response.output_item.added
            data: {"type":"response.output_item.added","item":{"id":"fc_1","type":"function_call","call_id":"call_1","name":"calculate"}}

            event: response.function_call_arguments.delta
            data: {"type":"response.function_call_arguments.delta","item_id":"fc_1","delta":"{\"expression\":\"2+2\"}"}

            event: response.output_item.done
            data: {"type":"response.output_item.done","item":{"id":"fc_1","type":"function_call","call_id":"call_1","name":"calculate","arguments":"{\"expression\":\"2+2\"}"}}

            event: response.completed
            data: {"type":"response.completed","response":{"usage":{"input_tokens":30,"output_tokens":12}}}
            """,
        )
        respond(
            """
            event: response.output_text.delta
            data: {"type":"response.output_text.delta","item_id":"msg_1","delta":"Four."}

            event: response.output_text.done
            data: {"type":"response.output_text.done","item_id":"msg_1"}

            event: response.completed
            data: {"type":"response.completed","response":{"usage":{"input_tokens":50,"output_tokens":3}}}
            """,
        )
        val events = OpenAiResponsesBackend(base, "m", tools = BuiltinTools).withReasoningEffort("low").events()
        assertTrue(requests.all { it.contains(""""reasoning":{"effort":"low"}""") })
        assertTrue(events.contains(ChatEvent.ReasoningDelta("rs_1", "Need the tool.")))
        assertTrue(events.contains(ChatEvent.ToolOutput("call_1", "4")))
        assertEquals("Four.", events.text())
        assertEquals(ChatEvent.Finish, events.last())
        val second = requests[1]
        assertTrue(second, second.contains(""""encrypted_content":"enc""""))
        assertTrue(second, second.contains(""""type":"function_call_output","call_id":"call_1","output":"4""""))
    }

    @Test
    fun ollamaNative_ndjsonWithThinkingToolsAndUsage() {
        respond(
            """
            {"message":{"role":"assistant","content":"","thinking":"hmm"},"done":false}
            {"message":{"role":"assistant","content":"","tool_calls":[{"id":"call_a","function":{"name":"calculate","arguments":{"expression":"3*3"}}}]},"done":false}
            {"message":{"role":"assistant","content":""},"done":true,"prompt_eval_count":20,"eval_count":7}
            """,
            type = "application/x-ndjson",
        )
        respond(
            """
            {"message":{"role":"assistant","content":"Nine"},"done":false}
            {"message":{"role":"assistant","content":""},"done":true,"prompt_eval_count":40,"eval_count":2}
            """,
            type = "application/x-ndjson",
        )
        val events = OllamaBackend(base, "qwen3", tools = BuiltinTools).events()
        assertTrue(events.any { it is ChatEvent.ReasoningDelta && it.delta == "hmm" })
        assertTrue(events.contains(ChatEvent.ToolOutput("call_a", "9")))
        assertEquals("Nine", events.text())
        assertEquals(listOf(ChatEvent.Usage(20, 7), ChatEvent.Usage(40, 2)), events.filterIsInstance<ChatEvent.Usage>())
        assertTrue(requests[1], requests[1].contains(""""role":"tool","tool_name":"calculate","content":"9""""))
    }

    @Test
    fun gemini_thoughtsFunctionCallsAndSignatures() {
        respond(
            """
            data: {"candidates":[{"content":{"role":"model","parts":[{"text":"Plan: use the tool.","thought":true}]}}]}

            data: {"candidates":[{"content":{"role":"model","parts":[{"functionCall":{"name":"calculate","args":{"expression":"5*5"}},"thoughtSignature":"sig=="}]}}],"usageMetadata":{"promptTokenCount":11,"candidatesTokenCount":4,"thoughtsTokenCount":6}}
            """,
        )
        respond(
            """
            data: {"candidates":[{"content":{"role":"model","parts":[{"text":"25"}]},"finishReason":"STOP"}]}
            """,
        )
        val events = GeminiBackend(base, "gemini-x", "key", tools = BuiltinTools).events()
        assertTrue(events.any { it is ChatEvent.ReasoningDelta && it.delta == "Plan: use the tool." })
        assertEquals("25", events.filterIsInstance<ChatEvent.ToolOutput>().single().output)
        assertEquals("25", events.text())
        assertTrue(events.contains(ChatEvent.Usage(11, 10)))
        val first = requests[0]
        assertTrue(first, first.startsWith("POST /v1beta/models/gemini-x:streamGenerateContent?alt=sse"))
        val second = requests[1]
        assertTrue(second, second.contains(""""thoughtSignature":"sig==""""))
        assertTrue(second, second.contains(""""functionResponse":{"""))
    }

    @Test
    fun agUi_mapsEvents() {
        respond(
            """
            data: {"type":"RUN_STARTED","threadId":"t","runId":"r"}

            data: {"type":"REASONING_MESSAGE_START","messageId":"rm1","role":"reasoning"}

            data: {"type":"REASONING_MESSAGE_CONTENT","messageId":"rm1","delta":"think"}

            data: {"type":"REASONING_MESSAGE_END","messageId":"rm1"}

            data: {"type":"TOOL_CALL_START","toolCallId":"tc1","toolCallName":"get_current_time"}

            data: {"type":"TOOL_CALL_ARGS","toolCallId":"tc1","delta":"{\"timezone\":\"UTC\"}"}

            data: {"type":"TOOL_CALL_END","toolCallId":"tc1"}

            data: {"type":"TOOL_CALL_RESULT","messageId":"x","toolCallId":"tc1","content":"12:00"}

            data: {"type":"TEXT_MESSAGE_START","messageId":"tm1","role":"assistant"}

            data: {"type":"TEXT_MESSAGE_CONTENT","messageId":"tm1","delta":"Noon."}

            data: {"type":"TEXT_MESSAGE_END","messageId":"tm1"}

            data: {"type":"RUN_FINISHED","threadId":"t","runId":"r"}
            """,
        )
        val events = AgUiBackend("$base/api/agui").events()
        assertEquals(
            listOf(
                ChatEvent.ReasoningDelta("rm1", "think"),
                ChatEvent.ReasoningEnd("rm1"),
                ChatEvent.ToolInputStart("tc1", "get_current_time"),
                ChatEvent.ToolInputDelta("tc1", """{"timezone":"UTC"}"""),
                ChatEvent.ToolInputAvailable("tc1", "get_current_time", """{"timezone":"UTC"}"""),
                ChatEvent.ToolOutput("tc1", "12:00"),
                ChatEvent.TextDelta("tm1", "Noon."),
                ChatEvent.TextEnd("tm1"),
                ChatEvent.Finish,
            ),
            events,
        )
        assertTrue(requests[0], requests[0].contains(""""messages":[{"id":"m1","role":"user","content":"Time in Tokyo?"}]"""))
    }

    @Test
    fun jsonErrorWith200_isReportedNotSwallowed() {
        respond("""{"status":"435","msg":"Model not support","body":null}""", type = "application/json")
        val error = runCatching { OpenAiChatBackend(base, "m").events() }.exceptionOrNull()
        assertTrue(error is ChatBackendException)
        assertEquals("Provider returned a non-streaming response: Model not support", error!!.message)
    }

    @Test
    fun deniedTool_isNotExecutedAndModelIsTold() {
        var ran = false
        val dangerous = object : AgentTool {
            override val name = "delete_files"
            override val description = "Deletes files"
            override val parameters: JsonObject = buildJsonObject { put("type", "object") }
            override val requiresApproval = true
            override suspend fun execute(arguments: JsonObject): String { ran = true; return "deleted" }
        }
        respond(
            """
            data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c9","function":{"name":"delete_files","arguments":"{}"}}]}}]}

            data: [DONE]
            """,
        )
        respond("""
            data: {"choices":[{"delta":{"content":"OK, I won't."}}]}

            data: [DONE]
            """)
        val events = OpenAiChatBackend(base, "m", tools = listOf(dangerous), approver = { false }).events()
        assertTrue(!ran)
        assertTrue(events.contains(ChatEvent.ToolApprovalRequest("c9")))
        assertTrue(events.contains(ChatEvent.ToolDenied("c9")))
        assertTrue(requests[1], requests[1].contains("denied"))
    }

    @Test
    fun imageAttachments_useEachProvidersFormat() {
        val withImage = listOf(
            Message(
                "m1", Role.USER,
                listOf(FilePart("f", "image/png", "data:image/png;base64,AAAA"), TextPart("t", "What is this?")),
            ),
        )
        val done = "data: [DONE]\n"
        respond(done); OpenAiChatBackend(base, "m").events(withImage)
        respond(""); AnthropicBackend(base, "m", "k").events(withImage)
        respond("", type = "application/x-ndjson"); OllamaBackend(base, "m").events(withImage)
        respond(""); GeminiBackend(base, "m", "k").events(withImage)
        assertTrue(requests[0], requests[0].contains(""""type":"image_url","image_url":{"url":"data:image/png;base64,AAAA"}"""))
        assertTrue(requests[1], requests[1].contains(""""source":{"type":"base64","media_type":"image/png","data":"AAAA"}"""))
        assertTrue(requests[2], requests[2].contains(""""images":["AAAA"]"""))
        assertTrue(requests[3], requests[3].contains(""""inlineData":{"mimeType":"image/png","data":"AAAA"}"""))
    }

    @Test
    fun uiStream_dataPartsAndUsageMetadata() {
        respond(
            """
            data: {"type":"data-plan","id":"p1","data":{"title":"Plan","steps":[]}}

            data: {"type":"message-metadata","messageMetadata":{"usage":{"inputTokens":12,"outputTokens":34}}}

            data: {"type":"finish"}
            """,
        )
        val events = UiMessageStreamBackend("$base/api/chat").events()
        val data = events.filterIsInstance<ChatEvent.Data>().single()
        assertEquals("p1", data.id)
        assertEquals("plan", data.name)
        assertTrue(events.contains(ChatEvent.Usage(12, 34)))
    }

    @Test
    fun protocolBackends_skipEmptyUsageObjectsAndKeepExplicitZero() {
        respond(
            """
            data: {"type":"message-metadata","messageMetadata":{"usage":{}}}

            data: {"type":"finish"}
            """,
        )
        assertTrue(UiMessageStreamBackend("$base/api/chat").events().filterIsInstance<ChatEvent.Usage>().isEmpty())

        respond(
            """
            data: {"type":"message-metadata","messageMetadata":{"usage":{"inputTokens":0,"outputTokens":0}}}

            data: {"type":"finish"}
            """,
        )
        assertEquals(
            listOf(ChatEvent.Usage(0, 0)),
            UiMessageStreamBackend("$base/api/chat").events().filterIsInstance<ChatEvent.Usage>(),
        )

        respond(
            """
            data: {"type":"RUN_STARTED","threadId":"t","runId":"r"}

            data: {"type":"RUN_FINISHED","threadId":"t","runId":"r","usage":[{}]}
            """,
        )
        assertTrue(AgUiBackend("$base/agui").events().filterIsInstance<ChatEvent.Usage>().isEmpty())

        respond(
            """
            data: {"type":"RUN_STARTED","threadId":"t","runId":"r"}

            data: {"type":"RUN_FINISHED","threadId":"t","runId":"r","usage":[{"inputTokens":0,"outputTokens":0}]}
            """,
        )
        assertEquals(
            listOf(ChatEvent.Usage(0, 0)),
            AgUiBackend("$base/agui").events().filterIsInstance<ChatEvent.Usage>(),
        )
    }

    @Test
    fun openAiChat_preservesAssistantContentSplitsToolNameAndSetsReasoningEffort() {
        respond(
            """
            data: {"choices":[{"delta":{"content":"Checking "}}]}

            data: {"choices":[{"delta":{"content":"math."}}]}

            data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c1","function":{"name":"cal","arguments":""}}]}}]}

            data: {"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"name":"culate"}}]}}]}

            data: {"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"{\"expression\":\"2+3\"}"}}]}}]}

            data: {"choices":[{"delta":{},"finish_reason":"tool_calls"}]}

            data: [DONE]
            """,
        )
        respond(
            """
            data: {"choices":[{"delta":{"content":"5"}}]}

            data: {"choices":[{"delta":{},"finish_reason":"stop"}]}

            data: [DONE]
            """,
        )
        val events = OpenAiChatBackend(base, "m", tools = BuiltinTools).withReasoningEffort("low").events()
        assertTrue(requests.all { it.contains(""""reasoning_effort":"low"""") })
        assertEquals(listOf(ChatEvent.ToolInputStart("c1", "calculate")), events.filterIsInstance<ChatEvent.ToolInputStart>())
        assertEquals("5", events.filterIsInstance<ChatEvent.ToolOutput>().single().output)
        assertTrue(requests[1], requests[1].contains(""""role":"assistant","content":"Checking math.","tool_calls":"""))
    }

    @Test fun recordedReplyWithoutItsTerminalFramesCannotFinish() = runBlocking<Unit> {
        val normal = requireNotNull(javaClass.getResource("/fixtures/providers/qwen4-complete.sse")).readText()
        val interrupted = normal.substringBeforeLast("data: [DONE]").substringBeforeLast("data:")
        val legacy = OpenAiChatBackend(base, "m")
        val backend = legacy.withStreamCompletionCheck()
        respond(interrupted)
        assertEquals("12345", legacy.events().text())
        respond(normal)
        assertEquals("12345", backend.events().text())
        respond(interrupted)
        val events = mutableListOf<ChatEvent>()
        val failure = runCatching { backend.stream(history).toList(events) }.exceptionOrNull()
        assertEquals("12345", events.text())
        assertTrue(failure is ChatBackendException && failure.isStreamIncomplete && !failure.isOutputTruncated)
        assertTrue(ChatEvent.Finish !in events)
    }

    @Test fun checkedStepsAcceptProviderSpecificEndSignalsAndRefuseTrailingDamage() {
        fun sse(frame: String) = "data: $frame\n\n"
        val chat = OpenAiChatBackend(base, "m").withStreamCompletionCheck()
        val content = sse("""{"choices":[{"delta":{"content":"ok"}}]}""")
        val stop = sse("""{"choices":[{"delta":{},"finish_reason":"stop"}]}""")
        val done = sse("[DONE]")
        for (suffix in listOf(stop, done, stop + done)) {
            respond(content + suffix)
            assertEquals(ChatEvent.Finish, chat.events().last())
        }
        for (broken in listOf(content + sse("{broken") + done, stop + content, done + content)) {
            respond(broken)
            val failure = runCatching { chat.events() }.exceptionOrNull()
            assertTrue(failure is ChatBackendException && failure.isStreamIncomplete)
        }
        respond(sse("""{"type":"response.completed","response":{"status":"completed"}}"""))
        assertEquals(ChatEvent.Finish, OpenAiResponsesBackend(base, "m").withStreamCompletionCheck().events().last())
        respond(sse("""{"type":"message_stop"}"""))
        assertEquals(ChatEvent.Finish, AnthropicBackend(base, "m", "key").withStreamCompletionCheck().events().last())
        respond(sse("""{"candidates":[{"finishReason":"STOP"}]}"""))
        assertEquals(ChatEvent.Finish, GeminiBackend(base, "m", "key").withStreamCompletionCheck().events().last())
        respond("""{"message":{"content":"ok"},"done":true}""", "application/x-ndjson")
        assertEquals("ok", OllamaBackend(base, "m").withStreamCompletionCheck().events().text())
    }

    @Test fun anEarlierCompletedStepCannotAuthorizeAnInterruptedContinuation() {
        var calls = 0
        val tool = object : AgentTool {
            override val name = "save_note"
            override val description = name
            override val parameters = buildJsonObject { put("type", "object") }
            override suspend fun execute(arguments: JsonObject): String { calls++; return "saved" }
        }
        val call = """{"message":{"role":"assistant","tool_calls":[{"function":{"name":"save_note","arguments":{}}}]},"done":false}"""
        respond(call + "\n" + """{"done":true}""", "application/x-ndjson")
        respond(call, "application/x-ndjson")
        val failure = runCatching {
            OllamaBackend(base, "m", tools = listOf(tool), maxSteps = 2).withStreamCompletionCheck().events()
        }.exceptionOrNull()
        assertTrue(failure is ChatBackendException && failure.isStreamIncomplete)
        assertEquals(1, calls)
        assertEquals(2, requests.size)
    }

    @Test fun missingTerminalFrameBlocksEveryLocalBatch() = runBlocking<Unit> {
        var executed = 0
        val tools = listOf(object : AgentTool {
            override val name = "save_note"
            override val description = name
            override val parameters = buildJsonObject { put("type", "object") }
            override suspend fun execute(arguments: JsonObject): String { executed++; return "saved" }
        })
        fun sse(frame: String) = "data: $frame\n\n"
        val cases = listOf(
            OpenAiChatBackend(base, "m", tools = tools, maxSteps = 1) to sse(
                """{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c","function":{"name":"save_note","arguments":"{}"}}]}}]}"""),
            OpenAiResponsesBackend(base, "m", tools = tools, maxSteps = 1) to sse(
                """{"type":"response.output_item.done","item":{"type":"function_call","id":"f","call_id":"c","name":"save_note","arguments":"{}"}}"""),
            GeminiBackend(base, "m", "key", tools = tools, maxSteps = 1) to sse(
                """{"candidates":[{"content":{"parts":[{"functionCall":{"name":"save_note","args":{}}}]}}]}"""),
            AnthropicBackend(base, "m", "key", tools = tools, maxSteps = 1) to sse(
                """{"type":"content_block_start","index":0,"content_block":{"type":"tool_use","id":"c","name":"save_note","input":{}}}"""),
            OllamaBackend(base, "m", tools = tools, maxSteps = 1) to
                """{"message":{"role":"assistant","tool_calls":[{"function":{"name":"save_note","arguments":{}}}]},"done":false}"""
        )
        val blocked = cases.map { (backend, body) ->
            respond(body, if (backend is OllamaBackend) "application/x-ndjson" else "text/event-stream")
            val events = mutableListOf<ChatEvent>()
            val failure = runCatching { backend.withStreamCompletionCheck().stream(history).toList(events) }.exceptionOrNull()
            failure is ChatBackendException && failure.isStreamIncomplete && events.none { it is ChatEvent.ToolInputAvailable || it is ChatEvent.Finish }
        }
        assertEquals(0, executed)
        assertTrue(blocked.all { it })
    }

    // Terminal frames recorded on qwen4-35b-a3b-nvfp4 with max_tokens=1.
    // Only the finish flag and usage are retained. The leading text is synthetic.
    @Test fun lengthAfterVisibleTextNeverFinishesAndRetainsTrailingUsage() = runBlocking<Unit> {
        val terminal = requireNotNull(javaClass.getResource("/fixtures/providers/qwen4-length.sse")).readText()
        respond("""data: {"choices":[{"delta":{"content":"partial"}}]}""" + "\n\n" + terminal)
        val events = mutableListOf<ChatEvent>()
        val charges = mutableListOf<Pair<Long, Long>>()
        val meter = ModelRequestObserver { _ -> { input, output -> charges.add(input to output); Unit } }
        val failure = runCatching {
            OpenAiChatBackend(base, "m").stream(history).flowOn(meter).toList(events)
        }.exceptionOrNull()
        assertEquals(listOf(36L to 1L), charges)
        assertEquals("partial", events.text())
        assertEquals(ChatEvent.Usage(36, 1), events.filterIsInstance<ChatEvent.Usage>().single())
        assertTrue(failure is ChatBackendException && failure.isOutputTruncated)
        assertTrue(ChatEvent.Finish !in events)
    }

    @Test fun slowCollectorsKeepPartialOutputAndUsageBeforeTheLimit() = runBlocking<Unit> {
        val terminal = requireNotNull(javaClass.getResource("/fixtures/providers/qwen4-length.sse")).readText()
        val chunk = """data: {"choices":[{"delta":{"content":"x"}}]}""" + "\n\n"
        respond(chunk.repeat(16) + terminal)
        val events = mutableListOf<ChatEvent>()
        val failure = runCatching {
            OpenAiChatBackend(base, "m").stream(history).collect {
                events += it
                if (events.size == 1) kotlinx.coroutines.delay(80)
            }
        }.exceptionOrNull()
        assertTrue(failure is ChatBackendException && failure.isOutputTruncated)
        assertEquals("x".repeat(16), events.text())
        assertEquals(ChatEvent.Usage(36, 1), events.filterIsInstance<ChatEvent.Usage>().single())
    }

    @Test fun nonLengthIncompleteIsNeverAcceptedOrMisclassifiedAsLength() {
        respond("""data: {"type":"response.incomplete","response":{"incomplete_details":{"reason":"content_filter"}}}""")
        val failure = runCatching { OpenAiResponsesBackend(base, "m").events() }.exceptionOrNull()
        assertTrue(failure is ChatBackendException && !failure.isOutputTruncated)
    }

    @Test fun explicitOutputLimitsBlockEvenSyntacticallyCompleteToolArguments() = runBlocking<Unit> {
        var executions = 0
        val tools = listOf(object : AgentTool {
            override val name = "save_note"
            override val description = name
            override val parameters = buildJsonObject { put("type", "object") }
            override suspend fun execute(arguments: JsonObject): String { executions++; return "saved" }
        })
        fun sse(vararg frames: String) = frames.joinToString("\n\n") { "data: $it" } + "\n\n"
        val cases = listOf(
            OpenAiChatBackend(base, "m", tools = tools, maxSteps = 1) to sse(
                """{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c","function":{"name":"save_note","arguments":"{}"}}]},"finish_reason":"length"}]}""",
                """{"choices":[],"usage":{"completion_tokens":3}}"""),
            OpenAiResponsesBackend(base, "m", tools = tools, maxSteps = 1) to sse(
                """{"type":"response.output_item.done","item":{"type":"function_call","id":"f","call_id":"c","name":"save_note","arguments":"{}"}}""",
                """{"type":"response.incomplete","response":{"status":"incomplete","incomplete_details":{"reason":"max_output_tokens"},"usage":{"output_tokens":3}}}"""),
            GeminiBackend(base, "m", "key", tools = tools, maxSteps = 1) to sse(
                """{"candidates":[{"content":{"parts":[{"functionCall":{"name":"save_note","args":{}}}]}}]}""",
                """{"candidates":[{"finishReason":"MAX_TOKENS"}],"usageMetadata":{"candidatesTokenCount":3}}"""),
            AnthropicBackend(base, "m", "key", tools = tools, maxSteps = 1) to sse(
                """{"type":"content_block_start","index":0,"content_block":{"type":"tool_use","id":"c","name":"save_note","input":{}}}""",
                """{"type":"content_block_stop","index":0}""",
                """{"type":"message_delta","delta":{"stop_reason":"max_tokens"},"usage":{"output_tokens":3}}""",
                """{"type":"message_stop"}"""),
            OllamaBackend(base, "m", tools = tools, maxSteps = 1) to
                """{"message":{"role":"assistant","tool_calls":[{"function":{"name":"save_note","arguments":{}}}]},"done":true,"done_reason":"length","eval_count":3}"""
        )
        val blocked = mutableListOf<Boolean>()
        for ((backend, body) in cases) {
            respond(body, if (backend is OllamaBackend) "application/x-ndjson" else "text/event-stream")
            val events = mutableListOf<ChatEvent>()
            val failure = runCatching { backend.stream(history).toList(events) }.exceptionOrNull()
            blocked += failure is ChatBackendException && failure.isOutputTruncated && ChatEvent.Finish !in events &&
                events.none { it is ChatEvent.ToolInputAvailable } &&
                events.filterIsInstance<ChatEvent.Usage>().sumOf { it.outputTokens } == 3
        }
        assertEquals(0, executions)
        assertEquals(List(cases.size) { true }, blocked)
    }

    @Test
    fun openAiChat_failsOnLengthTruncation() {
        var executed = false
        val tool = object : AgentTool {
            override val name = "save_note"
            override val description = "Save note"
            override val parameters: JsonObject = buildJsonObject { put("type", "object") }
            override suspend fun execute(arguments: JsonObject): String {
                executed = true
                return "saved"
            }
        }
        respond(
            """
            data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c1","function":{"name":"save_note","arguments":"{\"text\":\"cut"}}]}}]}

            data: {"choices":[{"delta":{},"finish_reason":"length"}]}

            data: [DONE]
            """,
        )
        val truncatedTool = runCatching { OpenAiChatBackend(base, "m", tools = listOf(tool)).events() }.exceptionOrNull()
        assertTrue(truncatedTool is ChatBackendException)
        assertTrue(!executed)

        respond(
            """
            data: {"choices":[{"delta":{"reasoning_content":"still thinking"}}]}

            data: {"choices":[{"delta":{},"finish_reason":"length"}]}

            data: [DONE]
            """,
        )
        val truncatedEmpty = runCatching { OpenAiChatBackend(base, "m").events() }.exceptionOrNull()
        assertTrue(truncatedEmpty is ChatBackendException)
    }
}
