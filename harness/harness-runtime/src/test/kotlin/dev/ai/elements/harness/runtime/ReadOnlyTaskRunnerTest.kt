package dev.ai.elements.harness.runtime

import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.TextPart
import dev.ai.elements.core.model.ToolCategory
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.model.ToolState
import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ReadOnlyTaskRunnerTest {
    private val policy = TaskPolicy(allowLocalRestart = true, allowedTools = setOf("read"), readOnlyTools = setOf("read"))
    private class Store(var rows: List<AgentTask> = emptyList()) : TaskStore {
        override suspend fun load() = rows
        override suspend fun save(tasks: List<AgentTask>) { rows = tasks }
    }

    private fun interrupted(status: AgentTaskStatus = AgentTaskStatus.RUNNING) = AgentTask(
        id = "trip", conversationId = "chat", runId = "one", agent = "research", goal = "check",
        createdAt = 1, status = status, restartable = true,
        messages = listOf(Message("prompt", Role.USER, listOf(TextPart("t", "check")))),
        attempts = listOf(TaskAttempt("one", status, 1, startedAt = 2)),
    )

    @Test fun offlineWaitAndConcurrentWakeupsOnlyDispatchOnce() = runTest {
        var online = false
        var calls = 0
        val runner = ReadOnlyTaskRunner(this, Store(listOf(interrupted())), { policy }, {
            if (online) ReadRecoverySignal.AVAILABLE else ReadRecoverySignal.OFFLINE
        }) { _, _ -> ChatBackend { flow { calls++; emit(ChatEvent.TextDelta("t", "done")) } } }
        assertEquals(ReadRecoveryResult.WAIT_FOR_NETWORK, runner.recover("trip", "one"))
        assertEquals(0, calls)
        online = true
        val first = async { runner.recover("trip", "one") }
        val second = async { runner.recover("trip", "one") }
        assertEquals(setOf(ReadRecoveryResult.COMPLETED, ReadRecoveryResult.STALE), setOf(first.await(), second.await()))
        assertEquals(1, calls)
        assertEquals(2, runner.runtime.tasks.value.single().attempts.size)
    }

    @Test fun transientFailuresBackOffAndLimitSurvivesReopen() = runTest {
        val store = Store()
        val times = mutableListOf<Long>()
        fun owner() = ReadOnlyTaskRunner(this, store, { policy }, { ReadRecoverySignal.TRANSIENT_FAILURE }) { _, _ ->
            ChatBackend { flow { times += testScheduler.currentTime; throw IOException("simulated outage") } }
        }
        val runner = owner()
        val id = runner.runtime.submit("chat", "research", "check")
        val original = runner.runtime.tasks.value.single().runId
        assertEquals(ReadRecoveryResult.RETRY_LIMIT, runner.recover(id, original))
        assertEquals(listOf(0L, 1000L, 3000L), times)
        assertEquals(ReadRecoveryResult.RETRY_LIMIT, owner().recover(id, store.rows.single().runId))
        assertEquals(3, times.size)
    }

    @Test fun noReplayAfterUncertainWriteApprovalInputOrQueuedCorrection() = runTest {
        val row = interrupted()
        val write = ToolPart("w", "read", ToolState.OUTPUT_ERROR, category = ToolCategory.EDIT)
        val pending = listOf(
            interrupted(AgentTaskStatus.WAITING_APPROVAL), interrupted(AgentTaskStatus.WAITING_INPUT),
            row.copy(followUps = listOf("change the date")),
            row.copy(messages = row.messages + Message("m", Role.ASSISTANT, listOf(write))),
            row.copy(restartable = false),
        )
        for (task in pending) {
            val runner = ReadOnlyTaskRunner(this, Store(listOf(task)), { policy }, { ReadRecoverySignal.AVAILABLE }) { _, _ ->
                error("unexpected dispatch")
            }
            assertEquals(ReadRecoveryResult.NEEDS_REVIEW, runner.recover("trip", "one"))
            assertEquals(1, runner.runtime.tasks.value.single().attempts.size)
        }
    }

    @Test fun recheckAuthorityAfterDelayAndRejectUnrestrictedTools() = runTest {
        for (changed in listOf(policy.copy(allowLocalRestart = false), policy.copy(allowedTools = null),
            policy.copy(allowedTools = setOf("write")), policy.copy(maxTaskTokens = 0))) {
            var limits = policy
            val runner = ReadOnlyTaskRunner(this, Store(listOf(interrupted())), { limits }, { ReadRecoverySignal.AVAILABLE }) { _, _ ->
                error("unexpected dispatch")
            }
            val result = async { runner.recover("trip", "one") }
            runCurrent()
            assertFalse(result.isCompleted)
            limits = changed
            assertEquals(ReadRecoveryResult.POLICY_BLOCKED, result.await())
            assertEquals(1, runner.runtime.tasks.value.single().attempts.size)
        }
    }

    @Test fun cancellingOwnerWhileBackingOffCancelsTheObserver() = runTest {
        val owner = kotlinx.coroutines.SupervisorJob()
        val scope = kotlinx.coroutines.CoroutineScope(coroutineContext + owner)
        val runner = ReadOnlyTaskRunner(scope, Store(listOf(interrupted())), { policy }, { ReadRecoverySignal.AVAILABLE }) { _, _ ->
            error("unexpected dispatch")
        }
        val observer = async { runner.recover("trip", "one") }
        runCurrent()
        owner.cancel()
        runCurrent()
        assertTrue(observer.isCancelled)
        assertEquals(1, runner.runtime.tasks.value.single().attempts.size)
    }

    @Test fun cancellationAndDeniedSignalsNeverStartAnotherCall() = runTest {
        val store = Store(listOf(interrupted()))
        val runner = ReadOnlyTaskRunner(this, store, { policy }, { ReadRecoverySignal.STOP }) { _, _ ->
            error("unexpected dispatch")
        }
        assertEquals(ReadRecoveryResult.POLICY_BLOCKED, runner.recover("trip", "one"))
        val cancelled = interrupted(AgentTaskStatus.CANCELLED)
        val second = ReadOnlyTaskRunner(this, Store(listOf(cancelled)), { policy }, { ReadRecoverySignal.AVAILABLE }) { _, _ ->
            error("unexpected dispatch")
        }
        assertEquals(ReadRecoveryResult.NEEDS_REVIEW, second.recover("trip", "one"))
    }

    @Test fun connectivityAloneNeverRetriesBackendErrors() = runTest {
        val runner = ReadOnlyTaskRunner(this, Store(), { policy }, { ReadRecoverySignal.AVAILABLE }) { _, _ ->
            ChatBackend { flow { throw IOException("unknown provider error") } }
        }
        val id = runner.runtime.submit("chat", "research", "check")
        val run = runner.runtime.tasks.value.single().runId
        assertEquals(ReadRecoveryResult.NEEDS_REVIEW, runner.recover(id, run))
        assertEquals(1, runner.runtime.tasks.value.single().attempts.size)
    }
}
