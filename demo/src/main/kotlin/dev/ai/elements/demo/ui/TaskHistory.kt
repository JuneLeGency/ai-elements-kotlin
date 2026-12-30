package dev.ai.elements.demo.ui

import dev.ai.elements.demo.missingAnswer

import dev.ai.elements.demo.autoReview
import dev.ai.elements.demo.fromComposer

import dev.ai.elements.ui.icons.AiIcons
import dev.ai.elements.demo.investigates
import dev.ai.elements.demo.stageDeadline

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.harness.runtime.outputTruncated
import dev.ai.elements.harness.runtime.resultPageBudgetExceeded
import dev.ai.elements.harness.runtime.streamIncomplete
import dev.ai.elements.harness.runtime.splitCoalescedFollowUps
import dev.ai.elements.harness.runtime.InterruptedTailKind
import dev.ai.elements.harness.runtime.InterruptedTailReport
import dev.ai.elements.harness.runtime.TaskAttempt
import dev.ai.elements.harness.runtime.TaskHumanFeedback
import dev.ai.elements.harness.runtime.TaskSpendEntry
import dev.ai.elements.harness.runtime.diagnoseInterruptedTail
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.AgentTaskView
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.TextPart
import dev.ai.elements.demo.ChatViewModel
import dev.ai.elements.demo.isParallelGoal
import dev.ai.elements.demo.isDraftStage
import dev.ai.elements.demo.isFinalStage
import dev.ai.elements.demo.nextSuggestion
import dev.ai.elements.demo.reviewPhase
import dev.ai.elements.demo.ReviewPhase
import dev.ai.elements.demo.dependencies
import dev.ai.elements.demo.R
import dev.ai.elements.demo.TaskReport
import dev.ai.elements.harness.runtime.TaskBrief
import dev.ai.elements.ui.R as UiR
import dev.ai.elements.ui.chat.AsyncReply
import dev.ai.elements.ui.chat.AgentTimeline
import dev.ai.elements.ui.chat.AgentTimelineStep
import dev.ai.elements.demo.RunActivity
import dev.ai.elements.demo.StepSummary
import dev.ai.elements.demo.stepSummaries
import dev.ai.elements.ui.chat.UserMessage
import dev.ai.elements.demo.maskText
import dev.ai.elements.demo.savedPageCandidate
import dev.ai.elements.demo.extendedReply
import dev.ai.elements.demo.readableExcerpt
import dev.ai.elements.demo.isRevisionRequest
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.size
import dev.ai.elements.ui.chat.ConversationReport
import dev.ai.elements.harness.runtime.DeliveryFailure
import dev.ai.elements.harness.runtime.DeliveryOutcome
import java.text.DateFormat
import java.util.Date
import dev.ai.elements.harness.runtime.runSnapshot
import dev.ai.elements.core.model.ToolPart
import kotlinx.coroutines.launch

internal fun Message?.hasPublishedFile() = this?.parts?.any {
    it is ToolPart && it.name == "publish_artifact" && it.state == dev.ai.elements.core.model.ToolState.OUTPUT_AVAILABLE
} == true

/** A plan has one visible reply. Keep the intermediate result in its own trace. */
internal fun timelineTasks(tasks: List<AgentTask>): List<AgentTask> {
    val finals = tasks.filter { it.isFinalStage }
    val joined = finals.filter { it.status == AgentTaskStatus.COMPLETED }.mapNotNull {
        runCatching { it.dependencies().required.last() }.getOrNull()
    }
    val drafts = tasks.filter { it.isDraftStage || it.investigates }.associateBy { it.id }
    return tasks.filterNot { task ->
        when {
            task.isDraftStage -> task.status == AgentTaskStatus.COMPLETED
            task.investigates -> task.status == AgentTaskStatus.COMPLETED &&
                joined.any { it.taskId == task.id && it.runId == task.runId }
            task.isFinalStage && task.status == AgentTaskStatus.QUEUED -> {
                val input = runCatching { task.dependencies().required.last() }.getOrNull()
                input != null && drafts[input.taskId]?.let { it.runId == input.runId && it.isActive } == true
            }
            else -> false
        }
    }
}

private fun TaskAttempt.failedBeforeDispatch() = status == AgentTaskStatus.FAILED &&
    startedAt == null && restartedFrom == null && reportMessageId == null

/** Failed admission reuses the existing user message on resume. A replay copies it instead. */
internal fun AgentTask.submittedPrompts(): Map<String, List<String>> {
    if (!fromComposer) return emptyMap()
    val initial = attempts.firstOrNull() ?: return emptyMap()
    val users = messages.filter { it.role == Role.USER }
    val first = users.firstOrNull()?.text ?: goal.takeIf { runId == initial.runId } ?: return emptyMap()
    val turns = if (users.size == attempts.size) attempts else attempts.filterIndexed { index, attempt ->
        index == 0 || index == attempts.lastIndex || !attempt.failedBeforeDispatch()
    }
    if (users.size != turns.size) return mapOf(initial.runId to listOf(first))
    return buildMap {
        for ((index, attempt) in turns.withIndex()) {
            if (attempt.restartedFrom != null) continue
            val text = users[index].text
            if (text.isBlank()) continue
            // A rejected admission puts the unconsumed prompt back at the front of the queue.
            if (index > 0 && index == turns.lastIndex && attempt.failedBeforeDispatch() &&
                followUps.firstOrNull() == text) continue
            val prompts = when {
                index == 0 -> listOf(text)
                text.isRevisionRequest() -> listOf(text.substringAfter('\n'))
                else -> splitCoalescedFollowUps(text) ?: listOf(text)
            }
            put(attempt.runId, prompts)
        }
    }
}

/** A static local navigation link, never a status update or a model message. */
internal fun taskCenterRows(
    owner: String,
    tasks: List<AgentTask>,
    reports: List<TaskReport>,
    acknowledged: Set<String>,
    eligible: (AgentTask, String) -> Boolean,
    open: (String, String) -> Unit,
): List<ConversationReport> {
    val delivered = reports.filter { it.conversationId == owner }.mapTo(mutableSetOf()) { it.taskId to it.runId }
    return tasks.filter { it.conversationId == owner }.flatMap { task ->
        val prompts = task.submittedPrompts()
        task.attempts.mapNotNull { attempt ->
            val run = attempt.runId
            if (attempt.reportedInline || (task.id to run) in delivered ||
                (run !in acknowledged && run !in prompts) || !eligible(task, run)) return@mapNotNull null
            ConversationReport(run, attempt.queuedAt) {
                Row(
                    Modifier.testTag("chat-task-center-$run")
                        .clickable(onClickLabel = stringResource(R.string.route_open_task)) { open(task.id, run) }
                        .heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(AiIcons.Subject, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                    Text(stringResource(R.string.handoff_center), style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Icon(AiIcons.ChevronRight, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

internal fun undeliveredRows(
    failures: List<DeliveryFailure>,
    open: (String, String) -> Unit,
): List<ConversationReport> = failures.map { failure ->
    ConversationReport(failure.runId, failure.atMs) {
        val label = when (failure.reason) {
            DeliveryOutcome.PERMANENT_FAILURE -> R.string.chat_result_unverified
            else -> R.string.chat_result_undelivered
        }
        Row(
            Modifier.testTag("chat-undelivered-${failure.runId}")
                .clickable(onClickLabel = stringResource(R.string.route_open_run)) { open(failure.taskId, failure.runId) }
                .heightIn(min = 48.dp).padding(vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(label), Modifier.weight(1f, fill = false), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Icon(AiIcons.ChevronRight, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
        }
    }
}

internal fun submittedRows(tasks: List<AgentTask>): List<ConversationReport> = tasks.flatMap { task ->
    if (!task.fromComposer) return@flatMap emptyList()
    val prompts = task.submittedPrompts()
    val sent = task.attempts.flatMap { turn ->
        prompts[turn.runId].orEmpty().mapIndexed { index, prompt ->
            val key = turn.runId + if (index == 0) "" else "-$index"
            ConversationReport("asked-$key", turn.queuedAt) {
                UserMessage(Message("request-$key", Role.USER, listOf(TextPart("text", maskText(prompt)))),
                    modifier = Modifier.testTag("submitted-$key").padding(bottom = 8.dp))
            }
        }
    }
    val queued = task.followUps.flatMap { splitCoalescedFollowUps(it) ?: listOf(it) }
    sent + queued.mapIndexed { index, text ->
        val key = "waiting-${task.runId}-$index"
        ConversationReport(key, task.attempts.lastOrNull()?.queuedAt ?: task.createdAt) {
            Column(Modifier.fillMaxWidth().testTag(key), horizontalAlignment = Alignment.End) {
                UserMessage(Message(key, Role.USER, listOf(TextPart("text", maskText(text)))))
                if (index == queued.lastIndex) Text(stringResource(if (task.isActive) R.string.follow_waiting else R.string.follow_paused),
                    Modifier.padding(end = 8.dp, top = 4.dp), style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
internal fun List<StepSummary>.timelineRows(): List<AgentTimelineStep> {
    val counts = groupingBy { it.label }.eachCount()
    val seen = mutableMapOf<Int, Int>()
    val rows = mutableListOf<AgentTimelineStep>()
    for (step in this) {
        val name = stringResource(step.label)
        val total = counts.getValue(step.label)
        val index = (seen[step.label] ?: 0) + 1
        seen[step.label] = index
        val label = if (total > 1) "$name · $index/$total" else name
        rows.add(AgentTimelineStep(step.id, label, step.state, step.preliminary))
    }
    return rows
}

internal fun queuedDeadlines(tasks: List<AgentTask>): Map<Pair<String, String>, Long> =
    tasks.mapNotNull { task ->
        if (task.status != AgentTaskStatus.QUEUED || (!task.isFinalStage && !task.investigates)) return@mapNotNull null
        val at = runCatching { task.stageDeadline }.getOrNull()?.takeIf { it > 0 } ?: return@mapNotNull null
        (task.id to task.runId) to at
    }.toMap()

/** The same run ID replaces progress with the reply. Labels never become input to the model. */
internal fun progressRows(
    runs: List<AgentTaskView>,
    feedback: List<TaskHumanFeedback>,
    onOpen: (String, String) -> Unit,
    directRuns: Set<String>,
    activity: Map<Pair<String, String>, RunActivity>,
    inspect: (String, String, String) -> Unit,
    withBubble: Set<String>,
    deadlines: Map<Pair<String, String>, Long>,
    acknowledged: Set<String>,
    focusedRun: String?,
    respond: (String, String) -> Unit,
): List<ConversationReport> = runs.map { run ->
    val receipt = feedback.singleOrNull { it.taskId == run.id && it.runId == run.runId && it.status == run.status }
    ConversationReport(run.runId, run.createdAt) content@{
        val projected = activity[run.id to run.runId]
        val tool = projected?.label
        val label = when {
            run.status == AgentTaskStatus.WAITING_INPUT && directRuns.singleOrNull() == run.runId -> R.string.reply_question
            run.needsAttention && directRuns.singleOrNull() == run.runId -> R.string.route_open_run
            run.status == AgentTaskStatus.WAITING_APPROVAL -> R.string.reply_approval
            run.status == AgentTaskStatus.WAITING_INPUT -> R.string.reply_question
            run.status == AgentTaskStatus.QUEUED -> R.string.reply_wait
            tool != null -> tool
            receipt?.lastDecision in setOf("APPROVED", "INPUT_ACCEPTED") -> R.string.reply_continue
            else -> R.string.reply_working
        }
        val open = { onOpen(run.id, run.runId) }
        if (runs.size == 1 && run.runId in withBubble && run.status == AgentTaskStatus.RUNNING &&
            projected?.steps.isNullOrEmpty() && label == R.string.reply_working && run.id to run.runId !in deadlines) {
            dev.ai.elements.ui.chat.PendingReply(
                runId = run.runId, startedAtMillis = run.createdAt,
                acknowledgement = if (run.runId in acknowledged) null else stringResource(R.string.reply_taking_time),
                statusLabel = stringResource(R.string.reply_composing),
                openLabel = stringResource(R.string.art_progress), onOpen = open,
            )
            return@content
        }
        val selectable = directRuns.size > 1 && run.runId in directRuns
        val focused = selectable && run.runId == focusedRun
        val selection = if (focused) Modifier.border(
            1.5.dp, MaterialTheme.colorScheme.primary, MaterialTheme.shapes.medium,
        ) else Modifier
        AgentTimeline(
            run.runId, run.status, deadlines[run.id to run.runId]?.let {
                stringResource(R.string.stage_time, java.text.DateFormat.getDateTimeInstance(
                    java.text.DateFormat.SHORT, java.text.DateFormat.SHORT,
                ).format(java.util.Date(it)))
            } ?: stringResource(label), open,
            Modifier.testTag("chat-run-${run.runId}").then(selection)
                .semantics { if (selectable) selected = focused }.clickable(onClick = open),
            steps = projected?.steps.orEmpty().timelineRows(),
            context = run.goal.takeIf { runs.size > 1 && run.runId !in withBubble },
            onInspect = { inspect(run.id, run.runId, it) },
        ) {
            if (run.needsAttention) {
                ChatAction(DemoIcons.EditNote,
                    stringResource(if (run.runId in directRuns) R.string.parent_respond else R.string.route_respond),
                    "respond-run-${run.runId}") { respond(run.id, run.runId) }
            } else {
                ChatAction(AiIcons.OpenInFull, stringResource(R.string.art_progress), "progress-${run.runId}", onClick = open)
            }
        }
    }
}

internal fun httpStatus(error: String?): String? =
    Regex("""^HTTP ([45][0-9]{2})\b""").find(error.orEmpty())?.value?.plus(" · ")

/** Reading a report only moves its recovery affordance. A new attempt invalidates it. */
internal fun canOfferRetry(task: AgentTask, report: TaskReport): Boolean =
    task.id == report.taskId && task.runId == report.runId && task.conversationId == report.conversationId &&
        task.restartable && task.status == report.status &&
        (task.status == AgentTaskStatus.FAILED || task.status == AgentTaskStatus.INTERRUPTED)

// Protect arithmetic in report prose from Markdown emphasis. Preserve code and URL targets.
internal fun reportProse(text: String): String {
    if ('*' !in text) return text
    return Regex("""```[\s\S]*?```|`[^`\n]*`|https?://\S+|(?<=\d)\*(?=\d)""").replace(text) {
        if (it.value == "*") "×" else it.value
    }
}

/** This projection has no editable tools, decisions or model history of its own. */
internal fun reportsFor(
    conversationId: String,
    tasks: List<AgentTask>,
    deliveries: List<TaskReport>,
    onOpen: (String, String) -> Unit,
    onNext: ((AgentTask) -> Unit)? = null,
    promptTimes: List<Long> = emptyList(),
    inspect: ((String, String, String) -> Unit)? = null,
    acknowledged: Set<String> = emptySet(),
    compareRun: String? = null,
    onCompare: (() -> Unit)? = null,
    priorSteps: (AgentTask, TaskReport) -> List<StepSummary> = { _, _ -> emptyList() },
    recover: (@Composable (AgentTask) -> Unit)? = null,
): List<ConversationReport> {
    val owned = tasks.filter { it.conversationId == conversationId }.associateBy { it.id }
    val questions = java.util.TreeSet(promptTimes)
    val prompts = owned.values.associate { it.id to it.submittedPrompts() }
    val submittedAt = owned.values.flatMap { task ->
        task.attempts.filter { it.runId in prompts.getValue(task.id) }
    }.associate { it.runId to it.queuedAt }
    questions.addAll(submittedAt.values)
    return deliveries.mapNotNull { report ->
        val task = owned[report.taskId] ?: return@mapNotNull null
        if (report.conversationId != conversationId) return@mapNotNull null
        val origin = task.attempts.singleOrNull { it.runId == report.runId }?.restartedFrom ?: report.runId
        val submitted = prompts.getValue(task.id)[origin]?.joinToString(" · ")
        val interleaved = questions.higher(submittedAt[origin] ?: task.createdAt)?.let { it <= report.finishedAt } == true
        ConversationReport(report.runId, report.finishedAt) {
            val answer = when (report.status) {
                AgentTaskStatus.FAILED -> when {
                    task.attempts.singleOrNull { it.runId == report.runId }?.resultPageBudgetExceeded == true ->
                        stringResource(R.string.reply_read_limit)
                    task.attempts.singleOrNull { it.runId == report.runId }?.streamIncomplete == true ->
                        stringResource(R.string.reply_incomplete)
                    task.attempts.singleOrNull { it.runId == report.runId }?.outputTruncated == true ->
                        stringResource(R.string.reply_truncated)
                    task.missingAnswer(report.runId) -> stringResource(R.string.reply_missing_answer)
                    else -> stringResource(R.string.reply_failed) + " " +
                        httpStatus(task.error.takeIf { task.runId == report.runId }).orEmpty().removeSuffix(" · ")
                }
                AgentTaskStatus.INTERRUPTED -> stringResource(R.string.reply_interrupted)
                else -> maskText(report.summary).ifBlank { stringResource(R.string.reply_empty) }
                    .let { if (task.isFinalStage) reportProse(it).replace(Regex("(?<!\\n)\\n(?!\\n)"), "\n\n") else it }
            }
            val open = { onOpen(task.id, report.runId) }
            val reply = remember(task, report.runId) { task.runSnapshot(report.runId)?.messages?.singleOrNull() }
            val review = task.reviewPhase(report.status, reply)
            val passed = review == ReviewPhase.ACCEPTED || review == ReviewPhase.REVISED
            val suggestion = if (passed && report.runId == task.runId && onNext != null)
                task.nextSuggestion()?.let(::maskText) else null
            val published = reply.hasPublishedFile()
            val source = remember(reply) {
                if (published || report.status != AgentTaskStatus.COMPLETED) null
                else savedPageCandidate(reply?.text.orEmpty())
            }
            val count = task.attempts.singleOrNull { it.runId == report.runId }?.toolCalls ?: 0
            val autoCount = task.attempts.singleOrNull { it.runId == report.runId }
                ?.decisions?.count { it.outcome == "AUTO_APPROVED" } ?: 0
            val stoppedAtApproval = report.status == AgentTaskStatus.INTERRUPTED &&
                task.attempts.singleOrNull { it.runId == report.runId }?.failure == "INTERRUPTED_AT_APPROVAL"
            val steps = remember(task, report, reply) {
                if (reply == null && task.isActive) priorSteps(task, report)
                else reply.stepSummaries(stoppedAtApproval)
            }
            Column(Modifier.testTag("chat-report-${report.runId}")) {
                val change = task.runSnapshot(report.runId)?.goal?.takeIf { it.isRevisionRequest() }
                if (change != null && submitted == null) UserMessage(Message("change-${report.runId}", Role.USER,
                    listOf(TextPart("text", maskText(change.substringAfter('\n'))))),
                    modifier = Modifier.padding(vertical = 8.dp))
                val older = published && !task.isActive && task.runId != report.runId &&
                    task.runSnapshot(task.runId)?.messages?.singleOrNull().hasPublishedFile() &&
                    deliveries.any { it.conversationId == conversationId && it.taskId == task.id && it.runId == task.runId }
                var reveal by rememberSaveable(task.id, report.runId) { mutableStateOf(false) }
                if (older) {
                    val ordinal = task.attempts.indexOfFirst { it.runId == report.runId } + 1
                    TextButton(onClick = { reveal = !reveal }, modifier = Modifier.testTag("earlier-${report.runId}")) {
                        Icon(DemoIcons.Schedule, null, Modifier.size(17.dp))
                        Text(stringResource(if (reveal) R.string.art_hide_version else R.string.art_show_version, ordinal),
                            modifier = Modifier.padding(start = 6.dp))
                    }
                }
                if (older && !reveal) return@Column
                if (published || source != null || report.recoveredPublication != null) {
                    TaskFiles(task, report.runId, source, recovery = report.recoveredPublication)
                }
                else if (change != null) Text(stringResource(R.string.art_unchanged))
                val fold = published && answer.length > 160 && report.status == AgentTaskStatus.COMPLETED &&
                    report.sources.isEmpty() && task.nextSuggestion() == null
                val full = remember(reply, report.summary) {
                    if (report.status == AgentTaskStatus.COMPLETED && !task.isFinalStage)
                        extendedReply(report.summary, reply?.text) else null
                }
                val expanded = rememberSaveable(task.id, report.runId) { androidx.compose.runtime.mutableStateOf(false) }
                val references = LocalReferenceDraft.current
                val showQuote = !published && reply != null && report.status == AgentTaskStatus.COMPLETED &&
                    references != null && reply.text.isNotBlank()
                val quote: @Composable () -> Unit = {
                    if (showQuote) ChatAction(AiIcons.Link, stringResource(R.string.ref_quote), "quote-task-${report.runId}") {
                        references.pick(dev.ai.elements.demo.ReferenceKey(dev.ai.elements.demo.ReferenceKind.TASK,
                            reply.id, task.id, report.runId))
                    }
                }
                if (review != null) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { ReviewReceipt(task, report.runId, review, open) }
                    quote()
                }
                AsyncReply(when {
                    review == ReviewPhase.UNSUPPORTED -> stringResource(R.string.audit_more_sources)
                    review == ReviewPhase.INVALID -> stringResource(R.string.audit_bad_format)
                    review == ReviewPhase.INTERRUPTED -> stringResource(R.string.audit_incomplete)
                    suggestion != null -> reply?.parts?.filterIsInstance<TextPart>()
                        ?.singleOrNull { it.id == "checked" }?.text?.let { reportProse(maskText(it)) } ?: answer
                    report.recoveredPublication != null -> ""
                    source != null -> stringResource(R.string.art_source)
                    fold && !expanded.value -> ""
                    full != null -> if (expanded.value) full else readableExcerpt(answer)
                    else -> answer
                },
                    "", open,
                    modifier = Modifier.testTag("agent-task-${task.id}").clickable(onClick = open),
                    context = when {
                        change != null || task.isFinalStage || (submitted != null || report.runId in acknowledged) && !interleaved -> null
                        submitted != null -> "↳ " + maskText(submitted).take(64)
                        else -> maskText(report.goal).take(90)
                    },
                    sources = if (report.status == AgentTaskStatus.COMPLETED) report.sources else emptyList()) {
                    val calls = steps.timelineRows()
                    val details = stringResource(R.string.route_open_run)
                    val showMore = (fold || full != null) && source == null
                    val showCompare = onCompare != null && report.runId == compareRun && task.runId == report.runId
                    val showNext = suggestion == null && onNext != null && task.runId == report.runId && task.nextSuggestion() != null
                    val actions: @Composable () -> Unit = {
                        FlowRow {
                            if (showMore) {
                                ChatAction(if (expanded.value) AiIcons.Remove else AiIcons.Add,
                                    stringResource(when {
                                        expanded.value -> R.string.art_less
                                        fold -> R.string.art_more
                                        else -> R.string.art_full
                                    }), "instructions-${report.runId}") { expanded.value = !expanded.value }
                            }
                            if (showQuote && review == null) quote()
                            if (showCompare) {
                                ChatAction(AiIcons.AccountTree, stringResource(R.string.compare_reports),
                                    "chat-compare-${report.runId}") { onCompare() }
                            }
                            if (showNext) {
                                ChatAction(AiIcons.PlaylistAdd, stringResource(R.string.stage_adopt),
                                    "chat-next-${report.runId}") { onNext(task) }
                            }
                        }
                    }
                    if (calls.isEmpty() && count == 0) {
                        if (review == null) ChatAction(AiIcons.Subject, details, "details-${report.runId}", onClick = open)
                        actions()
                    } else {
                        AgentTimeline(
                            report.runId, report.status,
                            if (task.missingAnswer(report.runId)) details
                            else if (steps.isNotEmpty() && count <= steps.size && steps.first().label != R.string.step_other &&
                                steps.all { it.label == steps.first().label })
                                stringResource(steps.first().label) + if (steps.size > 1) " · ${steps.size}" else ""
                            else stringResource(R.string.art_calls, count.takeIf { it > 0 } ?: calls.size),
                            open, steps = calls,
                            onInspect = inspect?.let { show -> { id -> show(task.id, report.runId, id) } },
                            action = actions.takeIf { showMore || (showQuote && review == null) || showNext || showCompare },
                        )
                    }
                }
                if (autoCount > 0) {
                    Text(stringResource(R.string.auto_site_count, autoCount),
                        Modifier.testTag("details-auto-${report.runId}").clickable(onClick = open).padding(6.dp),
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                }
                if (suggestion != null && onNext != null) NextStep(suggestion, report.runId) { onNext(task) }
                if (review != ReviewPhase.UNSUPPORTED && canOfferRetry(task, report)) recover?.invoke(task)
            }
        }
    }
}

@Composable
internal fun TaskTraceDialog(viewModel: ChatViewModel, task: AgentTask, onOpen: (String) -> Unit, onDismiss: () -> Unit) {
    val attempts = task.attempts
    val spend = taskSpend(viewModel, task)
    val fees = taskToolSpend(viewModel, task)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.route_trace)) },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (attempts.isEmpty()) item { Text(stringResource(R.string.route_no_trace)) }
                items(attempts.asReversed(), key = { it.runId }) { attempt ->
                    Column(Modifier.fillMaxWidth().testTag("attempt-${attempt.runId}")) {
                        AttemptSummary(attempt, spend)
                        ToolSpendSummary(fees?.filter { it.runId == attempt.runId }, attempt.runId)
                        TaskIdentitySummary(viewModel, task)
                        ToolCheckpointSummary(viewModel, task, attempt.runId)
                        TextButton(
                            onClick = { onOpen(attempt.runId) },
                            modifier = Modifier.testTag("open-attempt-${attempt.runId}"),
                        ) { Text(stringResource(if (attempt.status.isActive) R.string.route_progress else R.string.route_open_run)) }
                    }
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text(stringResource(R.string.close)) } },
    )
}

@Composable
internal fun AttemptSummary(attempt: TaskAttempt, spend: List<TaskSpendEntry>?, compact: Boolean = false) {
    var expanded by rememberSaveable(attempt.runId) { mutableStateOf(false) }
    val date = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM) }
    Column(Modifier.fillMaxWidth()) {
        if (compact) {
            val elapsed = attempt.startedAt?.let { start ->
                attempt.finishedAt?.let { end -> (end - start).coerceAtLeast(0) }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                val colors = MaterialTheme.colorScheme
                val accent = when (attempt.status) {
                    AgentTaskStatus.FAILED -> colors.error
                    AgentTaskStatus.COMPLETED -> colors.primary
                    else -> colors.onSurfaceVariant
                }
                Surface(shape = MaterialTheme.shapes.extraLarge, color = accent.copy(alpha = .09f)) {
                    Text(stringResource(statusLabel(attempt.status)), Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        color = accent, style = MaterialTheme.typography.labelMedium)
                }
                val automatic = attempt.decisions.count { it.outcome == "AUTO_APPROVED" }
                val parts = listOfNotNull(
                    elapsed?.let { android.text.format.DateUtils.formatElapsedTime(it / 1000) },
                    if (attempt.toolCalls > 0) stringResource(R.string.run_tool_count, attempt.toolCalls) else null,
                )
                Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                    if (parts.isNotEmpty()) Text(parts.joinToString("  ·  "), style = MaterialTheme.typography.labelLarge,
                        color = colors.onSurfaceVariant)
                    if (automatic > 0) Text(stringResource(R.string.auto_site_count, automatic),
                        style = MaterialTheme.typography.labelSmall, color = colors.primary)
                }
                ChatAction(if (expanded) AiIcons.ExpandMore else AiIcons.DataUsage, stringResource(if (expanded) UiR.string.ai_collapse else R.string.run_metrics),
                    "run-metrics-${attempt.runId}") { expanded = !expanded }
            }
        }
        if (!compact || expanded) {
            Text(
                "#${attempt.runId.take(8)} · " + stringResource(statusLabel(attempt.status)),
                style = MaterialTheme.typography.titleSmall,
            )
            Text(date.format(Date(attempt.queuedAt)))
            val start = attempt.startedAt
            val end = attempt.finishedAt
            if (start != null) Text(stringResource(R.string.route_wait_ms, (start - attempt.queuedAt).coerceAtLeast(0)))
            if (start != null && end != null) Text(stringResource(R.string.route_run_ms, (end - start).coerceAtLeast(0)))
            Text(stringResource(R.string.route_usage_counts, attempt.toolCalls, attempt.tokens))
        }
        SpendSummary(spend?.filter { it.runId == attempt.runId }, attempt.runId)
        attempt.restartedFrom?.let { Text(stringResource(R.string.route_restarted, it.take(8))) }
        if (attempt.reportedInline) Text(stringResource(R.string.route_inline))
        attempt.failure?.takeUnless { it == "INTERRUPTED_AT_APPROVAL" }?.let {
            Text(when {
                attempt.resultPageBudgetExceeded -> stringResource(R.string.detail_read_limit)
                attempt.streamIncomplete -> stringResource(R.string.detail_incomplete)
                attempt.outputTruncated -> stringResource(R.string.detail_truncated)
                else -> it
            },
                color = MaterialTheme.colorScheme.error)
        }
        for (decision in attempt.decisions) {
            Text(date.format(Date(decision.at)) + " · " + stringResource(decisionLabel(decision.outcome)))
        }
    }
}

@Composable
internal fun TaskIdentitySummary(viewModel: ChatViewModel, task: AgentTask) {
    if ("/identity:" !in task.agent) return
    val catalog by viewModel.runtime.identities.store.state.collectAsStateWithLifecycle()
    val profiles by viewModel.providers.profiles.collectAsStateWithLifecycle()
    val identity = remember(task.agent, catalog, profiles) { viewModel.runtime.taskIdentity(task) }
    Text(
        if (identity == null) stringResource(R.string.identity_unavailable)
        else stringResource(R.string.identity_pinned, identity.name, identity.version),
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.testTag("identity-pinned"),
    )
}

@Composable
internal fun ToolCheckpointSummary(viewModel: ChatViewModel, task: AgentTask, runId: String) {
    if ("/steps:" !in task.agent) return
    val reads by produceState(0, task.id, runId, task.status) {
        value = try {
            viewModel.runtime.completedReads(task, runId)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            -1
        }
    }
    if (reads != 0) {
        Text(
            if (reads < 0) stringResource(R.string.tool_steps_unavailable) else stringResource(R.string.tool_steps_saved, reads),
            modifier = Modifier.testTag("tool-checkpoint-$runId"),
            color = if (reads < 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

internal fun statusLabel(status: AgentTaskStatus) = when (status) {
    AgentTaskStatus.QUEUED -> UiR.string.ai_task_queued
    AgentTaskStatus.RUNNING -> UiR.string.ai_tool_running
    AgentTaskStatus.WAITING_APPROVAL -> UiR.string.ai_task_needs_approval
    AgentTaskStatus.WAITING_INPUT -> UiR.string.ai_task_needs_input
    AgentTaskStatus.COMPLETED -> UiR.string.ai_step_done
    AgentTaskStatus.FAILED -> UiR.string.ai_task_failed
    AgentTaskStatus.INTERRUPTED -> UiR.string.ai_task_interrupted
    AgentTaskStatus.CANCELLED -> UiR.string.ai_task_cancelled
}

private fun decisionLabel(outcome: String) = when (outcome) {
    "APPROVED" -> R.string.route_approved
    "GROUP_APPROVED" -> R.string.group_given
    "APPROVED_SCOPE" -> R.string.auto_site_given
    "AUTO_APPROVED" -> R.string.auto_site_used
    "DENIED" -> R.string.route_denied
    "INPUT_ACCEPTED" -> R.string.route_answered
    "INPUT_DECLINED" -> R.string.route_declined
    "INPUT_CANCELLED" -> R.string.route_dismissed
    "EXPIRED" -> R.string.route_expired
    else -> R.string.route_recorded
}

internal data class RecoveryGuidance(
    val report: InterruptedTailReport,
    val hintRes: Int,
    val confirmRes: Int,
    val isWarning: Boolean,
)

internal fun recoveryGuidance(task: AgentTask): RecoveryGuidance {
    val report = diagnoseInterruptedTail(task)
    val confirm = if (report.hasMutatingCalls) R.string.route_restart_mutating_confirm else R.string.route_restart_confirm
    return when (report.kind) {
        InterruptedTailKind.TOOL_UNCONFIRMED -> RecoveryGuidance(
            report = report,
            hintRes = R.string.route_recovery_unconfirmed,
            confirmRes = R.string.route_restart_mutating_confirm,
            isWarning = true,
        )
        InterruptedTailKind.TOOL_AWAITING_APPROVAL -> RecoveryGuidance(
            report = report,
            hintRes = R.string.route_recovery_awaiting_approval,
            confirmRes = confirm,
            isWarning = report.hasMutatingCalls,
        )
        InterruptedTailKind.TOOL_PROPOSED_NOT_EXECUTED -> RecoveryGuidance(
            report = report,
            hintRes = R.string.route_recovery_not_executed,
            confirmRes = confirm,
            isWarning = report.hasMutatingCalls,
        )
        InterruptedTailKind.TOOLS_FINISHED_AWAITING_ANSWER -> RecoveryGuidance(
            report = report,
            hintRes = R.string.route_recovery_tools_finished,
            confirmRes = confirm,
            isWarning = report.hasMutatingCalls,
        )
        InterruptedTailKind.PARTIAL_FINAL_RESPONSE -> RecoveryGuidance(
            report = report,
            hintRes = R.string.route_recovery_partial,
            confirmRes = confirm,
            isWarning = report.hasMutatingCalls,
        )
        InterruptedTailKind.BEFORE_FIRST_OUTPUT -> RecoveryGuidance(
            report = report,
            hintRes = R.string.route_recovery_before_output,
            confirmRes = R.string.route_restart_confirm,
            isWarning = false,
        )
        InterruptedTailKind.NONE -> RecoveryGuidance(
            report = report,
            hintRes = R.string.route_recovery_hint,
            confirmRes = R.string.route_restart_confirm,
            isWarning = false,
        )
    }
}

@Composable
private fun RecoveryAdvice(vm: ChatViewModel, task: AgentTask) {
    val scope = rememberCoroutineScope()
    var busy by remember(task.runId) { mutableStateOf(false) }
    var advice by remember(task.runId) { mutableStateOf<Set<String>?>(null) }
    val result = advice
    if (result == null) {
        TextButton(onClick = {
            busy = true
            scope.launch {
                try {
                    advice = vm.runtime.parallelAdvice(task)
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    advice = emptySet()
                } finally {
                    busy = false
                }
            }
        }, enabled = !busy, modifier = Modifier.testTag("parallel-advice")) {
            Text(stringResource(if (busy) R.string.parallel_thinking else R.string.parallel_advice))
        }
    } else {
        Text(if (result.isEmpty()) stringResource(R.string.parallel_manual) else
            stringResource(R.string.parallel_suggestion, result.joinToString(", ") { if (it == "join") "Σ" else it.uppercase() }),
            style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("parallel-suggestion"))
    }
}

@Composable
internal fun RecoveryActions(viewModel: ChatViewModel, task: AgentTask, inChat: Boolean = false) {
    val scope = rememberCoroutineScope()
    val runtime = viewModel.taskRuntime
    val reconnect = viewModel.runtime.canReconnect(task)
    val guidance = remember(task) { recoveryGuidance(task) }
    val retryLabel = if (task.isParallelGoal) R.string.parallel_retry else R.string.route_restart
    var prompt by remember(task.id, task.runId) { mutableStateOf<Int?>(null) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        if (!inChat || (!task.autoReview && !task.missingAnswer()) || guidance.isWarning) Text(
            stringResource(if (task.isParallelGoal) R.string.parallel_recovery else guidance.hintRes),
            style = MaterialTheme.typography.bodySmall,
            color = if (guidance.isWarning) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.testTag("recovery-diagnosis-${guidance.report.kind.name}"),
        )
        if (task.isParallelGoal && task.restartable) RecoveryAdvice(viewModel, task)
        if (!inChat && guidance.report.pendingToolCallIds.isNotEmpty()) {
            Text(
                stringResource(
                    R.string.route_recovery_pending_calls,
                    guidance.report.pendingToolCallIds.joinToString(", "),
                ),
                style = MaterialTheme.typography.labelSmall,
                color = if (guidance.isWarning) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("recovery-pending-calls"),
            )
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (reconnect) {
                FilledTonalButton(
                    onClick = { scope.launch { viewModel.taskAction { runtime.reconnect(task.id, task.runId) } } },
                    modifier = Modifier.testTag("reconnect-task"),
                ) { Text(stringResource(R.string.personal_reconnect)) }
            } else if (task.restartable) {
                FilledTonalButton(
                    onClick = { prompt = retryLabel },
                    modifier = Modifier.testTag("restart-task"),
                ) { Text(stringResource(retryLabel)) }
            }
            if (task.followUps.isNotEmpty()) {
                TextButton(
                    onClick = { prompt = R.string.route_resume },
                    modifier = Modifier.testTag("resume-followups"),
                ) { Text(stringResource(R.string.route_resume)) }
            }
        }
    }
    prompt?.let { action ->
        val restart = action == retryLabel
        AlertDialog(
            onDismissRequest = { prompt = null },
            title = { Text(stringResource(action)) },
            text = {
                Text(stringResource(if (restart && task.isParallelGoal) R.string.parallel_confirm else if (restart) guidance.confirmRes else R.string.route_resume_confirm))
            },
            dismissButton = { TextButton({ prompt = null }) { Text(stringResource(R.string.cancel)) } },
            confirmButton = {
                TextButton(onClick = {
                    prompt = null
                    scope.launch {
                        viewModel.taskAction {
                            if (inChat && (viewModel.conversationId.value != task.conversationId ||
                                    !viewModel.runtime.ownsChatTask(task) || !viewModel.runtime.hasParentGrant(task))) {
                                return@taskAction false
                            }
                            if (restart) runtime.restart(task.id, task.runId)
                            else runtime.resumeFollowUpsCoalesced(task.id, task.runId)
                        }
                    }
                }, modifier = Modifier.testTag("confirm-task-recovery")) { Text(stringResource(action)) }
            },
        )
    }
}

internal fun briefRows(
    briefs: List<TaskBrief>,
    open: (String, String) -> Unit,
) = briefs.map { note ->
    ConversationReport("brief-${note.runId}", note.at) {
        Surface(onClick = { open(note.taskId, note.runId) }, shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.secondaryContainer,
            modifier = Modifier.fillMaxWidth().testTag("brief-${note.runId}")) {
            Column(Modifier.padding(12.dp)) {
                Text(stringResource(R.string.automation_brief_title), style = MaterialTheme.typography.labelMedium)
                Text(note.text)
            }
        }
    }
}
