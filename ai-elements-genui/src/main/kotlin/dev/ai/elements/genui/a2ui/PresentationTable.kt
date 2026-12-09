package dev.ai.elements.genui.a2ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.ai.elements.genui.R
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

internal val PresentationTable = A2uiComponent { scope, modifier ->
    val headers = (scope.resolve("columns") as? JsonArray).orEmpty().map { cellText(it as? JsonPrimitive) }
    val rows = (scope.resolve("rows") as? JsonArray).orEmpty().filterIsInstance<JsonArray>()
    if (headers.isNotEmpty()) {
        BoxWithConstraints(modifier.fillMaxWidth()) {
            val minColumnWidth = 112.dp * maxOf(1f, LocalDensity.current.fontScale)
            val stacked = maxWidth < minColumnWidth * headers.size
            val emptyValue = stringResource(R.string.genui_table_missing)
            Column(
                Modifier.fillMaxWidth().testTag(if (stacked) "a2ui-table-stacked" else "a2ui-table-grid"),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                scope.string("title")?.takeIf(String::isNotBlank)?.let {
                    Text(it, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
                }
                if (rows.isEmpty()) {
                    Text(scope.string("emptyText") ?: stringResource(R.string.genui_table_empty))
                } else {
                    if (!stacked) TableHeaders(headers)
                    rows.forEachIndexed { index, row ->
                        if (index != 0 || !stacked) HorizontalDivider()
                        val values = headers.indices.map { cellText(row.getOrNull(it) as? JsonPrimitive).ifEmpty { emptyValue } }
                        if (stacked) StackedTableRow(headers, values) else GridTableRow(headers, values)
                    }
                }
            }
        }
    }
}

private fun cellText(cell: JsonPrimitive?): String = cell?.contentOrNull.orEmpty()

@Composable
private fun TableHeaders(headers: List<String>) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        headers.forEach { header ->
            Text(header, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun GridTableRow(headers: List<String>, values: List<String>) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        values.forEachIndexed { i, value ->
            val header = headers[i]
            val label = stringResource(R.string.genui_table_cell, header, value)
            Text(
                value,
                Modifier.weight(1f).semantics { if (header.isNotBlank()) contentDescription = label },
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun StackedTableRow(headers: List<String>, values: List<String>) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        values.forEachIndexed { i, value ->
            val header = headers[i]
            if (header.isNotBlank()) Text(header, style = MaterialTheme.typography.labelMedium)
            Text(value, style = MaterialTheme.typography.bodyMedium)
        }
    }
}
