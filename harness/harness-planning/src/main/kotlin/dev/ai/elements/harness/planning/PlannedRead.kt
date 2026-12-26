package dev.ai.elements.harness.planning

import dev.ai.elements.core.agent.AgentTool
import dev.ai.elements.core.agent.runTool
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.chat.ToolApprover
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/**
 * Execute one host-selected read against fixed arguments, forwarding the regular tool events.
 * The host is responsible for selecting a read-only, budgeted [AgentTool] and a fresh [callId].
 * Persist terminal events in [onEvent] before returning. No retries or receipt fabrication.
 * A tool error returns null. Denial, edited targets, cancellation or revocation abort the caller.
 */
suspend fun AgentTool.executePlannedRead(
    callId: String,
    arguments: JsonObject,
    approver: ToolApprover,
    authorized: () -> Boolean,
    onEvent: suspend (ChatEvent) -> Unit,
): String? {
    require(callId.isNotBlank())
    suspend fun gate() {
        currentCoroutineContext().ensureActive()
        check(authorized())
    }
    gate()
    val raw = arguments.toString()
    val fixed = Json.parseToJsonElement(raw).jsonObject
    val confirm = ToolApprover { id ->
        gate()
        val decision = approver.decide(id)
        gate()
        decision.approved && (decision.editedInput == null || decision.editedInput == fixed)
    }
    var result: String? = null
    flow<ChatEvent> {
        runTool(listOf(this@executePlannedRead), confirm, callId, name, raw)
    }.collect { event ->
        gate()
        onEvent(event)
        gate()
        check(event !is ChatEvent.ToolDenied) { "Read not approved for this target" }
        if (event is ChatEvent.ToolOutput && event.id == callId && !event.preliminary) result = event.output
    }
    gate()
    return result
}
