package dev.ai.elements.demo.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.ui.Alignment
import dev.ai.elements.demo.GoalDraft
import dev.ai.elements.demo.dependencies
import dev.ai.elements.demo.isDependentGoal
import dev.ai.elements.demo.reviewBeforeJoin
import dev.ai.elements.demo.isDraftStage
import dev.ai.elements.demo.isFinalStage
import dev.ai.elements.demo.investigates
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
import dev.ai.elements.demo.ChatViewModel
import dev.ai.elements.demo.R
import dev.ai.elements.harness.runtime.TaskAction
import java.text.DateFormat
import java.util.Date

@Composable
private fun GoalSelection(vm: ChatViewModel, draft: GoalDraft, current: List<AgentTask>) {
    val repairing = draft.repairOf != null
    val reports by vm.automation.reports.collectAsStateWithLifecycle()
    var review by remember(draft.nonce) { mutableStateOf(draft.review) }
    var staged by remember(draft.nonce) { mutableStateOf(draft.staged) }
    var loop by remember(draft.nonce) { mutableStateOf(false) }
    var investigate by remember(draft.nonce) { mutableStateOf(draft.investigate) }
    var extra by remember(draft.nonce) { mutableStateOf(false) }
    var recover by remember(draft.nonce) { mutableStateOf(false) }
    var useNote by remember(draft.nonce) { mutableStateOf(false) }
    var tomorrow by remember(draft.nonce) { mutableStateOf(draft.tomorrow) }
    var selected by remember(draft.nonce) { mutableStateOf(draft.selected) }
    var text by remember(draft.nonce) { mutableStateOf(draft.text) }
    val live = current.map { it.id to it.runId }.toSet()
    fun valid(task: AgentTask) = task.id to task.runId in live && vm.runtime.coordinates(task)
    AlertDialog(
        onDismissRequest = vm::dismissGoal,
        title = { Text(stringResource(if (repairing) R.string.stage_repair else R.string.goal_create_after)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).testTag("goal-selection")) {
                draft.repairCount?.let {
                    Text(stringResource(R.string.stage_repair_detail, draft.selected.size, it),
                        color = MaterialTheme.colorScheme.primary, modifier = Modifier.testTag("stage-repair-info"))
                }
                if (!repairing && !investigate) Text(stringResource(R.string.goal_after_help), style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(text, { text = it }, label = { Text(stringResource(R.string.goal_after_prompt)) },
                    modifier = Modifier.fillMaxWidth().testTag("goal-instruction"))
                Row(Modifier.fillMaxWidth().testTag("goal-review").toggleable(review) { review = it },
                    verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(review, null)
                    Text(stringResource(R.string.goal_hold))
                }
                if (!repairing && !staged && !useNote && !recover && (investigate || vm.runtime.canInvestigate(false))) {
                    Row(Modifier.fillMaxWidth().testTag("goal-investigate").toggleable(investigate) {
                        investigate = it
                        loop = false
                        tomorrow = false
                        extra = false
                    }, verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(investigate, null)
                        Text(stringResource(R.string.goal_investigate))
                    }
                    if (investigate && (extra || vm.runtime.canInvestigate(true))) Row(
                        Modifier.fillMaxWidth().testTag("goal-extra").toggleable(extra) { extra = it },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(extra, null)
                        Text(stringResource(R.string.goal_extra))
                    }
                }
                if (!investigate) Row(Modifier.fillMaxWidth().testTag("stage-enable").toggleable(staged) { staged = it },
                    verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(staged, null)
                    Text(stringResource(R.string.stage_enable))
                }
                if (staged || (investigate && !review)) Row(Modifier.fillMaxWidth().testTag("stage-tomorrow").toggleable(tomorrow) { tomorrow = it },
                    verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(tomorrow, null)
                    Text(stringResource(if (investigate && !loop) R.string.compare_tomorrow else R.string.stage_tomorrow))
                }
                if (staged || investigate) Row(Modifier.fillMaxWidth().testTag("goal-loop").toggleable(loop) { loop = it },
                    verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(loop, null)
                    Text(stringResource(if (investigate) R.string.compare_loop else R.string.goal_verify_loop))
                }
                if (!investigate && vm.runtime.canUseGoalNote()) Row(Modifier.fillMaxWidth().testTag("goal-note")
                    .toggleable(useNote) { useNote = it }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(useNote, null)
                    Text(stringResource(R.string.goal_memory_opt))
                }
                if (!investigate && !repairing && !review && !staged && !useNote) Row(
                    Modifier.fillMaxWidth().testTag("goal-recover").toggleable(recover) { recover = it },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(recover, null)
                    Text(stringResource(R.string.recover_join))
                }
                val slots = if (repairing) draft.slots(selected) else emptyList()
                val ordered = if (repairing) slots.filterNotNull() + draft.candidates.filterNot { it.id in selected }
                    else draft.candidates
                for (task in ordered) {
                    val checked = task.id in selected
                    val retained = draft.repairOf != null && task.id in draft.selected
                    val limit = if (investigate) 2 else if (draft.repairOf == null) 4 else slots.size
                    val editable = !retained && (checked || (selected.size < limit && valid(task)))
                    Row(Modifier.fillMaxWidth().testTag("goal-source-${task.id}")
                        .toggleable(checked, enabled = editable) {
                            selected = if (it) selected + task.id else selected - task.id
                        }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (retained) {
                            androidx.compose.material3.Icon(DemoIcons.Lock, null, Modifier.padding(end = 6.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else Checkbox(checked, null, enabled = editable)
                        val position = slots.indexOfFirst { it?.id == task.id }
                        val prefix = if (position < 0) "" else "${position + 1}. "
                        Column {
                            Text(prefix + maskText(task.goal), maxLines = 2, overflow = TextOverflow.Ellipsis)
                            val summary = if (repairing && valid(task)) reports.singleOrNull {
                                it.taskId == task.id && it.runId == task.runId &&
                                    it.conversationId == draft.conversation && it.status == AgentTaskStatus.COMPLETED
                            }?.summary else null
                            val detail = when {
                                !valid(task) -> stringResource(R.string.personal_task_changed)
                                !repairing -> taskIdentity(task)
                                else -> "v${task.attempts.size} · " +
                                    (summary?.let(::maskText) ?: stringResource(statusLabel(task.status)))
                            }
                            Text(detail, style = MaterialTheme.typography.labelSmall, maxLines = 2,
                                overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { vm.confirmGoal(draft, selected, text, review, staged,
                if ((staged || (investigate && !review)) && tomorrow) vm.nextReviewTime() else 0L, (staged || investigate) && loop, useNote,
                recover && !repairing && !review && !staged && !useNote, investigate, investigate && extra) },
            enabled = text.trim().length in 1..2000 && selected.isNotEmpty() &&
                (!investigate || (selected.size == 2 && vm.runtime.canInvestigate(extra))) &&
                draft.resolve(selected) != null &&
                draft.candidates.filter { it.id in selected }.all(::valid),
            modifier = Modifier.testTag("goal-commit")) {
                Text(stringResource(if (repairing) R.string.stage_repair else R.string.goal_after_start))
            } },
        dismissButton = { TextButton(onClick = vm::dismissGoal) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun GoalProgress(vm: ChatViewModel, task: AgentTask, tasks: List<AgentTask>, reports: List<TaskReport>) {
    val links = runCatching { task.dependencies().required }.getOrNull() ?: return
    if (task.isDraftStage || task.isFinalStage || task.investigates) {
        Text(stringResource(if (task.investigates) R.string.goal_checking else if (task.isDraftStage) R.string.stage_draft else R.string.stage_verify),
            color = MaterialTheme.colorScheme.primary)
        if (task.stageDeadline > 0L && task.isActive) {
            Text(stringResource(R.string.stage_time, DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                .format(Date(task.stageDeadline))), modifier = Modifier.testTag("stage-due"))
        }
    }
    val count = links.count { link ->
        val current = tasks.any { it.id == link.taskId && it.runId == link.runId && it.status == AgentTaskStatus.COMPLETED }
        current && reports.any {
            it.taskId == link.taskId && it.runId == link.runId && it.conversationId == task.conversationId &&
                it.status == AgentTaskStatus.COMPLETED && it.summary.isNotBlank()
        }
    }
    Text(stringResource(R.string.goal_after_progress, count, links.size),
        style = MaterialTheme.typography.labelMedium, modifier = Modifier.testTag("goal-progress-${task.id}"))
    if (task.status == AgentTaskStatus.QUEUED && task.reviewBeforeJoin && count == links.size) {
        TextButton(onClick = { vm.dismissSummary(); vm.startReadyGoal(task) }, modifier = Modifier.testTag("goal-release")) {
            Text(stringResource(R.string.goal_release))
        }
    }
    for (link in links) {
        val original = tasks.singleOrNull { it.id == link.taskId && it.runId == link.runId }
        val saved = reports.singleOrNull { it.taskId == link.taskId && it.runId == link.runId && it.conversationId == task.conversationId }
        val label = original?.goal ?: saved?.goal
        Text("· " + (label?.let(::maskText) ?: stringResource(R.string.personal_task_changed)),
            style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
    return CoordinationState(delivered, rows, alerts.firstOrNull { it.unread }, rows.firstOrNull(::waitingReview),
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
    val counts = stringResource(R.string.coord_counts, rows.count { it.status == AgentTaskStatus.COMPLETED },
        rows.count { it.isActive }, rows.count(::problem))
    AlertDialog(
        onDismissRequest = vm::dismissSummary,
        title = { Text(stringResource(R.string.coord_summary)) },
        text = {
            Column {
                Text(if (rows.isEmpty()) stringResource(R.string.coord_empty) else counts)
                if (rows.any { vm.runtime.coordinates(it) && (it.isActive || it.status == AgentTaskStatus.COMPLETED) }) {
                    TextButton(onClick = { vm.planAfter() }, modifier = Modifier.testTag("goal-create")) {
                        Text(stringResource(R.string.goal_create_after))
                    }
                }
                LazyColumn(Modifier.heightIn(max = 400.dp).testTag("coord-results")) {
                    items(rows, key = { it.runId }) { task ->
                        val report = delivered[task.id to task.runId]
                        Column(Modifier.fillMaxWidth().padding(vertical = 8.dp).testTag("coord-row-${task.runId}")) {
                            Text(maskText(task.goal), maxLines = 2, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.titleSmall)
                            Text(stringResource(statusLabel(task.status)), color = if (problem(task))
                                MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                            if (task.isDependentGoal) GoalProgress(vm, task, tasks, reports)
                            if (problem(task)) {
                                Text(stringResource(if (task.isDependentGoal && task.attempts.lastOrNull()?.startedAt == null) R.string.goal_after_blocked else R.string.coord_check))
                            } else if (task.status == AgentTaskStatus.COMPLETED && report != null) {
                                val text = if (task.nextSuggestion() != null) report.summary.substringBeforeLast("\n\n").substringBeforeLast("\n\n")
                                    else report.summary
                                Text(maskText(text), maxLines = 5, overflow = TextOverflow.Ellipsis)
                            }
                            if (task.isDependentGoal && task.status == AgentTaskStatus.FAILED && vm.runtime.coordinates(task)) {
                                Text(stringResource(R.string.stage_issue), style = MaterialTheme.typography.bodySmall)
                                TextButton(onClick = { vm.suggestPlan(task) }, Modifier.testTag("stage-repair-${task.id}")) {
                                    Text(stringResource(R.string.stage_repair))
                                }
                            }
                            if (task.nextSuggestion() != null && vm.runtime.coordinates(task)) {
                                Text(stringResource(R.string.stage_next), style = MaterialTheme.typography.labelLarge)
                                Text(maskText(requireNotNull(task.nextSuggestion())), Modifier.testTag("stage-next"),
                                    style = MaterialTheme.typography.bodyMedium)
                                TextButton(onClick = { vm.suggestPlan(task) }, Modifier.testTag("stage-adopt-${task.id}")) {
                                    Text(stringResource(R.string.stage_adopt))
                                }
                                if (vm.runtime.canUseGoalNote()) {
                                    TextButton(onClick = { vm.proposeGoalMemory(task) }, Modifier.testTag("goal-remember")) {
                                        Text(stringResource(R.string.goal_memory_add))
                                    }
                                }
                            }
                            Row {
                                TextButton(onClick = {
                                    vm.dismissSummary()
                                    vm.openRun(owner, task.id, task.runId, allowLive = true)
                                }) { Text(stringResource(R.string.route_open_task)) }
                                if (vm.runtime.coordinates(task) && (task.isActive || task.status == AgentTaskStatus.COMPLETED)) {
                                    TextButton(onClick = { vm.editGoal(task) }, Modifier.testTag("coord-edit-${task.id}")) {
                                        Text(stringResource(R.string.coord_change))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = vm::dismissSummary, modifier = Modifier.testTag("coord-close")) {
            Text(stringResource(R.string.close))
        } },
    )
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
