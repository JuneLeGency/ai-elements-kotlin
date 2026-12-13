package dev.ai.elements.harness.search

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient

/** [Brave LLM Context v1](https://api-dashboard.search.brave.com/documentation/services/llm-context),
 * POST with bounded grounding context. Requires a key with LLM Context access. */
class BraveSearchProvider internal constructor(private val apiKey: String, private val client: OkHttpClient) : WebSearchProvider {
    constructor(apiKey: String) : this(apiKey, searchClient)

    override suspend fun search(request: SearchRequest): List<SearchItem> {
        val response = client.post("https://api.search.brave.com/res/v1/llm/context", "X-Subscription-Token", apiKey, buildJsonObject {
            put("q", request.query)
            put("maximum_number_of_urls", request.maxResults)
            put("maximum_number_of_tokens", 2048)
        })
        return (response["grounding"] as? JsonObject)?.get("generic").results(request.maxResults) { result ->
            (result["snippets"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }?.joinToString(" ").orEmpty()
        }
    }
}

/** [Tavily Search, OpenAPI 1.0.0](https://docs.tavily.com/documentation/api-reference/endpoint/search).
 * Returns the basic search results without requesting an additional generated answer. */
class TavilySearchProvider internal constructor(private val apiKey: String, private val client: OkHttpClient) : WebSearchProvider {
    constructor(apiKey: String) : this(apiKey, searchClient)

    override suspend fun search(request: SearchRequest): List<SearchItem> {
        val response = client.post("https://api.tavily.com/search", "Authorization", apiKey, buildJsonObject {
            put("query", request.query)
            put("max_results", request.maxResults)
            put("search_depth", "basic")
            put("include_answer", false)
        })
        return response["results"].results(request.maxResults) { it.text("content") }
    }
}

internal fun JsonObject.text(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull.orEmpty()

internal fun JsonElement?.results(limit: Int, link: String = "url", snippet: (JsonObject) -> String): List<SearchItem> {
    if (this !is JsonArray) throw SearchFailure("Unexpected search response.")
    return mapNotNull {
        val result = it as? JsonObject ?: return@mapNotNull null
        SearchItem(result.text("title"), result.text(link), snippet(result))
    }.bounded(limit)
}
