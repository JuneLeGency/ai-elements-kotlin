package dev.ai.elements.samples.inspection

import com.sun.net.httpserver.HttpServer
import dev.ai.elements.core.agent.AgentTool
import dev.ai.elements.core.agent.StaticCapability
import dev.ai.elements.core.agent.ToolCallContext
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.core.model.FilePart
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.TextPart
import dev.ai.elements.harness.AgentHarness
import dev.ai.elements.harness.HistoryWindow
import dev.ai.elements.harness.ModelCandidate
import dev.ai.elements.harness.ModelRouter
import dev.ai.elements.harness.runtime.FileTaskSpend
import dev.ai.elements.harness.runtime.FileTaskStore
import dev.ai.elements.harness.runtime.FileToolSteps
import dev.ai.elements.harness.runtime.ModelPrice
import dev.ai.elements.harness.runtime.SpendLimits
import dev.ai.elements.harness.runtime.TaskPolicy
import dev.ai.elements.harness.runtime.TaskRuntime
import dev.ai.elements.harness.runtime.selectedCapabilities
import java.math.BigDecimal
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Additional APIs in 4bbd8d4 and later. Excluded from the 0.6.0 build. */
class InspectionCandidateTest {
    @get:Rule val dir = TemporaryFolder()
    private val imageB get() = fixturePng
    private val fixture = Inspection(opaque(), opaque())
    private val b = fixture.evidence(Photo.B)

    @Test fun nativeLoopDeliversOnlyBAndCheckpointsOnlyTheSafePrefix() = runExercise()
    @Test fun noUploadWhenOnlyOneRequestFits() = runExercise(lowBalance = true)
    @Test fun noUploadWhenGrantIsWithdrawn() = runExercise(revoke = true)

    private fun runExercise(lowBalance: Boolean = false, revoke: Boolean = false) = runBlocking<Unit> {
        val history = listOf(
            Message("old", Role.USER, listOf(TextPart("t", "previous attachment ${b.id}"))),
            Message("reply", Role.ASSISTANT, listOf(TextPart("r", "unreadable"))),
            Message("question", Role.USER, listOf(TextPart("q", "review a field"))),
        )
        assertEquals(listOf(history.last()), HistoryWindow(1, preserveFirstTurn = false).select(history).messages)
        val page = fixture.refs.reversed().chunked(1).single { it.single().id == b.id }
        val grant = AtomicBoolean(true)
        val opened = CopyOnWriteArrayList<String>()
        val access = Access(fixture.owner, fixture.conversation) { ref ->
            opened += ref.id
            FilePart(ref.id, "image/png", "data:image/png;base64,$imageB", "private-path.png")
        }
        val requests = CopyOnWriteArrayList<JsonObject>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            exchange.use {
                requests += Json.parseToJsonElement(it.requestBody.bufferedReader().readText()).jsonObject
                val message = when (requests.size) {
                    1 -> """{"tool_calls":[{"id":"read","function":{"name":"safe_status","arguments":{}}}]}"""
                    2 -> {
                        if (revoke) grant.set(false)
                        """{"tool_calls":[{"id":"photo","function":{"name":"open_evidence","arguments":{"ref":"${b.id}","field":"/reading"}}}]}"""
                    }
                    else -> """{"content":"RAW-PROVIDER 8.1000"}"""
                }
                val body = """{"message":$message,"done":true,"prompt_eval_count":2,"eval_count":1}"""
                it.responseHeaders.add("Content-Type", "application/x-ndjson")
                it.sendResponseHeaders(200, body.length.toLong())
                it.responseBody.write(body.encodeToByteArray())
            }
        }
        server.start()
        try {
            val profile = ProviderProfile("fixture", "Local", ProviderKind.OLLAMA, "http://127.0.0.1:${server.address.port}", "meter")
            val candidate = ModelCandidate(profile.model, supportsTools = true, supportsImages = true)
            val router = ModelRouter(listOf(candidate))
            val spend = FileTaskSpend(dir.root.resolve("spend"), fixture.owner)
            val steps = FileToolSteps(dir.root.resolve("steps"), fixture.owner)
            val ceiling = if (lowBalance) BigDecimal.ONE else BigDecimal.TEN
            val limits = SpendLimits(ceiling, ceiling, BigDecimal.ONE)
            val rates = mapOf("meter" to ModelPrice(BigDecimal.ONE, BigDecimal.ONE))
            val read = setOf("safe_status")
            val allowed = read + "open_evidence"
            fun granted() = grant.get() && access.verify(fixture, b, Purpose.REVIEW) == Code.OK
            val status = object : AgentTool {
                override val name = "safe_status"
                override val description = "Read an anonymous status"
                override val parameters = JsonObject(emptyMap())
                override suspend fun execute(arguments: JsonObject) = "ready"
            }
            val photo = object : AgentTool {
                override val name = "open_evidence"
                override val description = "Review one field"
                override val parameters = JsonObject(emptyMap())
                override suspend fun execute(arguments: JsonObject): String {
                    check(granted() && candidate.supportsImages && opened.isEmpty())
                    check(arguments.keys == setOf("ref", "field") && arguments.getValue("field").jsonPrimitive.content == "/reading")
                    val ref = page.single { it.id == arguments.getValue("ref").jsonPrimitive.content }
                    check(ref == b)
                    val file = access.image(ref)
                    check(granted() && file.id == b.id)
                    requireNotNull(ToolCallContext.current()).content(file.mediaType, file.url)
                    return "Approved B only"
                }
            }
            val tasks = TaskRuntime(this, FileTaskStore(dir.root.resolve("tasks")), policy = {
                TaskPolicy(timeoutMillis = 10_000, maxTaskToolCalls = 2, allowedTools = allowed,
                    readOnlyTools = read, allowLocalRestart = true)
            }) { task, approver ->
                val paid = spend.model(task, router, profile, limits, rates, ::granted)
                // FileToolSteps installs ToolStepPolicy. Only the synthetic, non-sensitive
                // first exchange is eligible. A real sensitive model loop must skip native persistence.
                val model = steps.bind(task, paid, read, stillAuthorized = ::granted)
                val agent = AgentHarness(model, capabilities = {
                    selectedCapabilities(setOf("case"), mapOf("case" to { StaticCapability(tools = listOf(status, photo)) })) { granted() }
                }).backend(approver)
                ChatBackend { messages -> flow {
                    val raw = StringBuilder()
                    agent.stream(messages).collect { event ->
                        when (event) {
                            is ChatEvent.Usage -> emit(event)
                            is ChatEvent.ToolInputAvailable -> {
                                check(event.id in setOf("read", "photo") && event.name in allowed)
                                emit(ChatEvent.ToolInputAvailable(event.id, event.name, "{}"))
                            }
                            is ChatEvent.ToolOutput -> if (!event.preliminary) emit(ChatEvent.ToolOutput(event.id, "checked"))
                            is ChatEvent.TextDelta -> raw.append(event.delta)
                            is ChatEvent.Error, is ChatEvent.ToolError -> error("REJECTED")
                            else -> Unit
                        }
                    }
                    val parsed = equipmentValidator.check(b, Candidate(b.id, "K22", raw.toString().substringAfterLast(' '), null))
                    check(parsed.row.reading == "8.1000")
                    emit(ChatEvent.TextDelta("receipt", "reviewed"))
                } }
            }
            val id = tasks.submit(fixture.conversation, "meter", "review selected field")
            val run = tasks.tasks.value.single().runId
            val end = withTimeout(15_000) { requireNotNull(tasks.await(id, run)) }
            val expected = if (lowBalance) 1 else if (revoke) 2 else 3
            assertEquals(if (expected == 3) AgentTaskStatus.COMPLETED else AgentTaskStatus.FAILED, end.status)
            assertEquals(expected, requests.size)
            assertEquals(expected, spend.entries(id).size)
            assertEquals(1, steps.completedCalls(end, run))
            val pictures = requests.flatMap { request ->
                request.getValue("messages").jsonArray.flatMap { item ->
                    item.jsonObject["images"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
                }
            }
            assertEquals(if (expected == 3) listOf(b.id) else emptyList(), opened)
            assertEquals(if (expected == 3) listOf(imageB) else emptyList(), pictures)
            if (pictures.isNotEmpty()) {
                val bytes = java.util.Base64.getDecoder().decode(pictures.single())
                assertEquals(128, javax.imageio.ImageIO.read(bytes.inputStream()).width)
            }
            if (expected == 3) assertEquals(9L, end.attempts.single().tokens)
            dir.root.walkTopDown().filter { it.isFile }.forEach { file ->
                val content = file.readText()
                assertFalse(imageB in content || "base64," in content || "RAW-PROVIDER" in content || "private-path" in content)
            }
        } finally {
            server.stop(0)
        }
    }
}
