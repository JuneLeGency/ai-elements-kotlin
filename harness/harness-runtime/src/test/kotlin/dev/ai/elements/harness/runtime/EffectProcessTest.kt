package dev.ai.elements.harness.runtime

import com.sun.net.httpserver.HttpServer
import dev.ai.elements.core.chat.AgentTaskStatus
import java.io.File
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private fun request(port: Int, key: String, method: String): EffectStatus {
    val connection = URL("http://127.0.0.1:$port/operations/$key").openConnection(Proxy.NO_PROXY) as HttpURLConnection
    return try {
        connection.connectTimeout = 5000
        connection.readTimeout = 20000
        connection.instanceFollowRedirects = false
        connection.requestMethod = method
        if (method == "POST") {
            connection.doOutput = true
            connection.setFixedLengthStreamingMode(0)
            connection.outputStream.close()
        }
        if (connection.responseCode == 204) EffectStatus.APPLIED else EffectStatus.UNKNOWN
    } finally {
        connection.disconnect()
    }
}

/** The test terminates this disposable JVM only after the separate receiver commits. */
object DeliveryProcess {
    @JvmStatic fun main(args: Array<String>) = runBlocking<Unit> {
        val box = TaskOutbox(File(args[0]))
        val journal = EffectJournal(File(args[1]))
        box.flushClassified(100, maxAttempts = 2, retryDelayMillis = 10) { item ->
            item.deliverReconciled(journal, { true }, { request(args[2].toInt(), it.key, "POST") },
                { error("unexpected lookup") })
        }
    }
}

class EffectProcessTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun killedSenderIsReconciledByKeyAfterBackoffWithTwoCompetingWakeups() = runBlocking<Unit> {
        val queue = temp.root.resolve("queue.json")
        val effects = temp.root.resolve("effects.json")
        val task = AgentTask("task", "chat", "run", "worker", "private goal", 1, AgentTaskStatus.COMPLETED)
        TaskOutbox(queue).enqueue(task, setOf(DeliveryChannel.CHAT))
        val committed = CountDownLatch(1)
        val release = CountDownLatch(1)
        val posts = AtomicInteger()
        val lookups = AtomicInteger()
        val applied = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/operations/") { exchange ->
            exchange.use {
                val key = it.requestURI.path.substringAfterLast('/')
                if (it.requestMethod == "POST") {
                    posts.incrementAndGet()
                    applied.add(key)
                    committed.countDown()
                    release.await(20, TimeUnit.SECONDS)
                } else {
                    lookups.incrementAndGet()
                    it.sendResponseHeaders(if (key in applied) 204 else 404, -1)
                }
            }
        }
        val cp = listOf(DeliveryProcess::class.java, TaskOutbox::class.java, AgentTaskStatus::class.java,
            Unit::class.java, Dispatchers::class.java, Json::class.java, Serializable::class.java)
            .map { File(requireNotNull(it.protectionDomain.codeSource).location.toURI()).path }
            .distinct().joinToString(File.pathSeparator)
        val log = temp.root.resolve("sender.log")
        server.start()
        val process = ProcessBuilder(File(System.getProperty("java.home"), "bin/java").path, "-cp", cp,
            DeliveryProcess::class.java.name, queue.path, effects.path, server.address.port.toString())
            .redirectErrorStream(true).redirectOutput(log)
        val sender = try {
            process.start()
        } catch (failure: Throwable) {
            server.stop(0)
            throw failure
        }
        try {
            assertTrue("sender did not reach receiver", committed.await(12, TimeUnit.SECONDS))
            val receipt = EffectJournal(effects).pending().single()
            assertTrue(receipt.key in applied)
            EffectJournal(effects).checkDue(101, 10, 2, 1, { true }) { fail("sender still active"); EffectStatus.UNKNOWN }
            sender.destroyForcibly()
            assertTrue(sender.waitFor(5, TimeUnit.SECONDS))
            release.countDown()
            suspend fun flush(now: Long) = TaskOutbox(queue).flushClassified(now, maxAttempts = 2, retryDelayMillis = 10) { item ->
                item.deliverReconciled(EffectJournal(effects), { true },
                    { request(server.address.port, it.key, "POST") },
                    { request(server.address.port, it.key, "GET") })
            }
            val pending = flush(109)
            assertEquals(0, lookups.get())
            assertEquals(110L, pending.single().notBeforeMs)
            val attempts = List(2) { async(Dispatchers.IO) { flush(110) } }
            attempts.forEach { assertTrue(it.await().isEmpty()) }
            TaskOutbox(queue).enqueue(task, setOf(DeliveryChannel.CHAT))
            assertTrue(flush(200).isEmpty())
            assertEquals(1, posts.get())
            assertEquals(1, lookups.get())
            assertEquals(1, applied.size)
            assertTrue(EffectJournal(effects).pending().isEmpty())
            assertTrue(TaskOutbox(queue).failures().isEmpty())
            assertFalse(queue.readText().contains("private goal"))
        } finally {
            release.countDown()
            sender.destroyForcibly().waitFor()
            server.stop(0)
            if (committed.count > 0) println(log.readText().take(1024))
        }
    }
}
