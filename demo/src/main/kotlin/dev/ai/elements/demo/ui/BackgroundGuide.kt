package dev.ai.elements.demo.ui

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.edit
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.work.WorkInfo
import androidx.work.await
import dev.ai.elements.demo.BackgroundProbe
import dev.ai.elements.demo.DemoApplication
import dev.ai.elements.demo.R
import dev.ai.elements.harness.scheduler.ScheduledAgentWorker
import dev.ai.elements.notifications.AgentRunNotifications
import dev.ai.elements.scheduler.BackgroundAccess
import dev.ai.elements.scheduler.BackgroundSettings
import dev.ai.elements.scheduler.WorkScheduler
import java.text.DateFormat
import java.time.Duration
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun BackgroundGuideButton(modifier: Modifier = Modifier) {
    var open by rememberSaveable { mutableStateOf(false) }
    TextButton(onClick = { open = true }, modifier = modifier.testTag("background-guide")) {
        Text(stringResource(R.string.scheduler_title))
    }
    if (open) {
        Dialog(onDismissRequest = { open = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(Modifier.fillMaxSize()) {
                BackgroundGuidePane(true, { open = false })
            }
        }
    }
}

private data class Checks(
    val access: BackgroundAccess,
    val powerSaver: Boolean,
    val blockedChannels: List<String>,
)

private fun checks(context: Context): Checks {
    val manager = context.getSystemService(NotificationManager::class.java)
    val channels = listOf(AgentRunNotifications.CHANNEL, ScheduledAgentWorker.CHANNEL)
    return Checks(
        BackgroundAccess.read(context),
        context.getSystemService(PowerManager::class.java).isPowerSaveMode,
        channels.mapNotNull { manager.getNotificationChannel(it) }
            .filter { it.importance == NotificationManager.IMPORTANCE_NONE }.map { it.name.toString() },
    )
}

@Composable
internal fun BackgroundGuidePane(showBack: Boolean, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val app = context.applicationContext as DemoApplication
    var current by remember { mutableStateOf(checks(context)) }
    var hint by rememberSaveable { mutableStateOf<Int?>(null) }
    val prefs = remember { context.getSharedPreferences("demo-permissions", Context.MODE_PRIVATE) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        current = checks(context)
        if (granted) app.retryTaskAlerts()
    }
    LifecycleResumeEffect(context) {
        current = checks(context)
        onPauseOrDispose { }
    }
    fun open(page: BackgroundSettings) {
        val destination = BackgroundAccess.launchSettings(context, page)
        hint = when {
            destination == null -> R.string.scheduler_unavailable
            destination != page -> R.string.scheduler_fallback
            else -> null
        }
        hint?.let { Toast.makeText(context, it, Toast.LENGTH_LONG).show() }
    }
    val access = current.access
    PaneScaffold(
        stringResource(R.string.scheduler_title), showBack, onClose, modifier,
        actions = {
            TextButton(onClick = { current = checks(context); hint = null }, modifier = Modifier.testTag("guide-refresh")) {
                Text(stringResource(R.string.scheduler_refresh))
            }
        },
    ) {
        item {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
                Text("${Build.MANUFACTURER} · ${Build.MODEL}", style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.scheduler_limits), style = MaterialTheme.typography.bodyMedium)
                hint?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.primary) }
            }
        }
        item { ProbeCard() }
        item {
            GuideCard(R.string.scheduler_notification, "guide-notifications", when {
                !access.notificationsEnabled -> stringResource(R.string.scheduler_disabled)
                current.blockedChannels.isNotEmpty() -> stringResource(
                    R.string.scheduler_blocked_channels, current.blockedChannels.joinToString(", "),
                )
                else -> stringResource(R.string.scheduler_allowed)
            }) {
                if (Build.VERSION.SDK_INT >= 33 &&
                    context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
                    !prefs.getBoolean("asked-notifications", false)
                ) {
                    prefs.edit { putBoolean("asked-notifications", true) }
                    permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else open(BackgroundSettings.NOTIFICATIONS)
            }
        }
        item {
            GuideCard(R.string.scheduler_app_power, "guide-app-power", stringResource(when (access.backgroundRestricted) {
                true -> R.string.scheduler_restricted
                false -> R.string.scheduler_unrestricted
                null -> R.string.scheduler_unknown
            })) { open(BackgroundSettings.APP_POWER) }
        }
        item {
            GuideCard(R.string.scheduler_startup, "guide-startup", BackgroundAccess.guidance(context)) {
                open(BackgroundSettings.AUTO_START)
            }
        }
        item {
            GuideCard(R.string.scheduler_optimizations, "guide-battery", stringResource(
                if (access.batteryExempt) R.string.scheduler_exempt else R.string.scheduler_optimized,
            )) { open(BackgroundSettings.BATTERY) }
        }
        item {
            GuideCard(R.string.scheduler_saver, "guide-saver", stringResource(
                if (current.powerSaver) R.string.scheduler_saver_on else R.string.scheduler_saver_off,
            )) { open(BackgroundSettings.POWER_SAVER) }
        }
        item {
            TextButton(
                onClick = { open(BackgroundSettings.APP_DETAILS) },
                modifier = Modifier.fillMaxWidth().testTag("guide-details"),
            ) { Text(stringResource(R.string.scheduler_details)) }
        }
    }
}

@Composable
private fun GuideCard(title: Int, tag: String, description: String, open: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(Modifier.padding(start = 16.dp, top = 14.dp, end = 16.dp)) {
            Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
            Text(description, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(onClick = open, modifier = Modifier.testTag(tag)) {
                Text(stringResource(R.string.scheduler_open, stringResource(title)))
            }
        }
    }
}

@Composable
private fun ProbeCard() {
    val context = LocalContext.current
    val scheduler = remember { WorkScheduler(context) }
    val records by remember { scheduler.observe(BackgroundProbe.NAME, recurring = false) }
        .collectAsStateWithLifecycle(initialValue = null)
    val work = records?.firstOrNull { !it.state.isFinished } ?: records?.firstOrNull()
    val pending = work != null && !work.state.isFinished
    var submitting by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.secondaryContainer,
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.scheduler_probe), style = MaterialTheme.typography.titleMedium)
            Text(probeDescription(work), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("probe-state"))
            FilledTonalButton(
                enabled = records != null && !submitting,
                modifier = Modifier.testTag("probe-toggle"),
                onClick = {
                    submitting = true
                    scope.launch {
                        try {
                            val operation = if (pending) {
                                scheduler.cancel(BackgroundProbe.NAME, recurring = false)
                            } else {
                                scheduler.once(BackgroundProbe.NAME, Duration.ofSeconds(BackgroundProbe.DELAY_SECONDS))
                            }
                            operation.await()
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            Toast.makeText(context, R.string.scheduler_failed, Toast.LENGTH_LONG).show()
                        } finally {
                            submitting = false
                        }
                    }
                },
            ) { Text(stringResource(if (pending) R.string.scheduler_cancel_probe else R.string.scheduler_start_probe)) }
        }
    }
}

@Composable
private fun probeDescription(work: WorkInfo?): String = when (work?.state) {
    null, WorkInfo.State.CANCELLED -> stringResource(R.string.scheduler_probe_hint)
    WorkInfo.State.FAILED -> stringResource(R.string.scheduler_failed)
    WorkInfo.State.SUCCEEDED -> {
        val data = work.outputData
        val time = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM)
        stringResource(
            R.string.scheduler_result,
            time.format(Date(data.getLong(BackgroundProbe.STARTED, 0))),
            data.getLong(BackgroundProbe.ELAPSED, 0),
            stringResource(if (data.getBoolean(BackgroundProbe.RECREATED, false)) R.string.scheduler_new else R.string.scheduler_same),
            stringResource(if (data.getBoolean(BackgroundProbe.POSTED, false)) R.string.scheduler_posted else R.string.scheduler_no_post),
        )
    }
    else -> stringResource(R.string.scheduler_wait)
}
