package dev.ai.elements.samples.personalagent

import android.app.Application
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.ai.elements.core.agent.AgentTool
import dev.ai.elements.core.agent.BuiltinTools
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import dev.ai.elements.core.agent.StaticCapability
import dev.ai.elements.core.chat.ChatController
import dev.ai.elements.core.provider.mock.MockAgentBackend
import dev.ai.elements.harness.AgentHarness
import dev.ai.elements.harness.ModelBinding
import dev.ai.elements.harness.runtime.FileTaskStore
import dev.ai.elements.harness.runtime.TaskRuntime
import dev.ai.elements.ui.chat.AgentTaskDetail
import dev.ai.elements.ui.chat.AgentTaskList
import dev.ai.elements.ui.chat.PersonalAgentChat
import dev.ai.elements.ui.theme.AiElementsTheme
import kotlinx.coroutines.launch
import java.io.IOException

/** A host tool shared by both modes. Approving modifies only this sample's private data. */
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

/** This sample uses the screen's ViewModel lifetime. The Demo uses an application-scoped runtime. */
class Assistant(app: Application) : AndroidViewModel(app) {
    private val model = ModelBinding { tools, _, approver -> MockAgentBackend(tools, approver) }
    private val harness = AgentHarness(model, capabilities = { listOf(StaticCapability(tools = BuiltinTools + SaveNote(app))) })
    val chat = ChatController(harness::backend, viewModelScope)
    val runtime = TaskRuntime(viewModelScope, FileTaskStore(app.filesDir.resolve("tasks.json"))) { _, approver ->
        harness.backend(approver)
    }

    fun command(action: suspend TaskRuntime.() -> Unit) {
        viewModelScope.launch { submitSafely(action) }
    }

    suspend fun submitSafely(action: suspend TaskRuntime.() -> Unit): Boolean = try {
        runtime.action()
        true
    } catch (_: IOException) {
        false
    } catch (_: IllegalArgumentException) {
        false
    }

    init { command { restore() } }
}

@Composable
private fun FirstRun(assistant: Assistant) {
    Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Offline assistant", style = MaterialTheme.typography.headlineMedium)
        Text(
            "Try a calculation in chat, or start a task and keep talking while it waits for approval.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedButton({ assistant.chat.send("What is 12 * 8?") }) { Text("Calculate in chat") }
        OutlinedButton({
            assistant.command { submit("home", "helper", """save_note {"text":"Review the report"}""") }
        }) { Text("Save a note in the background") }
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val assistant = viewModel<Assistant>()
            val tasks by assistant.runtime.tasks.collectAsState()
            val chat by assistant.chat.state.collectAsState()
            val error by assistant.runtime.storageError.collectAsState()
            var showTasks by rememberSaveable { mutableStateOf(false) }
            var selected by rememberSaveable { mutableStateOf<String?>(null) }
            val task = tasks.find { it.id == selected }
            val back = { if (selected != null) selected = null else showTasks = false }
            BackHandler(showTasks, back)
            AiElementsTheme {
                Surface(Modifier.fillMaxSize()) {
                    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
                        val showExamples = maxHeight >= 560.dp
                        Column(Modifier.fillMaxSize()) {
                            if (error != null) TextButton({ assistant.command { restore() } }) { Text("Task storage unavailable. Retry") }
                            if (showExamples && !showTasks && tasks.isEmpty() && chat.messages.isEmpty()) FirstRun(assistant)
                            if (showTasks) TextButton(back) { Text("Back") }
                            when {
                                !showTasks -> PersonalAgentChat(
                                    assistant.chat, tasks.map { it.asView() },
                                    onDelegate = { goal -> assistant.submitSafely { submit("home", "helper", goal) } },
                                    onOpenTasks = { showTasks = true },
                                    onOpenTask = { selected = it.id; showTasks = true },
                                )
                                task == null -> AgentTaskList(tasks.asReversed().map { it.asView() }, onOpen = { selected = it.id })
                                else -> {
                                    LaunchedEffect(task.runId, task.unread) {
                                        if (task.unread) assistant.command { markRead(task.id, task.runId) }
                                    }
                                    if (task.isActive) TextButton({ assistant.command { cancel(task.id, task.runId) } }) { Text("Stop task") }
                                    AgentTaskDetail(
                                        task.asView(),
                                        onToolDecision = { id, value -> assistant.command { decide(task.id, task.runId, id, value) } },
                                        onInputResponse = { id, value -> assistant.command { answer(task.id, task.runId, id, value) } },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
