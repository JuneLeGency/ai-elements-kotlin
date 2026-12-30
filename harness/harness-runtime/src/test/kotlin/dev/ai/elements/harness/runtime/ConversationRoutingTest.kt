package dev.ai.elements.harness.runtime

import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.model.DataPart
import dev.ai.elements.core.model.FilePart
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.TextPart
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ConversationRoutingTest {
    @Test fun retryAfterLostReceiptReusesOriginalAssignmentAcrossConcurrentCollectionAndReload() = runTest {
        val store = object : TaskStore {
            var rows = emptyList<AgentTask>()
            override suspend fun load() = rows
            override suspend fun save(tasks: List<AgentTask>) { rows = tasks }
        }
        var executions = 0
        fun engine() = TaskRuntime(backgroundScope, store) { _, _ -> ChatBackend { flow {
            executions++
            emit(ChatEvent.TextDelta("answer", "done"))
        } } }
        val runtime = engine()
        val history = listOf(Message("origin", Role.USER, listOf(TextPart("t", "same prompt"))))
        fun backend(owner: TaskRuntime, agent: String = "worker", room: String = "room",
            receipt: (String, String) -> String = { _, run -> run }) =
            TaskRouter(owner, scopedReceiptIds = true, deduplicateBackgroundMessages = true).conversationBackend(
                room, { ExecutionMode.BACKGROUND }, { error("inline") }, { error("router") }, agent,
                formatReceipt = receipt,
            )
        val lost = backend(runtime) { _, _ -> error("receipt lost") }
        assertTrue(runCatching { lost.stream(history).toList() }.isFailure)
        val original = runtime.tasks.value.single()
        val endpoint = backend(runtime)
        val attempts = List(2) { async { endpoint.stream(history).toList() } }
        val receipt = attempts.first().await()
        assertEquals(receipt, attempts.last().await())
        assertEquals(original.runId, receipt.filterIsInstance<ChatEvent.TextDelta>().single().delta)
        runtime.await(original.id, original.runId)
        assertEquals(1, executions)
        assertTrue(runtime.followUp(original.id, original.runId, "next"))
        runtime.await(original.id, runtime.tasks.value.single().runId)
        val restored = engine()
        assertEquals(receipt, backend(restored).stream(history).toList())
        assertEquals(2, executions)
        val changed = history.single().copy(parts = listOf(TextPart("t", "changed")))
        assertTrue(runCatching { backend(restored).stream(listOf(changed)).toList() }.isFailure)
        assertTrue(runCatching { backend(restored, agent = "foreign").stream(history).toList() }.isFailure)
        assertEquals(1, restored.tasks.value.size)
        backend(restored).stream(listOf(history.single().copy(id = "second"))).toList()
        backend(restored, room = "other").stream(history).toList()
        assertEquals(3, restored.tasks.value.size)
    }

    @Test fun stoppingDuringAdmissionKeepsOneDurableWorkerAndRetryCanRecoverTheReceipt() = runTest {
        val saving = CompletableDeferred<Unit>()
        val allowCommit = CompletableDeferred<Unit>()
        val store = object : TaskStore {
            override suspend fun load() = emptyList<AgentTask>()
            override suspend fun save(tasks: List<AgentTask>) {
                saving.complete(Unit)
                allowCommit.await()
            }
        }
        var calls = 0
        val runtime = TaskRuntime(backgroundScope, store) { _, _ -> ChatBackend { flow {
            calls++
            emit(ChatEvent.TextDelta("answer", "done"))
        } } }
        val router = TaskRouter(runtime, scopedReceiptIds = true, deduplicateBackgroundMessages = true)
        val history = listOf(Message("request", Role.USER, listOf(TextPart("p", "check"))))
        val backend = router.conversationBackend("room", { ExecutionMode.BACKGROUND },
            { error("inline") }, { error("auto") }, "worker")
        val events = mutableListOf<ChatEvent>()
        val sending = async { backend.stream(history).toList(events) }
        saving.await()
        assertTrue(runtime.tasks.value.isEmpty())
        assertEquals(0, calls)
        sending.cancel()
        allowCommit.complete(Unit)
        sending.join()
        assertTrue(events.isEmpty())
        val receipt = backend.stream(history).toList().filterIsInstance<ChatEvent.TextDelta>().single()
        val task = runtime.tasks.value.single()
        assertEquals(task.runId, taskReceiptIndex("room", listOf(task)).getValue(receipt.id).runId)
        runtime.await(task.id, task.runId)
        assertEquals(1, calls)
    }

    @Test fun revocationDuringRestoreRejectsAdmissionAndLegacyCollectionsStayIndependent() = runTest {
        var allowed = true
        val store = object : TaskStore {
            override suspend fun load(): List<AgentTask> { allowed = false; return emptyList() }
            override suspend fun save(tasks: List<AgentTask>) = Unit
        }
        val runtime = TaskRuntime(backgroundScope, store) { _, _ -> ChatBackend { flow { emit(ChatEvent.Finish) } } }
        val history = listOf(Message("request", Role.USER, listOf(TextPart("p", "check"))))
        fun backend(router: TaskRouter) = router.conversationBackend("room", { ExecutionMode.BACKGROUND },
            { error("inline") }, { error("auto") }, "worker", stillAuthorized = { allowed })
        val guarded = backend(TaskRouter(runtime, true, true)).stream(history).toList()
        assertTrue(guarded.first() is ChatEvent.Error)
        assertTrue(runtime.tasks.value.isEmpty())
        allowed = true
        val legacy = backend(TaskRouter(runtime))
        repeat(2) { legacy.stream(history).toList() }
        assertEquals(2, runtime.tasks.value.size)
    }

    @Test fun localizedReceiptUsesOneStableScopedIdAndNeverFollowsAReplacement() = runTest {
        val store = object : TaskStore {
            var saved = emptyList<AgentTask>()
            override suspend fun load() = saved
            override suspend fun save(tasks: List<AgentTask>) { saved = tasks }
        }
        fun runtime() = TaskRuntime(backgroundScope, store) { _, _ ->
            ChatBackend { flow { emit(ChatEvent.TextDelta("answer", "done")) } }
        }
        val engine = runtime()
        val router = TaskRouter(engine, scopedReceiptIds = true)
        val backend = router.conversationBackend(
            "owner", { ExecutionMode.BACKGROUND }, { error("inline") }, { error("auto") }, "worker",
            formatReceipt = { _, _ -> "已接单" },
        )
        val history = listOf(Message("m", Role.USER, listOf(TextPart("text", "compare"))))
        val events = backend.stream(history).toList()
        val part = events.filterIsInstance<ChatEvent.TextDelta>().single()
        assertEquals("已接单", part.delta)
        assertEquals(part.id, events.filterIsInstance<ChatEvent.TextEnd>().single().id)
        val initial = engine.tasks.value.single()
        val identity = TaskDependency(initial.id, initial.runId)
        assertEquals(identity, taskReceiptIndex("owner", listOf(initial))[part.id])
        assertFalse(part.id == initial.id)
        engine.await(initial.id, initial.runId)
        assertTrue(engine.followUp(initial.id, initial.runId, "more"))
        val next = engine.tasks.value.single()
        engine.await(next.id, next.runId)
        val restored = runtime()
        restored.restore()
        val row = restored.tasks.value.single()
        assertEquals(identity, taskReceiptIndex("owner", listOf(row))[part.id])
        assertTrue(taskReceiptIndex("other", listOf(row)).isEmpty())
        assertNull(taskReceiptIndex("other", listOf(row.copy(conversationId = "other")))[part.id])
        assertNull(taskReceiptIndex("owner", listOf(row.copy(attempts = row.attempts.drop(1))))[part.id])
        assertTrue(taskReceiptIndex("owner", listOf(row, row)).isEmpty())
        assertTrue(taskReceiptIndex("owner", listOf(row, row.copy(id = "copy"))).isEmpty())
    }

    @Test fun routingRulesKeepAttachmentsInlineAndSeparateLayoutFromExecution() {
        assertEquals(SendTarget.CHAT, ExecutionMode.INLINE.resolveSendTarget(canDelegate = true, textOnly = true))
        assertEquals(SendTarget.TASK, ExecutionMode.BACKGROUND.resolveSendTarget(canDelegate = true, textOnly = true))
        assertEquals(SendTarget.ROUTER, ExecutionMode.AUTO.resolveSendTarget(canDelegate = true, textOnly = true))
        assertEquals(SendTarget.CHAT, ExecutionMode.BACKGROUND.resolveSendTarget(canDelegate = true, textOnly = false))
        assertEquals(SendTarget.CHAT, ExecutionMode.AUTO.resolveSendTarget(canDelegate = false, textOnly = true))

        val classic = ConversationRouting(personalLayout = false, ExecutionMode.INLINE, canDelegate = true, textOnly = true, waiting = false)
        assertEquals(SendTarget.CHAT, classic.primary)
        assertEquals(SendTarget.TASK, classic.alternative)
        assertFalse(classic.showTaskControls)
        assertFalse(classic.acceptCommands)

        val bg = ConversationRouting(personalLayout = false, ExecutionMode.BACKGROUND, canDelegate = true, textOnly = true, waiting = false)
        assertEquals(SendTarget.TASK, bg.primary)
        assertEquals(SendTarget.CHAT, bg.alternative)
        assertTrue(bg.showTaskControls)

        val attached = ConversationRouting(personalLayout = true, ExecutionMode.BACKGROUND, canDelegate = true, textOnly = false, waiting = false)
        assertEquals(SendTarget.CHAT, attached.primary)
        assertNull(attached.alternative)
        assertTrue(attached.showTaskControls)
        assertFalse(attached.acceptCommands)
    }

    @Test fun conversationBackendSwitchesModesLiveRespectsRevocationAndIsolatesInlineContext() = runTest {
        val gate = CompletableDeferred<Unit>()
        val store = object : TaskStore {
            var rows = emptyList<AgentTask>()
            override suspend fun load() = rows
            override suspend fun save(tasks: List<AgentTask>) { rows = tasks }
        }
        val runtime = TaskRuntime(backgroundScope, store) { _, _ ->
            ChatBackend {
                flow {
                    gate.await()
                    emit(ChatEvent.TextDelta("w", "worker done"))
                    emit(ChatEvent.Finish)
                }
            }
        }
        val router = TaskRouter(runtime)
        var mode = ExecutionMode.INLINE
        var authorized = true
        var canDelegate = true
        val inlineHistories = mutableListOf<List<Message>>()
        val routerHistories = mutableListOf<List<Message>>()

        val backend = router.conversationBackend(
            conversationId = "c1",
            mode = { mode },
            inlineBackend = {
                ChatBackend { history ->
                    inlineHistories += history
                    flow { emit(ChatEvent.TextDelta("i", "inline")); emit(ChatEvent.Finish) }
                }
            },
            routerBackend = {
                ChatBackend { history ->
                    routerHistories += history
                    flow { emit(ChatEvent.TextDelta("r", "routed")); emit(ChatEvent.Finish) }
                }
            },
            backgroundAgent = "worker",
            canDelegate = { canDelegate },
            stillAuthorized = { authorized },
            includeInTaskContext = { true },
            formatReceipt = { id, run -> "DISPATCHED:$id:$run" },
        )

        // 1. Classic INLINE receives clean user history with no task board.
        val userText = listOf(Message("u1", Role.USER, listOf(TextPart("p1", "Hello"))))
        val inlineEvents = backend.stream(userText).toList()
        assertEquals("inline", inlineEvents.filterIsInstance<ChatEvent.TextDelta>().single().delta)
        assertTrue(inlineHistories.last().last().parts.none { it is DataPart })

        // 2. Switch live to BACKGROUND -> returns receipt immediately without blocking on worker gate.
        mode = ExecutionMode.BACKGROUND
        val bgEvents = backend.stream(listOf(Message("u2", Role.USER, listOf(TextPart("p2", "Research report"))))).toList()
        val receipt = bgEvents.filterIsInstance<ChatEvent.TextDelta>().single().delta
        assertEquals(runtime.tasks.value.single().id, bgEvents.filterIsInstance<ChatEvent.TextDelta>().single().id)
        assertTrue(receipt.startsWith("DISPATCHED:"))
        assertEquals(1, runtime.tasks.value.size)

        // 3. Attachment or DataPart while in BACKGROUND routes to inline CHAT instead of dropping structured parts.
        val withFile = listOf(
            Message("u3", Role.USER, listOf(TextPart("p3", "Inspect"), FilePart("f1", "file:///a.png", "image/png"))),
        )
        val fileEvents = backend.stream(withFile).toList()
        assertEquals("inline", fileEvents.filterIsInstance<ChatEvent.TextDelta>().single().delta)
        assertEquals(1, runtime.tasks.value.size)

        val withData = listOf(
            Message(
                "u3b",
                Role.USER,
                listOf(TextPart("p3b", "Confirm"), DataPart("d1", DataPart.A2UI, buildJsonObject { put("action", "ok") })),
            ),
        )
        val dataEvents = backend.stream(withData).toList()
        assertEquals("inline", dataEvents.filterIsInstance<ChatEvent.TextDelta>().single().delta)
        assertEquals(1, runtime.tasks.value.size)

        // 3b. Trailing assistant message never re-dispatches an earlier user prompt as a duplicate task.
        val trailingAssistant = listOf(
            Message("u3c", Role.USER, listOf(TextPart("p3c", "Earlier request"))),
            Message("a3c", Role.ASSISTANT, listOf(TextPart("pa3c", "Partial reply"))),
        )
        val continuationEvents = backend.stream(trailingAssistant).toList()
        assertEquals("inline", continuationEvents.filterIsInstance<ChatEvent.TextDelta>().single().delta)
        assertEquals(1, runtime.tasks.value.size)

        // 4. Switch to AUTO -> includes active task context when authorized, omits when revoked.
        mode = ExecutionMode.AUTO
        val autoEvents = backend.stream(userText).toList()
        assertEquals("routed", autoEvents.filterIsInstance<ChatEvent.TextDelta>().single().delta)
        assertTrue(routerHistories.last().last().parts.any { it is DataPart && it.name == DataPart.MODEL_CONTEXT })

        authorized = false
        backend.stream(userText).toList()
        assertTrue(routerHistories.last().last().parts.none { it is DataPart && it.name == DataPart.MODEL_CONTEXT })

        // 5. Revoked BACKGROUND refuses submission without creating another task.
        mode = ExecutionMode.BACKGROUND
        val denied = backend.stream(listOf(Message("u4", Role.USER, listOf(TextPart("p4", "Do not run"))))).toList()
        assertTrue(denied.any { it is ChatEvent.Error })
        assertEquals(1, runtime.tasks.value.size)

        // 6. canDelegate=false forces CHAT even when mode is AUTO.
        authorized = true
        canDelegate = false
        mode = ExecutionMode.AUTO
        val forcedInline = backend.stream(userText).toList()
        assertEquals("inline", forcedInline.filterIsInstance<ChatEvent.TextDelta>().single().delta)

        // Finish worker cleanly.
        gate.complete(Unit)
        val task = runtime.tasks.value.single()
        assertEquals(AgentTaskStatus.COMPLETED, runtime.await(task.id, task.runId)?.status)
    }

    @Test fun startingNewTurnDetachesStaleInlineWaitWithoutStoppingBackgroundTask() = runTest {
        val gate = CompletableDeferred<Unit>()
        val store = object : TaskStore {
            var rows = emptyList<AgentTask>()
            override suspend fun load() = rows
            override suspend fun save(tasks: List<AgentTask>) { rows = tasks }
        }
        val runtime = TaskRuntime(backgroundScope, store) { _, _ ->
            ChatBackend {
                flow {
                    gate.await()
                    emit(ChatEvent.TextDelta("w", "worker finished"))
                    emit(ChatEvent.Finish)
                }
            }
        }
        val router = TaskRouter(runtime)
        val waiting = async {
            router.dispatch(conversationId = "c2", agent = "worker", goal = "Slow job", waitMillis = 60_000L)
        }
        while ("c2" !in router.waitingConversations.value) {
            kotlinx.coroutines.yield()
        }

        val backend = router.conversationBackend(
            conversationId = "c2",
            mode = { ExecutionMode.INLINE },
            inlineBackend = {
                ChatBackend {
                    flow { emit(ChatEvent.TextDelta("i", "inline reply")); emit(ChatEvent.Finish) }
                }
            },
            routerBackend = { error("Unused in INLINE mode") },
            backgroundAgent = "worker",
        )
        val events = backend.stream(listOf(Message("u1", Role.USER, listOf(TextPart("p1", "New question"))))).toList()
        assertEquals("inline reply", events.filterIsInstance<ChatEvent.TextDelta>().single().delta)

        val detached = waiting.await()
        assertTrue(detached.isActive)
        assertFalse("c2" in router.waitingConversations.value)

        gate.complete(Unit)
        assertEquals(AgentTaskStatus.COMPLETED, runtime.await(detached.id, detached.runId)?.status)
    }
}
