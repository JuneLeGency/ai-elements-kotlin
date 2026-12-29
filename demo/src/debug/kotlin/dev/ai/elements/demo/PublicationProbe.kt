package dev.ai.elements.demo

/** In-process instrumentation only. Never enabled by an intent or by model input. */
internal object PublicationProbe {
    @Volatile var onCommit: (suspend () -> Unit)? = null
}

internal suspend fun publicationCommitted() { PublicationProbe.onCommit?.invoke() }
