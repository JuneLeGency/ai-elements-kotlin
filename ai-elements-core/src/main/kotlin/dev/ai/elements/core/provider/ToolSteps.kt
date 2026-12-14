package dev.ai.elements.core.provider

import dev.ai.elements.core.agent.AgentTool
import dev.ai.elements.core.agent.ToolCallContext
import dev.ai.elements.core.agent.ToolResult
import dev.ai.elements.core.agent.runToolWithContent
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.chat.ToolApprover
import java.security.MessageDigest
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.channelFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * Trusted local storage only. [items] is the provider's exact continuation suffix, which
 * may include sensitive tool output and signed model content. Never edit or mix snapshots.
 * [calls] maps completed call IDs to tool names in the original execution.
 */
class ToolStepSnapshot(
    val step: Int,
    val calls: Map<String, String>,
    val items: JsonArray,
)

/**
 * Opt-in policy for the built-in direct model loops. Only consecutive independent reads
 * can overlap. Tools needing approval always wait for the preceding group. Each callback
 * runs at the producer, before a subsequent request can leave the client. Use a fresh
 * policy per collection. Scope [restore] and [save] by account, authorization and run as
 * well as the supplied request fingerprint. Do not restore untrusted snapshots.
 */
class ToolStepPolicy(
    readTools: Set<String>,
    internal val parallelism: Int = 2,
    internal val beforeBatch: suspend (Map<String, String>) -> Unit = {},
    internal val restore: suspend (String) -> ToolStepSnapshot? = { null },
    internal val save: suspend (String, ToolStepSnapshot) -> Unit = { _, _ -> },
) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<ToolStepPolicy>
    internal val reads = readTools.toSet()

    init {
        require(parallelism > 0 && reads.isNotEmpty() && reads.none { it.isBlank() })
    }
}

internal class ToolInvocation(val id: String, val name: String, val arguments: String)

/** One model collection. Only a contiguous prefix of successful text-only reads can resume. */
internal class ToolSteps private constructor(
    private val policy: ToolStepPolicy?,
    private val key: String,
    private val offset: Int,
    private val tools: List<AgentTool>,
    private val approver: ToolApprover,
    restored: ToolStepSnapshot?,
) {
    val start = restored?.step ?: 0
    private val seen = restored?.calls?.toMutableMap() ?: mutableMapOf()
    private var resumable = policy != null

    companion object {
        suspend fun begin(
            client: String, endpoint: String, model: String, instructions: String,
            tools: List<AgentTool>, approver: ToolApprover, input: MutableList<JsonElement>,
            enabled: Boolean = true,
        ): ToolSteps {
            val policy = currentCoroutineContext()[ToolStepPolicy]?.takeIf { enabled && ToolCallContext.current() == null }
                ?: return ToolSteps(null, "", input.size, tools, approver, null)
            val digest = MessageDigest.getInstance("SHA-256")
            fun field(value: String) {
                val bytes = value.encodeToByteArray()
                digest.update("${bytes.size}:".encodeToByteArray())
                digest.update(bytes)
            }
            field(client)
            field(endpoint)
            field(model)
            field(instructions)
            field(JsonArray(input).toString())
            for (tool in tools) {
                field(tool.name)
                field(tool.source.orEmpty())
                field(tool.description)
                field(tool.parameters.toString())
                field(tool.requiresApproval.toString())
                field((tool.name in policy.reads).toString())
            }
            val key = digest.digest().joinToString("") { "%02x".format(it) }
            val previous = policy.restore(key)
            val offset = input.size
            if (previous != null) {
                require(previous.step > 0 && previous.step <= previous.calls.size && previous.calls.keys.none { it.isBlank() })
                require(previous.items.isNotEmpty() && previous.items.all { it is JsonObject })
                require(previous.calls.values.all { name ->
                    name in policy.reads && tools.singleOrNull { it.name == name }?.requiresApproval == false
                })
                input.addAll(previous.items)
            }
            return ToolSteps(policy, key, offset, tools, approver, previous)
        }
    }

    suspend fun run(collector: FlowCollector<ChatEvent>, calls: List<ToolInvocation>): List<ToolResult> {
        suspend fun FlowCollector<ChatEvent>.execute(call: ToolInvocation) =
            runToolWithContent(tools, approver, call.id, call.name, call.arguments)
        if (policy == null) return calls.map { collector.execute(it) }

        val batch = calls.associate { it.id to it.name }
        check(batch.size == calls.size && batch.keys.none { it.isBlank() || it in seen }) {
            "Ambiguous tool call identity."
        }
        policy.beforeBatch(batch)
        seen.putAll(batch)
        val eligible = calls.map { call ->
            call.name in policy.reads && tools.singleOrNull { it.name == call.name }?.requiresApproval == false
        }
        if (eligible.any { !it }) resumable = false
        val relay = FlowCollector<ChatEvent> { event ->
            if (event !is ChatEvent.ToolInputAvailable && event !is ChatEvent.ToolOutput) resumable = false
            collector.emit(event)
        }
        val results = mutableListOf<ToolResult>()
        while (results.size < calls.size) {
            currentCoroutineContext().ensureActive()
            val from = results.size
            var end = from
            while (end < calls.size && end - from < policy.parallelism && eligible[end]) end++
            if (end - from < 2) {
                results += relay.execute(calls[from])
            } else {
                // Workers never emit into a foreign Flow collector. A failed or cancelled
                // worker aborts the entire group, including siblings waiting in a tool.
                var ordered: List<ToolResult>? = null
                channelFlow<ChatEvent> {
                    val sink = FlowCollector<ChatEvent> { send(it) }
                    ordered = calls.subList(from, end).map { call -> async { sink.execute(call) } }.awaitAll()
                }.collect { relay.emit(it) }
                results += checkNotNull(ordered)
            }
        }
        return results
    }

    suspend fun checkpoint(step: Int, input: List<JsonElement>) {
        if (!resumable || policy == null) return
        currentCoroutineContext().ensureActive()
        policy.save(key, ToolStepSnapshot(step + 1, seen.toMap(), JsonArray(input.drop(offset))))
    }
}
