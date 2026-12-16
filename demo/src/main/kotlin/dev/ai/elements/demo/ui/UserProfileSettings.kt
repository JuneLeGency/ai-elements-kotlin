package dev.ai.elements.demo.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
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
import dev.ai.elements.demo.R
import dev.ai.elements.demo.data.CapabilitySettings
import dev.ai.elements.demo.data.Detail
import dev.ai.elements.demo.data.UserCatalog
import dev.ai.elements.demo.data.UserDetail
import dev.ai.elements.demo.data.isDirectModel
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrl

@Composable
internal fun UserProfileSettingsRow(vm: ChatViewModel, settings: CapabilitySettings) {
    val profiles by vm.providers.profiles.collectAsStateWithLifecycle()
    val selected by vm.providers.selectedId.collectAsStateWithLifecycle()
    val profile = profiles.firstOrNull { it.id == selected } ?: return
    val state by vm.runtime.userProfiles.state.collectAsStateWithLifecycle()
    val owner = vm.runtime.userOwner(profile)
    val supported = profile.isDirectModel(false)
    var open by remember(profile, owner) { mutableStateOf(false) }
    ListItem(
        leadingContent = { Icon(DemoIcons.Person, null) },
        supportingContent = { Text(stringResource(when {
            state == null -> R.string.user_profile_error
            !supported -> R.string.user_profile_direct
            else -> R.string.user_profile_summary
        })) },
        modifier = Modifier.padding(horizontal = 12.dp).testTag("user-profile-settings")
            .clickable(enabled = state != null) { open = true },
    ) { Text(stringResource(R.string.user_profile_title)) }
    val catalog = state ?: return
    if (open) key(profile, owner) {
        UserProfileEditor(vm, profile, owner, remember { catalog }, settings, supported) { open = false }
    }
}

@Composable
private fun UserProfileEditor(
    vm: ChatViewModel, profile: ProviderProfile, owner: String, expected: UserCatalog,
    settings: CapabilitySettings, supported: Boolean, close: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val store = vm.runtime.userProfiles
    val original = expected.records[owner]?.fields.orEmpty()
    var draft by remember { mutableStateOf(original) }
    var deleting by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    fun save(erase: Boolean) {
        busy = true
        scope.launch {
            val ok = try {
                if (erase) store.eraseAll(expected)
                else store.save(expected, owner, draft) {
                    vm.providers.selected == profile && vm.runtime.userOwner(profile) == owner
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            }
            busy = false
            if (ok) close() else failed = true
        }
    }
    val chat = vm.runtime.profileAllowed(profile, settings, task = false)
    val tasks = vm.runtime.profileAllowed(profile, settings, task = true)
    Dialog(onDismissRequest = { if (!busy) close() }) {
        Surface(shape = MaterialTheme.shapes.extraLarge, modifier = Modifier.widthIn(max = 560.dp)) {
            Column(Modifier.fillMaxWidth().heightIn(max = 720.dp).padding(20.dp)) {
                Text(stringResource(R.string.user_profile_title), style = MaterialTheme.typography.titleLarge)
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (supported) {
                        Text("${profile.name} · ${profile.model}\n${profile.baseUrl.toHttpUrl()}",
                            style = MaterialTheme.typography.bodySmall)
                        Text(stringResource(R.string.user_profile_hint), style = MaterialTheme.typography.bodyMedium)
                        if (!chat || !tasks) Text(stringResource(R.string.user_profile_paused),
                            color = MaterialTheme.colorScheme.primary)
                        Detail.entries.forEach { field ->
                            val value = draft[field] ?: UserDetail()
                            ProfileField(field, value, original[field]?.updatedAt, chat, tasks, !busy) { next ->
                                draft = draft + (field to next)
                            }
                        }
                    } else Text(stringResource(R.string.user_profile_direct))
                    if (expected.records.isNotEmpty()) TextButton(
                        onClick = { deleting = true }, enabled = !busy, modifier = Modifier.testTag("user-profile-erase"),
                    ) { Text(stringResource(R.string.user_profile_erase), color = MaterialTheme.colorScheme.error) }
                }
                if (failed) Text(stringResource(R.string.user_profile_error), color = MaterialTheme.colorScheme.error)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = close, enabled = !busy) { Text(stringResource(R.string.cancel)) }
                    if (supported) Button(onClick = { save(false) }, enabled = draft != original && !busy,
                        modifier = Modifier.testTag("user-profile-save")) {
                        Text(stringResource(R.string.user_profile_confirm))
                    }
                }
            }
        }
    }
    if (deleting) AlertDialog(
        onDismissRequest = { deleting = false },
        title = { Text(stringResource(R.string.user_profile_erase)) },
        text = { Text(stringResource(R.string.user_profile_warning)) },
        confirmButton = { TextButton(onClick = { deleting = false; save(true) },
            modifier = Modifier.testTag("user-profile-confirm-erase")) { Text(stringResource(R.string.delete)) } },
        dismissButton = { TextButton(onClick = { deleting = false }) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun ProfileField(
    field: Detail, item: UserDetail, updated: Long?, chat: Boolean, tasks: Boolean, enabled: Boolean,
    change: (UserDetail) -> Unit,
) {
    val label = stringResource(when (field) {
        Detail.NAME -> R.string.user_profile_name
        Detail.LANGUAGE -> R.string.user_profile_language
        Detail.HABITS -> R.string.user_profile_habits
        Detail.PREFERENCES -> R.string.user_profile_preferences
    })
    val tag = "user-profile-${field.name}"
    Column {
        OutlinedTextField(
            value = item.value, onValueChange = { text ->
                if (text.length <= field.limit && text.none { it.isISOControl() || it == '\u2028' || it == '\u2029' }) {
                    change(if (text.isBlank()) UserDetail() else item.copy(value = text))
                }
            },
            label = { Text(label) }, enabled = enabled, singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag(tag),
            supportingText = {
                Text(if (updated == null) "${item.value.length}/${field.limit}"
                    else stringResource(R.string.user_profile_source, DateFormat.getDateTimeInstance(
                        DateFormat.SHORT, DateFormat.SHORT).format(Date(updated))))
            },
        )
        if (item.value.isNotBlank()) {
            if (!item.chat && !item.tasks) Text(stringResource(R.string.user_profile_private),
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            AudienceOption(R.string.user_profile_chat, item.chat, enabled && (chat || item.chat), "$tag-chat") {
                change(item.copy(chat = it))
            }
            AudienceOption(R.string.user_profile_tasks, item.tasks, enabled && (tasks || item.tasks), "$tag-tasks") {
                change(item.copy(tasks = it))
            }
        }
    }
}

@Composable
private fun AudienceOption(label: Int, selected: Boolean, enabled: Boolean, tag: String, toggle: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(tag)
        .toggleable(selected, enabled = enabled, role = Role.Checkbox, onValueChange = toggle),
        verticalAlignment = Alignment.CenterVertically) {
        Checkbox(selected, onCheckedChange = null, enabled = enabled)
        Text(stringResource(label), Modifier.padding(start = 8.dp), style = MaterialTheme.typography.bodyMedium)
    }
}
