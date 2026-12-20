package dev.ai.elements.harness.runtime

import dev.ai.elements.core.agent.AgentTool
import dev.ai.elements.core.agent.Capability
import dev.ai.elements.core.agent.StaticCapability
import dev.ai.elements.core.agent.collectTools
import dev.ai.elements.core.agent.runTool
import dev.ai.elements.core.chat.ToolDecision
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.model.ToolState
import dev.ai.elements.harness.withToolLoopDetection
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TaskPolicyTest {
    private class Store : TaskStore {
        private var saved: List<AgentTask> = emptyList()
        override suspend fun load() = saved
        override suspend fun save(tasks: List<AgentTask>) { saved = tasks }
    }

    @Test fun fullQueueRejectsNewAssignmentsButKeepsRetriesAndOtherChats() = runTest {
        val gate = CompletableDeferred<Unit>()
        val runtime = TaskRuntime(this, Store(), maxConcurrent = 2) { task, _ ->
            ChatBackend { flow {
                if (task.goal == "hold") gate.await()
                emit(ChatEvent.TextDelta("t", "done"))
            } }
        }
        runtime.setConversationLimit("one", maxActive = 1, maxQueued = 1)
        runtime.submit("one", "worker", "hold")
        val accepted = runtime.submitOnce("one", "worker", "next", "window")
        assertEquals(accepted, runtime.submitOnce("one", "worker", "next", "window"))
        assertTrue(runCatching { runtime.submit("one", "worker", "new") }.exceptionOrNull() is IllegalStateException)
        runtime.submit("two", "worker", "free")
        runCurrent()
        assertEquals(3, runtime.tasks.value.size)
        assertEquals(AgentTaskStatus.COMPLETED, runtime.tasks.value.single { it.conversationId == "two" }.status)
        gate.complete(Unit)
        runCurrent()
        assertTrue(runtime.tasks.value.all { it.status == AgentTaskStatus.COMPLETED })
    }

    @Test fun cappedChatWaitsWithoutReservingAnotherChatsResources() = runTest {
        val runtime = TaskRuntime(this, Store(), maxConcurrent = 3, policy = {
            TaskPolicy(resources = setOf(it.agent))
        }) { task, approver ->
            ChatBackend { flow {
                if (task.goal == "approval") approver.approve("decision")
                emit(ChatEvent.TextDelta("t", "done"))
            } }
        }
        runtime.setConversationLimit("one", 1)
        val waiting = runtime.submit("one", "private", "approval")
        val queued = runtime.submit("one", "shared", "queued")
        val independent = runtime.submit("two", "shared", "free")
        runCurrent()
        fun find(id: String) = runtime.tasks.value.single { it.id == id }
        assertEquals(AgentTaskStatus.WAITING_APPROVAL, find(waiting).status)
        assertEquals(AgentTaskStatus.QUEUED, find(queued).status)
        assertEquals(AgentTaskStatus.COMPLETED, find(independent).status)
        runtime.setConversationLimit("one", null)
        runCurrent()
        assertEquals(AgentTaskStatus.COMPLETED, find(queued).status)
        assertTrue(runtime.decide(waiting, find(waiting).runId, "decision", ToolDecision(false)))
        runCurrent()
        assertEquals(AgentTaskStatus.COMPLETED, find(waiting).status)
    }

    @Test fun limitInstalledBeforeRestoreAppliesToTheFirstAdmission() = runTest {
        val store = Store()
        store.save(listOf("a", "b", "c").map { id ->
            AgentTask(id, "chat", "run-$id", "agent", id, 1)
        })
        val started = mutableListOf<String>()
        val release = CompletableDeferred<Unit>()
        val runtime = TaskRuntime(this, store, maxConcurrent = 3) { task, _ ->
            ChatBackend { flow {
                started += task.id
                release.await()
                emit(ChatEvent.TextDelta("t", "ok"))
            } }
        }
        assertTrue(runCatching { runtime.setConversationLimit("chat", 0) }.isFailure)
        runtime.setConversationLimit("chat", 2)
        runtime.restore()
        runCurrent()
        assertEquals(listOf("a", "b"), started)
        runtime.setConversationLimit("chat", 1)
        assertEquals(2, runtime.tasks.value.count { it.status == AgentTaskStatus.RUNNING })
        release.complete(Unit)
        runCurrent()
        assertEquals(listOf("a", "b", "c"), started)
    }

    @Test
    fun loopStopsOneAttemptAndPersistsTheLastResultWithoutConsumingQueuedWork() = runTest {
        val store = Store()
        var executions = 0
        val tool = object : AgentTool {
            override val name = "read"
            override val description = "Read"
            override val parameters = JsonObject(emptyMap())
            override suspend fun execute(arguments: JsonObject): String {
                executions++
                return "same"
            }
        }
        val runtime = TaskRuntime(this, store, maxConcurrent = 1) { task, approver ->
            ChatBackend {
                flow {
                    val caps = selectedCapabilities(setOf("read"), mapOf("read" to { StaticCapability(tools = listOf(tool)) }))
                    repeat(if (task.goal == "loop") 8 else 1) {
                        runTool(collectTools(caps), approver, "id-$it", "read", "{}")
                    }
                }
            }.withToolLoopDetection()
        }
        val first = runtime.submit("owner", "assistant", "loop")
        val next = runtime.submit("owner", "assistant", "next")
        runCurrent()
        val task = store.load().single { it.id == first }
        assertEquals(AgentTaskStatus.FAILED, task.status)
        assertEquals("TOOL_LIMIT", task.attempts.single().failure)
        assertEquals(3, task.attempts.single().toolCalls)
        assertEquals("same", task.messages.last().parts.filterIsInstance<ToolPart>().last().output)
        assertEquals(AgentTaskStatus.COMPLETED, store.load().single { it.id == next }.status)
        assertEquals(4, executions)
    }

    @Test
    fun aRevisedToolNameCannotBorrowAnAllowedCallId() = runTest {
        val runtime = TaskRuntime(this, Store(), policy = { TaskPolicy(allowedTools = setOf("read")) }) { _, _ ->
            ChatBackend {
                flowOf(
                    ChatEvent.ToolInputAvailable("same", "read", "{}"),
                    ChatEvent.ToolInputAvailable("same", "write", "{}"),
                    ChatEvent.TextDelta("t", "unexpected"),
                )
            }
        }
        runtime.submit("owner", "assistant", "review")
        runCurrent()
        val task = runtime.tasks.value.single()
        assertEquals(AgentTaskStatus.FAILED, task.status)
        assertEquals("TOOL_NOT_ALLOWED", task.attempts.single().failure)
    }

    @Test
    fun conflictingWorkIsFairWithoutStallingIndependentLeases() = runTest {
        val order = mutableListOf<String>()
        val release = CompletableDeferred<Unit>()
        val runtime = TaskRuntime(this, Store(), maxConcurrent = 4, policy = {
            TaskPolicy(resources = it.agent.split("+").toSet())
        }) { task, _ ->
            ChatBackend {
                flow {
                    order += task.agent
                    if (task.agent == "a") release.await()
                    emit(ChatEvent.TextDelta("text", "done"))
                }
            }
        }
        for (agent in listOf("a", "a+b", "b", "c")) runtime.submit("owner", agent, "goal")
        runCurrent()
        assertEquals(listOf("a", "c"), order)
        release.complete(Unit)
        runCurrent()
        assertEquals(listOf("a", "c", "a+b", "b"), order)
    }

    @Test
    fun waitingTargetsTheOriginalTurnEvenAcrossFollowUpsAndWaitTimeouts() = runTest {
        val runtime = TaskRuntime(this, Store()) { _, _ ->
            ChatBackend { messages ->
                flow {
                    delay(300)
                    emit(ChatEvent.TextDelta("t", messages.last().text))
                }
            }
        }
        val id = runtime.submit("A", "agent", "first")
        val original = runtime.tasks.value.single().runId
        val observer = async { runtime.await(id, original) }
        assertNull(withTimeoutOrNull(100) { runtime.await(id, original) })
        assertTrue(runtime.followUp(id, original, "next"))
        assertEquals("first", observer.await()!!.messages.last().text)
        testScheduler.advanceUntilIdle()
        assertNull(runtime.await(id, original))
        val current = runtime.tasks.value.single()
        assertEquals("next", runtime.await(id, current.runId)!!.messages.last().text)
    }

    @Test
    fun hostShutdownReleasesExternalWaitersAndPreservesUnstartedWork() = runTest {
        val owner = SupervisorJob()
        val store = Store()
        val runtime = TaskRuntime(CoroutineScope(coroutineContext + owner), store, maxConcurrent = 1) { _, _ ->
            ChatBackend { flow { awaitCancellation() } }
        }
        runtime.submit("owner", "busy", "first")
        val id = runtime.submit("owner", "queued", "second")
        val runId = runtime.tasks.value.last().runId
        val waiting = async { runtime.await(id, runId) }
        runCurrent()
        owner.cancel()
        runCurrent()
        assertTrue(waiting.isCancelled)
        assertEquals(AgentTaskStatus.QUEUED, store.load().last().status)
    }

    @Test
    fun repeatedOccurrenceIdsAreScopedAndDurableEvenWhenCancelled() = runTest {
        val store = Store()
        val seen = mutableListOf<String>()
        val runtime = TaskRuntime(this, store) { task, _ ->
            ChatBackend {
                flow {
                    seen += task.conversationId
                    awaitCancellation()
                }
            }
        }
        val calls = List(5) { async { runtime.submitOnce("parent", "agent", "goal", "window") } }
        val id = calls.map { it.await() }.distinct().single()
        val peer = runtime.submitOnce("peer", "agent", "goal", "window")
        assertNotEquals(id, peer)
        runCurrent()
        assertEquals(listOf("parent", "peer"), seen)
        val parentRun = runtime.tasks.value.first().runId
        val observer = async { runtime.await(id, parentRun) }
        runCurrent()
        runtime.cancel(id, parentRun)
        runtime.cancel(peer, runtime.tasks.value.last().runId)
        assertEquals(AgentTaskStatus.CANCELLED, observer.await()!!.status)
        runCurrent()
        val reopened = TaskRuntime(this, store) { _, _ -> error("must not retry") }
        assertEquals(id, reopened.submitOnce("parent", "agent", "goal", "window"))
        assertEquals(AgentTaskStatus.CANCELLED, reopened.tasks.value.first().status)
    }

    @Test
    fun timeoutReleasesPendingQuestionAndBudgetFailureIsPayloadFree() = runTest {
        val metrics = mutableListOf<RunMetrics>()
        val runtime = TaskRuntime(
            this, Store(), maxConcurrent = 1,
            policy = { TaskPolicy(timeoutMillis = 25, maxTokens = 12, maxToolCalls = 1) },
            onRunFinished = {
                metrics += it
                if (it.failure == RunFailure.TIMEOUT) error("observer failed")
            },
        ) { task, approver ->
            ChatBackend {
                when (task.agent) {
                    "timeout" -> flow { approver.approve("private") }
                    "expensive" -> flowOf(ChatEvent.Usage(7, 6))
                    "tools" -> flowOf(ChatEvent.ToolInputAvailable("one", "read", "{}"), ChatEvent.ToolInputAvailable("two", "read", "{}"))
                    else -> flowOf(ChatEvent.Usage(9, 3), ChatEvent.TextDelta("t", "private output"))
                }
            }
        }
        for (agent in listOf("timeout", "expensive", "tools", "ok")) runtime.submit("owner", agent, "private goal")
        testScheduler.advanceUntilIdle()
        assertEquals(listOf(RunFailure.TIMEOUT, RunFailure.TOKEN_LIMIT, RunFailure.TOOL_LIMIT, null), metrics.map { it.failure })
        assertEquals(13L, metrics[1].tokens)
        assertEquals(AgentTaskStatus.COMPLETED, metrics.last().status)
        assertTrue(metrics.all { it.durationMillis >= 0 && it.queuedMillis >= 0 })
        assertFalse(metrics.toString().contains("private"))
        assertTrue(runtime.tasks.value.none { it.approvalId != null })
    }

    @Test
    fun lazyCapabilitiesEnforceToolsBeforeEffectsEvenWithBufferedOrAbsentEvents() = runTest {
        var effects = 0
        var created = 0
        val metrics = mutableListOf<RunMetrics>()
        fun tool(name: String) = object : AgentTool {
            override val name = name
            override val description = name
            override val parameters = JsonObject(emptyMap())
            override val requiresApproval = true
            override suspend fun execute(arguments: JsonObject): String {
                effects++
                return "ok"
            }
        }
        val factories: Map<String, suspend () -> Capability> = mapOf(
            "unused" to { error("must not load") },
            "tools" to {
                created++
                StaticCapability(tools = listOf(tool("allowed"), tool("unavailable")))
            },
        )
        val runtime = TaskRuntime(
            this, Store(), policy = { TaskPolicy(maxToolCalls = 1, allowedTools = setOf("allowed")) },
            onRunFinished = { metrics += it },
        ) { _, _ ->
            ChatBackend {
                flow {
                    val exposed = collectTools(selectedCapabilities(setOf("tools"), factories)).single()
                    assertEquals("allowed", exposed.name)
                    assertTrue(exposed.requiresApproval)
                    withContext(Dispatchers.Default) {
                        repeat(2) { exposed.execute(JsonObject(emptyMap())) }
                    }
                    emit(ChatEvent.TextDelta("text", "unexpected"))
                }
            }
        }
        val id = runtime.submit("owner", "agent", "private")
        val task = runtime.await(id, runtime.tasks.value.single().runId)
        assertEquals(AgentTaskStatus.FAILED, task!!.status)
        runCurrent()
        assertEquals(1, created)
        assertEquals(1, effects)
        assertEquals(RunFailure.TOOL_LIMIT, metrics.single().failure)
    }

    @Test
    fun revokingAGroupWhileWaitingStopsApprovedCallsBeforeEffects() = runTest {
        var grant = true
        var effects = 0
        var created = 0
        val tool = object : AgentTool {
            override val name = "lookup"
            override val description = "Look up a record"
            override val parameters = JsonObject(emptyMap())
            override val requiresApproval = true
            override suspend fun execute(arguments: JsonObject): String {
                effects++
                return "sent"
            }
        }
        val runtime = TaskRuntime(this, Store(), maxConcurrent = 1) { _, approver ->
            ChatBackend {
                flow {
                    val groups = selectedCapabilities(setOf("records"), mapOf("records" to {
                        created++
                        StaticCapability(tools = listOf(tool))
                    })) { it == "records" && grant }
                    runTool(collectTools(groups), approver, "request", "lookup", "{}")
                    emit(ChatEvent.TextDelta("t", "done"))
                }
            }
        }
        val id = runtime.submit("owner", "assistant", "first")
        runtime.submit("owner", "assistant", "queued")
        runCurrent()
        val first = runtime.tasks.value.first { it.id == id }
        assertEquals(AgentTaskStatus.WAITING_APPROVAL, first.status)
        grant = false
        assertTrue(runtime.decide(id, first.runId, requireNotNull(first.approvalId), ToolDecision(true)))
        runCurrent()
        assertEquals(1, created)
        assertEquals(0, effects)
        for (task in runtime.tasks.value) {
            assertEquals(AgentTaskStatus.FAILED, task.status)
            assertEquals("TOOL_NOT_ALLOWED", task.attempts.single().failure)
        }
    }

    @Test fun reserveBeforeDispatchSettleActualCallsAndKeepUncertainCosts() = runTest {
        val storage = Store()
        val grants = mutableListOf<Int>()
        val runtime = TaskRuntime(this, storage, policy = {
            TaskPolicy(allowedTools = setOf("provider_lookup"), maxTaskToolCalls = 3, allowLocalRestart = true)
        }) { _, _ ->
            ChatBackend {
                flow {
                    val allowed = reserveProviderToolCalls("provider_lookup", 5)
                    grants += allowed
                    val saved = storage.load().single()
                    assertFalse(saved.restartable)
                    assertEquals(allowed, saved.attempts.last().toolCalls)
                    if (grants.size == 2) error("uncertain provider outcome")
                    emit(ChatEvent.ToolInputAvailable("s", "provider_lookup", "{}"))
                    emit(ChatEvent.ToolOutput("s", "complete"))
                    settleProviderToolCalls("provider_lookup", 1)
                    emit(ChatEvent.TextDelta("answer", "done"))
                    emit(ChatEvent.Finish)
                }
            }
        }
        val id = runtime.submit("chat", "worker", "first")
        runCurrent()
        val first = runtime.tasks.value.single()
        assertEquals(AgentTaskStatus.COMPLETED, first.status)
        assertEquals(1, first.attempts.single().toolCalls)
        assertTrue(runtime.followUp(id, first.runId, "next"))
        runCurrent()
        val last = runtime.tasks.value.single()
        assertEquals(listOf(3, 2), grants)
        assertEquals(2, last.attempts.last().toolCalls)
        assertEquals(AgentTaskStatus.FAILED, last.status)
        assertFalse(runtime.restart(id, last.runId))
    }

    @Test fun isolatedOrForbiddenReservationCannotReachTheProvider() = runTest {
        assertTrue(runCatching { reserveProviderToolCalls("lookup", 1) }.isFailure)
        var effects = 0
        val runtime = TaskRuntime(this, Store(), policy = {
            when (it.agent) {
                "empty" -> TaskPolicy(maxToolCalls = 0)
                "replay" -> TaskPolicy(readOnlyTools = setOf("lookup"))
                else -> TaskPolicy(allowedTools = emptySet())
            }
        }) { _, _ -> ChatBackend { flow {
            reserveProviderToolCalls("lookup", 1)
            effects++
            emit(ChatEvent.TextDelta("a", "unexpected"))
        } } }
        for (agent in listOf("empty", "replay", "denied")) runtime.submit("chat", agent, "test")
        testScheduler.advanceUntilIdle()
        assertEquals(0, effects)
        assertTrue(runtime.tasks.value.all { it.status == AgentTaskStatus.FAILED })
    }

    @Test fun settledSlotsCanBeUsedByLocalToolsBeforeTheNextModelStep() = runTest {
        var localCalls = 0
        val tool = object : AgentTool {
            override val name = "calculate"
            override val description = "local"
            override val parameters = JsonObject(emptyMap())
            override suspend fun execute(arguments: JsonObject) = (++localCalls).toString()
        }
        val runtime = TaskRuntime(this, Store(), policy = { TaskPolicy(maxToolCalls = 2) }) { _, _ ->
            ChatBackend { flow {
                assertEquals(2, reserveProviderToolCalls("hosted", 3))
                assertTrue(runCatching { settleProviderToolCalls("other", 0) }.isFailure)
                assertTrue(runCatching { settleProviderToolCalls("hosted", 3) }.isFailure)
                settleProviderToolCalls("hosted", 1)
                emit(ChatEvent.ToolInputAvailable("n", "hosted", "{}"))
                val groups = selectedCapabilities(setOf("local"), mapOf("local" to { StaticCapability(tools = listOf(tool)) }))
                collectTools(groups).single().execute(JsonObject(emptyMap()))
                assertEquals(0, reserveProviderToolCalls("hosted", 1))
                emit(ChatEvent.TextDelta("text", "done"))
            } }
        }
        runtime.submit("chat", "assistant", "mixed")
        runCurrent()
        assertEquals(1, localCalls)
        assertEquals(2, runtime.tasks.value.single().attempts.single().toolCalls)
        assertEquals(AgentTaskStatus.COMPLETED, runtime.tasks.value.single().status)
    }

    @Test fun cacheMatchCannotBypassRevokedGrantOrFailingStore() = runTest {
        for (mode in listOf("grant", "revoke", "unavailable")) {
            var matched = false
            val tool = object : AgentTool {
                override val name = "read"
                override val description = name
                // Pause at the last source comparison, after admission but before returning the hit.
                override val source: String get() { matched = true; return "catalog" }
                override val parameters = JsonObject(emptyMap())
                override suspend fun execute(arguments: JsonObject): String = error("unexpected re-execution")
            }
            val hit = ToolPart("old", "read", ToolState.OUTPUT_AVAILABLE, "{}", "private", source = "catalog")
            val budget = RunBudget("task", "new", TaskPolicy(readOnlyTools = setOf("read")), listOf(hit)) {
                error("unexpected dispatch")
            }
            val result = runCatching {
                withContext(budget) {
                    val selected = selectedCapabilities(setOf("reads"), mapOf("reads" to {
                        StaticCapability(tools = listOf(tool))
                    })) {
                        if (matched && mode == "unavailable") error("private-store")
                        !matched || mode == "grant"
                    }
                    collectTools(selected).single().execute(JsonObject(emptyMap()))
                }
            }
            assertTrue(matched)
            if (mode == "grant") {
                assertEquals("private", result.getOrThrow())
            } else {
                val failure = result.exceptionOrNull() as RunLimit
                assertEquals(RunFailure.TOOL_NOT_ALLOWED, failure.reason)
                assertFalse(failure.toString().contains("private"))
            }
        }
    }
}
