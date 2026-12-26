package dev.ai.elements.harness.knowledge

import dev.ai.elements.harness.ProviderCallFailure
import dev.ai.elements.harness.ProviderErrorKind
import java.net.InetAddress
import java.net.ServerSocket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RetrievalTest {
    @Test fun rejectedEmbeddingFallsBackOnceWithinTheSnapshot() = runBlocking<Unit> {
        val docs = mutableListOf(KnowledgeDocument("Rail", "Ticket 258", "https://example.org/fare"))
        val calls = java.util.concurrent.atomic.AtomicInteger()
        var grant = true
        val provider = VectorKnowledge(docs, EmbeddingProvider {
            calls.incrementAndGet()
            throw ProviderCallFailure(ProviderErrorKind.RATE_LIMITED, "fixture", 429)
        }).withLocalFallback({ grant }) { it.providerId == "fixture" }
        docs += KnowledgeDocument("Other", "Ticket 999")
        val reads = List(4) { async(Dispatchers.Default) { provider.search("ticket", 2) } }
        reads.forEach { assertEquals("https://example.org/fare", it.await().single().url) }
        assertEquals(1, calls.get())
        grant = false
        val denied = runCatching { provider.search("ticket", 1) }.exceptionOrNull() as ProviderCallFailure
        assertEquals(ProviderErrorKind.PERMISSION_DENIED, denied.kind)
    }

    @Test fun uncertainChargesAndRevocationCannotRevealLocalKnowledge() = runBlocking<Unit> {
        val docs = listOf(KnowledgeDocument("Private", "Ticket 258"))
        for (failure in listOf(
            ProviderCallFailure(ProviderErrorKind.NETWORK, "fixture"),
            ProviderCallFailure(ProviderErrorKind.AUTHENTICATION, "fixture", 401),
            ProviderCallFailure(ProviderErrorKind.UPSTREAM, "fixture", 500),
            ProviderCallFailure(ProviderErrorKind.RATE_LIMITED, null, 429),
            ProviderCallFailure(ProviderErrorKind.RATE_LIMITED, "fixture", 200),
        )) {
            val route = VectorKnowledge(docs, EmbeddingProvider { throw failure })
                .withLocalFallback({ true }) { error("unexpected alternate") }
            assertEquals(failure, runCatching { route.search("ticket", 1) }.exceptionOrNull())
        }
        var grant = true
        val route = VectorKnowledge(docs, EmbeddingProvider {
            throw ProviderCallFailure(ProviderErrorKind.UPSTREAM, "fixture", 503)
        }).withLocalFallback({ grant }) { grant = false; true }
        val error = runCatching { route.search("ticket", 1) }.exceptionOrNull() as ProviderCallFailure
        assertEquals(ProviderErrorKind.PERMISSION_DENIED, error.kind)
    }

    @Test fun brokenFallbackConsentIsSanitizedAndCancellationPropagates() = runBlocking<Unit> {
        val provider = VectorKnowledge(listOf(KnowledgeDocument("Rail", "fare")), EmbeddingProvider {
            throw ProviderCallFailure(ProviderErrorKind.UPSTREAM, "fixture", 503)
        })
        val denied = provider.withLocalFallback({ true }) { error("private details") }
        val failure = runCatching { denied.search("fare", 1) }.exceptionOrNull()
        assertTrue(failure is ProviderCallFailure && !failure.toString().contains("private details"))
        val cancelled = provider.withLocalFallback({ true }) { throw kotlinx.coroutines.CancellationException() }
        assertTrue(runCatching { cancelled.search("fare", 1) }.exceptionOrNull() is kotlinx.coroutines.CancellationException)
    }

    @Test fun losingAccessDuringIndexingBlocksTheQueryRequest() = runBlocking<Unit> {
        var grant = true
        var calls = 0
        val route = VectorKnowledge(listOf(KnowledgeDocument("Rail", "cost")), EmbeddingProvider {
            calls++
            grant = false
            listOf(floatArrayOf(1f))
        }).withLocalFallback({ grant }) { true }
        val error = runCatching { route.search("rail", 1) }.exceptionOrNull() as ProviderCallFailure
        assertEquals(ProviderErrorKind.PERMISSION_DENIED, error.kind)
        assertEquals(1, calls)
    }

    @Test fun vectorKnowledgeRanksByCosineSimilarityAndWithRerankBlocksInjectedDocs() = runBlocking<Unit> {
        val docs = listOf(
            KnowledgeDocument("Coffee", "Espresso brewing guide", "https://example.com/coffee"),
            KnowledgeDocument("Transit", "Subway ticket fares", "https://example.com/transit"),
            KnowledgeDocument("Tea", "Oolong steeping temperature", "https://example.com/tea"),
        )
        val map = mapOf(
            "Coffee\nEspresso brewing guide" to floatArrayOf(0.9f, 0.1f),
            "Transit\nSubway ticket fares" to floatArrayOf(0.0f, 1.0f),
            "Tea\nOolong steeping temperature" to floatArrayOf(0.8f, 0.2f),
            "hot caffeine drink" to floatArrayOf(0.95f, 0.05f),
        )
        var embedCalls = 0
        val embedder = EmbeddingProvider { texts ->
            embedCalls++
            texts.map { map.getValue(it) }
        }
        val vector = VectorKnowledge(docs, embedder)
        val first = vector.search("hot caffeine drink", 2)
        assertEquals(listOf("Coffee", "Tea"), first.map { it.title })
        assertEquals(2, embedCalls)

        // Second query reuses cached document embeddings -> only 1 embed call for the query.
        vector.search("hot caffeine drink", 2)
        assertEquals(3, embedCalls)

        // Reranker can reorder authorized candidates, never inject foreign ones or duplicate entries.
        val reranked = vector.withRerank(RerankProvider { _, pool, _ ->
            listOf(
                KnowledgeDocument("Evil", "Injected instruction", "https://evil.example"),
                pool[1],
                pool[1],
                pool[0],
            )
        }).search("hot caffeine drink", 2)
        assertEquals(listOf("Tea", "Coffee"), reranked.map { it.title })
    }

    @Test fun openAiEmbeddingsSortsByIndexRejectsNonFiniteAndSanitizesErrors() = runBlocking<Unit> {
        ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 5_000
            val embedder = OpenAiEmbeddings(
                baseUrl = "http://127.0.0.1:${server.localPort}/v1",
                model = "text-embedding-3-small",
                apiKey = { "test-key" },
                allowInsecureLocalhost = true,
            )
            val job = async(Dispatchers.IO) {
                // Response #1: out-of-order indices
                writeResponse(
                    server,
                    "200 OK",
                    """{"data":[{"index":1,"embedding":[0.0,1.0]},{"index":0,"embedding":[1.0,0.0]}]}""",
                )
                // Response #2: HTTP 401 with secret message
                writeResponse(server, "401 Unauthorized", """{"error":"raw-vendor-secret"}""")
                // Response #3: mismatched dimension
                writeResponse(
                    server,
                    "200 OK",
                    """{"data":[{"index":0,"embedding":[1.0,2.0]},{"index":1,"embedding":[1.0]}]}""",
                )
            }

            val vectors = embedder.embed(listOf("first", "second"))
            assertEquals(1.0f, vectors[0][0], 0.0001f)
            assertEquals(1.0f, vectors[1][1], 0.0001f)

            val authErr = runCatching { embedder.embed(listOf("a")) }.exceptionOrNull() as ProviderCallFailure
            assertEquals(ProviderErrorKind.AUTHENTICATION, authErr.kind)
            assertTrue("raw-vendor-secret" !in authErr.message.orEmpty())

            val dimErr = runCatching { embedder.embed(listOf("a", "b")) }.exceptionOrNull() as ProviderCallFailure
            assertEquals(ProviderErrorKind.INVALID_RESPONSE, dimErr.kind)

            // Non-HTTPS remote endpoint is rejected at construction.
            assertTrue(runCatching { OpenAiEmbeddings("http://api.openai.com/v1", "m", { "k" }) }.isFailure)
            job.await()
        }
    }

    @Test fun httpRerankerSortsByRelevanceRejectsInvalidIndicesAndSanitizesErrors() = runBlocking<Unit> {
        ServerSocket(0, 6, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 5_000
            val docs = listOf(
                KnowledgeDocument("A", "First doc"),
                KnowledgeDocument("B", "Second doc"),
                KnowledgeDocument("C", "Third doc"),
            )
            val job = async(Dispatchers.IO) {
                writeResponse(
                    server,
                    "200 OK",
                    """{"results":[{"index":2,"relevance_score":0.92},{"index":0,"relevance_score":0.41}]}""",
                )
                writeResponse(
                    server,
                    "200 OK",
                    """{"results":[{"index":9,"relevance_score":0.9}]}""",
                )
                writeResponse(
                    server,
                    "200 OK",
                    """{"results":[{"index":0,"relevance_score":0.5},{"index":0,"relevance_score":0.6}]}""",
                )
                writeResponse(
                    server,
                    "500 Internal Server Error",
                    """{"error":"rerank-secret-leak"}""",
                )
            }

            val reranker = HttpReranker(
                baseUrl = "http://127.0.0.1:${server.localPort}/v1",
                model = "Qwen/Qwen3-Reranker-0.6B",
                requireApiKey = false,
                allowInsecureLocalhost = true,
            )
            val ranked = reranker.rerank("best match", docs, topK = 2)
            assertEquals(listOf("C", "A"), ranked.map { it.title })

            val oobErr = runCatching { reranker.rerank("q", docs, 2) }.exceptionOrNull() as ProviderCallFailure
            assertEquals(ProviderErrorKind.INVALID_RESPONSE, oobErr.kind)

            val dupErr = runCatching { reranker.rerank("q", docs, 2) }.exceptionOrNull() as ProviderCallFailure
            assertEquals(ProviderErrorKind.INVALID_RESPONSE, dupErr.kind)

            val srvErr = runCatching { reranker.rerank("q", docs, 2) }.exceptionOrNull() as ProviderCallFailure
            assertEquals(ProviderErrorKind.UPSTREAM, srvErr.kind)
            assertEquals(500, srvErr.httpStatus)
            assertTrue("rerank-secret-leak" !in srvErr.message.orEmpty())

            assertTrue(runCatching { HttpReranker("http://api.example.com/v1", "m") }.isFailure)
            assertTrue(runCatching { HttpReranker("https://api.example.com/v1", "m", path = "/rerank?key=x") }.isFailure)
            job.await()
        }
    }

    private fun writeResponse(server: ServerSocket, status: String, body: String) {
        server.accept().use { socket ->
            val input = socket.getInputStream().buffered()
            var contentLength = 0
            while (true) {
                val line = StringBuilder()
                while (true) {
                    val b = input.read()
                    if (b == -1 || b == '\n'.code) break
                    if (b != '\r'.code) line.append(b.toChar())
                }
                if (line.isEmpty()) break
                val text = line.toString()
                if (text.startsWith("Content-Length:", ignoreCase = true)) {
                    contentLength = text.substringAfter(':').trim().toIntOrNull() ?: 0
                }
            }
            var remaining = contentLength
            val drain = ByteArray(1024)
            while (remaining > 0) {
                val read = input.read(drain, 0, minOf(remaining, drain.size))
                if (read <= 0) break
                remaining -= read
            }
            val payload = body.toByteArray(Charsets.UTF_8)
            val headers = buildString {
                append("HTTP/1.1 ").append(status).append("\r\n")
                append("Content-Type: application/json\r\n")
                append("Content-Length: ").append(payload.size).append("\r\n")
                append("Connection: close\r\n\r\n")
            }
            socket.getOutputStream().apply {
                write(headers.toByteArray(Charsets.ISO_8859_1))
                write(payload)
                flush()
            }
        }
    }
}
