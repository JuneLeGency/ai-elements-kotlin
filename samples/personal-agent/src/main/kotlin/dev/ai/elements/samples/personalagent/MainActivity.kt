package dev.ai.elements.samples.personalagent

import android.app.Application
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.ai.elements.core.agent.AgentTool
import dev.ai.elements.core.agent.BuiltinTools
import dev.ai.elements.core.agent.Capability
import dev.ai.elements.core.agent.StaticCapability
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.ChatController
import dev.ai.elements.core.provider.mock.MockAgentBackend
import dev.ai.elements.harness.AgentHarness
import dev.ai.elements.harness.ModelBinding
import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.harness.runtime.ExecutionMode
import dev.ai.elements.harness.runtime.FileTaskStore
import dev.ai.elements.harness.runtime.TaskAgent
import dev.ai.elements.harness.runtime.TaskPolicy
import dev.ai.elements.harness.runtime.TaskRouter
import dev.ai.elements.harness.runtime.TaskRuntime
import dev.ai.elements.harness.runtime.conversationBackend
import dev.ai.elements.harness.runtime.selectedCapabilities
import dev.ai.elements.harness.runtime.runProgress
import androidx.compose.ui.platform.testTag
import dev.ai.elements.ui.chat.AgentRunProgress
import dev.ai.elements.ui.chat.AgentInbox
import dev.ai.elements.ui.chat.AgentTaskDetail
import dev.ai.elements.ui.chat.AgentTaskList
import dev.ai.elements.ui.chat.PersonalAgentChat
import dev.ai.elements.ui.theme.AiElementsTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** A host tool shared by both modes. Approving changes one private note in this sample. */
private class SaveNote(private val app: Application) : AgentTool {
    override val name = "save_note"
    override val description = "Save one short note in this app."
    override val requiresApproval = true
    override val parameters = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") { putJsonObject("text") { put("type", "string") } }
        putJsonArray("required") { add(JsonPrimitive("text")) }
    }

    override suspend fun execute(arguments: JsonObject): String {
        val text = (arguments["text"] as? JsonPrimitive)?.content
        require(!text.isNullOrBlank() && text.length <= 2000) { "Provide a note of at most 2,000 characters" }
        app.getSharedPreferences("notes", Application.MODE_PRIVATE).edit().putString("latest", text).apply()
        return "Saved the note."
    }
}

/** Replace the binding and capability factory here. The UI only sees controllers and task views. */
class Assistant(app: Application) : AndroidViewModel(app) {
    private val model = ModelBinding { tools, _, approver -> MockAgentBackend(tools, approver) }
    private val groups = mapOf<String, suspend () -> Capability>(
        "app" to { StaticCapability(tools = BuiltinTools + SaveNote(app)) },
    )
    private val harness = AgentHarness(model, capabilities = { selectedCapabilities(groups.keys, groups) })
    val runtime = TaskRuntime(
        scope = viewModelScope,
        store = FileTaskStore(app.filesDir.resolve("tasks.json")),
        policy = { TaskPolicy(allowLocalRestart = true, readOnlyTools = setOf("calculate")) },
    ) { _, approver -> harness.backend(approver) }
    val router = TaskRouter(runtime)
    private val frontDesk = AgentHarness(
        model = model,
        capabilities = {
            selectedCapabilities(groups.keys, groups) +
                router.capability("home", listOf(TaskAgent("helper", "Runs notes and calculations in the background")))
        },
    )
    var mode by mutableStateOf(ExecutionMode.INLINE)
        private set
    val chat = ChatController(
        backend = { approver ->
            router.conversationBackend(
                conversationId = "home",
                mode = { mode },
                inlineBackend = { harness.backend(approver) },
                routerBackend = { frontDesk.backend(approver) },
                backgroundAgent = "helper",
                includeInTaskContext = { it.conversationId == "home" },
            )
        },
        scope = viewModelScope,
    )

    fun selectMode(next: ExecutionMode) {
        mode = next
    }

    var notice by mutableStateOf<String?>(null)
        private set

    init { reload() }

    fun reload() = act {
        restore()
        true
    }

    suspend fun assign(goal: String): Boolean = safely {
        submit("home", "helper", goal)
        true
    }

    fun act(action: suspend TaskRuntime.() -> Boolean) {
        viewModelScope.launch { safely(action) }
    }

    private suspend fun safely(action: suspend TaskRuntime.() -> Boolean): Boolean = try {
        runtime.action().also { accepted -> notice = if (accepted) null else "The task changed. Review its current state." }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        notice = "Could not save the action. Check the task before retrying."
        false
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            AiElementsTheme { Surface(Modifier.fillMaxSize()) { AssistantScreen(viewModel()) } }
        }
    }
}

private enum class Page { CHAT, TASKS, INBOX }

@Composable
private fun AssistantScreen(assistant: Assistant) {
    val tasks by assistant.runtime.tasks.collectAsState()
    val error by assistant.runtime.storageError.collectAsState()
    var page by rememberSaveable { mutableStateOf(Page.CHAT) }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    val task = tasks.singleOrNull { it.id == selected && it.conversationId == "home" }
    var inspecting by rememberSaveable(selected) { mutableStateOf<String?>(null) }
    val back = {
        when {
            inspecting != null -> inspecting = null
            selected != null -> selected = null
            else -> page = Page.CHAT
        }
    }
    BackHandler(selected != null || page != Page.CHAT, back)
    val pages = rememberSaveableStateHolder()
    Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
        if (error != null) TextButton(assistant::reload) { Text("Retry task storage") }
        else assistant.notice?.let { Text(it, Modifier.padding(12.dp), color = MaterialTheme.colorScheme.error) }
        if (selected != null || page != Page.CHAT) TextButton(back) { Text("Back") }
        val runId = inspecting
        if (runId != null) {
            // This offline sample uses synthetic data. Apply host redaction for real content.
            val progress = task?.runProgress(runId)
            if (progress == null) Text("Run details unavailable") else AgentRunProgress(progress)
        } else if (task != null) {
            TaskScreen(assistant, task) { inspecting = it }
        } else pages.SaveableStateProvider(page.name) {
            val views = tasks.map { it.asView() }
            when (page) {
                Page.INBOX -> AgentInbox(views.asReversed(), onOpen = { selected = it.id })
                Page.TASKS -> AgentTaskList(views.asReversed(), onOpen = { selected = it.id })
                Page.CHAT -> {
                    val chat by assistant.chat.state.collectAsState()
                    val count = views.count { it.unread || it.needsAttention }
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Offline assistant", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                        TextButton({ page = Page.INBOX }) { Text("Inbox ($count)") }
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        listOf(
                            ExecutionMode.INLINE to "Inline",
                            ExecutionMode.BACKGROUND to "Background",
                            ExecutionMode.AUTO to "Auto",
                        ).forEach { (option, label) ->
                            FilterChip(
                                selected = assistant.mode == option,
                                onClick = { assistant.selectMode(option) },
                                label = { Text(label) },
                                modifier = Modifier.testTag("mode-${option.name.lowercase()}"),
                            )
                        }
                    }
                    BoxWithConstraints(Modifier.weight(1f)) {
                        val showExamples = maxHeight >= 420.dp && tasks.isEmpty() && chat.messages.isEmpty()
                        Column {
                            if (showExamples) FirstRun(assistant)
                            PersonalAgentChat(
                                assistant.chat, views, onDelegate = assistant::assign,
                                onOpenTasks = { page = Page.TASKS },
                                onOpenTask = { selected = it.id },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FirstRun(assistant: Assistant) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Start a note, then ask a question while it waits for your approval in Inbox.")
        OutlinedButton({ assistant.chat.send("What is 12 * 8?") }) { Text("Calculate in chat") }
        OutlinedButton(
            onClick = {
                assistant.act {
                    submitOnce("home", "helper", """save_note {"text":"Review the report"}""", "first-note")
                    true
                }
            },
        ) { Text("Save a note in the background") }
    }
}

@Composable
private fun TaskScreen(assistant: Assistant, task: AgentTask, inspect: (String) -> Unit) {
    val id = task.id
    val run = task.runId
    LaunchedEffect(id, run, task.unread) {
        if (task.unread) assistant.act { markRead(id, run) }
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton({ inspect(run) }, Modifier.weight(1f)) { Text("View run ${task.attempts.size}") }
            if (task.isActive) TextButton({ assistant.act { cancel(id, run) } }) { Text("Stop task") }
        }
        AgentTaskDetail(
            task.asView(),
            onToolDecision = { request, decision -> assistant.act { decide(id, run, request, decision) } },
            onInputResponse = { request, reply -> assistant.act { answer(id, run, request, reply) } },
            modifier = Modifier.weight(1f),
        )
        when {
            task.isActive || task.status == AgentTaskStatus.COMPLETED -> FollowUp(assistant, task)
            task.status == AgentTaskStatus.FAILED || task.status == AgentTaskStatus.INTERRUPTED -> {
                Text("Review completed steps before continuing.", Modifier.padding(horizontal = 12.dp))
                if (task.restartable) TextButton({ assistant.act { restart(id, run) } }) { Text("Retry last instruction") }
                if (task.followUps.isNotEmpty()) {
                    TextButton({ assistant.act { resumeFollowUps(id, run) } }) { Text("Run queued instructions only") }
                }
            }
            else -> Unit
        }
    }
}

@Composable
private fun FollowUp(assistant: Assistant, task: AgentTask) {
    var draft by rememberSaveable(task.id) { mutableStateOf("") }
    var sending by remember(task.id) { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = draft, onValueChange = { draft = it }, maxLines = 3,
            label = { Text(if (task.isActive) "Instructions for the next turn" else "Follow up") },
            modifier = Modifier.weight(1f),
        )
        TextButton(
            enabled = draft.isNotBlank() && !sending,
            onClick = {
                val text = draft
                sending = true
                assistant.act {
                    try {
                        followUp(task.id, task.runId, text.trim()).also { if (it && draft == text) draft = "" }
                    } finally {
                        sending = false
                    }
                }
            },
        ) { Text(if (task.isActive) "Queue" else "Send") }
    }
}
