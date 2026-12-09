package dev.ai.elements.genui.a2ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.material3.TextButton
import dev.ai.elements.genui.R
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import java.text.NumberFormat
import kotlin.math.abs

internal val PresentationTrend = A2uiComponent { scope, modifier ->
    val source = scope.resolve("values")
    val values = remember(source) {
        (source as? JsonArray).orEmpty().map {
            (it as? JsonPrimitive)?.takeUnless(JsonPrimitive::isString)?.doubleOrNull?.takeIf(Double::isFinite)
        }
    }
    val observed = remember(values) { values.filterNotNull() }
    val title = scope.string("title")
    val summary = scope.string("summary")
    val unit = scope.string("unit").orEmpty()
    val labels = scope.stringList("labels")
    val formatter = remember { NumberFormat.getNumberInstance().apply { maximumFractionDigits = 8 } }
    fun display(value: Double): String = listOf(formatter.format(value), unit).filter(String::isNotBlank).joinToString(" ")
    var showValues by rememberSaveable(scope.id) { mutableStateOf(false) }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        title?.takeIf(String::isNotBlank)?.let {
            Text(it, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
        }
        if (observed.isEmpty()) {
            Text(scope.string("emptyText") ?: stringResource(R.string.genui_trend_empty))
        } else {
            val low = observed.min()
            val high = observed.max()
            val latest = display(observed.last())
            val description = stringResource(R.string.genui_trend_summary, latest, display(low), display(high))
            val color = MaterialTheme.colorScheme.primary
            val guide = MaterialTheme.colorScheme.outlineVariant
            // Divide extremes before subtracting so a valid finite series cannot overflow.
            val normalized = remember(values, low, high) {
                val scale = maxOf(abs(low), abs(high), 1.0)
                val bottom = low / scale
                val span = high / scale - bottom
                values.map { value -> value?.let { if (span == 0.0) 0.5f else ((it / scale - bottom) / span).toFloat().coerceIn(0f, 1f) } }
            }
            Canvas(
                Modifier.fillMaxWidth().height(92.dp).testTag("a2ui-trend-plot")
                    .semantics { contentDescription = description },
            ) {
                val inset = 4.dp.toPx()
                val line = Path()
                val plotWidth = (size.width - 2 * inset).coerceAtLeast(0f)
                val plotHeight = (size.height - 2 * inset).coerceAtLeast(0f)
                for (ratio in listOf(0f, 0.5f, 1f)) {
                    val y = inset + plotHeight * ratio
                    drawLine(guide, Offset(inset, y), Offset(inset + plotWidth, y))
                }
                var continuing = false
                normalized.forEachIndexed { index, fraction ->
                    if (fraction == null) {
                        continuing = false
                    } else {
                        val x = if (values.size == 1) size.width / 2f else inset + plotWidth * index / values.lastIndex
                        val y = inset + plotHeight * (1f - fraction)
                        if (continuing) line.lineTo(x, y) else line.moveTo(x, y)
                        if (!continuing && normalized.getOrNull(index + 1) == null) {
                            drawCircle(color, radius = 3.dp.toPx(), center = Offset(x, y))
                        }
                        continuing = true
                    }
                }
                drawPath(line, color, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round))
            }
            Text(latest, style = MaterialTheme.typography.titleSmall)
            summary?.takeIf(String::isNotBlank)?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            TextButton(onClick = { showValues = !showValues }) {
                Text(stringResource(if (showValues) R.string.genui_trend_hide_values else R.string.genui_trend_show_values))
            }
            if (showValues) {
                values.forEachIndexed { i, value ->
                    val label = labels.getOrNull(i)?.takeIf(String::isNotBlank)
                        ?: stringResource(R.string.genui_trend_observation, i + 1)
                    val formatted = value?.let(::display) ?: stringResource(R.string.genui_table_missing)
                    Text(stringResource(R.string.genui_table_cell, label, formatted), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}
