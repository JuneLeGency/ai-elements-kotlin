package dev.ai.elements.harness.search

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** [Firecrawl v2 search](https://docs.firecrawl.dev/api-reference/endpoint/search).
 * Web results only. No page scraping, crawling or extra content extraction. */
class FirecrawlSearchProvider internal constructor(private val key: String, private val client: OkHttpClient) : WebSearchProvider {
    constructor(apiKey: String) : this(apiKey, searchClient)

    override suspend fun search(request: SearchRequest): List<SearchItem> {
        val result = client.post(providerId, "https://api.firecrawl.dev/v2/search", "Authorization", key, buildJsonObject {
            put("query", request.query)
            put("limit", request.maxResults)
        })
        if (result["success"] == JsonPrimitive(false)) result.fail(SearchError.UNKNOWN)
        if (result["success"] != JsonPrimitive(true)) result.fail()
        return result.results((result["data"] as? JsonObject)?.get("web"), request) { it.text("description") }
    }
}

/** [Keenable v1](https://docs.keenable.ai/api-reference/search). No-argument construction
 * selects public search explicitly. An invalid or rejected key never changes the endpoint. */
class KeenableSearchProvider internal constructor(private val key: String?, private val client: OkHttpClient) : WebSearchProvider {
    constructor(apiKey: String) : this(apiKey, searchClient)
    constructor() : this(null, searchClient)

    internal val isPublic get() = key == null

    override suspend fun search(request: SearchRequest): List<SearchItem> {
        val body = buildJsonObject {
            put("query", request.query)
            put("max_results", request.maxResults)
        }
        val result = if (key == null) {
            client.fetch(providerId, Request.Builder().url("https://api.keenable.ai/v1/search/public")
                .header("X-Keenable-Title", "AI Elements for Kotlin")
                .post(body.toString().toRequestBody("application/json".toMediaType())).build())
        } else client.post(providerId, "https://api.keenable.ai/v1/search", "X-API-Key", key, body)
        return result.results(result["results"], request, published = { it.text("published_at") }) { it.text("snippet").ifBlank { it.text("description") } }
    }
}

/**
 * [Bocha Web Search v1](https://docs.bocha.cn/api-reference/web-search).
 * Preserve datePublished as supplied. dateLastCrawled is a crawl time with legacy zone
 * ambiguity, so it is neither the publication time nor this client's retrieval time.
 */
class BochaSearchProvider internal constructor(private val key: String, private val client: OkHttpClient) : WebSearchProvider {
    constructor(apiKey: String) : this(apiKey, searchClient)

    override suspend fun search(request: SearchRequest): List<SearchItem> {
        val response = client.post(providerId, "https://api.bocha.cn/v1/web-search", "Authorization", key, buildJsonObject {
            put("query", request.query)
            put("count", request.maxResults)
            request.domains?.let { put(if (it.include) "include" else "exclude", it.domains.joinToString("|")) }
        })
        val code = (response["code"] as? JsonPrimitive)?.content?.toIntOrNull() ?: response.fail()
        if (code != 200) response.fail(classify(providerId, code))
        val pages = (response["data"] as? JsonObject)?.get("webPages") as? JsonObject ?: response.fail()
        return response.results(pages["value"], request, title = "name", published = { it.text("datePublished") }) { it.text("snippet") }
    }
}
