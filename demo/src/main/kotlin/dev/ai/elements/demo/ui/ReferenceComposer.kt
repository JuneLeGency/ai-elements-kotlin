package dev.ai.elements.demo.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.ai.elements.core.chat.ChatState
import dev.ai.elements.harness.runtime.TaskDependency
import dev.ai.elements.core.model.*
import dev.ai.elements.demo.*
import dev.ai.elements.demo.R
import dev.ai.elements.ui.chat.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*

/** An explicit, short-lived draft, scoped to a single chat and recipient. */
internal class ReferenceDraft(val catalog: ReferenceCatalog) {
    var selected by mutableStateOf(listOf<DraftReference>())
    var picker by mutableStateOf(false)
    var preview by mutableStateOf<DraftReference?>(null)
    var wanted by mutableStateOf<ReferenceKey?>(null)
    var busy by mutableStateOf(false)
    var error by mutableStateOf(false)
    fun pick(key: ReferenceKey? = null) {
        if (busy) return
        wanted = key
        error = false
        picker = true
    }
    fun close() { picker = false; wanted = null; preview = null }
    fun remove(id: String) {
        if (!busy) { selected = selected.filterNot { it.id == id }; error = false }
    }
}

// The task dialog and chat are siblings. Expose only the currently mounted composer.
internal val LocalChatComposer = staticCompositionLocalOf<MutableState<ReferenceDraft?>?> { null }

@Composable
internal fun BindChatComposer(draft: ReferenceDraft?) {
    val slot = LocalChatComposer.current ?: return
    DisposableEffect(slot, draft) {
        slot.value = draft
        onDispose { if (slot.value === draft) slot.value = null }
    }
}

internal val LocalReferenceDraft = staticCompositionLocalOf<ReferenceDraft?> { null }

@Composable
internal fun ReferenceControls(draft: ReferenceDraft, provider: String) {
    if (draft.error) Text(stringResource(R.string.ref_error), Modifier.padding(horizontal = 16.dp),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    if (draft.selected.isNotEmpty()) {
        Row(Modifier.widthIn(max = 840.dp).fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text(stringResource(R.string.ref_title) + " ${draft.selected.size}/$MAX_REFERENCES",
                modifier = Modifier.widthIn(max = 98.dp), maxLines = 2, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            PromptReferences(draft.selected.map { PromptReference(it.id, it.title) },
                onPreview = { id -> if (!draft.busy) draft.preview = draft.selected.singleOrNull { it.id == id } },
                onRemove = draft::remove, modifier = Modifier.weight(1f).padding(start = 8.dp))
        }
    }
    if (draft.picker) ReferencePicker(draft)
    draft.preview?.let { item ->
        val existing = draft.selected.singleOrNull { it.key == item.key }
        AlertDialog(onDismissRequest = draft::close,
            title = { Text(item.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(provider + " · " + stringResource(R.string.ref_notice), style = MaterialTheme.typography.bodySmall)
                    Text(item.text, Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState()).testTag("ref-excerpt"))
                    if (existing == null && draft.selected.size >= MAX_REFERENCES) Text(stringResource(R.string.ref_limit))
                }
            }, confirmButton = {
                TextButton(onClick = {
                    if (existing != null) draft.remove(existing.id)
                    else if (draft.selected.size < MAX_REFERENCES) draft.selected = draft.selected + item
                    draft.close()
                }, enabled = existing != null || draft.selected.size < MAX_REFERENCES,
                    modifier = Modifier.testTag("ref-confirm")) {
                    Text(stringResource(if (existing == null) R.string.ref_use else R.string.ref_remove))
                }
            }, dismissButton = {
                TextButton(onClick = draft::close) { Text(stringResource(R.string.close)) }
            })
    }
}

@Composable
private fun ReferencePicker(draft: ReferenceDraft) {
    var kind by remember { mutableStateOf(ReferenceKind.MESSAGE) }
    var list by remember { mutableStateOf<List<DraftReference>?>(null) }
    var loading by remember { mutableStateOf(false) }
    val wanted = draft.wanted
    LaunchedEffect(wanted) {
        try {
            if (wanted == null) {
                list = withContext(Dispatchers.Default) { draft.catalog.candidates() }
            } else {
                loading = true
                val item = if (wanted.kind == ReferenceKind.FILE) checkNotNull(draft.catalog.selectedFile(wanted))
                else (list ?: withContext(Dispatchers.Default) { draft.catalog.candidates() }).single { it.key == wanted }
                draft.preview = draft.catalog.preview(item)
                draft.picker = false
                draft.wanted = null
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { draft.error = true; draft.close() }
    }
    if (loading) return
    AlertDialog(onDismissRequest = draft::close, title = { Text(stringResource(R.string.ref_add)) },
        modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth().padding(horizontal = 12.dp),
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
        text = {
            Column {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ReferenceKind.entries.forEach { option ->
                        FilterChip(kind == option, { kind = option }, { Text(stringResource(option.label)) },
                            modifier = Modifier.testTag("ref-tab-${option.name}"))
                    }
                }
                val choices = list.orEmpty().filter { it.key.kind == kind }
                if (list == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                else if (choices.isEmpty()) Text(stringResource(R.string.ref_empty), Modifier.padding(vertical = 16.dp))
                else key(kind) {
                    LazyColumn(Modifier.heightIn(max = 360.dp)) {
                        itemsIndexed(choices) { i, item ->
                            Column(Modifier.fillMaxWidth().testTag("ref-item-${kind.name}-$i")
                                .clickable { draft.wanted = item.key }.padding(vertical = 12.dp)) {
                                Text(item.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (item.text.isNotBlank() && !item.title.endsWith(item.text)) Text(item.text, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            HorizontalDivider()
                        }
                    }
                }
            }
        }, confirmButton = { TextButton(onClick = draft::close) { Text(stringResource(R.string.close)) } })
}

internal fun semanticSummary(part: ToolPart, label: String): ToolSummary? {
    if (part.kind !is ToolKind.Function || part.state == ToolState.APPROVAL_REQUESTED || part.source != null && part.title != null) return null
    if (part.state == ToolState.INPUT_STREAMING || part.input.length > 16384) return ToolSummary(label)
    val args = runCatching { Json.parseToJsonElement(part.input) as? JsonObject }.getOrNull()
    fun field(key: String) = (args?.get(key) as? JsonPrimitive)?.contentOrNull?.let(::maskText)?.take(84).orEmpty()
    val detail = when (part.name) {
        "calculate" -> {
            val result = part.output?.takeIf { part.state == ToolState.OUTPUT_AVAILABLE && !part.preliminary &&
                it.length <= 48 && it.toDoubleOrNull()?.isFinite() == true }
            field("expression") + (result?.let { " = $it" } ?: "")
        }
        "web_search", "search_knowledge", GUIDE_FRAGMENTS -> field("query")
        "web_fetch" -> field("url").substringBefore('?')
        "publish_artifact" -> field("filename")
        "get_current_time" -> field("timezone")
        else -> return null
    }
    return ToolSummary(label, detail)
}

/** Keep active controls, errors, ambiguous IDs, custom media and delegations in their original rows. */
internal fun Message.indexedTools(): Boolean {
    if (role != Role.ASSISTANT || id.isBlank() || isStreaming || text.isBlank() ||
        parts.any { it is FilePart || it is DataPart }) return false
    val calls = parts.filterIsInstance<ToolPart>()
    return calls.size >= 2 && calls.distinctBy { it.id }.size == calls.size && calls.all {
        it.id.isNotBlank() && !it.isDelegation && it.state == ToolState.OUTPUT_AVAILABLE &&
            !it.preliminary && it.errorText == null && it.source == null && it.kind is ToolKind.Function
    }
}

/** Presentation only. Neither model prose nor receipt IDs grant access to a task. */
private fun ToolPart.handoffId(): String? {
    if (name != "delegate_task" || source != null || state != ToolState.OUTPUT_AVAILABLE ||
        preliminary || errorText != null) return null
    val receipt = subagent?.parts?.singleOrNull() as? TextPart ?: return null
    return receipt.id.takeIf { !receipt.isStreaming && receipt.text.isNotBlank() && output == receipt.text }
}

internal fun acknowledgedHandoffs(
    messages: List<Message>, index: Map<String, TaskDependency>,
): Map<String, TaskDependency> {
    if (index.isEmpty()) return emptyMap()
    return buildMap {
        for (message in messages) {
            if (message.role != Role.ASSISTANT || message.text.isBlank()) continue
            for (part in message.parts) {
                val id = when (part) {
                    is TextPart -> part.id.takeIf { !part.isStreaming && part.text.isNotBlank() }
                    is ToolPart -> part.handoffId()
                    else -> null
                } ?: continue
                index[id]?.let { put(id, it) }
            }
        }
    }
}

/** Render one reasoning block and one timeline without changing the controller or its model history. */
internal fun ChatState.forInlineDisplay(
    webTitle: String? = null,
    visibleReceipts: Set<String> = emptySet(),
    deliveredReceipts: Set<String> = emptySet(),
): ChatState {
    var changed = false
    val display = messages.mapIndexedNotNull { index, original ->
        // Regeneration timestamps the acknowledgement after the result. Remove only a
        // pure local receipt when the same run already has a visible delivery.
        val receipt = original.parts.singleOrNull() as? TextPart
        if (receipt != null && receipt.id in deliveredReceipts && receipt.id in visibleReceipts &&
            original.role == Role.ASSISTANT && !receipt.isStreaming && original.metadata == null &&
            original.alternatives.all { version ->
                val previous = version.parts.singleOrNull() as? TextPart
                version.role == Role.ASSISTANT && version.metadata == null &&
                    previous != null && previous.id == receipt.id && !previous.isStreaming
            }
        ) {
            changed = true
            return@mapIndexedNotNull null
        }
        val reply = if (original.role == Role.ASSISTANT && original.text.isNotBlank() && visibleReceipts.isNotEmpty()) {
            val parts = original.parts.filterNot { part ->
                part is ToolPart && part.handoffId() in visibleReceipts
            }
            if (parts.size == original.parts.size) original else {
                changed = true
                original.copy(parts = parts)
            }
        } else original
        if (reply !== original || !reply.indexedTools() || index == messages.lastIndex && isBusy) {
            if (webTitle == null || reply.role != Role.ASSISTANT || index != messages.lastIndex) return@mapIndexedNotNull reply
            val localized = reply.parts.map { part ->
                if (part is ToolPart && part.name == "web_fetch" && part.source == null &&
                    part.category == dev.ai.elements.core.model.ToolCategory.FETCH && part.title == "Read web page" &&
                    part.state == ToolState.APPROVAL_REQUESTED) part.copy(title = webTitle) else part
            }
            if (localized == reply.parts) return@mapIndexedNotNull reply
            changed = true
            return@mapIndexedNotNull reply.copy(parts = localized)
        }
        changed = true
        val thoughts = reply.parts.filterIsInstance<ReasoningPart>()
        val merged = thoughts.firstOrNull()?.copy(
            text = thoughts.joinToString("\n\n") { it.text },
            durationMs = thoughts.mapNotNull { it.durationMs }.takeIf { it.isNotEmpty() }?.sum(),
        )
        reply.copy(parts = reply.parts.mapNotNull {
            when (it) {
                is ToolPart -> null
                is ReasoningPart -> if (it === thoughts.first()) merged else null
                else -> it
            }
        })
    }
    return if (changed) copy(messages = display) else this
}
