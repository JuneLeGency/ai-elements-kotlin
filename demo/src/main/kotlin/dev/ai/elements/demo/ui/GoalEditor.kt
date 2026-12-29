package dev.ai.elements.demo.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.demo.ChatViewModel
import dev.ai.elements.demo.GoalDraft
import dev.ai.elements.demo.R
import dev.ai.elements.demo.TaskReport
import dev.ai.elements.demo.investigates
import dev.ai.elements.demo.isDependentGoal
import dev.ai.elements.demo.isDraftStage
import dev.ai.elements.demo.isFinalStage
import dev.ai.elements.demo.maskText
import dev.ai.elements.ui.icons.AiIcons
import dev.ai.elements.harness.runtime.AgentTask
import java.net.URI
import java.text.DateFormat
import java.util.Date

private enum class GoalMode(val title: Int, val tag: String, val hint: Int) {
    SUMMARY(R.string.goal_summary_mode, "goal-summary", R.string.goal_after_help),
    COMPARE(R.string.goal_compare_mode, "goal-investigate", R.string.goal_investigate),
    STAGES(R.string.goal_stages_mode, "stage-enable", R.string.stage_enable),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GoalSelection(vm: ChatViewModel, draft: GoalDraft, current: List<AgentTask>) = key(draft.nonce) {
    val repairing = draft.repairOf != null
    val reports by vm.automation.reports.collectAsStateWithLifecycle()
    val receipts = remember(reports, draft.conversation) {
        reports.filter { it.conversationId == draft.conversation && it.status == AgentTaskStatus.COMPLETED }
            .associateBy { it.taskId to it.runId }
    }
    var mode by rememberSaveable { mutableStateOf(when {
        draft.investigate -> GoalMode.COMPARE
        draft.staged -> GoalMode.STAGES
        else -> GoalMode.SUMMARY
    }) }
    val input = rememberTextFieldState(draft.text)
    val text = input.text.toString()
    var allSources by rememberSaveable { mutableStateOf(repairing || draft.selected.isEmpty()) }
    var selected by rememberSaveable { mutableStateOf(draft.selected) }
    var review by rememberSaveable { mutableStateOf(draft.review) }
    var tomorrow by rememberSaveable { mutableStateOf(draft.tomorrow) }
    var loop by rememberSaveable { mutableStateOf(false) }
    var extra by rememberSaveable { mutableStateOf(false) }
    var recover by rememberSaveable { mutableStateOf(false) }
    var useNote by rememberSaveable { mutableStateOf(false) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    val investigate = mode == GoalMode.COMPARE
    val staged = mode == GoalMode.STAGES
    val timed = staged || (investigate && !review)
    val canCompare = !repairing && vm.runtime.canInvestigate(false)
    val canUseNote = !investigate && vm.runtime.canUseGoalNote()
    val canRecover = !repairing && mode == GoalMode.SUMMARY && !review && !useNote
    val live = current.filter { it.conversationId == draft.conversation }.associateBy { it.id to it.runId }
    fun valid(task: AgentTask) = (task.id to task.runId) in live && vm.runtime.coordinates(task)
    val slots = if (repairing) draft.slots(selected) else emptyList()
    val limit = when {
        repairing -> slots.size
        investigate -> 2
        else -> 4
    }
    val ready = selected.isNotEmpty() && selected.size <= limit && draft.resolve(selected) != null &&
        (!investigate || selected.size == 2 && vm.runtime.canInvestigate(extra)) &&
        draft.candidates.filter { it.id in selected }.all(::valid)
    val colors = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    TaskSheet(
        title = stringResource(if (repairing) R.string.stage_repair else R.string.goal_editor_title),
        closeTag = "goal-close", onClose = vm::dismissGoal, tag = "goal-editor",
    ) {
        val focus = LocalFocusManager.current
        val prompt = stringResource(R.string.goal_after_prompt)
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())
            .testTag("goal-selection").padding(horizontal = 20.dp)) {
            val error = text.trim().length > 2000
            BasicTextField(
                state = input,
                textStyle = typography.bodyLarge.copy(color = colors.onSurface),
                cursorBrush = SolidColor(colors.primary), lineLimits = TextFieldLineLimits.MultiLine(2, 5),
                modifier = Modifier.fillMaxWidth().padding(top = 10.dp).testTag("goal-instruction").semantics { contentDescription = prompt }
                    .background(colors.surfaceContainerLow, RoundedCornerShape(18.dp))
                    .padding(16.dp),
                decorator = { field ->
                    Box {
                        if (text.isEmpty()) Text(prompt,
                            style = typography.bodyLarge, color = colors.onSurfaceVariant)
                        field()
                    }
                },
            )
            if (error) Text("${text.trim().length} / 2000", color = colors.error, style = typography.labelMedium)
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth().selectableGroup().background(colors.surfaceContainer, RoundedCornerShape(16.dp))
                .padding(4.dp)) {
                GoalMode.entries.filter { it != GoalMode.COMPARE || canCompare || investigate }.forEach { choice ->
                    val active = mode == choice
                    val shape = RoundedCornerShape(12.dp)
                    Box(Modifier.weight(1f).clip(shape)
                        .background(if (active) colors.surfaceContainerLowest else Color.Transparent)
                        .testTag(choice.tag).selectable(active, role = Role.RadioButton) {
                            focus.clearFocus()
                            if (mode != choice) {
                                mode = choice
                                tomorrow = false
                                loop = false
                                extra = false
                                recover = false
                                if (choice == GoalMode.COMPARE) useNote = false
                            }
                        }.heightIn(min = 44.dp).padding(horizontal = 4.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center) {
                        Text(stringResource(choice.title), style = typography.labelLarge,
                            textAlign = TextAlign.Center, fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                            color = if (active) colors.primary else colors.onSurfaceVariant)
                    }
                }
            }
            Text(stringResource(mode.hint), Modifier.padding(start = 3.dp, top = 8.dp),
                style = typography.bodySmall, color = colors.onSurfaceVariant)
            Row(Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.goal_sources), Modifier.weight(1f).semantics { heading() },
                    style = typography.titleSmall, fontWeight = FontWeight.SemiBold)
                if (!repairing && draft.selected.isNotEmpty() && draft.candidates.size > draft.selected.size) {
                    TextButton(onClick = { allSources = !allSources }, enabled = selected.isNotEmpty(), modifier = Modifier.testTag("goal-all")) {
                        Text(stringResource(if (allSources) R.string.goal_collapse else R.string.goal_view_all))
                    }
                }
                Text("${selected.size} / $limit", Modifier.testTag("goal-count"),
                    style = typography.labelLarge, color = if (selected.size > limit) colors.error else colors.primary)
            }
            draft.repairCount?.let {
                Text(stringResource(R.string.stage_repair_detail, draft.selected.size, it),
                    Modifier.testTag("stage-repair-info").padding(bottom = 8.dp),
                    color = colors.primary, style = typography.bodySmall)
            }
            val ordered = when {
                repairing -> slots.filterNotNull() + draft.candidates.filterNot { it.id in selected }
                allSources -> draft.candidates
                else -> draft.candidates.filter { it.id in selected }
            }
            for (task in ordered) key(task.id, task.runId) {
                val checked = task.id in selected
                val retained = repairing && task.id in draft.selected
                val position = slots.indexOfFirst { it?.id == task.id }
                GoalSourceRow(live[task.id to task.runId] ?: task, receipts[task.id to task.runId], valid(task), retained, checked,
                    checked || selected.size < limit, position) {
                    focus.clearFocus()
                    selected = if (it) selected + task.id else selected - task.id
                    if (!it) allSources = true
                }
            }
            Spacer(Modifier.height(6.dp))
            if (timed) GoalSwitch(AiIcons.Schedule, "stage-tomorrow",
                if (investigate && !loop) R.string.compare_tomorrow else R.string.stage_tomorrow, tomorrow) { tomorrow = it }
            if (staged || investigate) GoalSwitch(AiIcons.CheckCircle, "goal-loop", R.string.goal_independent, loop,
                if (investigate) R.string.compare_loop else R.string.goal_verify_loop) { loop = it }
            if (!investigate) GoalSwitch(AiIcons.PanTool, "goal-review", R.string.goal_hold, review) {
                review = it
                recover = false
            }
            if (investigate || canRecover || canUseNote || useNote) {
                val activeOptions = extra || recover || useNote || (investigate && review)
                if (!activeOptions) {
                    Surface(onClick = { expanded = !expanded }, color = Color.Transparent,
                        modifier = Modifier.testTag("goal-advanced").fillMaxWidth()) {
                        Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(DemoIcons.Tune, null, Modifier.size(20.dp), tint = colors.onSurfaceVariant)
                            Text(stringResource(R.string.goal_more), Modifier.weight(1f).padding(start = 12.dp),
                                style = typography.bodyMedium)
                            Icon(if (expanded) AiIcons.KeyboardArrowDown else AiIcons.ChevronRight, null,
                                tint = colors.onSurfaceVariant)
                        }
                    }
                }
                if (expanded || activeOptions) {
                    if (investigate) {
                        GoalSwitch(AiIcons.PanTool, "goal-review", R.string.goal_hold, review) {
                            review = it
                            if (it) tomorrow = false
                        }
                        if (extra || vm.runtime.canInvestigate(true)) GoalSwitch(AiIcons.Search,
                            "goal-extra", R.string.goal_extra_short, extra, R.string.goal_extra) { extra = it }
                    }
                    if (canUseNote || useNote) GoalSwitch(AiIcons.Memory, "goal-note",
                        R.string.goal_note_short, useNote, R.string.goal_memory_opt) {
                        useNote = it
                        recover = false
                    }
                    if (canRecover) GoalSwitch(AiIcons.Refresh, "goal-recover", R.string.goal_retry_short,
                        recover, R.string.recover_join) { recover = it }
                }
            }
        }
        HorizontalDivider(color = colors.outlineVariant.copy(alpha = .55f))
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = { vm.confirmGoal(draft, selected, text, review, staged,
                if (timed && tomorrow) vm.nextReviewTime() else 0L, (staged || investigate) && loop, useNote,
                recover && canRecover, investigate, investigate && extra) },
                enabled = ready && text.trim().length in 1..2000,
                modifier = Modifier.weight(1f).heightIn(min = 52.dp).testTag("goal-commit")) {
                Icon(if (timed && tomorrow) AiIcons.Schedule else AiIcons.PlayArrow, null, Modifier.size(19.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(if (repairing) R.string.stage_repair else R.string.goal_after_start),
                    style = typography.titleSmall)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TaskSheet(
    title: String, closeTag: String, onClose: () -> Unit, tag: String,
    action: (@Composable () -> Unit)? = null, content: @Composable ColumnScope.() -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded)),
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp),
        dragHandle = null,
    ) {
        Column(Modifier.fillMaxWidth().testTag(tag)) {
            Box(Modifier.align(Alignment.CenterHorizontally).padding(top = 10.dp, bottom = 3.dp)
                .size(34.dp, 4.dp).background(MaterialTheme.colorScheme.outlineVariant, CircleShape))
            Row(Modifier.fillMaxWidth().padding(start = 22.dp, end = 10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(title, modifier = Modifier.weight(1f).semantics { heading() },
                    style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                action?.invoke()
                IconButton(onClose, Modifier.testTag(closeTag)) {
                    Icon(AiIcons.Close, stringResource(R.string.cancel), Modifier.size(21.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            content()
        }
    }
}

@Composable
private fun GoalSwitch(
    icon: ImageVector, tag: String, title: Int, checked: Boolean, detail: Int? = null, toggle: (Boolean) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val focus = LocalFocusManager.current
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).testTag(tag)
        .toggleable(checked, role = Role.Switch) { focus.clearFocus(); toggle(it) }
        .heightIn(min = 52.dp).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(20.dp), tint = if (checked) colors.primary else colors.onSurfaceVariant)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(stringResource(title), style = MaterialTheme.typography.bodyMedium)
            if (detail != null) Text(stringResource(detail), style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant)
        }
        Switch(checked, onCheckedChange = null)
    }
}

// Compact only the visual preview. The delivered message and its source links stay intact.
internal fun goalPreview(value: String, hosts: List<String>): String {
    var clean = maskText(value).replace(Regex("""\[([^\]\n]+)]\(https?://[^)\n]+\)"""), "$1")
    for (host in hosts.distinct().filter { it.isNotBlank() }.take(6)) {
        val link = """(?:https?://)?${Regex.escape(host)}(?:/[^\s)）、，。]*)?"""
        clean = clean.replace(Regex("""[（(]\s*(?:来自\s*)?$link\s*[)）]""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""https?://${Regex.escape(host)}/[^\s)）、，。]*""", RegexOption.IGNORE_CASE), host)
    }
    return plainPreview(reportProse(clean)).ifBlank { maskText(value) }
}

internal fun TaskReport.sourceHosts(): List<String> = sources.mapNotNull {
    runCatching { URI(it.url).host }.getOrNull()
}

@Composable
private fun GoalSourceRow(
    task: AgentTask, report: TaskReport?, valid: Boolean, locked: Boolean, checked: Boolean,
    available: Boolean, position: Int, toggle: (Boolean) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val enabled = !locked && available && (checked || valid)
    val accent = if (valid) colors.primary else colors.error
    val fill by animateColorAsState(if (checked) accent.copy(alpha = .075f) else colors.surface, label = "source")
    val line by animateColorAsState(if (checked) accent.copy(alpha = .56f) else colors.outlineVariant, label = "line")
    val hosts = remember(report) { report?.sourceHosts().orEmpty() }
    val host = hosts.firstOrNull()
    val time = remember(task.createdAt) {
        val date = Date(task.createdAt)
        if (android.text.format.DateUtils.isToday(task.createdAt)) DateFormat.getTimeInstance(DateFormat.SHORT).format(date)
        else DateFormat.getDateInstance(DateFormat.SHORT).format(date)
    }
    val outline = RoundedCornerShape(17.dp)
    Row(Modifier.fillMaxWidth().padding(bottom = 9.dp).clip(outline).background(fill)
        .border(1.dp, line, outline).testTag("goal-source-${task.id}")
        .toggleable(checked, enabled = enabled, role = Role.Checkbox, onValueChange = toggle)
        .heightIn(min = 72.dp).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        val fromGuide = task.messages.lastOrNull()?.parts?.filterIsInstance<ToolPart>()
            ?.singleOrNull()?.name == "search_knowledge"
        val symbol = when {
            !valid -> AiIcons.ErrorOutline
            task.isDependentGoal -> AiIcons.AccountTree
            fromGuide -> AiIcons.MenuBook
            host != null -> AiIcons.Language
            task.isActive -> AiIcons.Schedule
            else -> AiIcons.Description
        }
        Box(Modifier.size(36.dp).background(if (checked) colors.surface else colors.surfaceContainerLow,
            CircleShape), contentAlignment = Alignment.Center) {
            Icon(symbol, null, Modifier.size(20.dp), tint = if (checked) accent else colors.onSurfaceVariant)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            val title = remember(valid, report, task.goal) {
                if (valid) goalPreview(report?.summary.orEmpty().ifBlank { task.goal }, hosts) else maskText(task.goal)
            }
            val prefix = if (position < 0) "" else "${position + 1}. "
            Text(prefix + maskText(title).replace('\n', ' ').replace("`", ""), maxLines = 2,
                overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium, color = colors.onSurface.copy(alpha = if (available) 1f else .55f))
            val label = when {
                !valid -> stringResource(R.string.personal_task_changed)
                task.isFinalStage -> stringResource(R.string.goal_independent)
                fromGuide -> stringResource(R.string.evidence_guide)
                task.investigates -> stringResource(R.string.goal_checking)
                task.isDraftStage -> stringResource(R.string.stage_draft)
                else -> host ?: stringResource(statusLabel(task.status))
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(label, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall, color = if (valid) colors.onSurfaceVariant else colors.error)
                if (valid) Text("·  $time", maxLines = 1, style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant)
            }
        }
        ChoiceMark(checked, locked, valid, available)
    }
}

@Composable
internal fun ChoiceMark(checked: Boolean, locked: Boolean = false, valid: Boolean = true, available: Boolean = true) {
    val colors = MaterialTheme.colorScheme
    val accent = if (valid) colors.primary else colors.error
    val mark = if (checked) Modifier.background(accent, CircleShape)
        else Modifier.border(1.5.dp, colors.outline.copy(alpha = if (available) .7f else .28f), CircleShape)
    Box(Modifier.size(23.dp).then(mark), contentAlignment = Alignment.Center) {
        if (checked) Icon(if (locked) DemoIcons.Lock else AiIcons.Check,
            if (locked) stringResource(R.string.goal_retained) else null,
            Modifier.size(16.dp), tint = if (valid) colors.onPrimary else colors.onError)
    }
}
