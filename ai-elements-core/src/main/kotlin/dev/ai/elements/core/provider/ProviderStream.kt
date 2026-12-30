package dev.ai.elements.core.provider

import dev.ai.elements.core.chat.ChatBackendException
import dev.ai.elements.core.chat.ChatEvent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn

/**
 * A limit is a terminal provider result. Throwing directly across flowOn can cancel its
 * buffered text and usage before a slow collector sees them. Drain only this specific stop.
 * Downstream failures, caller cancellation and other provider errors still propagate normally.
 */
internal fun Flow<ChatEvent>.providerStream(): Flow<ChatEvent> = flow {
    var limit: ChatBackendException? = null
    this@providerStream.catch { failure ->
        if (failure !is ChatBackendException || !failure.isOutputTruncated) throw failure
        limit = failure
    }.flowOn(Dispatchers.IO).collect { emit(it) }
    limit?.let { throw it }
}
