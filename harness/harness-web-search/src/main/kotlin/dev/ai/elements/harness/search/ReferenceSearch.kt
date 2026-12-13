package dev.ai.elements.harness.search

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * [DuckDuckGo Instant Answers](https://apis.io/apis/duckduckgo/duckduckgo-instant-answers-api/)
 * (community OpenAPI 1.0). Topics and definitions only. A valid response may have no matches.
 * For ranked DuckDuckGo web links use [SearchApiProvider] or [SearXNGSearchProvider].
 */
class DuckDuckGoInstantAnswerProvider internal constructor(private val client: OkHttpClient) : WebSearchProvider {
    constructor() : this(searchClient)

    override suspend fun search(request: SearchRequest): List<SearchItem> {
        val url = "https://api.duckduckgo.com/".toHttpUrl().newBuilder()
            .addQueryParameter("q", request.query)
            .addQueryParameter("format", "json")
            .addQueryParameter("no_html", "1")
            .addQueryParameter("no_redirect", "1")
            .build()
        val answer = client.fetch(providerId, Request.Builder().url(url).build())
        if (answer["AbstractText"] !is JsonPrimitive && answer["RelatedTopics"] !is JsonArray) answer.fail()
        val heading = answer.text("Heading").ifBlank { request.query }
        val hits = mutableListOf<SearchItem>()
        fun add(title: String, link: String, text: String) {
            if (link.isNotBlank() && text.isNotBlank()) hits += SearchItem(title, link, text)
        }
        fun topic(item: JsonObject) {
            val text = item.text("Text")
            val title = text.substringBefore(" - ").substringBefore(" A ").take(100)
            add(title, item.text("FirstURL"), text)
        }
        add(heading, answer.text("AbstractURL"), answer.text("AbstractText"))
        add(heading, answer.text("DefinitionURL"), answer.text("Definition"))
        for (field in listOf("Results", "RelatedTopics")) {
            for (entry in (answer[field] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()) {
                topic(entry)
                (entry["Topics"] as? JsonArray)?.filterIsInstance<JsonObject>()?.forEach(::topic)
            }
        }
        return answer.references(hits, request.maxResults)
    }
}

/** [MediaWiki REST v1 search/page](https://www.mediawiki.org/wiki/API:REST_API/Reference#Search_pages).
 * [language] selects a Wikipedia edition, e.g. en, zh, ja. */
class WikipediaSearchProvider internal constructor(language: String, private val client: OkHttpClient) : WebSearchProvider {
    constructor(language: String = "en") : this(language, searchClient)

    init {
        require(language.matches(Regex("[a-z]{2,3}(-[a-z0-9]{2,10})*"))) { "Invalid Wikipedia language." }
    }

    private val site = "https://$language.wikipedia.org/".toHttpUrl()

    override suspend fun search(request: SearchRequest): List<SearchItem> {
        val url = site.newBuilder().addPathSegments("w/rest.php/v1/search/page")
            .addQueryParameter("q", request.query)
            .addQueryParameter("limit", request.maxResults.toString()).build()
        val response = client.fetch(providerId, Request.Builder().url(url)
            .header("User-Agent", "AI-Elements-Kotlin/0.6 (+https://github.com/JuneLeGency/ai-elements-kotlin)").build())
        val pages = response["pages"] as? JsonArray ?: response.fail()
        val hits = pages.filterIsInstance<JsonObject>().mapNotNull {
            val key = it.text("key")
            if (key.isBlank() || key == "." || key == "..") return@mapNotNull null
            val link = site.newBuilder().addPathSegment("wiki").addPathSegment(key).build()
            val text = it.text("excerpt").replace("<span class=\"searchmatch\">", "").replace("</span>", "")
                .replace("&quot;", "\"").replace("&#039;", "'").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")
            SearchItem(it.text("title"), link.toString(), text.ifBlank { it.text("description") })
        }
        if (pages.isNotEmpty() && hits.isEmpty()) response.fail()
        return response.references(hits, request.maxResults)
    }
}
