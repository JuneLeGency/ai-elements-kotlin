package dev.ai.elements.core.provider

import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatBackendException
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.onEach
import dev.ai.elements.core.chat.ChatEvent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn

private class CheckedStream : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<CheckedStream>
}

/**
 * Require an explicit completion signal on every built-in direct provider step. A missing
 * signal or damaged frame fails before that step's tools run. Partial text is inspection
 * data only. The check does not authorize retries or roll back earlier or hosted effects.
 * Custom transports and server-side agents retain their own completion semantics.
 */
fun ChatBackend.withStreamCompletionCheck(): ChatBackend = ChatBackend { history ->
    this@withStreamCompletionCheck.stream(history).flowOn(CheckedStream())
}

/** Per request, including continuation requests. Never share a terminal flag across steps. */
internal class StreamEnd private constructor(private val checked: Boolean) {
    companion object {
        suspend fun begin() = StreamEnd(currentCoroutineContext()[CheckedStream] != null)
    }

    private var damaged = false
    private var received = false

    fun malformed() { damaged = true }

    fun verify(complete: Boolean) {
        if (checked && (!complete || damaged)) throw ChatBackendException.incompleteStream()
    }

    fun <T> frames(source: Flow<T>): Flow<T> = if (!checked) source else source.onEach {
        received = true
    }.catch { failure ->
        if (received && failure is ChatBackendException && failure.cause is java.io.IOException) {
            currentCoroutineContext().ensureActive()
            throw ChatBackendException.incompleteStream()
        }
        throw failure
    }
}

/**
 * Throwing directly across flowOn can cancel buffered text and usage before a slow
 * collector sees them. Drain provider output limits and checked stream interruptions.
 * Downstream failures, caller cancellation and other provider errors still propagate normally.
 */
internal fun Flow<ChatEvent>.providerStream(): Flow<ChatEvent> = flow {
    var terminalError: ChatBackendException? = null
    this@providerStream.catch { failure ->
        if (failure !is ChatBackendException || (!failure.isOutputTruncated && !failure.isStreamIncomplete)) throw failure
        terminalError = failure
    }.flowOn(Dispatchers.IO).collect { emit(it) }
    terminalError?.let { throw it }
}
