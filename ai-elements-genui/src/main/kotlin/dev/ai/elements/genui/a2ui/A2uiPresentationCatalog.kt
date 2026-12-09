package dev.ai.elements.genui.a2ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.ai.elements.genui.R
import kotlinx.coroutines.launch

/**
 * Optional A2UI v1.0 catalog for presentation components. Register it alongside [A2uiCatalog.Basic].
 * Its catalog document is hosted under [A2uiCatalog.id].
 */
val A2uiPresentationCatalog: A2uiCatalog = A2uiCatalog(
    id = "https://junelegency.github.io/ai-elements-kotlin/catalogs/presentation/v1/catalog.json",
    components = mapOf(
        "Table" to PresentationTable,
        "SourceList" to PresentationSources,
        "AttachmentPreview" to PresentationAttachment,
        "TaskProgress" to PresentationTask,
        "TaskStep" to PresentationTaskStep,
        "TrendChart" to PresentationTrend,
        "Carousel" to A2uiComponent { scope, modifier ->
            val children = scope.children("children")
            when (children.size) {
                0 -> Unit
                1 -> scope.Render(children.single(), modifier)
                else -> CarouselPages(scope, children, modifier)
            }
        },
    ),
    functions = emptyMap(),
)

@Composable
private fun CarouselPages(scope: ComponentScope, children: List<ChildRef>, modifier: Modifier) {
    val pager = rememberPagerState { children.size }
    val coroutineScope = rememberCoroutineScope()
    val current = pager.currentPage.coerceIn(children.indices)
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        HorizontalPager(
            state = pager,
            modifier = Modifier.fillMaxWidth().testTag("a2ui-carousel-pages"),
            verticalAlignment = Alignment.Top,
        ) { page ->
            scope.Render(children.getOrNull(page), Modifier.fillMaxWidth())
        }
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedButton(
                onClick = { coroutineScope.launch { pager.animateScrollToPage(current - 1) } },
                enabled = current > 0,
            ) { Text(stringResource(R.string.genui_carousel_previous)) }
            Text(
                text = stringResource(R.string.genui_carousel_position, current + 1, children.size),
                style = MaterialTheme.typography.labelMedium,
            )
            OutlinedButton(
                onClick = { coroutineScope.launch { pager.animateScrollToPage(current + 1) } },
                enabled = current < children.lastIndex,
            ) { Text(stringResource(R.string.genui_carousel_next)) }
        }
    }
}
