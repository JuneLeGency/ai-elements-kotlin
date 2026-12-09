package dev.ai.elements.genui.a2ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.ai.elements.core.model.FilePart
import dev.ai.elements.core.model.SourcePart
import dev.ai.elements.genui.R
import dev.ai.elements.ui.chat.FileAttachment
import dev.ai.elements.ui.chat.FileLoader
import dev.ai.elements.ui.chat.LocalFileLoader
import dev.ai.elements.ui.chat.Sources
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import java.net.URI

internal val PresentationSources = A2uiComponent { scope, modifier ->
    val data = scope.resolve("sources")
    val links = remember(data) {
        (data as? JsonArray).orEmpty().filterIsInstance<JsonObject>().mapNotNull { source ->
            val url = source.str("url")?.let(::httpsUrl) ?: return@mapNotNull null
            SourcePart(id = url, url = url, title = source.str("title")?.takeIf(String::isNotBlank) ?: url)
        }.distinctBy(SourcePart::id)
    }
    if (links.isEmpty()) {
        Text(stringResource(R.string.genui_sources_empty), modifier)
    } else {
        Sources(links, modifier)
    }
}

private val previewMedia = setOf("application/pdf", "image/jpeg", "image/png", "image/gif", "image/webp")

private sealed interface AttachmentPreviewState {
    data object Idle : AttachmentPreviewState
    data object Loading : AttachmentPreviewState
    data object Failed : AttachmentPreviewState
    class Ready(val loader: FileLoader) : AttachmentPreviewState
}

internal val PresentationAttachment = A2uiComponent { card, modifier ->
    val url = card.string("url")?.let(::httpsUrl)
    val mediaType = card.string("mediaType")?.lowercase()
    val title = card.string("filename")?.substringAfterLast('/')?.substringAfterLast('\\')?.takeIf(String::isNotBlank)
    if (url == null || mediaType !in previewMedia) {
        Text(stringResource(R.string.genui_attachment_unavailable), modifier)
    } else {
        val hostLoader = LocalFileLoader.current
        val scope = rememberCoroutineScope()
        var state by remember(url, mediaType, hostLoader) { mutableStateOf<AttachmentPreviewState>(AttachmentPreviewState.Idle) }
        val name = title ?: stringResource(R.string.genui_attachment_title)
        Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when (val current = state) {
                is AttachmentPreviewState.Ready -> CompositionLocalProvider(LocalFileLoader provides current.loader) {
                    FileAttachment(FilePart(card.id, requireNotNull(mediaType), url, name))
                }
                else -> {
                    Text(name, style = MaterialTheme.typography.titleSmall)
                    if (current == AttachmentPreviewState.Failed) {
                        Text(
                            stringResource(R.string.genui_attachment_failed),
                            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            state = AttachmentPreviewState.Loading
                            scope.launch {
                                val bytes = try {
                                    hostLoader.load(url)?.takeIf { it.isNotEmpty() }
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (_: Exception) {
                                    null
                                }
                                state = if (bytes == null) AttachmentPreviewState.Failed
                                else AttachmentPreviewState.Ready(FileLoader { requested -> bytes.takeIf { requested == url } })
                            }
                        },
                        enabled = current != AttachmentPreviewState.Loading,
                        modifier = Modifier.testTag("a2ui-attachment-preview"),
                    ) {
                        Text(stringResource(when (current) {
                            AttachmentPreviewState.Loading -> R.string.genui_attachment_loading
                            AttachmentPreviewState.Failed -> R.string.genui_attachment_retry
                            else -> R.string.genui_attachment_open
                        }))
                    }
                }
            }
        }
    }
}

private fun httpsUrl(raw: String): String? {
    val uri = runCatching { URI(raw) }.getOrNull() ?: return null
    return raw.takeIf { uri.scheme.equals("https", ignoreCase = true) && uri.host != null && uri.userInfo == null }
}
