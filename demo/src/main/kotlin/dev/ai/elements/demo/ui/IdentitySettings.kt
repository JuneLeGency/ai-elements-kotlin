package dev.ai.elements.demo.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.demo.ChatViewModel
import dev.ai.elements.demo.IdentityTarget
import dev.ai.elements.demo.IdentityUse
import dev.ai.elements.demo.R
import dev.ai.elements.demo.data.CapabilitySettings
import dev.ai.elements.demo.data.IdentityCatalog
import dev.ai.elements.demo.data.IdentityText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

@Composable
internal fun IdentitySettingsRow(vm: ChatViewModel, settings: CapabilitySettings) {
    val profiles by vm.providers.profiles.collectAsStateWithLifecycle()
    val selected by vm.providers.selectedId.collectAsStateWithLifecycle()
    val profile = profiles.firstOrNull { it.id == selected } ?: return
    val identities = vm.runtime.identities
    val state by identities.store.state.collectAsStateWithLifecycle()
    val chatKey = if (identities.supported(profile)) identities.key(profile, identities.chat) else null
    val current = chatKey?.let { state?.current(it)?.identity }
    var open by remember(profile, chatKey) { mutableStateOf(false) }
    ListItem(
        leadingContent = { Icon(DemoIcons.Person, null) },
        supportingContent = {
            Text(when {
                state == null -> stringResource(R.string.identity_failure)
                chatKey == null -> stringResource(R.string.identity_local_only)
                current == null -> stringResource(R.string.identity_description)
                else -> stringResource(R.string.identity_active, current.name, current.version)
            })
        },
        modifier = Modifier.padding(horizontal = 12.dp).clickable(enabled = state != null) { open = true }.testTag("identity-settings"),
    ) { Text(stringResource(R.string.identity_title)) }
    val catalog = state ?: return
    if (open) key(profile, chatKey) {
        val targets = buildList {
            add(identities.chat)
            add(identities.assistant)
            settings.subAgents.filter { it.enabled && (it.providerId == null || it.providerId == profile.id) }.forEach { child ->
                add(IdentityTarget(IdentityUse.CHILD, child.id, child.name))
                if (child.name != "assistant") add(IdentityTarget(IdentityUse.WORKER, child.id, child.name))
            }
        }
        IdentityManager(vm, profile, catalog, targets) { open = false }
    }
}

private class Editor(val expected: IdentityCatalog, val id: String?)
private class Confirmation(val expected: IdentityCatalog, val deleteId: String?, val recipient: String?)

@Composable
private fun IdentityManager(
    vm: ChatViewModel, profile: ProviderProfile, catalog: IdentityCatalog,
    targets: List<IdentityTarget>, close: () -> Unit,
) {
    val identities = vm.runtime.identities
    val scope = rememberCoroutineScope()
    var destination by remember { mutableStateOf(targets.first()) }
    val target = destination.takeIf { it in targets } ?: targets.first()
    val recipient = if (identities.supported(profile)) identities.key(profile, target) else null
    var editor by remember { mutableStateOf<Editor?>(null) }
    var confirmation by remember { mutableStateOf<Confirmation?>(null) }
    var failed by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    fun update(expected: IdentityCatalog, change: (IdentityCatalog) -> IdentityCatalog) {
        if (busy) return
        busy = true
        failed = false
        scope.launch {
            try {
                val ok = vm.providers.selected == profile &&
                    (recipient == null || identities.key(profile, target) == recipient) &&
                    identities.store.update(expected, change)
                failed = !ok
                if (ok) editor = null
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failed = true
            } finally {
                busy = false
            }
        }
    }
    fun back() {
        if (busy) return
        failed = false
        if (editor != null) editor = null else close()
    }
    Dialog(onDismissRequest = ::back) {
        Surface(shape = MaterialTheme.shapes.extraLarge, modifier = Modifier.widthIn(max = 560.dp)) {
            Column(Modifier.fillMaxWidth().heightIn(max = 720.dp).padding(20.dp)) {
                val editing = editor
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(if (editing == null) R.string.identity_title else R.string.identity_edit),
                        style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    IconButton(onClick = ::back, enabled = !busy, modifier = Modifier.testTag("identity-back")) {
                        Icon(if (editing == null) DemoIcons.Close else DemoIcons.ArrowBack,
                            stringResource(if (editing == null) R.string.close else R.string.back))
                    }
                }
                if (failed) Text(stringResource(R.string.identity_failure), color = MaterialTheme.colorScheme.error)
                if (editing != null) {
                    IdentityEditor(editing, busy, onSave = { text -> update(editing.expected) { it.edit(editing.id, text) } },
                        onDelete = { confirmation = Confirmation(editing.expected, editing.id, null) })
                } else {
                    val current = recipient?.let { catalog.current(it)?.identity }
                    LazyColumn(Modifier.weight(1f, fill = false).testTag("identity-list"),
                        verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        item {
                            if (recipient == null) Text(stringResource(R.string.identity_local_only)) else {
                                val label = listOf(profile.name, profile.baseUrl.toHttpUrlOrNull()?.host, profile.model)
                                    .filterNotNull().filter { it.isNotBlank() }.joinToString(" · ")
                                Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                                TargetPicker(targets, target, !busy) { destination = it }
                                Text(if (current == null) stringResource(R.string.identity_none) else
                                    stringResource(R.string.identity_active, current.name, current.version),
                                    modifier = Modifier.testTag("identity-current"), style = MaterialTheme.typography.titleSmall)
                                Text(stringResource(R.string.identity_scope), style = MaterialTheme.typography.bodySmall)
                                if (catalog.bindings.containsKey(recipient)) {
                                    TextButton(onClick = { confirmation = Confirmation(catalog, null, recipient) },
                                        enabled = !busy, modifier = Modifier.testTag("identity-revoke")) {
                                        Text(stringResource(R.string.identity_revoke))
                                    }
                                }
                            }
                        }
                        item {
                            FilledTonalButton(onClick = { editor = Editor(catalog, null) }, enabled = !busy,
                                modifier = Modifier.fillMaxWidth().testTag("identity-new")) {
                                Icon(DemoIcons.Add, null)
                                Text(stringResource(R.string.identity_new))
                            }
                        }
                        items(catalog.profiles.keys.toList(), key = { it }) { id ->
                            val versions = catalog.profiles.getValue(id)
                            val text = versions.last()
                            val active = current?.id == id && current.version == versions.size.toLong()
                            Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                                Column(Modifier.fillMaxWidth().padding(12.dp)) {
                                    Text("${text.name} · v${versions.size}", style = MaterialTheme.typography.titleMedium)
                                    val brief = listOf(text.role, text.style, text.personality).firstOrNull { it.isNotBlank() }
                                    if (brief != null) Text(brief, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.bodyMedium)
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        TextButton(onClick = { editor = Editor(catalog, id) }, enabled = !busy,
                                            modifier = Modifier.testTag("identity-edit-$id")) {
                                            Text(stringResource(R.string.identity_edit))
                                        }
                                        if (recipient != null) Button(
                                            onClick = { update(catalog) { it.select(recipient, id, target.task) } },
                                            enabled = !busy && !active, modifier = Modifier.testTag("identity-apply-$id"),
                                        ) { Text(stringResource(if (active) R.string.identity_applied else R.string.identity_apply)) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        confirmation?.let { action ->
            AlertDialog(
                onDismissRequest = { confirmation = null },
                text = { Text(stringResource(if (action.deleteId == null) R.string.identity_confirm_revoke else R.string.identity_confirm_delete)) },
                confirmButton = {
                    TextButton(onClick = {
                        confirmation = null
                        update(action.expected) {
                            if (action.deleteId != null) it.delete(action.deleteId) else it.revoke(requireNotNull(action.recipient))
                        }
                    }, modifier = Modifier.testTag("identity-confirm")) {
                        Text(stringResource(if (action.deleteId == null) R.string.identity_revoke else R.string.delete))
                    }
                },
                dismissButton = { TextButton({ confirmation = null }) { Text(stringResource(R.string.cancel)) } },
            )
        }
    }
}

@Composable
private fun TargetPicker(
    targets: List<IdentityTarget>, selected: IdentityTarget, enabled: Boolean, choose: (IdentityTarget) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    @Composable
    fun label(target: IdentityTarget) = when (target.use) {
        IdentityUse.CHAT -> stringResource(R.string.identity_chat)
        IdentityUse.TASK -> stringResource(R.string.identity_task)
        IdentityUse.CHILD -> stringResource(R.string.identity_child, target.roleName)
        IdentityUse.WORKER -> stringResource(R.string.identity_worker, target.roleName)
    }
    Box {
        TextButton({ expanded = true }, enabled = enabled, modifier = Modifier.testTag("identity-target")) {
            Text(label(selected))
            Icon(DemoIcons.ArrowDropDown, null)
        }
        DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
            targets.forEach { target ->
                DropdownMenuItem(
                    text = { Text(label(target)) },
                    onClick = { choose(target); expanded = false },
                    modifier = Modifier.testTag("identity-target-${target.use}-${target.roleId}"),
                )
            }
        }
    }
}

@Composable
private fun IdentityEditor(editor: Editor, busy: Boolean, onSave: (IdentityText) -> Unit, onDelete: () -> Unit) {
    val versions = editor.id?.let { editor.expected.profiles[it] }.orEmpty()
    var text by remember(editor) { mutableStateOf(versions.lastOrNull() ?: IdentityText()) }
    val valid = remember(text) { runCatching { text.snapshot("draft", 1) }.isSuccess && text != versions.lastOrNull() }
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(stringResource(R.string.identity_hint), style = MaterialTheme.typography.bodyMedium)
        if (versions.size > 1) {
            var showVersions by remember { mutableStateOf(false) }
            var from by remember { mutableStateOf(versions.size) }
            Box {
                TextButton(onClick = { showVersions = true }, enabled = !busy, modifier = Modifier.testTag("identity-versions")) {
                    Text(stringResource(R.string.identity_from, from))
                    Icon(DemoIcons.ArrowDropDown, null)
                }
                DropdownMenu(showVersions, onDismissRequest = { showVersions = false }) {
                    versions.indices.reversed().forEach { index ->
                        DropdownMenuItem(
                            text = { Text("v${index + 1} · ${versions[index].name}") },
                            onClick = {
                                text = versions[index]
                                from = index + 1
                                showVersions = false
                            },
                            modifier = Modifier.testTag("identity-version-${index + 1}"),
                        )
                    }
                }
            }
        }
        @Composable fun field(tag: String, label: Int, value: String, change: (String) -> Unit) {
            OutlinedTextField(value, change, enabled = !busy, label = { Text(stringResource(label)) },
                isError = tag == "name" && value.length > 80,
                singleLine = tag == "name", maxLines = if (tag == "name") 1 else 5,
                modifier = Modifier.fillMaxWidth().testTag("identity-$tag"))
        }
        field("name", R.string.identity_name, text.name) { text = text.copy(name = it) }
        field("role", R.string.identity_role, text.role) { text = text.copy(role = it) }
        field("personality", R.string.identity_personality, text.personality) { text = text.copy(personality = it) }
        field("style", R.string.identity_style, text.style) { text = text.copy(style = it) }
        field("values", R.string.identity_values, text.values) { text = text.copy(values = it) }
        field("boundaries", R.string.identity_boundaries, text.boundaries) { text = text.copy(boundaries = it) }
        val count = text.role.length + text.personality.length + text.style.length + text.values.length + text.boundaries.length
        Text("$count / 4096", color = if (count > 4096) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            if (editor.id != null) TextButton(onDelete, enabled = !busy, modifier = Modifier.testTag("identity-delete")) {
                Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
            }
            Button(onClick = { onSave(text) }, enabled = valid && !busy, modifier = Modifier.testTag("identity-save")) {
                Text(stringResource(R.string.identity_save, versions.size + 1))
            }
        }
    }
}
