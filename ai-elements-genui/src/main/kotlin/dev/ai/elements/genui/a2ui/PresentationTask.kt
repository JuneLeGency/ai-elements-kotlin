package dev.ai.elements.genui.a2ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.ai.elements.genui.R
import kotlinx.serialization.json.JsonObject

private enum class TaskPhase(@param:StringRes val label: Int) {
    Pending(R.string.genui_task_pending),
    Running(R.string.genui_task_running),
    Waiting(R.string.genui_task_waiting),
    Failed(R.string.genui_task_failed),
    Complete(R.string.genui_task_complete);

    companion object {
        fun resolve(value: String?): TaskPhase = entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: Pending
    }
}

internal val PresentationTask = A2uiComponent { scope, modifier ->
    val steps = scope.children("children")
    val completed = steps.count { step ->
        TaskPhase.resolve(runCatching { step.context.string(step.component["status"]) }.getOrNull()) == TaskPhase.Complete
    }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        scope.string("title")?.let { title ->
            Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
        }
        if (steps.isNotEmpty()) {
            Text(stringResource(R.string.genui_task_completed_count, completed, steps.size), style = MaterialTheme.typography.labelMedium)
            LinearProgressIndicator(progress = { completed.toFloat() / steps.size }, modifier = Modifier.fillMaxWidth())
            steps.forEachIndexed { index, step ->
                if (index > 0) HorizontalDivider()
                scope.Render(step)
            }
        } else {
            Text(stringResource(R.string.genui_task_empty), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

internal val PresentationTaskStep = A2uiComponent { scope, modifier ->
    val phase = TaskPhase.resolve(scope.string("status"))
    val actionable = (phase == TaskPhase.Failed || phase == TaskPhase.Waiting) && scope.raw("action") is JsonObject
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(scope.string("label").orEmpty(), style = MaterialTheme.typography.titleSmall)
        Text(
            stringResource(phase.label),
            style = MaterialTheme.typography.labelMedium,
            color = if (phase == TaskPhase.Failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        scope.string("detail")?.takeIf(String::isNotBlank)?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium)
        }
        if (actionable) {
            val defaultLabel = if (phase == TaskPhase.Failed) R.string.genui_task_retry else R.string.genui_task_continue
            OutlinedButton(
                onClick = { scope.dispatch() },
                modifier = Modifier.testTag("a2ui-task-step-action"),
            ) {
                Text(scope.string("actionLabel") ?: stringResource(defaultLabel))
            }
        }
    }
}
