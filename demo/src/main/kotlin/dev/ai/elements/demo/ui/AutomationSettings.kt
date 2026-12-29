package dev.ai.elements.demo.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ai.elements.demo.ChatViewModel
import dev.ai.elements.demo.DemoApplication
import dev.ai.elements.demo.PersonalAutomation
import dev.ai.elements.demo.PowerCondition
import dev.ai.elements.demo.R
import dev.ai.elements.harness.runtime.DeliveryChannel
import dev.ai.elements.harness.scheduler.MissedWindowPolicy
import dev.ai.elements.harness.scheduler.TaskWatch
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.launch

@Composable
internal fun AutomationSettingsButton(viewModel: ChatViewModel) {
    var open by rememberSaveable { mutableStateOf(false) }
    TextButton(onClick = { open = true }, modifier = Modifier.testTag("automation-settings")) {
        Text(stringResource(R.string.automation_title))
    }
    if (open) AutomationSettings(viewModel) { open = false }
}

@Composable
private fun AutomationSettings(viewModel: ChatViewModel, close: () -> Unit) {
    val app = viewModel.getApplication<DemoApplication>()
    val automation = app.personalAutomation
    val tasks by automation.watches.collectAsStateWithLifecycle()
    val policy by automation.policy.collectAsStateWithLifecycle()
    val pending by automation.alerts.pending.collectAsStateWithLifecycle()
    val failed by automation.failed.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var removing by remember { mutableStateOf<TaskWatch?>(null) }
    val now = System.currentTimeMillis()
    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(R.string.automation_title)) },
        confirmButton = { TextButton(onClick = close) { Text(stringResource(R.string.close)) } },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                BackgroundGuideButton()
                Text(stringResource(R.string.automation_delivery), style = MaterialTheme.typography.titleSmall)
                for (channel in DeliveryChannel.entries) {
                    val label = when (channel) {
                        DeliveryChannel.INBOX -> R.string.automation_inbox
                        DeliveryChannel.CHAT -> R.string.automation_chat
                        DeliveryChannel.NOTIFY -> R.string.automation_notify
                        DeliveryChannel.REQUIRE_ATTENTION -> R.string.automation_attention
                    }
                    Option(stringResource(label), channel in policy.channels, "delivery-${channel.name.lowercase()}") {
                        val next = if (it) policy.channels + channel else policy.channels - channel
                        automation.configure(policy.copy(channels = next))
                    }
                }
                val owner = app.runtime.wakeOwner()
                if (DeliveryChannel.CHAT in policy.channels && (owner != null || policy.briefConsent != null)) {
                    Option(stringResource(R.string.automation_briefs), policy.briefConsent != null, "delivery-briefs") {
                        val active = if (it) app.runtime.wakeOwner() else null
                        automation.configure(policy.copy(briefOwner = active,
                            briefConsent = active?.let { java.util.UUID.randomUUID().toString() }))
                    }
                }
                if (DeliveryChannel.CHAT in policy.channels) Text(stringResource(R.string.automation_briefs_hint))
                if (policy.channels.isEmpty()) Text(stringResource(R.string.automation_silent))
                GoalSwitch(DemoIcons.Checklist, "delivery-post-write", R.string.audit_delivery,
                    policy.requirePostWriteObservation, R.string.automation_post_write) {
                    automation.configure(policy.copy(requirePostWriteObservation = it))
                }
                Option(stringResource(R.string.automation_quiet), policy.quiet, "delivery-quiet") {
                    automation.configure(policy.copy(quiet = it))
                }
                if (policy.quiet) {
                    Hour(stringResource(R.string.automation_from), policy.startHour, policy.endHour) {
                        automation.configure(policy.copy(startHour = it))
                    }
                    Hour(stringResource(R.string.automation_to), policy.endHour, policy.startHour) {
                        automation.configure(policy.copy(endHour = it))
                    }
                }
                Option(stringResource(R.string.automation_window), policy.windowEnabled, "trigger-window") {
                    automation.configure(policy.copy(windowEnabled = it))
                }
                if (policy.windowEnabled) {
                    Hour(stringResource(R.string.automation_from), policy.windowStartHour, policy.windowEndHour) {
                        automation.configure(policy.copy(windowStartHour = it))
                    }
                    Hour(stringResource(R.string.automation_to), policy.windowEndHour, policy.windowStartHour) {
                        automation.configure(policy.copy(windowEndHour = it))
                    }
                    Text(stringResource(R.string.automation_missed_policy), style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MissedWindowPolicy.entries.forEach { option ->
                            FilterChip(
                                selected = policy.missedPolicy == option,
                                onClick = { automation.configure(policy.copy(missedPolicy = option)) },
                                label = { Text(stringResource(option.label())) },
                                modifier = Modifier.testTag("missed-${option.name.lowercase()}"),
                            )
                        }
                    }
                }
                Text(stringResource(R.string.automation_cooldown), style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (minutes in listOf(0, 15, 60)) {
                        FilterChip(
                            selected = policy.minWatchIntervalMinutes == minutes,
                            onClick = { automation.configure(policy.copy(minWatchIntervalMinutes = minutes)) },
                            label = { Text(stringResource(R.string.automation_cooldown_minutes, minutes)) },
                            modifier = Modifier.testTag("cooldown-$minutes"),
                        )
                    }
                }
                if (pending != 0) {
                    Text(if (pending < 0) stringResource(R.string.personal_storage_error)
                        else stringResource(R.string.automation_pending, pending))
                    TextButton(onClick = app::retryTaskAlerts) { Text(stringResource(R.string.automation_retry)) }
                }
                Text(stringResource(R.string.automation_watches), style = MaterialTheme.typography.titleSmall)
                Text(stringResource(R.string.automation_explain), style = MaterialTheme.typography.bodySmall)
                if (failed) {
                    Text(stringResource(R.string.personal_storage_error))
                    TextButton(onClick = { scope.launch { automation.checkPower() } }) {
                        Text(stringResource(R.string.automation_check))
                    }
                }
                TextButton(
                    onClick = { editing = "" }, enabled = app.runtime.canScheduleLocally,
                    modifier = Modifier.testTag("watch-add"),
                ) { Text(stringResource(R.string.automation_add)) }
                if (!app.runtime.canScheduleLocally) Text(stringResource(R.string.personal_provider_hint))
                for (watch in tasks) {
                    Text(watch.goal, style = MaterialTheme.typography.titleSmall)
                    condition(watch)?.let { Text(stringResource(it.label())) }
                    watch.lastObservedAtMs?.let { Text(stringResource(R.string.automation_observed, time(it))) }
                    watch.lastDispatchedAtMs?.let { Text(stringResource(R.string.automation_dispatched, time(it))) }
                    watch.expiresAtMs?.let { Text(stringResource(R.string.automation_expires, time(it))) }
                    if (watch.stopAfterMatch) Text(stringResource(R.string.automation_once))
                    FlowRow {
                        TextButton(onClick = { editing = watch.id }, modifier = Modifier.testTag("watch-edit-${watch.id}")) {
                            Text(stringResource(R.string.automation_edit))
                        }
                        TextButton(
                            onClick = { scope.launch { viewModel.taskAction { automation.enable(watch.id, !watch.enabled); true } } },
                            enabled = (watch.expiresAtMs ?: Long.MAX_VALUE) > now,
                            modifier = Modifier.testTag("watch-toggle-${watch.id}"),
                        ) { Text(stringResource(if (watch.enabled) R.string.automation_pause else R.string.automation_resume)) }
                        TextButton(onClick = { removing = watch }, modifier = Modifier.testTag("watch-remove-${watch.id}")) {
                            Text(stringResource(R.string.remove))
                        }
                    }
                }
            }
        },
    )
    editing?.let { id ->
        val watch = tasks.find { it.id == id }
        if (id.isEmpty() || watch != null) WatchEditor(viewModel, automation, watch) { editing = null }
    }
    removing?.let { watch ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text(stringResource(R.string.automation_remove)) },
            text = { Text(watch.goal) },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        if (viewModel.taskAction { automation.remove(watch.id); true }) removing = null
                    }
                }) { Text(stringResource(R.string.remove)) }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun WatchEditor(viewModel: ChatViewModel, automation: PersonalAutomation, watch: TaskWatch?, close: () -> Unit) {
    var goal by rememberSaveable { mutableStateOf(watch?.goal.orEmpty()) }
    var condition by rememberSaveable { mutableStateOf(condition(watch) ?: PowerCondition.CONNECTED) }
    var once by rememberSaveable { mutableStateOf(watch?.stopAfterMatch ?: true) }
    val previousExpiry = remember { watch?.expiresAtMs?.takeIf { it > System.currentTimeMillis() } }
    var days by rememberSaveable { mutableStateOf(if (previousExpiry != null) -1 else 0) }
    var saving by remember { mutableStateOf(false) }
    val parent = rememberSaveable { watch?.conversationId ?: viewModel.conversationId.value }
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(R.string.automation_watches)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = goal, onValueChange = { goal = it }, label = { Text(stringResource(R.string.automation_goal)) },
                    modifier = Modifier.fillMaxWidth().testTag("watch-goal"),
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PowerCondition.entries.forEach { option ->
                        FilterChip(
                            selected = condition == option, onClick = { condition = option },
                            label = { Text(stringResource(option.label())) }, modifier = Modifier.testTag("watch-${option.name.lowercase()}"),
                        )
                    }
                }
                Option(stringResource(R.string.automation_once), once, "watch-once") { once = it }
                Text(stringResource(R.string.automation_validity))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val choices = if (previousExpiry != null) listOf(-1, 0, 1, 7) else listOf(0, 1, 7)
                    for (day in choices) {
                        FilterChip(selected = days == day, onClick = { days = day }, label = {
                            Text(when (day) {
                                -1 -> time(requireNotNull(previousExpiry))
                                0 -> stringResource(R.string.automation_forever)
                                1 -> stringResource(R.string.automation_day)
                                else -> stringResource(R.string.automation_week)
                            })
                        })
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = !saving && goal.isNotBlank(), modifier = Modifier.testTag("watch-save"), onClick = {
                if (!saving) {
                    saving = true
                    val deadline = when (days) {
                        -1 -> previousExpiry
                        0 -> null
                        else -> System.currentTimeMillis() + TimeUnit.DAYS.toMillis(days.toLong())
                    }
                    scope.launch {
                        val saved = viewModel.taskAction {
                            automation.save(watch?.id, parent, goal.trim(), condition, deadline, once)
                            true
                        }
                        saving = false
                        if (saved) close()
                    }
                }
            }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = close) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun Hour(label: String, hour: Int, other: Int, update: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label)
        TextButton(onClick = { update(nextHour(hour, -1, other)) }) { Text("−1 h") }
        Text("%02d:00".format(hour))
        TextButton(onClick = { update(nextHour(hour, 1, other)) }) { Text("+1 h") }
    }
}

private fun nextHour(hour: Int, delta: Int, other: Int): Int {
    val next = (hour + delta + 24) % 24
    return if (next == other) (next + delta + 24) % 24 else next
}

@Composable
private fun Option(label: String, enabled: Boolean, tag: String, update: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().testTag(tag).toggleable(enabled, role = Role.Checkbox, onValueChange = update)
            .heightIn(min = 48.dp).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f).padding(end = 12.dp))
        ChoiceMark(enabled)
    }
}

private fun time(millis: Long): String = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(millis))

private fun condition(watch: TaskWatch?) = PowerCondition.entries.find { it.name == watch?.condition }

private fun PowerCondition.label() = when (this) {
    PowerCondition.CONNECTED -> R.string.automation_connected
    PowerCondition.DISCONNECTED -> R.string.automation_unplugged
    PowerCondition.LOW_BATTERY -> R.string.automation_low
}

private fun MissedWindowPolicy.label() = when (this) {
    MissedWindowPolicy.RUN_ONCE_COALESCE -> R.string.automation_missed_coalesce
    MissedWindowPolicy.SKIP -> R.string.automation_missed_skip
    MissedWindowPolicy.EXPIRE -> R.string.automation_missed_expire
}
