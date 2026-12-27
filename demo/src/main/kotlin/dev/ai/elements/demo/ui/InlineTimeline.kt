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
import dev.ai.elements.core.model.Role
import dev.ai.elements.demo.R
import dev.ai.elements.demo.forHistoryDisplay
import dev.ai.elements.demo.stepSummaries
import dev.ai.elements.ui.chat.*

/** A navigation index for the current multi-tool inline turn. Never create a background task. */
internal fun inlineTimeline(owner: String, state: ChatState): ConversationReport? {
    val message = state.messages.lastOrNull()?.takeIf { it.role == Role.ASSISTANT } ?: return null
    val steps = message.stepSummaries()
    if (steps.size < 2 || message.id.isBlank()) return null
    val status = when (AgentProgress.of(state)?.phase) {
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
            modifier = Modifier.testTag("inline-timeline"), onInspect = { selected = it })
        selected?.let { tool ->
            val snapshot = remember(owner, message, title, status) {
                AgentTaskView(id, owner, id, title, message.createdAt, status,
                    messages = listOf(message)).forHistoryDisplay()
            }
            Dialog(onDismissRequest = { selected = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
                Surface(Modifier.fillMaxSize()) {
                    Column {
                        TextButton(onClick = { selected = null }, modifier = Modifier.testTag("close-inline-timeline")) {
                            Text(stringResource(R.string.close))
                        }
                        if (tool.isEmpty()) AgentRunProgress(snapshot, Modifier.weight(1f))
                        else AgentToolInspection(snapshot, tool, Modifier.weight(1f))
                    }
                }
            }
        }
    }
}
