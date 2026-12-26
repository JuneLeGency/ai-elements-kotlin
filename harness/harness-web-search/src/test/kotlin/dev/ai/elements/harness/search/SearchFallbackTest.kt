package dev.ai.elements.harness.search

import dev.ai.elements.core.chat.ToolApprover
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.model.sourceDetails
import dev.ai.elements.core.provider.openai.OpenAiChatBackend
import dev.ai.elements.harness.runHeadless
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class SearchFallbackTest {
    private val query = SearchRequest("synthetic report", 2)
    private val sent = ConcurrentLinkedQueue<String>()
    private val report = requireNotNull(javaClass.getResource("/bocha.json")).readText()
        .replace("Public report", "The opening day for the Harbor exhibition is April 17.")

    // Terminal interceptors. Neither search provider receives network traffic.
    private fun fixture(code: Int, body: String = "private response", wait: String? = null) = OkHttpClient.Builder().addInterceptor {
        val request = it.request()
        sent.add(Buffer().also { buffer -> request.body!!.writeTo(buffer) }.readUtf8())
        if (code == 0) throw SocketTimeoutException("private transport")
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code)
            .message("fixture").apply { if (wait != null) header("Retry-After", wait) }.body(body.toResponseBody()).build()
    }.build()

    private fun primary(code: Int = 429, body: String = "private response") =
        TavilySearchProvider("fixture", fixture(code, body))
    private fun backup(code: Int = 200) = BochaSearchProvider("fixture", fixture(code, report))
    private fun route(
        source: WebSearchProvider = primary(),
        alternate: WebSearchProvider = backup(),
        limit: Int = 2,
        grant: (String) -> Boolean = { true },
        rejected: (SearchFailure) -> Boolean = { true },
        budget: (String) -> Boolean = { true },
    ) = source.withApprovedFallback(alternate, limit, grant, rejected, budget)

    @Test fun preservesQueryDomainsLimitAndActualSource() = runBlocking<Unit> {
        val observations = mutableListOf<SearchObservation>()
        val costs = mutableListOf<String>()
        val provider = route(primary().observed { observations += it }, backup().observed { observations += it },
            budget = { costs.add(it) }).restrictDomains(include = setOf("example.org"))
        val hit = provider.search(query).single()
        assertEquals("bocha", hit.providerId)
        assertEquals(listOf("tavily", "bocha"), costs)
        assertEquals(costs, observations.map { it.providerId })
        assertEquals(listOf(SearchOutcome.FAILED, SearchOutcome.SUCCESS), observations.map { it.outcome })
        assertEquals(2, sent.size)
        assertTrue(sent.all { query.query in it && "example.org" in it })
        assertTrue("\"max_results\":2" in sent.first())
        assertTrue("\"count\":2" in sent.last())
        assertTrue(route().restrictDomains(exclude = setOf("example.org")).search(query).isEmpty())
    }

    @Test fun noRouteCanWidenAnExistingRestrictionOrHideANestedSwitch() {
        val restricted = primary().restrictDomains(include = setOf("example.org")).observed {}.observed {}
        assertThrows(IllegalArgumentException::class.java) { route(restricted) }
        assertThrows(IllegalArgumentException::class.java) { route(alternate = restricted) }
        assertThrows(IllegalArgumentException::class.java) { route(route().observed {}) }
        assertThrows(IllegalArgumentException::class.java) { route(alternate = primary()) }
        assertThrows(IllegalArgumentException::class.java) {
            route(SearchApiProvider("key", "google").observed {}, SearchApiProvider("key", "bing"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            route(KeenableSearchProvider(), KeenableSearchProvider("key"))
        }
        assertThrows(IllegalArgumentException::class.java) { route(WebSearchProvider { emptyList() }) }
        assertThrows(SearchFailure::class.java) {
            route(alternate = BraveSearchProvider("fixture")).restrictDomains(include = setOf("example.org"))
        }
        assertTrue(sent.isEmpty())
    }

    @Test fun explicitRejectionsOnlyAndNoRecursiveSwitch() = runBlocking<Unit> {
        for (code in listOf(402, 429, 432, 433, 503)) {
            assertEquals("bocha", route(primary(code)).search(query).single().providerId)
        }
        assertEquals(10, sent.size)
        val failed = runCatching { route(alternate = backup(503)).search(query) }.exceptionOrNull() as SearchFailure
        assertEquals("bocha", failed.providerId)
        assertEquals(12, sent.size)
        for (code in listOf(0, 200, 400, 401, 403, 408, 500, 504)) {
            val before = sent.size
            val failure = runCatching { route(primary(code)).search(query) }.exceptionOrNull()
            assertTrue(failure is SearchFailure)
            assertEquals(before + 1, sent.size)
        }
        assertTrue(route(primary(200, """{"results":[]}""")).search(query).isEmpty())
        assertEquals(21, sent.size)
        val business = route(BochaSearchProvider("fixture", fixture(200, """{"code":429}""")), primary())
        assertEquals(200, (runCatching { business.search(query) }.exceptionOrNull() as SearchFailure).httpStatus)
        assertEquals(22, sent.size)
    }

    @Test fun revocationUnknownCostDeniedBudgetAndCancellationStopDispatch() = runBlocking<Unit> {
        val scenarios = listOf(
            route(grant = { it == "tavily" }),
            route(rejected = { false }),
            route(rejected = { error("private billing data") }),
            route(budget = { it == "tavily" }),
            route(limit = 1),
        )
        for (scenario in scenarios) {
            val before = sent.size
            val error = runCatching { scenario.search(query) }.exceptionOrNull()
            assertTrue(error is SearchFailure)
            assertFalse(error.toString().contains("private"))
            assertEquals(before + 1, sent.size)
        }
        var authorized = true
        val revoked = route(grant = { authorized }, budget = { if (it == "bocha") authorized = false; true })
        assertTrue(runCatching { revoked.search(query) }.exceptionOrNull() is SearchFailure)
        val cancelled = route(rejected = { throw CancellationException() })
        assertTrue(runCatching { cancelled.search(query) }.exceptionOrNull() is CancellationException)
        assertEquals(scenarios.size + 2, sent.size)
        authorized = true
        val late = route(alternate = backup().observed { authorized = false }, grant = { authorized })
        val blocked = runCatching { late.search(query) }.exceptionOrNull() as SearchFailure
        assertEquals(SearchError.PERMISSION_DENIED, blocked.kind)
    }

    @Test fun retryAfterBlocksNewCallsWithoutConsumingAnotherReservation() = runBlocking<Unit> {
        val reservations = mutableListOf<String>()
        val limited = TavilySearchProvider("fixture", fixture(429, wait = "120"))
        val provider = route(limited, limit = 4, budget = { reservations.add(it) })
        assertEquals("bocha", provider.search(query).single().providerId)
        val blocked = runCatching { provider.search(query) }.exceptionOrNull() as SearchFailure
        assertEquals(SearchError.RATE_LIMITED, blocked.kind)
        assertEquals("tavily", blocked.providerId)
        assertNull(blocked.httpStatus)
        assertTrue(requireNotNull(blocked.retryAfter).seconds in 1..120)
        assertEquals(listOf("tavily", "bocha"), reservations)
        assertEquals(2, sent.size)
    }

    @Test fun backupCooldownDoesNotBlockPrimaryOrTriggerAnotherSwitch() = runBlocking<Unit> {
        val limited = BochaSearchProvider("fixture", fixture(503, wait = "120"))
        val provider = route(alternate = limited, limit = 4)
        val first = runCatching { provider.search(query) }.exceptionOrNull() as SearchFailure
        assertEquals(503, first.httpStatus)
        val second = runCatching { provider.search(query) }.exceptionOrNull() as SearchFailure
        assertEquals("bocha", second.providerId)
        assertNull(second.httpStatus)
        assertEquals(3, sent.size)
    }

    @Test fun budgetIsSharedAcrossConcurrentQueries() = runBlocking<Unit> {
        val reserved = AtomicInteger()
        val provider = route(limit = 5, budget = { reserved.incrementAndGet(); true })
        (1..16).map { async(Dispatchers.Default) {
            try { provider.search(query) } catch (e: SearchFailure) { assertEquals(SearchError.QUOTA_EXHAUSTED, e.kind) }
        } }.awaitAll()
        assertEquals(5, reserved.get())
        assertEquals(5, sent.size)
    }

    @Test fun liveBailianUsesOneApprovedToolAndCitesTheBackup() = runBlocking<Unit> {
        assumeTrue(System.getenv("LIVE_SEARCH_FALLBACK") == "1" && System.getenv("LIVE_BAILIAN") == "1")
        val key = requireNotNull(System.getenv("BAILIAN_API_KEY")).also { require(it.isNotBlank()) }
        val count = AtomicInteger()
        val search = WebSearch(route().restrictDomains(include = setOf("example.org")), maxUses = 1,
            source = "Synthetic Tavily + Bocha")
        val model = OpenAiChatBackend("https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen3.6-flash", key,
            tools = search.tools(), approver = ToolApprover { count.incrementAndGet(); true }, maxSteps = 2)
        val answer = runHeadless(model,
            "Use web_search exactly once to find the Harbor exhibition opening day. Reply with the date in English and the source URL.")
        assertEquals(1, count.get())
        assertEquals(1, answer.parts.filterIsInstance<ToolPart>().size)
        assertEquals(2, sent.size)
        assertEquals("bocha", answer.sourceDetails.single().providerId)
        assertTrue(answer.text.contains("April 17") && answer.text.contains("https://reports.example.org/report"))
    }
}
