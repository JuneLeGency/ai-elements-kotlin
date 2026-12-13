package dev.ai.elements.harness.search

import com.sun.net.httpserver.HttpServer
import java.io.IOException
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.time.Duration
import java.time.Instant
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class SearchContractTest {
    private val query = SearchRequest("unlogged-query")
    private val calls = AtomicInteger()
    @Volatile private lateinit var sent: Request
    private val body get() = Json.parseToJsonElement(Buffer().also { sent.body!!.writeTo(it) }.readUtf8()).jsonObject
    private val fixture get() = javaClass.getResource("/bocha.json")!!.readText()

    private fun client(json: String, status: Int = 200, retry: String = "45") = OkHttpClient.Builder().addInterceptor {
        calls.incrementAndGet()
        sent = it.request()
        Response.Builder().request(sent).protocol(Protocol.HTTP_1_1).code(status)
            .header("Retry-After", retry).message("unlogged-status").body(json.toResponseBody()).build()
    }.build()

    private suspend fun failure(provider: WebSearchProvider): SearchFailure {
        val error = runCatching { provider.search(query) }.exceptionOrNull()
        assertTrue(error is SearchFailure)
        assertFalse(error!!.stackTraceToString().contains("unlogged"))
        assertFalse(error.stackTraceToString().contains("https://"))
        assertNull(error.cause)
        assertTrue(error.suppressed.isEmpty())
        return error as SearchFailure
    }

    @Test fun publicClassificationsAndRetryAfter() = runBlocking<Unit> {
        val codes = mapOf(
            400 to SearchError.INVALID_REQUEST, 401 to SearchError.AUTHENTICATION, 403 to SearchError.PERMISSION_DENIED,
            429 to SearchError.RATE_LIMITED, 432 to SearchError.QUOTA_EXHAUSTED, 433 to SearchError.QUOTA_EXHAUSTED,
            500 to SearchError.UPSTREAM, 503 to SearchError.UPSTREAM, 504 to SearchError.TIMEOUT, 599 to SearchError.UPSTREAM,
        )
        for ((code, kind) in codes) {
            val error = failure(TavilySearchProvider("unlogged-key", client("unlogged-response", code)))
            assertEquals(kind, error.kind)
            assertEquals("tavily", error.providerId)
            assertEquals(code, error.httpStatus)
            assertEquals(Duration.ofSeconds(45), error.retryAfter)
            assertEquals(code == 429 || code >= 500, error.retryable)
        }
        assertEquals(codes.size, calls.get())
        val now = Instant.parse("2026-01-01T00:00:00Z")
        assertEquals(Duration.ofSeconds(12), retryDelay("Thu, 01 Jan 2026 00:00:12 GMT", now))
        assertEquals(Duration.ZERO, retryDelay("Wed, 31 Dec 2025 23:00:00 GMT", now))
        for (bad in listOf(null, "", "-1", "not a date", "123456789012345678901")) assertNull(retryDelay(bad, now))
    }

    @Test fun malformedOversizeTransportAndCredentialsAreRedacted() = runBlocking<Unit> {
        for (bad in listOf("unlogged", "[]", "{}", """{"results":[false]}""", """{"results":[{}]}""")) {
            assertEquals(SearchError.INVALID_RESPONSE, failure(ExaSearchProvider("key", client(bad))).kind)
        }
        val huge = failure(ExaSearchProvider("key", client("x".repeat(1_048_577))))
        assertEquals(SearchError.RESPONSE_TOO_LARGE, huge.kind)
        assertEquals(200, huge.httpStatus)
        for ((exception, kind) in listOf(
            SocketTimeoutException("unlogged-timeout") to SearchError.TIMEOUT,
            IOException("unlogged-network") to SearchError.NETWORK,
        )) {
            val client = OkHttpClient.Builder().addInterceptor { throw exception }.build()
            val e = failure(SearchApiProvider("key", "google", client))
            assertEquals(kind, e.kind)
            assertNull(e.httpStatus)
            assertEquals("searchapi:google", e.providerId)
        }
        val before = calls.get()
        assertEquals(SearchError.AUTHENTICATION, failure(BraveSearchProvider("bad\nunlogged", client("{}"))).kind)
        assertEquals(before, calls.get())
    }

    @Test fun businessErrorsCannotTurnIntoEmptySuccess() = runBlocking<Unit> {
        for (code in listOf(401, 403, 429, 500)) {
            val expected = if (code == 403) SearchError.QUOTA_EXHAUSTED else classify("bocha", code)
            val error = failure(BochaSearchProvider("key", client("""{"code":"$code","message":"unlogged"}""")))
            assertEquals(200, error.httpStatus)
            assertEquals(expected, error.kind)
            assertEquals(expected, failure(BochaSearchProvider("key", client("", code))).kind)
        }
        val rejected = failure(TavilySearchProvider("key", client("""{"results":[],"error":"unlogged"}""")))
        assertEquals(SearchError.UNKNOWN, rejected.kind)
        val error = failure(FirecrawlSearchProvider("key", client("""{"success":false,"error":"unlogged"}""")))
        assertEquals(SearchError.UNKNOWN, error.kind)
        assertNull(error.retryable)
        assertTrue(BochaSearchProvider("key", client("""{"code":200,"data":{"webPages":{"value":[]}}}""")).search(query).isEmpty())
        assertTrue(TavilySearchProvider("key", client("""{"results":[]}""")).search(query).isEmpty())
    }

    @Test fun noReplayEvenWhenUpstreamRequestsImmediateRetry() = runBlocking<Unit> {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") {
            calls.incrementAndGet()
            it.responseHeaders.add("Retry-After", "0")
            it.sendResponseHeaders(503, -1)
            it.close()
        }
        server.start()
        try {
            val request = Request.Builder().url("http://127.0.0.1:${server.address.port}/").build()
            val error = runCatching { searchClient.fetch("test", request) }.exceptionOrNull() as SearchFailure
            assertEquals(503, error.httpStatus)
            assertEquals(Duration.ZERO, error.retryAfter)
            assertEquals(1, calls.get())
        } finally {
            server.stop(0)
        }
    }

    // Reduced, de-identified response from https://docs.bocha.cn/api-reference/web-search
    @Test fun bochaContractAndMandatoryDomains() = runBlocking<Unit> {
        val provider = BochaSearchProvider("placeholder", client(fixture))
        assertEquals(true, provider.capabilities.requiresKey)
        assertFalse(KeenableSearchProvider().capabilities.requiresKey!!)
        assertEquals(10, provider.capabilities.maxResults)
        val allowed = mutableSetOf("example.org")
        val scoped = provider.observed { }.restrictDomains(include = allowed)
        allowed.clear()
        val hit = scoped.search(query).single()
        assertEquals("bocha", hit.providerId)
        assertEquals("Example report", hit.title)
        assertEquals("2024-07-22T00:00:00+08:00", hit.publishedAt)
        assertNull(hit.updatedAt)
        assertNotNull(Instant.parse(hit.retrievedAt))
        assertEquals("https://api.bocha.cn/v1/web-search", sent.url.toString())
        assertEquals("POST", sent.method)
        assertEquals("Bearer placeholder", sent.header("Authorization"))
        assertEquals("\"example.org\"", body["include"].toString())
        assertEquals("5", body["count"].toString())
        assertTrue(provider.restrictDomains(exclude = setOf("example.org")).search(query).isEmpty())
        assertEquals("\"example.org\"", body["exclude"].toString())
        val before = calls.get()
        val unsupported = runCatching { ExaSearchProvider("key", client("{}")).restrictDomains(setOf("example.org")) }
        assertEquals(SearchError.UNSUPPORTED, (unsupported.exceptionOrNull() as SearchFailure).kind)
        for (name in listOf("", "example.org/path", "*.example.org", "abc|def.org", "example.org:443")) {
            assertTrue(runCatching { provider.restrictDomains(setOf(name)) }.exceptionOrNull() is SearchFailure)
        }
        assertEquals(before, calls.get())
    }

    @Test fun datesKeepPrecisionAndUncertainTimesStaySeparate() = runBlocking<Unit> {
        val json = """{"results":[
            {"url":"https://a.example","title":"First","text":"${"z".repeat(850)}"},
            {"url":"https://a.example","publishedDate":"2026-05-10"},
            {"url":"https://b.example","publishedDate":"2026-05-11T09:10"},
            {"url":"https://c.example","publishedDate":"yesterday"},
            {"url":"https://d.example","publishedDate":"2026-02-30"},
            {"url":"https://e.example"}]}"""
        val hits = ExaSearchProvider("key", client(json)).search(query)
        assertEquals(listOf("2026-05-10", "2026-05-11T09:10", null, null, null), hits.map { it.publishedAt })
        assertEquals("First", hits.first().title)
        assertEquals(800, hits.first().snippet.length)
        assertEquals("exa", hits.map { it.providerId }.distinct().single())
        assertNotNull(Instant.parse(hits.map { it.retrievedAt }.distinct().single()))
        val news = """{"results":[{"url":"https://example.org","published_date":"Tue, 11 Mar 2025 17:00:00 GMT"},
            {"url":"https://otherexample.org"}]}"""
        val hit = TavilySearchProvider("key", client(news)).restrictDomains(setOf("example.org")).search(query).single()
        assertEquals("true", body["include_published_date"].toString())
        assertEquals("\"restrict\"", body["include_domains_mode"].toString())
        assertNull(hit.publishedAt)
        assertNull(hit.updatedAt)
        assertEquals("Tue, 11 Mar 2025 17:00:00 GMT", hit.estimatedAt)
        val keen = KeenableSearchProvider(null, client(json.replace("publishedDate", "published_at"))).search(query)
        assertEquals("keenable-public", keen.first().providerId)
        assertEquals("2026-05-10", keen.first().publishedAt)
    }

    @Test fun estimatesAndCompactOffsetsKeepTheirOriginalMeaning() = runBlocking<Unit> {
        val brave = """{"grounding":{"generic":[{"url":"https://example.org"}]},
            "sources":{"https://example.org":{"age":["","2026-01-03","yesterday","2026-01-03T17:00:00Z"]}}}"""
        val hit = BraveSearchProvider("key", client(brave)).search(query).single()
        assertNull(hit.publishedAt)
        assertEquals("2026-01-03T17:00:00Z", hit.estimatedAt)
        val sx = """{"results":[{"url":"https://example.org","pubdate":"2026-01-03 17:00:00+0800"}]}"""
        val result = SearXNGSearchProvider("https://example.org", emptyList(), client(sx)).search(query).single()
        assertEquals("2026-01-03 17:00:00+0800", result.publishedAt)
    }

    @Test fun observationsArePerInvocationAndDoNotAffectCancellationOrResults() = runBlocking<Unit> {
        val seen = mutableListOf<SearchObservation>()
        fun observe(e: SearchObservation) { seen += e; error("observer failed") }
        BochaSearchProvider("key", client(fixture)).observed(::observe).search(query)
        ExaSearchProvider("key", client("""{"results":[]}""")).observed(::observe).search(query)
        failure(YouSearchProvider("key", client("unlogged", 429)).observed(::observe))
        val cancel = CancellationException()
        val provider = WebSearchProvider { throw cancel }.observed(::observe)
        assertSame(cancel, runCatching { provider.search(query) }.exceptionOrNull())
        assertEquals(listOf(SearchOutcome.SUCCESS, SearchOutcome.EMPTY, SearchOutcome.FAILED, SearchOutcome.CANCELLED), seen.map { it.outcome })
        assertEquals(listOf(1, 0, null, null), seen.map { it.resultCount })
        assertEquals(SearchError.RATE_LIMITED, seen[2].error)
        assertEquals(4, seen.map { it.requestId }.distinct().size)
        assertTrue(seen.all { it.elapsedMillis >= 0 && "unlogged" !in it.toString() })
    }
}
