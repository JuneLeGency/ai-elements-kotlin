package dev.ai.elements.harness.fetch

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.jsoup.Jsoup

internal class PageFailure(message: String) : IOException(message)

internal object DefaultReader : WebFetchProvider {
    private val reader by lazy { PageReader(OkHttpClient()) }
    override suspend fun fetch(url: String) = reader.fetch(url)
}

internal class PageReader(client: OkHttpClient) : WebFetchProvider {
    private val transport = client.newBuilder().followRedirects(false).retryOnConnectionFailure(false)
        .callTimeout(15, TimeUnit.SECONDS).build()

    /** RFC 9110 §§8.3, 9.3.1, 15.4. A redirect is a new destination and needs a fresh decision. */
    override suspend fun fetch(url: String): WebPage = suspendCancellableCoroutine { continuation ->
        val request = Request.Builder().url(url)
            .header("User-Agent", "AI-Elements-Kotlin (+https://github.com/JuneLeGency/ai-elements-kotlin)")
            .header("Accept", "text/html, application/xhtml+xml, text/plain, text/markdown")
            .build()
        val call = transport.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                continuation.resumeWithException(PageFailure("Page connection failed."))
            }

            override fun onResponse(call: Call, response: Response) {
                val page = try {
                    response.use { read(it) }
                } catch (e: Exception) {
                    continuation.resumeWithException(if (e is PageFailure) e else PageFailure("Invalid page response."))
                    return
                }
                continuation.resume(page)
            }
        })
    }

    private fun read(response: Response): WebPage {
        if (response.code != 200) throw PageFailure("Page request failed (HTTP ${response.code}).")
        val type = response.body.contentType() ?: throw PageFailure("Missing document type.")
        val mime = "${type.type}/${type.subtype}"
        if (mime !in setOf("text/plain", "text/markdown", "text/html", "application/xhtml+xml")) {
            throw PageFailure("Only text and HTML documents are supported.")
        }
        val source = response.body.source()
        if (source.request(1_048_577L)) throw PageFailure("Page exceeds 1 MiB.")
        if (mime == "text/plain" || mime == "text/markdown") {
            return WebPage(response.request.url.host, source.readString(type.charset() ?: Charsets.UTF_8))
        }
        val doc = Jsoup.parse(source.inputStream(), type.charset()?.name(), response.request.url.toString())
        doc.select("script,style,template,noscript,nav,aside,footer,iframe,form,[hidden],[aria-hidden=true]").remove()
        val root = doc.selectFirst("main article") ?: doc.selectFirst("main") ?: doc.selectFirst("article") ?: doc.body()
        return WebPage(doc.title().ifBlank { root.selectFirst("h1")?.text().orEmpty() }, root.text())
    }
}
