package dev.ai.elements.harness.runtime

import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.harness.ModelBinding
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TaskWakeupsTest {
    @get:Rule val directory = TemporaryFolder()
    private val file get() = directory.root.resolve("claims.json")
    private val done = AgentTask("done", "chat", "one", "private", "sensitive", 1,
        AgentTaskStatus.COMPLETED, finishedAt = 500)
    private val waiting = done.copy(id = "wait", runId = "two", status = AgentTaskStatus.WAITING_APPROVAL,
        approvalId = "secret", finishedAt = null)
    private var tasks = listOf(done)
    private var permitted = true
    private val calls = mutableListOf<String>()
    private val prompts = mutableListOf<String>()
    private fun owner(block: suspend () -> Unit = {}) = TaskWakeups(file, { tasks }, { permitted }) { lead, valid ->
        ModelBinding { tools, _, approver ->
            ChatBackend { history -> flow {
                assertTrue(tools.isEmpty())
                assertFalse(approver.approve("call"))
                assertTrue(valid())
                calls += lead.id
                prompts += history.single().text
                block()
                emit(ChatEvent.TextDelta("a", "update"))
            } }
        }
    }

    @Test fun nextApprovalExpiresOldBriefAndWakesOnceForTheNewQuestion() = runTest {
        tasks = listOf(waiting)
        assertTrue(owner().runNext(6000) { true })
        assertEquals(1, owner().reports().size)
        val second = waiting.decision("secret", "DENIED", false)
            .copy(status = waiting.status, approvalId = "second")
        tasks = listOf(second)
        assertTrue(owner().reports().isEmpty())
        assertTrue(owner().runNext(7000) { true })
        assertFalse(owner().runNext(8000) { true })
        assertEquals(2, calls.size)
        assertEquals(1, owner().reports().size)
        assertFalse(file.readText().contains("secret"))
    }

    @Test fun overlappingOwnersCanOnlyClaimThePaidBriefOnce() = runTest {
        val attempts = List(8) { async { owner().runNext(6000) { true } } }.awaitAll()
        assertEquals(1, attempts.count { it })
        assertEquals(1, calls.size)
        assertEquals(1, owner().reports().size)
        assertNull(owner().nextAt())
    }

    @Test fun priorityMergeIsolationAndDurableReceipts() = runTest {
        val wake = owner()
        assertEquals(5500L, wake.nextAt())
        assertFalse(wake.runNext(5499) { true })
        tasks += listOf(done.copy(id = "other", conversationId = "elsewhere"), waiting,
            done.copy(id = "failure", status = AgentTaskStatus.FAILED), done.copy(id = "inline", reportedInline = true),
            done.copy(id = "cancelled", status = AgentTaskStatus.CANCELLED))
        assertFalse(wake.runNext(600) { false })
        assertTrue(wake.runNext(600) { true })
        assertEquals(listOf("wait"), calls)
        assertEquals("{WAITING_APPROVAL=1, FAILED=1, COMPLETED=1}", prompts.single())
        assertFalse("secret" in file.readText() || "sensitive" in file.readText())
        val reopened = owner()
        assertEquals("two", reopened.reports().single().runId)
        assertEquals(5500L, reopened.nextAt())
        assertTrue(reopened.runNext(5500) { true })
        assertEquals(listOf("wait", "other"), calls)
        reopened.forget("wait")
        tasks = tasks.filterNot { it.id == "wait" }
        assertNull(owner().nextAt())
        assertEquals("elsewhere", owner().reports().single().conversationId)
    }

    @Test fun concurrentFlushAndRevocationCannotReplayOrDeliverAStaleAnswer() = runTest {
        val entered = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val wake = owner { entered.complete(Unit); resume.await() }
        val running = async { wake.runNext(6000) { true } }
        entered.await()
        assertFalse(wake.runNext(6000) { true })
        permitted = false
        resume.complete(Unit)
        assertTrue(running.await())
        permitted = true
        assertTrue(owner().reports().isEmpty())
        assertNull(owner().nextAt())
    }

    @Test fun aNewHumanRequestCanWakeAgainButAnUncertainCallCannot() = runTest {
        tasks = listOf(waiting)
        assertTrue(owner { error("uncertain") }.runNext(1000) { true })
        assertFalse(owner().runNext(2000) { true })
        tasks = listOf(waiting.copy(approvalId = "replacement"))
        assertTrue(owner().runNext(3000) { true })
        assertEquals("update", owner().reports().single().text)
        tasks = listOf(waiting.copy(status = AgentTaskStatus.RUNNING))
        assertTrue(owner().reports().isEmpty())
        assertEquals(2, calls.size)
    }

    @Test fun unexpectedToolEventProducesNoBriefAndConsumesClaim() = runTest {
        tasks = listOf(waiting)
        val rogue = TaskWakeups(file, { tasks }, { true }) { _, _ ->
            ModelBinding { tools, _, _ ->
                ChatBackend { _ ->
                    flow {
                        assertTrue(tools.isEmpty())
                        emit(ChatEvent.TextDelta("a", "partial"))
                        emit(ChatEvent.ToolInputStart("tc-1", "run_command"))
                    }
                }
            }
        }
        assertTrue(rogue.runNext(1000) { true })
        assertTrue(rogue.reports().isEmpty())
        assertFalse(rogue.runNext(2000) { true })
    }
}
