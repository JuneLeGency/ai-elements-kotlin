package dev.ai.elements.demo.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.Dp
import dev.ai.elements.demo.BranchOptions
import dev.ai.elements.demo.ParallelRole
import dev.ai.elements.demo.MAX_BRANCHES
import dev.ai.elements.demo.branchId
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
    val route = remember { runCatching { vm.runtime.parallelRoute() }.getOrNull() }
    val profile = remember { vm.providers.selected }
    var busy by remember { mutableStateOf(false) }
    var prompts by remember { mutableStateOf(listOf("", "")) }
    var options by remember { mutableStateOf(List(2) { BranchOptions() }) }
    var summary by remember { mutableStateOf("") }
    var automatic by remember { mutableStateOf(false) }
    var goal by remember { mutableStateOf("") }
    val spec = remember(prompts, options, summary, automatic, goal) {
        runCatching {
            if (automatic) ParallelSpec(emptyList(), goal.trim())
            else ParallelSpec(prompts.map(String::trim), summary.trim(), options)
        }.getOrNull()
    }
    AlertDialog(
        onDismissRequest = { if (!busy) open = false },
        title = { Text(stringResource(R.string.parallel_new)) },
        text = {
            if (route == null) Text(stringResource(R.string.parallel_setup)) else
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(automatic, { automatic = !automatic }, { Text(stringResource(R.string.cost_mode)) },
                        Modifier.testTag("cost-mode"), enabled = !busy)
                    if (automatic) {
                        Text(profile.name + " · " + profile.model)
                        Text(stringResource(R.string.cost_notice), style = MaterialTheme.typography.bodySmall)
                        ParallelField("goal", stringResource(R.string.cost_goal), goal) { goal = it }
                    } else {
                        Text(stringResource(R.string.parallel_notice, profile.name, profile.model),
                            style = MaterialTheme.typography.bodySmall)
                        if (route.alternate != null) Text(stringResource(R.string.parallel_alt_hint, route.alternate),
                            style = MaterialTheme.typography.bodySmall)
                        prompts.indices.forEach { index ->
                            BranchEditor(index, prompts[index], options[index], route.alternate,
                                onText = { value -> prompts = prompts.toMutableList().apply { set(index, value) } },
                                onOptions = { value -> options = options.toMutableList().apply { set(index, value) } })
                        }
                        Row {
                            TextButton({
                                prompts = prompts + ""
                                options = options + BranchOptions()
                            }, enabled = !busy && prompts.size < MAX_BRANCHES, modifier = Modifier.testTag("parallel-add")) {
                                Text(stringResource(R.string.parallel_add))
                            }
                            if (prompts.size > 2) TextButton({
                                prompts = prompts.dropLast(1)
                                options = options.dropLast(1)
                            }, enabled = !busy, modifier = Modifier.testTag("parallel-remove")) {
                                Text(stringResource(R.string.parallel_remove))
                            }
                        }
                        ParallelField("join", stringResource(R.string.parallel_join), summary) { summary = it }
                    }
                }
        },
        confirmButton = {
            if (route != null) FilledTonalButton({
                busy = true
                vm.launchParallel(requireNotNull(spec), route.key(spec)) { ok ->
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

private fun ParallelRole.labelId() = when (this) {
    ParallelRole.GENERAL -> R.string.parallel_general
    ParallelRole.ANALYST -> R.string.parallel_analyst
    ParallelRole.REVIEWER -> R.string.parallel_reviewer
}

@Composable
private fun BranchEditor(
    index: Int, text: String, options: BranchOptions, alternate: String?,
    onText: (String) -> Unit, onOptions: (BranchOptions) -> Unit,
) {
    val tag = branchId(index)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        ParallelField(tag, stringResource(R.string.parallel_node, tag.uppercase()), text, onText)
        Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
            var expanded by remember { mutableStateOf(false) }
            Box {
                TextButton({ expanded = true }, Modifier.testTag("parallel-role-$tag")) {
                    Text(stringResource(options.role.labelId()) + " ▾")
                }
                DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
                    ParallelRole.entries.forEach { role ->
                        DropdownMenuItem(text = { Text(stringResource(role.labelId())) },
                            modifier = Modifier.testTag("parallel-role-$tag-$role"),
                            onClick = { onOptions(options.copy(role = role)); expanded = false })
                    }
                }
            }
            if (alternate != null) FilterChip(
                selected = options.alternate,
                onClick = { onOptions(options.copy(alternate = !options.alternate)) },
                label = { Text(alternate) }, modifier = Modifier.testTag("parallel-alt-$tag"),
            )
        }
        if (index > 0) Row(Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.parallel_requires), style = MaterialTheme.typography.labelMedium)
            repeat(index) { parent ->
                val checked = parent in options.parents
                FilterChip(selected = checked, onClick = {
                    onOptions(options.copy(parents = if (checked) options.parents - parent else options.parents + parent))
                }, label = { Text(branchId(parent).uppercase()) },
                    modifier = Modifier.testTag("parallel-edge-${branchId(parent)}-$tag"))
            }
        }
    }
}

@Composable
private fun DependencyMap(spec: ParallelSpec, children: Map<String, List<AgentTask>>) {
    val levels = linkedMapOf<String, Int>()
    spec.steps.forEach { step ->
        levels[step.id] = 1 + (spec.dependencies[step.id]?.maxOfOrNull { levels.getValue(it) } ?: -1)
    }
    val layers = levels.keys.groupBy { levels.getValue(it) }
    val color = MaterialTheme.colorScheme.outline
    BoxWithConstraints(Modifier.fillMaxWidth().height((levels.getValue("join") * 52 + 36).dp)
        .testTag("parallel-graph")) {
        val width = maxWidth
        fun x(id: String): Dp {
            val layer = layers.getValue(levels.getValue(id))
            return width * ((layer.indexOf(id) + 0.5f) / layer.size)
        }
        fun y(id: String) = (levels.getValue(id) * 52 + 18).dp
        Canvas(Modifier.matchParentSize()) {
            for ((id, parents) in spec.dependencies) for (p in parents) {
                val from = Offset(x(p).toPx(), y(p).toPx())
                val to = Offset(x(id).toPx(), y(id).toPx())
                val unit = (to - from) / (to - from).getDistance().coerceAtLeast(1f)
                val tip = to - unit * 17.dp.toPx()
                val wing = Offset(unit.y, -unit.x) * 3.dp.toPx()
                drawLine(color, from, tip, 1.5.dp.toPx())
                for (direction in listOf(-1f, 1f)) {
                    drawLine(color, tip, tip - unit * 6.dp.toPx() + wing * direction, 1.5.dp.toPx())
                }
            }
        }
        levels.keys.forEach { id ->
            val last = children[id]?.lastOrNull()
            val colors = MaterialTheme.colorScheme
            val fill = when {
                last?.parallelResult() != null -> colors.primary
                last?.isActive == true -> colors.primaryContainer
                last != null -> colors.errorContainer
                else -> colors.surfaceContainerHighest
            }
            Box(Modifier.offset(x(id) - 16.dp, y(id) - 16.dp).size(32.dp).background(fill, CircleShape)
                .testTag("parallel-node-$id"), contentAlignment = Alignment.Center) {
                Text(if (id == "join") "Σ" else id.uppercase(),
                    color = if (last?.parallelResult() != null) colors.onPrimary else colors.onSurface,
                    style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

@Composable
private fun ParallelField(tag: String, label: String, value: String, update: (String) -> Unit) {
    OutlinedTextField(value, { if (it.length <= 600) update(it.replace('\n', ' ').replace('\r', ' ')) },
        modifier = Modifier.fillMaxWidth().testTag("parallel-input-$tag"),
        label = { Text(label) }, singleLine = true)
}

@Composable
internal fun ParallelDetail(vm: ChatViewModel, parent: AgentTask, modifier: Modifier) {
    val journal = remember(parent.id) { vm.runtime.parallelGoal(parent.id) }
    val history by journal.children.collectAsStateWithLifecycle()
    var failed by remember(parent.id) { mutableStateOf(false) }
    LaunchedEffect(journal) {
        try {
            journal.load(parent)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failed = true
        }
    }
    val costs by journal.costPlan.collectAsStateWithLifecycle()
    val requested = remember(parent.goal, parent.agent) {
        runCatching { ParallelSpec.parse(parent.goal, parent.agent) }.getOrNull()
    }
    if (requested?.automatic == true && costs == null) {
        Text(stringResource(if (parent.isActive && !failed) R.string.cost_planning else R.string.cost_invalid), modifier)
        return
    }
    val spec = costs?.spec ?: requested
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
                Text(stringResource(R.string.parallel_progress, done, spec.steps.size), style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.testTag("parallel-count-$done"))
                if (costs?.audit == true) Text(stringResource(R.string.cost_audit), Modifier.testTag("cost-audit"))
                if (costs != null && parent.status == AgentTaskStatus.COMPLETED) {
                    Text(stringResource(R.string.cost_verified), Modifier.testTag("cost-verified"))
                }
                LinearProgressIndicator(progress = { done.toFloat() / spec.steps.size }, modifier = Modifier.fillMaxWidth())
                DependencyMap(spec, children)
                Text(stringResource(R.string.parallel_dependencies), style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.testTag("parallel-dependencies"))
            }
        }
        items(spec.steps, key = { it.id }) { step ->
            val attempts = children[step.id].orEmpty()
            val label = if (step.id == "join") stringResource(R.string.parallel_join)
                else stringResource(R.string.parallel_node, step.id.uppercase())
            val inputs = spec.dependencies[step.id].orEmpty()
            val pending = inputs.filter { children[it]?.lastOrNull()?.parallelResult() == null }
            val option = spec.assignment(step.id)
            var expanded by rememberSaveable(parent.id, step.id) { mutableStateOf(false) }
            Surface(onClick = { expanded = !expanded }, enabled = attempts.isNotEmpty(),
                shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.fillMaxWidth().testTag("parallel-step-${step.id}")) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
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
                    val attributes = buildList {
                        if (step.id != "join") add(stringResource(option.role.labelId()))
                        if (option.alternate) add(stringResource(R.string.parallel_alternate))
                        if (inputs.isNotEmpty()) add(stringResource(R.string.parallel_requires) + " " +
                            inputs.joinToString(" + ") { it.uppercase() })
                    }
                    Text(attributes.joinToString(" · "), style = MaterialTheme.typography.labelMedium)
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
                        Text(if (call.id.startsWith("local-check-")) call.name + " · " + stringResource(R.string.cost_local)
                            else call.name, fontFamily = FontFamily.Monospace)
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
