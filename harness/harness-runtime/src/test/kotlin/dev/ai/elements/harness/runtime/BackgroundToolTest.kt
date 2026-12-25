package dev.ai.elements.harness.runtime

import com.sun.net.httpserver.HttpServer
import dev.ai.elements.core.agent.AgentTool
import dev.ai.elements.core.agent.StaticCapability
import dev.ai.elements.core.agent.ToolCallContext
import dev.ai.elements.core.model.ToolState
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.ToolDecision
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.harness.AgentHarness
import dev.ai.elements.harness.ModelCandidate
import dev.ai.elements.harness.ModelRouter
import java.math.BigDecimal
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BackgroundToolTest {
    @get:Rule val dir = TemporaryFolder()
    private val store get() = FileTaskStore(dir.root.resolve("tasks"))
    private val steps get() = FileToolSteps(dir.root.resolve("steps"), "account")
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val requests = CopyOnWriteArrayList<JsonObject>()
    private val calls = CopyOnWriteArrayList<String>()
    private val read = setOf("read")
    private val done = """{"message":{"role":"assistant","content":"done"},"done":true}"""
    private fun batch(vararg tools: String): String {
        val entries = tools.mapIndexed { i, name ->
            """{"id":"c$i","function":{"name":"$name","arguments":{"i":$i}}}"""
        }
        return """{"message":{"role":"assistant","tool_calls":[${entries.joinToString()}]},"done":true}"""
    }
    private var response: (Int) -> String? = { if (it == 1) batch("read", "read") else done }
    private var perform: suspend (String) -> Unit = {}
    @Volatile private var authorized = true

    @Before fun start() {
        server.createContext("/") { exchange ->
            exchange.use {
                requests += Json.parseToJsonElement(it.requestBody.bufferedReader().readText()).jsonObject
                val result = response(requests.size) ?: return@use
                val bytes = (result + "\n").encodeToByteArray()
                it.responseHeaders.add("Content-Type", "application/x-ndjson")
                it.sendResponseHeaders(200, bytes.size.toLong())
                it.responseBody.write(bytes)
            }
        }
        server.start()
    }
    @After fun stop() = server.stop(0)

    private fun tool(id: String) = object : AgentTool {
        override val name = id
        override val requiresApproval = id == "write"
        override val parameters = JsonObject(emptyMap())
        override val description = id
        override suspend fun execute(arguments: JsonObject): String {
            val key = "$id-${arguments["i"]}"
            calls += key
            perform(key)
            return key
        }
    }

    private fun CoroutineScope.runtime(
        file: FileToolSteps = steps, parallelism: Int = 2, maxCalls: Int = 10, spend: FileTaskSpend? = null,
        background: Boolean = false, reservation: String = "0.5",
    ): TaskRuntime {
        val profile = ProviderProfile("local", "Local", ProviderKind.OLLAMA, "http://127.0.0.1:${server.address.port}", "model")
        val router = ModelRouter(listOf(ModelCandidate("model", supportsTools = true)))
        return TaskRuntime(this, store, policy = {
            TaskPolicy(readOnlyTools = read, allowLocalRestart = true, maxTaskToolCalls = maxCalls)
        }) { task, approver ->
            val model = spend?.model(
                task, router, profile, SpendLimits(BigDecimal.ONE, BigDecimal.ONE, BigDecimal(reservation)),
                mapOf("model" to ModelPrice(BigDecimal.ONE, BigDecimal.ONE)), stillAuthorized = { true },
            ) ?: router.model(profile, { true })
            val binding = if (background) file.bindBackground(task, model, read, parallelism, afterMillis = 30) { authorized }
                else file.bind(task, model, read, parallelism, stillAuthorized = { authorized })
            AgentHarness(binding, capabilities = {
                selectedCapabilities(setOf("local"), mapOf("local" to {
                    StaticCapability(tools = listOf(tool("read"), tool("write")))
                }))
            }).backend(approver)
        }
    }

    private suspend fun TaskRuntime.waitForTask(): AgentTask {
        val task = tasks.value.single()
        return withTimeout(8_000) { requireNotNull(await(task.id, task.runId)) }
    }
    private fun outputs(request: Int) = requests[request].getValue("messages").jsonArray
        .map { it.jsonObject }.filter { it["role"]?.jsonPrimitive?.content == "tool" }
        .map { it.getValue("content").jsonPrimitive.content }

    @Test fun overlappingReadsJoinInRequestOrderAndRestoreAtTheNextModelStep() = runBlocking<Unit> {
        val second = CompletableDeferred<Unit>()
        perform = { key ->
            if (key == "read-0") withTimeout(3_000) { second.await() } else second.complete(Unit)
        }
        response = { when (it) {
            1 -> batch("read", "read")
            2 -> null
            else -> done
        } }
        val first = runtime()
        val id = first.submit("conversation", "pinned", "check")
        val failed = first.waitForTask()
        assertEquals(AgentTaskStatus.FAILED, failed.status)
        assertEquals(listOf("read-0", "read-1"), outputs(1))
        assertEquals(2, steps.completedCalls(failed, failed.runId))
        val restored = runtime()
        restored.restore()
        assertTrue(restored.restart(id, failed.runId))
        val end = restored.waitForTask()
        assertEquals(AgentTaskStatus.COMPLETED, end.status)
        assertEquals(requests[1], requests[2])
        assertEquals(2, calls.size)
        assertEquals(0, end.attempts.last().toolCalls)
        val parts = end.runSnapshot(failed.runId)!!.messages.single().parts.filterIsInstance<ToolPart>()
        assertEquals(listOf("read-0", "read-1"), parts.map { it.output })
    }

    @Test fun budgetRejectsTheWholeBatchBeforeAnyExecution() = runBlocking<Unit> {
        val tasks = runtime(maxCalls = 1)
        tasks.submit("thread", "worker", "test")
        val result = tasks.waitForTask()
        assertEquals("TOOL_LIMIT", result.attempts.single().failure)
        assertTrue(calls.isEmpty())
        assertEquals(1, requests.size)
    }

    @Test fun approvalSeparatesReadsAndWritesNeverBecomeRestartable() = runBlocking<Unit> {
        response = { if (it == 1) batch("read", "read", "write", "read") else null }
        val tasks = runtime()
        val id = tasks.submit("thread", "worker", "test")
        val waiting = withTimeout(5_000) {
            tasks.tasks.first { it.single().status == AgentTaskStatus.WAITING_APPROVAL }.single()
        }
        assertEquals(setOf("read-0", "read-1"), calls.toSet())
        assertFalse(tasks.decide(id, waiting.runId, "c0", ToolDecision(true)))
        assertTrue(tasks.decide(id, waiting.runId, "c2", ToolDecision(true)))
        val result = tasks.waitForTask()
        assertEquals(listOf("write-2", "read-3"), calls.takeLast(2))
        assertFalse(tasks.restart(id, result.runId))
        assertEquals(0, steps.completedCalls(result, result.runId))
    }

    @Test fun cancellationStopsEveryWorkerAndNeverPublishesAnUnsettledStep() = runBlocking<Unit> {
        val started = CompletableDeferred<Unit>()
        val cancelled = CopyOnWriteArrayList<String>()
        val finished = CompletableDeferred<Unit>()
        perform = { key ->
            if (calls.size == 2) started.complete(Unit)
            try {
                awaitCancellation()
            } finally {
                cancelled += key
                if (cancelled.size == 2) finished.complete(Unit)
            }
        }
        val tasks = runtime()
        val id = tasks.submit("thread", "worker", "test")
        val run = tasks.tasks.value.single().runId
        withTimeout(5_000) { started.await() }
        assertTrue(tasks.cancel(id, run))
        withTimeout(5_000) { finished.await() }
        assertEquals(AgentTaskStatus.CANCELLED, tasks.waitForTask().status)
        assertEquals(0, steps.completedCalls(tasks.tasks.value.single(), run))
        assertEquals(1, requests.size)
    }

    @Test fun failedReadIsVisibleButTheBatchIsNotAResumePoint() = runBlocking<Unit> {
        perform = { if (it == "read-0") error("failed read") }
        val tasks = runtime()
        tasks.submit("thread", "worker", "test")
        val result = tasks.waitForTask()
        assertEquals(AgentTaskStatus.COMPLETED, result.status)
        assertEquals(listOf("Error: failed read", "read-1"), outputs(1))
        assertEquals(0, steps.completedCalls(result, result.runId))
    }

    @Test fun lostAuthorizationAfterApprovalStopsBeforeTheWrite() = runBlocking<Unit> {
        response = { if (it == 1) batch("write") else done }
        val tasks = runtime()
        val id = tasks.submit("thread", "worker", "test")
        val waiting = withTimeout(5_000) {
            // Wait until the consumer has also admitted the prompt. The producer can be ahead.
            tasks.tasks.first { list ->
                val task = list.single()
                task.status == AgentTaskStatus.WAITING_APPROVAL &&
                    task.messages.last().parts.filterIsInstance<ToolPart>().any { it.state == ToolState.APPROVAL_REQUESTED }
            }.single()
        }
        authorized = false
        assertTrue(tasks.decide(id, waiting.runId, "c0", ToolDecision(true)))
        assertEquals("POLICY", tasks.waitForTask().attempts.single().failure)
        assertTrue(calls.isEmpty())
        assertEquals(1, requests.size)
    }

    @Test fun duplicateCallIdsCannotShareOutputOrExecuteTwice() = runBlocking<Unit> {
        response = { if (it == 1) batch("read", "read").replace("c1", "c0") else done }
        val tasks = runtime()
        tasks.submit("thread", "worker", "test")
        assertEquals(AgentTaskStatus.FAILED, tasks.waitForTask().status)
        assertTrue(calls.isEmpty())
        assertEquals(1, requests.size)
    }

    @Test fun foreignOwnerOrChangedSnapshotCannotReplayTheContinuation() = runBlocking<Unit> {
        response = { if (it == 1) batch("read") else null }
        val tasks = runtime()
        val id = tasks.submit("thread", "worker", "test")
        val failed = tasks.waitForTask()
        val other = FileToolSteps(dir.root.resolve("steps"), "other")
        assertTrue(runCatching { other.completedCalls(failed, failed.runId) }.isFailure)
        val saved = dir.root.resolve("steps").listFiles()!!.single { it.name.endsWith(".json") }
        val prior = saved.readText()
        assertTrue("read-0" in prior)
        saved.writeText(prior.replace("read-0", "changed"))
        val again = runtime()
        again.restore()
        assertTrue(again.restart(id, failed.runId))
        assertEquals("POLICY", again.waitForTask().attempts.last().failure)
        assertEquals(2, requests.size)
    }

    @Test fun processLossAfterRequestDispatchRetainsTheSavedReadAndWaitsForManualRestart() = runBlocking<Unit> {
        val received = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        response = {
            when (it) {
                1 -> batch("read")
                2 -> {
                    received.complete(Unit)
                    release.await(6, TimeUnit.SECONDS)
                    null
                }
                else -> done
            }
        }
        val tasks = runtime(maxCalls = 1)
        val id = tasks.submit("thread", "worker", "test")
        val run = tasks.tasks.value.single().runId
        try {
            withTimeout(5_000) { received.await() }
            // Snapshot both stores while the provider has the continuation in flight.
            val image = store.load().single()
            assertEquals(AgentTaskStatus.RUNNING, image.status)
            assertEquals(1, steps.completedCalls(image, run))
            assertEquals("read-0", image.messages.last().parts.filterIsInstance<ToolPart>().single().output)
            assertTrue(tasks.cancel(id, run))
            release.countDown()
            store.save(listOf(image))
            val next = runtime(maxCalls = 1)
            next.restore()
            assertEquals(AgentTaskStatus.INTERRUPTED, next.tasks.value.single().status)
            assertEquals(2, requests.size)
            assertTrue(next.restart(id, run))
            val result = next.waitForTask()
            assertEquals(AgentTaskStatus.COMPLETED, result.status)
            assertEquals(requests[1], requests[2])
            assertEquals(listOf("read-0"), calls)
            steps.clear(result)
            assertEquals(0, steps.completedCalls(result, run))
            assertEquals(0, steps.completedCalls(result, result.runId))
        } finally {
            release.countDown()
        }
    }

    @Test fun failedPersistencePreventsAnotherBillableRequest() = runBlocking<Unit> {
        val directory = dir.root.resolve("not-a-directory").apply { writeText("blocked") }
        val tasks = runtime(FileToolSteps(directory, "account"))
        tasks.submit("thread", "worker", "test")
        assertEquals("POLICY", tasks.waitForTask().attempts.single().failure)
        assertEquals(1, requests.size)
    }

    @Test fun resumptionKeepsTheUncertainHoldAndStillNeedsANewModelReservation() = runBlocking<Unit> {
        val spend = FileTaskSpend(dir.root.resolve("ledger"), "account")
        response = { if (it == 1) batch("read", "read").replace(
            """"done":true""", """"done":true,"prompt_eval_count":3,"eval_count":2""",
        ) else null }
        val tasks = runtime(spend = spend)
        val id = tasks.submit("thread", "worker", "test")
        val failed = tasks.waitForTask()
        assertEquals(2, steps.completedCalls(failed, failed.runId))
        assertEquals(BigDecimal("0.5"), spend.entries(id).last().reservedUsd)
        assertTrue(tasks.restart(id, failed.runId))
        val end = tasks.waitForTask()
        assertEquals("POLICY", end.attempts.last().failure)
        assertEquals(2, spend.entries(id).size)
        assertEquals(2, requests.size)
        assertEquals(2, calls.size)
    }

    private fun nextRead() = batch("read").replace("c0", "c1").replace("\"i\":0", "\"i\":1")

    @Test fun modelCanStartAnIndependentReadWhileFirstIsPendingAndResumeWithBothRealResults() = runBlocking<Unit> {
        val next = CompletableDeferred<Unit>()
        perform = { key ->
            if (key == "read-0") withTimeout(3000) { next.await() } else next.complete(Unit)
        }
        response = { when (it) {
            1 -> batch("read")
            2 -> nextRead()
            3 -> null
            else -> done
        } }
        val tasks = runtime(background = true)
        val id = tasks.submit("thread", "worker", "check")
        val first = tasks.waitForTask()
        assertEquals(AgentTaskStatus.FAILED, first.status)
        assertEquals(listOf("read-0", "read-1"), calls)
        assertTrue(outputs(1).single().contains("pending"))
        assertEquals(calls, outputs(2))
        assertEquals(2, steps.completedCalls(first, first.runId))
        val parts = first.runSnapshot(first.runId)!!.messages.single().parts.filterIsInstance<ToolPart>()
        assertEquals(calls, parts.map { it.output })
        assertFalse(first.messages.toString().contains("pending"))
        val resumed = runtime(background = true)
        resumed.restore()
        assertTrue(resumed.restart(id, first.runId))
        assertEquals(AgentTaskStatus.COMPLETED, resumed.waitForTask().status)
        assertEquals(requests[2], requests[3])
        assertEquals(2, calls.size)
    }

    @Test fun noEarlyAnswerWriteOrDuplicateMayEnterTheHistory() = runBlocking<Unit> {
        for (early in listOf(done.replace("\"content\":\"done\"", "\"content\":\"premature\""), batch("write").replace("c0", "c1"),
            batch("read").replace("c0", "c1"), batch("read", "read"))) {
            requests.clear()
            calls.clear()
            val release = CompletableDeferred<Unit>()
            perform = { withTimeout(3_000) { release.await() } }
            response = {
                when (it) {
                    1 -> batch("read")
                    2 -> { release.complete(Unit); early }
                    else -> done
                }
            }
            val tasks = runtime(background = true)
            val id = tasks.submit("thread", "worker", "check")
            val run = tasks.tasks.value.single { it.id == id }.runId
            val result = withTimeout(5_000) { requireNotNull(tasks.await(id, run)) }
            assertEquals(AgentTaskStatus.COMPLETED, result.status)
            assertEquals("done", result.messages.last().text)
            assertEquals(listOf("read-0"), calls)
            assertEquals(listOf("read-0"), outputs(2))
            assertFalse(result.messages.toString().contains("premature"))
            assertEquals(1, steps.completedCalls(result, run))
            assertEquals(3, requests.size)
        }
    }

    @Test fun noExtraRequestForAnExhaustedToolAllowance() = runBlocking<Unit> {
        response = { if (it == 1) batch("read") else done }
        val tasks = runtime(background = true, maxCalls = 1)
        perform = { delay(120) }
        tasks.submit("thread", "worker", "test")
        assertEquals(AgentTaskStatus.COMPLETED, tasks.waitForTask().status)
        assertEquals(2, requests.size)
        assertEquals(listOf("read-0"), outputs(1))
    }

    private fun String.metered() = replace("\"done\":true", "\"done\":true,\"prompt_eval_count\":2,\"eval_count\":1")

    @Test fun theLastAffordableReservationIsKeptForTheFinalAnswer() = runBlocking<Unit> {
        val spend = FileTaskSpend(dir.root.resolve("ledger"), "account")
        response = { if (it == 1) batch("read").metered() else done.metered() }
        perform = { delay(140) }
        val tasks = runtime(spend = spend, background = true)
        val id = tasks.submit("thread", "worker", "test")
        assertEquals(AgentTaskStatus.COMPLETED, tasks.waitForTask().status)
        assertEquals(listOf("read-0"), outputs(1))
        assertEquals(2, spend.entries(id).size)
        assertEquals(2, requests.size)
    }

    @Test fun everyOverlappingModelRequestIsChargedIncludingAnEarlyAnswer() = runBlocking<Unit> {
        val spend = FileTaskSpend(dir.root.resolve("ledger"), "account")
        val release = CompletableDeferred<Unit>()
        response = { when (it) {
            1 -> batch("read").metered()
            2 -> { release.complete(Unit); done.metered() }
            else -> done.metered()
        } }
        perform = { withTimeout(3000) { release.await() } }
        val tasks = runtime(spend = spend, background = true, reservation = "0.2")
        val id = tasks.submit("thread", "worker", "test")
        val result = tasks.waitForTask()
        assertEquals(AgentTaskStatus.COMPLETED, result.status)
        assertEquals(9L, result.attempts.single().tokens)
        assertEquals(3, requests.size)
        assertEquals(3, spend.entries(id).size)
    }

    @Test fun cancelDuringTheNextModelRequestStopsTheReadAndTheSocket() = runBlocking<Unit> {
        val reading = CompletableDeferred<Unit>()
        val stopped = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        response = {
            if (it == 1) batch("read") else {
                reading.complete(Unit)
                release.await(5, TimeUnit.SECONDS)
                done
            }
        }
        perform = { try { awaitCancellation() } finally { stopped.complete(Unit) } }
        try {
            val tasks = runtime(background = true)
            val id = tasks.submit("thread", "worker", "test")
            val run = tasks.tasks.value.single().runId
            withTimeout(3000) { reading.await() }
            assertTrue(tasks.cancel(id, run))
            withTimeout(2000) { stopped.await() }
            assertEquals(AgentTaskStatus.CANCELLED, tasks.waitForTask().status)
            assertEquals(0, steps.completedCalls(tasks.tasks.value.single(), run))
            assertEquals(2, requests.size)
        } finally {
            release.countDown()
        }
    }

    @Test fun parallelRevocationRetainsAdmittedFileButDropsLateContentAndCheckpoint() = runBlocking<Unit> {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        perform = { key ->
            val context = requireNotNull(ToolCallContext.current())
            if (key == "read-0") {
                started.await()
                context.content("image/png", "data:image/png;base64,EARLY")
            } else {
                started.complete(Unit)
                release.await()
                context.content("image/png", "data:image/png;base64,LATE")
                error("private-failure")
            }
        }
        val tasks = runtime()
        tasks.submit("thread", "worker", "test")
        withTimeout(5000) {
            tasks.tasks.first { "EARLY" in it.single().messages.toString() }
        }
        authorized = false
        release.complete(Unit)
        val task = tasks.waitForTask()
        assertEquals("POLICY", task.attempts.single().failure)
        assertTrue("EARLY" in task.messages.toString())
        assertFalse("LATE" in task.messages.toString())
        assertFalse("private-failure" in task.toString())
        assertEquals(0, steps.completedCalls(task, task.runId))
        assertEquals(1, requests.size)
    }

    @Test fun revokedFailureBodyCannotBecomeAToolErrorOrFollowUp() = runBlocking<Unit> {
        response = { if (it == 1) batch("read") else done }
        perform = {
            authorized = false
            error("private-failure")
        }
        val tasks = runtime()
        tasks.submit("thread", "worker", "test")
        val task = tasks.waitForTask()
        assertEquals("POLICY", task.attempts.single().failure)
        assertFalse("private-failure" in task.toString())
        assertEquals(0, steps.completedCalls(task, task.runId))
        assertEquals(1, requests.size)
    }
}
