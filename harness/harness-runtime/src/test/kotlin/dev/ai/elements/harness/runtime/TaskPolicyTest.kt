package dev.ai.elements.harness.runtime

import dev.ai.elements.core.agent.AgentTool
import dev.ai.elements.core.agent.Capability
import dev.ai.elements.core.agent.StaticCapability
import dev.ai.elements.core.agent.collectTools
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatEvent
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
}
