package dev.ai.elements.demo.ui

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
import dev.ai.elements.harness.runtime.InterruptedTailKind
import dev.ai.elements.harness.runtime.InterruptedTailReport
import dev.ai.elements.harness.runtime.TaskAttempt
import dev.ai.elements.harness.runtime.TaskHumanFeedback
import dev.ai.elements.harness.runtime.TaskSpendEntry
import dev.ai.elements.harness.runtime.diagnoseInterruptedTail
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.AgentTaskView
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.SourceDetails
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.TextPart
import dev.ai.elements.demo.ChatViewModel
import dev.ai.elements.demo.isParallelGoal
import dev.ai.elements.demo.R
import dev.ai.elements.demo.TaskReport
import dev.ai.elements.harness.runtime.TaskBrief
import dev.ai.elements.ui.R as UiR
import dev.ai.elements.ui.chat.AgentReport
import dev.ai.elements.ui.chat.ConversationReport
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.launch

/** The same run ID lets the delivered report replace its in-progress entry. */
internal fun progressRows(
    runs: List<AgentTaskView>,
    feedback: List<TaskHumanFeedback>,
    onOpen: (String, String) -> Unit,
    directRuns: Set<String>,
    respond: (String, String) -> Unit,
): List<ConversationReport> = runs.map { run ->
    val receipt = feedback.singleOrNull { it.taskId == run.id && it.runId == run.runId && it.status == run.status }
    ConversationReport(run.runId, run.createdAt) {
        Surface(
            onClick = { onOpen(run.id, run.runId) },
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth().testTag("chat-run-${run.runId}"),
        ) {
            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(DemoIcons.Schedule, null, tint = MaterialTheme.colorScheme.primary)
                Column(Modifier.weight(1f)) {
                    Text(run.goal, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                    val decision = receipt?.lastDecision?.takeUnless { run.needsAttention }
                    val status = stringResource(statusLabel(run.status))
                    Text(if (decision == null) status else stringResource(decisionLabel(decision)) + " · " + status,
                        style = MaterialTheme.typography.bodySmall)
                }
                if (run.needsAttention) {
                    TextButton(
                        onClick = { respond(run.id, run.runId) },
                        modifier = Modifier.testTag("respond-run-${run.runId}"),
                    ) { Text(stringResource(if (run.runId in directRuns) R.string.parent_respond else R.string.route_respond)) }
                } else {
                    Text(stringResource(R.string.route_progress), style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

internal fun httpStatus(error: String?): String? =
    Regex("""^HTTP ([45][0-9]{2})\b""").find(error.orEmpty())?.value?.plus(" · ")

/** The task ledger stores the full trace. Only delivered summaries become local timeline rows. */
internal fun reportsFor(
    conversationId: String,
    tasks: List<AgentTask>,
    deliveries: List<TaskReport>,
    onOpen: (String, String) -> Unit,
): List<ConversationReport> {
    val owned = tasks.filter { it.conversationId == conversationId }.associateBy { it.id }
    return deliveries.mapNotNull { report ->
        val task = owned[report.taskId] ?: return@mapNotNull null
        if (report.conversationId != conversationId) return@mapNotNull null
        val current = task.runId == report.runId
        val snapshot = task.copy(
            runId = report.runId,
            goal = dev.ai.elements.demo.maskText(report.goal),
            status = report.status,
            finishedAt = report.finishedAt,
            unread = current && task.unread,
            messages = listOf(Message(
                report.runId, Role.ASSISTANT, listOf(TextPart("summary", dev.ai.elements.demo.maskText(report.summary))) + report.sources,
                metadata = SourceDetails.metadata(report.sourceDetails),
            )),
            // Never project arbitrary HTTP bodies or provider diagnostics into parent chat.
            error = null,
        )
        ConversationReport(report.runId, report.finishedAt) {
            Box(Modifier.testTag("chat-report-${report.runId}")) {
                val safe = if (report.status == AgentTaskStatus.FAILED) {
                    val code = if (current) httpStatus(task.error) else null
                    snapshot.copy(error = code.orEmpty() + stringResource(R.string.coord_check))
                } else snapshot
                AgentReport(safe.asView(), onOpen = { onOpen(task.id, report.runId) })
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
internal fun AttemptSummary(attempt: TaskAttempt, spend: List<TaskSpendEntry>?) {
    val date = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM) }
    Column(Modifier.fillMaxWidth()) {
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
        SpendSummary(spend?.filter { it.runId == attempt.runId }, attempt.runId)
        attempt.restartedFrom?.let { Text(stringResource(R.string.route_restarted, it.take(8))) }
        if (attempt.reportedInline) Text(stringResource(R.string.route_inline))
        attempt.failure?.let { Text(it, color = MaterialTheme.colorScheme.error) }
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
internal fun RecoveryActions(viewModel: ChatViewModel, task: AgentTask) {
    val scope = rememberCoroutineScope()
    val runtime = viewModel.taskRuntime
    val reconnect = viewModel.runtime.canReconnect(task)
    val guidance = remember(task) { recoveryGuidance(task) }
    val retryLabel = if (task.isParallelGoal) R.string.parallel_retry else R.string.route_restart
    var prompt by remember(task.id, task.runId) { mutableStateOf<Int?>(null) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        Text(
            stringResource(if (task.isParallelGoal) R.string.parallel_recovery else guidance.hintRes),
            style = MaterialTheme.typography.bodySmall,
            color = if (guidance.isWarning) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.testTag("recovery-diagnosis-${guidance.report.kind.name}"),
        )
        if (task.isParallelGoal && task.restartable) RecoveryAdvice(viewModel, task)
        if (guidance.report.pendingToolCallIds.isNotEmpty()) {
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
