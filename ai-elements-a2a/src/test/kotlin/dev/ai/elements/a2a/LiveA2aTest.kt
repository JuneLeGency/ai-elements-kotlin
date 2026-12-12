package dev.ai.elements.a2a

import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.chat.ToolApprover
import dev.ai.elements.core.chat.InputRequest
import dev.ai.elements.core.chat.InputResponse
import org.a2aproject.sdk.client.TaskEvent
import org.a2aproject.sdk.spec.TaskState
import org.a2aproject.sdk.spec.Message as RemoteMessage
import org.a2aproject.sdk.spec.TextPart as RemoteText
import dev.ai.elements.core.agent.SubAgents
import dev.ai.elements.core.model.DataPart
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.TextPart
import dev.ai.elements.core.chat.reduce
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.a2aproject.sdk.client.http.android.AndroidA2AHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Live A2A round trips against the bundled server (`server/a2a_agent.py`, the
 * official Python `a2a-sdk`) through the official Java SDK. Opt-in:
 * `./gradlew :ai-elements-a2a:testDebugUnitTest -PliveA2a=http://localhost:8788`
 * Uses the same official Android HTTP client as the app (plain HttpURLConnection; the
 * SDK's JDK client attempts an h2c upgrade that uvicorn rejects).
 */
class LiveA2aTest {
    private val url: String? = System.getProperty("live.a2a")
    private fun agent() = A2aAgent(url!!, httpClient = AndroidA2AHttpClient())

    private fun ask(agent: A2aAgent, history: List<Message>): Pair<List<ChatEvent>, Message> = runBlocking {
        val events = A2aBackend(agent).stream(history).toList()
        var reply = Message("a", Role.ASSISTANT)
        events.forEach { reply = reply.reduce(it, 0) }
        events to reply
    }

    // The reference executor asks for details on an empty request. This fixture is a
    // real Task produced by the official Python SDK, including task/context identity.
    private suspend fun awaitingInput(remote: A2aAgent): String {
        val request = RemoteMessage.builder().role(RemoteMessage.Role.ROLE_USER)
            .messageId(java.util.UUID.randomUUID().toString()).parts(listOf(RemoteText(" "))).build()
        val id = remote.send(request).toList().filterIsInstance<TaskEvent>().first().task.id()
        assertEquals(TaskState.TASK_STATE_INPUT_REQUIRED, remote.getTask(id).status().state())
        return id
    }

    @Test fun verifiedReceiptAndAnOutdatedDecisionCannotCancelCompletedWork() {
        assumeTrue(url != null)
        runBlocking {
            val remote = agent()
            val id = awaitingInput(remote)
            val context = remote.getTask(id).contextId()
            assertTrue(runCatching { remote.verifiedReceipt(id, "foreign") }.exceptionOrNull() is IllegalArgumentException)
            val receipt = remote.verifiedReceipt(id, context)
            assertEquals(Role.ASSISTANT, receipt.role)
            assertEquals(id, receipt.metadata!!.getValue("a2a").jsonObject.getValue("taskId").jsonPrimitive.content)
            assertEquals(receipt.id, remote.verifiedReceipt(id, context).id)
            assertTrue(receipt.parts.isEmpty())
            assertEquals(context, receipt.metadata!!.getValue("a2a").jsonObject.getValue("contextId").jsonPrimitive.content)

            // A second client finishes while this client is still displaying the old question.
            val responder = object : ToolApprover {
                override suspend fun approve(toolCallId: String) = false
                override suspend fun input(request: InputRequest) =
                    InputResponse.Accept(buildJsonObject { put("reply", "What is AG-UI?") })
            }
            var asked = 0
            val lateClient = object : ToolApprover {
                override suspend fun approve(toolCallId: String) = false
                override suspend fun input(request: InputRequest): InputResponse {
                    check(++asked == 1)
                    A2aTaskBackend(agent(), responder, id, 100, context).stream(emptyList()).toList()
                    return InputResponse.Decline
                }
            }
            val result = kotlinx.coroutines.withTimeout(25_000) {
                A2aTaskBackend(remote, lateClient, id, 100, context).stream(emptyList()).toList()
            }
            assertEquals(1, asked)
            assertEquals(TaskState.TASK_STATE_COMPLETED, remote.getTask(id).status().state())
            assertEquals(receipt.id, remote.verifiedReceipt(id, context).id)
            assertTrue(result.filterIsInstance<ChatEvent.TextDelta>().joinToString("") { it.delta }.contains("Agent run complete"))
            assertEquals(1, result.count { it == ChatEvent.Finish })
        }
    }

    @Test fun reattachedInputUsesOriginalTaskAndCanBeDeclined() {
        assumeTrue(url != null)
        runBlocking {
            val remote = agent()
            val id = awaitingInput(remote)
            var asked = 0
            val respondent = object : ToolApprover {
                override suspend fun approve(toolCallId: String) = false
                override suspend fun input(request: InputRequest): InputResponse {
                    assertTrue(request.message.contains("research"))
                    check(++asked == 1)
                    return InputResponse.Accept(buildJsonObject { put("reply", "What is AG-UI?") })
                }
            }
            val events = kotlinx.coroutines.withTimeout(20_000) {
                A2aTaskBackend(remote, respondent, id, 100).stream(emptyList()).toList()
            }
            assertEquals(1, asked)
            assertEquals(TaskState.TASK_STATE_COMPLETED, remote.getTask(id).status().state())
            assertEquals(1, events.count { it == ChatEvent.Finish })
            val declined = awaitingInput(remote)
            val result = runCatching { A2aTaskBackend(remote, ToolApprover { false }, declined).stream(emptyList()).toList() }
            assertTrue(result.exceptionOrNull()?.message.orEmpty().contains("declined"))
            assertEquals(TaskState.TASK_STATE_CANCELED, remote.getTask(declined).status().state())
        }
    }

    @Test
    fun managedTaskReattachesByIdWithoutRepeatingThePrompt() {
        assumeTrue(url != null)
        runBlocking {
            val remote = agent()
            val approver = ToolApprover { false }
            val task = A2aTaskBackend(remote, approver, pollMillis = 100)
            val request = Message("u", Role.USER, listOf(TextPart("t", "What is AG-UI?")))
            val reply = kotlinx.coroutines.withTimeout(20_000) {
                task.stream(listOf(request)).toList().fold(Message("a", Role.ASSISTANT)) { m, e -> m.reduce(e, 0) }
            }
            val id = reply.metadata!!.getValue("a2a").jsonObject.getValue("taskId").jsonPrimitive.content
            assertTrue(reply.text, reply.text.contains("Agent run complete"))
            val context = reply.metadata!!.getValue("a2a").jsonObject.getValue("contextId").jsonPrimitive.content
            val mismatch = runCatching {
                A2aTaskBackend(remote, approver, id, resumeContextId = "foreign").stream(emptyList()).toList()
            }.exceptionOrNull()
            assertTrue(mismatch is IllegalStateException && mismatch.message == "Remote conversation changed")
            val resumed = A2aTaskBackend(remote, approver, id, resumeContextId = context).stream(emptyList()).toList()
            val result = resumed.fold(Message("b", Role.ASSISTANT)) { m, e -> m.reduce(e, 0) }
            assertEquals(reply.text, result.text)
            assertEquals(reply.metadata, result.metadata)
            assertEquals(1, resumed.count { it == ChatEvent.Finish })
        }
    }

    @Test
    fun card_describesTheAgent() = runBlocking {
        assumeTrue(url != null)
        val card = requireNotNull(agent().cardOrNull()) { "Initial route discovery skipped a reachable agent" }
        assertEquals("Research agent", card.name())
        assertTrue(card.capabilities().streaming())
        assertEquals("research", card.skills().single().id())
    }

    @Test
    fun streamedTask_becomesTextProgressAndMetadata() {
        assumeTrue(url != null)
        val agent = agent()
        val (events, reply) = ask(agent, listOf(Message("u1", Role.USER, listOf(TextPart("t", "What is AG-UI?")))))
        assertTrue("no error: $events", events.none { it is ChatEvent.Error })
        assertTrue("streams text", reply.text.contains("Agent run complete"))
        assertTrue("working notes shown as a task", reply.parts.any { it is dev.ai.elements.core.model.DataPart && it.name == "task" })
        val a2a = reply.metadata!!["a2a"] as JsonObject
        assertEquals("\"TASK_STATE_COMPLETED\"", a2a["state"].toString())

        // Second turn continues the same A2A context.
        val (_, second) = ask(agent, listOf(Message("u1", Role.USER, listOf(TextPart("t", "What is AG-UI?"))), reply, Message("u2", Role.USER, listOf(TextPart("t", "And MCP?")))))
        assertEquals(a2a["contextId"], (second.metadata!!["a2a"] as JsonObject)["contextId"])
    }

    @Test
    fun remoteAgent_asSubAgent_streamsIntoTheDelegation() = runBlocking {
        assumeTrue(url != null)
        val agent = agent()
        val subAgents = SubAgents(listOf(agent.asSubAgent(agent.card())))
        assertTrue(subAgents.instructions!!.contains("research-agent"))
        val tool = subAgents.tools().single()
        val answer = tool.execute(buildJsonObject { put("agent_name", "research-agent"); put("task", "Explain A2A briefly.") })
        assertTrue(answer, answer.contains("Agent run complete"))
    }

    /** The concierge (`/concierge`) answers with A2UI (A2UI A2A extension); the user's action goes back as an A2UI part. */
    @Test
    fun a2uiSurface_andActionRoundTrip() = runBlocking {
        assumeTrue(url != null)
        val concierge = A2aAgent("$url/concierge", httpClient = AndroidA2AHttpClient())
        assertEquals("https://a2ui.org/a2a-extension/a2ui/v1.0", concierge.card().capabilities().extensions()!!.single().uri())

        val ask = Message("u1", Role.USER, listOf(TextPart("t", "Find me a hotel")))
        val (events, form) = ask(concierge, listOf(ask))
        assertTrue("no error: $events", events.none { it is ChatEvent.Error })
        val surface = form.parts.filterIsInstance<DataPart>().single { it.name == DataPart.A2UI }.data as JsonArray
        assertEquals("booking-kyoto", surface[0].jsonObject["createSurface"]!!.jsonObject["surfaceId"]!!.jsonPrimitive.content)

        val action = Json.parseToJsonElement(
            """{"version":"v1.0","action":{"name":"book_hotel","surfaceId":"booking-kyoto","sourceComponentId":"book","timestamp":"2026-09-27T10:00:00Z","context":{"guest":"Jane","date":"2026-10-01","room":["suite"]}}}""",
        )
        val submit = Message("u2", Role.USER, listOf(TextPart("t", "Book Hotel Lumen for Jane"), DataPart("a", DataPart.A2UI, JsonArray(listOf(action)))))
        val (_, done) = ask(concierge, listOf(ask, form, submit))
        assertTrue(done.text, done.text.contains("Booked a suite room at Hotel Lumen for Jane"))
    }
}
