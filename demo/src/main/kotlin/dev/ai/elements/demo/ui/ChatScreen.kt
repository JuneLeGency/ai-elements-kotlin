package dev.ai.elements.demo.ui

import dev.ai.elements.demo.missingAnswer

import android.speech.SpeechRecognizer
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItem
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.layout.AnimatedPane
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffoldRole
import androidx.compose.material3.adaptive.navigation.NavigableListDetailPaneScaffold
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.core.model.FilePart
import dev.ai.elements.core.model.Suggestion
import dev.ai.elements.demo.ChatViewModel
import dev.ai.elements.demo.ReferenceKey
import dev.ai.elements.demo.ReferenceKind
import dev.ai.elements.demo.quotable
import dev.ai.elements.ui.chat.LocalToolSummary
import dev.ai.elements.ui.chat.ToolSummary
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.demo.DemoApplication
import dev.ai.elements.demo.R
import dev.ai.elements.demo.data.Conversation
import dev.ai.elements.demo.backgroundRuns
import dev.ai.elements.demo.fromComposer
import dev.ai.elements.demo.undeliveredChatRuns
import dev.ai.elements.demo.ChatRouting
import dev.ai.elements.demo.data.ExecutionMode
import dev.ai.elements.demo.SendTarget
import dev.ai.elements.demo.data.imageAttachment
import dev.ai.elements.ui.chat.AgentComputerLayout
import dev.ai.elements.ui.chat.AgentComputerPanel
import dev.ai.elements.ui.chat.AgentComputerScaffold
import dev.ai.elements.ui.chat.AgentComputerState
import dev.ai.elements.ui.chat.ChatEmptyState
import dev.ai.elements.ui.chat.Conversation
import dev.ai.elements.ui.chat.ConversationReportNavigator
import dev.ai.elements.ui.chat.LocalConversationReportNavigator
import dev.ai.elements.ui.chat.LocalConversationReports
import dev.ai.elements.ui.chat.LocalConversationAlignment
import dev.ai.elements.ui.chat.LocalToolResultActions
import dev.ai.elements.ui.chat.ToolResultAction
import dev.ai.elements.ui.chat.LocalSuggestionIcon
import dev.ai.elements.ui.icons.AiIcons
import dev.ai.elements.ui.theme.AiElementSlot
import dev.ai.elements.ui.theme.LocalAiElementStyle
import dev.ai.elements.ui.chat.PromptInput
import dev.ai.elements.ui.chat.Queue
import dev.ai.elements.ui.chat.RunReplay
import dev.ai.elements.ui.chat.rememberAgentComputerState
import dev.ai.elements.ui.theme.AiSize
import dev.ai.elements.ui.theme.AiSpacing
import dev.ai.elements.ui.voice.SpeechInput
import dev.ai.elements.ui.voice.VoiceMode
import kotlinx.coroutines.launch

private fun Starter.icon() = when (this) {
    Starter.CONNECT -> DemoIcons.CloudQueue
    Starter.CALCULATE -> AiIcons.Function
    Starter.DIAGRAM -> AiIcons.AccountTree
    Starter.FORM, Starter.WRITE -> AiIcons.Edit
    Starter.PLAN -> AiIcons.Route
    Starter.BROWSE -> AiIcons.Language
    Starter.FILE -> AiIcons.Description
    Starter.OUTLINE -> AiIcons.Checklist
}

/**
 * Chat with its conversation history.
 *
 * Phones get the history in a modal drawer. Larger windows use the M3
 * list-detail scaffold: history and chat side by side (resizable with the drag
 * handle) when [twoPane], otherwise one at a time with predictive back.
 */
@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable
fun ChatScreen(
    viewModel: ChatViewModel,
    widthClass: WidthClass,
    twoPane: Boolean,
    compactHeight: Boolean,
    onOpenSettings: () -> Unit,
    onOpenComponents: () -> Unit = {},
) {
    val conversations by viewModel.conversations.collectAsStateWithLifecycle()
    val currentId by viewModel.conversationId.collectAsStateWithLifecycle()
    val pinned by viewModel.settings.singleChat.collectAsStateWithLifecycle()
    // Keep the draft when switching between the adaptive history and a pinned chat.
    val draft = rememberSaveable(currentId) { mutableStateOf("") }
    val files = remember(currentId) { mutableStateOf<List<FilePart>>(emptyList()) }
    val scope = rememberCoroutineScope()
    // The agent's computer; AG-UI runs replay from their event log.
    val eventLog = viewModel.runtime.agUiEventLog
    val computer = rememberAgentComputerState(remember(eventLog) { RunReplay { eventLog.replayOf(it) } })

    if (widthClass != WidthClass.COMPACT && pinned == null) {
        val navigator = rememberListDetailNavigator<Any>(twoPane)
        // The chat is the primary destination; the list sits "behind" it when single-pane.
        LaunchedEffect(navigator) {
            if (navigator.currentDestination?.pane != ListDetailPaneScaffoldRole.Detail) {
                navigator.navigateTo(ListDetailPaneScaffoldRole.Detail)
            }
        }
        fun showChat() {
            if (!navigator.isDetailVisible) scope.launch { navigator.navigateTo(ListDetailPaneScaffoldRole.Detail) }
        }
        // The agent's computer is the scaffold's extra pane (M3 canonical list-detail with an extra
        // pane): on expanded windows it opens beside the chat in place of the history, elsewhere
        // over the chat, and Back returns to the list and chat.
        val onExtra = navigator.currentDestination?.pane == ListDetailPaneScaffoldRole.Extra
        LaunchedEffect(computer.messageId) {
            if (computer.isOpen && !onExtra) navigator.navigateTo(ListDetailPaneScaffoldRole.Extra)
            if (!computer.isOpen && onExtra) navigator.navigateBack()
        }
        var wasOnExtra by remember { mutableStateOf(false) }
        LaunchedEffect(onExtra) {
            if (wasOnExtra && !onExtra && computer.isOpen) computer.close() // left with Back
            wasOnExtra = onExtra
        }
        val chat by viewModel.chatState.collectAsStateWithLifecycle()
        NavigableListDetailPaneScaffold(
            navigator = navigator,
            listPane = {
                AnimatedPane {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = if (twoPane) MaterialTheme.shapes.extraLarge else RectangleShape,
                        modifier = Modifier.fillMaxHeight().then(if (twoPane) Modifier.padding(vertical = 8.dp) else Modifier),
                    ) {
                        HistoryPane(
                            modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical)),
                            conversations = conversations,
                            currentId = currentId,
                            onNew = if (twoPane) null else ({ viewModel.newChat(); showChat() }),
                            onOpen = { viewModel.open(it); showChat() },
                            onDelete = viewModel::delete,
                        )
                    }
                }
            },
            detailPane = {
                AnimatedPane {
                    ChatPane(
                        viewModel,
                        draft = draft,
                        files = files,
                        // Expanded layouts keep a 24dp window margin on the trailing edge (M3).
                        modifier = if (twoPane) Modifier.padding(end = 24.dp) else Modifier,
                        showMenu = !navigator.isListVisible,
                        computer = computer,
                        computerLayout = AgentComputerLayout.Hosted,
                        compactHeight = compactHeight,
                        onMenu = { scope.launch { navigator.navigateTo(ListDetailPaneScaffoldRole.List) } },
                        onOpenSettings = onOpenSettings,
                    )
                }
            },
            extraPane = {
                AnimatedPane(Modifier.preferredWidth(480.dp)) {
                    val message = computer.messageId?.let { id -> chat.messages.firstOrNull { it.id == id } }
                    if (message != null) {
                        AgentComputerPanel(
                            computer,
                            message,
                            Modifier
                                .fillMaxSize()
                                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.End))
                                .then(if (twoPane) Modifier.padding(vertical = 8.dp).clip(MaterialTheme.shapes.extraLarge) else Modifier),
                        )
                    }
                }
            },
            paneExpansionDragHandle = if (twoPane) { state -> PaneDragHandle(state) } else null,
        )
    } else {
        val drawer = rememberDrawerState(DrawerValue.Closed)
        // Back closes the open drawer before it leaves the screen.
        BackHandler(enabled = drawer.isOpen || drawer.isAnimationRunning) { scope.launch { drawer.close() } }
        // The drawer itself slides with the standard motion: the expressive spring settles for ~0.8 s
        // after it looks still, and a tap in that tail stops the drawer instead of reaching the row
        // (a conversation needed two taps). What is inside keeps the app's expressive motion.
        val appMotion = MaterialTheme.motionScheme
        // Opening the history puts the keyboard away, as the chat behind it is not being typed in.
        val keyboard = LocalSoftwareKeyboardController.current
        val focus = LocalFocusManager.current
        LaunchedEffect(drawer.targetValue) {
            if (drawer.targetValue == DrawerValue.Open) { keyboard?.hide(); focus.clearFocus() }
        }
        MaterialTheme(motionScheme = MotionScheme.standard()) {
            ModalNavigationDrawer(
                drawerState = drawer,
                gesturesEnabled = widthClass == WidthClass.COMPACT,
                drawerContent = {
                    MaterialTheme(motionScheme = appMotion) {
                    ModalDrawerSheet(Modifier.width(320.dp)) {
                        HistoryPane(
                            conversations = conversations,
                            currentId = currentId,
                            singleChat = pinned != null,
                            onNew = { viewModel.newChat(); scope.launch { drawer.close() } },
                            onOpen = { viewModel.open(it); scope.launch { drawer.close() } },
                            onDelete = viewModel::delete,
                            // Phones have no navigation bar: the rest of the app lives in the drawer.
                            footer = {
                                NavigationDrawerItem(
                                    label = { Text(stringResource(R.string.nav_components)) },
                                    icon = { Icon(DemoIcons.Widgets, null) },
                                    selected = false,
                                    onClick = { scope.launch { drawer.close() }; onOpenComponents() },
                                    modifier = Modifier.testTag("drawer-components"),
                                )
                                NavigationDrawerItem(
                                    label = { Text(stringResource(R.string.settings)) },
                                    icon = { Icon(DemoIcons.Settings, null) },
                                    selected = false,
                                    onClick = { scope.launch { drawer.close() }; onOpenSettings() },
                                    modifier = Modifier.testTag("drawer-settings"),
                                )
                            },
                        )
                    }
                    }
                },
            ) {
                MaterialTheme(motionScheme = appMotion) {
                ChatPane(
                    viewModel,
                    draft = draft,
                    files = files,
                    showMenu = widthClass == WidthClass.COMPACT,
                    computer = computer,
                    compactHeight = compactHeight,
                    onMenu = { scope.launch { drawer.open() } },
                    onOpenSettings = onOpenSettings,
                )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class, ExperimentalLayoutApi::class)
@Composable
private fun ChatPane(
    viewModel: ChatViewModel,
    draft: MutableState<String>,
    files: MutableState<List<FilePart>>,
    showMenu: Boolean,
    computer: AgentComputerState,
    modifier: Modifier = Modifier,
    computerLayout: AgentComputerLayout = AgentComputerLayout.Auto,
    compactHeight: Boolean,
    onMenu: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val state by viewModel.chatState.collectAsStateWithLifecycle()
    val displayed = state
    val personal by viewModel.settings.personalMode.collectAsStateWithLifecycle()
    val execution by viewModel.settings.executionMode.collectAsStateWithLifecycle()
    val pinned by viewModel.settings.singleChat.collectAsStateWithLifecycle()
    val waiting by viewModel.runtime.waitingConversations.collectAsStateWithLifecycle()
    val taskSummaries by viewModel.taskSummaries.collectAsStateWithLifecycle()
    val policy by viewModel.automation.policy.collectAsStateWithLifecycle()
    val tasks = remember(taskSummaries, policy) { policy.forDisplay(taskSummaries) }
    val deliveries by viewModel.automation.reports.collectAsStateWithLifecycle()
    val deliveryFailures by viewModel.automation.alerts.failures.collectAsStateWithLifecycle()
    val conversationId by viewModel.conversationId.collectAsStateWithLifecycle()
    val currentTasks = tasks.filter { it.conversationId == conversationId }
    val feedback by remember(viewModel, conversationId) {
        viewModel.runtime.router.humanFeedback(conversationId) { it.isActive && !it.inlinePending }
    }.collectAsStateWithLifecycle(initialValue = emptyList())
    val briefs by viewModel.automation.briefs.collectAsStateWithLifecycle()
    val profiles by viewModel.providers.profiles.collectAsStateWithLifecycle()
    val selectedId by viewModel.providers.selectedId.collectAsStateWithLifecycle()
    val waitingRequests by viewModel.waitingRequests.collectAsStateWithLifecycle()
    val tokenVersion by viewModel.providers.tokenVersion.collectAsStateWithLifecycle()
    var selectedRun by remember(conversationId) { mutableStateOf<String?>(null) }
    val requests = remember(conversationId, waitingRequests, profiles, selectedId, tokenVersion, policy) {
        taskFocusOrder(waitingRequests.filter { it.conversationId == conversationId && viewModel.runtime.canRespondInChat(it) })
    }
    val activity by remember(viewModel, conversationId) {
        viewModel.toolActivity(conversationId)
    }.collectAsStateWithLifecycle(initialValue = emptyMap())
    val reportNavigator = remember(conversationId) { ConversationReportNavigator() }
    val focusedRun = requests.firstOrNull { it.runId == selectedRun }?.runId ?: requests.firstOrNull()?.runId
    val directRuns = requests.mapTo(mutableSetOf()) { it.runId }
    // Keep a single prominent prompt. Other recoverable attempts stay with their own receipts.
    val interrupted = if (requests.isNotEmpty()) null else currentTasks.lastOrNull { task ->
        task.unread && task.status == dev.ai.elements.core.chat.AgentTaskStatus.INTERRUPTED &&
            deliveries.any { canOfferRetry(task, it) } && viewModel.runtime.ownsChatTask(task) &&
            viewModel.runtime.hasParentGrant(task)
    }
    val promptTimes = state.messages.filter { it.role == dev.ai.elements.core.model.Role.USER }.map { it.createdAt }
    val replyFocus = LocalFocusManager.current
    val receiptIndex = remember(conversationId, currentTasks) {
        dev.ai.elements.harness.runtime.taskReceiptIndex(conversationId, currentTasks)
    }
    val handoffs = remember(state.messages, receiptIndex) {
        acknowledgedHandoffs(state.messages, receiptIndex)
    }
    val acknowledged = remember(handoffs) { handoffs.values.map { it.runId }.toSet() }
    val reports = remember(focusedRun, deliveryFailures, acknowledged, replyFocus, conversationId, interrupted, activity, currentTasks, deliveries, policy, feedback, briefs, directRuns, personal, profiles, selectedId, tokenVersion, promptTimes) {
        val open = { taskId: String, runId: String -> viewModel.openRun(conversationId, taskId, runId) }
        val inspect = { taskId: String, runId: String, callId: String ->
            viewModel.openRun(conversationId, taskId, runId, inspectCall = callId)
        }
        val visibleTasks = timelineTasks(currentTasks)
        val pair = if (personal && viewModel.runtime.canInvestigate(false)) {
            comparisonPair(conversationId, visibleTasks, deliveries, viewModel.runtime::coordinates)
        } else emptyList()
        val running = policy.backgroundRuns(conversationId, visibleTasks)
        val undelivered = policy.undeliveredChatRuns(conversationId, visibleTasks, deliveries, deliveryFailures) {
            (it.runId in acknowledged || it.runId in it.submittedPrompts()) &&
                viewModel.automation.permitsChat(it) && viewModel.runtime.matchesSelectedParent(it)
        }
        val centerLinks = taskCenterRows(conversationId, visibleTasks, deliveries, acknowledged,
            eligible = { task, run ->
                !policy.reportsToChat(run) && viewModel.runtime.canOpenHandoff(task)
            },
            open = { id, run -> viewModel.openCenterRun(conversationId, id, run) },
        )
        submittedRows(currentTasks) + centerLinks +
        undeliveredRows(undelivered, open) +
        progressRows(running, feedback, open, directRuns, activity, inspect,
            currentTasks.flatMap { it.submittedPrompts().keys }.toSet() + acknowledged,
            queuedDeadlines(visibleTasks), acknowledged = acknowledged, focusedRun = focusedRun, respond = { taskId, runId ->
            if (runId in directRuns) {
                    replyFocus.clearFocus()
                    selectedRun = runId
                } else viewModel.openRun(conversationId, taskId, runId, allowLive = true)
        }) +
            reportsFor(conversationId, visibleTasks, deliveries, open, if (personal) viewModel::suggestPlan else null, promptTimes, inspect,
                acknowledged = acknowledged, compareRun = pair.lastOrNull()?.runId, onCompare = { viewModel.compareReports(pair) },
                priorSteps = viewModel::priorSteps) { task ->
                // The prominent recovery prompt goes away when the receipt is read.
                // Keep recovery on the original chat row, never on an obsolete attempt.
                if (interrupted?.id != task.id && viewModel.runtime.ownsChatTask(task) &&
                    viewModel.runtime.hasParentGrant(task)) {
                    RecoveryActions(viewModel, task, inChat = true)
                }
            } +
            briefRows(briefs.filter { note -> note.conversationId == conversationId &&
                currentTasks.any { it.id == note.taskId && it.runId == note.runId } }, open)
    }
    val visibleReceipts = remember(reports, handoffs) {
        val ids = reports.mapTo(mutableSetOf()) { it.id }
        handoffs.filterValues { it.runId in ids }.keys
    }
    val replacedReceipts = remember(handoffs, deliveries, conversationId, policy) {
        val delivered = deliveries.filter { it.conversationId == conversationId }
            .mapTo(mutableSetOf()) { it.taskId to it.runId }
        handoffs.filterValues { !policy.reportsToChat(it.runId) || it.taskId to it.runId in delivered }.keys
    }
    val combinedReports = remember(reports, conversationId, state.messages, state.status, state.inputRequests) {
        reports + inlineTimelines(conversationId, state)
    }
    var submittingTask by remember(conversationId) { mutableStateOf<String?>(null) }
    val provider = profiles.firstOrNull { it.id == selectedId } ?: profiles.first()
    var input by draft
    var dictationBase by remember { mutableStateOf<String?>(null) }
    val appContext = LocalContext.current
    var talking by rememberSaveable { mutableStateOf(false) }
    val canTalk = remember { SpeechRecognizer.isRecognitionAvailable(appContext) }
    var attachments by files
    var providerSheet by remember { mutableStateOf(false) }
    var setupId by remember { mutableStateOf<String?>(null) }
    val missingKeys = remember(profiles, tokenVersion, providerSheet, setupId, selectedId) {
        profiles.filter { (providerSheet || it.id == provider.id) && it.stockKeyRequired() &&
            viewModel.providers.apiKey(it.id).isBlank() }.mapTo(mutableSetOf()) { it.id }
    }
    fun needsSetup(profile: ProviderProfile) = profile.id in missingKeys
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pickImages = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(4)) { uris ->
        scope.launch { attachments = attachments + uris.mapNotNull { context.imageAttachment(it) } }
    }

    // Notifications follow the agent's run (a Live Update while it works, "reply ready" after):
    // asked for once, in context, the first time the user starts a run.
    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) (context.applicationContext as DemoApplication).retryTaskAlerts()
    }
    fun maybeAskForNotifications() {
        if (android.os.Build.VERSION.SDK_INT < 33) return
        if (androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED) return
        val prefs = context.getSharedPreferences("demo-permissions", android.content.Context.MODE_PRIVATE)
        if (prefs.getBoolean("asked-notifications", false)) return
        prefs.edit().putBoolean("asked-notifications", true).apply()
        askNotifications.launch(android.Manifest.permission.POST_NOTIFICATIONS)
    }

    val selectedDevice by viewModel.runtime.selectedDevice.collectAsStateWithLifecycle()
    val canDelegate = selectedDevice != null || viewModel.runtime.canDelegate
    val canDetach = conversationId in waiting
    val routing = ChatRouting(personal, execution, canDelegate, attachments.isEmpty(), canDetach)
    val background = routing.primary == SendTarget.TASK
    val options by viewModel.agents.settings.collectAsStateWithLifecycle()
    val canReference = selectedDevice == null && viewModel.runtime.profileAllowed(provider, options, background)
    val references = remember(conversationId, provider, tokenVersion, options.workspaceFiles, options.workspaceRevision, canReference) {
        ReferenceDraft(viewModel.references())
    }
    BindChatComposer(references.takeIf { canReference })
    val selectedReferences = references.selected
    fun submit(text: String, target: SendTarget = routing.primary) {
        if (submittingTask == text || references.busy) return
        if (needsSetup(provider) && selectedDevice == null) {
            setupId = provider.id
            return
        }
        if (selectedReferences.isNotEmpty()) {
            if (!canReference || text.isBlank() || submittingTask != null) {
                android.widget.Toast.makeText(context, R.string.ref_direct, android.widget.Toast.LENGTH_LONG).show()
                return
            }
            maybeAskForNotifications()
            references.busy = true
            val filesAtSend = attachments
            scope.launch {
                try {
                    val ok = viewModel.sendWithReferences(text, filesAtSend, target, references.catalog, selectedReferences)
                    if (ok) {
                        if (input == text) input = ""
                        if (attachments == filesAtSend) attachments = emptyList()
                        references.selected = emptyList()
                    }
                    references.error = !ok
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    references.error = true
                } finally { references.busy = false }
            }
            return
        }
        if (routing.acceptCommands && viewModel.routeCommand(text)) {
            // Keep an unmatched local request editable instead of dropping it or delegating it.
            val unmatched = personal && (dev.ai.elements.demo.coordinationIntent(text) != null ||
                dev.ai.elements.demo.dependentInstruction(text) != null) &&
                viewModel.command.value == null && viewModel.goalDraft.value == null
            if (!unmatched) input = ""
            return
        }
        maybeAskForNotifications()
        if (target == SendTarget.TASK) {
            if (submittingTask != null || text.isBlank()) return
            // Only clear an unchanged draft after durable task admission.
            val fromComposer = input == text
            submittingTask = text
            viewModel.delegate(text) { accepted ->
                if (accepted && fromComposer && input == text) input = ""
                submittingTask = null
            }
        } else if (viewModel.send(text, attachments)) {
            input = ""
            attachments = emptyList()
        }
    }
    fun submitVoice(text: String): Boolean {
        val voice = ChatRouting(personal, execution, canDelegate, true, canDetach)
        if (voice.acceptCommands && viewModel.routeCommand(text)) {
            talking = false
            return false
        }
        maybeAskForNotifications()
        return if (voice.primary == SendTarget.TASK) {
            if (submittingTask != null || text.isBlank()) return false
            submittingTask = text
            viewModel.delegate(text) { submittingTask = null }
            talking = false
            false
        } else {
            // Never silently attach stale composer draft files to a voice utterance.
            viewModel.send(text)
        }
    }
    if (talking) {
        Dialog(onDismissRequest = { talking = false }, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
            VoiceMode(viewModel.controller, onClose = { talking = false }, onSend = ::submitVoice)
        }
    }

    // Short windows (phone landscape) with the keyboard up: give every pixel to the conversation.
    val hideTopBar = compactHeight && WindowInsets.isImeVisible
    val coordination = if (personal) remember(conversationId, currentTasks, deliveries, profiles, selectedId, tokenVersion, policy, promptTimes, reports) {
        val panel = coordinationState(viewModel, conversationId, currentTasks, deliveries)
        val single = panel.rows.singleOrNull()
        if (single != null && single.missingAnswer() && reports.any { it.id == single.runId } &&
            promptTimes.none { it > (single.finishedAt ?: single.createdAt) }) panel.copy(offer = false) else panel
    } else null
    Scaffold(containerColor = Color.Transparent, 
        modifier = modifier.noAutoFocusInTouchMode(),
        topBar = {
            if (!hideTopBar) TopAppBar(
                navigationIcon = {
                    if (showMenu) IconButton(onClick = onMenu, shapes = IconButtonDefaults.shapes(), modifier = Modifier.testTag("history-open")) {
                        Icon(DemoIcons.Menu, stringResource(if (pinned != null) R.string.more_options else R.string.conversations))
                    }
                },
                title = { ProviderButton(provider, onClick = { providerSheet = true }) },
                actions = {
                    if (coordination?.shortcut == true) {
                        ChatAction(AiIcons.AccountTree, stringResource(R.string.coord_summary), "coord-summary",
                            onClick = viewModel::showSummary)
                    }
                    TaskModeMenu(viewModel)
                    if (pinned == null) {
                        IconButton(onClick = viewModel::newChat, enabled = state.messages.isNotEmpty() || currentTasks.isNotEmpty(), shapes = IconButtonDefaults.shapes(), modifier = Modifier.testTag("new-chat")) {
                            Icon(DemoIcons.EditNote, stringResource(R.string.new_chat))
                        }
                    }
                },
                colors = transparentAppBarColors(),
                expandedHeight = 56.dp,
            )
        },
    ) { padding ->
        AgentComputerScaffold(
            computer,
            state.messages,
            Modifier
                .fillMaxSize()
                .padding(padding)
                .consumeWindowInsets(padding),
            layout = computerLayout,
        ) {
            Column(
                Modifier
                    .fillMaxSize()
                    .imePadding(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    if (state.messages.isEmpty() && !state.isBusy && reports.isEmpty()) {
                        val resources = LocalResources.current
                        val choices = welcomeChoices(provider, options, background, selectedDevice != null)
                        val entries = choices.associateBy { choice ->
                            val label = resources.getString(choice.label)
                            Suggestion(choice.prompt?.let { resources.getString(it) } ?: label, label)
                        }
                        val suggestions = entries.keys.toList()
                        val icons = entries.mapValues { it.value.icon() }
                        val styled = LocalAiElementStyle.current[AiElementSlot.Suggestion] != null
                        CompositionLocalProvider(LocalSuggestionIcon provides if (styled) icons::get else null) {
                            ChatEmptyState(
                                title = stringResource(R.string.empty_title),
                                subtitle = when {
                                    Starter.CONNECT in choices -> stringResource(R.string.start_offline)
                                    needsSetup(provider) && selectedDevice == null -> stringResource(R.string.start_needs_key)
                                    else -> null
                                },
                                suggestions = suggestions,
                                onSelect = { suggestion ->
                                    when {
                                        entries[suggestion] == Starter.CONNECT -> providerSheet = true
                                        needsSetup(provider) && selectedDevice == null -> setupId = provider.id
                                        input.isNotBlank() || attachments.isNotEmpty() || selectedReferences.isNotEmpty() ->
                                            input = listOf(input, suggestion.text).filter { it.isNotBlank() }.joinToString("\n")
                                        else -> submit(suggestion.text)
                                    }
                                },
                                showHero = !compactHeight,
                                modifier = Modifier.verticalScroll(rememberScrollState()),
                            )
                        }
                    } else {
                        val labels = chatToolLabels()
                        val summary = remember(labels) {
                            { part: ToolPart -> labels[part.name]?.let { semanticSummary(part, it) } }
                        }
                        val resultActions = remember(conversationId, draft, references, canReference) {
                            labels.keys.associateWith { ToolResultAction { tool ->
                                val number = tool.output?.trim()?.takeIf {
                                    tool.name == "calculate" && it.length in 1..48 && it.toDoubleOrNull()?.isFinite() == true
                                }
                                Row {
                                    if (number != null && tool.source == null) {
                                        ChatAction(AiIcons.PlaylistAdd, stringResource(R.string.step_insert, number), "use-calculation") {
                                            if (viewModel.conversationId.value == conversationId) {
                                                input = if (input.isBlank()) number else "$input $number"
                                            }
                                        }
                                    }
                                    if (canReference && tool.quotable() != null) {
                                        ChatAction(AiIcons.Link, stringResource(R.string.ref_quote), "quote-tool") {
                                            val source = viewModel.chatState.value.messages.singleOrNull { message ->
                                                message.parts.any { it === tool }
                                            }
                                            if (source != null) references.pick(ReferenceKey(ReferenceKind.TOOL, source.id, call = tool.id))
                                            else references.error = true
                                        }
                                    }
                                }
                            } }
                        }
                        CompositionLocalProvider(LocalConversationReports provides combinedReports,
                            LocalConversationAlignment provides Alignment.Top,
                            LocalConversationReportNavigator provides reportNavigator,
                            LocalReferenceDraft provides references.takeIf { canReference },
                            LocalToolSummary provides summary,
                            LocalToolResultActions provides resultActions) {
                            Conversation(
                                state = remember(state, labels, visibleReceipts, replacedReceipts) {
                                    state.forInlineDisplay(labels["web_fetch"], visibleReceipts, replacedReceipts)
                                },
                                onRegenerate = viewModel::regenerate,
                                onDismissError = viewModel::dismissError,
                                onToolApproval = { id, value -> viewModel.controller.decideFromSnapshot(displayed, id, dev.ai.elements.core.chat.ToolDecision(value)) },
                                onToolDecision = { id, value -> viewModel.controller.decideFromSnapshot(displayed, id, value) },
                                onInputResponse = { id, value -> viewModel.controller.answerFromSnapshot(displayed, id, value) },
                                onSelectVersion = viewModel::selectVersion,
                                onRestoreCheckpoint = viewModel::restoreCheckpoint,
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                }
                Queue(
                    items = state.queue,
                    paused = state.queuePaused,
                    onRemove = { viewModel.removeQueued(it.id) },
                    onSendNow = { viewModel.sendQueuedNow(it.id) },
                    modifier = Modifier.widthIn(max = 840.dp).padding(start = 12.dp, end = 12.dp, bottom = 8.dp),
                )
                if (coordination != null) CoordinationPanel(viewModel, conversationId, currentTasks, deliveries, coordination)
                ParentInteraction(viewModel, conversationId, interrupted, requests, focusedRun,
                    { run ->
                        selectedRun = run
                        scope.launch { reportNavigator.reveal(run) }
                    }, compactHeight || WindowInsets.isImeVisible)
                if (routing.showTaskControls) {
                    PersonalTaskActions(
                        viewModel = viewModel,
                        currentTasks = currentTasks,
                        inlineRows = reports,
                        latestPromptAt = promptTimes.maxOrNull(),
                        canDelegate = canDelegate,
                        canSubmit = submittingTask == null && input.isNotBlank() && routing.alternative != null,
                        background = background,
                        routeLabel = stringResource(when {
                            background -> R.string.send_background
                            routing.primary == SendTarget.ROUTER -> R.string.send_auto
                            execution != ExecutionMode.INLINE && attachments.isNotEmpty() -> R.string.send_attached
                            execution != ExecutionMode.INLINE && !canDelegate -> R.string.send_foreground
                            else -> R.string.send_foreground
                        }),
                        canDetach = canDetach,
                        showReport = !WindowInsets.isImeVisible && !compactHeight,
                        onSubmit = { routing.alternative?.let { submit(input, it) } },
                    )
                }
                ReferenceControls(references, provider.chatTitle())
                PromptInput(
                    allowQueue = selectedReferences.isEmpty(),
                    value = input,
                    onValueChange = { input = it },
                    onSubmit = { submit(input) },
                    onStop = viewModel::stop,
                    busy = state.isBusy && (!background || input.isBlank()),
                    placeholder = if (background) stringResource(R.string.personal_task_prompt)
                        else if (provider.kind == ProviderKind.MOCK) stringResource(R.string.start_offline_input)
                        else stringResource(R.string.message_placeholder, provider.chatTitle()),
                    attachments = attachments,
                    onAddAttachment = {
                        pickImages.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    },
                    onRemoveAttachment = { removed -> attachments = attachments.filterNot { it.id == removed.id } },
                    onVoiceMode = if (canTalk && selectedReferences.isEmpty()) ({ talking = true }) else null,
                    toolbar = {
                        if (canReference) IconButton(onClick = { references.pick() }, modifier = Modifier.testTag("ref-add")) {
                            Icon(AiIcons.Link, stringResource(R.string.ref_add))
                        }
                        // Dictation appends to what's typed; partial results update in place.
                        SpeechInput(onTranscript = { text, isFinal ->
                            val base = dictationBase ?: input.also { dictationBase = it }
                            input = listOf(base, text).filter { it.isNotBlank() }.joinToString(" ")
                            if (isFinal) dictationBase = null
                        }, onCancel = {
                            // Cancelled: back to what was typed before dictating.
                            dictationBase?.let { input = it }
                            dictationBase = null
                        })
                        if (provider.kind != ProviderKind.MOCK) {
                            ModelChip(viewModel, provider)
                        }
                        CapabilitiesButton(viewModel, provider, onManage = onOpenSettings)
                    },
                    modifier = Modifier
                        .widthIn(max = 840.dp)
                        .padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                )
            }
        }
    }

    profiles.singleOrNull { it.id == setupId }?.let { profile ->
        ChatProviderSetup(viewModel, profile, onDismiss = { setupId = null })
    }
    if (providerSheet) {
        ProviderSheet(
            profiles = profiles.sortedBy { it.emulatorAddress() },
            selectedId = provider.id,
            needsSetup = ::needsSetup,
            onSelect = { id ->
                val choice = profiles.single { it.id == id }
                if (needsSetup(choice)) setupId = id else {
                    if (id != provider.id) viewModel.runtime.selectEffort(provider, null)
                    viewModel.providers.select(id)
                }
                providerSheet = false
            },
            onManage = { providerSheet = false; onOpenSettings() },
            onDismiss = { providerSheet = false },
        )
    }
}

/** The provider as the chat's title, "Name ▾" (the model is on the composer's chip). */
@Composable
private fun ProviderButton(provider: ProviderProfile, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onClick)
            .heightIn(min = 40.dp)
            .padding(start = 8.dp, end = 4.dp)
            .testTag("provider-button"),
    ) {
        Text(provider.chatTitle(), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        Icon(DemoIcons.ArrowDropDown, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProviderSheet(
    profiles: List<ProviderProfile>,
    selectedId: String,
    needsSetup: (ProviderProfile) -> Boolean,
    onSelect: (String) -> Unit,
    onManage: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded)),
        // A sheet is its own window: expose its test tags to UI Automator (benchmarks) here too.
        modifier = Modifier.semantics { testTagsAsResourceId = true },
    ) {
        Text(
            stringResource(R.string.agent_provider),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
        )
        LazyColumn(Modifier.fillMaxWidth().testTag("chat-providers")) {
            items(profiles, key = { it.id }) { profile ->
                ListItem(
                    selected = profile.id == selectedId,
                    onClick = { onSelect(profile.id) },
                    supportingContent = {
                        // Protocol and model; an agent server picks its own model, so none is shown.
                        Text(listOfNotNull(profile.kind.label.takeIf { it != profile.name }, profile.model.ifBlank { null }).joinToString(" · "), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    },
                    trailingContent = when {
                        needsSetup(profile) -> ({ Icon(DemoIcons.Key, stringResource(R.string.no_key)) })
                        profile.emulatorAddress() -> ({ Text(stringResource(R.string.start_emulator)) })
                        else -> null
                    },
                    leadingContent = { RadioButton(selected = profile.id == selectedId, onClick = null) },
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp).testTag("provider-${profile.id}"),
                ) { Text(profile.chatTitle()) }
            }
            item {
                TextButton(onClick = onManage, modifier = Modifier.padding(16.dp)) {
                    Icon(DemoIcons.Tune, null, Modifier.size(AiSize.compactIcon))
                    Text("  " + stringResource(R.string.manage_providers))
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ModelChip(viewModel: ChatViewModel, provider: ProviderProfile) {
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var models by remember(provider.id) { mutableStateOf<List<String>>(emptyList()) }
    val modelName = provider.model.ifBlank { stringResource(R.string.default_model) }
    val compact = modelName.length > 8 || modelName.equals(provider.chatTitle(), ignoreCase = true)
    var error by remember(provider.id) { mutableStateOf<String?>(null) }

    Box {
        Surface(
            onClick = {
                open = true
                if (models.isEmpty()) scope.launch {
                    loading = true
                    error = null
                    runCatching { viewModel.listModels(provider) }
                        .onSuccess { models = it }
                        .onFailure { error = it.message }
                    loading = false
                }
            },
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.minimumInteractiveComponentSize().testTag("model-chip"),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(AiSpacing.s),
                modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            ) {
                if (compact) Icon(DemoIcons.AutoAwesome,
                    stringResource(R.string.pick_model) + " · " + modelName,
                    Modifier.size(AiSize.compactIcon), tint = MaterialTheme.colorScheme.primary)
                else Text(modelName, style = MaterialTheme.typography.labelLarge, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 76.dp))
                Icon(DemoIcons.ArrowDropDown, null, Modifier.size(AiSize.compactIcon))
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            if (compact && modelName !in models) Text(modelName, Modifier.widthIn(max = 280.dp).padding(16.dp),
                style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            when {
                loading -> Box(Modifier.padding(16.dp).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    LoadingIndicator(Modifier.size(32.dp))
                }
                error != null -> Text(
                    stringResource(R.string.list_models_failed, error.toString()),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(16.dp).widthIn(max = 280.dp),
                )
                models.isEmpty() -> Text(stringResource(R.string.no_models), Modifier.padding(16.dp))
            }
            dev.ai.elements.ui.chat.ReasoningEffortSelector(
                supported = viewModel.runtime.supportedEfforts(provider),
                selected = viewModel.runtime.selectedEffort(provider),
                onSelect = { effort ->
                    viewModel.runtime.selectEffort(provider, effort.takeUnless { it == viewModel.runtime.selectedEffort(provider) })
                    open = false
                },
            )
            models.forEach { model ->
                DropdownMenuItem(
                    text = { Text(model) },
                    onClick = {
                        if (model != provider.model) viewModel.runtime.selectEffort(provider, null)
                        viewModel.providers.upsert(provider.copy(model = model))
                        open = false
                    },
                    trailingIcon = if (model == provider.model) ({ RadioButton(selected = true, onClick = null) }) else null,
                )
            }
        }
    }
}

@Composable
internal fun chatToolLabels() = mapOf(
    "calculate" to stringResource(R.string.step_calculate),
    "web_search" to stringResource(R.string.step_search),
    "web_fetch" to stringResource(R.string.step_read),
    "search_knowledge" to stringResource(R.string.step_knowledge),
    "publish_artifact" to stringResource(R.string.step_file),
)
