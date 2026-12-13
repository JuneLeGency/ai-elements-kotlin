package dev.ai.elements.harness.search

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

private fun JsonObject.passages(key: String) =
    (get(key) as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }?.joinToString(" ").orEmpty()

/** [Exa Search, OpenAPI 2.0.0](https://exa.ai/docs/reference/search), with highlights only. */
class ExaSearchProvider internal constructor(private val key: String, private val client: OkHttpClient) : WebSearchProvider {
    constructor(apiKey: String) : this(apiKey, searchClient)

    override suspend fun search(request: SearchRequest): List<SearchItem> {
        val response = client.post(providerId, "https://api.exa.ai/search", "x-api-key", key, buildJsonObject {
            put("query", request.query)
            put("numResults", request.maxResults)
            put("type", "auto")
            put("contents", buildJsonObject { put("highlights", true) })
        })
        return response.results(response["results"], request, published = { it.text("publishedDate") }) { it.passages("highlights").ifBlank { it.text("text") } }
    }
}

/** [You.com Search v1](https://you.com/docs/api-reference/search/v1-search), web results only.
 * No live crawling or optional extraction is requested. */
class YouSearchProvider internal constructor(private val key: String, private val client: OkHttpClient) : WebSearchProvider {
    constructor(apiKey: String) : this(apiKey, searchClient)

    override suspend fun search(request: SearchRequest): List<SearchItem> {
        val response = client.post(providerId, "https://ydc-index.io/v1/search", "X-API-Key", key, buildJsonObject {
            put("query", request.query)
            put("count", request.maxResults)
        })
        return response.results((response["results"] as? JsonObject)?.get("web"), request) { result ->
            result.passages("snippets").ifBlank { result.text("description") }
                .ifBlank { (result["contents"] as? JsonObject)?.passages("highlights").orEmpty() }
        }
    }
}

/**
 * [SearchApi.io v1](https://www.searchapi.io/docs/duckduckgo-api) organic web results.
 * [engine] is selected by the host. Queries go to SearchApi.io, including DuckDuckGo queries.
 * Supported identifiers: duckduckgo, google, bing, baidu, sogou, yahoo, yandex and naver.
 */
class SearchApiProvider internal constructor(
    private val key: String,
    internal val engine: String,
    private val client: OkHttpClient,
) : WebSearchProvider {
    constructor(apiKey: String, engine: String = "duckduckgo") : this(apiKey, engine, searchClient)

    init {
        require(engine in setOf("duckduckgo", "google", "bing", "baidu", "sogou", "yahoo", "yandex", "naver")) {
            "Unsupported SearchApi.io web engine."
        }
    }

    override suspend fun search(request: SearchRequest): List<SearchItem> {
        val url = "https://www.searchapi.io/api/v1/search".toHttpUrl().newBuilder()
            .addQueryParameter("engine", engine)
            .addQueryParameter("q", request.query)
            .build()
        val response = client.fetch(providerId, Request.Builder().url(url).credential(providerId, "Authorization", key).build())
        val status = (response["search_metadata"] as? JsonObject)?.text("status")
        if (status == "Error") response.fail(SearchError.UNKNOWN)
        val organic = response["organic_results"]
        if (organic == null && status == "Success") return emptyList()
        return response.results(organic, request, link = "link") { it.text("snippet") }
    }
}

/**
 * [SearXNG Search API](https://docs.searxng.org/dev/search_api.html), 2026.12.12.
 * Supply a trusted HTTPS instance root with JSON enabled. Its configured engines may receive
 * the query. The optional engine list narrows the request, it is not an authorization boundary.
 */
class SearXNGSearchProvider internal constructor(
    baseUrl: String,
    engines: List<String>,
    private val client: OkHttpClient,
) : WebSearchProvider {
    constructor(baseUrl: String, engines: List<String> = emptyList()) : this(baseUrl, engines, searchClient)

    private val endpoint = baseUrl.toHttpUrl().let { url ->
        require(url.isHttps && url.username.isEmpty() && url.password.isEmpty() && url.query == null && url.fragment == null) {
            "Use an HTTPS instance root without credentials, query or fragment."
        }
        url.newBuilder().addPathSegment("search").build()
    }
    private val selection = engines.distinct().joinToString(",") {
        require(it.isNotBlank() && ',' !in it && it.none(Char::isISOControl)) { "Invalid engine name." }
        it.trim()
    }

    override suspend fun search(request: SearchRequest): List<SearchItem> {
        val body = FormBody.Builder().add("q", request.query).add("format", "json")
            .apply { if (selection.isNotEmpty()) add("engines", selection) }
            .build()
        val response = client.fetch(providerId, Request.Builder().url(endpoint).post(body).build())
        // SearXNG can return HTTP 200 with no hits because an upstream refused the query.
        val results = response.results(response["results"], request, published = {
            it.text("publishedDate").validDate() ?: it.text("pubdate")
        }) { it.text("content") }
        if (results.isEmpty() && !(response["unresponsive_engines"] as? JsonArray).isNullOrEmpty()) {
            response.fail(SearchError.UPSTREAM)
        }
        return results
    }
}
