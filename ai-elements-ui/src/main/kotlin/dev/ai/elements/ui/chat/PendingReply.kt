package dev.ai.elements.ui.chat

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.ai.elements.ui.R
import dev.ai.elements.ui.icons.AiIcons
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos

/**
 * Transient, host-owned feedback for a pending turn. Remove it on output, attention or failure.
 * Use a stable [runId] and optional wall-clock [startedAtMillis] to preserve the deadline after
 * recomposition. A null or blank [acknowledgement] keeps the dots. No messages are generated.
 */
@Composable
fun PendingReply(
    runId: String,
    modifier: Modifier = Modifier,
    acknowledgement: String? = null,
    delayMillis: Long = 4_000L,
    startedAtMillis: Long? = null,
    statusLabel: String = stringResource(R.string.ai_thinking),
    openLabel: String = stringResource(R.string.ai_task_details),
    onOpen: (() -> Unit)? = null,
) {
    require(runId.isNotBlank() && delayMillis >= 0)
    val start = remember(runId, startedAtMillis) { startedAtMillis ?: System.currentTimeMillis() }
    var acknowledge by remember(runId, start, delayMillis) { mutableStateOf(false) }
    LaunchedEffect(runId, start, delayMillis) {
        val elapsed = (System.currentTimeMillis() - start).coerceIn(0L, delayMillis)
        delay(delayMillis - elapsed)
        acknowledge = true
    }
    val accent = MaterialTheme.colorScheme.primary
    val interaction = if (onOpen == null) Modifier else
        Modifier.clickable(role = Role.Button, onClickLabel = openLabel, onClick = onOpen)
    Box(modifier.testTag("progress-$runId")) {
        Row(
            Modifier.testTag("chat-run-$runId").then(interaction).heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(AiIcons.AutoAwesome, null, Modifier.size(20.dp), tint = accent)
            if (acknowledge && !acknowledgement.isNullOrBlank()) {
                Text(acknowledgement, Modifier.weight(1f, fill = false).testTag("ack-$runId"),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                val phase = rememberInfiniteTransition(label = "reply").animateFloat(
                    initialValue = 0f, targetValue = 1f,
                    animationSpec = infiniteRepeatable(tween(1150, easing = LinearEasing)), label = "dots",
                )
                Canvas(Modifier.size(32.dp, 20.dp).semantics { contentDescription = statusLabel }) {
                    repeat(3) { i ->
                        val pulse = (1f - cos((phase.value - i * .16f) * (2 * PI).toFloat())) / 2f
                        drawCircle(accent, 3.dp.toPx(),
                            Offset((5 + i * 11).dp.toPx(), center.y - 3.dp.toPx() * pulse),
                            alpha = .32f + .68f * pulse)
                    }
                }
            }
            if (onOpen != null) Icon(AiIcons.ChevronRight, null, Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
