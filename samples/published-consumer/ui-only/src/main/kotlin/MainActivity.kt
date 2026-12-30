package dev.ai.elements.samples.uionly

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.AgentTaskView
import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.ui.chat.AgentTaskCard
import dev.ai.elements.ui.chat.AsyncReply
import dev.ai.elements.ui.chat.AgentTimeline
import dev.ai.elements.ui.chat.AgentTimelineStep
import dev.ai.elements.ui.chat.AgentToolInspection
import dev.ai.elements.ui.chat.LocalToolResultActions
import dev.ai.elements.ui.chat.ConversationReportNavigator
import dev.ai.elements.ui.chat.LocalConversationReportNavigator
import dev.ai.elements.ui.chat.LocalConversationAlignment
import dev.ai.elements.ui.chat.LocalApprovalTextArgument
import androidx.compose.ui.Alignment
import dev.ai.elements.ui.chat.ToolResultAction
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import dev.ai.elements.ui.chat.AgentRunTranscript
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.model.ToolState
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import dev.ai.elements.ui.chat.ConversationReport
import dev.ai.elements.ui.chat.LocalConversationReports
import kotlinx.coroutines.launch
import androidx.compose.runtime.setValue
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.ui.chat.Chat
import dev.ai.elements.ui.chat.rememberChat
import dev.ai.elements.ui.theme.AiElementsTheme
import dev.ai.elements.ui.theme.AiElementSlot
import dev.ai.elements.ui.theme.AiElementStyles
import dev.ai.elements.ui.theme.ProvideAiElementStyle
import kotlinx.coroutines.flow.flowOf

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            AiElementsTheme {
                val chat = rememberChat { ChatBackend { flowOf(ChatEvent.TextDelta("answer", "Published library works"), ChatEvent.Finish) } }
                // The app supplies a task from its own storage. No harness or provider is installed.
                var expanded by remember { mutableStateOf(false) }
                var call by remember { mutableStateOf<String?>(null) }
                var task by remember {
                    mutableStateOf(AgentTaskView(
                        id = "report", conversationId = "local", runId = "run",
                        goal = "Offline report", createdAt = 0, status = AgentTaskStatus.COMPLETED, unread = true,
                        messages = listOf(Message("reply", Role.ASSISTANT, listOf(
                            ToolPart("step", "read_note", ToolState.OUTPUT_AVAILABLE, "{}", "Offline result"),
                        ))),
                    ))
                }
                val draft = remember {
                    dev.ai.elements.ui.chat.InputDraft(dev.ai.elements.core.chat.InputRequest(
                        id = "caption", message = "Caption",
                        schema = kotlinx.serialization.json.Json.parseToJsonElement(
                            """{"type":"object","properties":{"caption":{"type":"string"}}}"""
                        ) as kotlinx.serialization.json.JsonObject,
                    ))
                }
                Column {
                    var references by remember {
                        mutableStateOf(listOf(dev.ai.elements.ui.chat.PromptReference("note", "Draft note")))
                    }
                    dev.ai.elements.ui.chat.PromptReferences(references,
                        onPreview = { expanded = true }, onRemove = { id -> references = references.filterNot { it.id == id } })
                    if (!expanded) dev.ai.elements.ui.chat.InputDraftCard(draft, onRespond = { expanded = true })
                    // Apply one visual role locally. The chat below still uses its original theme.
                    val card = AiElementStyles.mist()[AiElementSlot.Task]
                    if (task.isActive) dev.ai.elements.ui.chat.PendingReply(
                        task.runId, acknowledgement = "I’ll post the result here.", onOpen = { expanded = true },
                    ) else if (!expanded) AsyncReply("The note is available offline.", "View steps", onOpen = {
                        task = task.copy(unread = false)
                        expanded = true
                    }) else ProvideAiElementStyle(AiElementStyles.Plain.withSurface(AiElementSlot.Task, card)) {
                        AgentTaskCard(task, onOpen = {
                            task = task.copy(unread = false)
                            expanded = !expanded
                        })
                    }
                    val navigation = remember { ConversationReportNavigator() }
                    val scope = rememberCoroutineScope()
                    val report = ConversationReport(task.runId, task.createdAt) {
                        AgentTimeline(task.runId, task.status, "One tool call", { expanded = true },
                            steps = listOf(AgentTimelineStep("step", "Read note", ToolState.OUTPUT_AVAILABLE)),
                            onInspect = { call = it })
                    }
                    val selected = call
                    if (selected != null) {
                        TextButton({ call = null }) { Text("Close step") }
                        AgentToolInspection(task, selected)
                    } else if (expanded) AgentRunTranscript(task)
                    else CompositionLocalProvider(dev.ai.elements.ui.chat.LocalToolSummary provides { part ->
                        if (part.name == "read_note") dev.ai.elements.ui.chat.ToolSummary("Read note") else null
                    }, LocalApprovalTextArgument provides { part ->
                        "text".takeIf { part.name == "write_note" && part.location == "local-note" }
                    }, LocalConversationAlignment provides Alignment.Top,
                        LocalConversationReportNavigator provides navigation,
                        LocalConversationReports provides listOf(report),
                        LocalToolResultActions provides mapOf(
                            "read_note" to ToolResultAction { TextButton({ expanded = true }) { Text("View report") } },
                        ),
                    ) {
                        Chat(chat, toolbar = {
                            TextButton({ scope.launch { navigation.reveal(task.runId) } }) { Text("Locate report") }
                        })
                    }
                }
            }
        }
    }
}
