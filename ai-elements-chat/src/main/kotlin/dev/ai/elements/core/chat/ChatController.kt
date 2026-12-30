package dev.ai.elements.core.chat

import dev.ai.elements.core.model.ChatStatus
import dev.ai.elements.core.model.DataPart
import dev.ai.elements.core.model.FilePart
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.model.ToolState
import kotlinx.coroutines.CoroutineStart
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.TextPart
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** A prompt sent while the agent was busy, waiting its turn (AI Elements `<Queue>`). */
data class QueuedMessage(val id: String, val text: String, val attachments: List<FilePart> = emptyList(), val data: List<DataPart> = emptyList())

/** Immutable snapshot rendered by the UI. */
data class ChatState(
    val messages: List<Message> = emptyList(),
    val status: ChatStatus = ChatStatus.READY,
    val error: String? = null,
    val queue: List<QueuedMessage> = emptyList(),
    /** True after stop/error: queued prompts wait for the user instead of auto-sending. */
    val queuePaused: Boolean = false,
    /** Questions the agent is waiting on (answer with [ChatController.respondToInput]). */
    val inputRequests: List<InputRequest> = emptyList(),
) {
    val isBusy: Boolean get() = status == ChatStatus.SUBMITTED || status == ChatStatus.STREAMING
}

/**
 * Owns one conversation and drives a [ChatBackend], the Kotlin counterpart of
 * the AI SDK `useChat()` hook.
 *
 * Beyond send/stop it supports a message queue (send while busy), reply
 * versions (regenerate keeps the old answer as a branch) and checkpoints
 * (rewind the conversation to an earlier turn).
 *
 * @param backend resolved on every turn, so switching provider/model applies to
 *   the next message without losing the conversation. It receives the
 *   controller's [ToolApprover], which surfaces approval requests in the UI
 *   until [respondToApproval] is called.
 * **Threading:** call it from one thread and give it a [scope] on a
 * single-threaded dispatcher — `viewModelScope` (main thread) is the intended
 * setup. The controller keeps its in-flight turn in plain fields, so a
 * multi-threaded dispatcher such as `Dispatchers.Default` would race.
 *
 * @param scope where turns run; collection happens on this scope's dispatcher
 *   (backends move their own I/O off the main thread).
 * @param publishIntervalMs streamed deltas are coalesced and published at most
 *   this often (one frame by default), so a model emitting hundreds of tokens
 *   per second never recomposes the UI per token. Structural events (tool
 *   calls, part ends, errors) publish immediately. 0 publishes every event.
 */
class ChatController(
    private val backend: (ToolApprover) -> ChatBackend,
    private val scope: CoroutineScope,
    initialMessages: List<Message> = emptyList(),
    private val clock: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString() },
    private val publishIntervalMs: Long = 32,
) {
    private val _state = MutableStateFlow(ChatState(messages = initialMessages))
    val state: StateFlow<ChatState> = _state.asStateFlow()

    private var job: Job? = null

    /** The in-flight reply, including deltas not yet published (read by [stop]). */
    @Volatile private var live: Pair<List<Message>, Message>? = null
    @Volatile private var turn: InteractionTurn? = null

    /** Tools (name, source) the user allowed for the rest of this conversation ([ToolDecision.remember]). */
    private val alwaysAllowed = mutableSetOf<Pair<String, String?>>()

    // A cancelled backend can finish its finally clauses after another conversation has started.
    // Keep all waiters and their cleanup local to a single collection.
    private inner class InteractionTurn : ToolApprover {
        private val approvals = ConcurrentHashMap<String, CompletableDeferred<ToolDecision>>()
        private val claimed = ConcurrentHashMap.newKeySet<String>()
        private val inputs = ConcurrentHashMap<String, CompletableDeferred<InputResponse>>()
        private val proposed = ConcurrentHashMap<String, ToolPart>()

        fun present(reply: Message) {
            for (call in reply.approvals()) {
                // Arm the card before publishing it, even when the producer waits later.
                if (proposed.putIfAbsent(call.id, call) == null && call.id !in claimed) {
                    approvals.putIfAbsent(call.id, CompletableDeferred())
                }
            }
        }

        private fun unchanged(id: String): Boolean {
            // A custom backend may wait on an ID without publishing a tool card.
            val expected = proposed[id] ?: return true
            return live?.second?.approvals()?.singleOrNull { it.id == id } == expected
        }

        // Remembered authority is scoped to a top-level tool. A child can use the
        // same tool name and source without inheriting the parent's permission.
        private fun rememberKey(id: String): Pair<String, String?>? {
            val expected = proposed[id] ?: return null
            return if (live?.second?.parts?.any { it === expected } == true) expected.name to expected.source else null
        }

        fun respond(id: String, decision: ToolDecision): Boolean {
            if (decision.approved && !unchanged(id)) return false
            return approvals[id]?.complete(decision) == true
        }

        fun answer(id: String, response: InputResponse) = inputs[id]?.complete(response) == true

        override suspend fun approve(toolCallId: String): Boolean = decide(toolCallId).approved

        override suspend fun decide(toolCallId: String): ToolDecision {
            if (turn !== this) return ToolDecision(false)
            val pending = approvals.getOrPut(toolCallId) { CompletableDeferred() }
            if (!claimed.add(toolCallId)) {
                pending.complete(ToolDecision(false))
                return ToolDecision(false)
            }
            try {
                if (turn !== this) return ToolDecision(false)
                val tool = rememberKey(toolCallId)
                if (!pending.isCompleted && tool != null && synchronized(alwaysAllowed) {
                        turn === this && tool in alwaysAllowed
                    }) {
                    return if (unchanged(toolCallId)) ToolDecision(approved = true, remember = true)
                    else ToolDecision(false)
                }
                val decision = pending.await()
                // A tap can arrive before the provider starts waiting. Re-check before
                // consuming edits or remembering permission for future calls.
                if (turn !== this || decision.approved && !unchanged(toolCallId)) return ToolDecision(false)
                val granted = rememberKey(toolCallId)
                if (decision.approved && decision.remember && granted != null) synchronized(alwaysAllowed) {
                    if (turn === this) alwaysAllowed += granted
                }
                return decision
            } finally {
                approvals.remove(toolCallId, pending)
            }
        }

        override suspend fun input(request: InputRequest): InputResponse {
            val pending = CompletableDeferred<InputResponse>()
            if (turn !== this || inputs.putIfAbsent(request.id, pending) != null) return InputResponse.Cancel
            val shown = request.copy()
            try {
                _state.update { if (turn === this) it.copy(inputRequests = it.inputRequests + shown) else it }
                return if (turn === this) pending.await() else InputResponse.Cancel
            } finally {
                _state.update { it.copy(inputRequests = it.inputRequests.filterNot { row -> row === shown }) }
                inputs.remove(request.id, pending)
            }
        }

        fun close() {
            approvals.values.forEach { it.cancel() }
            inputs.values.forEach { it.complete(InputResponse.Cancel) }
            approvals.clear()
            claimed.clear()
            inputs.clear()
            proposed.clear()
        }
    }

    /**
     * Send a user message (text and/or [attachments], and [data] parts such as an A2UI action —
     * [DataPart.A2UI]). While a reply is streaming the message is queued and sent when the turn
     * finishes. Returns false only when there is nothing to send.
     */
    fun send(text: String, attachments: List<FilePart> = emptyList(), data: List<DataPart> = emptyList()): Boolean {
        val prompt = text.trim()
        if (prompt.isEmpty() && attachments.isEmpty() && data.isEmpty()) return false
        if (_state.value.isBusy) {
            _state.update { it.copy(queue = it.queue + QueuedMessage(newId(), prompt, attachments, data)) }
            return true
        }
        run(_state.value.messages + userMessage(prompt, attachments, data))
        return true
    }

    fun removeQueued(id: String) {
        _state.update { it.copy(queue = it.queue.filterNot { q -> q.id == id }) }
    }

    /** Send a queued prompt now (when idle), e.g. after the queue paused on stop/error. */
    fun sendQueuedNow(id: String) {
        val item = _state.value.queue.firstOrNull { it.id == id } ?: return
        if (_state.value.isBusy) return
        _state.update { it.copy(queue = it.queue - item, queuePaused = false, error = null) }
        run(_state.value.messages + userMessage(item.text, item.attachments, item.data))
    }

    /** Answer a live approval by ID. Prefer [decideFromSnapshot] for delayed UI events. */
    fun respondToApproval(toolCallId: String, approved: Boolean) = respondToApproval(toolCallId, ToolDecision(approved))

    /** Answer a live ID only. Use [decideFromSnapshot] for UI callbacks that can outlive a turn. */
    fun respondToApproval(toolCallId: String, decision: ToolDecision) {
        turn?.respond(toolCallId, decision)
    }

    /** Answer a live ID only. Use [answerFromSnapshot] for UI callbacks that can outlive a turn. */
    fun respondToInput(requestId: String, response: InputResponse) {
        turn?.answer(requestId, response)
    }

    /**
     * Answer only the tool shown in [displayed]. Capture the original controller state at render
     * time. False means the card is stale or already answered. True acknowledges submission only.
     */
    fun decideFromSnapshot(displayed: ChatState, toolCallId: String, decision: ToolDecision): Boolean {
        val shown = displayed.messages.lastOrNull()?.approvals()?.singleOrNull { it.id == toolCallId } ?: return false
        val current = state.value.messages.lastOrNull()?.approvals()?.singleOrNull { it.id == toolCallId }
        return shown === current && turn?.respond(toolCallId, decision) == true
    }

    /**
     * Submit a form from the original [displayed] snapshot. A late callback cannot answer a new
     * request with the same ID and schema. Refresh the form on false without replaying the answer.
     */
    fun answerFromSnapshot(displayed: ChatState, requestId: String, response: InputResponse): Boolean {
        val shown = displayed.inputRequests.singleOrNull { it.id == requestId } ?: return false
        return state.value.inputRequests.any { it === shown } && turn?.answer(requestId, response) == true
    }

    /** Ask again; the previous reply is kept as another version of the answer. */
    fun regenerate() {
        if (_state.value.isBusy) return
        val messages = _state.value.messages
        val previous = messages.lastOrNull()?.takeIf { it.role == Role.ASSISTANT }
        val history = messages.dropLastWhile { it.role == Role.ASSISTANT }
        if (history.isEmpty()) return
        run(history, previousVersions = previous?.versions.orEmpty())
    }

    /** Show another version of an assistant reply (AI Elements `<Branch>`). */
    fun selectVersion(messageId: String, index: Int) {
        if (_state.value.isBusy) return
        _state.update { st ->
            st.copy(
                messages = st.messages.map { m ->
                    if (m.id != messageId) return@map m
                    val all = m.versions
                    val chosen = all.getOrNull(index) ?: return@map m
                    chosen.copy(alternatives = all - chosen)
                },
            )
        }
    }

    /**
     * Rewind the conversation to just after [messageId] (AI Elements
     * `<Checkpoint>`); later messages are dropped.
     */
    fun restoreCheckpoint(messageId: String) {
        if (_state.value.isBusy) return
        val index = _state.value.messages.indexOfFirst { it.id == messageId }
        if (index < 0) return
        _state.update { it.copy(messages = it.messages.take(index + 1), status = ChatStatus.READY, error = null) }
    }

    /** Abort the in-flight turn, keeping whatever has streamed so far. Queued prompts pause. */
    fun stop() {
        val running = job ?: return
        job = null
        val previous = turn
        turn = null
        running.cancel()
        previous?.close()
        _state.update { it.copy(inputRequests = emptyList()) }
        val inFlight = live
        live = null
        _state.update { st ->
            st.copy(
                messages = inFlight?.takeIf { it.second.parts.isNotEmpty() }
                    ?.let { (history, reply) -> history + reply.finishStreaming(clock()) }
                    ?: st.messages.finishLastAssistant(),
                status = ChatStatus.READY,
                queuePaused = st.queue.isNotEmpty(),
            )
        }
    }

    /** Replace the conversation (e.g. when switching threads). */
    fun load(messages: List<Message>) {
        stop()
        synchronized(alwaysAllowed) { alwaysAllowed.clear() }
        _state.value = ChatState(messages = messages)
    }

    fun dismissError() {
        _state.update { if (it.status == ChatStatus.ERROR) it.copy(status = ChatStatus.READY, error = null) else it }
    }

    private fun userMessage(text: String, attachments: List<FilePart>, data: List<DataPart> = emptyList()): Message {
        val parts = attachments + listOfNotNull(text.takeIf { it.isNotEmpty() }?.let { TextPart(newId(), it) }) + data
        return Message(newId(), Role.USER, parts, clock())
    }

    private fun run(history: List<Message>, previousVersions: List<Message> = emptyList()) {
        _state.update { it.copy(messages = history, status = ChatStatus.SUBMITTED, error = null, queuePaused = false) }
        var assistant = Message(newId(), Role.ASSISTANT, createdAt = clock(), alternatives = previousVersions)
        var inBandError: String? = null

        val approver = InteractionTurn()
        turn = approver
        job = scope.launch(start = CoroutineStart.LAZY) {
            var dirty = false
            fun publish() {
                dirty = false
                if (assistant.parts.isNotEmpty()) {
                    _state.update { it.copy(messages = history + assistant, status = ChatStatus.STREAMING) }
                }
            }
            val flusher = if (publishIntervalMs > 0) launch {
                while (true) {
                    delay(publishIntervalMs)
                    if (dirty) publish()
                }
            } else null
            try {
                backend(approver).stream(history).collect { event ->
                    if (turn !== approver) throw CancellationException("Turn replaced")
                    if (event is ChatEvent.Error) {
                        inBandError = event.message
                        return@collect
                    }
                    assistant = assistant.reduce(event, clock())
                    live = history to assistant
                    if (event is ChatEvent.ToolApprovalRequest || event is ChatEvent.SubagentUpdate)
                        approver.present(assistant)
                    val isDelta = event is ChatEvent.TextDelta || event is ChatEvent.ReasoningDelta ||
                        event is ChatEvent.ToolInputDelta || event is ChatEvent.SubagentUpdate ||
                        (event is ChatEvent.ToolOutput && event.preliminary)
                    // The first content leaves SUBMITTED right away; later deltas are coalesced.
                    if (flusher == null || !isDelta || _state.value.status == ChatStatus.SUBMITTED) publish() else dirty = true
                }
                flusher?.cancel()
                if (turn === approver) complete(history, assistant, inBandError)
            } catch (e: CancellationException) {
                if (turn === approver) stop()
                throw e
            } catch (e: Throwable) {
                flusher?.cancel()
                if (turn === approver) complete(history, assistant, e.message ?: e::class.simpleName ?: "Unknown error")
            }
        }
        job?.start()
    }

    private fun complete(history: List<Message>, assistant: Message, error: String?) {
        job = null
        val previous = turn
        turn = null
        previous?.close()
        live = null
        val finished = assistant.finishStreaming(clock())
        val failure = error ?: "The provider returned an empty response.".takeIf { finished.parts.isEmpty() }
        // A failed regenerate must not lose the earlier versions.
        val reply = when {
            finished.parts.isNotEmpty() -> finished
            finished.alternatives.isNotEmpty() -> finished.alternatives.last().copy(alternatives = finished.alternatives.dropLast(1))
            else -> null
        }
        _state.update { st ->
            st.copy(
                messages = history + listOfNotNull(reply),
                inputRequests = emptyList(),
                status = if (failure == null) ChatStatus.READY else ChatStatus.ERROR,
                error = failure,
                queuePaused = failure != null && st.queue.isNotEmpty(),
            )
        }
        // Successful turn: the next queued prompt goes out automatically.
        val next = _state.value.queue.firstOrNull()
        if (failure == null && next != null) {
            _state.update { it.copy(queue = it.queue.drop(1)) }
            run(_state.value.messages + userMessage(next.text, next.attachments, next.data))
        }
    }

    private fun List<Message>.finishLastAssistant(): List<Message> {
        val last = lastOrNull() ?: return this
        if (last.role != Role.ASSISTANT) return this
        return dropLast(1) + last.finishStreaming(clock())
    }
}

private fun Message.approvals(): Sequence<ToolPart> = sequence {
    if (role != Role.ASSISTANT) return@sequence
    for (part in parts) if (part is ToolPart) {
        if (part.state == ToolState.APPROVAL_REQUESTED) yield(part)
        part.subagent?.let { yieldAll(it.approvals()) }
    }
}
