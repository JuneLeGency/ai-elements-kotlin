package dev.ai.elements.harness.runtime

import dev.ai.elements.core.agent.AgentTool
import dev.ai.elements.core.agent.runTool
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
