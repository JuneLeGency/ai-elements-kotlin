package dev.ai.elements.a2a

import android.os.Bundle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.chat.InputRequest
import dev.ai.elements.core.chat.InputResponse
import dev.ai.elements.core.chat.ToolApprover
import java.util.UUID
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.a2aproject.sdk.client.TaskEvent
import org.a2aproject.sdk.spec.Message
import org.a2aproject.sdk.spec.TaskState
import org.a2aproject.sdk.spec.TextPart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Two independently installed clients use the same SDK reference service via adb reverse. */
@RunWith(AndroidJUnit4::class)
class DeviceHandoffTest {
    private val args = InstrumentationRegistry.getArguments()

    @Test fun handoff() {
        val phase = args.getString("phase")
        assumeTrue(phase != null)
        val agent = A2aAgent("http://127.0.0.1:18788")
        runBlocking {
            withTimeout(30_000) {
                if (phase == "begin") {
                    val targets = discoverAgents(listOf(agent), "research")
                    assertEquals(1, targets.size)
                    val message = Message.builder().role(Message.Role.ROLE_USER)
                        .messageId(UUID.randomUUID().toString()).parts(listOf(TextPart(" "))).build()
                    val id = agent.send(message).toList().filterIsInstance<TaskEvent>().first().task.id()
                    val waiting = agent.getTask(id)
                    assertEquals(TaskState.TASK_STATE_INPUT_REQUIRED, waiting.status().state())
                    InstrumentationRegistry.getInstrumentation().sendStatus(0, Bundle().apply {
                        putString("receipt", id)
                        putString("conversation", waiting.contextId())
                    })
                    return@withTimeout
                }
                val id = requireNotNull(args.getString("receipt"))
                val context = requireNotNull(args.getString("conversation"))
                if (phase == "offline") {
                    val failed = runCatching { agent.getTask(id) }.exceptionOrNull()
                    assertTrue(failed != null && failed !is kotlinx.coroutines.CancellationException)
                    return@withTimeout
                }
                val task = agent.getTask(id)
                assertEquals(context, task.contextId())
                when (phase) {
                    "cancel" -> {
                        assertTrue(runCatching { agent.cancelAndConfirm(id, "wrong-context") }.isFailure)
                        assertEquals(TaskState.TASK_STATE_INPUT_REQUIRED, agent.getTask(id).status().state())
                        assertTrue(agent.cancelAndConfirm(id, context))
                    }
                    "verifyCancel" -> assertEquals(TaskState.TASK_STATE_CANCELED, task.status().state())
                    "answer", "verify" -> {
                        var questions = 0
                        val respondent = object : ToolApprover {
                            override suspend fun approve(toolCallId: String) = false
                            override suspend fun input(request: InputRequest): InputResponse {
                                check(phase == "answer" && ++questions == 1 && request.message.contains("research"))
                                return InputResponse.Accept(buildJsonObject { put("reply", "What is AG-UI?") })
                            }
                        }
                        val backend = A2aTaskBackend(agent, respondent, id, 200, context, cancelOnDisconnect = false)
                        val events = backend.stream(emptyList()).toList()
                        assertEquals(if (phase == "answer") 1 else 0, questions)
                        assertEquals(TaskState.TASK_STATE_COMPLETED, agent.getTask(id).status().state())
                        assertEquals(1, events.count { it == ChatEvent.Finish })
                        val answer = events.filterIsInstance<ChatEvent.TextDelta>().joinToString("") { it.delta }
                        assertTrue(answer.contains("Agent run complete"))
                    }
                    else -> error("Unsupported test phase")
                }
            }
        }
    }
}
