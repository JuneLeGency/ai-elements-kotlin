package dev.ai.elements.harness.runtime

import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatEvent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QueueStatusTest {
    private class MemoryTaskStore : TaskStore {
        private var saved: List<AgentTask> = emptyList()
        override suspend fun load(): List<AgentTask> = saved
        override suspend fun save(tasks: List<AgentTask>) { saved = tasks }
    }

    @Test fun queueStatusReportsConversationCapResourceBlockersAndGlobalCapacity() = runBlocking<Unit> {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val release = CompletableDeferred<Unit>()
        val started = CompletableDeferred<Unit>()
        try {
            val runtime = TaskRuntime(
                scope = scope,
                store = MemoryTaskStore(),
                maxConcurrent = 2,
                policy = { task ->
                    when (task.agent) {
                        "browser" -> TaskPolicy(resources = setOf("browser:demo"))
                        "both" -> TaskPolicy(resources = setOf("browser:demo", "files:demo"))
                        "files" -> TaskPolicy(resources = setOf("files:demo"))
                        else -> TaskPolicy()
                    }
                },
                backend = { task, _ ->
                    ChatBackend {
                        flow {
                            if (task.agent == "browser") started.complete(Unit)
                            release.await()
                            emit(ChatEvent.TextDelta("t", "done"))
                            emit(ChatEvent.Finish)
                        }
                    }
                },
            )
            runtime.setConversationLimit("conv-a", maxActive = 1)
            val holder = runtime.submit("conv-a", "browser", "Hold browser")
            started.await()

            val convBlocked = runtime.submit("conv-a", "plain", "Same chat wait")
            val resourceBlocked = runtime.submit("conv-b", "both", "Needs browser and files")
            val indirectResourceBlocked = runtime.submit("conv-c", "files", "Waits on reserved files")

            val queue = runtime.queueStatus()
            assertEquals(3, queue.size)

            assertEquals(convBlocked, queue[0].taskId)
            assertEquals(1, queue[0].position)
            assertEquals(QueueBlockReason.CONVERSATION_LIMIT, queue[0].reason)
            assertTrue(queue[0].waitingForResources.isEmpty())

            assertEquals(resourceBlocked, queue[1].taskId)
            assertEquals(2, queue[1].position)
            assertEquals(QueueBlockReason.RESOURCE_BUSY, queue[1].reason)
            assertEquals(listOf(holder), queue[1].blockedByTaskIds)
            assertEquals(listOf("browser:demo"), queue[1].waitingForResources)

            assertEquals(indirectResourceBlocked, queue[2].taskId)
            assertEquals(3, queue[2].position)
            assertEquals(QueueBlockReason.RESOURCE_BUSY, queue[2].reason)
            assertEquals(listOf(resourceBlocked), queue[2].blockedByTaskIds)
            assertEquals(listOf("files:demo"), queue[2].waitingForResources)

            release.complete(Unit)
            for (id in listOf(holder, convBlocked, resourceBlocked, indirectResourceBlocked)) {
                val runId = runtime.tasks.value.single { it.id == id }.runId
                runtime.await(id, runId)
            }
            assertTrue(runtime.queueStatus().isEmpty())
        } finally {
            release.complete(Unit)
            scope.cancel()
        }
    }

    @Test fun conversationPriorityOrdersQueuedTasksAndMatchesQueueStatus() = runBlocking<Unit> {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val releaseBlocker = CompletableDeferred<Unit>()
        val startedBlocker = CompletableDeferred<Unit>()
        val startedOrder = mutableListOf<String>()
        try {
            val runtime = TaskRuntime(
                scope = scope,
                store = MemoryTaskStore(),
                maxConcurrent = 1,
                backend = { task, _ ->
                    ChatBackend {
                        flow {
                            synchronized(startedOrder) { startedOrder += task.agent }
                            if (task.agent == "blocker") {
                                startedBlocker.complete(Unit)
                                releaseBlocker.await()
                            }
                            emit(ChatEvent.TextDelta("t", "ok"))
                            emit(ChatEvent.Finish)
                        }
                    }
                },
            )
            runtime.setConversationPriority("vip", 10)
            val blocker = runtime.submit("normal", "blocker", "First running")
            startedBlocker.await()
            val normal = runtime.submit("normal", "low-job", "Low")
            val vip1 = runtime.submit("vip", "vip-1", "High 1")
            val vip2 = runtime.submit("vip", "vip-2", "High 2")

            val positions = runtime.queueStatus().map { it.taskId to it.position }
            assertEquals(listOf(vip1 to 1, vip2 to 2, normal to 3), positions)

            releaseBlocker.complete(Unit)
            for (id in listOf(blocker, vip1, vip2, normal)) {
                val runId = runtime.tasks.value.single { it.id == id }.runId
                runtime.await(id, runId)
            }
            assertEquals(listOf("blocker", "vip-1", "vip-2", "low-job"), startedOrder)
        } finally {
            releaseBlocker.complete(Unit)
            scope.cancel()
        }
    }

    @Test fun detectResourceWaitCycleFindsDeadlockAndIgnoresAcyclicGraphs() {
        val acyclic = detectResourceWaitCycle(
            heldResources = mapOf("a" to setOf("r1"), "b" to setOf("r2")),
            waitingResources = mapOf("b" to setOf("r1"), "c" to setOf("r2")),
        )
        assertTrue(acyclic.isEmpty())

        val cycle = detectResourceWaitCycle(
            heldResources = mapOf("a" to setOf("r1"), "b" to setOf("r2")),
            waitingResources = mapOf("a" to setOf("r2"), "b" to setOf("r1")),
        )
        assertEquals(listOf("a", "b", "a"), cycle)
    }
}
