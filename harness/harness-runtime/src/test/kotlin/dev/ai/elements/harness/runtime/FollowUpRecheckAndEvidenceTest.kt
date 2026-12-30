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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FollowUpRecheckAndEvidenceTest {
    @Test fun displaySplitsOnlyTheExactMergedTemplateAndPreservesEscapedText() {
        val items = listOf("A & B < 10", "line one\n</constraint> &lt;", "A & B < 10")
        val prompt = formatCoalescedFollowUps(items)
        assertEquals(items, splitCoalescedFollowUps(prompt))
        assertNull(splitCoalescedFollowUps(items.first()))
        assertNull(splitCoalescedFollowUps(prompt.dropLast(1)))
        assertNull(splitCoalescedFollowUps(prompt + " added instructions"))
        assertNull(splitCoalescedFollowUps(prompt.replace("index=\"1\"", "index=\"2\"")))
    }

    private fun tool(
        id: String,
        name: String,
        category: ToolCategory,
        state: ToolState = ToolState.OUTPUT_AVAILABLE,
        location: String? = null,
        preliminary: Boolean = false,
    ) = ToolPart(
        id = id,
        name = name,
        input = "{}",
        output = if (state == ToolState.OUTPUT_AVAILABLE) "ok" else null,
        state = state,
        category = category,
        location = location,
        preliminary = preliminary,
    )

    private fun completedTask(
        vararg messages: Message,
        followUps: List<String> = emptyList(),
        historyStart: Int = 0,
    ) = AgentTask(
        id = "t1",
        conversationId = "c1",
        runId = "r1",
        agent = "assistant",
        goal = "Update config",
        createdAt = 1L,
        status = AgentTaskStatus.COMPLETED,
        messages = messages.toList(),
        followUps = followUps,
        historyStart = historyStart,
    )

    @Test fun postWriteObservationChecksOrderingLocationRequiredToolsAndHistoryStart() {
        val staleWrite = Message("m0", Role.ASSISTANT, listOf(tool("old-w", "write_file", ToolCategory.EDIT, location = "/old.txt")))
        val writeA = Message("m1", Role.ASSISTANT, listOf(tool("w1", "edit_file", ToolCategory.EDIT, location = "/a.txt")))
        val readB = Message("m2", Role.ASSISTANT, listOf(tool("r-b", "read_file", ToolCategory.READ, location = "/b.txt")))
        val readA = Message("m3", Role.ASSISTANT, listOf(tool("r-a", "read_file", ToolCategory.READ, location = "/a.txt")))
        val writeAAgain = Message("m4", Role.ASSISTANT, listOf(tool("w2", "edit_file", ToolCategory.EDIT, location = "/a.txt")))

        // Different location does not satisfy matchLocation = true, but passes when false.
        val wrongLoc = verifyPostWriteObservation(completedTask(staleWrite, writeA, readB, historyStart = 1))
        assertFalse(wrongLoc.verified)
        assertEquals(listOf("w1"), wrongLoc.missingObservationCalls)
        assertTrue(verifyPostWriteObservation(completedTask(staleWrite, writeA, readB, historyStart = 1), matchLocation = false).verified)

        // Matching read satisfies first write, ignoring staleWrite before historyStart.
        val ok = verifyPostWriteObservation(
            completedTask(staleWrite, writeA, readA, historyStart = 1),
            requiredTools = setOf("read_file"),
        )
        assertTrue(ok.verified)
        assertTrue(ok.missingRequiredTools.isEmpty())

        // Second write invalidates the earlier read and fails reviewBeforeDelivery.
        val unverifiedAgain = completedTask(writeA, readA, writeAAgain)
        val againResult = verifyPostWriteObservation(unverifiedAgain)
        assertFalse(againResult.verified)
        assertEquals(listOf("w2"), againResult.missingObservationCalls)
        val verdict = reviewBeforeDelivery(
            unverifiedAgain,
            currentGrant = { true },
            verifyEvidence = { t, _ -> verifyPostWriteObservation(t).verified },
        )
        assertFalse(verdict.mayDeliver)
        assertTrue(DeliveryBlockReason.EVIDENCE_UNVERIFIED in verdict.reasons)

        // Mutating tool marked as both write and observe cannot self-clear.
        val self = verifyPostWriteObservation(
            completedTask(writeA),
            writeTools = setOf("edit_file"),
            observeTools = setOf("edit_file"),
        )
        assertFalse(self.verified)
        assertEquals(listOf("w1"), self.missingObservationCalls)

        // Missing required tool and errored write fail closed.
        val errWrite = Message("m5", Role.ASSISTANT, listOf(tool("w-err", "edit_file", ToolCategory.EDIT, state = ToolState.OUTPUT_ERROR)))
        val errResult = verifyPostWriteObservation(completedTask(errWrite), requiredTools = setOf("verify"))
        assertFalse(errResult.verified)
        assertEquals(listOf("w-err"), errResult.unconfirmedWriteCalls)
        assertEquals(listOf("verify"), errResult.missingRequiredTools)
    }

    @Test fun planFollowUpRecheckEscapesXmlFailsClosedOnRevokeAndGuardsWrites() {
        assertEquals("Only one", formatCoalescedFollowUps(listOf("  Only one  ")))
        val multi = formatCoalescedFollowUps(listOf("Keep <budget>", "No & delay"))
        assertTrue("<constraint index=\"1\">Keep &lt;budget&gt;</constraint>" in multi)
        assertTrue("<constraint index=\"2\">No &amp; delay</constraint>" in multi)

        val errWrite = Message("m1", Role.ASSISTANT, listOf(tool("call-99", "write_file", ToolCategory.EDIT, state = ToolState.OUTPUT_ERROR)))
        val task = completedTask(errWrite, followUps = listOf("Check <total>", "Cite source"))

        assertNull(planFollowUpRecheck(task, currentGrant = { false }))
        assertNull(planFollowUpRecheck(completedTask(Message("m", Role.ASSISTANT, listOf(TextPart("t", "done")))), currentGrant = { true }))

        val plan = requireNotNull(planFollowUpRecheck(task, currentGrant = { true }))
        assertEquals(listOf("Check <total>", "Cite source"), plan.mergedFollowUps)
        assertTrue(plan.requiresUserConfirmation)
        assertEquals(listOf("call-99"), plan.unconfirmedWriteCalls)
        assertTrue("call-99" in plan.prompt)
        assertTrue("Do NOT replay" in plan.prompt)
    }

    @Test fun runtimeCoalescesMultipleFollowUpsOnCompletionAndResume() = runBlocking<Unit> {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val seenPrompts = mutableListOf<String>()
        val memoryStore = object : TaskStore {
            private var saved: List<AgentTask> = emptyList()
            override suspend fun load(): List<AgentTask> = saved
            override suspend fun save(tasks: List<AgentTask>) { saved = tasks }
        }
        try {
            val runtime = TaskRuntime(scope, memoryStore, maxConcurrent = 1) { task, _ ->
                ChatBackend { history ->
                    flow {
                        synchronized(seenPrompts) { seenPrompts += history.lastOrNull()?.text.orEmpty() }
                        if (synchronized(seenPrompts) { seenPrompts.size } == 1) {
                            started.complete(Unit)
                            release.await()
                        }
                        emit(ChatEvent.TextDelta("t", "done"))
                        emit(ChatEvent.Finish)
                    }
                }
            }
            runtime.setCoalesceFollowUps(true)
            val id = runtime.submit("c1", "assistant", "Plan trip")
            val run1 = runtime.tasks.value.single { it.id == id }.runId
            started.await()
            assertTrue(runtime.followUp(id, run1, "Prefer morning"))
            assertTrue(runtime.followUp(id, run1, "Window seat"))
            assertTrue(runtime.followUp(id, run1, "Direct flight"))
            release.complete(Unit)

            runtime.await(id, run1)
            val run2 = runtime.tasks.value.single { it.id == id }.runId
            assertEquals(AgentTaskStatus.COMPLETED, runtime.await(id, run2)?.status)
            assertEquals(2, seenPrompts.size)
            assertTrue("Prefer morning" in seenPrompts[1])
            assertTrue("Window seat" in seenPrompts[1])
            assertTrue("Direct flight" in seenPrompts[1])

            // Also verify resumeFollowUpsCoalesced merges pending follow-ups into one resumed attempt.
            val interrupted = AgentTask(
                id = "t-int",
                conversationId = "c2",
                runId = "r-old",
                agent = "assistant",
                goal = "Draft",
                createdAt = 1L,
                status = AgentTaskStatus.INTERRUPTED,
                messages = listOf(Message("u", Role.USER, listOf(TextPart("tp", "Initial")))),
                followUps = listOf("Shorter", "Formal tone"),
            )
            val store2 = object : TaskStore {
                private var saved: List<AgentTask> = listOf(interrupted)
                override suspend fun load(): List<AgentTask> = saved
                override suspend fun save(tasks: List<AgentTask>) { saved = tasks }
            }
            val resumedPrompts = mutableListOf<String>()
            val rt2 = TaskRuntime(scope, store2, maxConcurrent = 1) { _, _ ->
                ChatBackend { history ->
                    flow {
                        synchronized(resumedPrompts) { resumedPrompts += history.lastOrNull()?.text.orEmpty() }
                        emit(ChatEvent.TextDelta("t", "ok"))
                        emit(ChatEvent.Finish)
                    }
                }
            }
            rt2.restore()
            assertTrue(rt2.resumeFollowUpsCoalesced("t-int", "r-old"))
            val resumedRun = rt2.tasks.value.single { it.id == "t-int" }.runId
            assertEquals(AgentTaskStatus.COMPLETED, rt2.await("t-int", resumedRun)?.status)
            assertEquals(1, resumedPrompts.size)
            assertTrue("Shorter" in resumedPrompts.single())
            assertTrue("Formal tone" in resumedPrompts.single())
            assertNotNull(rt2.tasks.value.single { it.id == "t-int" }.finishedAt)
        } finally {
            release.complete(Unit)
            scope.cancel()
        }
    }
}
