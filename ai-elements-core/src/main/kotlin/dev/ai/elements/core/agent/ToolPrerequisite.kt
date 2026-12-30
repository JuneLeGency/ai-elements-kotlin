package dev.ai.elements.core.agent

import dev.ai.elements.core.chat.ChatBackend
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn

/**
 * Check prerequisites before [runTool] or [runToolWithContent] requests approval or executes.
 * Return null to continue normal approval, or a nonblank public reason to defer this call.
 * The reason reaches the model and history as a denied call. No user decision is inferred.
 * Checks run before asking for approval and again at dispatch, or only at dispatch for tools
 * without approval. Checks must be side-effect free, repeatable and safe for concurrent calls.
 * Outer checks run first. An exception fails closed. A positive user decision can therefore be
 * followed by a denied call without an execution or a [ToolResultObserver] callback.
 * This only narrows the built-in local loop. Keep authorization checks at execution time.
 */
fun ChatBackend.withToolPrerequisite(check: suspend (toolName: String) -> String?): ChatBackend =
    ChatBackend { history ->
        flow {
            val gate = ToolPrerequisite(currentCoroutineContext()[ToolPrerequisite], check)
            this@withToolPrerequisite.stream(history).flowOn(gate).collect { emit(it) }
        }
    }

internal class ToolPrerequisite(
    private val parent: ToolPrerequisite?,
    private val check: suspend (String) -> String?,
) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<ToolPrerequisite>

    suspend fun reason(name: String): String? {
        parent?.reason(name)?.let { return it }
        return try {
            check(name)?.ifBlank { "Tool prerequisite not satisfied." }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            "Tool prerequisite check failed."
        }
    }
}
