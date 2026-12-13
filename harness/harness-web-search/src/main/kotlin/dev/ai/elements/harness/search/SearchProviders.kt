package dev.ai.elements.harness.search

import dev.ai.elements.core.model.SourceDetails
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.OkHttpClient

/** [Brave LLM Context v1](https://api-dashboard.search.brave.com/documentation/services/llm-context),
 * POST with bounded grounding context. Requires a key with LLM Context access. */
class BraveSearchProvider internal constructor(private val apiKey: String, private val client: OkHttpClient) : WebSearchProvider {
    constructor(apiKey: String) : this(apiKey, searchClient)

    override suspend fun search(request: SearchRequest): List<SearchItem> {
        val response = client.post(providerId, "https://api.search.brave.com/res/v1/llm/context", "X-Subscription-Token", apiKey, buildJsonObject {
            put("q", request.query)
            put("maximum_number_of_urls", request.maxResults)
            put("maximum_number_of_tokens", 2048)
        })
        val sources = response["sources"] as? JsonObject
        // LLM Context sources[url].age contains an ISO timestamp at index 3, date at 1.
        // It can describe publication OR modification, never use fetched_content_timestamp.
        return response.results((response["grounding"] as? JsonObject)?.get("generic"), request, estimate = { result ->
            val age = (sources?.get(result.text("url")) as? JsonObject)?.get("age") as? JsonArray
            (age?.getOrNull(3) as? JsonPrimitive)?.contentOrNull
                ?: (age?.getOrNull(1) as? JsonPrimitive)?.contentOrNull
        }) { result ->
            (result["snippets"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }?.joinToString(" ").orEmpty()
        }
    }
}

/** [Tavily Search, OpenAPI 1.0.0](https://docs.tavily.com/documentation/api-reference/endpoint/search).
 * Returns the basic search results without requesting an additional generated answer. */
class TavilySearchProvider internal constructor(private val apiKey: String, private val client: OkHttpClient) : WebSearchProvider {
    constructor(apiKey: String) : this(apiKey, searchClient)

    override suspend fun search(request: SearchRequest): List<SearchItem> {
        val response = client.post(providerId, "https://api.tavily.com/search", "Authorization", apiKey, buildJsonObject {
            put("query", request.query)
            put("max_results", request.maxResults)
            put("search_depth", "basic")
            put("include_answer", false)
            put("include_published_date", true)
            request.domains?.let { filter ->
                putJsonArray(if (filter.include) "include_domains" else "exclude_domains") {
                    filter.domains.forEach { add(it) }
                }
                if (filter.include) put("include_domains_mode", "restrict")
            }
        })
        return response.results(response["results"], request, estimate = { it.text("published_date") }) { it.text("content") }
    }
}

internal fun JsonObject.text(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull.orEmpty()

internal fun SearchResponse.results(
    entries: JsonElement?,
    request: SearchRequest,
    link: String = "url",
    title: String = "title",
    published: (JsonObject) -> String? = { null },
    estimate: (JsonObject) -> String? = { null },
    snippet: (JsonObject) -> String,
): List<SearchItem> {
    if (entries !is JsonArray) fail()
    val candidates = entries.mapNotNull { entry ->
        val result = entry as? JsonObject ?: return@mapNotNull null
        val url = result.text(link)
        SearchItem(result.text(title), url, snippet(result), SourceDetails(
            url, provider, published(result).validDate(), retrievedAt = retrievedAt, estimatedAt = estimate(result).validDate(),
        ))
    }
    val policy = request.domains
    val hits = (if (policy == null) candidates else candidates.filter(policy::accepts)).bounded(request.maxResults)
    if (entries.isNotEmpty() && hits.isEmpty() && (policy == null || candidates.bounded(1).isEmpty())) fail()
    return hits
}
