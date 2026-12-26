package dev.ai.elements.harness.planning

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Only [NEXT] permits another candidate. [STOP] preserves a non-accepted result for review. */
enum class ReviewDecision { ACCEPT, NEXT, STOP }

/** A host verdict, never a flag copied directly from a model response. */
class CandidateReview<T>(val decision: ReviewDecision, val value: T)

/**
 * Check distinct candidates in order, with a hard bound including restored attempts.
 * [recover] may return a previous verdict only after matching its scope and receipt.
 * [evaluate] performs one approved read and checks its evidence. Return NEXT for a known
 * recoverable miss. Exceptions, denial and cancellation must not silently become retries.
 * [beforeNext] can record evidence before another read. It must not grant permission.
 * An exhausted NEXT is returned as such, never promoted to ACCEPT. Empty plans return null.
 */
suspend fun <C, T> reviewCandidates(
    candidates: List<C>,
    limit: Int,
    authorized: () -> Boolean,
    recover: suspend (C) -> CandidateReview<T>? = { null },
    beforeNext: suspend (C, CandidateReview<T>) -> Unit = { _, _ -> },
    evaluate: suspend (C) -> CandidateReview<T>,
): CandidateReview<T>? {
    require(limit > 0)
    val selected = candidates.asSequence().distinct().take(limit).toList()
    suspend fun gate() {
        currentCoroutineContext().ensureActive()
        check(authorized())
    }
    for ((index, candidate) in selected.withIndex()) {
        gate()
        val saved = recover(candidate)
        gate()
        val review = saved ?: evaluate(candidate)
        gate()
        if (review.decision != ReviewDecision.NEXT || index == selected.lastIndex) return review
        if (saved == null) beforeNext(candidate, review)
    }
    return null
}
