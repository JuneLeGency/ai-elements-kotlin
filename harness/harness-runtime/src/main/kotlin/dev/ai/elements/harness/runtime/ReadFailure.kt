package dev.ai.elements.harness.runtime

import dev.ai.elements.core.chat.ChatBackendException
import dev.ai.elements.harness.ProviderCallFailure
import dev.ai.elements.harness.ProviderEndpoint
import dev.ai.elements.harness.ProviderErrorKind
import java.io.EOFException
import java.io.IOException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/** Structured provider classification for a read attempt. Null for generic or older failures. */
val TaskAttempt.readFailureKind: ProviderErrorKind?
    get() {
        val code = failure ?: return null
        if (code == RunFailure.TIMEOUT.name) return ProviderErrorKind.TIMEOUT
        if (!code.startsWith("READ_")) return null
        val name = code.removePrefix("READ_").substringBefore(':')
        return ProviderErrorKind.entries.firstOrNull { it.name == name } ?: ProviderErrorKind.UNKNOWN
    }

/** Minimum provider delay after the attempt finished. Long.MAX_VALUE means manual review. */
val TaskAttempt.readRetryAfterMillis: Long?
    get() {
        val code = failure ?: return null
        if (!code.startsWith("READ_") || ':' !in code) return null
        return code.substringAfter(':').toLongOrNull()?.takeIf { it >= 0 } ?: Long.MAX_VALUE
    }

// Only the local attempt journal carries this code. Never store exception text or raw headers.
internal class ReadFailure(kind: ProviderErrorKind, val delayMs: Long? = null) : Exception(kind.summary) {
    val code = "READ_" + kind.name + (delayMs?.let { ":$it" } ?: "")
}

internal fun Throwable.classifyReadFailure(): ReadFailure? {
    val http = this as? ChatBackendException
    if (http?.turnStop() != null) return null
    http?.statusCode?.let { return ReadFailure(ProviderEndpoint.classifyHttp(it), http.retryAfterMillis) }
    val cause = http?.cause ?: this
    if (cause is ProviderCallFailure) return ReadFailure(cause.kind, cause.retryAfterMs)
    val kind = when {
        cause is SSLException -> ProviderErrorKind.UNKNOWN
        cause is SocketTimeoutException -> ProviderErrorKind.TIMEOUT
        cause is SocketException || cause is UnknownHostException -> ProviderErrorKind.NETWORK
        http != null && (cause is EOFException || cause is IOException && cause.cause is EOFException) ->
            ProviderErrorKind.NETWORK
        http != null -> ProviderErrorKind.UNKNOWN
        else -> return null
    }
    return ReadFailure(kind)
}

internal class ResultPageLimit : Exception()

/** The selected results cannot fit in the configured page budget. No inference was started. */
val ChatBackendException.resultPageBudgetExceeded: Boolean get() = cause is ResultPageLimit

internal enum class TurnStop { OUTPUT_TRUNCATED, STREAM_INCOMPLETE, RESULT_PAGE_LIMIT }

/** This attempt stopped before inference because the pinned sources exceeded the page budget. */
val TaskAttempt.resultPageBudgetExceeded: Boolean get() = failure == TurnStop.RESULT_PAGE_LIMIT.name

internal fun Exception.turnStop(): TurnStop? = when {
    this !is ChatBackendException -> null
    resultPageBudgetExceeded -> TurnStop.RESULT_PAGE_LIMIT
    isOutputTruncated -> TurnStop.OUTPUT_TRUNCATED
    isStreamIncomplete -> TurnStop.STREAM_INCOMPLETE
    else -> null
}

/** True only for a model-declared output limit. Not a transport retry signal. */
val TaskAttempt.outputTruncated: Boolean get() = failure == TurnStop.OUTPUT_TRUNCATED.name

/** A checked stream was not confirmed complete. Do not replay prior tool effects on reconnect. */
val TaskAttempt.streamIncomplete: Boolean get() = failure == TurnStop.STREAM_INCOMPLETE.name
