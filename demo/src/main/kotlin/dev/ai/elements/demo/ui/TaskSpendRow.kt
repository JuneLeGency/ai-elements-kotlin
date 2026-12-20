package dev.ai.elements.demo.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ai.elements.demo.ChatViewModel
import dev.ai.elements.demo.R
import dev.ai.elements.demo.data.CapabilitySettings
import dev.ai.elements.demo.data.TaskSpendSettings
import dev.ai.elements.demo.data.canRouteModels
import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.harness.runtime.TaskSpendEntry
import dev.ai.elements.harness.runtime.ToolSpendEntry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun TaskSpendRow(viewModel: ChatViewModel, settings: CapabilitySettings) {
    val profiles by viewModel.providers.profiles.collectAsStateWithLifecycle()
    val selected by viewModel.providers.selectedId.collectAsStateWithLifecycle()
    val profile = profiles.firstOrNull { it.id == selected } ?: return
    val runtime = viewModel.runtime
    val owner = runtime.routeOwner(profile)
    val backup = runtime.taskBackup(profile, settings)
    val saved = settings.spending[profile.id]
    val supported = profile.canRouteModels(settings.koogRuntime) && runtime.selectedEffort(profile) == null
    var editing by remember(profile, owner, backup) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    ListItem(
        leadingContent = { Icon(DemoIcons.Tune, null) },
        supportingContent = {
            Text(when {
                !supported -> stringResource(R.string.spend_unsupported)
                saved == null -> stringResource(R.string.off)
                saved.owner != owner || saved.backup != backup -> stringResource(R.string.spend_review)
                else -> stringResource(R.string.spend_caps, saved.task, saved.account)
            })
        },
        modifier = Modifier.padding(horizontal = 12.dp).clickable { editing = true }.testTag("task-spend"),
    ) { Text(stringResource(R.string.spend_title)) }
    if (!editing) return
    val initial = remember { saved }
    var draft by remember {
        val previous = saved?.takeIf { it.owner == owner }
        mutableStateOf(when {
            previous == null -> TaskSpendSettings(owner, "", "", "", "", "", backup)
            previous.backup != backup -> previous.copy(backup = backup, backupInput = "", backupOutput = "")
            else -> previous
        })
    }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val valid = remember(draft) {
        runCatching { draft.limits(); draft.rates(profile.model); draft.toolLimits(); draft.toolPrices() }.isSuccess
    }
    fun save(value: TaskSpendSettings?) {
        busy = true
        scope.launch {
            val ok = withContext(NonCancellable) {
                viewModel.providers.selected == profile && runtime.routeOwner(profile) == owner &&
                    runtime.taskBackup(profile, viewModel.agents.settings.value) == backup &&
                    viewModel.agents.saveSpending(profile.id, initial, value)
            }
            busy = false
            if (ok) editing = false else failed = true
        }
    }
    AlertDialog(
        onDismissRequest = { if (!busy) editing = false },
        title = { Text(stringResource(R.string.spend_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (supported) {
                    Text(stringResource(R.string.spend_hint), style = MaterialTheme.typography.bodyMedium)
                    val entries = spendSnapshot(owner) { runtime.accountSpend(profile) }
                    SpendSummary(entries, "account")
                    val toolEntries = toolSpendSnapshot(owner) { runtime.accountToolSpend(profile) }
                    ToolSpendSummary(toolEntries, "account")
                    Text(profile.model, style = MaterialTheme.typography.titleSmall)
                    Amount("input", R.string.spend_input, draft.input) { draft = draft.copy(input = it) }
                    Amount("output", R.string.spend_output, draft.output) { draft = draft.copy(output = it) }
                    if (backup.isNotEmpty()) {
                        Text(backup, style = MaterialTheme.typography.titleSmall)
                        Amount("backup-input", R.string.spend_input, draft.backupInput) { draft = draft.copy(backupInput = it) }
                        Amount("backup-output", R.string.spend_output, draft.backupOutput) { draft = draft.copy(backupOutput = it) }
                    }
                    Text(stringResource(R.string.spend_order), style = MaterialTheme.typography.bodyMedium)
                    Amount("request", R.string.spend_request, draft.request) { draft = draft.copy(request = it) }
                    Amount("task", R.string.spend_task, draft.task) { draft = draft.copy(task = it) }
                    Amount("account", R.string.spend_account, draft.account) { draft = draft.copy(account = it) }
                    Text(stringResource(R.string.spend_tool_heading), style = MaterialTheme.typography.titleSmall)
                    Amount("tool-per-call", R.string.spend_tool_per_call, draft.toolPerCall) { draft = draft.copy(toolPerCall = it) }
                    Amount("tool-task", R.string.spend_tool_task, draft.toolTask) { draft = draft.copy(toolTask = it) }
                    Amount("tool-account", R.string.spend_tool_account, draft.toolAccount) { draft = draft.copy(toolAccount = it) }
                } else Text(stringResource(R.string.spend_unsupported))
                if (initial != null) {
                    TextButton(onClick = { save(null) }, enabled = !busy, modifier = Modifier.testTag("spend-clear")) {
                        Text(stringResource(R.string.spend_clear))
                    }
                }
                if (failed) Text(stringResource(R.string.research_save_failed), color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton(onClick = { save(draft) }, enabled = supported && valid && !busy, modifier = Modifier.testTag("spend-save")) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = { TextButton(onClick = { editing = false }, enabled = !busy) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun Amount(tag: String, label: Int, value: String, change: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = { if (it.length <= 25) change(it.replace(',', '.')) },
        label = { Text(stringResource(label)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = Modifier.fillMaxWidth().testTag("spend-$tag"),
    )
}

@Composable
internal fun taskSpend(viewModel: ChatViewModel, task: AgentTask): List<TaskSpendEntry>? {
    if ("/spend:" !in task.agent) return emptyList()
    return spendSnapshot(task.id to task.attempts) { viewModel.runtime.spendEntries(task) }
}

@Composable
private fun spendSnapshot(key: Any, read: suspend () -> List<TaskSpendEntry>): List<TaskSpendEntry>? {
    val entries by androidx.compose.runtime.key(key) {
        produceState<List<TaskSpendEntry>?>(emptyList()) {
            value = try {
                read()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }
    }
    return entries
}

@Composable
internal fun taskToolSpend(viewModel: ChatViewModel, task: AgentTask): List<ToolSpendEntry>? {
    if ("/spend:" !in task.agent) return emptyList()
    return toolSpendSnapshot(task.id to task.attempts) { viewModel.runtime.toolSpendEntries(task) }
}

@Composable
private fun toolSpendSnapshot(key: Any, read: suspend () -> List<ToolSpendEntry>): List<ToolSpendEntry>? {
    val entries by androidx.compose.runtime.key(key) {
        produceState<List<ToolSpendEntry>?>(emptyList()) {
            value = try {
                read()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }
    }
    return entries
}

@Composable
internal fun ToolSpendSummary(entries: List<ToolSpendEntry>?, tag: String) {
    if (entries == null) {
        Text(stringResource(R.string.spend_unavailable), color = MaterialTheme.colorScheme.error)
        return
    }
    if (entries.isEmpty()) return
    val committed = entries.mapNotNull { it.billedUsd ?: it.estimatedUsd }
    val held = entries.sumOf { it.reservedUsd }
    if (committed.isNotEmpty()) {
        val amount = committed.sumOf { it }.stripTrailingZeros().toPlainString()
        Text(stringResource(R.string.spend_tool_total, amount), modifier = Modifier.testTag("tool-spend-summary-$tag"))
    }
    if (held.signum() > 0) {
        Text(stringResource(R.string.spend_tool_held, held.stripTrailingZeros().toPlainString()), color = MaterialTheme.colorScheme.tertiary)
    }
}

@Composable
internal fun SpendSummary(entries: List<TaskSpendEntry>?, tag: String) {
    if (entries == null) {
        Text(stringResource(R.string.spend_unavailable), color = MaterialTheme.colorScheme.error)
        return
    }
    val confirmed = entries.mapNotNull { it.estimatedUsd }
    val held = entries.sumOf { it.reservedUsd }
    if (confirmed.isNotEmpty()) {
        val amount = confirmed.sumOf { it }.stripTrailingZeros().toPlainString()
        Text(stringResource(R.string.spend_estimate, amount), modifier = Modifier.testTag("spend-summary-$tag"))
    }
    if (held.signum() > 0) {
        Text(stringResource(R.string.spend_held, held.stripTrailingZeros().toPlainString()), color = MaterialTheme.colorScheme.tertiary)
    }
    if (tag != "account") {
        for ((model, rows) in entries.groupBy { it.model }) {
            val usage = rows.filter { it.estimatedUsd != null }
            if (usage.isNotEmpty()) Text(stringResource(R.string.spend_usage, model,
                usage.sumOf { it.inputTokens ?: 0L }, usage.sumOf { it.outputTokens ?: 0L }),
                style = MaterialTheme.typography.bodySmall)
        }
    }
}
