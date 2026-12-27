package dev.ai.elements.harness.runtime

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** A verifier may reject permanently or request a new candidate within a pre-authorized budget. */
enum class Assessment { ACCEPT, REVISE, STOP }

class ReviewedResult<T : Any> internal constructor(val accepted: T?, val attempts: Int, val verdict: Assessment)

/**
 * Bounded read-only work within one run. Only an explicit REVISE can repeat production.
 * A transport error, cancellation or changed authorization propagates without a retry.
 * Supply an independent verifier and meter both operations. Never use this to replay writes.
 */
suspend fun <T : Any> reviewCandidates(
    maxAttempts: Int,
    authorized: () -> Boolean,
    produce: suspend (attempt: Int) -> T,
    verify: suspend (T) -> Assessment,
): ReviewedResult<T> {
    require(maxAttempts in 1..8)
    suspend fun guard() {
        currentCoroutineContext().ensureActive()
        check(authorized()) { "Review authorization changed" }
    }
    var attempt = 0
    while (true) {
        guard()
        val candidate = produce(++attempt)
        guard()
        val result = verify(candidate)
        guard()
        if (result == Assessment.ACCEPT) return ReviewedResult(candidate, attempt, result)
        if (result == Assessment.STOP || attempt == maxAttempts) return ReviewedResult(null, attempt, result)
    }
}
