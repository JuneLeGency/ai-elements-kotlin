package dev.ai.elements.harness.fetch

import dev.ai.elements.core.agent.runTool
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.chat.ToolApprover
import dev.ai.elements.core.chat.ToolDecision
import dev.ai.elements.core.model.ToolCategory
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class WebFetchTest {
    private val host = "junelegency.github.io"
    private val page = "https://$host/ai-elements-kotlin/guides/personal-agent/"
    private var requests = 0

    private fun reader(html: String, status: Int = 200, mime: String = "text/html") = WebFetch(
        setOf(host), PageReader(OkHttpClient.Builder().addInterceptor {
            requests++
            val request = it.request()
            check(request.method == "GET" && request.url.toString() == page)
            check(request.header("Cookie") == null && request.header("Authorization") == null)
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(status).message("test")
                .header("Location", "https://elsewhere.example/").body(html.toResponseBody(mime.toMediaType())).build()
        }.build()),
    )

    @Test fun recordedPageAndApprovalUseOneNeutralSource() = runBlocking {
        val tool = reader(javaClass.getResource("/personal-agent.html")!!.readText()).tools()
        suspend fun call(ok: Boolean) = flow<ChatEvent> {
            runTool(tool, ToolApprover { ok }, "read", "web_fetch", """{"url":"$page#offline"}""")
        }.toList()
        assertTrue(call(false).last() is ChatEvent.ToolDenied)
        assertEquals(0, requests)
        val events = call(true)
        assertEquals(1, requests)
        assertEquals(ToolCategory.FETCH, events.filterIsInstance<ChatEvent.ToolInputAvailable>().single().category)
        val source = events.filterIsInstance<ChatEvent.SourceUrl>().single()
        assertEquals(page, source.url)
        assertTrue(source.title.contains("personal agent"))
        assertTrue((events.last() as ChatEvent.ToolOutput).output.contains("keep chatting"))
    }

    @Test fun invalidAndEditedDestinationsNeverReachProvider() = runTest {
        val fetch = reader("secret")
        for (url in listOf("http://$host/", "https://$host:444/", "https://$host.example.com/",
            "https://user:pass@$host/", "https://sub.$host/", "file:///page")) {
            assertTrue(runCatching { fetch.fetch(url) }.isFailure)
        }
        val edited = object : ToolApprover {
            override suspend fun approve(toolCallId: String) = true
            override suspend fun decide(toolCallId: String) = ToolDecision(
                true, editedInput = kotlinx.serialization.json.buildJsonObject {
                    put("url", kotlinx.serialization.json.JsonPrimitive("https://elsewhere.example/"))
                },
            )
        }
        val result = flow<ChatEvent> {
            runTool(fetch.tools(), edited, "id", "web_fetch", """{"url":"$page"}""")
        }.toList()
        assertTrue(result.last() is ChatEvent.ToolError)
        assertEquals(0, requests)
    }

    @Test fun extractsStaticTextAndRejectsRedirectsBinaryAndOversize() = runBlocking {
        val html = "<nav>menu</nav><main><article>正文<script>alert(1)</script><b hidden>hidden</b></article></main>"
        assertEquals("正文", reader(html).fetch(page).content)
        assertEquals("note", reader("note", mime = "text/plain").fetch(page).content)
        for (remote in listOf(reader("private", 302), reader("private", mime = "application/pdf"), reader("x".repeat(1_048_577)))) {
            val error = runCatching { remote.fetch(page) }.exceptionOrNull()
            assertTrue(error is IOException && !error.message.orEmpty().contains("private"))
        }
        assertEquals(5, requests)
    }

    @Test fun budgetCancellationAndSafeTruncation() = runTest {
        val read = WebFetch(setOf(host), { WebPage("Title", "one😀two") }, maxChars = 4, maxUses = 1)
        assertEquals("one", read.fetch(page).content)
        assertTrue(read.fetch(page).truncated)
        val tools = read.tools()
        val events = flow<ChatEvent> {
            repeat(2) { runTool(tools, ToolApprover.AlwaysApprove, "id$it", "web_fetch", """{"url":"$page"}""") }
        }.toList()
        assertEquals(1, events.filterIsInstance<ChatEvent.SourceUrl>().size)
        assertTrue(events.last() is ChatEvent.ToolError)
        val failed = runCatching { WebFetch(setOf(host), { error("secret") }).fetch(page) }.exceptionOrNull()
        assertFalse(failed!!.message.orEmpty().contains("secret"))
        assertTrue(runCatching { WebFetch(setOf(host), { awaitCancellation() }).fetch(page) }.exceptionOrNull() is IOException)
        assertTrue(runCatching { WebFetch(setOf(host), { throw CancellationException() }).fetch(page) }.exceptionOrNull() is CancellationException)
    }

    @Test fun liveProjectGuide() {
        assumeTrue(System.getenv("LIVE_WEB_FETCH") == "1")
        val document = runBlocking { WebFetch(setOf(host)).fetch(page) }
        assertTrue(document.title.contains("personal agent", ignoreCase = true))
        assertTrue(document.content.contains("TaskRuntime"))
        assertTrue(document.content.length <= 6000)
    }
}
