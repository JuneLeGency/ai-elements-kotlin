package dev.ai.elements.demo.ui

import androidx.compose.foundation.clickable
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.HorizontalDivider
import dev.ai.elements.ui.icons.AiIcons
import dev.ai.elements.demo.dependencies
import dev.ai.elements.demo.isDependentGoal
import dev.ai.elements.demo.reviewBeforeJoin
import dev.ai.elements.demo.stageDeadline
import dev.ai.elements.demo.nextSuggestion
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.material3.OutlinedTextField
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.demo.TaskReport
import dev.ai.elements.demo.maskText
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.harness.runtime.resultPageBudgetExceeded
import dev.ai.elements.demo.ChatViewModel
import dev.ai.elements.demo.R
import dev.ai.elements.harness.runtime.TaskAction
import java.text.DateFormat
import java.util.Date

@Composable
private fun GoalProgress(vm: ChatViewModel, task: AgentTask, tasks: List<AgentTask>, reports: List<TaskReport>) {
    val links = runCatching { task.dependencies().required }.getOrNull() ?: return
    var expanded by remember(task.runId) { mutableStateOf(false) }
    if (task.stageDeadline > 0L && task.isActive) {
        Text(stringResource(R.string.stage_time, DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
            .format(Date(task.stageDeadline))), modifier = Modifier.testTag("stage-due"),
            color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
    }
    val count = links.count { link ->
        val current = tasks.any { it.id == link.taskId && it.runId == link.runId && it.status == AgentTaskStatus.COMPLETED }
        current && reports.any {
            it.taskId == link.taskId && it.runId == link.runId && it.conversationId == task.conversationId &&
                it.status == AgentTaskStatus.COMPLETED && it.summary.isNotBlank()
        }
    }
    Row(Modifier.fillMaxWidth().testTag("goal-progress-${task.id}")
        .clickable { expanded = !expanded }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(AiIcons.AccountTree, null, Modifier.size(17.dp), tint = MaterialTheme.colorScheme.primary)
        Text(stringResource(R.string.goal_after_progress, count, links.size),
            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f).padding(horizontal = 8.dp))
        Icon(if (expanded) AiIcons.ExpandMore else AiIcons.ChevronRight, null,
            Modifier.size(19.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (task.status == AgentTaskStatus.QUEUED && task.reviewBeforeJoin && count == links.size) {
        TextButton(onClick = { vm.dismissSummary(); vm.startReadyGoal(task) }, modifier = Modifier.testTag("goal-release")) {
            Text(stringResource(R.string.goal_release))
        }
    }
    if (expanded) Column(Modifier.testTag("goal-links-${task.id}"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for (link in links) {
            val original = tasks.singleOrNull { it.id == link.taskId && it.runId == link.runId }
            val saved = reports.singleOrNull { it.taskId == link.taskId && it.runId == link.runId && it.conversationId == task.conversationId }
            val label = saved?.summary?.let(::plainPreview)?.takeIf { it.isNotEmpty() } ?: original?.goal ?: saved?.goal
            Text("· " + (label?.let(::maskText) ?: stringResource(R.string.personal_task_changed)),
                style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

private fun problem(t: AgentTask) = t.status == AgentTaskStatus.FAILED || t.status == AgentTaskStatus.INTERRUPTED

/** Offer the last two independent deliveries only while both exact runs remain current. */
internal fun comparisonPair(
    owner: String, tasks: List<AgentTask>, reports: List<TaskReport>, eligible: (AgentTask) -> Boolean,
): List<AgentTask> {
    val current = tasks.filter { it.conversationId == owner }.associateBy { it.id }
    val latest = reports.asReversed().asSequence().filter { it.conversationId == owner }
        .mapNotNull { report ->
            current[report.taskId]?.takeIf {
                it.runId == report.runId && report.status == AgentTaskStatus.COMPLETED &&
                    it.status == report.status && report.summary.isNotBlank() && eligible(it)
            }
        }.distinctBy { it.id }.take(2).toList()
    if (latest.size != 2 || latest.any { it.isDependentGoal }) return emptyList()
    if (current.values.any { it.isActive && it.isDependentGoal }) return emptyList()
    return latest.reversed()
}

internal data class CoordinationState(
    val delivered: Map<Pair<String, String>, TaskReport>,
    val rows: List<AgentTask>,
    val urgent: AgentTask?,
    val review: AgentTask?,
    val offer: Boolean,
) {
    val shortcut get() = offer && urgent == null && review == null
}

internal fun coordinationState(vm: ChatViewModel, owner: String, tasks: List<AgentTask>, reports: List<TaskReport>): CoordinationState {
    val delivered = reports.filter { it.conversationId == owner }.associateBy { it.taskId to it.runId }
    fun waitingReview(t: AgentTask): Boolean =
        t.isDependentGoal && t.status == AgentTaskStatus.QUEUED && t.reviewBeforeJoin && runCatching {
            t.dependencies().required.all { delivered[it.taskId to it.runId]?.status == AgentTaskStatus.COMPLETED }
        }.getOrDefault(false)
    val rows = tasks.filter {
        it.conversationId == owner && vm.runtime.ownsChatTask(it) &&
            (it.isActive || delivered[it.id to it.runId]?.status == it.status)
    }.sortedWith(compareByDescending<AgentTask> { waitingReview(it) }
        .thenByDescending { problem(it) }.thenByDescending { it.finishedAt ?: it.createdAt })
    val alerts = rows.filter(::problem)
    val done = rows.count { it.status == AgentTaskStatus.COMPLETED }
    val recoveryVisible = alerts.singleOrNull { it.unread }?.let {
        it.status == AgentTaskStatus.INTERRUPTED && it.restartable && !it.isDependentGoal
    } == true && rows.none { it.needsAttention || waitingReview(it) }
    val offerSummary = alerts.any { it.unread } || done >= 2 || done == 1 && rows.size > 1 || rows.any { it.isDependentGoal }
    // The inline receipt already explains how to narrow oversized inputs. Keep the summary
    // shortcut, but reserve the composer prompt for actionable failures or pending reviews.
    val urgent = alerts.firstOrNull { it.unread && it.attempts.lastOrNull()?.resultPageBudgetExceeded != true }
    return CoordinationState(delivered, rows, urgent, rows.firstOrNull(::waitingReview),
        !recoveryVisible && offerSummary)
}

@Composable
internal fun CoordinationPanel(vm: ChatViewModel, owner: String, tasks: List<AgentTask>, reports: List<TaskReport>, state: CoordinationState) {
    val shown by vm.summary.collectAsStateWithLifecycle()
    val panel by vm.taskPanel.collectAsStateWithLifecycle()
    if (panel != null) return
    val draft by vm.goalDraft.collectAsStateWithLifecycle()
    draft?.takeIf { it.conversation == owner }?.let {
        GoalSelection(vm, it, tasks)
        return
    }
    val (delivered, rows, urgent, waiting) = state
    if (state.offer && !state.shortcut) {
        val label = when {
            urgent?.isDependentGoal == true && urgent.status == AgentTaskStatus.FAILED ->
                stringResource(R.string.stage_suggest_repair) + " · " + maskText(urgent.goal)
            urgent != null -> stringResource(statusLabel(urgent.status)) + " · " + maskText(urgent.goal)
            else -> stringResource(R.string.goal_release) + " · " + maskText(requireNotNull(waiting).goal)
        }
        TextButton(onClick = vm::showSummary, modifier = Modifier.testTag("coord-summary")) {
            Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (urgent == null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
        }
    }
    if (shown != owner) return
    val visible = timelineTasks(rows)
    val counts = stringResource(R.string.coord_counts, visible.count { it.status == AgentTaskStatus.COMPLETED },
        visible.count { it.isActive }, visible.count(::problem))
    val colors = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    val canPlan = rows.any { vm.runtime.coordinates(it) && (it.isActive || it.status == AgentTaskStatus.COMPLETED) }
    TaskSheet(stringResource(R.string.coord_summary), "coord-close", vm::dismissSummary, "coord-sheet", action = {
        if (canPlan) ChatAction(AiIcons.Add, stringResource(R.string.goal_create_after), "goal-create") { vm.planAfter() }
    }) {
        Text(if (rows.isEmpty()) stringResource(R.string.coord_empty) else counts,
            Modifier.padding(start = 22.dp, end = 22.dp, bottom = 12.dp),
            style = typography.bodySmall, color = colors.onSurfaceVariant)
        LazyColumn(Modifier.weight(1f, fill = false).testTag("coord-results"),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            items(visible, key = { it.runId }) { task ->
                val report = delivered[task.id to task.runId]
                val statusColor = when {
                    problem(task) -> colors.error
                    task.needsAttention -> colors.tertiary
                    else -> colors.primary
                }
                val icon = when {
                    problem(task) -> AiIcons.ErrorOutline
                    task.needsAttention -> AiIcons.PanTool
                    task.status == AgentTaskStatus.COMPLETED -> AiIcons.CheckCircle
                    else -> AiIcons.Schedule
                }
                val actionable = vm.runtime.coordinates(task)
                Surface(Modifier.fillMaxWidth().testTag("coord-row-${task.runId}"),
                    shape = RoundedCornerShape(20.dp), color = colors.surfaceContainerLow) {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(icon, null, Modifier.size(18.dp), tint = statusColor)
                            Text(stringResource(statusLabel(task.status)), Modifier.weight(1f).padding(start = 6.dp),
                                style = typography.labelLarge, color = statusColor)
                            if (actionable && (task.isActive || task.status == AgentTaskStatus.COMPLETED)) {
                                ChatAction(AiIcons.Edit, stringResource(R.string.coord_change),
                                    "coord-edit-${task.id}") { vm.editGoal(task) }
                            }
                            ChatAction(AiIcons.OpenInFull, stringResource(R.string.route_open_task),
                                "coord-open-${task.id}") {
                                vm.dismissSummary()
                                vm.openRun(owner, task.id, task.runId, allowLive = true)
                            }
                        }
                        val hosts = remember(report) { report?.sourceHosts().orEmpty() }
                        Text(remember(task.goal, hosts) { goalPreview(task.goal, hosts) }, maxLines = 2, overflow = TextOverflow.Ellipsis,
                            style = typography.titleSmall)
                        if (problem(task)) {
                            val reason = when {
                                task.attempts.lastOrNull()?.resultPageBudgetExceeded == true -> R.string.detail_read_limit
                                task.isDependentGoal && task.attempts.lastOrNull()?.startedAt == null -> R.string.goal_after_blocked
                                else -> R.string.coord_check
                            }
                            Text(stringResource(reason), style = typography.bodyMedium)
                        } else if (task.status == AgentTaskStatus.COMPLETED && report != null) {
                            val text = if (task.nextSuggestion() != null)
                                report.summary.substringBeforeLast("\n\n").substringBeforeLast("\n\n") else report.summary
                            Text(remember(text, hosts) { goalPreview(text, hosts) }, maxLines = 3, overflow = TextOverflow.Ellipsis,
                                style = typography.bodyMedium, color = colors.onSurfaceVariant)
                        }
                        if (task.isDependentGoal) GoalProgress(vm, task, tasks, reports)
                        if (task.isDependentGoal && task.status == AgentTaskStatus.FAILED && actionable) {
                            Text(stringResource(R.string.stage_issue), style = typography.bodySmall)
                            TextButton(onClick = { vm.suggestPlan(task) }, Modifier.testTag("stage-repair-${task.id}")) {
                                Text(stringResource(R.string.stage_repair))
                            }
                        }
                        val suggestion = task.nextSuggestion()
                        if (suggestion != null && actionable) {
                            HorizontalDivider(Modifier.padding(top = 6.dp), color = colors.outlineVariant)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(stringResource(R.string.stage_next), Modifier.weight(1f),
                                    style = typography.labelLarge, color = colors.primary)
                                if (vm.runtime.canUseGoalNote()) ChatAction(AiIcons.Memory,
                                    stringResource(R.string.goal_memory_add), "goal-remember") { vm.proposeGoalMemory(task) }
                                ChatAction(AiIcons.PlaylistAdd, stringResource(R.string.stage_adopt),
                                    "stage-adopt-${task.id}") { vm.suggestPlan(task) }
                            }
                            Text(maskText(suggestion), Modifier.testTag("stage-next"), style = typography.bodyMedium)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun TaskCommandDialog(viewModel: ChatViewModel) {
    val command by viewModel.command.collectAsStateWithLifecycle()
    val request = command ?: return
    val current by viewModel.taskSummaries.collectAsStateWithLifecycle()
    val target = request.target
    var replacement by remember(request) { mutableStateOf(request.text) }
    fun valid(task: AgentTask) = current.any { it.id == task.id && it.runId == task.runId && it.conversationId == request.conversationId }
    val stopping = request.action == TaskAction.STOP
    val title = when {
        target == null -> R.string.route_choose
        request.revise -> R.string.coord_change
        stopping -> R.string.route_confirm_stop
        else -> R.string.route_confirm_follow
    }
    AlertDialog(
        onDismissRequest = viewModel::dismissCommand,
        title = { Text(stringResource(title)) },
        text = {
            if (target == null) {
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(request.choices.asReversed(), key = { it.id }) { task ->
                        val enabled = valid(task)
                        Column(
                            Modifier.fillMaxWidth().testTag("task-choice-${task.id}")
                                .clickable(enabled = enabled) { viewModel.selectCommandTarget(request, task) }
                                .padding(vertical = 12.dp),
                        ) {
                            Text(task.goal, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(
                                if (enabled) taskIdentity(task) else stringResource(R.string.personal_task_changed),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            } else {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (request.proposed) Text(stringResource(R.string.goal_after_proposal),
                        style = MaterialTheme.typography.labelLarge)
                    Text(target.goal)
                    Text(taskIdentity(target), style = MaterialTheme.typography.labelMedium)
                    if (request.revise) {
                        Text(stringResource(R.string.coord_confirm))
                        OutlinedTextField(replacement, { replacement = it }, label = { Text(stringResource(R.string.coord_goal)) },
                            modifier = Modifier.fillMaxWidth().testTag("coord-goal"))
                    } else if (!stopping) Text(request.text, style = MaterialTheme.typography.bodyMedium)
                    if (!valid(target)) Text(stringResource(R.string.personal_task_changed), color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            if (target != null) {
                TextButton(
                    onClick = { viewModel.confirmCommand(request, replacement) },
                    enabled = valid(target) && (!request.revise || (replacement.isNotBlank() && replacement.trim() != target.goal.trim())),
                    modifier = Modifier.testTag("task-command-confirm"),
                ) {
                    Text(stringResource(when {
                        request.revise -> R.string.coord_change
                        stopping -> R.string.personal_stop
                        target.isActive -> R.string.personal_queue
                        else -> R.string.personal_send
                    }))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = viewModel::dismissCommand) { Text(stringResource(R.string.cancel)) }
        },
    )
}

private fun taskIdentity(task: AgentTask): String =
    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(task.createdAt)) + " · " + task.id.take(8)
