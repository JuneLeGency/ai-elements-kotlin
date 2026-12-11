package dev.ai.elements.ui.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.ai.elements.core.chat.AgentTaskView
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.InputResponse
import dev.ai.elements.core.chat.ToolDecision
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Role as MessageRole
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.model.ToolState
import dev.ai.elements.ui.R
import dev.ai.elements.ui.icons.AiIcons
import dev.ai.elements.ui.theme.AiSize
import dev.ai.elements.ui.theme.AiSpacing

/** Compact entry point to [AgentTaskList]. Pass the tasks for the desired conversation or the whole app. */
@Composable
fun AgentTaskBar(tasks: List<AgentTaskView>, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val active = tasks.count(TaskFilter.ACTIVE::includes)
    val inbox = tasks.count(TaskFilter.INBOX::includes)
    Surface(
        onClick = onOpen,
        modifier = modifier.fillMaxWidth().semantics { role = Role.Button }.testTag("agent-task-bar"),
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = MaterialTheme.shapes.medium,
    ) {
        Row(
            Modifier.heightIn(min = AiSize.touchTarget).padding(horizontal = AiSpacing.m, vertical = AiSpacing.xs),
            horizontalArrangement = Arrangement.spacedBy(AiSpacing.s),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(AiIcons.Checklist, null, Modifier.size(20.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    if (active == 0) stringResource(R.string.ai_tasks) else stringResource(R.string.ai_tasks_active_count, active),
                    style = MaterialTheme.typography.labelLarge,
                )
                if (inbox > 0) {
                    Text(
                        stringResource(R.string.ai_tasks_inbox_count, inbox),
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
            Icon(AiIcons.ChevronRight, null, Modifier.size(18.dp))
        }
    }
}

/** Opens a particular task. Its goal and status remain visible when an answer is long. */
@Composable
fun AgentTaskCard(task: AgentTaskView, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    TaskSummary(task, onOpen, modifier, report = false)
}

/**
 * A short result in the parent conversation. Active runs render nothing. The host can acknowledge
 * the result once the user opens it, using the same task and run IDs as the inbox.
 */
@Composable
fun AgentReport(task: AgentTaskView, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    if (!task.isActive) TaskSummary(task, onOpen, modifier, report = true)
}

@Composable
private fun TaskSummary(task: AgentTaskView, onOpen: () -> Unit, modifier: Modifier, report: Boolean) {
    Surface(
        onClick = onOpen,
        modifier = modifier.fillMaxWidth().semantics { role = Role.Button }.testTag("agent-task-${task.id}"),
        shape = MaterialTheme.shapes.medium,
        color = if (report) MaterialTheme.colorScheme.surfaceContainer else MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(Modifier.padding(AiSpacing.m), verticalArrangement = Arrangement.spacedBy(AiSpacing.xs)) {
            TaskStatusLine(task)
            Text(task.goal, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val preview = when (task.status) {
                AgentTaskStatus.COMPLETED -> task.messages.lastOrNull { it.role == MessageRole.ASSISTANT }?.text
                AgentTaskStatus.WAITING_INPUT -> task.input?.message
                else -> task.error
            }
            if (!preview.isNullOrBlank()) {
                Text(
                    preview, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = if (report) 4 else 2, overflow = TextOverflow.Ellipsis,
                )
            }
            if (report) {
                Text(
                    stringResource(R.string.ai_task_details),
                    style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

internal enum class TaskFilter(val label: Int, val empty: Int) {
    ALL(R.string.ai_tasks_all, R.string.ai_tasks_empty),
    ACTIVE(R.string.ai_tasks_active, R.string.ai_tasks_none_active),
    INBOX(R.string.ai_tasks_inbox, R.string.ai_tasks_inbox_empty);

    fun includes(task: AgentTaskView): Boolean = when (this) {
        ALL -> true
        ACTIVE -> task.isActive
        INBOX -> task.unread || task.needsAttention
    }
}

/**
 * A task center in a bounded viewport. The host owns ordering and marks results read.
 * The inbox includes pending questions and approvals even after the task has been opened.
 */
@Composable
fun AgentTaskList(tasks: List<AgentTaskView>, onOpen: (AgentTaskView) -> Unit, modifier: Modifier = Modifier) {
    var filter by rememberSaveable { mutableStateOf(TaskFilter.ALL) }
    Column(modifier.fillMaxSize().testTag("agent-task-list")) {
        FlowRow(Modifier.padding(horizontal = AiSpacing.l), horizontalArrangement = Arrangement.spacedBy(AiSpacing.s)) {
            TaskFilter.entries.forEach { option ->
                FilterChip(
                    selected = filter == option,
                    onClick = { filter = option },
                    label = { Text(stringResource(option.label)) },
                    modifier = Modifier.testTag("agent-filter-${option.name.lowercase()}"),
                )
            }
        }
        key(filter) {
            TaskRows(tasks, filter, onOpen, Modifier.weight(1f))
        }
    }
}

/** Standalone inbox of unresolved requests and unread results. Opening an item is host-owned. */
@Composable
fun AgentInbox(tasks: List<AgentTaskView>, onOpen: (AgentTaskView) -> Unit, modifier: Modifier = Modifier) {
    TaskRows(tasks, TaskFilter.INBOX, onOpen, modifier.testTag("agent-inbox"))
}

@Composable
private fun TaskRows(tasks: List<AgentTaskView>, filter: TaskFilter, onOpen: (AgentTaskView) -> Unit, modifier: Modifier) {
    val visible = tasks.filter(filter::includes)
    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(AiSpacing.l),
        verticalArrangement = Arrangement.spacedBy(AiSpacing.s),
    ) {
        if (visible.isEmpty()) {
            item { Text(stringResource(filter.empty), color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        items(visible, key = { it.id }) { task -> AgentTaskCard(task, onOpen = { onOpen(task) }) }
    }
}

@Composable
private fun TaskStatusLine(task: AgentTaskView) {
    val (label, icon) = when (task.status) {
        AgentTaskStatus.QUEUED -> R.string.ai_task_queued to AiIcons.Schedule
        AgentTaskStatus.RUNNING -> R.string.ai_tool_running to AiIcons.PlayCircle
        AgentTaskStatus.WAITING_APPROVAL -> R.string.ai_task_needs_approval to AiIcons.PanTool
        AgentTaskStatus.WAITING_INPUT -> R.string.ai_task_needs_input to AiIcons.HelpOutline
        AgentTaskStatus.COMPLETED -> R.string.ai_step_done to AiIcons.CheckCircle
        AgentTaskStatus.CANCELLED -> R.string.ai_task_cancelled to AiIcons.Cancel
        AgentTaskStatus.FAILED -> R.string.ai_task_failed to AiIcons.ErrorOutline
        AgentTaskStatus.INTERRUPTED -> R.string.ai_task_interrupted to AiIcons.Pause
    }
    val color = when {
        task.status == AgentTaskStatus.FAILED -> MaterialTheme.colorScheme.error
        task.needsAttention -> MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(AiSpacing.s)) {
        Icon(icon, null, Modifier.size(AiSize.badgeIcon), tint = color)
        Text(stringResource(label), modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = color)
        if (task.unread) {
            Text(stringResource(R.string.ai_task_unread), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
        }
    }
}

/**
 * One task's transcript, pending requests and follow-ups. Bind both callbacks to the displayed
 * task and run IDs. A new run resets the form state even when the backend reuses request IDs.
 * The host decides how to cancel or enqueue another turn.
 */
@Composable
fun AgentTaskDetail(
    task: AgentTaskView,
    onToolDecision: (String, ToolDecision) -> Unit,
    onInputResponse: (String, InputResponse) -> Unit,
    modifier: Modifier = Modifier,
) {
    key(task.id, task.runId) {
        val list = rememberLazyListState()
        val stick = rememberStickToBottomState(list)
        val pending = task.pendingTool()
        Column(modifier.fillMaxSize().testTag("agent-task-detail")) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
            ) {
                Column(Modifier.padding(AiSpacing.m)) { TaskStatusLine(task) }
            }
            LazyColumn(
                state = list,
                modifier = Modifier.weight(1f).fillMaxWidth().nestedScroll(stick.connection),
                contentPadding = PaddingValues(AiSpacing.l),
                verticalArrangement = Arrangement.spacedBy(AiSpacing.m),
            ) {
                if (task.messages.isEmpty()) item { Text(task.goal, style = MaterialTheme.typography.titleSmall) }
                items(task.messages, key = { it.id }) { message ->
                    // The pending action lives at the bottom, above the host's follow-up composer.
                    if (pending != null && message === task.messages.last() && message.parts.any { it === pending }) {
                        val rest = message.parts.filterNot { it === pending }
                        if (rest.isNotEmpty()) MessageItem(message.copy(parts = rest))
                    } else {
                        MessageItem(message)
                    }
                }
                task.error?.let { error -> item { Text(error, color = MaterialTheme.colorScheme.error) } }
                if (task.followUps.isNotEmpty()) {
                    item { Text(stringResource(R.string.ai_queued, task.followUps.size), style = MaterialTheme.typography.labelLarge) }
                    items(task.followUps) { Text(it, style = MaterialTheme.typography.bodyMedium) }
                }
                if (task.needsAttention) {
                    item { AgentAttentionCard(task, onToolDecision, onInputResponse) }
                }
            }
        }
    }
}

/**
 * Renders the one live request for this run. Bind callbacks to the same task and run IDs as the
 * displayed snapshot. Missing or ambiguous tool details allow denial only.
 */
@Composable
fun AgentAttentionCard(
    task: AgentTaskView,
    onToolDecision: (String, ToolDecision) -> Unit,
    onInputResponse: (String, InputResponse) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!task.needsAttention) return
    key(task.id, task.runId, task.approvalId, task.input?.id) {
        val target = modifier.testTag("agent-attention-${task.id}")
        if (task.status == AgentTaskStatus.WAITING_INPUT) {
            task.input?.let { request ->
                InputRequestCard(request, onRespond = { onInputResponse(request.id, it) }, modifier = target)
            }
        } else if (task.approvalId != null) {
            val id = requireNotNull(task.approvalId)
            val tool = task.pendingTool()
            if (tool != null) {
                // One decision cannot grant permission for future calls.
                ToolCall(tool, target, onApproval = { onToolDecision(id, ToolDecision(it)) }, onDecision = null)
            } else {
                Column(target) {
                    Text(stringResource(R.string.ai_task_missing_tool))
                    TextButton(onClick = { onToolDecision(id, ToolDecision(false)) }) {
                        Text(stringResource(R.string.ai_deny))
                    }
                }
            }
        }
    }
}

private fun AgentTaskView.pendingTool(): ToolPart? {
    if (status != AgentTaskStatus.WAITING_APPROVAL || approvalId == null) return null
    val reply = messages.lastOrNull()?.takeIf { it.role == MessageRole.ASSISTANT } ?: return null
    return reply.approvals().singleOrNull { it.id == approvalId }
}

private fun Message.approvals(): Sequence<ToolPart> = sequence {
    for (part in parts) {
        if (part !is ToolPart) continue
        if (part.state == ToolState.APPROVAL_REQUESTED) yield(part)
        part.subagent?.let { yieldAll(it.approvals()) }
    }
}
