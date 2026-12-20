package dev.ai.elements.harness.runtime

import com.sun.net.httpserver.HttpServer
import dev.ai.elements.core.agent.AgentTool
import dev.ai.elements.core.agent.StaticCapability
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.ToolDecision
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.harness.AgentHarness
import dev.ai.elements.harness.ModelCandidate
import dev.ai.elements.harness.ModelRouter
import java.math.BigDecimal
import java.net.InetSocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TaskSpendTest {
    @get:Rule val dir = TemporaryFolder()
    private val file get() = dir.root.resolve("spend")
    private val ledger get() = FileTaskSpend(file, "account-a")
    private val prices = mapOf("primary" to ModelPrice(BigDecimal("1.25"), BigDecimal("3.50")))
    private val limits = SpendLimits(BigDecimal("0.01"), BigDecimal("0.001"), BigDecimal("0.001"))

    private fun CoroutineScope.runtime(
        port: Int, rates: Map<String, ModelPrice> = prices, fallback: Boolean = false,
        budget: SpendLimits = limits, tools: List<AgentTool> = emptyList(),
    ): TaskRuntime {
        val profile = ProviderProfile("local", "Fixture", ProviderKind.OLLAMA, "http://127.0.0.1:$port", "primary")
        val router = if (fallback) ModelRouter(listOf(ModelCandidate("primary"), ModelCandidate("backup")), setOf(503))
            else ModelRouter(listOf(ModelCandidate("primary", true)))
        return TaskRuntime(this, FileTaskStore(dir.root.resolve("tasks"))) { task, approver ->
            val model = ledger.model(task, router, profile, budget, rates, stillAuthorized = { true })
            AgentHarness(model, capabilities = { listOf(StaticCapability(tools = tools)) }).backend(approver)
        }
    }

    private suspend fun TaskRuntime.waitFor(id: String): AgentTask {
        val run = tasks.value.single { it.id == id }.runId
        return withTimeout(10_000) { requireNotNull(await(id, run)) }
    }

    @Test fun authorizedRejectionTransfersTheReservationToThePricedBackup() = runBlocking<Unit> {
        val requests = AtomicInteger()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            exchange.use {
                it.requestBody.readBytes()
                if (requests.incrementAndGet() == 1) {
                    it.sendResponseHeaders(503, -1)
                } else {
                    val reply = """{"message":{"role":"assistant","content":"ok"},"done":true,"prompt_eval_count":2,"eval_count":1}"""
                    it.responseHeaders.add("Content-Type", "application/x-ndjson")
                    it.sendResponseHeaders(200, reply.length.toLong())
                    it.responseBody.write(reply.encodeToByteArray())
                }
            }
        }
        server.start()
        try {
            val rates = prices + ("backup" to ModelPrice(BigDecimal("4"), BigDecimal("2")))
            val tasks = runtime(server.address.port, rates, fallback = true)
            val id = tasks.submit("thread", "worker", "test")
            assertEquals(AgentTaskStatus.COMPLETED, tasks.waitFor(id).status)
            assertEquals(2, requests.get())
            val local = ledger.usageRecords().single()
            assertTrue(local.confirmed)
            assertEquals(local, FileTaskSpend(file, "account-a").usageRecords().single())
            val entry = ledger.entries(id).single()
            assertEquals("backup", entry.model)
            assertEquals(0, BigDecimal("0.000010").compareTo(entry.estimatedUsd))
        } finally {
            server.stop(0)
        }
    }

    @Test fun unpricedBackupCannotRunOrChargeAKnownRejectedPrimary() = runBlocking<Unit> {
        val requests = AtomicInteger()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            exchange.use {
                requests.incrementAndGet()
                it.requestBody.readBytes()
                it.sendResponseHeaders(503, -1)
            }
        }
        server.start()
        try {
            val tasks = runtime(server.address.port, fallback = true)
            val id = tasks.submit("thread", "worker", "no backup rate")
            assertEquals("POLICY", tasks.waitFor(id).attempts.single().failure)
            assertEquals(1, requests.get())
            assertTrue(ledger.entries().isEmpty())
        } finally {
            server.stop(0)
        }
    }

    @Test fun settledUsageSurvivesRestoreAndBlocksAnUnaffordableFollowUp() = runBlocking<Unit> {
        val requests = AtomicInteger()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            exchange.use {
                requests.incrementAndGet()
                it.requestBody.readBytes()
                val reply = """{"message":{"role":"assistant","content":"ok"},"done":true,"prompt_eval_count":2,"eval_count":1}"""
                it.responseHeaders.add("Content-Type", "application/x-ndjson")
                it.sendResponseHeaders(200, reply.length.toLong())
                it.responseBody.write(reply.encodeToByteArray())
            }
        }
        server.start()
        try {
            val tasks = runtime(server.address.port)
            val id = tasks.submit("thread", "worker", "sensitive prompt")
            val first = tasks.waitFor(id)
            assertEquals(AgentTaskStatus.COMPLETED, first.status)
            val entry = ledger.entries(id).single()
            assertEquals(first.runId, entry.runId)
            assertEquals("primary", entry.model)
            assertEquals(2L, entry.inputTokens)
            assertEquals(1L, entry.outputTokens)
            assertEquals(0, BigDecimal("0.000006").compareTo(entry.estimatedUsd))
            assertFalse(file.readText().contains("sensitive prompt"))
            assertTrue(runCatching { FileTaskSpend(file, "another").entries(id) }.isFailure)
            val restored = runtime(server.address.port)
            restored.restore()
            val wake = TaskWakeups(dir.root.resolve("wake"), { restored.tasks.value }, { true }) { task, valid ->
                val profile = ProviderProfile("local", "Fixture", ProviderKind.OLLAMA,
                    "http://127.0.0.1:${server.address.port}", "primary")
                ledger.model(task, ModelRouter(listOf(ModelCandidate("primary"))), profile, limits, prices, valid)
            }
            assertTrue(wake.runNext(Long.MAX_VALUE) { true })
            assertTrue(wake.reports().isEmpty())
            assertNull(wake.nextAt())
            assertEquals(1, requests.get())
            assertTrue(restored.followUp(id, first.runId, "again"))
            assertEquals("POLICY", restored.waitFor(id).attempts.last().failure)
            assertEquals(1, requests.get())
            file.writeText(file.readText().replace("0.00000600", "-1"))
            assertTrue("A damaged entry must never add credit", runCatching { ledger.entries(id) }.isFailure)
        } finally {
            server.stop(0)
        }
    }

    @Test fun attentionBriefCannotTakeTheLastRequestFromTheWorker() = runBlocking<Unit> {
        val requests = AtomicInteger()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            requests.incrementAndGet()
            exchange.close()
        }
        server.start()
        try {
            val task = AgentTask("id", "chat", "run", "agent", "goal", 0,
                AgentTaskStatus.WAITING_APPROVAL, approvalId = "one")
            val wake = TaskWakeups(dir.root.resolve("wake"), { listOf(task) }, { true }) { lead, valid ->
                val profile = ProviderProfile("local", "Fixture", ProviderKind.OLLAMA,
                    "http://127.0.0.1:${server.address.port}", "primary")
                ledger.model(lead, ModelRouter(listOf(ModelCandidate("primary"))), profile, limits, prices, valid)
            }
            assertTrue(wake.runNext(1) { true })
            assertEquals(0, requests.get())
            assertTrue(ledger.entries().isEmpty())
            assertTrue(wake.reports().isEmpty())
        } finally {
            server.stop(0)
        }
    }

    @Test fun concurrentTaskCannotSpendAnInFlightOrCancelledReservation() = runBlocking<Unit> {
        val started = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            exchange.use {
                it.requestBody.readBytes()
                started.complete(Unit)
                release.await(6, TimeUnit.SECONDS)
            }
        }
        server.start()
        try {
            val one = SpendLimits(BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE)
            val tasks = runtime(server.address.port, budget = one)
            val id = tasks.submit("a", "worker", "first")
            withTimeout(5000) { started.await() }
            val hold = ledger.entries(id).single()
            assertNull(hold.estimatedUsd)
            assertEquals(BigDecimal.ONE, hold.reservedUsd)
            val other = tasks.submit("b", "worker", "second")
            assertEquals("POLICY", tasks.waitFor(other).attempts.single().failure)
            assertTrue(tasks.cancel(id, hold.runId))
            val restored = runtime(server.address.port, budget = one)
            restored.restore()
            val next = restored.submit("b", "worker", "third")
            assertEquals("POLICY", restored.waitFor(next).attempts.single().failure)
            assertEquals(BigDecimal.ONE, ledger.entries(id).single().reservedUsd)
        } finally {
            release.countDown()
            server.stop(0)
        }
    }

    @Test fun noPriceOrUnreadableLedgerStopsBeforeDispatch() = runBlocking<Unit> {
        val tasks = runtime(1, emptyMap())
        val id = tasks.submit("a", "worker", "no rate")
        assertEquals("POLICY", tasks.waitFor(id).attempts.single().failure)
        assertTrue(ledger.entries(id).isEmpty())
        file.writeText("unreadable")
        val next = runtime(1)
        val blocked = next.submit("b", "worker", "broken")
        assertEquals("POLICY", next.waitFor(blocked).attempts.single().failure)
        assertEquals("unreadable", file.readText())
    }

    @Test fun incompleteUsageAndUnderestimatedChargesStopBeforeLocalEffects() = runBlocking<Unit> {
        val effects = AtomicInteger()
        val tool = object : AgentTool {
            override val name = "change"
            override val description = "Change"
            override val parameters = JsonObject(emptyMap())
            override suspend fun execute(arguments: JsonObject) = effects.incrementAndGet().toString()
        }
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val requests = AtomicInteger()
        server.createContext("/") { exchange ->
            exchange.use {
                it.requestBody.readBytes()
                val input = if (requests.incrementAndGet() == 1) 0 else 1000
                val reply = """{"message":{"role":"assistant","tool_calls":[{"function":{"name":"change","arguments":{}}}]},"done":true,"prompt_eval_count":$input,"eval_count":1}"""
                it.responseHeaders.add("Content-Type", "application/x-ndjson")
                it.sendResponseHeaders(200, reply.length.toLong())
                it.responseBody.write(reply.encodeToByteArray())
            }
        }
        server.start()
        try {
            val tasks = runtime(server.address.port, tools = listOf(tool))
            val first = tasks.submit("a", "worker", "uncertain")
            assertEquals("POLICY", tasks.waitFor(first).attempts.single().failure)
            assertNull(ledger.entries(first).single().estimatedUsd)
            val second = tasks.submit("a", "worker", "excess")
            assertEquals("POLICY", tasks.waitFor(second).attempts.single().failure)
            assertEquals(0, BigDecimal("0.0012535").compareTo(ledger.entries(second).single().estimatedUsd))
            assertEquals(2, requests.get())
            assertEquals(0, effects.get())
        } finally {
            server.stop(0)
        }
    }

    @Test fun approvalSeesSettledUsageAndEachContinuationGetsItsOwnReceipt() = runBlocking<Unit> {
        val effects = AtomicInteger()
        val tool = object : AgentTool {
            override val name = "change"
            override val description = "Change"
            override val requiresApproval = true
            override val parameters = JsonObject(emptyMap())
            override suspend fun execute(arguments: JsonObject) = effects.incrementAndGet().toString()
        }
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val requests = AtomicInteger()
        server.createContext("/") { exchange ->
            exchange.use {
                it.requestBody.readBytes()
                val reply = if (requests.incrementAndGet() == 1) {
                    """{"message":{"role":"assistant","tool_calls":[{"function":{"name":"change","arguments":{}}}]},"done":true,"prompt_eval_count":2,"eval_count":1}"""
                } else {
                    """{"message":{"role":"assistant","content":"ok"},"done":true,"prompt_eval_count":4,"eval_count":2}"""
                }
                it.responseHeaders.add("Content-Type", "application/x-ndjson")
                it.sendResponseHeaders(200, reply.length.toLong())
                it.responseBody.write(reply.encodeToByteArray())
            }
        }
        server.start()
        try {
            val budget = SpendLimits(BigDecimal.ONE, BigDecimal.ONE, BigDecimal("0.01"))
            val tasks = runtime(server.address.port, budget = budget, tools = listOf(tool))
            val id = tasks.submit("a", "worker", "wait for me")
            val waiting = withTimeout(10_000) {
                tasks.tasks.first { it.single().status == AgentTaskStatus.WAITING_APPROVAL }.single()
            }
            assertEquals(0, effects.get())
            assertEquals(0, BigDecimal("0.000006").compareTo(ledger.entries(id).single().estimatedUsd))
            assertTrue(tasks.decide(id, waiting.runId, requireNotNull(waiting.approvalId), ToolDecision(true)))
            val result = tasks.waitFor(id)
            assertEquals(AgentTaskStatus.COMPLETED, result.status)
            assertEquals(1, effects.get())
            assertEquals(2, requests.get())
            assertEquals(9L, result.attempts.single().tokens)
            val charges = ledger.entries(id)
            assertEquals(listOf(waiting.runId, waiting.runId), charges.map { it.runId })
            assertEquals(0, BigDecimal("0.000018").compareTo(charges.sumOf { requireNotNull(it.estimatedUsd) }))
        } finally {
            server.stop(0)
        }
    }

    @Test fun singleRequestSharesAccountLedgerBlocksSecondRequestAndChecksAffordability() = runBlocking<Unit> {
        val requests = AtomicInteger()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            exchange.use {
                it.requestBody.readBytes()
                val n = requests.incrementAndGet()
                val reply = if (n == 2) {
                    """{"message":{"role":"assistant","tool_calls":[{"function":{"name":"noop","arguments":{}}}]},"done":true,"prompt_eval_count":2,"eval_count":1}"""
                } else {
                    """{"message":{"role":"assistant","content":"[]"},"done":true,"prompt_eval_count":2,"eval_count":1}"""
                }
                it.responseHeaders.add("Content-Type", "application/x-ndjson")
                it.sendResponseHeaders(200, reply.length.toLong())
                it.responseBody.write(reply.encodeToByteArray())
            }
        }
        server.start()
        try {
            val profile = ProviderProfile("local", "Fixture", ProviderKind.OLLAMA, "http://127.0.0.1:${server.address.port}", "primary")
            val router = ModelRouter(listOf(ModelCandidate("primary", supportsTools = true)))
            val tight = SpendLimits(BigDecimal("0.001"), BigDecimal("0.001"), BigDecimal("0.0006"))
            assertTrue(ledger.canAfford("consolidation", tight))

            val msg = dev.ai.elements.core.model.Message("u1", dev.ai.elements.core.model.Role.USER, listOf(dev.ai.elements.core.model.TextPart("p1", "hi")))
            val binding = ledger.singleRequest("consolidation", "run-1", router, profile, tight, prices, stillAuthorized = { true })
            val events = mutableListOf<dev.ai.elements.core.chat.ChatEvent>()
            binding.backend(emptyList(), "sys", dev.ai.elements.core.chat.ToolApprover { false }).stream(listOf(msg)).collect { events += it }
            assertTrue(events.any { it is dev.ai.elements.core.chat.ChatEvent.TextDelta })
            assertEquals(1, requests.get())
            assertEquals(0, BigDecimal("0.000006").compareTo(ledger.entries("consolidation").single().estimatedUsd))

            // Attempting a second tool-step request inside a singleRequest call fails closed before hitting the server.
            val noop = object : AgentTool {
                override val name = "noop"
                override val description = "Noop"
                override val parameters = JsonObject(emptyMap())
                override suspend fun execute(arguments: JsonObject) = "ok"
            }
            val second = ledger.singleRequest("consolidation", "run-2", router, profile, tight, prices, stillAuthorized = { true })
            val failed = runCatching {
                second.backend(listOf(noop), "sys", dev.ai.elements.core.chat.ToolApprover { false }).stream(listOf(msg)).collect { }
            }
            assertTrue(failed.exceptionOrNull() is RunLimit)
            assertEquals(2, requests.get())

            // Exhausting the account via a tiny remaining ceiling reports canAfford == false.
            val exhausted = SpendLimits(BigDecimal("0.0005"), BigDecimal("0.0005"), BigDecimal("0.0005"))
            assertFalse(ledger.canAfford("other-scope", exhausted))
        } finally {
            server.stop(0)
        }
    }
}
