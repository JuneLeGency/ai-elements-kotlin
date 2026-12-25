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
import dev.ai.elements.harness.ProfileAction
import dev.ai.elements.harness.ProfileCandidate
import dev.ai.elements.harness.ProfileField
import dev.ai.elements.harness.UserProfileLedger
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
    val review = remember(owner) { vm.runtime.userProfileReview(owner) }
    val original = expected.records[owner]?.fields.orEmpty()
    var draft by remember { mutableStateOf(original) }
    var deleting by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var ledger by remember { mutableStateOf<UserProfileLedger?>(null) }
    var reloadKey by remember { mutableIntStateOf(0) }
    LaunchedEffect(review, reloadKey, supported) {
        if (!supported) return@LaunchedEffect
        ledger = try {
            review.ledger()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }
    fun save(erase: Boolean) {
        busy = true
        scope.launch {
            val ok = try {
                if (erase) {
                    val cleared = store.eraseAll(expected)
                    if (cleared) vm.runtime.clearAllUserProfileReviews()
                    cleared
                } else {
                    val saved = store.save(expected, owner, draft) {
                        vm.providers.selected == profile && vm.runtime.userOwner(profile) == owner
                    }
                    if (saved) {
                        val now = System.currentTimeMillis()
                        for ((detail, oldEntry) in original) {
                            val nextValue = draft[detail]?.value?.trim().orEmpty()
                            if (oldEntry.value.isNotBlank() && nextValue != oldEntry.value.trim()) {
                                review.withdraw(detail.toProfileField(), owner, oldEntry.value, now)
                            }
                        }
                    }
                    saved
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
    fun decideCandidate(candidate: ProfileCandidate, accept: Boolean) {
        val currentLedger = ledger ?: return
        busy = true
        scope.launch {
            val ok = try {
                val now = System.currentTimeMillis()
                if (accept) {
                    review.confirm(
                        candidateId = candidate.id,
                        expectedRevision = currentLedger.revision,
                        currentValue = { field, _ -> draft[field.toDetail()]?.value?.ifBlank { null } },
                        apply = { chosen ->
                            val detail = chosen.field.toDetail()
                            val updated = draft.toMutableMap()
                            if (chosen.action == ProfileAction.REMOVE) {
                                updated.remove(detail)
                            } else {
                                val existing = updated[detail] ?: UserDetail()
                                updated[detail] = existing.copy(value = chosen.proposedValue.orEmpty())
                            }
                            check(store.save(expected, owner, updated) {
                                vm.providers.selected == profile && vm.runtime.userOwner(profile) == owner
                            })
                            draft = updated
                        },
                        now = now,
                    )
                } else {
                    review.reject(candidate.id, currentLedger.revision, now)
                }
                true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            }
            busy = false
            if (ok) reloadKey++ else failed = true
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
                        ledger?.let { reviewState ->
                            ProfileReviewSection(
                                ledger = reviewState,
                                busy = busy,
                                onConfirm = { decideCandidate(it, accept = true) },
                                onReject = { decideCandidate(it, accept = false) },
                            )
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

internal fun Detail.toProfileField(): ProfileField = when (this) {
    Detail.NAME -> ProfileField.PREFERRED_NAME
    Detail.LANGUAGE -> ProfileField.LANGUAGE
    Detail.HABITS -> ProfileField.HABITS
    Detail.PREFERENCES -> ProfileField.PREFERENCES
}

internal fun ProfileField.toDetail(): Detail = when (this) {
    ProfileField.PREFERRED_NAME -> Detail.NAME
    ProfileField.LANGUAGE -> Detail.LANGUAGE
    ProfileField.HABITS -> Detail.HABITS
    ProfileField.PREFERENCES -> Detail.PREFERENCES
}

@Composable
private fun ProfileReviewSection(
    ledger: UserProfileLedger,
    busy: Boolean,
    onConfirm: (ProfileCandidate) -> Unit,
    onReject: (ProfileCandidate) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth().testTag("user-profile-review-section")) {
        HorizontalDivider()
        Text(stringResource(R.string.user_profile_review_title), style = MaterialTheme.typography.titleSmall)
        if (ledger.pending.isEmpty()) {
            Text(stringResource(R.string.user_profile_review_empty), style = MaterialTheme.typography.bodySmall)
        } else {
            ledger.pending.forEach { candidate ->
                val fieldLabel = stringResource(when (candidate.field.toDetail()) {
                    Detail.NAME -> R.string.user_profile_name
                    Detail.LANGUAGE -> R.string.user_profile_language
                    Detail.HABITS -> R.string.user_profile_habits
                    Detail.PREFERENCES -> R.string.user_profile_preferences
                })
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth().testTag("profile-candidate-${candidate.id}"),
                ) {
                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("$fieldLabel · ${candidate.action.name}", style = MaterialTheme.typography.labelLarge)
                        candidate.proposedValue?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                        Text(
                            stringResource(R.string.user_profile_review_source, candidate.source.conversationId),
                            style = MaterialTheme.typography.labelSmall,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { onConfirm(candidate) }, enabled = !busy) {
                                Text(stringResource(R.string.user_profile_confirm))
                            }
                            TextButton(onClick = { onReject(candidate) }, enabled = !busy) {
                                Text(stringResource(R.string.route_denied))
                            }
                        }
                    }
                }
            }
        }
        val suppressed = ledger.withdrawnFingerprints.size + ledger.rejectedFingerprints.size
        if (suppressed > 0 || ledger.audit.isNotEmpty()) {
            Text(
                stringResource(R.string.user_profile_review_ledger, suppressed, ledger.audit.size),
                style = MaterialTheme.typography.labelSmall,
            )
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
