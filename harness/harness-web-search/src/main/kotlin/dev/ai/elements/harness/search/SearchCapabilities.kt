package dev.ai.elements.harness.search

import java.net.URI
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException

/** Capabilities exposed by this adapter, not every feature of the upstream API. Null means unknown. */
class SearchCapabilities internal constructor(
    val providerId: String?,
    val requiresKey: Boolean?,
    val supportsDomainFilter: Boolean = false,
) {
    /** The library caps every SearchRequest at ten results. */
    val maxResults: Int get() = 10
}

val WebSearchProvider.capabilities: SearchCapabilities
    get() = when (this) {
        is WrappedSearch -> capabilities
        is BochaSearchProvider -> SearchCapabilities("bocha", true, true)
        is BraveSearchProvider -> SearchCapabilities("brave", true)
        is DuckDuckGoInstantAnswerProvider -> SearchCapabilities("duckduckgo-instant", false)
        is ExaSearchProvider -> SearchCapabilities("exa", true)
        is FirecrawlSearchProvider -> SearchCapabilities("firecrawl", true)
        is KeenableSearchProvider -> if (isPublic) SearchCapabilities("keenable-public", false)
            else SearchCapabilities("keenable", true)
        is SearchApiProvider -> SearchCapabilities("searchapi:$engine", true)
        is SearXNGSearchProvider -> SearchCapabilities("searxng", false)
        is TavilySearchProvider -> SearchCapabilities("tavily", true, true)
        is WikipediaSearchProvider -> SearchCapabilities("wikipedia", false)
        is YouSearchProvider -> SearchCapabilities("you", true)
        else -> SearchCapabilities(null, null)
    }

internal val WebSearchProvider.providerId: String get() = checkNotNull(capabilities.providerId)

internal val WebSearchProvider.domainBound: Boolean get() = (this as? WrappedSearch)?.restricted == true

internal class WrappedSearch(
    val capabilities: SearchCapabilities,
    val restricted: Boolean = false,
    private val perform: suspend (SearchRequest) -> List<SearchItem>,
) : WebSearchProvider {
    override suspend fun search(request: SearchRequest) = perform(request)
}

internal class DomainRestriction(val domains: List<String>, val include: Boolean) {
    fun accepts(item: SearchItem): Boolean {
        val host = runCatching { URI(item.url).host?.lowercase()?.trimEnd('.') }.getOrNull() ?: return false
        return domains.any { host == it || host.endsWith(".$it") } == include
    }
}

private val DOMAIN_LABEL = Regex("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?")

/**
 * Require one inclusion OR exclusion list of DNS names, including their subdomains.
 * The provider must support server-side restriction. Check returned hosts too. No site:
 * rewriting or fallback. Construct once in the host, before exposing the tool to a model.
 */
fun WebSearchProvider.restrictDomains(
    include: Set<String> = emptySet(),
    exclude: Set<String> = emptySet(),
): WebSearchProvider {
    val info = capabilities
    if (!info.supportsDomainFilter) throw SearchFailure(SearchError.UNSUPPORTED, info.providerId)
    val domains = (include.ifEmpty { exclude }).map { it.lowercase() }
    if ((include.isNotEmpty() && exclude.isNotEmpty()) || domains.size !in 1..100 || domains.any { name ->
            name.length > 253 || '.' !in name || name.split('.').any { !DOMAIN_LABEL.matches(it) } ||
                name.substringAfterLast('.').all(Char::isDigit)
        }
    ) throw SearchFailure(SearchError.INVALID_REQUEST, info.providerId)
    val policy = DomainRestriction(domains, include.isNotEmpty())
    return WrappedSearch(info, restricted = true) { request ->
        if (request.domains != null) throw SearchFailure(SearchError.INVALID_REQUEST, info.providerId)
        search(request.restrictedTo(policy))
    }
}

enum class SearchOutcome { SUCCESS, EMPTY, FAILED, CANCELLED }

/** One local invocation. Never contains raw inputs, response bodies, keys or URLs. */
class SearchObservation internal constructor(
    val requestId: String,
    val providerId: String?,
    val elapsedMillis: Long,
    val resultCount: Int?,
    val outcome: SearchOutcome,
    val error: SearchError?,
)

/** Best-effort observation. Observer exceptions do not affect the invocation or cause a retry. */
fun WebSearchProvider.observed(observer: (SearchObservation) -> Unit): WebSearchProvider {
    val info = capabilities
    return WrappedSearch(info, restricted = domainBound) { request ->
        val id = UUID.randomUUID().toString()
        val started = System.nanoTime()
        fun report(outcome: SearchOutcome, count: Int? = null, error: SearchError? = null) {
            val elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)
            try {
                observer(SearchObservation(id, info.providerId, elapsed, count, outcome, error))
            } catch (_: Exception) {
                // Optional observers cannot change delivery of successful results or cancellation.
            }
        }
        try {
            val hits = search(request)
            report(if (hits.isEmpty()) SearchOutcome.EMPTY else SearchOutcome.SUCCESS, hits.size)
            hits
        } catch (e: CancellationException) {
            report(SearchOutcome.CANCELLED)
            throw e
        } catch (e: Exception) {
            report(SearchOutcome.FAILED, error = (e as? SearchFailure)?.kind ?: SearchError.UNKNOWN)
            throw e
        }
    }
}
