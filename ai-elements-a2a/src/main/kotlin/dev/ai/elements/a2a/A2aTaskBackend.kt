package dev.ai.elements.a2a

import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.chat.InputRequest
import dev.ai.elements.core.chat.InputResponse
import dev.ai.elements.core.chat.ToolApprover
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.TextPart
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.a2aproject.sdk.client.TaskEvent
import org.a2aproject.sdk.spec.Task
import org.a2aproject.sdk.spec.TaskState

/**
 * A2A §§3.1.1–5 and 4. Use for independently owned tasks. Capture the task ID as soon
 * as the server assigns it, then observe authoritative snapshots through Get Task.
 * Pass [resumeTaskId] and [resumeContextId] from the same endpoint's durable receipt after disconnection.
 * The remote task owns any side effects; reconnecting never repeats the original send.
 * Set [cancelOnDisconnect] to false for a durable host that explicitly uses
 * [A2aAgent.cancelAndConfirm] and can reattach after the local process stops.
 * Use [A2aBackend] for live, in-conversation artifact deltas.
 */
class A2aTaskBackend(
    private val agent: A2aAgent,
    private val approver: ToolApprover,
    private val resumeTaskId: String? = null,
    private val pollMillis: Long = 1_000,
    private val resumeContextId: String? = null,
    private val cancelOnDisconnect: Boolean = true,
) : ChatBackend {
    init { require(pollMillis > 0 && resumeTaskId?.isBlank() != true) }

    override fun stream(history: List<Message>): Flow<ChatEvent> = flow {
        val card = agent.card()
        var remoteId = resumeTaskId
        var contextId: String? = resumeContextId
        var turn = history
        var send = remoteId == null
        var answered: String? = null
        try {
            while (true) {
                if (send) {
                    // An agent may reply with a Message (no Task). Preserve that short path.
                    val direct = mutableListOf<ChatEvent>()
                    val receipt = A2aBackend(agent).stream(turn).first { event ->
                        if (event is ChatEvent.Metadata) {
                            val data = event.metadata[A2aBackend.METADATA_KEY] as? JsonObject
                            val id = (data?.get("taskId") as? JsonPrimitive)?.content
                            if (id != null) {
                                check(remoteId == null || remoteId == id) { "Remote task identity changed" }
                                remoteId = id
                                val source = (data["contextId"] as? JsonPrimitive)?.content
                                check(contextId == null || contextId == source) { "Remote conversation changed" }
                                contextId = source
                                return@first true
                            }
                        }
                        direct.add(event)
                        event == ChatEvent.Finish
                    }
                    if (receipt == ChatEvent.Finish) {
                        direct.forEach { emit(it) }
                        break
                    }
                    emit(receipt)
                    send = false
                }
                val id = requireNotNull(remoteId)
                val snapshot = agent.getTask(id)
                check(contextId == null || contextId == snapshot.contextId()) { "Remote conversation changed" }
                contextId = snapshot.contextId()
                val state = snapshot.status().state()
                if (state.isFinal()) {
                    val mapper = A2aBackend.Mapper(card.name(), compactSnapshot = true)
                    mapper.map(TaskEvent(snapshot)).forEach { emit(it) }
                    mapper.finish().forEach { emit(it) }
                    break
                }
                if (state == TaskState.TASK_STATE_AUTH_REQUIRED) {
                    error("Authentication required at the remote agent. Resume using its task ID after signing in.")
                }
                if (state == TaskState.TASK_STATE_INPUT_REQUIRED) {
                    val question = snapshot.status().message()
                    // A resumed Send can acknowledge the task before the server consumes the reply.
                    // Do not present the same outstanding question twice while its snapshot catches up.
                    if (answered != null && question?.messageId() == answered) {
                        delay(pollMillis)
                        continue
                    }
                    val prompt = question?.parts()?.filterIsInstance<org.a2aproject.sdk.spec.TextPart>()
                        ?.joinToString("\n") { it.text() }.orEmpty()
                    require(prompt.isNotBlank()) { "Remote task requires input without a text prompt" }
                    val request = InputRequest(UUID.randomUUID().toString(), prompt, replySchema(), source = card.name())
                    val answer = (approver.input(request) as? InputResponse.Accept)?.content?.get("reply")
                    // Another client can answer or cancel during a human wait. The old
                    // decision must never become a new message or cancel a later question.
                    val latest = agent.getTask(id)
                    check(latest.contextId() == contextId) { "Remote conversation changed" }
                    if (latest.status().state() != TaskState.TASK_STATE_INPUT_REQUIRED ||
                        latest.status().message()?.messageId() != question?.messageId()
                    ) continue
                    val text = (answer as? JsonPrimitive)?.takeIf { it.isString }?.content
                    if (text.isNullOrBlank()) {
                        val stopped = agent.cancelAndConfirm(id, snapshot.contextId())
                        check(stopped) { "Remote input was declined. Cancellation is unconfirmed. Check the remote task." }
                        error("Remote input was declined")
                    }
                    answered = question?.messageId()
                    turn = continuation(snapshot, text)
                    send = true
                } else {
                    delay(pollMillis)
                }
            }
        } catch (cancelled: CancellationException) {
            val id = remoteId
            val owner = contextId
            if (cancelOnDisconnect && id != null && !owner.isNullOrBlank()) {
                withContext(NonCancellable) {
                    try {
                        withTimeoutOrNull(5_000) { agent.cancelAndConfirm(id, owner) }
                    } catch (failure: Exception) {
                        cancelled.addSuppressed(failure)
                    }
                }
            }
            throw cancelled
        }
    }

    private fun continuation(task: Task, text: String): List<Message> {
        return listOf(
            task.receipt(),
            Message(UUID.randomUUID().toString(), Role.USER, listOf(TextPart("reply", text))),
        )
    }

    private fun replySchema() = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") { putJsonObject("reply") { put("type", "string") } }
        putJsonArray("required") { add(JsonPrimitive("reply")) }
    }
}

/**
 * Verify an existing task against this endpoint via A2A §3.1.3 Get Task. The result
 * carries only the identity and state used by [A2aBackend]. Never send a new prompt to
 * recover an existing task. The host must bind this receipt to the verified endpoint.
 */
suspend fun A2aAgent.verifiedReceipt(taskId: String, contextId: String): Message {
    require(taskId.isNotBlank() && contextId.isNotBlank())
    val snapshot = getTask(taskId)
    require(snapshot.contextId() == contextId) { "Remote conversation changed" }
    // Keep the local identity stable across status transitions; a recycled task ID in
    // another context must never reopen the earlier user's conversation.
    val origin = agentUrl.trimEnd('/')
    val binding = "${origin.length}:$origin${contextId.length}:$contextId$taskId"
    return snapshot.receipt().copy(id = UUID.nameUUIDFromBytes(binding.toByteArray()).toString())
}

private fun Task.receipt(): Message = Message(
    id(), Role.ASSISTANT,
    metadata = buildJsonObject {
        putJsonObject(A2aBackend.METADATA_KEY) {
            put("taskId", id())
            put("contextId", contextId())
            put("state", status().state().name)
        }
    },
)
