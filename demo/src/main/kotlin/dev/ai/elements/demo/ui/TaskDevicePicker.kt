package dev.ai.elements.demo.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import dev.ai.elements.demo.RemoteReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ai.elements.demo.ChatViewModel
import dev.ai.elements.demo.R
import dev.ai.elements.demo.TaskDevice

/** Choose a destination for future assignments. Discovery sends no prompt to any peer. */
@Composable
internal fun TaskDevicePicker(viewModel: ChatViewModel, onDismiss: () -> Unit) {
    val runtime = viewModel.runtime
    val selected by runtime.selectedDevice.collectAsStateWithLifecycle()
    val settings by viewModel.agents.settings.collectAsStateWithLifecycle()
    val peers by produceState<List<TaskDevice>?>(null, settings.remoteAgents) {
        value = null
        value = runtime.taskDevices()
    }
    var attaching by rememberSaveable { mutableStateOf<String?>(null) }
    val target = peers?.find { it.key == attaching && it.target != null }
    if (target != null) {
        AttachTaskDialog(viewModel, target, onBack = { attaching = null }, onDismiss = onDismiss)
        return
    }
    var stale by rememberSaveable { mutableStateOf(false) }
    var skill by rememberSaveable { mutableStateOf("") }
    val visible = peers.orEmpty().filter { skill.isBlank() || it.target?.supports(skill) == true }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.task_target_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.task_target_help), style = MaterialTheme.typography.bodyMedium)
                DestinationRow(
                    stringResource(R.string.task_target_default), viewModel.providers.selected.name,
                    selected == null, "task-target-default",
                ) { runtime.selectDevice(null); onDismiss() }
                OutlinedTextField(
                    skill, { skill = it }, Modifier.fillMaxWidth().testTag("task-skill-filter"),
                    label = { Text(stringResource(R.string.task_target_skill)) }, singleLine = true,
                )
                when {
                    peers == null -> Text(stringResource(R.string.task_target_connecting), Modifier.padding(top = 12.dp))
                    visible.isEmpty() -> Text(stringResource(R.string.task_target_empty), Modifier.padding(top = 12.dp))
                }
                if (stale || selected != null && peers?.none { it.key == selected } == true) {
                    Text(stringResource(R.string.task_target_stale), color = MaterialTheme.colorScheme.error)
                }
                for (peer in visible) {
                    val capabilities = peer.target?.card?.skills()?.joinToString { it.id() }
                        ?: stringResource(R.string.task_target_offline)
                    DestinationRow(peer.label, "${peer.endpoint}\n$capabilities", selected == peer.key, "task-target-${peer.key}", enabled = peer.target != null) {
                        if (runtime.selectDevice(peer.key)) onDismiss() else stale = true
                    }
                    if (peer.target != null) {
                        TextButton(
                            onClick = { attaching = peer.key },
                            modifier = Modifier.testTag("attach-peer-${peer.key}"),
                        ) { Text(stringResource(R.string.remote_attach)) }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
    )
}

@Composable
private fun DestinationRow(label: String, details: String, selected: Boolean, tag: String, enabled: Boolean = true, choose: () -> Unit) {
    ListItem(
        headlineContent = { Text(label) },
        supportingContent = { Text(details) },
        leadingContent = { RadioButton(selected, onClick = null, enabled = enabled) },
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = choose)
            .testTag(tag),
    )
}

@Composable
private fun AttachTaskDialog(
    viewModel: ChatViewModel,
    device: TaskDevice,
    onBack: () -> Unit,
    onDismiss: () -> Unit,
) {
    val parent = rememberSaveable(device.key) { viewModel.conversationId.value }
    var task by rememberSaveable { mutableStateOf("") }
    var context by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = onBack,
        title = { Text(stringResource(R.string.remote_attach)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(device.endpoint, style = MaterialTheme.typography.labelLarge)
                Text(stringResource(R.string.remote_attach_help), modifier = Modifier.padding(vertical = 8.dp))
                OutlinedTextField(
                    task, { task = it; failed = false }, Modifier.fillMaxWidth().testTag("attach-id"),
                    label = { Text(stringResource(R.string.remote_task_id)) }, enabled = !busy, singleLine = true,
                )
                OutlinedTextField(
                    context, { context = it; failed = false }, Modifier.fillMaxWidth().testTag("attach-context"),
                    label = { Text(stringResource(R.string.remote_context_id)) }, enabled = !busy, singleLine = true,
                )
                if (failed) Text(
                    stringResource(R.string.remote_attach_error), color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.testTag("attach-error"),
                )
            }
        },
        dismissButton = { TextButton(onClick = onBack) { Text(stringResource(R.string.back)) } },
        confirmButton = {
            Button(
                enabled = !busy && task.isNotBlank() && context.isNotBlank(),
                modifier = Modifier.testTag("attach-confirm"),
                onClick = {
                    if (!busy) {
                        busy = true
                        scope.launch {
                            try {
                                check(viewModel.conversationId.value == parent)
                                val id = viewModel.runtime.attachRemote(
                                    viewModel.taskRuntime, parent, device, task.trim(), context.trim(),
                                )
                                onDismiss()
                                if (viewModel.conversationId.value == parent) viewModel.openTasks(id)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                failed = true
                            } finally {
                                busy = false
                            }
                        }
                    }
                },
            ) { Text(stringResource(if (busy) R.string.remote_verifying else R.string.remote_open)) }
        },
    )
}

@Composable
internal fun TaskReferenceDialog(reference: RemoteReference, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.remote_reference)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(reference.endpoint, style = MaterialTheme.typography.labelLarge)
                Text(stringResource(R.string.remote_reference_help), modifier = Modifier.padding(vertical = 8.dp))
                Text(stringResource(R.string.remote_task_id), style = MaterialTheme.typography.labelLarge)
                SelectionContainer { Text(reference.taskId, Modifier.testTag("reference-id")) }
                Text(stringResource(R.string.remote_context_id), Modifier.padding(top = 12.dp), style = MaterialTheme.typography.labelLarge)
                SelectionContainer { Text(reference.contextId, Modifier.testTag("reference-context")) }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss, modifier = Modifier.testTag("close-reference")) { Text(stringResource(R.string.close)) } },
    )
}
