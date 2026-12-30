package dev.ai.elements.harness.runtime

import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatBackendException
import dev.ai.elements.harness.ProviderCallFailure
import dev.ai.elements.harness.ProviderErrorKind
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

    @Test fun onlyTheExactQueuedRetryCanResumeOnceAfterReopen() = runTest {
        val store = Store(listOf(interrupted()))
        var calls = 0
        var gate = true
        var online = false
        fun owner() = ReadOnlyTaskRunner(this, store, gatedTaskPolicy({ policy }) {
            if (gate) "network" else null
        }, { if (online) ReadRecoverySignal.AVAILABLE else ReadRecoverySignal.OFFLINE }) { _, _ ->
            ChatBackend { flow { calls++; emit(ChatEvent.TextDelta("t", "ok")) } }
        }
        val first = owner()
        first.runtime.restore()
        assertTrue(first.runtime.restart("trip", "one"))
        runCurrent()
        val queued = store.rows.single()
        assertEquals("one", queued.queuedRetryParent()?.runId)
        assertEquals(0, calls)
        gate = false
        val second = owner()
        second.runtime.restore()
        runCurrent()
        assertEquals(0, calls)
        assertEquals(ReadRecoveryResult.STALE, second.recover("trip", "one"))
        assertEquals(ReadRecoveryResult.WAIT_FOR_NETWORK, second.recover("trip", queued.runId))
        assertEquals(0, calls)
        online = true
        val outcomes = List(2) { async { second.recover("trip", queued.runId) } }.map { it.await() }
        assertTrue(ReadRecoveryResult.COMPLETED in outcomes)
        assertEquals(1, calls)
        assertEquals(queued.runId, store.rows.single().runId)
        assertEquals(2, store.rows.single().attempts.size)
        assertNull(store.rows.single().queuedRetryParent())
    }

    @Test fun queuedRetryRejectsChangedPromptWrongLineageAndExhaustedBudget() = runTest {
        val store = Store(listOf(interrupted()))
        val first = ReadOnlyTaskRunner(this, store, gatedTaskPolicy({ policy }) { "hold" },
            { ReadRecoverySignal.AVAILABLE }) { _, _ -> error("unexpected dispatch") }
        assertTrue(first.runtime.restart("trip", "one"))
        val queued = store.rows.single()
        val next = queued.attempts.last()
        assertNotNull(queued.queuedRetryParent())
        assertNull(queued.copy(attempts = queued.attempts.dropLast(1) + next.copy(startedAt = 3)).queuedRetryParent())
        assertNull(queued.copy(attempts = queued.attempts.dropLast(1) + next.copy(restartedFrom = "other")).queuedRetryParent())
        assertNull(queued.copy(followUps = listOf("change")).queuedRetryParent())
        val altered = queued.copy(messages = queued.messages.dropLast(1) +
            Message("bad", Role.USER, listOf(TextPart("t", "wrong"))))
        assertNull(altered.queuedRetryParent())
        suspend fun recover(task: AgentTask, limit: Int, signal: ReadRecoverySignal) =
            ReadOnlyTaskRunner(this, Store(listOf(task)), { policy }, { signal }, maxRetries = limit) { _, _ ->
                error("unexpected dispatch")
            }.recover(task.id, task.runId)
        assertEquals(ReadRecoveryResult.NEEDS_REVIEW, recover(altered, 1, ReadRecoverySignal.AVAILABLE))
        assertEquals(ReadRecoveryResult.POLICY_BLOCKED, recover(queued, 1, ReadRecoverySignal.STOP))
        assertEquals(ReadRecoveryResult.RETRY_LIMIT, recover(queued, 0, ReadRecoverySignal.AVAILABLE))
    }

    @Test fun laterDayWakeRechecksExpiredGrantBudgetAndToolReceipts() = runTest {
        val store = Store(listOf(interrupted()))
        val before = ReadOnlyTaskRunner(this, store, gatedTaskPolicy({ policy }) { "network" },
            { ReadRecoverySignal.AVAILABLE }) { _, _ -> error("blocked") }
        assertTrue(before.runtime.restart("trip", "one"))
        val queued = store.rows.single()
        var calls = 0
        suspend fun reopen(row: AgentTask, limits: TaskPolicy, hour: Int): ReadRecoveryResult {
            val owner = ReadOnlyTaskRunner(this, Store(listOf(row)), {
                check(hour < 24)
                limits
            }, { ReadRecoverySignal.AVAILABLE }) { _, _ ->
                calls++
                ChatBackend { flow { emit(ChatEvent.TextDelta("t", "wrong")) } }
            }
            return owner.recover(row.id, row.runId)
        }
        val write = ToolPart("unsafe", "read", ToolState.OUTPUT_ERROR, category = ToolCategory.EDIT)
        val dirty = queued.copy(historyStart = 2, messages = listOf(queued.messages.first(),
            Message("m", Role.ASSISTANT, listOf(write)), queued.messages.last()))
        assertEquals(ReadRecoveryResult.NEEDS_REVIEW, reopen(dirty, policy, 1))
        assertEquals(ReadRecoveryResult.NEEDS_REVIEW, reopen(queued, policy, 24))
        assertEquals(ReadRecoveryResult.NEEDS_REVIEW, reopen(queued, policy.copy(maxTaskTokens = 0), 1))
        val pending = queued.attempts.first().copy(decisions = listOf(TaskDecisionRecord("decision", "DENIED", 1)))
        assertNull(queued.copy(attempts = listOf(pending, queued.attempts.last())).queuedRetryParent())
        assertEquals(0, calls)
    }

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

    @Test fun unconfirmedStreamIsNotANetworkRetryAndRetainsItsPartialResult() = runTest {
        val store = Store()
        var requests = 0
        fun owner() = ReadOnlyTaskRunner(this, store, { policy }, { ReadRecoverySignal.TRANSIENT_FAILURE }) { _, _ ->
            ChatBackend { flow {
                requests++
                emit(ChatEvent.TextDelta("t", "partial"))
                throw ChatBackendException.incompleteStream()
            } }
        }
        val first = owner()
        val id = first.runtime.submit("chat", "worker", "read")
        runCurrent()
        val restored = owner()
        restored.runtime.restore()
        val row = restored.runtime.tasks.value.single()
        assertTrue(row.attempts.single().streamIncomplete)
        assertFalse(row.attempts.single().outputTruncated)
        assertEquals("partial", row.runSnapshot(row.runId)!!.messages.single().text)
        assertFalse(reviewBeforeDelivery(row, { true }).mayDeliver)
        assertEquals(ReadRecoveryResult.POLICY_BLOCKED, restored.recover(id, row.runId))
        assertEquals(1, requests)
    }

    @Test fun truncationCannotBeRetriedAsATransientNetworkFailureAfterReopen() = runTest {
        val store = Store()
        var requests = 0
        fun owner() = ReadOnlyTaskRunner(this, store, { policy }, { ReadRecoverySignal.TRANSIENT_FAILURE }) { _, _ ->
            ChatBackend { flow {
                requests++
                emit(ChatEvent.TextDelta("t", "partial"))
                throw ChatBackendException.outputTruncated()
            } }
        }
        val first = owner()
        val id = first.runtime.submit("chat", "worker", "read")
        runCurrent()
        val row = store.rows.single()
        assertTrue(row.attempts.single().outputTruncated)
        val restored = owner()
        restored.runtime.restore()
        assertEquals(ReadRecoveryResult.POLICY_BLOCKED, restored.recover(id, row.runId))
        assertEquals(1, requests)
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

    @Test fun permanentAndUnknownErrorsOverrideTransientHostSignal() = runTest {
        for ((error, kind) in listOf(
            ChatBackendException("private", statusCode = 401) to ProviderErrorKind.AUTHENTICATION,
            ChatBackendException("private", statusCode = 403) to ProviderErrorKind.PERMISSION_DENIED,
            ChatBackendException("private", statusCode = 402) to ProviderErrorKind.QUOTA_EXHAUSTED,
            ChatBackendException("private", statusCode = 422) to ProviderErrorKind.INVALID_REQUEST,
            ChatBackendException("private HTTP 429") to ProviderErrorKind.UNKNOWN,
            javax.net.ssl.SSLHandshakeException("private") to ProviderErrorKind.UNKNOWN,
        )) {
            val store = Store()
            var calls = 0
            val runner = ReadOnlyTaskRunner(this, store, { policy }, { ReadRecoverySignal.TRANSIENT_FAILURE }) { _, _ ->
                ChatBackend { flow { calls++; throw error } }
            }
            val id = runner.runtime.submit("trip", "research", "check")
            assertEquals(ReadRecoveryResult.POLICY_BLOCKED, runner.recover(id, store.rows.single().runId))
            assertEquals(1, calls)
            val saved = store.rows.single()
            assertEquals(kind, saved.attempts.single().readFailureKind)
            assertFalse("private" in saved.toString())
        }
    }

    @Test fun rateLimitPersistsAcrossReopenAndNeverOverridesHostDenial() = runTest {
        val store = Store()
        var requests = 0
        fun runner(signal: ReadRecoverySignal) = ReadOnlyTaskRunner(this, store, { policy }, { signal }) { _, _ ->
            ChatBackend { flow {
                if (++requests == 1) throw ChatBackendException("private", 429, 5_000L)
                emit(ChatEvent.TextDelta("t", "ready"))
            } }
        }
        val owner = runner(ReadRecoverySignal.STOP)
        val id = owner.runtime.submit("trip", "research", "check")
        val first = store.rows.single().runId
        assertEquals(ReadRecoveryResult.POLICY_BLOCKED, owner.recover(id, first))
        val row = store.rows.single()
        assertEquals(ProviderErrorKind.RATE_LIMITED, row.attempts.single().readFailureKind)
        assertEquals(5000L, row.attempts.single().readRetryAfterMillis)
        assertEquals(ReadRecoveryResult.NEEDS_REVIEW, runner(ReadRecoverySignal.AVAILABLE).recover(id, first))
        assertEquals(1, requests)
        assertEquals(ReadRecoveryResult.COMPLETED, runner(ReadRecoverySignal.TRANSIENT_FAILURE).recover(id, first))
        assertEquals(2, requests)
        assertTrue(testScheduler.currentTime in 4000L..5000L)
    }

    @Test fun longOrInvalidProviderWaitNeverGetsShortenedToAutomaticRetry() = runTest {
        for (wait in listOf(120_000L, Long.MAX_VALUE)) {
            val store = Store()
            val runner = ReadOnlyTaskRunner(this, store, { policy }, { ReadRecoverySignal.TRANSIENT_FAILURE }) { _, _ ->
                ChatBackend { flow { throw ProviderCallFailure(ProviderErrorKind.UPSTREAM, "private", 503, wait) } }
            }
            val id = runner.runtime.submit("trip", "research", "check")
            assertEquals(ReadRecoveryResult.NEEDS_REVIEW, runner.recover(id, store.rows.single().runId))
            assertEquals(wait, store.rows.single().attempts.single().readRetryAfterMillis)
            assertFalse("private" in store.rows.toString())
        }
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
