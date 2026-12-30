package dev.ai.elements.demo.ui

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
import dev.ai.elements.demo.R
import dev.ai.elements.ui.icons.AiIcons
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos

private const val ACK_DELAY = 4000L

/** Ephemeral feedback only. Never persist it as an assistant turn or stream unverified output. */
@Composable
internal fun PendingReply(run: String, createdAt: Long, open: () -> Unit) {
    var acknowledge by remember(run) { mutableStateOf(false) }
    LaunchedEffect(run, createdAt) {
        val elapsed = (System.currentTimeMillis() - createdAt).coerceIn(0L, ACK_DELAY)
        delay(ACK_DELAY - elapsed)
        acknowledge = true
    }
    val action = stringResource(R.string.art_progress)
    val status = stringResource(R.string.reply_composing)
    val accent = MaterialTheme.colorScheme.primary
    Box(Modifier.testTag("progress-$run")) {
        Row(
            Modifier.testTag("chat-run-$run")
                .clickable(role = Role.Button, onClickLabel = action, onClick = open)
                .heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(AiIcons.AutoAwesome, null, Modifier.size(20.dp), tint = accent)
            if (acknowledge) {
                Text(stringResource(R.string.reply_taking_time), Modifier.weight(1f, fill = false).testTag("ack-$run"),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                val phase = rememberInfiniteTransition(label = "reply").animateFloat(
                    initialValue = 0f, targetValue = 1f,
                    animationSpec = infiniteRepeatable(tween(1150, easing = LinearEasing)), label = "dots",
                )
                Canvas(Modifier.size(32.dp, 20.dp).semantics { contentDescription = status }) {
                    repeat(3) { i ->
                        val pulse = (1f - cos((phase.value - i * .16f) * (2 * PI).toFloat())) / 2f
                        drawCircle(accent, 3.dp.toPx(),
                            Offset((5 + i * 11).dp.toPx(), center.y - 3.dp.toPx() * pulse),
                            alpha = .32f + .68f * pulse)
                    }
                }
            }
            Icon(AiIcons.ChevronRight, null, Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
