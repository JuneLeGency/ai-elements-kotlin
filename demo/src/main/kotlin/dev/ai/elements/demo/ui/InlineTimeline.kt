package dev.ai.elements.demo.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.AgentTaskView
import dev.ai.elements.core.chat.ChatState
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.demo.ReferenceKey
import dev.ai.elements.demo.ReferenceKind
import dev.ai.elements.demo.quotable
import dev.ai.elements.demo.R
import dev.ai.elements.demo.forHistoryDisplay
import dev.ai.elements.demo.forTranscriptDisplay
import dev.ai.elements.demo.stepSummaries
import dev.ai.elements.ui.chat.*

/** Replace only the card groups whose original reply remains addressable by the index. */
internal fun inlineTimelines(owner: String, state: ChatState): List<ConversationReport> =
    state.messages.mapIndexedNotNull { index, message ->
        if (!message.indexedTools() || index == state.messages.lastIndex && state.isBusy) return@mapIndexedNotNull null
        inlineTimeline(owner, message, state.takeIf { index == state.messages.lastIndex })
    }

private fun inlineTimeline(owner: String, message: Message, state: ChatState?): ConversationReport {
    val steps = message.stepSummaries()
    val status = if (state == null) AgentTaskStatus.COMPLETED else when (AgentProgress.of(state)?.phase) {
        AgentProgress.Phase.NEEDS_APPROVAL -> AgentTaskStatus.WAITING_APPROVAL
        AgentProgress.Phase.NEEDS_INPUT -> AgentTaskStatus.WAITING_INPUT
        AgentProgress.Phase.FAILED -> AgentTaskStatus.FAILED
        AgentProgress.Phase.DONE -> AgentTaskStatus.COMPLETED
        else -> AgentTaskStatus.RUNNING
    }
    val id = "inline-${message.id}"
    return ConversationReport(id, message.createdAt) {
        var selected by remember(owner, id) { mutableStateOf<String?>(null) }
        val title = stringResource(R.string.art_calls, steps.size)
        AgentTimeline(id, status, title, onOpen = { selected = "" }, steps = steps.timelineRows(),
            modifier = Modifier.testTag(if (state == null) "earlier-$id" else "inline-timeline"), onInspect = { selected = it })
        selected?.let { tool ->
            val snapshot = remember(owner, message, title, status, tool) {
                val run = AgentTaskView(id, owner, id, title, message.createdAt, status, messages = listOf(message))
                if (tool.isEmpty()) run.forTranscriptDisplay() else run.forHistoryDisplay()
            }
            Dialog(onDismissRequest = { selected = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
                Surface(Modifier.fillMaxSize()) {
                    Column {
                        Row {
                            TextButton(onClick = { selected = null }, modifier = Modifier.testTag("close-inline-timeline")) {
                                Text(stringResource(R.string.close))
                            }
                            val draft = LocalReferenceDraft.current
                            val part = message.parts.filterIsInstance<ToolPart>().singleOrNull { it.id == tool }
                            if (draft != null && part?.quotable() != null) {
                                TextButton(onClick = {
                                    selected = null
                                    draft.pick(ReferenceKey(ReferenceKind.TOOL, message.id, call = tool))
                                }, modifier = Modifier.testTag("quote-inline-step")) { Text(stringResource(R.string.ref_quote)) }
                            }
                        }
                        if (tool.isEmpty()) AgentRunTranscript(snapshot, Modifier.weight(1f))
                        else AgentToolInspection(snapshot, tool, Modifier.weight(1f))
                    }
                }
            }
        }
    }
}
