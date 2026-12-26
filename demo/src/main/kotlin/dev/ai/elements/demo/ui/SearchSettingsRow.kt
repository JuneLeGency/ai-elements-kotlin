package dev.ai.elements.demo.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ai.elements.demo.ChatViewModel
import dev.ai.elements.demo.R
import dev.ai.elements.demo.data.SearchService
import dev.ai.elements.demo.data.supportsNativeSearch
import dev.ai.elements.harness.search.SearchMode
import dev.ai.elements.demo.data.SearchSettings
import dev.ai.elements.demo.data.searchEngines
import dev.ai.elements.harness.search.SearchError
import dev.ai.elements.harness.search.SearchFailure
import dev.ai.elements.harness.search.SearchRequest
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun SearchSettingsRow(viewModel: ChatViewModel, settings: SearchSettings) {
    var editing by remember { mutableStateOf(false) }
    ListItem(
        supportingContent = { Text(if (settings.enabled) settings.label else stringResource(R.string.off)) },
        leadingContent = { Icon(DemoIcons.Language, null) },
        modifier = Modifier.padding(horizontal = 12.dp).clickable { editing = true }.testTag("cap-search"),
    ) { Text(stringResource(R.string.web_search)) }
    if (editing) SearchDialog(viewModel, settings) { editing = false }
}

@Composable
private fun SearchDialog(viewModel: ChatViewModel, settings: SearchSettings, close: () -> Unit) {
    val initial = remember { settings }
    val scope = rememberCoroutineScope()
    val secrets = viewModel.providers.secrets
    var draft by remember { mutableStateOf(initial) }
    val service = draft.service
    var enabled by remember { mutableStateOf(initial.enabled) }
    var confirm by remember { mutableStateOf(initial.confirm) }
    // Never put a key in saved instance state or carry it across a provider switch.
    val input = remember(service, draft.mode) { TextFieldState() }
    val key = input.text.toString()
    var remove by remember(service, draft.mode) { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val nativeOnly = draft.mode == SearchMode.NATIVE
    val agentSettings by viewModel.agents.settings.collectAsStateWithLifecycle()
    val profiles by viewModel.providers.profiles.collectAsStateWithLifecycle()
    val selectedId by viewModel.providers.selectedId.collectAsStateWithLifecycle()
    val supported = profiles.firstOrNull { it.id == selectedId }?.supportsNativeSearch(agentSettings.koogRuntime) == true
    val id = initial.keyIds[service.name]?.takeIf { service.needsKey && !nativeOnly }
    val backup = draft.backup
    val backupId = backup?.takeIf { it.needsKey }?.let { initial.keyIds[it.name] }
    val backupInput = remember(service, backup, draft.mode) { TextFieldState() }
    val backupKey = backupInput.text.toString()
    var removeBackup by remember(service, backup) { mutableStateOf(false) }
    var consent by remember(service, backup, key, backupKey, remove, removeBackup, draft.engine, draft.wikiLanguage, draft.searxUrl, draft.searxEngines) {
        mutableStateOf(backup != null && initial == draft && key.isBlank() && backupKey.isBlank() && !remove && !removeBackup)
    }
    // Changing either credential cannot carry a prior background grant to the new destination.
    var tasks by remember(key, backupKey, remove, removeBackup) {
        mutableStateOf(initial.tasks && draft == initial && key.isEmpty() && backupKey.isEmpty() && !remove && !removeBackup)
    }
    var status by remember(draft, key, remove, backupKey, removeBackup) { mutableStateOf<Int?>(null) }
    val primaryReady = !remove && (draft.primaryConfigured || (service.needsKey && key.isNotBlank()))
    val backupReady = backup == null || (!removeBackup && (!backup.needsKey || backupId != null || backupKey.isNotBlank()))
    val ready = if (nativeOnly) !confirm && supported else primaryReady && backupReady &&
        (backup == null || (consent && confirm && backup in draft.backupChoices))

    fun change(next: SearchSettings) {
        if (draft != next) {
            draft = next
            tasks = false
            confirm = true
        }
    }

    fun submit(test: Boolean, alternate: Boolean = false) {
        busy = true
        status = null
        scope.launch {
            try {
                if (test) {
                    val typed = if (alternate) backupKey else key
                    val stored = if (alternate) backupId else id
                    val target = if (alternate) draft.copy(service = requireNotNull(backup)) else draft
                    val credential = if (typed.isNotBlank() || stored == null) typed.trim()
                        else withContext(Dispatchers.IO) { secrets.get("search:$stored") }
                    val hits = target.provider(credential).search(SearchRequest("Agent", 1))
                    status = if (hits.isEmpty()) R.string.search_empty else R.string.search_connected
                } else {
                    // Stage a new credential under an independent ID. Only retire the old
                    // key after the matching policy is durable. Never overwrite a newer grant.
                    val saved = withContext(NonCancellable + Dispatchers.IO) {
                        val ids = initial.keyIds.toMutableMap()
                        var committed = false
                        try {
                            fun stage(destination: SearchService, value: String, delete: Boolean) {
                                if (delete) ids.remove(destination.name)
                                else if (destination.needsKey && value.isNotBlank()) {
                                    val newId = UUID.randomUUID().toString()
                                    ids[destination.name] = newId
                                    secrets.put("search:$newId", value.trim())
                                    check(secrets.get("search:$newId") == value.trim())
                                }
                            }
                            if (!nativeOnly) stage(service, key, remove)
                            if (backup != null) stage(backup, backupKey, removeBackup)
                            val next = draft.copy(enabled = enabled && ready, tasks = enabled && ready && tasks,
                                confirm = confirm, keyIds = ids, backup = backup?.takeIf { ready && consent })
                            committed = viewModel.agents.saveSearch(initial, next)
                            committed
                        } finally {
                            val obsolete = if (committed) initial.keyIds.values - ids.values.toSet()
                                else ids.values - initial.keyIds.values.toSet()
                            obsolete.forEach { secrets.put("search:$it", "") }
                        }
                    }
                    if (saved) close() else status = R.string.research_save_failed
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: SearchFailure) {
                status = when (e.kind) {
                    SearchError.AUTHENTICATION, SearchError.PERMISSION_DENIED -> R.string.search_denied
                    SearchError.QUOTA_EXHAUSTED -> R.string.search_quota
                    SearchError.RATE_LIMITED -> R.string.search_limited
                    SearchError.NETWORK, SearchError.TIMEOUT, SearchError.UPSTREAM -> R.string.search_unavailable
                    else -> R.string.search_failed
                }
            } catch (_: Exception) {
                status = if (service == SearchService.SEARXNG) R.string.search_instance_failed else R.string.search_failed
            } finally {
                busy = false
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!busy) close() },
        title = { Text(stringResource(R.string.web_search)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                SearchCheck(R.string.search_enable, "search-enabled", enabled, !busy) { enabled = it }
                SearchChoice("search-mode", draft.mode, linkedMapOf(
                    SearchMode.EXTERNAL to stringResource(R.string.search_external),
                    SearchMode.NATIVE to stringResource(R.string.search_native),
                    SearchMode.AUTO to stringResource(R.string.search_auto),
                ), !busy) { change(draft.copy(mode = it, backup = null)) }
                if (draft.mode != SearchMode.EXTERNAL) {
                    val description = when {
                        nativeOnly && !supported -> R.string.search_unsupported
                        nativeOnly && confirm -> R.string.search_needs_consent
                        nativeOnly -> R.string.search_native_info
                        supported && !confirm -> R.string.search_auto_native
                        else -> R.string.search_auto_external
                    }
                    Text(stringResource(description), style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.testTag("search-route"))
                }
                if (!nativeOnly) {
                    SearchChoice("search-service", service, SearchService.entries.associateWith { it.label }, !busy) {
                        // Discard any unsaved instance address when changing destinations.
                        change(initial.copy(service = it, mode = draft.mode, backup = null, maxUses = draft.maxUses, maxResults = draft.maxResults))
                    }
                    when (service) {
                        SearchService.SEARCH_API -> SearchChoice("search-engine", draft.engine, searchEngines, !busy) {
                            change(draft.copy(engine = it))
                        }
                        SearchService.WIKIPEDIA -> SearchChoice("search-language", draft.wikiLanguage,
                            mapOf("en" to "English", "zh" to "中文", "ja" to "日本語", "fr" to "Français",
                                "de" to "Deutsch", "es" to "Español", "ko" to "한국어"), !busy) {
                            change(draft.copy(wikiLanguage = it))
                        }
                        SearchService.SEARXNG -> {
                            OutlinedTextField(draft.searxUrl, { change(draft.copy(searxUrl = it.trim())) },
                                label = { Text(stringResource(R.string.search_instance)) }, singleLine = true, enabled = !busy,
                                isError = draft.searxUrl.isNotEmpty() && !ready,
                                modifier = Modifier.fillMaxWidth().testTag("search-instance"))
                            OutlinedTextField(draft.searxEngines, { change(draft.copy(searxEngines = it)) },
                                label = { Text(stringResource(R.string.search_engines)) }, singleLine = true, enabled = !busy,
                                placeholder = { Text("duckduckgo,bing") }, modifier = Modifier.fillMaxWidth().testTag("search-engines"))
                        }
                        else -> Unit
                    }
                    if (service.needsKey) {
                        OutlinedSecureTextField(
                            state = input, enabled = !busy && !remove,
                            label = { Text(stringResource(if (id == null) R.string.api_key else R.string.search_replace)) },
                            modifier = Modifier.fillMaxWidth().testTag("search-key"),
                        )
                        if (id != null) SearchCheck(R.string.search_remove, "search-remove", remove, !busy) { remove = it }
                    }
                    val notice = when (service) {
                        SearchService.SAMPLE -> R.string.search_sample
                        SearchService.DUCKDUCKGO -> R.string.search_duck
                        SearchService.WIKIPEDIA -> R.string.search_wiki
                        SearchService.SEARXNG -> R.string.search_searx
                        SearchService.KEENABLE_PUBLIC -> R.string.search_public
                        SearchService.SEARCH_API -> R.string.search_gateway
                        else -> R.string.search_notice
                    }
                    Text(stringResource(notice), style = MaterialTheme.typography.bodySmall)
                    TextButton(enabled = primaryReady && !busy, onClick = { submit(true) }, modifier = Modifier.testTag("search-test")) {
                        Text(stringResource(R.string.test_connection))
                    }
                    if (draft.backupChoices.isNotEmpty()) {
                        val options = linkedMapOf<SearchService?, String>(null to stringResource(R.string.off))
                        draft.backupChoices.forEach { options[it] = it.label }
                        SearchChoice("search-backup", backup, options.mapValues {
                            stringResource(R.string.search_backup, it.value)
                        }, !busy) { change(draft.copy(backup = it)) }
                        if (backup != null) {
                            if (backup.needsKey) {
                                OutlinedSecureTextField(
                                    state = backupInput, enabled = !busy && !removeBackup,
                                    label = { Text(stringResource(R.string.search_backup_key, backup.label,
                                        stringResource(if (backupId == null) R.string.api_key else R.string.search_replace))) },
                                    modifier = Modifier.fillMaxWidth().testTag("search-backup-key"),
                                )
                                if (backupId != null) SearchCheck(R.string.search_remove, "search-backup-remove",
                                    removeBackup, !busy) { removeBackup = it }
                            }
                            TextButton(enabled = backupReady && !busy, onClick = { submit(true, true) },
                                modifier = Modifier.testTag("search-backup-test")) {
                                Text(stringResource(R.string.search_test_backup))
                            }
                            Text(stringResource(R.string.search_backup_notice, draft.label, draft.maxUses * 2),
                                style = MaterialTheme.typography.bodySmall)
                            SearchCheck(R.string.search_backup_consent, "search-backup-consent", consent,
                                !busy && !remove && !removeBackup) {
                                consent = it
                                if (!it) tasks = false
                            }
                        }
                    }
                    status?.let { Text(stringResource(it), modifier = Modifier.testTag("search-status")) }
                }
                SearchChoice("search-uses", draft.maxUses, listOf(1, 2, 3, 5).associateWith {
                    stringResource(R.string.search_uses, it)
                }, !busy) { draft = draft.copy(maxUses = it) }
                if (!nativeOnly) SearchChoice("search-results", draft.maxResults, listOf(1, 3, 5, 10).associateWith {
                    stringResource(R.string.search_results, it)
                }, !busy) { draft = draft.copy(maxResults = it) }
                SearchCheck(R.string.search_confirm, "search-confirm", confirm, !busy && enabled && backup == null) { confirm = it }
                SearchCheck(R.string.search_tasks, "search-tasks", tasks, !busy && enabled && (backup == null || consent)) { tasks = it }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && (!enabled || ready || remove || removeBackup) && (nativeOnly || service != SearchService.SEARXNG || primaryReady), onClick = { submit(false) },
                modifier = Modifier.testTag("search-save")) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = close) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
internal fun SearchCheck(label: Int, tag: String, checked: Boolean, enabled: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(enabled = enabled) { change(!checked) }.testTag(tag),
        verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked, onCheckedChange = null, enabled = enabled, modifier = Modifier.padding(12.dp))
        Text(stringResource(label))
    }
}

@Composable
private fun <T> SearchChoice(tag: String, selected: T, choices: Map<T, String>, enabled: Boolean, change: (T) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(
            onClick = { expanded = true }, enabled = enabled, modifier = Modifier.fillMaxWidth().testTag(tag),
        ) { Text(choices.getValue(selected) + " ▾") }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            choices.forEach { (id, name) ->
                DropdownMenuItem(text = { Text(name) }, modifier = Modifier.testTag("$tag-$id"), onClick = {
                    expanded = false
                    if (id != selected) change(id)
                })
            }
        }
    }
}
