package dev.ai.elements.demo

import dev.ai.elements.core.chat.AgentTaskView
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.model.ToolState
import dev.ai.elements.harness.runtime.runProgress
import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.harness.runtime.outputTruncated
import dev.ai.elements.harness.runtime.resultPageBudgetExceeded
import dev.ai.elements.harness.runtime.streamIncomplete
import dev.ai.elements.harness.runtime.DeliveryChannel
import dev.ai.elements.harness.runtime.DeliveryFailure
import dev.ai.elements.harness.runtime.DeliveryOutcome
import dev.ai.elements.core.model.FilePart
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.SourcePart
import dev.ai.elements.core.model.TextPart
import dev.ai.elements.core.model.ReasoningPart
import dev.ai.elements.core.model.ToolKind
import dev.ai.elements.core.model.ToolPart
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Expand only a matching, masked local receipt. Never substitute a later reply or an edited summary. */
internal fun extendedReply(summary: String, reply: String?): String? {
    if (summary.length !in 599..600 || reply == null || reply.length <= summary.length) return null
    val safe = maskText(reply)
    return safe.takeIf { it.startsWith(summary) && it.length > summary.length }
}

internal fun readableExcerpt(text: String): String {
    val end = text.lastIndexOfAny(charArrayOf('\n', '。', '！', '？', '.', '!', '?'))
    val cut = if (end >= text.length / 3) text.take(end + 1) else text
    return cut.trimEnd().dropLastWhile { it.isHighSurrogate() } + "…"
}

/** Status projection only. Arguments, provider titles, unknown tool names and results stay out of chat. */
internal data class StepSummary(val id: String, val label: Int, val state: ToolState, val preliminary: Boolean)
internal data class RunActivity(val label: Int?, val steps: List<StepSummary>)

internal fun Message?.stepSummaries(interruptedAtApproval: Boolean = false): List<StepSummary> {
    if (this?.role != Role.ASSISTANT) return emptyList()
    val tools = parts.filterIsInstance<ToolPart>()
    // finishStreaming seals open calls as errors. Recover the display state only for an
    // unambiguous approval interruption, without rewriting the trace or reopening a decision.
    val interrupted = if (interruptedAtApproval) tools.singleOrNull {
        it.state == ToolState.OUTPUT_ERROR && it.errorText == "Interrupted"
    } else null
    return tools.map { part ->
        val title = when (part.name) {
            "web_search" -> R.string.step_search
            "web_fetch" -> R.string.step_read
            "search_knowledge" -> R.string.step_knowledge
            GUIDE_FRAGMENTS -> R.string.step_fragments
            "copy_to_clipboard" -> R.string.sugg_clipboard
            "calculate" -> R.string.step_calculate
            "ask_user_question" -> R.string.step_question
            "publish_artifact" -> R.string.step_file
            "read_artifact", "read_file" -> R.string.step_read_file
            "read_task_result" -> R.string.step_report
            else -> R.string.step_other
        }
        val state = if (part === interrupted) ToolState.APPROVAL_REQUESTED else part.state
        StepSummary(part.id, title, state, part.preliminary)
    }
}

internal fun AgentTask.runActivity(owner: String): RunActivity? {
    if (conversationId != owner || !isActive || reportedInline || inlinePending) return null
    val message = runProgress(runId)?.messages?.singleOrNull() ?: return null
    return RunActivity(reviewPhase(status, message)?.label ?: activityLabel(owner), message.stepSummaries())
}

/** Only the local resource ID crosses into the timeline. A streamed argument is not a call receipt. */
internal fun AgentTask.activityLabel(owner: String): Int? {
    if (conversationId != owner || status != AgentTaskStatus.RUNNING || inlinePending || reportedInline) return null
    val parts = runProgress(runId)?.messages?.singleOrNull()?.parts ?: return null
    val active = parts.filterIsInstance<ToolPart>().lastOrNull { it.isStreaming }
    val tool = active ?: parts.lastOrNull() as? ToolPart ?: return null
    return when (tool.state) {
        ToolState.INPUT_STREAMING -> R.string.live_preparing
        ToolState.INPUT_AVAILABLE -> when (tool.name) {
            "web_search" -> R.string.live_search
            "web_fetch" -> R.string.live_read
            "search_knowledge", GUIDE_FRAGMENTS -> R.string.live_knowledge
            "calculate" -> R.string.live_calculate
            "publish_artifact" -> R.string.live_file
            "read_artifact" -> R.string.live_read_file
            else -> R.string.live_tool
        }
        ToolState.APPROVAL_REQUESTED -> null
        ToolState.OUTPUT_AVAILABLE -> if (tool.preliminary) R.string.live_tool else R.string.live_results
        ToolState.OUTPUT_ERROR -> R.string.live_error
        ToolState.OUTPUT_DENIED -> R.string.live_denied
    }
}

/** Only show a local status for a known handoff. Never synthesize a delivered task report. */
internal fun DeliveryPreferences.undeliveredChatRuns(
    conversationId: String,
    tasks: List<AgentTask>,
    reports: List<TaskReport>,
    failures: List<DeliveryFailure>,
    eligible: (AgentTask) -> Boolean,
): List<DeliveryFailure> {
    if (DeliveryChannel.CHAT !in channels || failures.isEmpty()) return emptyList()
    val delivered = reports.filter { it.conversationId == conversationId }.mapTo(hashSetOf()) { it.taskId to it.runId }
    val current = tasks.filter { it.conversationId == conversationId }.associateBy { it.id }
    return failures.filter { failure ->
        val task = current[failure.taskId] ?: return@filter false
        failure.channel == DeliveryChannel.CHAT && task.runId == failure.runId &&
            failure.reason != DeliveryOutcome.AUTHORIZATION_REVOKED && failure.reason != DeliveryOutcome.ACCEPTED &&
            !task.isActive && task.status != AgentTaskStatus.CANCELLED && !task.inlinePending && !task.reportedInline &&
            (task.id to task.runId) !in delivered && eligible(task)
    }.distinctBy { it.taskId to it.runId }
}

/** Task shortcuts belong to the originating timeline only. Keep streamed payloads out of list rows. */
internal fun DeliveryPreferences.backgroundRuns(conversationId: String, tasks: List<AgentTask>): List<AgentTaskView> {
    if (DeliveryChannel.CHAT !in channels) return emptyList()
    return tasks.mapNotNull { task ->
        if (task.conversationId != conversationId || !reportsToChat(task.runId) || !task.isActive || task.inlinePending || task.reportedInline) {
            return@mapNotNull null
        }
        val attempt = task.attempts.lastOrNull()?.takeIf { it.runId == task.runId } ?: return@mapNotNull null
        AgentTaskView(task.id, conversationId, task.runId, maskText(task.goal), attempt.queuedAt, task.status)
    }
}

// Correlation for display only. Older direct tasks stored their origin in the route.
internal fun newComposerMessageId() = "composer:" + java.util.UUID.randomUUID()

internal val AgentTask.fromComposer: Boolean
    get() = !agent.startsWith("scheduled:") && ("/composed" in agent ||
        messages.firstOrNull()?.let { it.role == Role.USER && it.id.startsWith("composer:") } == true)

internal fun AgentTask.missingAnswer(run: String = runId): Boolean =
    attempts.singleOrNull { it.runId == run }?.let {
        it.status == AgentTaskStatus.FAILED &&
            (it.resultPageBudgetExceeded || it.streamIncomplete || it.outputTruncated || it.failure == dev.ai.elements.harness.runtime.RunFailure.EMPTY_REPLY.name)
    } == true

internal fun String.followUpDisplayText(): String =
    dev.ai.elements.harness.runtime.splitCoalescedFollowUps(this)?.joinToString("\n") ?: this

/** Only transform local user text. Preserve live approval handles and assistant part identity. */
internal fun AgentTask.detailView(): AgentTaskView {
    val view = asView()
    if (!fromComposer) return view
    return view.copy(
        messages = messages.mapIndexed { index, message ->
            if (index == 0 || message.role != Role.USER) return@mapIndexed message
            val part = message.parts.singleOrNull() as? TextPart ?: return@mapIndexed message
            val visible = part.text.followUpDisplayText()
            if (visible == part.text) message else message.copy(parts = listOf(part.copy(text = visible)))
        },
        followUps = followUps.flatMap { dev.ai.elements.harness.runtime.splitCoalescedFollowUps(it) ?: listOf(it) },
    )
}

// Presentation only. Never use this projection for replay, authorization or model context.
internal fun AgentTaskView.forHistoryDisplay() = displayView(includeSummary = false)

private fun AgentTaskView.displayView(includeSummary: Boolean) = copy(
    goal = maskText(goal.followUpDisplayText()),
    messages = messages.map { it.forHistoryDisplay(includeSummary) },
    followUps = emptyList(), error = null, approvalId = null, input = null, unread = false,
)

/** Explicitly opt in to the same top-level model summaries as chat. Do not forward them to tools or drafts. */
internal fun AgentTaskView.forTranscriptDisplay() = displayView(includeSummary = true)

private fun Message.forHistoryDisplay(includeSummary: Boolean = false): Message = copy(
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
            is ReasoningPart -> if (includeSummary) part.copy(text = maskText(part.text)) else null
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

internal fun maskPayload(value: String, input: Boolean = false, hideText: Boolean = false): String {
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
