package dev.ai.elements.core.provider

import dev.ai.elements.core.agent.DeliveryCheck
import dev.ai.elements.core.chat.ChatEvent
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.FlowCollector

/**
 * Per-request hook for the five built-in direct model loops. Install with Flow.flowOn.
 * [begin] runs before each model step, including continuations after tools. Its returned
 * function receives the sum of reported input and output tokens before tool execution.
 * Zero can mean missing usage. A negative count signals invalid usage. If the request fails
 * or is interrupted the function may never run. Throw from either hook to stop the loop.
 * This tracks logical requests. Use a transport without retries or redirects for budgeting.
 */
class ModelRequestObserver(
    internal val begin: suspend (model: String) -> suspend (inputTokens: Long, outputTokens: Long) -> Unit,
) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<ModelRequestObserver>
}

/** Count at the producer. Downstream collection may lag a whole tool step behind. */
internal suspend fun <T> FlowCollector<ChatEvent>.modelStep(
    model: String,
    request: suspend FlowCollector<ChatEvent>.() -> T,
): T {
    val context = currentCoroutineContext()
    context[DeliveryCheck]?.verify()
    val observer = context[ModelRequestObserver] ?: return request()
    context.ensureActive()
    val complete = observer.begin(model)
    context.ensureActive()
    context[DeliveryCheck]?.verify()
    var input = 0L
    var output = 0L
    fun add(total: Long, count: Int) =
        if (count < 0 || total < 0 || total > Long.MAX_VALUE - count) -1L else total + count
    val events = FlowCollector<ChatEvent> { event ->
        if (event is ChatEvent.Usage) {
            input = add(input, event.inputTokens)
            output = add(output, event.outputTokens)
        }
        emit(event)
    }
    val result = events.request()
    complete(input, output)
    return result
}
