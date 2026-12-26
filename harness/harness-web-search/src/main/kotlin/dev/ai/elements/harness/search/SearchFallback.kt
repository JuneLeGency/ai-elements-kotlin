package dev.ai.elements.harness.search

import java.time.Duration
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Per-route server cooldown, measured with a monotonic clock. Never retain an exception or a query. */
private class SearchCooldown {
    private var start = 0L
    private var duration = Duration.ZERO

    private fun remaining(now: Long) = duration.minusNanos((now - start).coerceAtLeast(0))

    @Synchronized fun check(id: String) {
        val wait = remaining(System.nanoTime())
        if (wait > Duration.ZERO) throw SearchFailure(SearchError.RATE_LIMITED, id, retryAfter = wait)
    }

    @Synchronized fun record(wait: Duration?) {
        val now = System.nanoTime()
        if (wait != null && wait > Duration.ZERO && wait > remaining(now)) {
            start = now
            duration = wait
        }
    }
}

/**
 * Bind two distinct built-in providers to an already approved destination pair for one run.
 * The model still supplies only the query. Apply [restrictDomains] to the resulting route.
 *
 * [stillAuthorized] checks the original grant and recipient revision. [confirmUnbilled] must
 * confirm the primary explicitly rejected this request without charge. An HTTP status alone
 * is insufficient. [reserve] must admit and budget each provider separately before dispatch.
 * All callbacks must be quick and thread-safe. Use [observed] on each provider for telemetry.
 *
 * [maxRequests] bounds attempts across all concurrent calls on this route, including rejections.
 * It is independent of WebSearch.maxUses. A denied reservation consumes a slot conservatively.
 */
fun WebSearchProvider.withApprovedFallback(
    backup: WebSearchProvider,
    maxRequests: Int,
    stillAuthorized: (providerId: String) -> Boolean,
    confirmUnbilled: (SearchFailure) -> Boolean,
    reserve: (providerId: String) -> Boolean,
): WebSearchProvider {
    val primary = this
    val first = requireNotNull(primary.capabilities.providerId) { "A built-in primary provider is required." }
    val second = requireNotNull(backup.capabilities.providerId) { "A built-in backup provider is required." }
    // SearchApi engines share a service and quota. Keenable's two entry points share a host.
    fun service(id: String) = id.substringBefore(':').removeSuffix("-public")
    require(maxRequests > 0 && service(first) != service(second))
    require(!primary.domainBound && !backup.domainBound) { "Apply domain restrictions to the complete route." }
    val info = SearchCapabilities(null, null,
        primary.capabilities.supportsDomainFilter && backup.capabilities.supportsDomainFilter)
    val remaining = AtomicInteger(maxRequests)
    val primaryWait = SearchCooldown()
    val backupWait = SearchCooldown()

    fun allowed(check: () -> Boolean): Boolean = try {
        check()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }

    suspend fun verify(id: String) {
        currentCoroutineContext().ensureActive()
        if (!allowed { stillAuthorized(first) && (id == first || stillAuthorized(id)) }) {
            throw SearchFailure(SearchError.PERMISSION_DENIED, id)
        }
    }

    suspend fun admit(id: String, cooldown: SearchCooldown) {
        verify(id)
        currentCoroutineContext().ensureActive()
        cooldown.check(id)
        while (true) {
            val slots = remaining.get()
            if (slots <= 0) throw SearchFailure(SearchError.QUOTA_EXHAUSTED, id)
            if (remaining.compareAndSet(slots, slots - 1)) break
        }
        if (!allowed { reserve(id) }) throw SearchFailure(SearchError.QUOTA_EXHAUSTED, id)
        verify(id)
        currentCoroutineContext().ensureActive()
        cooldown.check(id)
    }

    return WrappedSearch(info) { request ->
        admit(first, primaryWait)
        val hits = try {
            primary.search(request)
        } catch (failure: SearchFailure) {
            primaryWait.record(failure.retryAfter)
            verify(first)
            val rejected = when (failure.kind) {
                SearchError.RATE_LIMITED -> failure.httpStatus == 429
                SearchError.UPSTREAM -> failure.httpStatus == 503
                SearchError.QUOTA_EXHAUSTED -> failure.httpStatus in setOf(402, 432, 433)
                else -> false
            }
            if (!rejected || failure.providerId != first || !allowed { confirmUnbilled(failure) }) throw failure
            admit(second, backupWait)
            val alternate = try {
                backup.search(request)
            } catch (rejection: SearchFailure) {
                backupWait.record(rejection.retryAfter)
                throw rejection
            }
            verify(second)
            return@WrappedSearch alternate
        }
        verify(first)
        hits
    }
}
