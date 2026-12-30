package dev.ai.elements.demo

import dev.ai.elements.core.provider.withStreamCompletionCheck

import android.app.Application
import dev.ai.elements.scheduler.ScheduledWorkHost
import dev.ai.elements.scheduler.WorkRun
import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ToolApprover
import dev.ai.elements.core.config.McpServerStore
import dev.ai.elements.core.config.ProviderStore
import dev.ai.elements.core.mcp.McpApps
import dev.ai.elements.demo.data.AgentsStore
import dev.ai.elements.demo.data.AppSettings
import dev.ai.elements.demo.data.DemoPresets
import dev.ai.elements.demo.data.SkillsRepository
import dev.ai.elements.demo.tools.ClipboardTool
import dev.ai.elements.harness.runtime.FileTaskStore
import dev.ai.elements.harness.runtime.finalTextTaskPolicy
import dev.ai.elements.harness.runtime.guardedTaskPolicy
import dev.ai.elements.harness.runtime.reviewedTaskPolicy
import dev.ai.elements.harness.runtime.ReadReview
import dev.ai.elements.harness.runtime.TaskRuntime
import dev.ai.elements.harness.runtime.gatedTaskPolicy
import dev.ai.elements.harness.scheduler.ScheduledRoute
import dev.ai.elements.harness.scheduler.ScheduledTask
import dev.ai.elements.harness.scheduler.ScheduledTaskRuntimeHost
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Owns the agent so it outlives the UI: the chat and scheduled background runs
 * (`harness-scheduler`) use the same providers, capabilities and settings.
 */
class DemoApplication : Application(), ScheduledTaskRuntimeHost, ScheduledWorkHost {
    override suspend fun runScheduledWork(run: WorkRun) = BackgroundProbe.execute(this, run)

    val providers by lazy { ProviderStore(this, DemoPresets) }
    val mcpServers by lazy { McpServerStore(this, providers.secrets, clientCapabilities = McpApps.CLIENT_CAPABILITIES) }
    val agents by lazy { AgentsStore(this) }
    val settings by lazy { AppSettings(this) }
    internal val personalAutomation by lazy { PersonalAutomation(this) }
    internal val taskBudgets by lazy { TaskBudgetStore(filesDir.resolve("task-budgets.json")) }
    val skills by lazy { SkillsRepository(this) }
    /** The chat's run, followed by [AgentRunService]'s notification. */
    val agentRuns = AgentRunTracker()
    internal val taskAlertResumes = kotlinx.coroutines.flow.MutableStateFlow(0L)

    internal fun retryTaskAlerts() {
        taskAlertResumes.value++
    }

    /** Run notification cancellations on the application scope so `stopSelf()` cannot abort them. */
    internal fun cancelTask(taskId: String, runId: String) {
        taskScope.launch { tasks.cancel(taskId, runId) }
    }
    val runtime: AgentRuntime by lazy {
        AgentRuntime(
            this, providers, mcpServers, agents, skills,
            appTools = listOf(ClipboardTool(this)), taskRuntime = { tasks },
            wakeConsent = { owner -> personalAutomation.policy.value.consentFor(owner) },
            budgetLedger = { taskId -> taskBudgets.states.value[taskId] },
            sharedWithChat = { task ->
                personalAutomation.permitsChat(task) &&
                    (task.isActive || personalAutomation.reports.value.any { it.taskId == task.id && it.runId == task.runId })
            },
        )
    }

    private val taskScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    internal val dependentGoals by lazy { DependentGoals(this) }
    internal val connectedText by lazy { ConnectedTextQueue(this) }
    val tasks: TaskRuntime by lazy {
        val completion = finalTextTaskPolicy(runtime::taskPolicy) { task, reply ->
            runtime.requiresChatAnswer(task, reply)
        }
        TaskRuntime(
            taskScope, DeliveryBoundStore(
                FileTaskStore(filesDir.resolve("personal-tasks.json")),
                { personalAutomation.policy.value.channels },
                { task, channels -> personalAutomation.bindResult(task, channels) },
            ),
            policy = guardedTaskPolicy(gatedTaskPolicy(reviewedTaskPolicy(completion) { task, call ->
                val reading = agents.settings.value.research
                when {
                    !settings.personalMode.value || runtime.webScope(task, call, reading) == null -> ReadReview.INDIVIDUAL
                    call.location in reading.automaticPages -> ReadReview.AUTOMATIC
                    else -> ReadReview.GROUP
                }
            }) { task ->
                dependentGoals.waitingFor(task) ?: connectedText.waitingFor(task)
            }) { task -> runtime.hasParentGrant(task) && task.workspaceGrantValid(agents.settings.value) && dependentGoals.valid(task) },
            cancelRemote = runtime::cancelRemote,
            canReconnect = runtime::canReconnect,
            backend = { task, approver -> runtime.taskBackend(task, approver).withStreamCompletionCheck() },
        )
    }

    override fun onCreate() {
        super.onCreate()
        val power = getSystemService(android.os.PowerManager::class.java)
        fun resize() {
            taskScope.launch {
                tasks.setResourceCapacities(mapOf("local-inference" to if (power.isPowerSaveMode) 1 else 2))
            }
        }
        androidx.core.content.ContextCompat.registerReceiver(this, object : android.content.BroadcastReceiver() {
            override fun onReceive(context: android.content.Context, intent: android.content.Intent) = resize()
        }, android.content.IntentFilter(android.os.PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
            androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
        resize()
        taskScope.launch { observeTaskNotifications() }
        taskScope.launch { personalAutomation.start() }
        taskScope.launch { dependentGoals.observe() }
        taskScope.launch {
            try {
                taskBudgets.load()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Keep chat and classic flows usable even if the optional budget ledger is unreadable.
            }
        }
        taskScope.launch {
            try {
                tasks.setCoalesceFollowUps(true)
                tasks.restore()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The runtime exposes this through storageError. Keep Classic usable.
            }
            connectedText.observe()
        }
    }

    override fun scheduledBackend(approver: ToolApprover): ChatBackend = runtime.backend(approver, allowSearch = false, allowFallback = false, allowMemory = false, allowIdentity = false, allowUserProfile = false)

    override fun scheduledRoute(task: ScheduledTask): ScheduledRoute? {
        runtime.scheduler.destination(task.id)?.let { return ScheduledRoute(tasks, it.conversationId, it.agent) }
        if (!settings.personalMode.value || !runtime.canScheduleLocally) return null
        return ScheduledRoute(tasks, "schedule-${task.id}", "scheduled:${runtime.localTaskAgent}")
    }
}
