package dev.ai.elements.demo.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
internal fun TaskCommandDialog(viewModel: ChatViewModel) {
    val command by viewModel.command.collectAsStateWithLifecycle()
    val request = command ?: return
    val current by viewModel.taskSummaries.collectAsStateWithLifecycle()
    val target = request.target
    fun valid(task: AgentTask) = current.any { it.id == task.id && it.runId == task.runId && it.conversationId == request.conversationId }
    val stopping = request.action == TaskAction.STOP
    val title = when {
        target == null -> R.string.route_choose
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
                    Text(target.goal)
                    Text(taskIdentity(target), style = MaterialTheme.typography.labelMedium)
                    if (!stopping) Text(request.text, style = MaterialTheme.typography.bodyMedium)
                    if (!valid(target)) Text(stringResource(R.string.personal_task_changed), color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            if (target != null) {
                TextButton(
                    onClick = { viewModel.confirmCommand(request) },
                    enabled = valid(target),
                    modifier = Modifier.testTag("task-command-confirm"),
                ) {
                    Text(stringResource(when {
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
