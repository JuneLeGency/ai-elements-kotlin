package dev.ai.elements.demo.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.model.ToolState
import dev.ai.elements.demo.ChatViewModel
import dev.ai.elements.demo.ParallelSpec
import dev.ai.elements.demo.R
import dev.ai.elements.demo.parallelResult
import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.ui.R as UiR
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

@Composable
internal fun ParallelLauncher(vm: ChatViewModel) {
    var open by remember { mutableStateOf(false) }
    TextButton({ open = true }, Modifier.testTag("parallel-new")) {
        Text(stringResource(R.string.parallel_new))
    }
    if (!open) return
    val agent = remember { runCatching { vm.runtime.parallelAgent() }.getOrNull() }
    val profile = remember { vm.providers.selected }
    var busy by remember { mutableStateOf(false) }
    var a by remember { mutableStateOf("") }
    var b by remember { mutableStateOf("") }
    var summary by remember { mutableStateOf("") }
    val spec = remember(a, b, summary) { runCatching { ParallelSpec(a.trim(), b.trim(), summary.trim()) }.getOrNull() }
    AlertDialog(
        onDismissRequest = { if (!busy) open = false },
        title = { Text(stringResource(R.string.parallel_new)) },
        text = {
            if (agent == null) Text(stringResource(R.string.parallel_setup)) else
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.parallel_notice, profile.name, profile.model),
                        style = MaterialTheme.typography.bodySmall)
                    ParallelField("a", R.string.parallel_a, a) { a = it }
                    ParallelField("b", R.string.parallel_b, b) { b = it }
                    ParallelField("join", R.string.parallel_join, summary) { summary = it }
                }
        },
        confirmButton = {
            if (agent != null) FilledTonalButton({
                busy = true
                vm.launchParallel(requireNotNull(spec), agent) { ok ->
                    busy = false
                    if (ok) open = false
                }
            }, enabled = !busy && spec != null, modifier = Modifier.testTag("parallel-start")) {
                Text(stringResource(R.string.parallel_start))
            }
        },
        dismissButton = {
            TextButton({ open = false }, enabled = !busy) { Text(stringResource(R.string.cancel)) }
        },
    )
}

@Composable
private fun ParallelField(tag: String, label: Int, value: String, update: (String) -> Unit) {
    OutlinedTextField(value, { if (it.length <= 600) update(it.replace('\n', ' ').replace('\r', ' ')) },
        modifier = Modifier.fillMaxWidth().testTag("parallel-input-$tag"),
        label = { Text(stringResource(label)) }, singleLine = true)
}

@Composable
internal fun ParallelDetail(vm: ChatViewModel, parent: AgentTask, modifier: Modifier) {
    val journal = remember(parent.id) { vm.runtime.parallelGoal(parent.id) }
    val history by journal.children.collectAsStateWithLifecycle()
    var failed by remember(parent.id) { mutableStateOf(false) }
    LaunchedEffect(journal) {
        try {
            journal.load()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failed = true
        }
    }
    val spec = remember(parent.goal) { runCatching { ParallelSpec.parse(parent.goal) }.getOrNull() }
    if (failed || spec == null) {
        Text(stringResource(UiR.string.ai_run_unavailable), modifier)
        return
    }
    val children = history.orEmpty().groupBy { it.agent }
    val done = children.values.count { it.lastOrNull()?.parallelResult() != null }
    LazyColumn(modifier.testTag("parallel-detail").padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Column(Modifier.padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.parallel_progress, done), style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.testTag("parallel-count-$done"))
                LinearProgressIndicator(progress = { done / 3f }, modifier = Modifier.fillMaxWidth())
                Text(stringResource(R.string.parallel_dependencies), style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.testTag("parallel-dependencies"))
            }
        }
        items(spec.steps, key = { it.id }) { step ->
            val attempts = children[step.id].orEmpty()
            val label = when (step.id) {
                "a" -> R.string.parallel_a
                "b" -> R.string.parallel_b
                else -> R.string.parallel_join
            }
            val pending = if (step.id == "join") listOf("a", "b").filter {
                children[it]?.lastOrNull()?.parallelResult() == null
            } else emptyList()
            var expanded by rememberSaveable(parent.id, step.id) { mutableStateOf(false) }
            Surface(onClick = { expanded = !expanded }, enabled = attempts.isNotEmpty(),
                shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.fillMaxWidth().testTag("parallel-step-${step.id}")) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(label), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                        val status = attempts.lastOrNull()?.status
                        val state = when {
                            status != null -> stringResource(statusLabel(status))
                            parent.status == AgentTaskStatus.CANCELLED -> stringResource(statusLabel(parent.status))
                            pending.isNotEmpty() -> stringResource(R.string.parallel_blocked, pending.joinToString(" + ") { it.uppercase() })
                            else -> stringResource(R.string.parallel_pending)
                        }
                        val warning = status == AgentTaskStatus.INTERRUPTED || status == AgentTaskStatus.FAILED
                        Text(state, style = MaterialTheme.typography.labelMedium,
                            color = if (warning) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                    }
                    Text(step.content, style = MaterialTheme.typography.bodyMedium)
                    val calls = attempts.sumOf { it.messages.sumOf { message -> message.parts.count { p -> p is ToolPart } } }
                    if (attempts.isNotEmpty()) Text(stringResource(if (expanded) R.string.parallel_hide else R.string.parallel_show, attempts.size, calls),
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                }
            }
            if (expanded) attempts.forEachIndexed { index, row -> BranchHistory(row, index + 1) }
        }
        if (parent.status == AgentTaskStatus.COMPLETED) item {
            Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Text(stringResource(R.string.parallel_result), style = MaterialTheme.typography.labelLarge)
                    SelectionContainer {
                        Text(parent.messages.lastOrNull()?.text.orEmpty(), modifier = Modifier.testTag("parallel-final"),
                            style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
        }
    }
}

@Composable
private fun BranchHistory(row: AgentTask, index: Int) {
    Column(Modifier.fillMaxWidth().padding(12.dp).testTag("parallel-history-${row.agent}-$index"),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.parallel_attempt, index, stringResource(statusLabel(row.status))),
            style = MaterialTheme.typography.labelLarge)
        row.messages.forEach { message ->
            message.parts.filterIsInstance<ToolPart>().forEachIndexed { i, call ->
                SelectionContainer {
                    Column(Modifier.testTag("parallel-call-${row.agent}-$index-$i")) {
                        Text(call.name, fontFamily = FontFamily.Monospace)
                        val input = remember(call.input) {
                            runCatching { Json.parseToJsonElement(call.input).jsonObject["expression"]?.jsonPrimitive?.content }
                                .getOrNull() ?: call.input
                        }
                        Text(stringResource(UiR.string.ai_tool_input) + "  " + input)
                        val output = when {
                            call.state == ToolState.OUTPUT_ERROR -> call.errorText ?: stringResource(UiR.string.ai_tool_error)
                            call.state == ToolState.OUTPUT_DENIED -> stringResource(UiR.string.ai_tool_denied)
                            call.state == ToolState.OUTPUT_AVAILABLE && !call.preliminary -> call.output.orEmpty()
                            else -> stringResource(statusLabel(row.status))
                        }
                        Text(stringResource(UiR.string.ai_tool_output) + "  " + output)
                    }
                }
            }
            if (message.text.isNotBlank() && message.parts.filterIsInstance<ToolPart>().none {
                    it.output?.trim() == message.text.trim()
                } && (row.agent != "join" || row.status != AgentTaskStatus.COMPLETED)) {
                SelectionContainer { Text(message.text) }
            }
        }
    }
}
