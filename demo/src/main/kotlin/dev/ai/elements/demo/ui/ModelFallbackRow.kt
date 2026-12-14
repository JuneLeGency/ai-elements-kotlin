package dev.ai.elements.demo.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ai.elements.demo.ChatViewModel
import dev.ai.elements.demo.R
import dev.ai.elements.demo.data.CapabilitySettings
import dev.ai.elements.demo.data.ModelFallback
import dev.ai.elements.demo.data.acceptsAlternative
import dev.ai.elements.demo.data.canRouteModels
import dev.ai.elements.harness.ModelAttemptOutcome
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

@Composable
internal fun ModelFallbackRow(viewModel: ChatViewModel, settings: CapabilitySettings) {
    val profiles by viewModel.providers.profiles.collectAsStateWithLifecycle()
    val selected by viewModel.providers.selectedId.collectAsStateWithLifecycle()
    val profile = profiles.firstOrNull { it.id == selected } ?: return
    val attempt by viewModel.runtime.lastModelAttempt.collectAsStateWithLifecycle()
    val owner = viewModel.runtime.routeOwner(profile)
    val supported = profile.canRouteModels(settings.koogRuntime) && viewModel.runtime.selectedEffort(profile) == null
    val saved = settings.fallback
    val matching = saved.owner == owner && saved.model.isNotEmpty()
    var editing by remember(profile, owner) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    ListItem(
        leadingContent = { Icon(DemoIcons.Hub, null) },
        supportingContent = {
            Text(when {
                !supported -> stringResource(R.string.fallback_unsupported)
                !matching -> stringResource(R.string.off)
                else -> "${profile.model} → ${saved.model}"
            })
        },
        modifier = Modifier.padding(horizontal = 12.dp).clickable { editing = true }.testTag("model-fallback"),
    ) { Text(stringResource(R.string.fallback_title)) }
    if (!editing) return
    val initial = remember { saved }
    var name by remember { mutableStateOf(if (matching) initial.model else "") }
    var tasks by remember { mutableStateOf(matching && initial.tasks) }
    var accepted by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    fun save(next: ModelFallback) {
        busy = true
        scope.launch {
            val ok = withContext(NonCancellable) {
                viewModel.providers.selected == profile && viewModel.runtime.routeOwner(profile) == owner &&
                    viewModel.agents.saveFallback(initial, next)
            }
            busy = false
            if (ok) editing = false else failed = true
        }
    }
    AlertDialog(
        onDismissRequest = { if (!busy) editing = false },
        title = { Text(stringResource(R.string.fallback_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (supported) {
                    Text("${profile.baseUrl.toHttpUrlOrNull()?.host.orEmpty()} · ${profile.model}", style = MaterialTheme.typography.titleSmall)
                    Text(stringResource(R.string.fallback_hint), style = MaterialTheme.typography.bodyMedium)
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it; accepted = false; tasks = false },
                        label = { Text(stringResource(R.string.fallback_name)) },
                        singleLine = true, enabled = !busy,
                        modifier = Modifier.fillMaxWidth().testTag("fallback-model"),
                    )
                    FallbackCheck(R.string.fallback_tasks, "fallback-tasks", tasks, !busy) { tasks = it; accepted = false }
                    FallbackCheck(R.string.fallback_consent, "fallback-consent", accepted, !busy) { accepted = it }
                    if (matching) attempt?.takeIf { it.first == initial.revision }?.second?.let { last ->
                        val model = if (last.candidateIndex == 0) profile.model else initial.model
                        val label = if (last.outcome == ModelAttemptOutcome.COMPLETED) R.string.fallback_completed else R.string.fallback_stopped
                        Text(stringResource(label, model), style = MaterialTheme.typography.bodySmall)
                    }
                } else {
                    Text(stringResource(R.string.fallback_unsupported))
                }
                if (initial.model.isNotEmpty()) {
                    TextButton(onClick = { save(ModelFallback()) }, enabled = !busy, modifier = Modifier.testTag("fallback-clear")) {
                        Text(stringResource(R.string.fallback_clear))
                    }
                }
                if (failed) Text(stringResource(R.string.research_save_failed), color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy && supported && accepted && profile.acceptsAlternative(name.trim()),
                onClick = { save(ModelFallback(owner, name.trim(), tasks)) },
                modifier = Modifier.testTag("fallback-save"),
            ) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = { editing = false }, enabled = !busy) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun FallbackCheck(label: Int, tag: String, checked: Boolean, enabled: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().testTag(tag).toggleable(value = checked, enabled = enabled, role = Role.Checkbox, onValueChange = change).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = checked, onCheckedChange = null, enabled = enabled)
        Text(stringResource(label), Modifier.padding(start = 8.dp), style = MaterialTheme.typography.bodyMedium)
    }
}
