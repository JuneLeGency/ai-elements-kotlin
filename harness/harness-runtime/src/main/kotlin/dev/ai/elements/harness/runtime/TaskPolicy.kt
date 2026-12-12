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
): List<Capability> = enabled.map { key ->
    val capability = requireNotNull(factories[key]) { "Unknown capability group: $key" }.invoke()
    val budget = currentCoroutineContext()[RunBudget] ?: return@map capability
    object : Capability by capability {
        override suspend fun tools(): List<AgentTool> = capability.tools()
            .filter { budget.allows(it.name) }
            .map { tool ->
                object : AgentTool by tool {
                    override suspend fun execute(arguments: JsonObject): String {
                        currentCoroutineContext().ensureActive()
                        check(currentCoroutineContext()[RunBudget] === budget) { "Tool belongs to a different run" }
                        budget.enter(tool.name)
                        budget.cachedRead(tool, arguments)?.let { return it }
                        budget.beforeExecution(tool.name)
                        currentCoroutineContext().ensureActive()
                        return tool.execute(arguments)
                    }
                }
            }
    }
}

internal class RunLimit(val reason: RunFailure, message: String) : CancellationException(message)

/** Count provider calls and local entries separately so reported calls aren't counted twice. */
internal class RunBudget(
    private val policy: TaskPolicy,
    private val reads: List<ToolPart>,
    val beforeExecution: suspend (String) -> Unit,
) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<RunBudget>

    private val reported = mutableSetOf<String>()
    private var localCalls = 0
    @get:Synchronized val toolCalls: Int get() = maxOf(localCalls, reported.size)
    @Volatile var tokens = 0L
        private set

    fun allows(name: String): Boolean = policy.allowedTools?.contains(name) != false

    fun cachedRead(tool: AgentTool, arguments: JsonObject): String? {
        if (tool.requiresApproval || tool.name !in policy.readOnlyTools) return null
        return reads.lastOrNull { part ->
            part.name == tool.name && part.source == tool.source && part.state == ToolState.OUTPUT_AVAILABLE &&
                !part.preliminary && runCatching { Json.parseToJsonElement(part.input) }.getOrNull() == arguments
        }?.output
    }

    @Synchronized
    fun enter(name: String) {
        checkTool(name, localCalls + 1)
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
