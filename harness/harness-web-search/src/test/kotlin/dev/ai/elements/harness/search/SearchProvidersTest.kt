package dev.ai.elements.harness.search

import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.Call
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class SearchProvidersTest {
    private val seen = AtomicReference<Request>()
    private fun client(body: String, status: Int = 200) = OkHttpClient.Builder().addInterceptor {
        seen.set(it.request())
        Response.Builder().request(it.request()).protocol(Protocol.HTTP_1_1).code(status)
            .message("test").body(body.toResponseBody()).build()
    }.build()

    private fun fixture(name: String) = javaClass.getResource("/$name.json")!!.readText()
    private fun requestBody() = Json.parseToJsonElement(Buffer().also { seen.get().body!!.writeTo(it) }.readUtf8()).jsonObject

    // Trimmed second hit from pydantic/pydantic-ai tests/cassettes/test_tavily/test_basic_search.yaml.
    @Test fun tavilyRecordedResult() = runBlocking {
        val result = TavilySearchProvider("test-key", client(fixture("tavily"))).search(SearchRequest("Pydantic AI", 2))
        assertEquals("https://ai.pydantic.dev/", result.single().url)
        assertTrue(result.single().snippet.startsWith("Pydantic"))
        assertEquals("Bearer test-key", seen.get().header("Authorization"))
        assertEquals("https://api.tavily.com/search", seen.get().url.toString())
        assertEquals("POST", seen.get().method)
        assertEquals("2", requestBody()["max_results"].toString())
        assertFalse(requestBody().toString().contains("test-key"))
    }

    // Standard response example from Brave's LLM Context v1 reference.
    @Test fun braveGrounding() = runBlocking {
        val result = BraveSearchProvider("test-key", client(fixture("brave"))).search(SearchRequest("query", 3))
        assertEquals("Page Title", result.single().title)
        assertTrue(result.single().snippet.contains("Another relevant"))
        assertEquals("test-key", seen.get().header("X-Subscription-Token"))
        assertEquals("https://api.search.brave.com/res/v1/llm/context", seen.get().url.toString())
        assertEquals("POST", seen.get().method)
        assertEquals("3", requestBody()["maximum_number_of_urls"].toString())
    }

    @Test fun failuresDoNotExposeBodyOrCredentials() = runBlocking {
        for ((body, status) in listOf("secret-key" to 429, "secret-key" to 200, "x".repeat(1_048_577) to 200)) {
            val error = runCatching {
                TavilySearchProvider("secret-key", client(body, status)).search(SearchRequest("hello"))
            }.exceptionOrNull()
            assertTrue(error is IOException)
            assertFalse(error!!.message!!.contains("secret-key"))
        }
    }

    @Test fun cancellingAnInFlightSearchCancelsTheHttpCall() = runBlocking {
        val started = CompletableDeferred<Call>()
        val release = CountDownLatch(1)
        val client = OkHttpClient.Builder().addInterceptor {
            started.complete(it.call())
            release.await(5, TimeUnit.SECONDS)
            throw IOException("test request stopped")
        }.build()
        try {
            val job = launch { BraveSearchProvider("test-key", client).search(SearchRequest("query")) }
            val call = withTimeout(5_000) { started.await() }
            job.cancelAndJoin()
            assertTrue(call.isCanceled())
        } finally {
            release.countDown()
        }
    }

    @Test fun instantAnswersIncludeDisambiguationsAndHandleMissingData() = runBlocking {
        val result = DuckDuckGoInstantAnswerProvider(client(fixture("duckduckgo"))).search(SearchRequest("Kotlin", 1))
        assertEquals("https://duckduckgo.com/Kotlin", result.single().url)
        assertEquals("Kotlin", result.single().title)
        assertEquals("api.duckduckgo.com", seen.get().url.host)
        assertEquals("1", seen.get().url.queryParameter("no_redirect"))
        assertNull(seen.get().header("Authorization"))
        val answer = """{"Heading":"A","AbstractText":"intro","AbstractURL":"https://example.org",
            "RelatedTopics":[{"Topics":[{"FirstURL":"https://example.org/b","Text":"B - detail"}]}]}"""
        val nested = DuckDuckGoInstantAnswerProvider(client(answer)).search(SearchRequest("A"))
        assertEquals(listOf("A","B"), nested.map { it.title })
        val empty = DuckDuckGoInstantAnswerProvider(client("""{"RelatedTopics":[]}"""))
        assertTrue(empty.search(SearchRequest("no answer")).isEmpty())
    }

    @Test fun mediaWikiRemovesSearchMarkupAndBoundsUrlsToSelectedEdition() = runBlocking {
        val result = WikipediaSearchProvider("en", client(fixture("wikipedia"))).search(SearchRequest("Kotlin", 2))
        assertEquals("https://en.wikipedia.org/wiki/Kotlin", result.single().url)
        assertFalse(result.single().snippet.contains("<span"))
        assertEquals("2", seen.get().url.queryParameter("limit"))
        val zh = WikipediaSearchProvider("zh", client("""{"pages":[{"key":"C#","title":"C#","excerpt":"C&amp;C"}]}"""))
        assertEquals("https://zh.wikipedia.org/wiki/C%23", zh.search(SearchRequest("语言 & Kotlin")).single().url)
        assertEquals("语言 & Kotlin", seen.get().url.queryParameter("q"))
        assertTrue(runCatching { WikipediaSearchProvider("en.other") }.isFailure)
    }

    @Test fun searchApiUsesOneHostAndKeepsKeyOutOfUrls() = runBlocking {
        for (engine in listOf("duckduckgo", "google", "bing", "baidu", "sogou", "yahoo", "yandex", "naver")) {
            val result = SearchApiProvider("test-key", engine, client(fixture("searchapi"))).search(SearchRequest("Nike & 运动"))
            assertEquals("https://www.nike.com/", result.single().url)
            val request = seen.get()
            assertEquals("Bearer test-key", request.header("Authorization"))
            assertEquals("www.searchapi.io", request.url.host)
            assertEquals(engine, request.url.queryParameter("engine"))
            assertEquals("Nike & 运动", request.url.queryParameter("q"))
            assertFalse(request.url.toString().contains("test-key"))
        }
        assertTrue(runCatching { SearchApiProvider("test-key", "unknown") }.isFailure)
        val failed = SearchApiProvider("test-key", "google", client("""{"error":"secret","organic_results":[]}"""))
        val error = runCatching { failed.search(SearchRequest("q")) }.exceptionOrNull()
        assertTrue(error is IOException && "secret" !in error.message.orEmpty())
    }

    @Test fun searxUsesTheConfiguredInstanceAndAnUnauthenticatedForm() = runBlocking {
        val service = SearXNGSearchProvider("https://example.org/meta/", listOf("duckduckgo", "bing"), client(fixture("searxng")))
        assertEquals("Kotlin documentation", service.search(SearchRequest("Kotlin")).single().snippet)
        val request = seen.get()
        assertEquals("https://example.org/meta/search", request.url.toString())
        assertNull(request.header("Authorization"))
        val form = request.body as FormBody
        assertEquals(mapOf("q" to "Kotlin", "format" to "json", "engines" to "duckduckgo,bing"),
            (0 until form.size).associate { form.name(it) to form.value(it) })
        for (bad in listOf("http://example.org", "https://user:pw@example.org", "https://example.org?a=b", "https://example.org/#x")) {
            assertTrue(runCatching { SearXNGSearchProvider(bad) }.isFailure)
        }
    }

    @Test fun searxSeparatesEngineFailureFromEmptyAndPartialResults() = runBlocking {
        suspend fun search(body: String) = SearXNGSearchProvider("https://example.org/", emptyList(), client(body))
            .search(SearchRequest("Kotlin"))
        val failure = runCatching { search(fixture("searxng-denied")) }.exceptionOrNull()
        assertTrue(failure is IOException && failure.message.orEmpty().contains("unavailable"))
        assertTrue(search("""{"results":[], "unresponsive_engines":[]}""").isEmpty())
        val partial = fixture("searxng-live").replaceFirst("{", """{"unresponsive_engines":[["other","timeout"]],""")
        assertEquals("https://github.com/krahets/hello-algo", search(partial).single().url)
    }

    @Test fun exaAndYouHandleDifferentContentFormats() = runBlocking {
        val exa = ExaSearchProvider("exa-key", client("""{"results":[{"title":"Example","url":"https://example.org",
            "highlights":["first","second"]}]}"""))
        assertEquals("first second", exa.search(SearchRequest("test", 3)).single().snippet)
        assertEquals("exa-key", seen.get().header("x-api-key"))
        assertEquals("3", requestBody()["numResults"].toString())
        assertEquals("true", requestBody().getValue("contents").jsonObject["highlights"].toString())
        val you = YouSearchProvider("you-key", client(fixture("you")))
        assertEquals("## I Introduction", you.search(SearchRequest("test", 2)).single().snippet)
        assertEquals("you-key", seen.get().header("X-API-Key"))
        assertEquals("2", requestBody()["count"].toString())
        val basic = YouSearchProvider("you-key", client("""{"results":{"web":[{"url":"https://example.org","snippets":["short"]}]}}"""))
        assertEquals("short", basic.search(SearchRequest("test")).single().snippet)
    }

    @Test fun recordedResearchServicesKeepPublicAndKeyedEndpointsSeparate() = runBlocking {
        val query = SearchRequest("Kotlin", 2)
        val fire = FirecrawlSearchProvider("test-key", client(fixture("firecrawl"))).search(query)
        assertTrue(fire.single().snippet.startsWith("Justin"))
        assertEquals("https://api.firecrawl.dev/v2/search", seen.get().url.toString())
        assertEquals("Bearer test-key", seen.get().header("Authorization"))
        assertEquals("2", requestBody()["limit"].toString())
        assertFalse("scrapeOptions" in requestBody())
        for (key in listOf(null, "test-key")) {
            val results = KeenableSearchProvider(key, client(fixture("keenable"))).search(query)
            assertTrue(results.single().snippet.contains("Kotlin"))
            assertEquals(key, seen.get().header("X-API-Key"))
            assertEquals(if (key == null) "/v1/search/public" else "/v1/search", seen.get().url.encodedPath)
            assertEquals("2", requestBody()["max_results"].toString())
            if (key == null) assertFalse(seen.get().header("X-Keenable-Title").isNullOrBlank())
        }
        assertTrue(runCatching { KeenableSearchProvider("invalid", client("no", 403)).search(query) }.isFailure)
        assertEquals("/v1/search", seen.get().url.encodedPath)
    }

    @Test fun liveDuckDuckGo() = live({ DuckDuckGoInstantAnswerProvider() })
    @Test fun liveWikipedia() = live({ WikipediaSearchProvider() })
    @Test fun liveFirecrawl() = live(::FirecrawlSearchProvider, "FIRECRAWL_API_KEY")
    @Test fun liveKeenable() = live(::KeenableSearchProvider, "KEENABLE_API_KEY")
    @Test fun livePublicKeenable() = live({ KeenableSearchProvider() })
    @Test fun liveExa() = live(::ExaSearchProvider, "EXA_API_KEY")
    @Test fun liveYou() = live(::YouSearchProvider, "YOU_API_KEY", "YDC_API_KEY")
    @Test fun liveSearchApi() = live({ SearchApiProvider(it) }, "SEARCHAPI_API_KEY", "SEARCHAPI_KEY")
    @Test fun liveSearXNG() = live({ SearXNGSearchProvider(it) }, "SEARXNG_URL")

    @Test fun liveBocha() = live(::BochaSearchProvider, "BOCHA_API_KEY")
    @Test fun liveBrave() = live(::BraveSearchProvider, "BRAVE_SEARCH_API_KEY", "BRAVE_API_KEY")
    @Test fun liveTavily() = live(::TavilySearchProvider, "TAVILY_API_KEY")

    private fun live(provider: (String) -> WebSearchProvider, vararg variables: String) {
        assumeTrue(System.getenv("LIVE_WEB_SEARCH") == "1")
        val key = if (variables.isEmpty()) "" else variables.firstNotNullOfOrNull { System.getenv(it)?.takeIf(String::isNotBlank) }
        assumeTrue(key != null)
        val results = runBlocking { provider(requireNotNull(key)).search(SearchRequest("Kotlin", 2)) }
        assertTrue(results.size in 1..2)
        assertTrue(results.any { it.title.isNotBlank() && it.snippet.isNotBlank() })
    }
}
