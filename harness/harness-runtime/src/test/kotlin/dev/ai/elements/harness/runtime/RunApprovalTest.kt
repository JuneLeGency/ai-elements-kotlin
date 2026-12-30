package dev.ai.elements.harness.runtime

import dev.ai.elements.core.agent.AgentTool
import dev.ai.elements.core.agent.runTool
import dev.ai.elements.core.agent.withToolPrerequisite
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.model.ToolCategory
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.model.ToolState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Test

class RunApprovalTest {
    private var saved = emptyList<AgentTask>()
    private var authorized = true
    private var revokeOnAutoSave = false
    private val store = object : TaskStore {
        override suspend fun load() = saved
        override suspend fun save(tasks: List<AgentTask>) {
            saved = tasks
            if (revokeOnAutoSave && tasks.single().attempts.last().decisions.lastOrNull()?.outcome == "AUTO_APPROVED")
                authorized = false
        }
    }
    private val effects = mutableListOf<String>()
    private fun tool(category: ToolCategory = ToolCategory.FETCH) = object : AgentTool {
        override val name = "fetch"
        override val description = name
        override val parameters = JsonObject(emptyMap())
        override val requiresApproval = true
        override fun categoryFor(arguments: JsonObject) = category
        override fun locationFor(arguments: JsonObject) = arguments.getValue("url").jsonPrimitive.content
        override suspend fun execute(arguments: JsonObject): String {
            val url = locationFor(arguments)
            effects += url
            return "done"
        }
    }

    private fun scope(task: AgentTask, call: ToolPart) = call.location?.substringBefore('/')
        ?.takeIf { task.conversationId == "parent" && authorized }

    private suspend fun TaskRuntime.waiting(id: String): TaskInteraction {
        val row = tasks.first { rows ->
            val task = rows.single()
            task.approvalId == id && task.messages.last().parts.filterIsInstance<ToolPart>()
                .any { it.id == id && it.state == ToolState.APPROVAL_REQUESTED }
        }.single()
        return requireNotNull(row.interactionFor("parent"))
    }

    private fun backend(urls: List<String>, pause: CompletableDeferred<Unit>? = null,
                        category: ToolCategory = ToolCategory.FETCH) = { _: AgentTask, approver: dev.ai.elements.core.chat.ToolApprover ->
        ChatBackend { flow {
            urls.forEachIndexed { index, url ->
                if (index == 1) pause?.await()
                runTool(listOf(tool(category)), approver, "call$index", "fetch", """{"url":"$url"}""")
            }
            emit(ChatEvent.TextDelta("end", "done"))
        } }
    }

    @Test fun userOriginSurvivesStorageAndReopenWithoutChangingWorkerGrants() = runTest {
        val runtime = TaskRuntime(this, store, backend = backend(emptyList()))
        val id = runtime.submitFromMessage("chat", "worker", "prompt", "sent-1")
        val run = runtime.tasks.value.single().runId
        runtime.await(id, run)
        val restored = TaskRuntime(this, store, backend = backend(emptyList()))
        restored.restore()
        val row = restored.tasks.value.single()
        assertEquals("worker", row.agent)
        assertEquals("sent-1", row.messages.first().id)
        assertEquals("prompt", row.messages.first().text)
    }

    @Test fun approvedPagesDoNotPromptAndIndividualReadsNeverReuseConsent() = runTest {
        val policy = guardedTaskPolicy(reviewedTaskPolicy({ TaskPolicy() }) { _, call ->
            when (call.location) {
                "site/a" -> ReadReview.AUTOMATIC
                "site/b" -> ReadReview.GROUP
                "site/c" -> ReadReview.INDIVIDUAL
                else -> error("unavailable")
            }
        }) { authorized }
        val runtime = TaskRuntime(this, store, policy = policy,
            backend = backend(listOf("site/a", "site/b", "site/c", "site/d")))
        val id = runtime.submit("parent", "worker", "read")
        val b = runtime.waiting("call1")
        assertTrue(runtime.approveForRun(b, "site", 2, ::scope))
        for (key in listOf("call2", "call3")) {
            val request = runtime.waiting(key)
            assertFalse(runtime.approveForRun(request, "site", 2, ::scope))
            assertTrue(runtime.decideFromParent(request, false) { true })
        }
        val row = requireNotNull(runtime.await(id, b.runId))
        assertEquals(listOf("site/a", "site/b"), effects)
        assertEquals(listOf("AUTO_APPROVED", "APPROVED_SCOPE", "DENIED", "DENIED"),
            row.attempts.single().decisions.map { it.outcome })
    }

    @Test fun sourceChangeDuringAutomaticApprovalStopsDispatchWithoutErasingTheDecision() = runTest {
        // The auto-review rule remains valid. Only the prerequisite changes at the checkpoint.
        revokeOnAutoSave = true
        val local = backend(listOf("site/a"))
        val runtime = TaskRuntime(this, store,
            policy = reviewedTaskPolicy({ TaskPolicy() }) { _, _ -> ReadReview.AUTOMATIC },
        ) { task, approver ->
            local(task, approver).withToolPrerequisite { if (authorized) null else "source changed" }
        }
        val id = runtime.submit("parent", "worker", "read")
        val run = runtime.tasks.value.single().runId
        val row = requireNotNull(runtime.await(id, run))
        assertTrue(effects.isEmpty())
        assertEquals("AUTO_APPROVED", row.attempts.single().decisions.single().outcome)
        val call = saved.single().messages.last().parts.filterIsInstance<ToolPart>().single()
        assertEquals(ToolState.OUTPUT_DENIED, call.state)
        assertEquals("source changed", call.errorText)
        assertNull(call.output)
    }

    @Test fun parentCannotApproveIfAnAdapterChangedTheLocalInvocationOnDisplay() = runTest {
        val local = backend(listOf("site/a"))
        val runtime = TaskRuntime(this, store) { task, approver ->
            ChatBackend { messages ->
                local(task, approver).stream(messages).map { event ->
                    if (event is ChatEvent.ToolInputAvailable) event.copy(input = """{"url":"site/b"}""") else event
                }
            }
        }
        val id = runtime.submit("parent", "worker", "read")
        val handle = runtime.waiting("call0")
        assertFalse(runtime.decideFromParent(handle, true) { true })
        assertTrue(runtime.decideFromParent(handle, false) { true })
        runtime.await(id, handle.runId)
        assertTrue(effects.isEmpty())
    }

    @Test fun staleCardCannotApproveChangedArgumentsEvenWithMatchingCallAndRunIds() = runTest {
        val runtime = TaskRuntime(this, store, backend = backend(listOf("site/a")))
        val id = runtime.submit("parent", "worker", "read")
        val live = runtime.waiting("call0")
        val task = runtime.tasks.value.single()
        val message = task.messages.last()
        val part = message.parts.filterIsInstance<ToolPart>().single()
        for (stale in listOf(part.copy(input = """{"url":"site/b"}"""), part.copy(location = "site/b"),
            part.copy(name = "another"), part.copy(source = "other"))) {
            val old = task.copy(messages = task.messages.dropLast(1) + message.copy(parts = listOf(stale)))
            val handle = requireNotNull(old.interactionFor("parent"))
            assertFalse(runtime.decideFromParent(handle, true) { true })
            assertFalse(runtime.approveForRun(handle, "site", 1, ::scope))
            assertTrue(effects.isEmpty())
        }
        assertTrue(runtime.decideFromParent(live, true) { true })
        runtime.await(id, live.runId)
        assertEquals(listOf("site/a"), effects)
    }

    @Test fun automaticPolicyCannotGrantWrites() = runTest {
        val runtime = TaskRuntime(this, store, policy = reviewedTaskPolicy({ TaskPolicy() }) { _, _ -> ReadReview.AUTOMATIC },
            backend = backend(listOf("site/a"), category = ToolCategory.EDIT))
        val id = runtime.submit("parent", "worker", "edit")
        val a = runtime.waiting("call0")
        assertTrue(runtime.decideFromParent(a, false) { true })
        runtime.await(id, a.runId)
        assertTrue(effects.isEmpty())
    }

    @Test fun staleOrForeignMemberNeverApprovesItsWaitingSibling() = runTest {
        val runtime = TaskRuntime(this, store, maxConcurrent = 3,
            policy = reviewedTaskPolicy({ TaskPolicy() }) { _, _ -> ReadReview.GROUP },
            backend = backend(listOf("site/a")))
        for (owner in listOf("parent", "parent", "other")) runtime.submit(owner, "worker", "read")
        val rows = runtime.tasks.first { all -> all.size == 3 && all.all { row ->
            row.approvalId != null && row.messages.last().parts.filterIsInstance<ToolPart>()
                .any { it.state == ToolState.APPROVAL_REQUESTED }
        } }
        val group = rows.map { requireNotNull(it.interactionFor(it.conversationId)) }
        val message = rows.first().messages.last()
        val modified = message.parts.filterIsInstance<ToolPart>().single().copy(location = "site/old")
        val stale = rows.first().copy(messages = rows.first().messages.dropLast(1) + message.copy(parts = listOf(modified)))
        assertFalse(runtime.approveGroup(listOf(requireNotNull(stale.interactionFor("parent")), group[1])) { true })
        assertTrue(effects.isEmpty())
        assertFalse(runtime.approveGroup(listOf(group[0], group[2])) { true })
        assertTrue(runtime.decideFromParent(group[1], false) { true })
        assertFalse(runtime.approveGroup(group.take(2)) { true })
        assertTrue(runtime.decideFromParent(group[0], false) { true })
        assertTrue(runtime.decideFromParent(group[2], false) { true })
        rows.forEach { runtime.await(it.id, it.runId) }
        assertTrue(effects.isEmpty())
    }

    @Test fun batchChecksEveryPendingReadBeforeAndAfterOneCheckpoint() = runTest {
        var revoke = true
        val disk = object : TaskStore by store {
            override suspend fun save(tasks: List<AgentTask>) {
                store.save(tasks)
                if (revoke && tasks.any { it.attempts.lastOrNull()?.decisions?.lastOrNull()?.outcome == "GROUP_APPROVED" }) {
                    assertEquals(2, tasks.count { it.attempts.last().decisions.last().outcome == "GROUP_APPROVED" })
                    authorized = false
                }
            }
        }
        val runtime = TaskRuntime(this, disk, policy = reviewedTaskPolicy({ TaskPolicy() }) { _, _ ->
            if (authorized) ReadReview.GROUP else ReadReview.INDIVIDUAL
        }, backend = backend(listOf("site/a")))
        repeat(2) { runtime.submit("parent", "worker", "read $it") }
        val rows = runtime.tasks.first { all -> all.size == 2 && all.all { row ->
            row.approvalId != null && row.messages.last().parts.filterIsInstance<ToolPart>()
                .any { it.state == ToolState.APPROVAL_REQUESTED }
        } }
        val group = rows.map { requireNotNull(it.interactionFor("parent")) }
        assertFalse(runtime.approveGroup(listOf(group.first(), group.first())) { true })
        assertFalse(runtime.approveGroup(group) { it.id == rows.first().id })
        assertFalse(runtime.approveGroup(group) { true })
        assertFalse(authorized)
        assertEquals(rows, saved)
        assertTrue(effects.isEmpty())
        authorized = true
        revoke = false
        assertTrue(runtime.approveGroup(group) { true })
        assertFalse(runtime.approveGroup(group) { true })
        rows.forEach { assertEquals("GROUP_APPROVED", runtime.await(it.id, it.runId)!!.attempts.single().decisions.single().outcome) }
        assertEquals(2, effects.size)
    }

    @Test fun approveOnceReusesOnlyTheBoundedRunAndKeepsReceipts() = runTest {
        val runtime = TaskRuntime(this, store, backend = backend(listOf("site/a", "site/b", "site/c", "site/d")))
        val id = runtime.submit("parent", "worker", "read")
        val initial = runtime.waiting("call0")
        assertFalse(runtime.approveForRun(initial, "other", 2, ::scope))
        assertTrue(runtime.approveForRun(initial, "site", 2, ::scope))
        assertFalse(runtime.approveForRun(initial, "site", 2, ::scope))
        val last = runtime.waiting("call3")
        assertTrue(runtime.approvalScopes.value.isEmpty())
        assertTrue(runtime.decideFromParent(last, false) { true })
        val task = requireNotNull(runtime.await(id, initial.runId))
        assertEquals(listOf("site/a", "site/b", "site/c"), effects)
        assertEquals(listOf("APPROVED_SCOPE", "AUTO_APPROVED", "AUTO_APPROVED", "DENIED"),
            task.attempts.single().decisions.map { it.outcome })
        assertEquals(AgentTaskStatus.COMPLETED, task.status)
    }

    @Test fun differentScopeAndExplicitRevocationPromptAgain() = runTest {
        for (revoke in listOf(false, true)) {
            saved = emptyList()
            val pause = CompletableDeferred<Unit>()
            val runtime = TaskRuntime(this, store, backend = backend(listOf("site/a", if (revoke) "site/b" else "other/b"), pause))
            val id = runtime.submit("parent", "worker", "read")
            val initial = runtime.waiting("call0")
            assertTrue(runtime.approveForRun(initial, "site", 2, ::scope))
            assertFalse(runtime.revokeApprovalScope(id, "stale"))
            if (revoke) assertTrue(runtime.revokeApprovalScope(id, initial.runId))
            pause.complete(Unit)
            val next = runtime.waiting("call1")
            assertTrue(runtime.decideFromParent(next, false) { true })
            runtime.await(id, initial.runId)
        }
        assertEquals(listOf("site/a", "site/a"), effects)
    }

    @Test fun revocationDuringAutomaticCommitPreventsExecution() = runTest {
        revokeOnAutoSave = true
        val runtime = TaskRuntime(this, store, backend = backend(listOf("site/a", "site/b")))
        val id = runtime.submit("parent", "worker", "read")
        val request = runtime.waiting("call0")
        assertTrue(runtime.approveForRun(request, "site", 1, ::scope))
        val end = requireNotNull(runtime.await(id, request.runId))
        assertEquals(listOf("site/a"), effects)
        assertEquals("EXPIRED", end.attempts.single().decisions.last().outcome)
        assertEquals(AgentTaskStatus.FAILED, end.status)
    }

    @Test fun followUpCannotReuseConsentAndNormalApprovalIsOneShot() = runTest {
        val runtime = TaskRuntime(this, store, backend = backend(listOf("site/a", "site/b")))
        val id = runtime.submit("parent", "worker", "first")
        val initial = runtime.waiting("call0")
        assertTrue(runtime.approveForRun(initial, "site", 2, ::scope))
        runtime.await(id, initial.runId)
        testScheduler.runCurrent()
        assertTrue(runtime.approvalScopes.value.isEmpty())
        assertTrue(runtime.followUp(id, initial.runId, "continue"))
        val next = runtime.waiting("call0")
        assertNotEquals(initial.runId, next.runId)
        assertFalse(runtime.approveForRun(initial, "site", 2, ::scope))
        assertTrue(runtime.decideFromParent(next, true) { true })
        val last = runtime.waiting("call1")
        assertTrue(runtime.decideFromParent(last, false) { true })
        runtime.await(id, next.runId)
        assertEquals(listOf("site/a", "site/b", "site/a"), effects)
    }

    @Test fun processRestoreHasReceiptsButNoLiveScope() = runTest {
        val pause = CompletableDeferred<Unit>()
        val runtime = TaskRuntime(backgroundScope, store, backend = backend(listOf("site/a", "site/b"), pause))
        val id = runtime.submit("parent", "worker", "first")
        val request = runtime.waiting("call0")
        assertTrue(runtime.approveForRun(request, "site", 2, ::scope))
        testScheduler.runCurrent()
        val checkpoint = saved
        assertEquals("APPROVED_SCOPE", checkpoint.single().attempts.single().decisions.single().outcome)
        val restored = TaskRuntime(this, object : TaskStore {
            override suspend fun load() = checkpoint
            override suspend fun save(tasks: List<AgentTask>) = Unit
        }, backend = backend(listOf("site/b")))
        restored.restore()
        assertTrue(restored.approvalScopes.value.isEmpty())
        assertEquals(AgentTaskStatus.INTERRUPTED, restored.tasks.value.single().status)
        assertFalse(restored.approveForRun(request, "site", 2, ::scope))
        runtime.cancel(id, request.runId)
    }

    @Test fun parallelCallsShareOneAllowanceAndCannotConsumeItTwice() = runTest {
        val runtime = TaskRuntime(this, store) { _, approver ->
            ChatBackend { channelFlow {
                flow { runTool(listOf(tool()), approver, "call0", "fetch", """{"url":"site/a"}""") }.collect { send(it) }
                for (i in 1..2) launch {
                    flow { runTool(listOf(tool()), approver, "call$i", "fetch", """{"url":"site/$i"}""") }.collect { send(it) }
                }
            } }
        }
        val id = runtime.submit("parent", "worker", "parallel")
        val initial = runtime.waiting("call0")
        assertTrue(runtime.approveForRun(initial, "site", 1, ::scope))
        val blocked = runtime.tasks.first { it.single().approvalId in setOf("call1", "call2") }.single()
        val waiting = requireNotNull(blocked.interactionFor("parent"))
        assertTrue(runtime.decideFromParent(waiting, false) { true })
        val task = requireNotNull(runtime.await(id, initial.runId))
        assertEquals(2, effects.size)
        assertEquals(1, task.attempts.single().decisions.count { it.outcome == "AUTO_APPROVED" })
    }

    @Test fun writeIsNeverEligibleEvenWithPermissiveHostPredicate() = runTest {
        val runtime = TaskRuntime(this, store, backend = backend(listOf("site/a"), category = ToolCategory.EDIT))
        val id = runtime.submit("parent", "worker", "write")
        val request = runtime.waiting("call0")
        assertFalse(runtime.approveForRun(request, "site", 2, ::scope))
        assertTrue(runtime.decideFromParent(request, false) { true })
        runtime.await(id, request.runId)
        assertTrue(effects.isEmpty())
    }
}
