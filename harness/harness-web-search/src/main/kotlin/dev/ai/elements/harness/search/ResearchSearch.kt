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
        val result = client.post("https://api.firecrawl.dev/v2/search", "Authorization", key, buildJsonObject {
            put("query", request.query)
            put("limit", request.maxResults)
        })
        if (result["success"] != JsonPrimitive(true)) throw SearchFailure("Firecrawl search failed.")
        return (result["data"] as? JsonObject)?.get("web")
            .results(request.maxResults) { it.text("description") }
    }
}

/** [Keenable v1](https://docs.keenable.ai/api-reference/search). No-argument construction
 * selects public search explicitly. An invalid or rejected key never changes the endpoint. */
class KeenableSearchProvider internal constructor(private val key: String?, private val client: OkHttpClient) : WebSearchProvider {
    constructor(apiKey: String) : this(apiKey, searchClient)
    constructor() : this(null, searchClient)

    override suspend fun search(request: SearchRequest): List<SearchItem> {
        val body = buildJsonObject {
            put("query", request.query)
            put("max_results", request.maxResults)
        }
        val result = if (key == null) {
            client.fetch(Request.Builder().url("https://api.keenable.ai/v1/search/public")
                .header("X-Keenable-Title", "AI Elements for Kotlin")
                .post(body.toString().toRequestBody("application/json".toMediaType())).build())
        } else client.post("https://api.keenable.ai/v1/search", "X-API-Key", key, body)
        return result["results"].results(request.maxResults) { it.text("snippet").ifBlank { it.text("description") } }
    }
}
