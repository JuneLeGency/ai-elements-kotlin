package dev.ai.elements.harness.runtime

import dev.ai.elements.core.agent.AgentTool
import dev.ai.elements.core.agent.Capability
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.model.ToolState
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/**
 * Per-run admission and execution limits. Resource keys are exclusive across this runtime.
 * A timeout includes user waits. Token accounting depends on usage reported by the provider,
 * so the last model call may exceed the threshold. Use [selectedCapabilities] to enforce local
 * tool limits before invocation, including providers which buffer events on other dispatchers.
 * No client-side budget can revoke a remote action that already ran.
 *
 * maxTask* limits include all prior attempts, including follow-ups. Opt into [allowLocalRestart]
 * only for local backends whose effects are all guarded by [selectedCapabilities]. A tool outside
 * [readOnlyTools] irrevocably closes that attempt's restart window before the execution begins.
 * List only deterministic, safe-to-reuse reads. On restart, matching calls can reuse their result.
 * When [allowedTools] equals [readOnlyTools], a single unedited approval in a restartable
 * run can reopen recovery after the matching approved call's final nonempty output is saved.
 * Approval itself is never reused. Pending, edited or overlapping grants remain fenced.
 */
data class TaskPolicy(
    val resources: Set<String> = emptySet(),
    val timeoutMillis: Long? = null,
    val maxToolCalls: Int? = null,
    val maxTokens: Long? = null,
    val allowedTools: Set<String>? = null,
    val maxTaskMillis: Long? = null,
    val maxTaskToolCalls: Int? = null,
    val maxTaskTokens: Long? = null,
    val allowLocalRestart: Boolean = false,
    val readOnlyTools: Set<String> = emptySet(),
    /** Remote handoff requires human consent. After acceptance, only a peer can confirm a stop. */
    val confirmRemoteCancel: Boolean = false,
) {
    init {
        require(resources.none { it.isBlank() })
        require(timeoutMillis == null || timeoutMillis > 0)
        require(maxToolCalls == null || maxToolCalls >= 0)
        require(maxTokens == null || maxTokens >= 0)
        require(maxTaskMillis == null || maxTaskMillis > 0)
        require(maxTaskToolCalls == null || maxTaskToolCalls >= 0)
        require(maxTaskTokens == null || maxTaskTokens >= 0)
    }
}

/** Payload-free result of one attempted run. Caller-supplied prompts and provider errors stay local. */
data class RunMetrics(
    val taskId: String,
    val runId: String,
    val status: AgentTaskStatus,
    val queuedMillis: Long,
    val durationMillis: Long,
    val toolCalls: Int,
    val tokens: Long,
    val failure: RunFailure?,
)

enum class RunFailure { TIMEOUT, TOOL_LIMIT, TOKEN_LIMIT, TOOL_NOT_ALLOWED, EMPTY_REPLY, BACKEND, POLICY }

/**
 * Creates only the selected capability groups, in order. Use inside the harness's capabilities
 * factory so context, tools and mutable state are scoped to this task. Tool metadata and approval
 * requirements pass through unchanged. An empty allow-list exposes no tools.
 */
suspend fun selectedCapabilities(
    enabled: Set<String>,
    factories: Map<String, suspend () -> Capability>,
): List<Capability> = selectGroups(enabled, factories, null)

/**
 * Also verify a revocable host grant against the original assignment. [stillAuthorized] must be
 * quick, thread-safe and free of side effects. It can remove access but never add a group or tool.
 * A revoked group stops the attempt with [RunFailure.TOOL_NOT_ALLOWED], including after approval
 * waits and on cached reads. Inside TaskRuntime each selected grant also guards subsequent
 * delivery and direct requests for the entire attempt. Outside a task, wrap the backend with
 * withDeliveryCheck to protect streaming updates. Already dispatched work cannot be recalled.
 */
suspend fun selectedCapabilities(
    enabled: Set<String>,
    factories: Map<String, suspend () -> Capability>,
    stillAuthorized: (group: String) -> Boolean,
): List<Capability> = selectGroups(enabled, factories, stillAuthorized)

private suspend fun selectGroups(
    enabled: Set<String>,
    factories: Map<String, suspend () -> Capability>,
    stillAuthorized: ((String) -> Boolean)?,
): List<Capability> = enabled.map { key ->
    fun authorize() {
        val granted = try {
            stillAuthorized?.invoke(key) != false
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
        if (!granted) {
            throw RunLimit(RunFailure.TOOL_NOT_ALLOWED, "Task capability authorization changed")
        }
    }
    suspend fun <T> checked(read: suspend () -> T): T {
        authorize()
        val value = try {
            read()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            authorize()
            throw error
        }
        authorize()
        return value
    }
    val capability = checked { requireNotNull(factories[key]) { "Unknown capability group: $key" }.invoke() }
    val budget = currentCoroutineContext()[RunBudget]
    if (budget == null && stillAuthorized == null) return@map capability
    if (stillAuthorized != null) budget?.guard(::authorize)
    object : Capability by capability {
        override suspend fun context(): String? = checked { capability.context() }

        override suspend fun tools(): List<AgentTool> {
            return checked { capability.tools() }.filter { budget?.allows(it.name) != false }.map { tool ->
                object : AgentTool by tool {
                    override suspend fun execute(arguments: JsonObject): String {
                        currentCoroutineContext().ensureActive()
                        check(currentCoroutineContext()[RunBudget] === budget) { "Tool belongs to a different run" }
                        authorize()
                        if (budget != null) {
                            budget.verifyGrants()
                            budget.enter(tool.name)
                            budget.cachedRead(tool, arguments)?.let { budget.verifyGrants(); return it }
                            budget.beforeExecution(tool.name)
                            currentCoroutineContext().ensureActive()
                        }
                        return checked { tool.execute(arguments) }.also { budget?.verifyGrants() }
                    }
                }
            }
        }
    }
}

/**
 * Reserve capacity immediately before a model request offering a provider-executed tool.
 * Never offer more than the returned allowance. After a settled request, zero means the
 * provider may continue without the hosted tool.
 * The runtime persists the reservation and closes the local restart window before returning.
 * Call [settleProviderToolCalls] on confirmed completion before running local tools.
 * Interrupted requests keep their conservative charge because the provider may have run them.
 */
suspend fun reserveProviderToolCalls(name: String, requested: Int): Int {
    require(name.isNotBlank() && requested > 0)
    val context = currentCoroutineContext()
    context.ensureActive()
    val budget = checkNotNull(context[RunBudget]) { "Provider tool reservation requires a task run." }
    val granted = budget.reserve(name, requested)
    if (granted > 0) budget.beforeExecution(name)
    context.ensureActive()
    return granted
}

/** Confirm the actual number of provider calls in the completed response and release unused slots. */
suspend fun settleProviderToolCalls(name: String, used: Int) {
    val context = currentCoroutineContext()
    context.ensureActive()
    val budget = checkNotNull(context[RunBudget]) { "Provider tool settlement requires a task run." }
    budget.settle(name, used)
    budget.beforeExecution(name)
}

internal class RunLimit(val reason: RunFailure, message: String) : CancellationException(message)

/** Count provider calls and local entries separately so reported calls aren't counted twice. */
internal class RunBudget(
    val taskId: String,
    val runId: String,
    private val policy: TaskPolicy,
    private val reads: List<ToolPart>,
    val beforeExecution: suspend (String) -> Unit,
) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<RunBudget>

    // A complete step can contain results from several capabilities. Never drop a check
    // when its own worker finishes, including during the next background model request.
    private val guards = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()
    fun guard(check: () -> Unit) { guards.add(check) }
    fun verifyGrants(): Boolean {
        guards.forEach { it() }
        return true
    }

    private val reported = mutableSetOf<String>()
    private var localCalls = 0
    private var reserved = 0
    private var providerName: String? = null
    private var confirmed = 0
    @get:Synchronized val toolCalls: Int get() = maxOf(localCalls + confirmed + reserved, reported.size)

    @Synchronized
    fun reserve(name: String, requested: Int): Int {
        check(reserved == 0 && (providerName == null || providerName == name)) {
            "Finish the previous provider reservation before reserving again"
        }
        if (name in policy.readOnlyTools || !allows(name)) {
            throw RunLimit(RunFailure.TOOL_NOT_ALLOWED, "Provider tool must be authorized and non-replayable")
        }
        val remaining = (policy.maxToolCalls ?: Int.MAX_VALUE) - toolCalls
        if (remaining <= 0 && providerName != null) return 0
        if (remaining <= 0) throw RunLimit(RunFailure.TOOL_LIMIT, "No remaining tool budget")
        val granted = minOf(requested, remaining)
        providerName = name
        reserved = granted
        return granted
    }

    @Synchronized
    fun settle(name: String, used: Int) {
        check(providerName == name && reserved > 0 && used in 0..reserved) { "Invalid provider settlement" }
        confirmed += used
        reserved = 0
    }
    @Volatile var tokens = 0L
        private set

    fun allows(name: String): Boolean = policy.allowedTools?.contains(name) != false

    private val savedOutputs = MutableStateFlow(emptySet<String>())
    private val scheduled = mutableSetOf<String>()

    fun permitsReads(names: Set<String>) = policy.readOnlyTools.containsAll(names)

    @Synchronized
    fun canStartBackgroundRead(): Boolean =
        maxOf(toolCalls, scheduled.size) < (policy.maxToolCalls ?: Int.MAX_VALUE) &&
            (policy.maxTokens == null || tokens < policy.maxTokens)

    @Synchronized
    fun admitBatch(calls: Map<String, String>) {
        val remaining = (policy.maxToolCalls ?: Int.MAX_VALUE) - maxOf(toolCalls, scheduled.size)
        if (calls.size > remaining) throw RunLimit(RunFailure.TOOL_LIMIT, "Insufficient budget for tool batch.")
        for ((id, name) in calls) {
            checkTool(name, 0)
            if (!scheduled.add(id)) throw RunLimit(RunFailure.POLICY, "Repeated tool call ID.")
        }
    }

    @Synchronized
    fun outputSaved(id: String) {
        if (id in scheduled) savedOutputs.value = savedOutputs.value + id
    }

    suspend fun awaitOutputs(ids: Set<String>) {
        val current = synchronized(this) { ids.intersect(scheduled) }
        // A host adapter that drops terminal events must not stall the producer forever.
        if (withTimeoutOrNull(30_000) { savedOutputs.first { it.containsAll(current) } } == null) {
            throw RunLimit(RunFailure.POLICY, "Tool outputs were not checkpointed.")
        }
    }

    fun cachedRead(tool: AgentTool, arguments: JsonObject): String? {
        if (tool.requiresApproval || tool.name !in policy.readOnlyTools) return null
        return reads.lastOrNull { part ->
            part.name == tool.name && part.source == tool.source && part.state == ToolState.OUTPUT_AVAILABLE &&
                !part.preliminary && runCatching { Json.parseToJsonElement(part.input) }.getOrNull() == arguments
        }?.output
    }

    @Synchronized
    fun enter(name: String) {
        if (localCalls + confirmed + reserved == Int.MAX_VALUE) throw RunLimit(RunFailure.TOOL_LIMIT, "Run tool-call budget exceeded")
        checkTool(name, localCalls + confirmed + reserved + 1)
        localCalls++
    }

    @Synchronized
    fun observe(event: ChatEvent) {
        when (event) {
            is ChatEvent.ToolInputAvailable -> {
                // A revision reuses its call ID, but can still change the declared tool.
                reported.add(event.id)
                checkTool(event.name, reported.size)
            }
            is ChatEvent.Usage -> {
                tokens += event.inputTokens.coerceAtLeast(0).toLong() + event.outputTokens.coerceAtLeast(0)
                if (policy.maxTokens != null && tokens > policy.maxTokens) {
                    throw RunLimit(RunFailure.TOKEN_LIMIT, "Run token budget exceeded")
                }
            }
            else -> Unit
        }
    }

    private fun checkTool(name: String, count: Int) {
        if (!allows(name)) throw RunLimit(RunFailure.TOOL_NOT_ALLOWED, "Tool unavailable for this task")
        if (policy.maxToolCalls != null && count > policy.maxToolCalls) {
            throw RunLimit(RunFailure.TOOL_LIMIT, "Run tool-call budget exceeded")
        }
    }
}
