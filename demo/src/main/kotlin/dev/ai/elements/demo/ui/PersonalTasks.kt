package dev.ai.elements.demo.ui

import dev.ai.elements.demo.missingAnswer
import dev.ai.elements.demo.attentionAction

import dev.ai.elements.ui.icons.AiIcons

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import dev.ai.elements.harness.runtime.interactionFor
import dev.ai.elements.ui.chat.AgentAttentionCard
import dev.ai.elements.ui.chat.InputDraft
import dev.ai.elements.ui.chat.InputDraftCard
import dev.ai.elements.demo.maskText
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.demo.reviewPhase
import dev.ai.elements.harness.runtime.BudgetExtensionDecision
import dev.ai.elements.harness.runtime.BudgetLedgerState
import dev.ai.elements.harness.runtime.BudgetWarning
import dev.ai.elements.harness.runtime.DeliveryFailure
import dev.ai.elements.harness.runtime.QueueBlockReason
import dev.ai.elements.harness.runtime.QueuedTaskInfo
import dev.ai.elements.harness.runtime.runSnapshot
import dev.ai.elements.demo.detailView
import dev.ai.elements.demo.forHistoryDisplay
import dev.ai.elements.ui.chat.AgentRunTranscript
import dev.ai.elements.demo.forTranscriptDisplay
import dev.ai.elements.harness.runtime.runProgress
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.model.DataPart
import dev.ai.elements.demo.ChatViewModel
import dev.ai.elements.demo.isParallelGoal
import dev.ai.elements.demo.isEvidenceTask
import dev.ai.elements.demo.isInterpreted
import dev.ai.elements.demo.GUIDE_FRAGMENTS
import dev.ai.elements.ui.chat.LocalToolSummary
import dev.ai.elements.ui.chat.LocalApprovalTextArgument
import dev.ai.elements.ui.chat.ToolSummary
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.model.ToolState
import androidx.compose.foundation.layout.FlowRow
import dev.ai.elements.demo.DemoApplication
import dev.ai.elements.demo.R
import dev.ai.elements.demo.TaskBudgetStore
import dev.ai.elements.demo.data.ExecutionMode
import dev.ai.elements.genui.a2ui.A2uiPresentationCatalog
import dev.ai.elements.genui.a2ui.a2uiRenderer
import dev.ai.elements.genui.a2ui.displayText
import dev.ai.elements.ui.chat.AgentTaskCard
import dev.ai.elements.ui.chat.AgentTaskDetail
import dev.ai.elements.ui.chat.AgentTaskList
import dev.ai.elements.ui.chat.AiElementsRenderers
import dev.ai.elements.ui.chat.LocalAiElementsRenderers
import kotlinx.coroutines.launch

@Composable
internal fun TaskModeMenu(viewModel: ChatViewModel) {
    val settings = viewModel.settings
    val personal by settings.personalMode.collectAsStateWithLifecycle()
    val targetDevice by viewModel.runtime.selectedDevice.collectAsStateWithLifecycle()
    val autoAvailable = personal && viewModel.runtime.canScheduleLocally && targetDevice == null
    val single by settings.singleChat.collectAsStateWithLifecycle()
    val execution by settings.executionMode.collectAsStateWithLifecycle()
    val rawTasks by viewModel.taskRuntime.tasks.collectAsStateWithLifecycle()
    val policy by viewModel.automation.policy.collectAsStateWithLifecycle()
    val failures by viewModel.automation.alerts.failures.collectAsStateWithLifecycle()
    val badge = remember(personal, execution, rawTasks, policy, failures) {
        modeBadgeState(personal, execution, policy.forDisplay(rawTasks), failures.size)
    }
    val modeLabel = if (!personal) {
        stringResource(R.string.classic_mode)
    } else {
        val routeLabel = stringResource(
            when (execution) {
                ExecutionMode.INLINE -> R.string.personal_inline
                ExecutionMode.BACKGROUND -> R.string.personal_background
                ExecutionMode.AUTO -> R.string.personal_auto
            },
        )
        "${stringResource(R.string.personal_mode)} · $routeLabel"
    }
    val modeDescription = if (badge.urgentCount > 0) {
        stringResource(R.string.mode_badge_summary, modeLabel, badge.attentionCount, badge.blockedCount)
    } else {
        modeLabel
    }
    var expanded by remember { mutableStateOf(false) }
    var advanced by remember { mutableStateOf(false) }
    var devices by rememberSaveable { mutableStateOf(false) }
    var help by rememberSaveable { mutableStateOf(false) }
    if (devices) TaskDevicePicker(viewModel) { devices = false }
    if (help) AlertDialog(
        onDismissRequest = { help = false },
        title = { Text(stringResource(R.string.route_controls)) },
        text = { Text(stringResource(R.string.route_usage), Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = { TextButton({ help = false }) { Text(stringResource(R.string.close)) } },
    )
    IconButton(onClick = { viewModel.openTasks() }, modifier = Modifier.testTag("agent-task-bar")) {
        BadgedBox(
            badge = {
                if (badge.urgentCount > 0) {
                    Badge(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                        modifier = Modifier.testTag("chat-mode-badge"),
                    ) { Text(badge.urgentCount.coerceAtMost(99).toString()) }
                } else if (badge.showDot) {
                    Badge(
                        containerColor = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.testTag("chat-mode-dot"),
                    )
                }
            },
        ) {
            Icon(DemoIcons.Checklist, stringResource(R.string.personal_center) + " · " + modeDescription)
        }
    }
    Box {
        IconButton(onClick = { advanced = false; expanded = true }, modifier = Modifier.testTag("chat-mode")) {
            Icon(if (personal) DemoIcons.Person else DemoIcons.Chat, modeDescription)
        }
        DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
            if (!advanced) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.personal_center)) },
                    modifier = Modifier.testTag("open-task-center"),
                    leadingIcon = { Icon(DemoIcons.Checklist, null) },
                    trailingIcon = when {
                        badge.urgentCount > 0 -> {
                            {
                                Badge(
                                    containerColor = MaterialTheme.colorScheme.error,
                                    contentColor = MaterialTheme.colorScheme.onError,
                                ) { Text(badge.urgentCount.coerceAtMost(99).toString()) }
                            }
                        }
                        badge.activeCount > 0 -> {
                            { Text(badge.activeCount.toString(), style = MaterialTheme.typography.labelMedium) }
                        }
                        else -> null
                    },
                    onClick = {
                        expanded = false
                        viewModel.openTasks()
                    },
                )
                HorizontalDivider()
                ModeItem(R.string.classic_mode, "mode-classic", !personal, DemoIcons.Chat) {
                    settings.selectChatMode(false)
                    expanded = false
                }
                ModeItem(R.string.personal_mode, "mode-personal", personal && !(autoAvailable && execution == ExecutionMode.AUTO), DemoIcons.Person) {
                    settings.selectChatMode(true)
                    expanded = false
                }
                if (autoAvailable) {
                    ModeItem(R.string.personal_auto, "personal-auto", execution == ExecutionMode.AUTO, AiIcons.AutoAwesome) {
                        settings.setExecutionMode(ExecutionMode.AUTO)
                        expanded = false
                    }
                }
                HorizontalDivider()
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.chat_options)) },
                    leadingIcon = { Icon(DemoIcons.Tune, null) },
                    trailingIcon = { Icon(AiIcons.ChevronRight, null) },
                    modifier = Modifier.testTag("chat-options"),
                    onClick = { advanced = true },
                )
            } else {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.chat_options)) },
                    leadingIcon = { Icon(DemoIcons.ArrowBack, stringResource(R.string.back)) },
                    modifier = Modifier.testTag("chat-options-back"),
                    onClick = { advanced = false },
                )
                HorizontalDivider()
                ModeItem(R.string.personal_single, "mode-single", single != null) {
                    settings.setSingleChat(viewModel.conversationId.value)
                    expanded = false
                }
                ModeItem(R.string.personal_multiple, "mode-multiple", single == null) {
                    settings.setSingleChat(null)
                    expanded = false
                }
                HorizontalDivider()
                ExecutionMode.entries.forEach { mode ->
                    val label = when (mode) {
                        ExecutionMode.INLINE -> R.string.personal_inline
                        ExecutionMode.BACKGROUND -> R.string.personal_background
                        ExecutionMode.AUTO -> R.string.personal_auto
                    }
                    ModeItem(label, "execution-${mode.name.lowercase()}", execution == mode) {
                        settings.setExecutionMode(mode)
                        expanded = false
                    }
                }
                HorizontalDivider()
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.route_device)) },
                    leadingIcon = { Icon(DemoIcons.Computer, null) },
                    onClick = { expanded = false; devices = true },
                    modifier = Modifier.testTag("task-device"),
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.route_controls)) },
                    leadingIcon = { Icon(DemoIcons.Chat, null) },
                    onClick = { expanded = false; help = true },
                    modifier = Modifier.testTag("task-command-help"),
                )
            }
        }
    }
}

@Composable
private fun ModeItem(label: Int, tag: String, selected: Boolean, icon: ImageVector? = null, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(stringResource(label)) },
        leadingIcon = {
            when {
                icon != null -> Icon(icon, null)
                selected -> Icon(DemoIcons.Check, null, tint = MaterialTheme.colorScheme.primary)
                else -> Box(Modifier.size(24.dp))
            }
        },
        trailingIcon = if (selected && icon != null) {
            { Icon(DemoIcons.Check, null, tint = MaterialTheme.colorScheme.primary) }
        } else null,
        onClick = onClick,
        modifier = Modifier.testTag(tag).semantics { this.selected = selected },
    )
}

/** Oldest outstanding decisions first, then recent unread results and active work. */
internal fun taskFocusOrder(tasks: List<AgentTask>): List<AgentTask> = tasks.sortedWith(
    compareBy<AgentTask> {
        when {
            it.needsAttention -> 0
            it.unread -> 1
            it.isActive -> 2
            else -> 3
        }
    }.thenBy { if (it.needsAttention) it.createdAt else -(it.finishedAt ?: it.createdAt) },
)

@Composable
private fun TaskFocusAction(task: AgentTask?, tag: String, open: (String) -> Unit) {
    if (task == null) return
    val label = when {
        task.needsAttention -> R.string.task_focus_attention
        task.unread -> R.string.task_focus_result
        task.isActive -> R.string.task_focus_active
        else -> return
    }
    TextButton(onClick = { open(task.id) }, modifier = Modifier.testTag(tag)) {
        Text(stringResource(label), maxLines = 1)
    }
}

@Composable
private fun GroupReadReview(
    viewModel: ChatViewModel, conversation: String, requests: List<AgentTask>, selectedId: String, failed: () -> Unit,
) {
    val pages = requests.mapNotNull { row ->
        val handle = row.interactionFor(conversation) ?: return@mapNotNull null
        val part = row.messages.lastOrNull()?.parts?.filterIsInstance<dev.ai.elements.core.model.ToolPart>()
            ?.singleOrNull { it.id == handle.requestId &&
                it.state == dev.ai.elements.core.model.ToolState.APPROVAL_REQUESTED } ?: return@mapNotNull null
        if (viewModel.runtime.webScope(row, part) == null) return@mapNotNull null
        val url = part.location ?: return@mapNotNull null
        Triple(handle, maskText(row.goal.replace(url, "…")), url)
    }
    if (pages.size in 2..4 && pages.any { it.first.taskId == selectedId }) {
        val signature = pages.map { (handle, goal, url) ->
            listOf(handle.taskId, handle.runId, handle.requestId, handle.revision, goal, url)
        }
        var reviewing by remember(conversation, signature) { mutableStateOf(false) }
        TextButton(onClick = { reviewing = true }, modifier = Modifier.testTag("review-pages")) {
            Text(stringResource(R.string.group_review, pages.size))
        }
        if (reviewing) AlertDialog(
            onDismissRequest = { reviewing = false },
            title = { Text(stringResource(R.string.group_review, pages.size)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    for ((index, page) in pages.withIndex()) {
                        val (_, goal, url) = page
                        val title = url.trimEnd('/').substringAfterLast('/')
                        if (index > 0) HorizontalDivider(Modifier.padding(vertical = 14.dp))
                        Text(title, style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary)
                        Text(goal, Modifier.padding(vertical = 4.dp), style = MaterialTheme.typography.bodyMedium,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(url, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            },
            confirmButton = {
                FilledTonalButton(onClick = {
                    reviewing = false
                    viewModel.approveReads(pages.map { it.first }, failed)
                }, modifier = Modifier.testTag("approve-pages")) { Text(stringResource(R.string.group_once)) }
            },
            dismissButton = { TextButton(onClick = { reviewing = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

/** The trusted UI reads only waiting tasks. No child transcript is appended to chat history. */
@Composable
internal fun ParentInteraction(
    viewModel: ChatViewModel,
    conversation: String,
    interrupted: AgentTask?,
    requests: List<AgentTask>,
    selectedRun: String?,
    select: (String) -> Unit,
    compact: Boolean,
) {
    val scopes by viewModel.taskRuntime.approvalScopes.collectAsStateWithLifecycle()
    val rows by viewModel.taskSummaries.collectAsStateWithLifecycle()
    val personal by viewModel.settings.personalMode.collectAsStateWithLifecycle()
    if (personal) for ((key, host) in scopes) {
        val active = rows.singleOrNull { it.conversationId == conversation && it.id == key.taskId &&
            it.runId == key.runId && it.isActive && viewModel.runtime.ownsChatTask(it) } ?: continue
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(DemoIcons.Language, null, tint = MaterialTheme.colorScheme.primary)
            Text(stringResource(R.string.auto_site_live, host), Modifier.weight(1f).padding(horizontal = 10.dp),
                style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = { viewModel.revokeSite(active.id, active.runId) },
                modifier = Modifier.testTag("revoke-site-${key.runId}")) { Text(stringResource(R.string.auto_site_stop)) }
        }
    }
    // Remember only live forms, never approvals. Removing a request drops its draft.
    val drafts = requests.map { row ->
        val input = row.input
        val handle = row.interactionFor(conversation)
        if (input == null || handle == null || handle.status != AgentTaskStatus.WAITING_INPUT) null
        else key(conversation, row.id, row.runId, handle.requestId, handle.revision) {
            remember(input) { InputDraft(input) }
        }
    }
    val panel by viewModel.taskPanel.collectAsStateWithLifecycle()
    if (panel != null) return
    if (requests.isEmpty()) {
        if (interrupted == null) return
        key(interrupted.id, interrupted.runId) {
            Column(Modifier.widthIn(max = 840.dp).fillMaxWidth()
                .heightIn(max = if (compact) 160.dp else 240.dp).verticalScroll(rememberScrollState())) {
                Text(maskText(interrupted.goal), Modifier.padding(horizontal = 12.dp), maxLines = 1,
                    overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                RecoveryActions(viewModel, interrupted, inChat = true)
            }
        }
        return
    }
    val index = requests.indexOfFirst { it.runId == selectedRun }.coerceAtLeast(0)
    val task = requests[index]
    val request = task.interactionFor(conversation) ?: return
    key(task.id, request.runId, request.status, request.requestId, request.revision) {
        var revision by remember { mutableIntStateOf(0) }
        Column(
            Modifier.widthIn(max = 840.dp).fillMaxWidth().padding(horizontal = 12.dp)
                .testTag("parent-request").heightIn(max = if (compact) 160.dp else 398.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            if (requests.size > 1) Row(verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f).heightIn(min = 48.dp).testTag("parent-locate")
                    .clip(MaterialTheme.shapes.large)
                    .clickable(onClickLabel = stringResource(R.string.parent_locate)) { select(task.runId) }
                    .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(AiIcons.ArrowUpward, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                    Text(maskText(task.goal), Modifier.weight(1f).padding(start = 6.dp), maxLines = 1,
                        overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
                    Text("${index + 1}/${requests.size}", Modifier.padding(start = 8.dp),
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                }
                ChatAction(AiIcons.SwapHoriz, stringResource(R.string.parent_next, index + 1, requests.size),
                    "parent-next") { select(requests[(index + 1) % requests.size].runId) }
                ChatAction(AiIcons.OpenInFull, stringResource(R.string.route_open_task), "parent-details") {
                    viewModel.openRun(conversation, task.id, task.runId, allowLive = true)
                }
            }
            val draft = drafts[index]
            if (draft != null) {
                InputDraftCard(draft, onRespond = { response ->
                    viewModel.respondInChat(request, null, response) { draft.allowRetry() }
                }, modifier = Modifier.testTag("agent-attention-${task.id}"))
            } else key(revision) {
                val original = task.asView()
                val webTitle = stringResource(R.string.step_read)
                val clipboardTitle = stringResource(R.string.sugg_clipboard)
                val presented = remember(original, webTitle, clipboardTitle) {
                    original.copy(messages = original.messages.map { reply ->
                        reply.copy(parts = reply.parts.map { part ->
                            when {
                                part !is ToolPart || part.id != request.requestId -> part
                                part.name == "web_fetch" && part.category == dev.ai.elements.core.model.ToolCategory.FETCH &&
                                    part.title == "Read web page" -> part.copy(title = webTitle)
                                part.name == "copy_to_clipboard" && part.category == dev.ai.elements.core.model.ToolCategory.EDIT &&
                                    part.location == "clipboard" && part.source == null -> part.copy(title = clipboardTitle)
                                else -> part
                            }
                        })
                    })
                }
                val pending = original.messages.lastOrNull()?.parts?.filterIsInstance<dev.ai.elements.core.model.ToolPart>()
                    ?.singleOrNull { it.id == request.requestId && it.state == dev.ai.elements.core.model.ToolState.APPROVAL_REQUESTED }
                val host = if (personal && pending != null) viewModel.runtime.webScope(task, pending) else null
                if (host != null && requests.size > 1) {
                    GroupReadReview(viewModel, conversation, requests, task.id) { revision++ }
                }
                CompositionLocalProvider(LocalApprovalTextArgument provides { part ->
                    "text".takeIf { part.name == "copy_to_clipboard" && part.location == "clipboard" }
                }) {
                    AgentAttentionCard(presented,
                        onToolDecision = { id, decision ->
                            if (id == request.requestId) {
                                viewModel.respondInChat(request, decision.approved, null) { revision++ }
                            }
                        },
                        onInputResponse = { id, response ->
                            if (id == request.requestId) viewModel.respondInChat(request, null, response) { revision++ }
                        })
                }
                if (host != null) {
                    Row(Modifier.fillMaxWidth().padding(start = 6.dp, top = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.auto_site_detail, host), Modifier.weight(1f),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        FilledTonalButton(onClick = { viewModel.approveSite(request, host) { revision++ } },
                            modifier = Modifier.testTag("scope-site")) {
                            Text(stringResource(R.string.auto_site))
                        }
                    }
                }
            }
        }
    }
}

/** Only reports from this conversation are surfaced inline. The inbox spans all conversations. */
@Composable
internal fun PersonalTaskActions(
    viewModel: ChatViewModel,
    currentTasks: List<AgentTask>,
    inlineRows: List<dev.ai.elements.ui.chat.ConversationReport>,
    latestPromptAt: Long?,
    canDelegate: Boolean,
    canSubmit: Boolean,
    background: Boolean,
    routeLabel: String,
    canDetach: Boolean,
    showReport: Boolean,
    onSubmit: () -> Unit,
) {
    Column(
        Modifier.widthIn(max = 840.dp).padding(horizontal = 12.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        val options by viewModel.agents.settings.collectAsStateWithLifecycle()
        val device by viewModel.runtime.selectedDevice.collectAsStateWithLifecycle()
        if (device == null && options.onlineOwner.isNotEmpty()) {
            Text(
                stringResource(if (options.onlineOwner == viewModel.runtime.onlineOwner())
                    R.string.connected_text else R.string.connected_text_changed),
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.testTag("connected-text-mode"),
            )
        }
        val focus = remember(currentTasks) { taskFocusOrder(currentTasks).firstOrNull() }
        // A single reply already has a tappable progress entry or result in the latest turn.
        // Keep the shortcut for concurrent work or after an intervening foreground send.
        if (background && !canSubmit && !canDetach && focus != null &&
            (focus.isActive || focus.status == AgentTaskStatus.COMPLETED || focus.missingAnswer()) &&
            currentTasks.none { it.isActive && it.id != focus.id } &&
            (latestPromptAt == null || latestPromptAt <= (focus.attempts.lastOrNull()?.queuedAt ?: focus.createdAt)) &&
            (!focus.needsAttention || viewModel.runtime.canRespondInChat(focus)) &&
            inlineRows.any { it.id == focus.runId }) return@Column
        val automatic = viewModel.settings.executionMode.collectAsStateWithLifecycle().value == ExecutionMode.AUTO
        if (automatic && !canSubmit && !canDetach && (focus == null ||
                (inlineRows.any { it.id == focus.runId } && !focus.needsAttention &&
                    currentTasks.none { it.isActive && it.id != focus.id }))) return@Column
        if (!background) Text(routeLabel, style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary, modifier = Modifier.testTag("send-destination"))
        val report = focus?.takeIf { it.needsAttention }
        if (showReport && report != null && !viewModel.runtime.canRespondInChat(report)) {
            AgentTaskCard(report.asView(), onOpen = {
                viewModel.openRun(report.conversationId, report.id, report.runId, allowLive = true)
            })
        }
        val showFocus = focus != null && !focus.needsAttention && focus.status != AgentTaskStatus.INTERRUPTED &&
            (focus.isActive || focus.unread && currentTasks.count { it.status == AgentTaskStatus.COMPLETED } < 2)
        if (background && !canSubmit && !canDetach && currentTasks.isNotEmpty() && !showFocus) return@Column
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (background) Text(routeLabel, modifier = Modifier.weight(1f).testTag("send-destination"),
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (showFocus && !canSubmit) {
                TaskFocusAction(focus, "chat-task-focus") { viewModel.openTasks(it) }
            }
            if (canDetach) {
                FilledTonalButton(
                    onClick = { viewModel.runtime.detach(viewModel.conversationId.value) },
                    modifier = Modifier.testTag("detach-task"),
                ) { Text(stringResource(R.string.personal_detach)) }
            } else if (canDelegate && (canSubmit || !background)) {
                ChatAction(if (background) DemoIcons.Chat else DemoIcons.Schedule,
                    stringResource(if (background) R.string.reply_now else R.string.personal_delegate),
                    if (background) "inline-once" else "delegate-task", enabled = canSubmit, onClick = onSubmit)
            } else {
                if (!canDelegate) Text(stringResource(R.string.personal_provider_hint), Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
internal fun PersonalTaskPanel(viewModel: ChatViewModel) {
    TaskCommandDialog(viewModel)
    val panel by viewModel.taskPanel.collectAsStateWithLifecycle()
    val target = panel ?: return
    val runtime = viewModel.taskRuntime
    val rawTasks by runtime.tasks.collectAsStateWithLifecycle()
    val policy by viewModel.automation.policy.collectAsStateWithLifecycle()
    val deliveryFailures by viewModel.automation.alerts.failures.collectAsStateWithLifecycle()
    var queueRefresh by remember { mutableStateOf(0) }
    var priorityByConversation by remember { mutableStateOf<Map<String, Int>>(emptyMap()) }
    val queueEntries by produceState<List<QueuedTaskInfo>>(emptyList(), rawTasks, runtime, queueRefresh) {
        value = if (rawTasks.none { it.status == AgentTaskStatus.QUEUED }) {
            emptyList()
        } else {
            runCatching { runtime.queueStatus() }.getOrDefault(emptyList())
        }
    }
    val waitCycle = remember(rawTasks, queueEntries) {
        val held = rawTasks
            .filter { it.isActive && it.status != AgentTaskStatus.QUEUED }
            .associate { it.id to runCatching { viewModel.runtime.taskPolicy(it).resources }.getOrDefault(emptySet()) }
            .filterValues { it.isNotEmpty() }
        detectQueueWaitCycle(queueEntries, held)
    }
    val tasks = policy.forDisplay(rawTasks)
    val storageError by runtime.storageError.collectAsStateWithLifecycle()
    val ordered = remember(tasks) { taskFocusOrder(tasks) }
    val task = target.resolve(tasks)
    // A sheet reached through a notification belongs to that question alone.
    if (target.attentionAction != null && target.attentionAction != task?.attentionAction()) {
        LaunchedEffect(target) {
            if (viewModel.taskPanel.value == target) viewModel.closeTasks()
        }
        return
    }
    val scope = rememberCoroutineScope()
    val runId = target.runId
    var showFiles by rememberSaveable(target.taskId, target.runId) { mutableStateOf(false) }
    val reviewRunId = runId?.takeIf { !target.allowLive || task?.runId != it || !task.isActive }
    val back = {
        when {
            showFiles -> showFiles = false
            reviewRunId != null && target.fromTask && task != null -> viewModel.openTasks(task.id)
            reviewRunId != null || task == null -> viewModel.closeTasks()
            else -> viewModel.openTasks()
        }
    }
    Dialog(
        onDismissRequest = back,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Surface(Modifier.fillMaxSize()) {
            Box(Modifier.windowInsetsPadding(WindowInsets.safeDrawing).imePadding(), contentAlignment = Alignment.TopCenter) {
                Column(Modifier.widthIn(max = 840.dp).fillMaxSize().testTag("task-center-panel")) {
                    if (reviewRunId != null) {
                        RunDetails(viewModel, task, reviewRunId, target.inspectCall, back)
                        return@Column
                    }
                    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (task != null || showFiles) {
                            IconButton(onClick = back) { Icon(DemoIcons.ArrowBack, stringResource(R.string.back)) }
                        }
                        Text(
                            if (showFiles) stringResource(R.string.art_library) else task?.goal?.let(::maskText) ?: stringResource(R.string.personal_center),
                            modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (task != null) {
                            viewModel.runtime.reference(task)?.let { reference ->
                                var showReference by rememberSaveable(task.id, task.runId) { mutableStateOf(false) }
                                IconButton(onClick = { showReference = true }, modifier = Modifier.testTag("remote-reference")) {
                                    Icon(DemoIcons.Computer, stringResource(R.string.remote_reference))
                                }
                                if (showReference) TaskReferenceDialog(reference) { showReference = false }
                            }
                            var trace by rememberSaveable(task.id) { mutableStateOf(false) }
                            IconButton(onClick = { trace = true }, modifier = Modifier.testTag("task-history")) {
                                Icon(DemoIcons.Schedule, stringResource(R.string.route_trace))
                            }
                            if (trace) TaskTraceDialog(viewModel, task, onOpen = { runId ->
                                trace = false
                                viewModel.openRun(task.conversationId, task.id, runId, fromTask = true)
                            }, onDismiss = { trace = false })
                        }
                        if (task?.isActive == true) {
                            ChatAction(DemoIcons.Stop, stringResource(R.string.personal_stop), "personal-task-stop") {
                                scope.launch { viewModel.taskAction { runtime.cancel(task.id, task.runId) } }
                            }
                        }
                        if (task == null && !showFiles) {
                            ChatAction(DemoIcons.FolderOpen, stringResource(R.string.art_library), "open-artifacts") {
                                showFiles = true
                            }
                        }
                        IconButton(onClick = viewModel::closeTasks, modifier = Modifier.testTag("close-tasks")) {
                            Icon(DemoIcons.Close, stringResource(R.string.close))
                        }
                    }
                    if (showFiles && task == null) {
                        ArtifactLibrary(viewModel, tasks)
                        return@Column
                    }
                    if (storageError != null) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                stringResource(R.string.personal_storage_error),
                                modifier = Modifier.weight(1f),
                                color = MaterialTheme.colorScheme.error,
                            )
                            TextButton(onClick = {
                                scope.launch {
                                    viewModel.taskAction {
                                        runtime.restore()
                                        true
                                    }
                                }
                            }) { Text(stringResource(dev.ai.elements.ui.R.string.ai_retry)) }
                        }
                    }
                    if (task == null) {
                        val urgent = ordered.firstOrNull()?.takeIf { it.needsAttention || it.isActive || it.unread }
                        if (urgent != null) Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.art_work_summary, tasks.count { it.needsAttention },
                                tasks.count { it.isActive && !it.needsAttention }, tasks.count { it.unread }),
                                Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            TaskFocusAction(urgent, "center-task-focus") { viewModel.openTasks(it) }
                        }
                        if (deliveryFailures.isNotEmpty()) {
                            DeliveryFailuresBanner(
                                failures = deliveryFailures,
                                tasks = tasks,
                                onOpenTask = { viewModel.openTasks(it) },
                            )
                        }
                        val blockedQueue = remember(queueEntries) {
                            queueEntries.filter { it.reason != QueueBlockReason.READY }
                        }
                        if (blockedQueue.isNotEmpty() || waitCycle.isNotEmpty()) {
                            QueueStatusBanner(
                                entries = blockedQueue.ifEmpty { queueEntries },
                                waitCycle = waitCycle,
                                tasks = tasks,
                                onOpenTask = { viewModel.openTasks(it) },
                            )
                        }
                        AgentTaskList(ordered.map { it.asView() }, onOpen = { viewModel.openTasks(it.id) }, modifier = Modifier.weight(1f))
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            ReadGoalLauncher(viewModel, true)
                            ParallelLauncher(viewModel)
                            ReadGoalLauncher(viewModel, false)
                            AutomationSettingsButton(viewModel)
                        }
                    } else {
                        LaunchedEffect(task.id, task.runId, task.unread) {
                            if (task.unread) viewModel.taskAction { runtime.markRead(task.id, task.runId) }
                        }
                        val taskFailures = remember(deliveryFailures, task.id) {
                            deliveryFailures.filter { it.taskId == task.id }
                        }
                        val taskQueue = remember(queueEntries, task.id, task.runId) {
                            queueEntries.firstOrNull { it.taskId == task.id && it.runId == task.runId }
                        }
                        val budgetStore = (LocalContext.current.applicationContext as DemoApplication).taskBudgets
                        val budgetStates by budgetStore.states.collectAsStateWithLifecycle()
                        val wrapUpTexts by budgetStore.wrapUps.collectAsStateWithLifecycle()
                        val taskPolicy = remember(task) {
                            runCatching { viewModel.runtime.baseTaskPolicy(task) }.getOrNull()
                        }
                        val taskLedger = taskPolicy?.let { budgetStates[task.id] ?: BudgetLedgerState.from(task.id, it) }
                        val budgetStatus = remember(task, taskPolicy, taskLedger) {
                            if (taskPolicy != null && taskLedger != null) {
                                evaluateTaskBudget(task, taskPolicy, taskLedger)
                            } else {
                                null
                            }
                        }
                        if (taskFailures.isNotEmpty()) {
                            TaskDeliveryFailureNotice(taskFailures)
                        }
                        if (taskQueue != null) {
                            TaskQueueStatusNotice(
                                info = taskQueue,
                                waitCycle = waitCycle.takeIf { task.id in it }.orEmpty(),
                                priority = priorityByConversation[task.conversationId] ?: 0,
                                onPriorityChange = { next ->
                                    scope.launch {
                                        runtime.setConversationPriority(task.conversationId, next)
                                        priorityByConversation = priorityByConversation + (task.conversationId to next)
                                        queueRefresh++
                                    }
                                },
                            )
                        }
                        if (budgetStatus != null && taskPolicy != null && taskLedger != null &&
                            (budgetStatus.warnings.isNotEmpty() || taskLedger.extensionDecisions > 0 || taskLedger.wrapUpUsed)
                        ) {
                            TaskBudgetWarningNotice(
                                warnings = budgetStatus.warnings,
                                ledger = taskLedger,
                                wrapUpSummary = wrapUpTexts[task.id],
                                canExtend = budgetStore.canExtend(taskLedger),
                                onDecision = { decision ->
                                    scope.launch {
                                        viewModel.taskAction {
                                            budgetStore.decideExtension(task.id, taskPolicy, decision)
                                            true
                                        }
                                    }
                                },
                                onClaimWrapUp = {
                                    scope.launch {
                                        viewModel.taskAction {
                                            val claimed = budgetStore.claimWrapUp(task.id, taskPolicy, authorized = true)
                                            if (claimed) {
                                                val summary = viewModel.runtime.generateBudgetWrapUp(task)
                                                if (!summary.isNullOrBlank()) {
                                                    budgetStore.saveWrapUpResult(task.id, summary)
                                                }
                                            }
                                            claimed
                                        }
                                    }
                                },
                            )
                        }
                        if (task.isParallelGoal) {
                            ParallelDetail(viewModel, task, Modifier.weight(1f).fillMaxWidth())
                            if (task.status == AgentTaskStatus.FAILED || task.status == AgentTaskStatus.INTERRUPTED) {
                                RecoveryActions(viewModel, task)
                            }
                            return@Column
                        }
                        val displayed = task.interactionFor(task.conversationId)
                        TaskScopedDetail(
                            task = task,
                            onFollowUp = { targetTaskId, targetRunId, text ->
                                scope.launch {
                                    viewModel.taskAction {
                                        val current = runtime.tasks.value.singleOrNull { it.id == targetTaskId && it.runId == targetRunId }
                                        if (current == null || !(current.isActive || current.status == AgentTaskStatus.COMPLETED)) {
                                            false
                                        } else {
                                            runtime.followUp(targetTaskId, targetRunId, text)
                                        }
                                    }
                                }
                            },
                            onToolDecision = { targetTaskId, targetRunId, id, decision ->
                                scope.launch {
                                    viewModel.taskAction {
                                        displayed != null && displayed.taskId == targetTaskId && displayed.runId == targetRunId &&
                                            displayed.requestId == id && runtime.decideFromParent(displayed, decision.approved) {
                                                viewModel.taskPanel.value == target
                                            }
                                    }
                                }
                            },
                            onInputResponse = { targetTaskId, targetRunId, id, response ->
                                scope.launch {
                                    viewModel.taskAction {
                                        displayed != null && displayed.taskId == targetTaskId && displayed.runId == targetRunId &&
                                            displayed.requestId == id && runtime.answerFromParent(displayed, response) {
                                                viewModel.taskPanel.value == target
                                            }
                                    }
                                }
                            },
                            modifier = Modifier.weight(1f),
                        )
                        if (!task.isEvidenceTask && !task.isInterpreted && (task.isActive || task.status == AgentTaskStatus.COMPLETED)) {
                            TaskFollowUp(viewModel, task)
                        } else if (task.status == AgentTaskStatus.FAILED || task.status == AgentTaskStatus.INTERRUPTED) {
                            RecoveryActions(viewModel, task)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReadGoalLauncher(vm: ChatViewModel, interpret: Boolean) {
    val tag = if (interpret) "goal" else "evidence"
    val title = stringResource(if (interpret) R.string.goal_title else R.string.evidence_title)
    var open by remember { mutableStateOf(false) }
    TextButton({ open = true }, Modifier.testTag("$tag-new")) { Text(title) }
    if (!open) return
    val target = remember { runCatching { if (interpret) vm.runtime.interpretedAgent() else vm.runtime.evidenceAgent() }.getOrNull() }
    val guideLabel = stringResource(R.string.goal_read_tools)
    val calculator = stringResource(R.string.step_calculate)
    val destination = remember(guideLabel, calculator) {
        vm.providers.selected.model + " · " + if (interpret) {
            if (vm.agents.settings.value.research.let { it.guides && it.taskGrant != null })
                guideLabel else calculator
        } else vm.agents.settings.value.search.label
    }
    var query by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { if (!busy) open = false },
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (target == null) Text(stringResource(if (interpret) R.string.parallel_setup else R.string.evidence_setup)) else {
                    Text(destination)
                    Text(stringResource(if (interpret) R.string.goal_notice else R.string.evidence_notice))
                    OutlinedTextField(query, { if (it.length <= 200 && it.none(Char::isISOControl)) query = it },
                        modifier = Modifier.testTag("$tag-query"), singleLine = true,
                        label = { Text(stringResource(if (interpret) R.string.goal_query else R.string.evidence_query)) })
                }
            }
        },
        confirmButton = {
            if (target != null) FilledTonalButton({
                busy = true
                vm.launchReadGoal(query.trim(), target, interpret) { ok ->
                    busy = false
                    if (ok) open = false
                }
            }, enabled = !busy && query.trim().length >= 2, modifier = Modifier.testTag("$tag-start")) {
                Text(title)
            }
        },
        dismissButton = { TextButton({ open = false }, enabled = !busy) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun DeliveryFailuresBanner(
    failures: List<DeliveryFailure>,
    tasks: List<AgentTask>,
    onOpenTask: (String) -> Unit,
) {
    val taskIds = remember(tasks) { tasks.mapTo(mutableSetOf()) { it.id } }
    val firstOpenable = failures.firstOrNull { it.taskId in taskIds }?.taskId
    Surface(
        onClick = { firstOpenable?.let(onOpenTask) },
        enabled = firstOpenable != null,
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).testTag("delivery-failures-banner"),
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(DemoIcons.ErrorOutline, null)
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.delivery_blocked_count, failures.size),
                    style = MaterialTheme.typography.labelLarge,
                )
                val first = failures.first()
                Text(
                    stringResource(
                        R.string.delivery_blocked_item,
                        first.channel.name,
                        stringResource(deliveryFailureReasonRes(first.reason)),
                        first.attempts,
                        first.runId,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun TaskDeliveryFailureNotice(failures: List<DeliveryFailure>) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).testTag("task-delivery-failure"),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            failures.forEach { failure ->
                Text(
                    stringResource(
                        R.string.delivery_blocked_item,
                        failure.channel.name,
                        stringResource(deliveryFailureReasonRes(failure.reason)),
                        failure.attempts,
                        failure.runId,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@Composable
private fun QueueStatusBanner(
    entries: List<QueuedTaskInfo>,
    waitCycle: List<String>,
    tasks: List<AgentTask>,
    onOpenTask: (String) -> Unit,
) {
    val taskIds = remember(tasks) { tasks.mapTo(mutableSetOf()) { it.id } }
    val first = entries.firstOrNull()
    val firstOpenable = entries.firstOrNull { it.taskId in taskIds }?.taskId
    val isCycle = waitCycle.isNotEmpty()
    Surface(
        onClick = { firstOpenable?.let(onOpenTask) },
        enabled = firstOpenable != null,
        color = if (isCycle) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer,
        contentColor = if (isCycle) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSecondaryContainer,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).testTag("queue-status-banner"),
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(DemoIcons.Schedule, null)
            Column(Modifier.weight(1f)) {
                Text(
                    if (isCycle) stringResource(R.string.queue_wait_cycle, waitCycle.joinToString(" → "))
                    else stringResource(R.string.queue_waiting_count, entries.size),
                    style = MaterialTheme.typography.labelLarge,
                )
                if (first != null) {
                    Text(
                        stringResource(
                            R.string.queue_position_reason,
                            first.position,
                            stringResource(queueReasonLabelRes(first.reason)),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun TaskQueueStatusNotice(
    info: QueuedTaskInfo,
    waitCycle: List<String>,
    priority: Int,
    onPriorityChange: (Int) -> Unit,
) {
    val isError = info.reason == QueueBlockReason.POLICY_ERROR || waitCycle.isNotEmpty()
    Surface(
        color = if (isError) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer,
        contentColor = if (isError) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSecondaryContainer,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).testTag("task-queue-status"),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                stringResource(
                    R.string.queue_position_reason,
                    info.position,
                    stringResource(if (dev.ai.elements.demo.ConnectedTextQueue.RESOURCE in info.waitingForResources)
                        R.string.connected_text_wait else queueReasonLabelRes(info.reason)),
                ),
                style = MaterialTheme.typography.labelLarge,
            )
            if (waitCycle.isNotEmpty()) {
                Text(
                    stringResource(R.string.queue_wait_cycle, waitCycle.joinToString(" → ")),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (info.waitingForResources.isNotEmpty() && dev.ai.elements.demo.ConnectedTextQueue.RESOURCE !in info.waitingForResources) {
                Text(
                    stringResource(R.string.queue_waiting_resources, info.waitingForResources.joinToString(", ")),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (info.blockedByTaskIds.isNotEmpty()) {
                Text(
                    stringResource(R.string.queue_blocked_by, info.blockedByTaskIds.joinToString(", ")),
                    style = MaterialTheme.typography.labelSmall,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.queue_priority_label), style = MaterialTheme.typography.labelMedium)
                FilterChip(
                    selected = priority == 0,
                    onClick = { onPriorityChange(0) },
                    label = { Text(stringResource(R.string.queue_priority_normal)) },
                )
                FilterChip(
                    selected = priority > 0,
                    onClick = { onPriorityChange(1) },
                    label = { Text(stringResource(R.string.queue_priority_high)) },
                )
            }
        }
    }
}

@Composable
private fun TaskBudgetWarningNotice(
    warnings: List<BudgetWarning>,
    ledger: BudgetLedgerState,
    wrapUpSummary: String?,
    canExtend: Boolean,
    onDecision: (BudgetExtensionDecision) -> Unit,
    onClaimWrapUp: () -> Unit,
) {
    var showExtend by remember(ledger.taskId) { mutableStateOf(false) }
    var showWrapUp by remember(ledger.taskId) { mutableStateOf(false) }
    val exhausted = warnings.any { it.remaining == 0L }
    Surface(
        color = if (exhausted) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = if (exhausted) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onTertiaryContainer,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).testTag("task-budget-warning"),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.budget_warning_title), style = MaterialTheme.typography.labelLarge)
            warnings.forEach { warning ->
                Text(
                    stringResource(
                        R.string.budget_warning_item,
                        stringResource(budgetResourceLabelRes(warning.resource)),
                        warning.used,
                        warning.limit,
                        warning.remaining,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (ledger.extensionDecisions > 0 || ledger.wrapUpUsed) {
                Text(
                    stringResource(
                        R.string.budget_ledger_summary,
                        ledger.addedToolCalls,
                        ledger.addedTokens,
                        ledger.extensionDecisions,
                        stringResource(if (ledger.wrapUpUsed) R.string.budget_wrapup_used else R.string.budget_wrapup_available),
                    ),
                    style = MaterialTheme.typography.labelSmall,
                )
            }
            if (ledger.wrapUpUsed) {
                Text(
                    text = if (!wrapUpSummary.isNullOrBlank()) {
                        stringResource(R.string.budget_wrapup_result, wrapUpSummary)
                    } else {
                        stringResource(R.string.budget_wrapup_unavailable)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.testTag("budget-wrapup-result"),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(
                    onClick = { showExtend = true },
                    enabled = canExtend,
                    modifier = Modifier.testTag("budget-extend"),
                ) { Text(stringResource(R.string.budget_extend_action)) }
                TextButton(
                    onClick = { showWrapUp = true },
                    enabled = !ledger.wrapUpUsed,
                    modifier = Modifier.testTag("budget-wrapup"),
                ) { Text(stringResource(R.string.budget_wrapup_action)) }
            }
        }
    }
    if (showExtend) {
        AlertDialog(
            onDismissRequest = { showExtend = false },
            title = { Text(stringResource(R.string.budget_extend_action)) },
            text = {
                Text(
                    stringResource(
                        R.string.budget_extend_confirm,
                        TaskBudgetStore.DEFAULT_ADD_TOOLS,
                        TaskBudgetStore.DEFAULT_ADD_TOKENS,
                        TaskBudgetStore.MAX_ADD_TOOLS,
                        TaskBudgetStore.MAX_ADD_TOKENS,
                    ),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = { showExtend = false; onDecision(BudgetExtensionDecision.APPROVED) },
                    modifier = Modifier.testTag("budget-extend-approve"),
                ) { Text(stringResource(R.string.budget_extend_approve)) }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(
                        onClick = { showExtend = false; onDecision(BudgetExtensionDecision.DENIED) },
                        modifier = Modifier.testTag("budget-extend-deny"),
                    ) { Text(stringResource(R.string.route_denied)) }
                    TextButton(
                        onClick = { showExtend = false; onDecision(BudgetExtensionDecision.TIMED_OUT) },
                        modifier = Modifier.testTag("budget-extend-timeout"),
                    ) { Text(stringResource(R.string.budget_extend_timeout)) }
                }
            },
        )
    }
    if (showWrapUp) {
        AlertDialog(
            onDismissRequest = { showWrapUp = false },
            title = { Text(stringResource(R.string.budget_wrapup_action)) },
            text = { Text(stringResource(R.string.budget_wrapup_confirm)) },
            confirmButton = {
                TextButton(
                    onClick = { showWrapUp = false; onClaimWrapUp() },
                    modifier = Modifier.testTag("budget-wrapup-confirm"),
                ) { Text(stringResource(R.string.budget_wrapup_authorize)) }
            },
            dismissButton = {
                TextButton(onClick = { showWrapUp = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}

@Composable
internal fun TaskScopedDetail(
    task: AgentTask,
    onFollowUp: (taskId: String, runId: String, text: String) -> Unit,
    onToolDecision: (taskId: String, runId: String, requestId: String, decision: dev.ai.elements.core.chat.ToolDecision) -> Unit,
    onInputResponse: (taskId: String, runId: String, requestId: String, response: dev.ai.elements.core.chat.InputResponse) -> Unit,
    modifier: Modifier = Modifier,
) {
    val taskId = task.id
    val taskRunId = task.runId
    val taskRenderers = remember(taskId, taskRunId) {
        AiElementsRenderers(
            data = mapOf(
                DataPart.A2UI to a2uiRenderer(catalogs = listOf(A2uiPresentationCatalog)) { action ->
                    onFollowUp(taskId, taskRunId, action.displayText())
                },
            ),
        )
    }
    val summary = if (task.isInterpreted) {
        val lookup = stringResource(R.string.step_knowledge)
        val fragments = stringResource(R.string.step_fragments)
        val miss = stringResource(R.string.step_no_match)
        val calculate = stringResource(R.string.step_calculate)
        remember(lookup, fragments, miss, calculate) {
            { part: ToolPart ->
                when (part.name) {
                    "calculate" -> semanticSummary(part, calculate)
                    "search_knowledge", GUIDE_FRAGMENTS -> {
                        val label = if (part.name == GUIDE_FRAGMENTS) fragments else lookup
                        if (part.state == ToolState.OUTPUT_AVAILABLE && !part.preliminary &&
                            part.output == "No matching knowledge.") ToolSummary(label, miss)
                        else semanticSummary(part, label)
                    }
                    else -> null
                }
            }
        }
    } else LocalToolSummary.current
    CompositionLocalProvider(LocalAiElementsRenderers provides taskRenderers, LocalToolSummary provides summary) {
        AgentTaskDetail(
            task = remember(task) { task.detailView() },
            onToolDecision = { id, decision -> onToolDecision(taskId, taskRunId, id, decision) },
            onInputResponse = { id, response -> onInputResponse(taskId, taskRunId, id, response) },
            modifier = modifier,
        )
    }
}

@Composable
private fun ColumnScope.RunDetails(viewModel: ChatViewModel, task: AgentTask?, runId: String, inspectCall: String?, back: () -> Unit) {
    val attempt = task?.attempts?.singleOrNull { it.runId == runId }
    val recorded = task?.runProgress(runId)
    val spend = if (task != null) taskSpend(viewModel, task) else emptyList()
    val fees = if (task != null) taskToolSpend(viewModel, task) else emptyList()
    val snapshot = remember(recorded, inspectCall) {
        if (inspectCall == null) recorded?.forTranscriptDisplay() else recorded?.forHistoryDisplay()
    }
    if (task != null && task.runId == runId && task.unread && snapshot != null && !snapshot.isActive) {
        LaunchedEffect(task.id, runId) { viewModel.taskAction { viewModel.taskRuntime.markRead(task.id, runId) } }
    }
    Row(Modifier.fillMaxWidth().testTag("run-detail-$runId").padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = back) { Icon(DemoIcons.ArrowBack, stringResource(R.string.back)) }
        Text(stringResource(R.string.route_run_detail), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        IconButton(onClick = viewModel::closeTasks, modifier = Modifier.testTag("close-tasks")) {
            Icon(DemoIcons.Close, stringResource(R.string.close))
        }
    }
    if (inspectCall != null && snapshot != null && task != null) {
        val parts = snapshot.messages.singleOrNull()?.parts.orEmpty().filterIsInstance<ToolPart>()
        val selected = parts.singleOrNull { it.id == inspectCall }
        val malformed = selected?.name == "ask_user_question" && selected.state == ToolState.OUTPUT_ERROR &&
            selected.errorText?.let { "No question was shown." in it || it == "`header` is required" } == true
        var raw by rememberSaveable(runId, inspectCall) { mutableStateOf(false) }
        if (malformed && !raw) {
            val later = parts.dropWhile { it.id != inspectCall }.drop(1).any {
                it.name == "ask_user_question" && it.state == ToolState.OUTPUT_AVAILABLE && !it.preliminary
            }
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(20.dp).testTag("question-not-shown"), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(snapshot.goal, style = MaterialTheme.typography.titleMedium)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(AiIcons.ErrorOutline, null, tint = MaterialTheme.colorScheme.error)
                    Text(stringResource(R.string.question_not_shown), style = MaterialTheme.typography.titleSmall)
                }
                Text(stringResource(R.string.question_invalid), style = MaterialTheme.typography.bodyLarge)
                if (later) Text(stringResource(R.string.question_retried),
                    color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium)
            }
            ChatAction(AiIcons.Code, stringResource(R.string.question_raw), "question-raw") { raw = true }
        } else {
            dev.ai.elements.ui.chat.AgentToolInspection(snapshot, inspectCall, Modifier.weight(1f))
        }
        val draft = LocalChatComposer.current?.value
        val reports by viewModel.automation.reports.collectAsStateWithLifecycle()
        val item = remember(draft, task, runId, inspectCall, reports) {
            draft?.catalog?.inspectedTool(task.id, runId, inspectCall)
        }
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            ChatAction(AiIcons.Subject, stringResource(R.string.route_open_run), "show-entire-run") {
                viewModel.openRun(task.conversationId, task.id, runId)
            }
            if (draft != null && item != null) {
                ChatAction(AiIcons.Link, stringResource(R.string.ref_use), "quote-inspected-tool", enabled = !draft.busy) {
                    val fresh = draft.catalog.inspectedTool(task.id, runId, inspectCall)
                    draft.error = fresh != item
                    if (fresh == item) draft.preview = item
                    viewModel.closeTasks()
                }
            }
        }
        return
    }
    if (snapshot != null && attempt != null) {
        val labels = chatToolLabels() + ("ask_user_question" to stringResource(R.string.step_question))
        val transcript = remember(snapshot, labels) {
            snapshot.copy(messages = snapshot.messages.map { message ->
                message.copy(parts = message.parts.map { part ->
                    if (part is ToolPart && part.name in labels) part.copy(title = labels[part.name]) else part
                })
            })
        }
        AgentRunTranscript(transcript, Modifier.weight(1f)) {
            Column {
                task.reviewPhase(attempt.status, recorded?.messages?.singleOrNull())?.let {
                    ReviewReceipt(task, runId, it)
                }
                AttemptSummary(attempt, spend, compact = true)
                if (!snapshot.isActive) {
                    val reports by viewModel.automation.reports.collectAsStateWithLifecycle()
                    val recovery = reports.singleOrNull {
                        it.taskId == task.id && it.conversationId == task.conversationId && it.runId == runId
                    }?.recoveredPublication
                    if (snapshot.messages.singleOrNull().hasPublishedFile() || recovery != null) {
                        TaskFiles(task, runId, null, history = true, recovery = recovery)
                    }
                }
                ToolSpendSummary(fees?.filter { it.runId == runId }, runId)
                TaskIdentitySummary(viewModel, task)
                ToolCheckpointSummary(viewModel, task, runId)
            }
        }
    } else {
        Column(Modifier.weight(1f).fillMaxWidth().padding(16.dp).verticalScroll(rememberScrollState())) {
            if (attempt != null) {
                AttemptSummary(attempt, spend)
                ToolSpendSummary(fees?.filter { it.runId == runId }, runId)
                TaskIdentitySummary(viewModel, task)
                ToolCheckpointSummary(viewModel, task, runId)
            }
            Text(stringResource(dev.ai.elements.ui.R.string.ai_run_unavailable))
        }
    }
    if (task != null && attempt != null) {
        val source = attempt.restartedFrom
        Row(Modifier.align(Alignment.End)) {
            if (source != null && source != runId && task.runSnapshot(source) != null) {
                ChatAction(AiIcons.Replay, stringResource(R.string.tool_steps_original), "open-source-run") {
                    viewModel.openRun(task.conversationId, task.id, source, fromTask = true)
                }
            }
            ChatAction(DemoIcons.Checklist,
                stringResource(if (attempt.status.needsAttention) R.string.route_respond else R.string.route_open_task),
                "open-live-task") {
                if (attempt.status.isActive) viewModel.openRun(task.conversationId, task.id, runId, allowLive = true)
                else viewModel.openTasks(task.id)
            }
        }
    }
}

@Composable
private fun TaskFollowUp(viewModel: ChatViewModel, task: AgentTask) {
    var text by rememberSaveable(task.id) { mutableStateOf("") }
    var sending by remember(task.id) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Row(
        Modifier.fillMaxWidth().padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            placeholder = { Text(stringResource(if (task.isActive) R.string.route_next_turn else R.string.personal_followup)) },
            maxLines = 3,
            modifier = Modifier.weight(1f).testTag("task-followup"),
        )
        ChatAction(if (task.isActive) AiIcons.PlaylistAdd else AiIcons.Send,
            stringResource(if (task.isActive) R.string.personal_queue else R.string.personal_send),
            "task-followup-send", enabled = text.isNotBlank() && !sending,
            onClick = {
                val message = text
                sending = true
                scope.launch {
                    val accepted = viewModel.taskAction { viewModel.taskRuntime.followUp(task.id, task.runId, message.trim()) }
                    if (accepted && text == message) text = ""
                    sending = false
                }
            },
        )
    }
}
