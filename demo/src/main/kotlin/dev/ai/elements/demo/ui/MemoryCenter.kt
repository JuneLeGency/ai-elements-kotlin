package dev.ai.elements.demo.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.demo.ChatViewModel
import dev.ai.elements.demo.PersonalMemory
import dev.ai.elements.demo.R
import dev.ai.elements.demo.data.CapabilitySettings
import dev.ai.elements.demo.data.NotebookAccess
import dev.ai.elements.harness.memory.Memory
import dev.ai.elements.harness.memory.MemoryAction
import dev.ai.elements.harness.memory.MemoryAuditEntry
import dev.ai.elements.harness.memory.MemoryCandidate
import dev.ai.elements.harness.memory.MemoryConflictException
import dev.ai.elements.harness.memory.MemoryDecision
import dev.ai.elements.harness.memory.MemoryFile
import dev.ai.elements.harness.memory.MemoryLedger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

@Composable
internal fun MemoryCenterRow(vm: ChatViewModel, settings: CapabilitySettings) {
    val profiles by vm.providers.profiles.collectAsStateWithLifecycle()
    val selected by vm.providers.selectedId.collectAsStateWithLifecycle()
    val profile = profiles.firstOrNull { it.id == selected } ?: return
    if (profile.kind.serverSideAgent) return
    val owner = vm.runtime.notebooks.owner(profile)
    var open by remember(owner) { mutableStateOf(false) }
    val label = listOf(profile.name, profile.baseUrl.toHttpUrlOrNull()?.host, profile.model)
        .filterNotNull().filter { it.isNotBlank() }.joinToString(" · ")
    ListItem(
        leadingContent = { Icon(DemoIcons.AutoStories, null) },
        supportingContent = { Text(label) },
        modifier = Modifier.padding(horizontal = 12.dp).clickable { open = true }.testTag("memory-center"),
    ) { Text(stringResource(R.string.notebook_title)) }
    if (open) key(owner) {
        MemoryCenter(vm, settings, profile, owner, label) { open = false }
    }
}

private enum class NoteTab { CURRENT, SUGGESTIONS, LEGACY }

private sealed interface ExtractStatus {
    data object Empty : ExtractStatus
    data class Budget(val queued: Int) : ExtractStatus
    data class Done(val queued: Int, val skipped: Int, val dropped: Int) : ExtractStatus
}

private class Draft(val note: MemoryFile?, val legacy: Boolean, val name: String = note?.name ?: Memory.MAIN)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MemoryCenter(
    vm: ChatViewModel, settings: CapabilitySettings, profile: ProviderProfile,
    owner: String, label: String, close: () -> Unit,
) {
    val notebooks = vm.runtime.notebooks
    val access = settings.notebooks[owner] ?: NotebookAccess()
    val scope = rememberCoroutineScope()
    var tab by remember { mutableStateOf(NoteTab.CURRENT) }
    var query by remember { mutableStateOf("") }
    var draft by remember { mutableStateOf<Draft?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Int?>(null) }
    var names by remember { mutableStateOf(emptyList<String>()) }
    var ledger by remember { mutableStateOf<MemoryLedger?>(null) }
    var extractStatus by remember { mutableStateOf<ExtractStatus?>(null) }
    var refresh by remember { mutableStateOf(0) }
    fun perform(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                check(vm.providers.selected == profile && notebooks.owner(profile) == owner)
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (_: MemoryConflictException) {
                error = R.string.notebook_conflict
            } catch (_: Exception) {
                error = R.string.notebook_failure
            } finally {
                busy = false
            }
        }
    }
    fun change(enabled: Boolean, share: Boolean) = perform {
        check(vm.agents.saveNotebook(settings, owner, enabled, share))
    }
    fun back() {
        if (!busy) {
            if (draft == null) close() else draft = null
            error = null
        }
    }
    LaunchedEffect(tab, refresh) {
        try {
            ledger = notebooks.reviewState(owner)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (tab == NoteTab.SUGGESTIONS) error = R.string.notebook_failure
        }
    }
    LaunchedEffect(tab, query, refresh) {
        if (tab == NoteTab.SUGGESTIONS) return@LaunchedEffect
        names = emptyList()
        if (query.isNotBlank()) delay(180)
        try {
            names = notebooks.list(owner, tab == NoteTab.LEGACY, query)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            error = R.string.notebook_failure
        }
    }
    Dialog(onDismissRequest = ::back) {
        Surface(shape = MaterialTheme.shapes.extraLarge, modifier = Modifier.widthIn(max = 540.dp)) {
            Column(Modifier.fillMaxWidth().heightIn(max = 700.dp).padding(20.dp)) {
                val page = draft
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(when {
                        page == null -> R.string.notebook_title
                        page.legacy -> R.string.notebook_preview
                        else -> R.string.notebook_edit
                    }), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    IconButton(onClick = ::back, enabled = !busy, modifier = Modifier.testTag("notes-back")) {
                        Icon(if (page == null) DemoIcons.Close else DemoIcons.ArrowBack,
                            stringResource(if (page == null) R.string.close else R.string.back))
                    }
                }
                Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                error?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("notes-error")) }
                if (page != null) {
                    NoteEditor(page, busy) { name, text, delete ->
                        perform {
                            val note = page.note
                            when {
                                page.legacy -> notebooks.importReviewed(owner, requireNotNull(note), name)
                                delete -> notebooks.delete(owner, requireNotNull(note))
                                else -> notebooks.save(owner, name, text, note?.version)
                            }
                            tab = NoteTab.CURRENT
                            draft = null
                            query = ""
                            refresh++
                        }
                    }
                } else {
                    LazyColumn(Modifier.weight(1f, fill = false).testTag("notes-list"),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (settings.memory && profile.useTools) {
                            item {
                                NotebookSwitch(R.string.notebook_use, "notes-enabled", access.enabled, !busy) {
                                    change(it, false)
                                }
                                if (access.enabled) {
                                    NotebookSwitch(R.string.notebook_share, "notes-share", access.shareMain, !busy) {
                                        change(true, it)
                                    }
                                }
                            }
                        } else item { Text(stringResource(R.string.notebook_paused)) }
                        item {
                            val pendingCount = ledger?.pending?.size ?: 0
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                FilterChip(tab == NoteTab.CURRENT, { tab = NoteTab.CURRENT; query = ""; error = null },
                                    label = { Text(stringResource(R.string.notebook_current)) },
                                    enabled = !busy, modifier = Modifier.testTag("notes-current"))
                                FilterChip(tab == NoteTab.SUGGESTIONS, { tab = NoteTab.SUGGESTIONS; query = ""; error = null },
                                    label = {
                                        Text(if (pendingCount > 0) stringResource(R.string.notebook_suggestions_count, pendingCount)
                                        else stringResource(R.string.notebook_suggestions))
                                    },
                                    enabled = !busy, modifier = Modifier.testTag("notes-suggestions"))
                                FilterChip(tab == NoteTab.LEGACY, { tab = NoteTab.LEGACY; query = ""; error = null },
                                    label = { Text(stringResource(R.string.notebook_legacy)) },
                                    enabled = !busy, modifier = Modifier.testTag("notes-legacy"))
                            }
                            Text(stringResource(when (tab) {
                                NoteTab.LEGACY -> R.string.notebook_old_hint
                                NoteTab.SUGGESTIONS -> R.string.notebook_suggestions_hint
                                NoteTab.CURRENT -> R.string.notebook_hint
                            }), style = MaterialTheme.typography.bodyMedium)
                        }
                        if (tab == NoteTab.SUGGESTIONS) {
                            val canExtract = vm.runtime.canExtractMemory(profile, settings)
                            if (canExtract) item {
                                Button(
                                    onClick = {
                                        extractStatus = null
                                        perform {
                                            val turns = vm.memoryTurns(profile)
                                            if (turns.isEmpty()) {
                                                extractStatus = ExtractStatus.Empty
                                            } else {
                                                val report = vm.runtime.consolidateMemory(
                                                    profile = profile,
                                                    owner = owner,
                                                    conversationId = vm.conversationId.value,
                                                    turns = turns,
                                                )
                                                extractStatus = if (report.stoppedByBudget) {
                                                    ExtractStatus.Budget(report.queued)
                                                } else {
                                                    ExtractStatus.Done(report.queued, report.skippedTurns, report.droppedUngrounded)
                                                }
                                                refresh++
                                            }
                                        }
                                    },
                                    enabled = !busy,
                                    modifier = Modifier.testTag("notes-extract"),
                                ) {
                                    Text(stringResource(R.string.notebook_extract))
                                }
                            } else if (settings.memory && profile.useTools && access.enabled) item {
                                Text(stringResource(R.string.notebook_extract_needs_budget),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            extractStatus?.let { status ->
                                item {
                                    val text = when (status) {
                                        ExtractStatus.Empty -> stringResource(R.string.notebook_extract_empty)
                                        is ExtractStatus.Budget -> stringResource(R.string.notebook_extract_budget, status.queued)
                                        is ExtractStatus.Done -> stringResource(R.string.notebook_extract_result, status.queued, status.skipped, status.dropped)
                                    }
                                    Text(text, style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.testTag("notes-extract-status"))
                                }
                            }
                            val currentLedger = ledger
                            val pending = currentLedger?.pending.orEmpty()
                            if (pending.isEmpty()) item {
                                Text(stringResource(R.string.notebook_suggestions_empty), style = MaterialTheme.typography.bodySmall)
                            }
                            items(pending, key = { "cand-${it.id}" }) { candidate ->
                                CandidateCard(
                                    candidate = candidate,
                                    busy = busy,
                                    onConfirm = {
                                        perform {
                                            val rev = requireNotNull(currentLedger).revision
                                            notebooks.confirmCandidate(owner, candidate.id, rev)
                                            refresh++
                                        }
                                    },
                                    onReject = {
                                        perform {
                                            val rev = requireNotNull(currentLedger).revision
                                            notebooks.rejectCandidate(owner, candidate.id, rev)
                                            refresh++
                                        }
                                    },
                                )
                            }
                            val recent = currentLedger?.audit.orEmpty().asReversed().take(5)
                            if (recent.isNotEmpty()) {
                                item {
                                    Text(stringResource(R.string.notebook_audit_title),
                                        style = MaterialTheme.typography.labelLarge,
                                        modifier = Modifier.padding(top = 8.dp))
                                }
                                items(recent, key = { "audit-${it.id}-${it.decidedAt}" }) { entry ->
                                    AuditRow(entry)
                                }
                            }
                        } else {
                            item {
                                OutlinedTextField(query, { query = it }, singleLine = true,
                                    label = { Text(stringResource(R.string.notebook_search)) },
                                    leadingIcon = { Icon(DemoIcons.Search, null) }, enabled = !busy,
                                    modifier = Modifier.fillMaxWidth().testTag("notes-search"))
                            }
                            if (tab == NoteTab.CURRENT) item {
                                TextButton(onClick = { draft = Draft(null, false, if (Memory.MAIN in names) "" else Memory.MAIN) }, enabled = !busy, modifier = Modifier.testTag("notes-new")) {
                                    Icon(DemoIcons.Add, null)
                                    Text(stringResource(R.string.notebook_new))
                                }
                            }
                            if (names.isEmpty()) item {
                                Text(stringResource(R.string.notebook_empty), style = MaterialTheme.typography.bodySmall)
                            }
                            items(names, key = { it }) { name ->
                                Surface(
                                    onClick = { perform { draft = Draft(notebooks.read(owner, name, tab == NoteTab.LEGACY), tab == NoteTab.LEGACY) } },
                                    enabled = !busy,
                                    shape = MaterialTheme.shapes.medium,
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    modifier = Modifier.fillMaxWidth().testTag("note-$name"),
                                ) {
                                    Text(name, Modifier.padding(14.dp), style = MaterialTheme.typography.titleSmall)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NotebookSwitch(label: Int, tag: String, checked: Boolean, enabled: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().testTag(tag).toggleable(checked, enabled, Role.Switch, onValueChange = change).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(label), Modifier.weight(1f).padding(end = 12.dp), style = MaterialTheme.typography.bodyMedium)
        Switch(checked, null, enabled = enabled)
    }
}

@Composable
private fun NoteEditor(page: Draft, busy: Boolean, commit: (String, String, Boolean) -> Unit) {
    val note = page.note
    var name by remember { mutableStateOf(page.name) }
    var text by remember { mutableStateOf(note?.content.orEmpty()) }
    var confirm by remember { mutableStateOf(false) }
    val valid = remember(name) { runCatching { Memory.normalize(name) }.isSuccess }
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.notebook_filename)) },
            supportingText = { if (note == null || page.legacy) Text(stringResource(R.string.notebook_format)) },
            enabled = !busy, isError = name.isNotBlank() && !valid, singleLine = true, readOnly = note != null && !page.legacy,
            modifier = Modifier.fillMaxWidth().testTag("notes-name"))
        if (note?.truncated == true) Text(stringResource(R.string.notebook_truncated), color = MaterialTheme.colorScheme.error)
        if (page.legacy) Text(stringResource(R.string.notebook_import_hint), style = MaterialTheme.typography.bodyMedium)
        OutlinedTextField(text, { if (it.length <= PersonalMemory.MAX_CHARS) text = it },
            label = { Text(stringResource(R.string.notebook_body)) }, enabled = !busy,
            readOnly = page.legacy || note?.truncated == true, minLines = 5, maxLines = 12,
            modifier = Modifier.fillMaxWidth().testTag("notes-body"))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            if (note != null && !page.legacy) {
                TextButton({ confirm = true }, enabled = !busy && !note.truncated, modifier = Modifier.testTag("notes-delete")) {
                    Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
                }
            }
            Button({ commit(name, text, false) }, enabled = !busy && valid && text.isNotBlank() && note?.truncated != true,
                modifier = Modifier.testTag("notes-save")) {
                Text(stringResource(if (page.legacy) R.string.notebook_import else R.string.save))
            }
        }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        text = { Text(stringResource(R.string.notebook_confirm, name)) },
        confirmButton = {
            TextButton({ confirm = false; commit(name, text, true) }, modifier = Modifier.testTag("notes-confirm-delete")) {
                Text(stringResource(R.string.delete))
            }
        },
        dismissButton = { TextButton({ confirm = false }) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun CandidateCard(
    candidate: MemoryCandidate,
    busy: Boolean,
    onConfirm: () -> Unit,
    onReject: () -> Unit,
) {
    val actionLabel = stringResource(when (candidate.action) {
        MemoryAction.ADD -> R.string.notebook_action_add
        MemoryAction.UPDATE -> R.string.notebook_action_update
        MemoryAction.REMOVE -> R.string.notebook_action_remove
    })
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth().testTag("candidate-${candidate.id}"),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("${candidate.normalizedFile} · $actionLabel", style = MaterialTheme.typography.titleSmall)
            Text(stringResource(R.string.notebook_source_label, candidate.source.excerpt),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            candidate.previousText?.let {
                Text(stringResource(R.string.notebook_before_label, it), style = MaterialTheme.typography.bodySmall)
            }
            candidate.proposedText?.let {
                Text(stringResource(R.string.notebook_after_label, it), style = MaterialTheme.typography.bodyMedium)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onReject, enabled = !busy, modifier = Modifier.testTag("candidate-reject-${candidate.id}")) {
                    Text(stringResource(R.string.notebook_reject_action))
                }
                Button(onClick = onConfirm, enabled = !busy, modifier = Modifier.testTag("candidate-confirm-${candidate.id}")) {
                    Text(stringResource(R.string.notebook_confirm_action))
                }
            }
        }
    }
}

@Composable
private fun AuditRow(entry: MemoryAuditEntry) {
    val decisionLabel = stringResource(when (entry.decision) {
        MemoryDecision.ACCEPTED -> R.string.notebook_decision_accepted
        MemoryDecision.REJECTED -> R.string.notebook_decision_rejected
        MemoryDecision.FORGOTTEN -> R.string.notebook_decision_forgotten
    })
    Text("${entry.file} · $decisionLabel",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}
