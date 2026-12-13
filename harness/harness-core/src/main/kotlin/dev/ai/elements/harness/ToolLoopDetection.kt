package dev.ai.elements.harness

import dev.ai.elements.core.agent.ToolResult
import dev.ai.elements.core.agent.ToolResultObserver
import dev.ai.elements.core.chat.ChatBackend
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** The pattern that ended a local agent turn. No arguments, output or tool names are retained. */
enum class ToolLoopPattern { REPEATED_RESULT, ALTERNATING_CALLS, REPEATED_CALL }

class ToolLoopException internal constructor(val pattern: ToolLoopPattern) :
    IllegalStateException("Stopped a repeated tool loop ($pattern).")

/**
 * Stop a turn after repeated local function calls. Counts completed calls in completion order
 * within [window], with a fresh window per collection. Only names in [tools] participate
 * (null selects all). Set individual thresholds to null to disable them, e.g. for polling.
 *
 * Inspired by [Pydantic AI Detect Loops](https://pydantic.dev/docs/ai/harness/detect-loops/).
 * Compare approved arguments and final model-visible results, including failures and files.
 * The triggering call has already run. Keep approvals and pre-execution budgets in force.
 * This does not inspect provider-managed calls or repeat prior conversation history.
 */
fun ChatBackend.withToolLoopDetection(
    window: Int = 10,
    repeatedResultThreshold: Int? = 3,
    repeatedCallThreshold: Int? = 5,
    alternatingCallsThreshold: Int? = 3,
    tools: Set<String>? = null,
): ChatBackend {
    require(window >= 2)
    require(repeatedResultThreshold == null || repeatedResultThreshold in 2..window)
    require(repeatedCallThreshold == null || repeatedCallThreshold in 2..window)
    require(alternatingCallsThreshold == null || alternatingCallsThreshold in 2..(window / 2))
    val included = tools?.toSet()
    if (included?.isEmpty() == true ||
        repeatedResultThreshold == null && repeatedCallThreshold == null && alternatingCallsThreshold == null
    ) return this
    return ChatBackend { history ->
        flow {
            val recent = RecentCalls(window, repeatedResultThreshold, repeatedCallThreshold, alternatingCallsThreshold)
            val observer = ToolResultObserver { name, arguments, result, failed ->
                if (included == null || name in included) recent.record(name, arguments, result, failed)
            }
            try {
                emitAll(stream(history).flowOn(observer))
            } catch (e: LoopStop) {
                if (e.owner !== recent) throw e
                currentCoroutineContext().ensureActive()
                throw ToolLoopException(e.pattern)
            }
        }
    }
}

// Unwind through providers that translate ordinary exceptions to model-visible errors.
// Only the owning collection converts this signal, never a real caller cancellation.
private class LoopStop(val owner: RecentCalls, val pattern: ToolLoopPattern) : CancellationException()

private class RecentCalls(
    private val window: Int,
    private val results: Int?,
    private val calls: Int?,
    private val cycles: Int?,
) {
    private class Entry(val call: List<Byte>, val result: List<Byte>?)
    private val recent = ArrayDeque<Entry>()

    fun record(name: String, arguments: JsonObject, result: ToolResult, failed: Boolean) {
        val call = fingerprint {
            field(name)
            field(arguments.canonical().toString())
        }
        val outcome = if (results == null) null else fingerprint {
            field(if (failed) "error" else "ok")
            field(result.text.canonicalResult())
            for (file in result.content) {
                field(file.mediaType)
                field(file.url)
            }
        }
        synchronized(this) {
            if (recent.size == window) recent.removeFirst()
            recent.addLast(Entry(call, outcome))
            val matches = recent.filter { it.call == call }
            val pattern = when {
                results != null && matches.size >= results && matches.takeLast(results).all { it.result == outcome } ->
                    ToolLoopPattern.REPEATED_RESULT
                cycles != null && alternating(cycles) -> ToolLoopPattern.ALTERNATING_CALLS
                calls != null && matches.size >= calls -> ToolLoopPattern.REPEATED_CALL
                else -> return
            }
            throw LoopStop(this, pattern)
        }
    }

    private fun alternating(count: Int): Boolean {
        val end = recent.lastIndex
        if (recent.size < count * 2 || recent[end].call == recent[end - 1].call) return false
        return (2 until count * 2).all { recent[end - it].call == recent[end - (it % 2)].call }
    }
}

private fun JsonElement.canonical(): JsonElement = when (this) {
    is JsonObject -> JsonObject(toSortedMap().mapValues { it.value.canonical() })
    is JsonArray -> JsonArray(map { it.canonical() })
    is JsonPrimitive -> this
}

private fun String.canonicalResult(): String {
    if (firstOrNull { !it.isWhitespace() } !in listOf('{', '[')) return this
    return try {
        Json.parseToJsonElement(this).canonical().toString()
    } catch (_: IllegalArgumentException) {
        this
    }
}

// Frame each UTF-8 field so different sequences cannot have the same concatenation.
private inline fun fingerprint(write: MessageDigest.() -> Unit): List<Byte> =
    MessageDigest.getInstance("SHA-256").apply(write).digest().asList()

private fun MessageDigest.field(text: String) {
    val bytes = text.encodeToByteArray()
    for (shift in 24 downTo 0 step 8) update((bytes.size ushr shift).toByte())
    update(bytes)
}
