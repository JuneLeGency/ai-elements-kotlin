package dev.ai.elements.demo.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.ai.elements.demo.R
import dev.ai.elements.demo.ReviewPhase
import dev.ai.elements.demo.dependencies
import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.ui.icons.AiIcons

@Composable
internal fun ReviewReceipt(task: AgentTask, run: String, phase: ReviewPhase, open: (() -> Unit)? = null) {
    val passed = phase == ReviewPhase.ACCEPTED || phase == ReviewPhase.REVISED
    val blocked = phase == ReviewPhase.UNSUPPORTED || phase == ReviewPhase.INVALID || phase == ReviewPhase.INTERRUPTED
    val colors = MaterialTheme.colorScheme
    val tint = if (blocked) colors.error else colors.primary
    val icon = if (passed) AiIcons.CheckCircle else if (blocked) AiIcons.ErrorOutline else AiIcons.Schedule
    val count = runCatching { task.dependencies().required.size }.getOrNull()
    val content = @Composable {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(icon, null, Modifier.size(18.dp))
            Column(Modifier.weight(1f, fill = open == null)) {
                Text(stringResource(phase.label), style = MaterialTheme.typography.labelLarge)
                if (open == null && count != null) Text(stringResource(R.string.audit_explain, count),
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            if (open != null) Icon(AiIcons.ChevronRight, stringResource(R.string.route_open_run), Modifier.size(18.dp))
        }
    }
    val shape = RoundedCornerShape(16.dp)
    if (open != null) Surface(onClick = open, shape = shape, color = tint.copy(alpha = .08f), contentColor = tint,
        modifier = Modifier.testTag("review-$run"), content = content)
    else Surface(shape = shape, color = tint.copy(alpha = .08f), contentColor = tint,
        modifier = Modifier.fillMaxWidth().testTag("review-detail-$run"), content = content)
}

@Composable
internal fun NextStep(text: String, run: String, open: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(onClick = open, modifier = Modifier.fillMaxWidth().testTag("chat-next-$run"),
        shape = RoundedCornerShape(18.dp), color = colors.surfaceContainerLow) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.audit_next), color = colors.primary, style = MaterialTheme.typography.labelLarge)
                Text(text, style = MaterialTheme.typography.bodyMedium)
            }
            Icon(AiIcons.PlaylistAdd, stringResource(R.string.stage_adopt), tint = colors.primary)
        }
    }
}
