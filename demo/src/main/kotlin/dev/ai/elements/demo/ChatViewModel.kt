package dev.ai.elements.demo

import dev.ai.elements.core.provider.withStreamCompletionCheck

import android.app.Application
import android.net.Uri
import android.widget.Toast
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.demo.data.pdfAttachment
import dev.ai.elements.genui.a2ui.A2uiAction
import dev.ai.elements.genui.a2ui.toDataParts
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.ai.elements.core.auth.OAuthProvider
import dev.ai.elements.core.chat.ChatController
import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.harness.runtime.TaskInteraction
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Role
import dev.ai.elements.harness.ConversationSearch
import dev.ai.elements.harness.HistoryScope
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.catch
import dev.ai.elements.core.chat.ChatState
import dev.ai.elements.core.chat.InputResponse
import dev.ai.elements.harness.runtime.conversationBackend
import dev.ai.elements.core.chat.ToolApprover
import dev.ai.elements.core.chat.ToolDecision
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.core.mcp.McpAuthRequiredException
import dev.ai.elements.core.mcp.McpServerConfig
import dev.ai.elements.core.mcp.McpServerStatus
import dev.ai.elements.core.model.DataPart
import dev.ai.elements.core.model.FilePart
import dev.ai.elements.core.model.TextPart
import dev.ai.elements.demo.auth.SignInController
import dev.ai.elements.demo.data.Conversation
import dev.ai.elements.demo.data.ConversationRepository
import dev.ai.elements.genui.a2ui.send
import dev.ai.elements.mcpapps.McpAppModelContext
import dev.ai.elements.harness.runtime.TaskAction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import dev.ai.elements.harness.runtime.runSnapshot
import java.util.UUID

/**
 * App-wide state: providers, conversation history and the active chat.
 *
 * The [ChatController] resolves the backend from the selected provider on each
 * turn, so switching provider or model mid-conversation just works.
 */
private val ChatGptModels = listOf("gpt-5.5", "gpt-5.3-codex")

internal data class TaskPanel(
    val taskId: String? = null,
    val conversationId: String? = null,
    val runId: String? = null,
    val fromTask: Boolean = false,
    val allowLive: Boolean = false,
    val inspectCall: String? = null,
    val attentionAction: String? = null,
) {
    fun resolve(tasks: List<AgentTask>): AgentTask? = tasks.singleOrNull {
        it.id == taskId && (conversationId == null || it.conversationId == conversationId)
    }
}

class ChatViewModel(app: Application) : AndroidViewModel(app) {
    private val demo = app as DemoApplication
    val providers = demo.providers
    val settings = demo.settings
    private val repository = ConversationRepository(app)
    internal val taskRuntime = demo.tasks
    internal val automation get() = demo.personalAutomation
    /** Resolve only the original terminal steps while the active turn's transcript is elided. */
    internal fun priorSteps(task: AgentTask, report: TaskReport): List<StepSummary> {
        if (!task.isActive || task.runId == report.runId || task.id != report.taskId ||
            task.conversationId != report.conversationId || task.conversationId != conversationId.value) return emptyList()
        val source = taskRuntime.tasks.value.singleOrNull {
            it.id == task.id && it.runId == task.runId && it.conversationId == task.conversationId
        } ?: return emptyList()
        val attempt = source.attempts.singleOrNull { it.runId == report.runId && it.status == report.status }
            ?: return emptyList()
        val reply = source.runSnapshot(report.runId)?.messages?.singleOrNull() ?: return emptyList()
        return reply.stepSummaries(report.status == dev.ai.elements.core.chat.AgentTaskStatus.INTERRUPTED &&
            attempt.failure == "INTERRUPTED_AT_APPROVAL")
    }

    internal fun toolActivity(owner: String) = taskRuntime.tasks.map { tasks ->
        buildMap {
            for (task in tasks) task.runActivity(owner)?.let { put(task.id to task.runId, it) }
        }
    }.distinctUntilChanged()

    // Keep token-level updates in the detail page. The timeline only needs the current prompt and status.
    internal val taskSummaries = taskRuntime.tasks.map { tasks ->
        tasks.map { task ->
            if (task.isActive) {
                val prompt = task.messages.lastOrNull { it.role == Role.USER }?.text
                val origins = if (task.fromComposer) task.messages.filter { it.role == Role.USER }
                    .map { it.copy(parts = it.parts.filterIsInstance<TextPart>()) } else emptyList()
                task.copy(goal = prompt?.takeIf { it.isNotBlank() }?.followUpDisplayText() ?: task.goal,
                    messages = origins, followUps = if (task.fromComposer) task.followUps else emptyList())
            } else task
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    // A task can be the first action in a new thread. Keep its origin in history without
    // adding synthetic user or assistant turns to the next model request.
    val conversations = combine(repository.conversations, taskSummaries, automation.reports) { chats, tasks, reports ->
        val saved = chats.mapTo(mutableSetOf()) { it.id }
        val latest = reports.sortedBy { it.finishedAt }.associateBy { it.conversationId }
        val taskThreads = tasks.sortedBy { it.createdAt }.filter { saved.add(it.conversationId) }.map {
            Conversation(it.conversationId, it.goal.take(60), it.createdAt)
        }
        (chats + taskThreads).map { chat ->
            val report = latest[chat.id]
            if (report != null && report.finishedAt >= chat.updatedAt) {
                chat.copy(updatedAt = report.finishedAt, taskPreview = report.summary.ifBlank { report.goal })
            } else chat
        }.sortedByDescending { it.updatedAt }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _taskPanel = MutableStateFlow<TaskPanel?>(null)
    internal val taskPanel = _taskPanel.asStateFlow()
    internal fun openTasks(taskId: String? = null) { _taskPanel.value = TaskPanel(taskId) }
    internal fun openRun(
        conversationId: String, taskId: String, runId: String,
        fromTask: Boolean = false, allowLive: Boolean = false, inspectCall: String? = null,
        attentionAction: String? = null,
    ) {
        _taskPanel.value = TaskPanel(taskId, conversationId, runId, fromTask, allowLive && inspectCall == null, inspectCall, attentionAction)
    }

    internal fun openCenterRun(owner: String, taskId: String, runId: String) {
        if (owner != conversationId.value) return
        val task = taskRuntime.tasks.value.singleOrNull { it.conversationId == owner && it.id == taskId } ?: return
        if (!runtime.canOpenHandoff(task) || task.attempts.none { it.runId == runId }) return
        openRun(owner, taskId, runId, allowLive = true)
    }

    internal fun closeTasks() { _taskPanel.value = null }

    private val pendingGoal = MutableStateFlow<GoalDraft?>(null)
    internal val goalDraft = pendingGoal.asStateFlow()
    internal fun dismissGoal() { pendingGoal.value = null }

    private fun candidates(owner: String) = taskRuntime.tasks.value.filter {
        it.conversationId == owner && runtime.coordinates(it) &&
            (it.isActive || it.status == AgentTaskStatus.COMPLETED)
    }.map { it.copy(messages = emptyList(), followUps = emptyList(), input = null) }

    internal fun planAfter(instruction: String = "") {
        val owner = conversationId.value
        val choices = candidates(owner)
        if (choices.isEmpty() || !runtime.profileAllowed(providers.selected, agents.settings.value, true)) {
            Toast.makeText(demo, R.string.route_no_match, Toast.LENGTH_LONG).show()
            return
        }
        dismissSummary()
        pendingGoal.value = GoalDraft(owner, runtime.routeOwner(providers.selected), instruction, choices)
    }

    internal fun compareReports(pair: List<AgentTask>) {
        val owner = conversationId.value
        val choices = candidates(owner)
        if (!settings.personalMode.value || !runtime.canInvestigate(false) ||
            pair.size != 2 || pair.distinctBy { it.id }.size != 2 || pair.any { ref ->
                ref.conversationId != owner || choices.none {
                    it.id == ref.id && it.runId == ref.runId && it.status == AgentTaskStatus.COMPLETED
                }
            }) return
        pendingGoal.value = GoalDraft(owner, runtime.routeOwner(providers.selected),
            demo.getString(R.string.compare_prompt), choices,
            selected = pair.mapTo(linkedSetOf()) { it.id }, investigate = true)
    }

    internal fun startReadyGoal(expected: AgentTask) {
        viewModelScope.launch {
            taskAction {
                conversationId.value == expected.conversationId && settings.personalMode.value &&
                    demo.dependentGoals.release(expected)
            }
        }
    }

    internal fun suggestPlan(task: AgentTask) {
        val owner = conversationId.value
        val live = taskRuntime.tasks.value
        val actual = live.singleOrNull { it.id == task.id && it.runId == task.runId &&
            it.conversationId == owner && runtime.coordinates(it) } ?: return
        val choices = candidates(owner)
        val proposal = actual.nextSuggestion()
        val draft = if (proposal != null) {
            GoalDraft(owner, runtime.routeOwner(providers.selected), proposal, choices, selected = setOf(actual.id))
        } else {
            if (actual.status != AgentTaskStatus.FAILED || !actual.isDependentGoal) return
            val plan = actual.dependencies()
            val repair = plan.repair(live) { demo.dependentGoals.repairable(actual, it, allowWaiting = false) }
            // A replacement reruns the review chain and never treats the stale draft as evidence.
            val oldDraft = plan.required.last().taskId.takeIf { actual.isFinalStage }
            val inputs = plan.required.filterNot { it.taskId == oldDraft }
            val keep = repair.retained.map { it.taskId }.filterNot { it == oldDraft }.toSet()
            GoalDraft(owner, runtime.routeOwner(providers.selected), actual.goal,
                choices.filter { it.id != oldDraft && demo.dependentGoals.repairable(actual, it, allowWaiting = true) }
                    .sortedBy { candidate -> inputs.indexOfFirst { it.taskId == candidate.id }.takeIf { it >= 0 } ?: Int.MAX_VALUE },
                nonce = "repair-${actual.id}-${actual.runId}",
                repairOf = dev.ai.elements.harness.runtime.TaskDependency(actual.id, actual.runId),
                selected = keep, repairInputs = inputs, staged = actual.isDraftStage || actual.isFinalStage,
                review = actual.reviewBeforeJoin, tomorrow = actual.stageDeadline > 0)
        }
        dismissSummary()
        pendingGoal.value = draft
    }

    internal fun nextReviewTime() = demo.dependentGoals.clock().let { nextGoalMorning(it.millis(), it.zone) }

    internal fun confirmGoal(
        draft: GoalDraft, ids: Set<String>, text: String, review: Boolean,
        staged: Boolean = false, finalAt: Long = 0, loop: Boolean = false, useNote: Boolean = false, recover: Boolean = false,
        investigate: Boolean = false, extra: Boolean = false,
    ) {
        if (pendingGoal.value !== draft || !pendingGoal.compareAndSet(draft, null)) return
        viewModelScope.launch {
            taskAction {
                if (conversationId.value != draft.conversation || !settings.personalMode.value ||
                    runtime.routeOwner(providers.selected) != draft.owner || text.trim().length !in 1..2000 ||
                    ids.size !in 1..4) return@taskAction false
                if (investigate && (staged || draft.repairOf != null || recover || useNote || ids.size != 2))
                    return@taskAction false
                val note = if (useNote) runtime.pinGoalNote() else ""
                if (conversationId.value != draft.conversation || runtime.routeOwner(providers.selected) != draft.owner)
                    return@taskAction false
                val sources = draft.resolve(ids) ?: return@taskAction false
                val live = taskRuntime.tasks.value
                if (sources.size != ids.size || sources.any { expected ->
                        live.none { it.id == expected.id && it.runId == expected.runId &&
                            it.conversationId == draft.conversation && runtime.coordinates(it) }
                    }) return@taskAction false
                val plan = dev.ai.elements.harness.runtime.TaskDependencies.capture(draft.conversation, sources)
                val chain = staged || (investigate && loop)
                if (chain || draft.repairOf != null) {
                    require(finalAt >= 0)
                    taskRuntime.submitStagesOnce(draft.conversation, "review-" + draft.nonce,
                        if (chain) 2 else 1, draft.repairOf) { index, earlier ->
                        check(runtime.routeOwner(providers.selected) == draft.owner)
                        // Recheck while the runtime owns the queue lock. A dialog can outlive a source.
                        draft.repairOf?.let { target ->
                            val failed = taskRuntime.tasks.value.single { it.id == target.taskId && it.runId == target.runId }
                            check(failed.status == AgentTaskStatus.FAILED && failed.conversationId == draft.conversation &&
                                failed.isDependentGoal && runtime.coordinates(failed) &&
                                sources.all { source ->
                                    demo.dependentGoals.repairable(failed, source, allowWaiting = source.id !in draft.selected)
                                })
                        }
                        val key = if (index == 0) runtime.goalRoute(
                            plan, review, draft = staged, note = note,
                            investigateAt = if (investigate) 0L else null, extra = extra,
                        ) else {
                            val links = dev.ai.elements.harness.runtime.TaskDependencies.capture(draft.conversation, sources + earlier)
                            runtime.goalRoute(links, false, finalAt = finalAt, loop = loop, note = note)
                        }
                        dev.ai.elements.harness.runtime.TaskStage(key, text.trim())
                    }
                } else taskRuntime.submitOnce(draft.conversation, runtime.goalRoute(
                    plan, review, note = note, recover = recover, investigateAt = finalAt.takeIf { investigate }, extra = extra,
                ), text.trim(), "after-" + draft.nonce)
                true
            }
        }
    }

    internal fun proposeGoalMemory(task: AgentTask) {
        viewModelScope.launch {
            taskAction {
                val owner = runtime.notebooks.owner(providers.selected)
                val current = taskRuntime.tasks.value.singleOrNull {
                    it.conversationId == conversationId.value && it.id == task.id && it.runId == task.runId &&
                        it.isFinalStage && it.status == AgentTaskStatus.COMPLETED && runtime.coordinates(it)
                } ?: return@taskAction false
                val answer = current.messages.last().parts.filterIsInstance<TextPart>().single { it.id == "checked" }.text
                val text = maskText(answer).take(360)
                val candidate = dev.ai.elements.harness.memory.MemoryCandidate(
                    id = "goal-${current.runId}", file = "goals.md",
                    action = dev.ai.elements.harness.memory.MemoryAction.ADD, proposedText = text,
                    source = dev.ai.elements.harness.memory.MemorySource(
                        current.conversationId, current.messages.last().id, current.id, current.runId, text,
                        System.currentTimeMillis(),
                    ),
                )
                val result = runtime.notebooks.proposeCandidate(owner, candidate)
                if (result.status != dev.ai.elements.harness.memory.ProposalStatus.QUEUED) return@taskAction false
                Toast.makeText(demo, R.string.goal_memory_pending, Toast.LENGTH_LONG).show()
                true
            }
        }
    }

    private fun proposal(owner: String): dev.ai.elements.core.agent.AgentTool? {
        if (!settings.personalMode.value || runtime.selectedDevice.value != null) return null
        val frozen = candidates(owner)
        if (frozen.isEmpty()) return null
        return CoordinationProposal(owner, frozen) { request ->
            val current = taskRuntime.tasks.value
            conversationId.value == owner && settings.personalMode.value &&
                settings.executionMode.value == dev.ai.elements.demo.data.ExecutionMode.AUTO &&
                pendingGoal.value == null && request.choices.all { before ->
                    current.any { it.id == before.id && it.runId == before.runId &&
                        it.conversationId == owner && runtime.coordinates(it) }
                } && pendingCommand.compareAndSet(null, request)
        }
    }

    private val pendingCommand = MutableStateFlow<TaskCommand?>(null)
    internal val command = pendingCommand.asStateFlow()

    /** A recognized command stays local. Explicit IDs take priority over goal matching. */
    internal fun routeCommand(text: String): Boolean {
        val owner = conversationId.value
        if (settings.personalMode.value) {
            dependentInstruction(text)?.let {
                planAfter(it)
                return true
            }
            if (wantsSummary(text)) {
                showSummary()
                return true
            }
            val coordination = coordinationIntent(text)
            if (coordination != null) {
                val owned = taskRuntime.tasks.value.filter {
                    it.conversationId == owner && runtime.coordinates(it) &&
                        (it.isActive || it.status == AgentTaskStatus.COMPLETED)
                }
                val choices = coordination.candidates(owned)
                if (choices.isEmpty() || coordination.instruction.isBlank()) {
                    Toast.makeText(demo, R.string.route_no_match, Toast.LENGTH_LONG).show()
                    return true
                }
                pendingCommand.value = TaskCommand(owner, TaskAction.FOLLOW_UP, coordination.instruction,
                    choices, target = choices.singleOrNull(), conversational = true, revise = coordination.revise)
                return true
            }
        }
        val intent = taskIntent(text) ?: return false
        runtime.detach(owner)
        viewModelScope.launch {
            if (intent.action == TaskAction.CLARIFY) {
                Toast.makeText(demo, R.string.route_usage, Toast.LENGTH_LONG).show()
                return@launch
            }
            val route = runtime.router.route(owner, text) { intent }
            if (owner != conversationId.value) return@launch
            val candidates = (route.task?.let { listOf(it) } ?: route.choices).filter { task ->
                when (intent.action) {
                    TaskAction.STOP -> task.isActive
                    TaskAction.FOLLOW_UP -> task.isActive || task.status == AgentTaskStatus.COMPLETED
                    else -> true
                }
            }
            if (candidates.isEmpty()) {
                Toast.makeText(demo, R.string.route_no_match, Toast.LENGTH_LONG).show()
                return@launch
            }
            val prompt = TaskCommand(owner, intent.action, route.text, candidates)
            pendingCommand.value = prompt
            route.task?.let { selectCommandTarget(prompt, it) }
        }
        return true
    }

    private val summaryOwner = MutableStateFlow<String?>(null)
    internal val summary = summaryOwner.asStateFlow()
    internal fun showSummary() { summaryOwner.value = conversationId.value }
    internal fun dismissSummary() { summaryOwner.value = null }
    internal fun dismissCommand() { pendingCommand.value = null; dismissSummary(); dismissGoal() }

    internal fun selectCommandTarget(prompt: TaskCommand, task: AgentTask) {
        if (pendingCommand.value !== prompt || conversationId.value != prompt.conversationId) return
        val owned = prompt.choices.singleOrNull { it.id == task.id && it.runId == task.runId } ?: return
        if (prompt.action == TaskAction.INSPECT) {
            dismissCommand()
            if (runtime.router.resolveTarget(prompt.conversationId, owned.id)?.runId == owned.runId) {
                openTasks(owned.id)
            } else Toast.makeText(demo, R.string.personal_task_changed, Toast.LENGTH_SHORT).show()
        } else {
            pendingCommand.value = prompt.copy(target = owned)
        }
    }

    internal fun editGoal(task: AgentTask) {
        val current = taskRuntime.tasks.value.singleOrNull {
            it.id == task.id && it.runId == task.runId && it.conversationId == conversationId.value
        } ?: return
        if (!runtime.coordinates(current)) return
        dismissSummary()
        pendingCommand.value = TaskCommand(current.conversationId, TaskAction.FOLLOW_UP, "",
            listOf(current), current, conversational = true, revise = true)
    }

    internal fun confirmCommand(prompt: TaskCommand, replacement: String = prompt.text) {
        val task = prompt.target ?: return
        if (pendingCommand.value !== prompt || conversationId.value != prompt.conversationId) return
        dismissCommand()
        viewModelScope.launch {
            val accepted = taskAction {
                if (conversationId.value != prompt.conversationId) return@taskAction false
                if (prompt.proposed && (!settings.personalMode.value ||
                        settings.executionMode.value != dev.ai.elements.demo.data.ExecutionMode.AUTO)) return@taskAction false
                if (prompt.revise) return@taskAction taskRuntime.reviseGoal(task, replacement) {
                    conversationId.value == prompt.conversationId && runtime.coordinates(it)
                }
                if (prompt.conversational && !runtime.coordinates(task)) return@taskAction false
                when (prompt.action) {
                    TaskAction.STOP -> runtime.router.cancel(prompt.conversationId, task.id, task.runId)
                    TaskAction.FOLLOW_UP -> runtime.router.followUp(prompt.conversationId, task.id, task.runId, prompt.text)
                    else -> false
                }
            }
            if (accepted && conversationId.value == prompt.conversationId) {
                if (prompt.conversational) Toast.makeText(demo,
                    if (prompt.revise) R.string.coord_revised else R.string.coord_sent, Toast.LENGTH_SHORT).show()
                else openTasks(task.id)
            }
        }
    }

    /** Capture the destination before suspending, even if the user opens another chat. */
    internal fun delegate(text: String, onComplete: (Boolean) -> Unit) {
        val parent = conversationId.value
        val agent = runCatching {
            if (settings.personalMode.value && runtime.selectedDevice.value == null &&
                agents.settings.value.onlineOwner.isNotEmpty()) runtime.onlineAgent() else runtime.chatTaskAgent()
        }
        viewModelScope.launch {
            onComplete(taskAction {
                taskRuntime.submitFromMessage(parent, agent.getOrThrow(), text.trim(), newComposerMessageId())
                true
            })
        }
    }

    internal fun launchReadGoal(query: String, target: String, interpret: Boolean, finished: (Boolean) -> Unit) {
        val conversation = conversationId.value
        viewModelScope.launch {
            finished(taskAction {
                check((if (interpret) runtime.interpretedAgent() else runtime.evidenceAgent()) == target)
                openTasks(taskRuntime.submit(conversation, target, query))
                true
            })
        }
    }

    internal fun launchParallel(spec: ParallelSpec, expectedAgent: String, finished: (Boolean) -> Unit) {
        val conversation = conversationId.value
        viewModelScope.launch {
            finished(taskAction {
                check(runtime.parallelRoute().key(spec) == expectedAgent)
                val id = taskRuntime.submit(conversation, expectedAgent, spec.goal)
                openTasks(id)
                true
            })
        }
    }

    internal val waitingRequests = taskRuntime.tasks.map { rows -> rows.filter { it.needsAttention } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(), emptyList())

    internal fun approveReads(batch: List<TaskInteraction>, failed: () -> Unit) {
        viewModelScope.launch {
            if (!taskAction {
                taskRuntime.approveGroup(batch) {
                    conversationId.value == it.conversationId && demo.settings.personalMode.value && runtime.ownsChatTask(it)
                }
            }) failed()
        }
    }

    internal fun approveSite(request: TaskInteraction, host: String, failed: () -> Unit) {
        val agent = runtime
        val settings = demo.settings
        viewModelScope.launch {
            if (!taskAction {
                if (conversationId.value != request.conversationId || !settings.personalMode.value) return@taskAction false
                taskRuntime.approveForRun(request, host, 2) { task, call ->
                    if (settings.personalMode.value) agent.webScope(task, call) else null
                }
            }) failed()
        }
    }

    internal fun revokeSite(id: String, run: String) {
        viewModelScope.launch { taskRuntime.revokeApprovalScope(id, run) }
    }

    internal fun respondInChat(
        request: TaskInteraction, approval: Boolean?, input: InputResponse?, failed: () -> Unit,
    ) {
        fun allowed(task: AgentTask) = conversationId.value == request.conversationId && runtime.canRespondInChat(task)
        viewModelScope.launch {
            if (!taskAction {
                when {
                    approval != null && input == null -> taskRuntime.decideFromParent(request, approval, ::allowed)
                    approval == null && input != null -> taskRuntime.answerFromParent(request, input, ::allowed)
                    else -> false
                }
            }) failed()
        }
    }

    internal suspend fun taskAction(action: suspend () -> Boolean): Boolean = try {
        action().also { accepted ->
            if (!accepted) Toast.makeText(demo, R.string.personal_task_changed, Toast.LENGTH_SHORT).show()
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        Toast.makeText(demo, R.string.personal_action_error, Toast.LENGTH_LONG).show()
        false
    }

    val mcpServers = demo.mcpServers
    val agents = demo.agents
    val skills = demo.skills

    /** Each turn: the selected provider with the enabled skills, MCP servers and sub-agents. */
    val runtime = demo.runtime

    private val _conversationId = MutableStateFlow(settings.singleChat.value ?: newId())
    val conversationId: StateFlow<String> = _conversationId.asStateFlow()

    private var historyOwners = emptyMap<String, String>()
    private var memoryTurnOwners = emptyMap<String, String>()
    private val chat = ChatController(backend = { approver ->
        val delegate = chatBackend(approver).withStreamCompletionCheck()
        ChatBackend { history ->
            delegate.stream(history).catch { error ->
                if (error !is dev.ai.elements.core.chat.ChatBackendException) throw error
                val label = when {
                    error.isOutputTruncated -> R.string.chat_truncated
                    error.isStreamIncomplete -> R.string.chat_incomplete
                    else -> throw error
                }
                emit(ChatEvent.Error(demo.getString(label)))
            }
        }
    }, scope = viewModelScope)

    internal fun memoryTurns(profile: ProviderProfile): List<dev.ai.elements.harness.HistoryTurn> {
        val conversation = conversationId.value
        val owner = runtime.notebooks.owner(profile)
        val historyGrant = runtime.historyGrant(profile, task = false)
        val scope = HistoryScope(owner, conversation)
        val messages = controller.state.value.messages
        return buildList {
            for (i in 1 until messages.size) {
                val user = messages[i - 1]
                val reply = messages[i]
                if (user.role != Role.USER || reply.role != Role.ASSISTANT) continue
                val ownedByNotebook = memoryTurnOwners[reply.id] == "$owner:$conversation:${user.id}"
                val ownedByHistory = historyGrant != null && historyOwners[reply.id] == "$historyGrant:$conversation:${user.id}"
                if (ownedByNotebook || ownedByHistory) add(dev.ai.elements.harness.HistoryTurn(scope, user, reply))
            }
        }
    }

    private fun recordTurnOwner(
        owner: String,
        profile: ProviderProfile,
        history: List<Message>,
        memoryGrant: String?,
        historyGrant: String?,
        failed: Boolean,
    ) {
        val reply = controller.state.value.messages.lastOrNull()
        val request = history.lastOrNull()
        if (failed || conversationId.value != owner || providers.selected != profile ||
            request?.role != Role.USER || reply?.role != Role.ASSISTANT ||
            controller.state.value.messages.getOrNull(history.lastIndex)?.id != request.id
        ) return
        if (historyGrant != null && runtime.historyGrant(profile, task = false) == historyGrant) {
            historyOwners = historyOwners + (reply.id to "$historyGrant:$owner:${request.id}")
        }
        if (memoryGrant != null && runtime.notebooks.valid(profile, memoryGrant)) {
            val notebookOwner = memoryGrant.substringBefore(':')
            memoryTurnOwners = memoryTurnOwners + (reply.id to "$notebookOwner:$owner:${request.id}")
        }
    }

    private fun chatBackend(approver: ToolApprover) = ChatBackend { incoming ->
        val owner = conversationId.value
        val profile = providers.selected
        val recipient = runtime.routeOwner(profile)
        val reading = agents.settings.value.research
        val personal = settings.personalMode.value
        fun current() = conversationId.value == owner && providers.selected == profile &&
            runtime.routeOwner(profile) == recipient && agents.settings.value.research == reading &&
            settings.personalMode.value == personal && runtime.selectedDevice.value == null
        val history = incoming.forRecipientTurn(recipient)
        val target = settings.executionMode.value.target(
            runtime.canDelegate, textOnly = history.lastOrNull()?.parts?.all { it is TextPart } == true,
        )
        val grant = runtime.historyGrant(profile, task = false)
        val memoryGrant = runtime.notebooks.binding(profile, agents.settings.value)
        when {
            target == SendTarget.ROUTER -> {
                val handoff = if (personal && runtime.selectedDevice.value == null) {
                    { current() && settings.executionMode.value == dev.ai.elements.demo.data.ExecutionMode.AUTO }
                } else null
                fun desk() = runtime.frontDesk(owner, approver, proposal(owner), handoff,
                    reportInChat = dev.ai.elements.harness.runtime.DeliveryChannel.CHAT in automation.policy.value.channels)
                val last = history.lastOrNull()
                if (handoff != null && runtime.canScheduleLocally && last?.role == Role.USER &&
                    last.parts.all { it is TextPart } && requestsBackground(last.text)) {
                    val worker = runtime.chatTaskAgent(composed = false)
                    runtime.router.conversationBackend(
                        conversationId = owner, mode = { dev.ai.elements.harness.runtime.ExecutionMode.BACKGROUND },
                        inlineBackend = { runtime.backend(approver) },
                        routerBackend = ::desk,
                        backgroundAgent = worker,
                        stillAuthorized = { handoff() && worker == runtime.chatTaskAgent(composed = false) },
                        formatReceipt = { _, run ->
                            demo.getString(if (automation.policy.value.reportsToChat(run)) R.string.handoff_accepted
                                else R.string.handoff_center)
                        },
                    ).stream(history)
                } else desk().stream(history)
            }
            grant == null -> flow {
                var failed = false
                val bound = runtime.withBackgroundToolResults(
                    owner, profile, runtime.withHumanFeedback(owner, profile, runtime.primaryChat(profile, approver, current = ::current)),
                )
                bound.stream(history).collect { event ->
                    if (event is ChatEvent.Error) failed = true
                    emit(event)
                }
                recordTurnOwner(owner, profile, history, memoryGrant, historyGrant = null, failed = failed)
            }
            else -> flow {
                val owners = historyOwners
                fun allowed() = conversationId.value == owner && providers.selected == profile &&
                    runtime.historyGrant(profile, task = false) == grant
                val recall = ConversationSearch(HistoryScope(grant, owner), ::allowed) { scope ->
                    history.searchableTurns(scope, owners)
                }
                var failed = false
                val bound = runtime.withBackgroundToolResults(
                    owner, profile, runtime.withHumanFeedback(owner, profile, runtime.primaryChat(profile, approver, recall, ::current)),
                )
                bound.stream(history).collect { event ->
                    if (event is ChatEvent.Error) failed = true
                    emit(event)
                }
                // The controller publishes the active reply before the upstream flow completes.
                // Keep ownership outside Message.metadata so no protocol can forward it.
                recordTurnOwner(owner, profile, history, memoryGrant, historyGrant = grant, failed = failed)
            }
        }
    }

    /** For voice mode, which drives the conversation itself (persistence follows its state). */
    val controller: ChatController get() = chat
    val chatState: StateFlow<ChatState> = chat.state

    init {
        viewModelScope.launch { skills.refresh() }
        viewModelScope.launch {
            historyOperation { repository.load() }
            settings.singleChat.value?.let { id ->
                if (!chat.state.value.isBusy && chat.state.value.messages.isEmpty()) {
                    repository.get(id)?.let {
                        historyOwners = it.historyOwners
                        chat.load(it.messages)
                    }
                }
            }
            // Persist every settled turn (not each streamed delta), and let the run notification follow.
            var wasBusy = false
            demo.agentRuns.stop = { viewModelScope.launch { chat.stop() } }
            chat.state.collect { state ->
                if (!state.isBusy && state.messages.isNotEmpty()) historyOperation { persist(state) }
                demo.agentRuns.update(state, ConversationRepository.titleFor(state.messages).ifBlank { demo.getString(R.string.app_name) })
                if (state.isBusy && !wasBusy) AgentRunService.start(demo)
                wasBusy = state.isBusy
            }
        }
    }

    internal fun references() = ReferenceCatalog(this, demo)

    internal suspend fun sendWithReferences(
        text: String, attachments: List<FilePart>, target: SendTarget,
        catalog: ReferenceCatalog, selected: List<DraftReference>,
    ): Boolean {
        val owner = conversationId.value
        val profile = providers.selected
        val background = target == SendTarget.TASK
        if (text.isBlank() || !catalog.current()) return false
        val context = catalog.prepare(selected, background)
        if (conversationId.value != owner || !catalog.current() || providers.selected != profile ||
            !runtime.profileAllowed(profile, agents.settings.value, background)) return false
        if (background) {
            if (attachments.isNotEmpty() || !runtime.canDelegate || runtime.selectedDevice.value != null ||
                agents.settings.value.onlineOwner.isNotEmpty()) return false
            taskRuntime.submitFromMessage(owner, runtime.chatTaskAgent(), text.trim(), newComposerMessageId(), listOf(context))
            return true
        }
        if (chat.state.value.isBusy) return false
        runtime.detach(owner)
        return chat.send(text, attachments, data = takeAppContext() + context)
    }

    fun send(text: String, attachments: List<FilePart> = emptyList()): Boolean {
        if (text.isNotBlank() || attachments.isNotEmpty()) runtime.detach(conversationId.value)
        return chat.send(text, attachments, data = takeAppContext())
    }

    // MCP Apps: each view's latest `ui/update-model-context`, sent with the next user turn.
    private val appContext = mutableMapOf<String, DataPart>()

    fun setMcpAppContext(context: McpAppModelContext) = synchronized(appContext) { appContext[context.toolCallId] = context.toDataPart() }

    private fun takeAppContext(): List<DataPart> = synchronized(appContext) { appContext.values.toList().also { appContext.clear() } }
    fun respondToApproval(toolCallId: String, approved: Boolean) = chat.respondToApproval(toolCallId, approved)
    fun respondToDecision(toolCallId: String, decision: ToolDecision) = chat.respondToApproval(toolCallId, decision)
    fun respondToInput(requestId: String, response: InputResponse) = chat.respondToInput(requestId, response)

    /** A user's action on an agent-sent A2UI surface, back to the agent over the provider's protocol. */
    fun sendA2uiAction(action: A2uiAction): Boolean = chat.send(action)

    private data class PendingPdf(val action: A2uiAction, val conversation: String, val provider: ProviderProfile)
    private var pendingPdf: PendingPdf? = null

    internal fun beginA2uiPdf(action: A2uiAction): Boolean {
        val provider = providers.selected
        if (provider.kind !in setOf(ProviderKind.AG_UI, ProviderKind.AGENT_SERVER) || pendingPdf != null) return false
        pendingPdf = PendingPdf(action, conversationId.value, provider)
        return true
    }

    internal fun finishA2uiPdf(uri: Uri?) {
        val request = pendingPdf ?: return
        pendingPdf = null
        if (uri == null) return
        viewModelScope.launch {
            val file = demo.pdfAttachment(uri)
            if (request.conversation != conversationId.value || request.provider != providers.selected) return@launch
            if (file == null) {
                Toast.makeText(demo, R.string.a2ui_pdf_read_failed, Toast.LENGTH_LONG).show()
                return@launch
            }
            chat.send(request.action.userMessage ?: request.action.name, listOf(file), request.action.toDataParts())
        }
    }
    fun stop() = chat.stop()
    fun selectVersion(messageId: String, index: Int) = chat.selectVersion(messageId, index)
    fun restoreCheckpoint(messageId: String) = chat.restoreCheckpoint(messageId)
    fun removeQueued(id: String) = chat.removeQueued(id)
    fun sendQueuedNow(id: String) = chat.sendQueuedNow(id)
    fun regenerate() = chat.regenerate()
    fun dismissError() = chat.dismissError()

    fun newChat() {
        if (settings.singleChat.value != null) return
        dismissCommand()
        runtime.detach(conversationId.value)
        synchronized(appContext) { appContext.clear() }
        runtime.newSession()
        historyOwners = emptyMap()
        memoryTurnOwners = emptyMap()
        chat.load(emptyList())
        _conversationId.value = newId()
    }

    fun open(id: String) {
        if (settings.singleChat.value != null) return
        val conversation = conversations.value.firstOrNull { it.id == id } ?: return
        dismissCommand()
        runtime.detach(conversationId.value)
        synchronized(appContext) { appContext.clear() }
        _conversationId.value = id
        runtime.newSession()
        historyOwners = conversation.historyOwners
        memoryTurnOwners = emptyMap()
        chat.load(conversation.messages)
    }

    fun delete(id: String) {
        if (settings.singleChat.value == id) return
        viewModelScope.launch {
            val owned = taskRuntime.tasks.value.filter { it.conversationId == id }
            if (owned.any { it.isActive }) {
                Toast.makeText(demo, R.string.personal_delete_active, Toast.LENGTH_LONG).show()
                return@launch
            }
            val subscribed = try {
                automation.hasSubscriptions(id)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                Toast.makeText(demo, R.string.personal_storage_error, Toast.LENGTH_LONG).show()
                return@launch
            }
            if (subscribed) {
                Toast.makeText(demo, R.string.automation_delete_blocked, Toast.LENGTH_LONG).show()
                return@launch
            }
            if (!historyOperation { repository.load() }) return@launch
            val removed = taskAction {
                taskRuntime.forgetConversation(id) { task -> runtime.clearTaskData(listOf(task)) }
            }
            if (!removed) return@launch
            // Its AG-UI event logs go with it (the app's retention policy).
            repository.get(id)?.messages.orEmpty()
                .mapNotNull { dev.ai.elements.core.protocol.agui.AgUiEventLog.runsOf(it)?.first }.toSet()
                .forEach { runtime.agUiEventLog.delete(it) }
            runtime.clearBackgroundToolResults(id)
            if (!historyOperation { repository.delete(id) }) return@launch
            if (id == _conversationId.value) newChat()
        }
    }

    suspend fun listModels(profile: ProviderProfile): List<String> = when {
        profile.kind == dev.ai.elements.core.config.ProviderKind.A2A -> listOf(runtime.a2aAgent(profile.baseUrl).card().name())
        profile.kind == dev.ai.elements.core.config.ProviderKind.ACP -> listOf(runtime.acpAgent(profile.baseUrl).displayName())
        // The ChatGPT backend has no public model list; offer the plan's current models.
        profile.oauth == OAuthProvider.CHATGPT -> { providers.tokenSource(profile).fresh(); ChatGptModels }
        profile.usesTokens -> profile.listModels(providers.tokenSource(profile).fresh().accessToken)
        else -> profile.listModels(providers.apiKey(profile.id))
    }

    val signIn = SignInController(app, providers, viewModelScope)

    // --- Capabilities: MCP servers, skills, agents ------------------------------------------

    /** Last connection check per MCP server (null while checking). */
    private val _mcpStatus = MutableStateFlow<Map<String, McpServerStatus?>>(emptyMap())
    val mcpStatus: StateFlow<Map<String, McpServerStatus?>> = _mcpStatus.asStateFlow()

    fun checkMcp(server: McpServerConfig) {
        _mcpStatus.update { it + (server.id to null) }
        viewModelScope.launch {
            val client = mcpServers.client(server)
            val status = try {
                val tools = client.listTools()
                McpServerStatus.Connected(tools, client.serverInfo, client.protocolVersion)
            } catch (e: McpAuthRequiredException) {
                McpServerStatus.NeedsSignIn(e)
            } catch (e: Exception) {
                McpServerStatus.Failed(e.message ?: e.javaClass.simpleName)
            }
            _mcpStatus.update { it + (server.id to status) }
        }
    }

    fun signInMcp(activity: android.app.Activity, server: McpServerConfig) {
        val challenge = (_mcpStatus.value[server.id] as? McpServerStatus.NeedsSignIn)?.error
        signIn.signInMcp(activity, mcpServers, server, challenge) { checkMcp(server) }
    }

    fun removeMcp(id: String) {
        mcpServers.remove(id)
        _mcpStatus.update { it - id }
    }

    /** Install a skill `.zip`; returns its name, or throws with why it is not a valid skill. */
    suspend fun installSkill(uri: android.net.Uri): String = skills.install(uri).name

    fun uninstallSkill(name: String) = viewModelScope.launch { skills.uninstall(name) }

    /** Name and description from a remote agent's A2A card. */
    suspend fun agentCard(url: String) = runtime.a2aAgent(url).card()

    private suspend fun historyOperation(block: suspend () -> Unit): Boolean = try {
        block()
        true
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        Toast.makeText(demo, R.string.chat_storage_error, Toast.LENGTH_LONG).show()
        false
    }

    private suspend fun persist(state: ChatState) {
        val id = _conversationId.value
        val existing = repository.get(id)
        if (existing?.messages == state.messages) return
        repository.save(
            Conversation(
                id = id,
                title = existing?.title ?: ConversationRepository.titleFor(state.messages),
                updatedAt = System.currentTimeMillis(),
                providerId = providers.selected.id,
                messages = state.messages,
                historyOwners = historyOwners.filterKeys(state.messages.mapTo(mutableSetOf()) { it.id }::contains),
            ),
        )
    }

    private fun newId() = UUID.randomUUID().toString()
}
