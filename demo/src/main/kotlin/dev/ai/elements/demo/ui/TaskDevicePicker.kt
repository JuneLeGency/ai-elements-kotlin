package dev.ai.elements.demo.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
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
