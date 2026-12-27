package dev.ai.elements.demo

import dev.ai.elements.core.chat.AgentTaskView
import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.harness.runtime.DeliveryChannel
import dev.ai.elements.core.model.FilePart
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.SourcePart
import dev.ai.elements.core.model.TextPart
import dev.ai.elements.core.model.ToolKind
import dev.ai.elements.core.model.ToolPart
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Task shortcuts belong to the originating timeline only. Keep streamed payloads out of list rows. */
internal fun DeliveryPreferences.backgroundRuns(conversationId: String, tasks: List<AgentTask>): List<AgentTaskView> {
    if (DeliveryChannel.CHAT !in channels) return emptyList()
    return tasks.mapNotNull { task ->
        if (task.conversationId != conversationId || !task.isActive || task.inlinePending || task.reportedInline) {
            return@mapNotNull null
        }
        val attempt = task.attempts.lastOrNull()?.takeIf { it.runId == task.runId } ?: return@mapNotNull null
        AgentTaskView(task.id, conversationId, task.runId, maskText(task.goal), attempt.queuedAt, task.status)
    }
}

// Presentation only. Never use this projection for replay, authorization or model context.
internal fun AgentTaskView.forHistoryDisplay() = copy(
    goal = maskText(goal), messages = messages.map { it.forHistoryDisplay() },
    followUps = emptyList(), error = null, approvalId = null, input = null, unread = false,
)

private fun Message.forHistoryDisplay(): Message = copy(
    metadata = null, alternatives = emptyList(),
    parts = parts.mapNotNull { part ->
        when (part) {
            is ToolPart -> part.copy(
                title = null, source = null, location = null, kind = ToolKind.Function,
                input = maskPayload(part.input, input = true, hideText = part.name == "type_text"),
                output = part.output?.let { maskPayload(it) },
                errorText = part.errorText?.let { maskPayload(it) },
                subagent = part.subagent?.forHistoryDisplay(),
            )
            is TextPart -> part.copy(text = maskText(part.text))
            is FilePart -> part.copy(filename = part.filename?.let(::maskText))
            is SourcePart -> part.copy(title = maskText(part.title), url = "")
            else -> null
        }
    },
)

private const val MASK = "••••"
private val privateField = Regex(
    """(?i)password|passphrase|passwd|api[_-]?key|token|secret|authorization|cookies?|headers?|private[_-]?key|signature""",
)
private val bearer = Regex("""(?i)\b(Bearer|Basic)\s+[^\s,;"]+""")
private val assignment = Regex(
    """(?i)\b([\w.-]{0,40}(?:password|passphrase|passwd|api[_-]?key|token|secret|signature|cookie|authorization))["']?\s*[:=]\s*(?:"[^"]*"|'[^']*'|[^\s,;&]+)""",
)
private val urlCredentials = Regex("""(?i)(https?://)[^/\s]+@""")

internal fun maskText(value: String): String {
    val text = urlCredentials.replace(value) { it.groupValues[1] + MASK + "@" }
    return assignment.replace(bearer.replace(text) { it.groupValues[1] + " " + MASK }) { it.groupValues[1] + "=" + MASK }
}

private fun maskPayload(value: String, input: Boolean = false, hideText: Boolean = false): String {
    if (value.isBlank()) return value
    val parsed = try {
        Json.parseToJsonElement(value)
    } catch (_: IllegalArgumentException) {
        return if (input) MASK else maskText(value)
    }
    if (input && parsed !is JsonObject) return MASK
    fun mask(node: JsonElement): JsonElement = when (node) {
        is JsonObject -> JsonObject(node.mapValues { (key, item) ->
            if (privateField.containsMatchIn(key) || (hideText && key == "text")) JsonPrimitive(MASK) else mask(item)
        })
        is JsonArray -> JsonArray(node.map(::mask))
        is JsonPrimitive -> if (node.isString) JsonPrimitive(maskText(node.content)) else node
    }
    return mask(parsed).toString()
}
