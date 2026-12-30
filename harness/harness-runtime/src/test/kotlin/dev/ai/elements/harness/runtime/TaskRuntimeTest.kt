package dev.ai.elements.harness.runtime

import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.chat.InputRequest
import dev.ai.elements.core.chat.InputResponse
import dev.ai.elements.core.chat.ToolDecision
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.DataPart
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.TextPart
import dev.ai.elements.core.model.ToolCategory
import dev.ai.elements.core.model.ToolPart
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TaskRuntimeTest {
    private class MemoryStore(var saved: List<AgentTask> = emptyList()) : TaskStore {
        var failLoad = false
        var reject: (List<AgentTask>) -> Boolean = { false }
        override suspend fun load(): List<AgentTask> {
            if (failLoad) throw IOException("offline")
            return saved
        }

        override suspend fun save(tasks: List<AgentTask>) {
            if (reject(tasks)) throw IOException("full")
            saved = tasks
        }
    }

    private fun TaskRuntime.task(id: String) = tasks.value.single { it.id == id }

    @Test fun pageBudgetFailureSurvivesReopenWithoutStartingInference() = runTest {
        val store = MemoryStore()
        var starts = 0
        lateinit var router: TaskRouter
        lateinit var plan: TaskDependencies
        fun create() = TaskRuntime(backgroundScope, store) { task, _ ->
            if (task.agent == "source") ChatBackend { flowOf(ChatEvent.TextDelta("a", "x".repeat(6001))) }
            else router.withRequiredResultPages(plan, ChatBackend { starts++; flowOf(ChatEvent.Finish) }, 1) { true }
        }
        val runtime = create()
        router = TaskRouter(runtime)
        val source = router.dispatch("room", "source", "source", 1000)
        plan = TaskDependencies.capture("room", listOf(source))
        val failed = router.dispatch("room", "compare", "compare", 1000)
        val restored = create()
        restored.restore()
        val row = restored.task(failed.id)
        assertEquals(AgentTaskStatus.FAILED, row.status)
        assertTrue(row.attempts.single().resultPageBudgetExceeded)
        assertNull(row.attempts.single().readFailureKind)
        assertEquals(0, starts)
    }

    @Test fun truncatedOutputSurvivesReopenWithoutRunningQueuedWork() = runTest {
        val store = MemoryStore()
        val gate = CompletableDeferred<Unit>()
        var count = 0
        fun create() = TaskRuntime(backgroundScope, store) { _, _ ->
            ChatBackend { flow {
                count++
                emit(ChatEvent.TextDelta("t", "partial"))
                gate.await()
                emit(ChatEvent.Usage(8, 2))
                throw dev.ai.elements.core.chat.ChatBackendException.outputTruncated()
            } }
        }
        val runtime = create()
        val id = runtime.submit("chat", "worker", "ask")
        val run = runtime.tasks.value.single().runId
        runCurrent()
        assertTrue(runtime.followUp(id, run, "next"))
        gate.complete(Unit)
        runtime.await(id, run)
        val restored = create()
        restored.restore()
        val row = restored.tasks.value.single()
        assertEquals(AgentTaskStatus.FAILED, row.status)
        assertTrue(row.attempts.single().outputTruncated)
        assertEquals(10L, row.attempts.single().tokens)
        assertEquals("partial", row.runSnapshot(run)!!.messages.single().text)
        assertFalse(reviewBeforeDelivery(row, { true }).mayDeliver)
        assertEquals(listOf("next"), row.followUps)
        assertEquals(1, count)
    }

    @Test fun toolErrorWithOnlyAPreambleCannotFinishAnAnswerTask() = runTest {
        val runtime = TaskRuntime(backgroundScope, MemoryStore(), policy = finalTextTaskPolicy({ TaskPolicy() })) { _, _ ->
            ChatBackend { flowOf(
                ChatEvent.TextDelta("t", "I will check"),
                ChatEvent.ToolInputAvailable("a", "lookup", "{}"),
                ChatEvent.ToolError("a", "unavailable"), ChatEvent.Finish,
            ) }
        }
        val id = runtime.submit("chat", "assistant", "check")
        val run = runtime.tasks.value.single().runId
        val result = requireNotNull(runtime.await(id, run))
        assertEquals(AgentTaskStatus.FAILED, result.status)
        assertEquals("EMPTY_REPLY", result.attempts.single().failure)
        assertEquals("unavailable", result.runSnapshot(run)!!.messages.single().parts.filterIsInstance<ToolPart>().single().errorText)
    }

    @Test fun finalTextIsPerRunAndUsesEventOrderWhileLegacyAndFileHostsStillWork() = runTest {
        val guarded = guardedTaskPolicy(gatedTaskPolicy(finalTextTaskPolicy({ TaskPolicy() }) { _, reply ->
            reply.parts.none { it is dev.ai.elements.core.model.FilePart }
        }) { null }) { true }
        val strict = reviewedTaskPolicy(guarded) { _, _ -> ReadReview.INDIVIDUAL }
        suspend fun checkResult(expected: AgentTaskStatus, vararg events: ChatEvent, legacy: Boolean = false) {
            val runtime = TaskRuntime(backgroundScope, MemoryStore(), policy = if (legacy) { _ -> TaskPolicy() } else strict) { _, _ ->
                ChatBackend { flowOf(*events) }
            }
            val id = runtime.submit("chat", "assistant", "ask")
            val row = requireNotNull(runtime.await(id, runtime.tasks.value.single().runId))
            assertEquals(expected, row.status)
        }
        val start = ChatEvent.ToolInputAvailable("a", "lookup", "{}")
        val failed = ChatEvent.ToolError("a", "unavailable")
        val text = ChatEvent.TextDelta("same", "reply")
        checkResult(AgentTaskStatus.COMPLETED, text, start, failed, text, ChatEvent.Finish)
        checkResult(AgentTaskStatus.COMPLETED, start, failed, legacy = true)
        checkResult(AgentTaskStatus.COMPLETED, ChatEvent.File("f", "text/plain", "file:note"))
        checkResult(AgentTaskStatus.FAILED, start, ChatEvent.ToolOutput("a", "partial", true), text)
        checkResult(AgentTaskStatus.FAILED, start, failed, ChatEvent.TextDelta("t", "  "), ChatEvent.Finish)
        checkResult(AgentTaskStatus.FAILED, start, ChatEvent.ToolOutput("a", "42"), ChatEvent.Finish)
    }

    @Test fun admissionKeepsThePromptAndSelectedContextTogetherOrRejectsBoth() = runTest {
        val store = MemoryStore()
        var calls = 0
        val runtime = TaskRuntime(this, store) { _, _ ->
            ChatBackend { calls++; flowOf(ChatEvent.TextDelta("r", "ok")) }
        }
        val context = DataPart("one", DataPart.MODEL_CONTEXT, buildJsonObject { put("value", "selected") })
        for (invalid in listOf(emptyList(), listOf(context, context), listOf(context.copy(name = "other")),
            listOf(context.copy(id = " ")))) {
            assertTrue(runCatching { runtime.submitWithContext("owner", "agent", "goal", invalid) }.isFailure)
        }
        assertTrue(store.saved.isEmpty())
        runtime.setConversationLimit("owner", maxActive = 1)
        val supplied = mutableListOf(context)
        runtime.submitWithContext("owner", "agent", "goal", supplied)
        supplied.clear()
        runCurrent()
        val task = store.saved.single()
        assertEquals("goal", task.goal)
        assertEquals("goal", task.messages.first().text)
        assertEquals(context, task.messages.first().parts.last())
        assertEquals(1, calls)
    }

    @Test fun pooledResourcesResizeWithoutPreemptionAndStillRespectExclusiveKeys() = runTest {
        val release = CompletableDeferred<Unit>()
        val runtime = TaskRuntime(this, MemoryStore(), maxConcurrent = 5, policy = {
            TaskPolicy(resources = if (it.agent == "writer") setOf("models", "workspace") else setOf("models"))
        }) { _, _ -> ChatBackend { flow { release.await(); emit(ChatEvent.TextDelta("a", "done")) } } }
        val one = runtime.submit("first", "writer", "one")
        val two = runtime.submit("second", "reader", "two")
        assertEquals(AgentTaskStatus.QUEUED, runtime.task(two).status)
        runtime.setResourceCapacities(mapOf("models" to 2))
        assertEquals(AgentTaskStatus.RUNNING, runtime.task(two).status)
        runtime.setResourceCapacities(mapOf("models" to 0))
        val three = runtime.submit("third", "writer", "three")
        assertEquals(AgentTaskStatus.RUNNING, runtime.task(one).status)
        assertEquals(listOf("models", "workspace"), runtime.queueStatus().single().waitingForResources)
        assertTrue(runCatching { runtime.setResourceCapacities(mapOf("models" to -1)) }.isFailure)
        runtime.setResourceCapacities(mapOf("models" to 3))
        assertEquals(listOf(one), runtime.queueStatus().single().blockedByTaskIds)
        assertEquals(AgentTaskStatus.QUEUED, runtime.task(three).status)
        release.complete(Unit)
        runCurrent()
        assertTrue(runtime.tasks.value.all { it.status == AgentTaskStatus.COMPLETED })
    }

    @Test fun independentReviewOnlyRetriesExplicitRevisionsAndWithholdsRejectedWork() = runTest {
        val accepted = reviewCandidates(2, { true }, { it }) {
            if (it == 1) Assessment.REVISE else Assessment.ACCEPT
        }
        assertEquals(2, accepted.accepted)
        val exhausted = reviewCandidates(2, { true }, { it }) { Assessment.REVISE }
        assertEquals(2, exhausted.attempts)
        assertNull(exhausted.accepted)
        assertEquals(1, reviewCandidates(3, { true }, { it }) { Assessment.STOP }.attempts)
        var allowed = true
        assertTrue(runCatching {
            reviewCandidates(2, { allowed }, { it }) { allowed = false; Assessment.ACCEPT }
        }.isFailure)
        var calls = 0
        assertTrue(runCatching {
            reviewCandidates(2, { true }, { calls++; it }) { throw IOException("lost") }
        }.isFailure)
        assertEquals(1, calls)
    }

    @Test
    fun runsIndependentlyAndReturnsEachResultToItsParentWithoutObservers() = runTest {
        val store = MemoryStore()
        val calls = mutableListOf<String>()
        val slow = CompletableDeferred<Unit>()
        val runtime = TaskRuntime(this, store) { task, _ ->
            ChatBackend { history ->
                flow {
                    assertEquals(AgentTaskStatus.RUNNING, store.saved.single { it.id == task.id }.status)
                    calls += task.agent
                    if (task.agent == "slow") slow.await()
                    emit(ChatEvent.TextDelta("t", history.single().text))
                }
            }
        }
        val first = runtime.submit("A", "slow", "one")
        val second = runtime.submit("B", "fast", "two")
        val third = runtime.submit("A", "other", "three")
        assertEquals(AgentTaskStatus.QUEUED, runtime.task(third).status)
        runCurrent()
        assertEquals(listOf("slow", "fast", "other"), calls)
        assertEquals(AgentTaskStatus.RUNNING, runtime.task(first).status)
        assertEquals("two", runtime.task(second).messages.last().text)
        assertEquals("three", runtime.task(third).messages.last().text)
        assertFalse(runtime.forgetConversation("A"))
        slow.complete(Unit)
        runCurrent()
        assertEquals("A", runtime.task(first).conversationId)
        assertTrue(runtime.tasks.value.all { it.status == AgentTaskStatus.COMPLETED && it.unread })
        assertFalse(runtime.markRead(first, runtime.task(second).runId))
        assertTrue(runtime.markRead(first, runtime.task(first).runId))
        assertFalse(runtime.markRead(first, runtime.task(first).runId))
        assertTrue(runtime.forgetConversation("B"))
        assertEquals(listOf(first, third), store.saved.map { it.id })
        assertFalse(store.saved.first().unread)
    }

    @Test
    fun steeringQueuesFreshTurnsAtTailWithoutLeakingAnotherTasksHistory() = runTest {
        val histories = mutableListOf<List<String>>()
        val runtime = TaskRuntime(this, MemoryStore(), maxConcurrent = 1) { _, _ ->
            ChatBackend { messages ->
                histories += messages.map { it.text }
                flowOf(ChatEvent.TextDelta("t", "reply"))
            }
        }
        val first = runtime.submit("A", "agent", "initial")
        val initialRun = runtime.task(first).runId
        runtime.submit("A", "agent", "unrelated")
        assertTrue(runtime.followUp(first, initialRun, "extra"))
        assertTrue(runtime.followUp(first, initialRun, "more"))
        runCurrent()
        assertEquals(
            listOf(
                listOf("initial"), listOf("unrelated"), listOf("initial", "reply", "extra"),
                listOf("initial", "reply", "extra", "reply", "more"),
            ),
            histories,
        )
        val completed = runtime.task(first)
        assertNotEquals(initialRun, completed.runId)
        assertFalse(runtime.followUp(first, initialRun, "stale"))
        assertTrue(runtime.followUp(first, completed.runId, "again"))
        assertFalse(runtime.cancel(first, completed.runId))
        runCurrent()
        assertEquals("again", histories.last().last())
        assertTrue(runtime.task(first).messages.none { it.isStreaming })
    }

    @Test
    fun cancellationWaitsForBackendCleanupBeforeGrantingCapacity() = runTest {
        val calls = mutableListOf<String>()
        val cleanup = CompletableDeferred<Unit>()
        val runtime = TaskRuntime(this, MemoryStore(), maxConcurrent = 1) { task, _ ->
            ChatBackend {
                flow {
                    calls += task.goal
                    emit(ChatEvent.TextDelta("t", "partial"))
                    if (task.goal == "cancel") try {
                        awaitCancellation()
                    } finally {
                        withContext(NonCancellable) { cleanup.await() }
                    }
                }
            }
        }
        val first = runtime.submit("A", "agent", "cancel")
        val second = runtime.submit("B", "agent", "skip")
        val third = runtime.submit("C", "agent", "next")
        runCurrent()
        assertTrue(runtime.cancel(second, runtime.task(second).runId))
        assertTrue(runtime.cancel(first, runtime.task(first).runId))
        assertFalse(runtime.cancel(first, runtime.task(first).runId))
        runCurrent()
        assertEquals(listOf("cancel"), calls)
        assertFalse(runtime.forgetConversation("A") { error("backend is still cleaning up") })
        assertEquals(AgentTaskStatus.QUEUED, runtime.task(third).status)
        assertFalse(runtime.task(first).messages.last().isStreaming)
        cleanup.complete(Unit)
        runCurrent()
        assertEquals(listOf("cancel", "next"), calls)
        assertEquals(AgentTaskStatus.CANCELLED, runtime.task(first).status)
        assertEquals(AgentTaskStatus.COMPLETED, runtime.task(third).status)
    }

    @Test
    fun toolAndQuestionIdsAreScopedToOneRunAndAreAnsweredOnce() = runTest {
        val runtime = TaskRuntime(this, MemoryStore()) { _, approver ->
            ChatBackend {
                flow {
                    emit(ChatEvent.ToolInputAvailable("tool", "save", "{}"))
                    emit(ChatEvent.ToolApprovalRequest("tool"))
                    val approved = approver.decide("tool").approved
                    emit(if (approved) ChatEvent.ToolOutput("tool", "saved") else ChatEvent.ToolDenied("tool"))
                    val answer = approver.input(InputRequest("q", "Continue?"))
                    emit(ChatEvent.TextDelta("t", "approved=$approved accepted=${answer is InputResponse.Accept}"))
                }
            }
        }
        val a = runtime.submit("A", "agent", "1")
        val b = runtime.submit("B", "agent", "2")
        val aRun = runtime.task(a).runId
        val bRun = runtime.task(b).runId
        runCurrent()
        assertTrue(runtime.tasks.value.all { it.status == AgentTaskStatus.WAITING_APPROVAL && it.approvalId == "tool" })
        assertEquals("save", runtime.task(a).messages.last().parts.filterIsInstance<ToolPart>().single().name)
        assertFalse(runtime.decide(a, bRun, "tool", ToolDecision(true)))
        assertFalse(runtime.decide(a, aRun, "wrong", ToolDecision(true)))
        assertTrue(runtime.decide(a, aRun, "tool", ToolDecision(false)))
        assertFalse(runtime.decide(a, aRun, "tool", ToolDecision(true)))
        runCurrent()
        assertEquals(AgentTaskStatus.WAITING_INPUT, runtime.task(a).status)
        assertEquals("Continue?", runtime.task(a).input?.message)
        assertEquals(AgentTaskStatus.WAITING_APPROVAL, runtime.task(b).status)
        assertFalse(runtime.answer(a, bRun, "q", InputResponse.Accept()))
        assertFalse(runtime.answer(a, aRun, "wrong", InputResponse.Accept()))
        assertTrue(runtime.answer(a, aRun, "q", InputResponse.Accept()))
        assertFalse(runtime.answer(a, aRun, "q", InputResponse.Decline))
        assertTrue(runtime.cancel(b, bRun))
        assertFalse(runtime.decide(b, bRun, "tool", ToolDecision(true)))
        runCurrent()
        assertEquals("approved=false accepted=true", runtime.task(a).messages.last().text)
        assertNull(runtime.task(b).approvalId)
        assertTrue(runtime.followUp(a, aRun, "another"))
        runCurrent()
        assertFalse(runtime.decide(a, aRun, "tool", ToolDecision(true)))
        assertTrue(runtime.cancel(a, runtime.task(a).runId))
    }

    @Test
    fun timedOutRequestsAreRevokedAndCannotBeReusedWithinOneRun() = runTest {
        val runtime = TaskRuntime(this, MemoryStore()) { _, approver ->
            ChatBackend {
                flow {
                    assertNull(withTimeoutOrNull(100) { approver.approve("first") })
                    assertFalse(approver.approve("first"))
                    assertNull(withTimeoutOrNull(100) { approver.input(InputRequest("q", "Continue?")) })
                    assertEquals(InputResponse.Cancel, approver.input(InputRequest("q", "Repeat?")))
                    assertTrue(approver.approve("last"))
                    emit(ChatEvent.TextDelta("text", "done"))
                }
            }
        }
        val id = runtime.submit("parent", "agent", "task")
        val runId = runtime.task(id).runId
        runCurrent()
        assertEquals("first", runtime.task(id).approvalId)
        testScheduler.advanceTimeBy(101)
        assertEquals("q", runtime.task(id).input?.id)
        assertNull(runtime.task(id).approvalId)
        assertFalse(runtime.decide(id, runId, "first", ToolDecision(true)))
        testScheduler.advanceTimeBy(101)
        assertNull(runtime.task(id).input)
        assertEquals("last", runtime.task(id).approvalId)
        assertFalse(runtime.answer(id, runId, "q", InputResponse.Accept()))
        assertTrue(runtime.decide(id, runId, "last", ToolDecision(true)))
        runCurrent()
        assertEquals(AgentTaskStatus.COMPLETED, runtime.task(id).status)
    }

    @Test
    fun reconnectUsesCheckpointMetadataWithoutReplayingPromptOrDuplicatingAssistant() = runTest {
        val store = MemoryStore()
        val metadata = buildJsonObject { put("taskId", "remote-1") }
        val first = TaskRuntime(this, store) { _, _ ->
            ChatBackend { flow { emit(ChatEvent.Metadata(metadata)); awaitCancellation() } }
        }
        val id = first.submit("owner", "remote", "submit just once")
        runCurrent()
        val checkpoint = store.saved.single()
        assertEquals(metadata, checkpoint.messages.last().metadata)
        assertTrue(checkpoint.messages.last().parts.isEmpty())
        first.cancel(id, checkpoint.runId)
        val partial = checkpoint.messages.last().copy(parts = listOf(TextPart("text", "partial")))
        val restored = MemoryStore(listOf(checkpoint.copy(messages = checkpoint.messages.dropLast(1) + partial)))
        val runtime = TaskRuntime(this, restored, canReconnect = { it.agent == "remote" }) { task, _ ->
            assertEquals(metadata, task.messages.last().metadata)
            ChatBackend { history ->
                assertTrue(history.isEmpty())
                flowOf(ChatEvent.TextDelta("text", "final"))
            }
        }
        runtime.restore()
        runCurrent()
        val result = runtime.task(id)
        assertEquals(AgentTaskStatus.COMPLETED, result.status)
        assertEquals(listOf("submit just once", "final"), result.messages.map { it.text })
        assertEquals(metadata, result.messages.last().metadata)
        val local = TaskRuntime(this, MemoryStore(listOf(checkpoint))) { _, _ -> error("must not replay") }
        local.restore()
        assertEquals(AgentTaskStatus.INTERRUPTED, local.task(id).status)
    }

    @Test
    fun recoveryDistinguishesPendingApprovalFromACompletedCall() = runTest {
        val status = AgentTaskStatus.WAITING_APPROVAL
        val prompt = Message("m", Role.USER, listOf(TextPart("t", "goal")))
        val reply = Message("a", Role.ASSISTANT, listOf(
            ToolPart("old", "read", dev.ai.elements.core.model.ToolState.OUTPUT_AVAILABLE, output = "done"),
            ToolPart("pending", "search", dev.ai.elements.core.model.ToolState.APPROVAL_REQUESTED),
        ))
        val store = MemoryStore(listOf(AgentTask("id", "owner", "run", "local", "goal", 1, status,
            messages = listOf(prompt, reply), attempts = listOf(TaskAttempt("run", status, 1, startedAt = 2)))))
        repeat(2) {
            val runtime = TaskRuntime(this, store) { _, _ -> error("must not restart") }
            runtime.restore()
            val task = runtime.task("id")
            assertNull(task.interactionFor("owner"))
            assertFalse(task.messages.last().isStreaming)
            val report = diagnoseInterruptedTail(task)
            assertEquals(InterruptedTailKind.TOOL_AWAITING_APPROVAL, report.kind)
            assertEquals(listOf("pending"), report.pendingToolCallIds)
            assertEquals(listOf("old"), report.completedToolCallIds)
        }
    }

    @Test
    fun restoreOnlyRedeliversUnstartedWorkAndNeverReplaysSideEffects() = runTest {
        val prompt = Message("m", Role.USER, listOf(TextPart("t", "goal")))
        val queued = AgentTask("q", "parent", "run", "agent", "goal", 1, messages = listOf(prompt))
        val store = MemoryStore(listOf(
            queued,
            queued.copy(id = "active", status = AgentTaskStatus.RUNNING),
            queued.copy(id = "approval", status = AgentTaskStatus.WAITING_APPROVAL, approvalId = "tool"),
            queued.copy(id = "input", status = AgentTaskStatus.WAITING_INPUT, input = InputRequest("q", "Continue?")),
            queued.copy(id = "done", status = AgentTaskStatus.COMPLETED, unread = true),
        ))
        val calls = mutableListOf<String>()
        val runtime = TaskRuntime(this, store) { task, _ ->
            calls += task.id
            ChatBackend { flowOf(ChatEvent.TextDelta("t", "ok")) }
        }
        runtime.restore()
        runtime.restore()
        runCurrent()
        assertEquals(listOf("q"), calls)
        for (id in listOf("active", "approval", "input")) {
            assertEquals(AgentTaskStatus.INTERRUPTED, runtime.task(id).status)
            assertNull(runtime.task(id).approvalId)
            assertNull(runtime.task(id).input)
            assertTrue(runtime.task(id).unread)
        }
        assertTrue(runtime.markRead("done", "run"))
        val reopened = TaskRuntime(this, store) { _, _ -> error("unexpected replay") }
        reopened.restore()
        assertEquals(runtime.tasks.value, reopened.tasks.value)
        assertFalse(reopened.task("done").unread)
    }

    @Test
    fun failedLoadNeverWritesAndFailedCleanupKeepsIdentityForRetry() = runTest {
        val original = AgentTask("task", "owner", "run", "agent", "goal", 1, AgentTaskStatus.COMPLETED)
        val store = MemoryStore(listOf(original))
        store.failLoad = true
        val runtime = TaskRuntime(this, store) { _, _ -> error("must not execute") }
        repeat(2) {
            assertTrue(runCatching { runtime.restore() }.exceptionOrNull() is IOException)
            assertEquals(listOf(original), store.saved)
        }
        store.failLoad = false
        runtime.restore()
        assertEquals(listOf(original), runtime.tasks.value)
        val first = runCatching {
            runtime.forgetConversation("owner") { throw IOException("memory busy") }
        }
        assertTrue(first.exceptionOrNull() is IOException)
        assertEquals(listOf(original), runtime.tasks.value)
        assertEquals(listOf(original), store.saved)
        var identity: String? = null
        assertTrue(runtime.forgetConversation("owner") { identity = it.id })
        assertEquals("task", identity)
        assertTrue(store.saved.isEmpty())
    }

    @Test
    fun failedLoadCannotOverwriteTasksAndRunningCheckpointMustPrecedeExecution() = runTest {
        val store = MemoryStore()
        var calls = 0
        val runtime = TaskRuntime(this, store) { _, _ ->
            calls++
            ChatBackend { flowOf(ChatEvent.TextDelta("t", "ok")) }
        }
        store.failLoad = true
        assertTrue(runCatching { runtime.submit("A", "agent", "oops") }.exceptionOrNull() is IOException)
        assertEquals("offline", runtime.storageError.value)
        store.failLoad = false
        store.reject = { tasks -> tasks.any { it.status == AgentTaskStatus.RUNNING } }
        val id = runtime.submit("A", "agent", "run")
        runCurrent()
        assertEquals(0, calls)
        assertEquals(AgentTaskStatus.QUEUED, runtime.task(id).status)
        assertEquals("full", runtime.storageError.value)
        store.reject = { false }
        runtime.restore()
        runCurrent()
        assertEquals(1, calls)
        assertNull(runtime.storageError.value)
        assertEquals(AgentTaskStatus.COMPLETED, store.saved.single().status)
    }

    @Test
    fun failedApprovalWriteDoesNotGrantPermissionAndCannotBlockStop() = runTest {
        val store = MemoryStore()
        var count = 0
        val runtime = TaskRuntime(this, store) { _, approver ->
            ChatBackend {
                flow {
                    emit(ChatEvent.ToolInputAvailable("write", "save", "{}"))
                    emit(ChatEvent.ToolApprovalRequest("write"))
                    if (approver.approve("write")) count++
                }
            }
        }
        val id = runtime.submit("A", "agent", "save")
        val runId = runtime.task(id).runId
        runCurrent()
        store.reject = { true }
        val decision = runCatching { runtime.decide(id, runId, "write", ToolDecision(true)) }
        assertTrue(decision.exceptionOrNull() is IOException)
        assertEquals(AgentTaskStatus.WAITING_APPROVAL, runtime.task(id).status)
        assertTrue(runCatching { runtime.cancel(id, runId) }.exceptionOrNull() is IOException)
        runCurrent()
        assertEquals(0, count)
        assertEquals(AgentTaskStatus.CANCELLED, runtime.task(id).status)
        assertFalse(runtime.decide(id, runId, "write", ToolDecision(true)))
        store.reject = { false }
        runtime.restore()
        assertEquals(AgentTaskStatus.CANCELLED, store.saved.single().status)
    }

    @Test
    fun uncertainWritePausesQueuedTurnsUntilExplicitIsolatedResume() = runTest {
        for (merge in listOf(false, true)) {
            val store = MemoryStore()
            val histories = mutableListOf<List<String>>()
            val runtime = TaskRuntime(this, store, policy = { TaskPolicy(allowLocalRestart = true) }) { _, _ ->
                ChatBackend { history ->
                    histories += history.map { it.text }
                    if (histories.size == 1) flowOf(
                        ChatEvent.ToolInputAvailable("w", "save", "{}", category = ToolCategory.EDIT),
                        ChatEvent.ToolError("w", "timeout"),
                        ChatEvent.TextDelta("t", "possibly saved"),
                    ) else flowOf(ChatEvent.TextDelta("t", "checked"))
                }
            }
            runtime.setCoalesceFollowUps(merge)
            val id = runtime.submit("A", "agent", "save once")
            val run = runtime.task(id).runId
            val pending = if (merge) listOf("check", "summarize") else listOf("check")
            pending.forEach { assertTrue(runtime.followUp(id, run, it)) }
            runCurrent()
            assertEquals(1, histories.size)
            val paused = store.load().single()
            assertEquals(AgentTaskStatus.INTERRUPTED, paused.status)
            assertEquals(pending, paused.followUps)
            assertFalse(paused.restartable)
            assertFalse(runtime.restart(id, run))
            assertEquals(InterruptedTailKind.TOOL_UNCONFIRMED, diagnoseInterruptedTail(paused).kind)
            assertTrue(if (merge) runtime.resumeFollowUpsCoalesced(id, run) else runtime.resumeFollowUps(id, run))
            runCurrent()
            assertEquals(listOf(formatCoalescedFollowUps(pending)), histories.last())
            assertEquals(AgentTaskStatus.COMPLETED, runtime.task(id).status)
        }
    }

    @Test
    fun confirmedWriteDeniedWriteAndReadErrorStillAllowQueuedTurns() = runTest {
        for ((category, result) in listOf(
            ToolCategory.EDIT to ChatEvent.ToolOutput("c", "saved"),
            ToolCategory.DELETE to ChatEvent.ToolDenied("c"),
            ToolCategory.READ to ChatEvent.ToolError("c", "timeout"),
        )) {
            val runtime = TaskRuntime(this, MemoryStore()) { _, _ ->
                ChatBackend { history ->
                    if (history.size == 1) flowOf(
                        ChatEvent.ToolInputAvailable("c", "tool", "{}", category = category),
                        result,
                        ChatEvent.TextDelta("t", "report"),
                    ) else flowOf(ChatEvent.TextDelta("t", "summary"))
                }
            }
            val id = runtime.submit("A", "agent", "run")
            val run = runtime.task(id).runId
            assertTrue(runtime.followUp(id, run, "summarize"))
            runCurrent()
            assertNotEquals(run, runtime.task(id).runId)
            assertEquals(AgentTaskStatus.COMPLETED, runtime.task(id).status)
            assertEquals("summary", runtime.task(id).messages.last().text)
        }
    }

    @Test
    fun externalWaitSurvivesReopenWithoutBlockingOtherTasksOrReplaying() = runTest {
        val store = MemoryStore()
        val seen = mutableListOf<String>()
        var ready = false
        var permitted = true
        fun owner() = TaskRuntime(this, store, maxConcurrent = 1, policy = gatedTaskPolicy({
            check(permitted || it.agent != "deferred")
            TaskPolicy(resources = setOf("shared"))
        }) { if (it.agent == "deferred" && !ready) "network" else null }) { task, _ ->
            seen += task.goal
            ChatBackend { flowOf(ChatEvent.TextDelta("t", "done")) }
        }
        val first = owner()
        val id = first.submit("chat", "deferred", "pending")
        assertEquals(listOf("network"), first.queueStatus().single().waitingForResources)
        first.submit("chat", "other", "immediate")
        runCurrent()
        assertEquals(listOf("immediate"), seen)
        val restored = owner()
        restored.restore()
        assertEquals(AgentTaskStatus.QUEUED, restored.task(id).status)
        ready = true
        repeat(2) { restored.restore() }
        runCurrent()
        assertEquals(listOf("immediate", "pending"), seen)
        assertEquals(1, restored.task(id).attempts.size)
        ready = false
        val revoked = restored.submit("chat", "deferred", "revoked")
        val stopped = restored.submit("chat", "deferred", "cancelled")
        assertTrue(restored.cancel(stopped, restored.task(stopped).runId))
        permitted = false
        ready = true
        restored.restore()
        runCurrent()
        assertEquals(AgentTaskStatus.FAILED, restored.task(revoked).status)
        assertEquals(AgentTaskStatus.CANCELLED, restored.task(stopped).status)
        assertEquals(2, seen.size)
    }

    @Test
    fun blankAnswersAreFailuresAndDoNotTriggerQueuedFollowUps() = runTest {
        val runtime = TaskRuntime(this, MemoryStore()) { _, _ ->
            ChatBackend { flowOf(ChatEvent.ReasoningDelta("r", "thinking"), ChatEvent.TextDelta("t", " ")) }
        }
        val id = runtime.submit("A", "agent", "one")
        val runId = runtime.task(id).runId
        assertTrue(runtime.followUp(id, runId, "another"))
        runCurrent()
        assertEquals(runId, runtime.task(id).runId)
        assertEquals(AgentTaskStatus.FAILED, runtime.task(id).status)
        assertTrue(runtime.task(id).unread)
    }

    @Test
    fun failedResultWriteRetriesOnlyDeliveryAndDoesNotRepeatTheRun() = runTest {
        val store = MemoryStore()
        store.reject = { tasks -> tasks.any { it.status == AgentTaskStatus.COMPLETED } }
        var calls = 0
        val runtime = TaskRuntime(this, store) { _, _ ->
            calls++
            ChatBackend { flowOf(ChatEvent.TextDelta("t", "already done")) }
        }
        val id = runtime.submit("A", "agent", "run")
        runCurrent()
        assertEquals("full", runtime.storageError.value)
        assertEquals("already done", runtime.task(id).messages.last().text)
        assertEquals(AgentTaskStatus.RUNNING, store.saved.single().status)
        store.reject = { false }
        runtime.restore()
        runCurrent()
        assertEquals(1, calls)
        assertNull(runtime.storageError.value)
        assertEquals(AgentTaskStatus.COMPLETED, store.saved.single().status)
    }

    @Test
    fun concurrentSubmissionDuringSlowSaveCannotLoseAnUpdateAndErrorsStayLocal() = runTest {
        val store = object : TaskStore {
            var saved = emptyList<AgentTask>()
            override suspend fun load(): List<AgentTask> = saved
            override suspend fun save(tasks: List<AgentTask>) {
                delay(1)
                saved = tasks
            }
        }
        val runtime = TaskRuntime(this, store) { task, _ ->
            ChatBackend {
                when (task.agent) {
                    "bad" -> flowOf(ChatEvent.Error("failed"))
                    "throws" -> error("transport")
                    else -> flowOf(ChatEvent.TextDelta("t", "good"))
                }
            }
        }
        val ids = listOf("bad", "throws", "good").map { agent ->
            async { runtime.submit("A", agent, "run") }
        }.map { it.await() }
        testScheduler.advanceUntilIdle()
        assertEquals(ids, store.saved.map { it.id })
        assertEquals("failed", runtime.task(ids[0]).error)
        assertEquals("transport", runtime.task(ids[1]).error)
        assertEquals(AgentTaskStatus.COMPLETED, runtime.task(ids[2]).status)
    }

    @Test
    fun reconnectAfterLostPollIsExplicitAndBoundToThePreviousRemoteReceipt() = runTest {
        val remote = buildJsonObject { put("taskId", "receipt") }
        var submissions = 0
        var polls = 0
        val runtime = TaskRuntime(this, MemoryStore(), canReconnect = { it.agent == "remote" }) { task, _ ->
            ChatBackend { history ->
                flow {
                    if (history.isNotEmpty()) {
                        submissions++
                        emit(ChatEvent.Metadata(remote))
                        throw IOException("connection lost")
                    }
                    polls++
                    assertEquals(remote, task.messages.last().metadata)
                    emit(ChatEvent.TextDelta("text", "done"))
                }
            }
        }
        val id = runtime.submit("A", "remote", "do once")
        val runId = runtime.task(id).runId
        assertFalse(runtime.reconnect(id, runId))
        runCurrent()
        assertEquals(AgentTaskStatus.FAILED, runtime.task(id).status)
        assertFalse(runtime.cancel(id, runId))
        assertEquals(AgentTaskStatus.FAILED, runtime.task(id).status)
        assertEquals(1, submissions)
        assertTrue(runtime.reconnect(id, runId))
        assertNotEquals(runId, runtime.task(id).runId)
        assertFalse(runtime.reconnect(id, runId))
        runCurrent()
        assertEquals(AgentTaskStatus.COMPLETED, runtime.task(id).status)
        assertFalse(runtime.reconnect(id, runtime.task(id).runId))
        assertEquals(1, submissions)
        assertEquals(1, polls)
    }
}
