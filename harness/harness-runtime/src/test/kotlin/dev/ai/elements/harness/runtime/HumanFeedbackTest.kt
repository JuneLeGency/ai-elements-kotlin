package dev.ai.elements.harness.runtime

import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.chat.InputRequest
import dev.ai.elements.core.chat.InputResponse
import dev.ai.elements.core.chat.ToolDecision
import dev.ai.elements.core.model.DataPart
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.TextPart
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HumanFeedbackTest {
    private class Store : TaskStore {
        var saved = emptyList<AgentTask>()
        override suspend fun load() = saved
        override suspend fun save(tasks: List<AgentTask>) { saved = tasks }
    }

    private val prompt = Message("u", Role.USER, listOf(TextPart("p", "status?")))
    private suspend fun context(router: TaskRouter, full: Boolean = false, allow: Boolean = true): String {
        var observed = ""
        val main = ChatBackend { messages ->
            val part = messages.single().parts.filterIsInstance<DataPart>().singleOrNull()
            if (part != null) {
                assertEquals(DataPart.MODEL_CONTEXT, part.name)
                observed = part.data.toString()
            }
            flowOf(ChatEvent.Finish)
        }
        val bound = if (full) router.withTaskContext("parent", main) { allow }
            else router.withHumanFeedback("parent", main) { allow }
        bound.stream(listOf(prompt)).toList()
        assertEquals(1, prompt.parts.size)
        return observed
    }

    @Test fun humanAnswersWakeOnlyTheMatchingRunAndTheParentSeesReceipts() = runTest {
        val store = Store()
        val finish = CompletableDeferred<Unit>()
        var requests = 0
        val runtime = TaskRuntime(this, store) { _, approver ->
            ChatBackend { flow {
                requests++
                val answer = approver.input(InputRequest("private-id", "private question"))
                assertEquals(InputResponse.Accept(buildJsonObject { put("value", "private answer") }), answer)
                assertFalse(approver.decide("private-call").approved)
                finish.await()
                emit(ChatEvent.TextDelta("answer", "private result"))
            } }
        }
        val router = TaskRouter(runtime)
        val views = mutableListOf<List<TaskHumanFeedback>>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            router.humanFeedback("parent") { it.agent == "worker" }.toList(views)
        }
        val pending = async { router.dispatch("parent", "worker", "private goal", 30_000) }
        runCurrent()
        assertTrue(pending.isCompleted)
        val task = pending.await()
        assertEquals(AgentTaskStatus.WAITING_INPUT, views.last().single().status)
        assertTrue("WAITING_INPUT" in context(router))
        assertTrue("private" !in context(router))
        val response = InputResponse.Accept(buildJsonObject { put("value", "private answer") })
        assertFalse(runtime.answer(task.id, "stale", "private-id", response))
        assertFalse(runtime.answer(task.id, task.runId, "wrong", response))
        assertTrue(runtime.answer(task.id, task.runId, "private-id", response))
        assertFalse(runtime.answer(task.id, task.runId, "private-id", response))
        runCurrent()
        val next = views.last().single()
        assertEquals(AgentTaskStatus.WAITING_APPROVAL, next.status)
        assertEquals("INPUT_ACCEPTED", next.lastDecision)
        assertEquals(1, next.decisionCount)
        assertTrue("INPUT_ACCEPTED" in context(router, full = true))
        assertTrue(runtime.decide(task.id, task.runId, "private-call", ToolDecision(false, "private reason")))
        runCurrent()
        assertEquals("DENIED", views.last().single().lastDecision)
        assertEquals(2, views.last().single().decisionCount)
        assertTrue("private" !in views.toString())
        assertTrue("DENIED" in context(router))
        assertEquals("", context(router, allow = false))
        finish.complete(Unit)
        runCurrent()
        assertEquals(AgentTaskStatus.COMPLETED, views.last().single().status)
        val reopened = TaskRuntime(this, store) { _, _ -> error("no replay") }
        reopened.restore()
        val result = context(TaskRouter(reopened))
        assertTrue("DENIED" in result && "private" !in result && task.runId in result)
        assertEquals(1, requests)
    }

    @Test fun parentFormBindsTheDisplayedQuestionAndSchemaIncludingWhenTheIdIsReused() = runTest {
        val input = InputRequest("same", "Choose a source", buildJsonObject { put("type", "object") }, source = "owner")
        var replies = 0
        val runtime = TaskRuntime(this, Store()) { _, approver ->
            ChatBackend { flow {
                approver.input(input)
                replies++
                emit(ChatEvent.TextDelta("a", "done"))
            } }
        }
        val task = TaskRouter(runtime).dispatch("parent", "worker", "compare", 1000)
        for (old in listOf(input.copy(message = "Choose another source"), input.copy(schema = null),
            input.copy(source = "another"), input.copy(url = "https://example.org/other"))) {
            val stale = requireNotNull(task.copy(input = old).interactionFor("parent"))
            assertFalse(runtime.answerFromParent(stale, InputResponse.Accept()) { true })
            assertEquals(0, replies)
        }
        val current = requireNotNull(task.interactionFor("parent"))
        assertTrue(runtime.answerFromParent(current, InputResponse.Decline) { true })
        runtime.await(task.id, task.runId)
        assertEquals(1, replies)
    }

    @Test fun sameIdInTwoChildrenAndAcrossRequestKindsNeverCrosses() = runTest {
        val store = Store()
        val runtime = TaskRuntime(this, store, maxConcurrent = 2) { _, approver ->
            ChatBackend { flow {
                val answer = approver.input(InputRequest("shared", "Which option?"))
                if (answer is InputResponse.Accept) approver.approve("shared")
                emit(ChatEvent.TextDelta("a", "done"))
            } }
        }
        val router = TaskRouter(runtime)
        val one = router.dispatch("parent", "worker", "one", 2000)
        val two = router.dispatch("parent", "worker", "two", 2000)
        assertNull(one.interactionFor("other"))
        val input = requireNotNull(one.interactionFor("parent"))
        assertFalse(runtime.answerFromParent(input, InputResponse.Accept()) { false })
        assertTrue(runtime.answerFromParent(input, InputResponse.Accept()) { true })
        runCurrent()
        val approval = requireNotNull(runtime.tasks.value.single { it.id == one.id }.interactionFor("parent"))
        assertEquals(1, approval.revision)
        assertFalse(runtime.decideFromParent(input, true) { true })
        assertFalse(runtime.answerFromParent(approval, InputResponse.Accept()) { true })
        val chat = async { runtime.decideFromParent(approval, true) { true } }
        val detail = async { runtime.decide(one.id, one.runId, "shared", ToolDecision(false)) }
        assertNotEquals(chat.await(), detail.await())
        runCurrent()
        assertEquals(2, runtime.tasks.value.single { it.id == one.id }.attempts.last().decisions.size)
        assertEquals(AgentTaskStatus.WAITING_INPUT, runtime.tasks.value.single { it.id == two.id }.status)
        val other = requireNotNull(two.interactionFor("parent"))
        assertTrue(runtime.answerFromParent(other, InputResponse.Decline) { true })
        runCurrent()
        assertFalse(runtime.answerFromParent(other, InputResponse.Accept()) { true })
        assertTrue(runtime.tasks.value.all { it.status == AgentTaskStatus.COMPLETED })
    }

    @Test fun parentChangesDuringCommitCannotAuthorizeOrPublishAnApproval() = runTest {
        var current = true
        var writes = 0
        val store = object : TaskStore {
            override suspend fun load() = emptyList<AgentTask>()
            override suspend fun save(tasks: List<AgentTask>) {
                if (tasks.single().attempts.last().decisions.lastOrNull()?.outcome == "APPROVED") current = false
            }
        }
        val runtime = TaskRuntime(this, store) { _, approver ->
            ChatBackend { flow {
                if (approver.approve("call")) writes++
                emit(ChatEvent.Finish)
            } }
        }
        val router = TaskRouter(runtime)
        val task = router.dispatch("parent", "worker", "run", 2000)
        assertFalse(runtime.decideFromParent(requireNotNull(task.interactionFor("parent")), true) { current })
        runCurrent()
        assertEquals(0, writes)
        assertEquals("EXPIRED", runtime.tasks.value.single().attempts.last().decisions.single().outcome)
        assertFalse("APPROVED" in context(router))
    }

    @Test fun successiveApprovalsHaveIndependentNotificationsAndRecycledIdsAreRejected() = runTest {
        val runtime = TaskRuntime(this, Store()) { _, approver ->
            ChatBackend { flow {
                assertFalse(approver.approve("shared"))
                assertFalse(approver.approve("shared")) // Rejected without asking the user again.
                assertFalse(approver.approve("next"))
                emit(ChatEvent.TextDelta("a", "done"))
            } }
        }
        val first = TaskRouter(runtime).dispatch("parent", "local", "two requests", 2000)
        val handle = requireNotNull(first.interactionFor("parent"))
        val notice = first.deliveryFor(DeliveryChannel.REQUIRE_ATTENTION)
        assertTrue(runtime.decideFromParent(handle, false) { true })
        val second = runtime.tasks.first { rows ->
            rows.single().interactionFor("parent")?.revision == 1
        }.single()
        assertEquals(first.runId, second.runId)
        assertEquals("next", second.approvalId)
        assertFalse(notice.matches(second))
        assertTrue(notice.key != second.deliveryFor(DeliveryChannel.REQUIRE_ATTENTION).key)
        assertFalse(runtime.decideFromParent(handle, true) { true })
        assertTrue(runtime.decideFromParent(requireNotNull(second.interactionFor("parent")), false) { true })
        assertEquals(AgentTaskStatus.COMPLETED, runtime.await(second.id, second.runId)?.status)
    }

    @Test fun restoringAnInterruptedWorkerDoesNotRecoverLiveConsent() = runTest {
        val store = Store()
        val runtime = TaskRuntime(this, store) { _, approver ->
            ChatBackend { flow { approver.approve("call"); emit(ChatEvent.Finish) } }
        }
        val first = TaskRouter(runtime).dispatch("parent", "worker", "one", 2000)
        val request = requireNotNull(first.interactionFor("parent"))
        val recovered = TaskRuntime(this, Store().apply { saved = store.saved }) { _, _ -> error("no replay") }
        recovered.restore()
        assertNull(recovered.tasks.value.single().interactionFor("parent"))
        assertFalse(recovered.decideFromParent(request, true) { true })
        assertTrue(runtime.cancel(first.id, first.runId))
    }

    @Test fun revisionIsOneCheckpointAndOldApprovalCannotAuthorizeTheNewPrompt() = runTest {
        val store = Store()
        val histories = mutableListOf<List<String>>()
        val runtime = TaskRuntime(this, store, policy = { TaskPolicy(allowLocalRestart = true) }) { _, approver ->
            ChatBackend { messages -> flow {
                histories += messages.map { it.text }
                if (approver.approve("reused")) emit(ChatEvent.TextDelta("a", "done"))
            } }
        }
        val old = TaskRouter(runtime).dispatch("parent", "local", "old", 2000)
        val request = requireNotNull(old.interactionFor("parent"))
        assertFalse(runtime.reviseGoal(old.copy(conversationId = "other"), "new") { true })
        assertFalse(runtime.reviseGoal(old, "new") { false })
        assertTrue(runtime.reviseGoal(old, "new") { true })
        runCurrent()
        val next = runtime.tasks.value.single()
        assertEquals(listOf(listOf("old"), listOf("new")), histories)
        assertEquals(old.id, next.id)
        assertNotEquals(old.runId, next.runId)
        assertEquals(AgentTaskStatus.CANCELLED, next.attempts.first().status)
        assertEquals(AgentTaskStatus.WAITING_APPROVAL, next.status)
        assertFalse(runtime.decideFromParent(request, true) { true })
        assertFalse(runtime.reviseGoal(old, "again") { true })
        assertTrue(runtime.decideFromParent(requireNotNull(next.interactionFor("parent")), true) { true })
        runCurrent()
        assertEquals(AgentTaskStatus.COMPLETED, store.saved.single().status)
    }

    @Test fun failedRevisionPreservesWaiterAndCannotBypassAnApprovedAction() = runTest {
        val store = object : TaskStore {
            override suspend fun load() = emptyList<AgentTask>()
            override suspend fun save(tasks: List<AgentTask>) {
                if (tasks.single().goal == "uncommitted") error("disk")
            }
        }
        val release = CompletableDeferred<Unit>()
        val runtime = TaskRuntime(this, store, policy = { TaskPolicy(allowLocalRestart = true) }) { _, approver ->
            ChatBackend { flow {
                assertTrue(approver.approve("write"))
                release.await()
                emit(ChatEvent.TextDelta("a", "done"))
            } }
        }
        val old = TaskRouter(runtime).dispatch("parent", "local", "old", 2000)
        assertTrue(runCatching { runtime.reviseGoal(old, "uncommitted") { true } }.isFailure)
        assertEquals(old, runtime.tasks.value.single())
        runtime.restore()
        assertTrue(runtime.decideFromParent(requireNotNull(old.interactionFor("parent")), true) { true })
        runCurrent()
        assertFalse(runtime.reviseGoal(runtime.tasks.value.single(), "new") { true })
        release.complete(Unit)
        runCurrent()
        assertEquals("old", runtime.tasks.value.single().goal)
    }

    @Test fun goalChangesNeverEraseAmbiguousWritesOrQueuedFollowUps() = runTest {
        val write = dev.ai.elements.core.model.ToolPart("w", "save", dev.ai.elements.core.model.ToolState.OUTPUT_ERROR,
            category = dev.ai.elements.core.model.ToolCategory.EDIT)
        val failedWrite = AgentTask("one", "parent", "a", "local", "old", 1, AgentTaskStatus.COMPLETED,
            messages = listOf(Message("m", Role.ASSISTANT, listOf(write))))
        val store = Store().apply { saved = listOf(failedWrite) }
        val runtime = TaskRuntime(this, store, policy = { TaskPolicy(allowLocalRestart = true) }) { _, approver ->
            ChatBackend { flow { approver.approve("pending"); emit(ChatEvent.TextDelta("answer", "done")) } }
        }
        assertFalse(runtime.reviseGoal(failedWrite, "changed") { true })
        val pending = TaskRouter(runtime).dispatch("parent", "local", "question", 2000)
        assertTrue(runtime.followUp(pending.id, pending.runId, "keep me"))
        assertFalse(runtime.reviseGoal(pending, "new") { true })
        assertEquals(listOf("keep me"), runtime.tasks.value.single { it.id == pending.id }.followUps)
        assertTrue(runtime.cancel(pending.id, pending.runId))
    }

    @Test fun summariesAreScopedFilteredBoundedAndOptIn() = runTest {
        val runtime = TaskRuntime(this, Store()) { task, _ ->
            ChatBackend { flow { emit(ChatEvent.TextDelta("a", task.goal + "-result" + "x".repeat(1500))) } }
        }
        val router = TaskRouter(runtime)
        for (name in listOf("a", "b", "blocked", "foreign")) {
            router.dispatch(if (name == "foreign") "other" else "parent", "local", name, 2000)
        }
        val data = mutableListOf<String>()
        val main = ChatBackend { history ->
            data += history.single().parts.filterIsInstance<DataPart>().single().data.toString()
            flowOf(ChatEvent.Finish)
        }
        router.withCoordinatedContext("parent", main, 3) { it.goal != "blocked" }.stream(listOf(prompt)).toList()
        val board = data.single()
        assertTrue("a-result" in board && "b-result" in board)
        assertFalse("foreign" in board || "blocked" in board)
        assertFalse("x".repeat(601) in board)
        assertEquals(2, Regex("resultTruncated").findAll(board).count())
        assertFalse("Omitted records" in board)
        router.withTaskContext("parent", main) { it.goal != "blocked" }.stream(listOf(prompt)).toList()
        assertEquals(1, Regex("-result").findAll(data.last()).count())
        assertEquals(1, prompt.parts.size)
    }

    @Test fun expiryDuringCommitNeverAnnouncesAProvisionalApproval() = runTest {
        val store = object : TaskStore {
            override suspend fun load() = emptyList<AgentTask>()
            override suspend fun save(tasks: List<AgentTask>) {
                if (tasks.single().attempts.last().decisions.lastOrNull()?.outcome == "APPROVED") delay(200)
            }
        }
        val runtime = TaskRuntime(this, store) { _, approver ->
            ChatBackend { flow {
                assertNull(withTimeoutOrNull(50) { approver.approve("change") })
                emit(ChatEvent.TextDelta("a", "expired"))
            } }
        }
        val router = TaskRouter(runtime)
        val views = mutableListOf<List<TaskHumanFeedback>>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            router.humanFeedback("parent") { true }.toList(views)
        }
        val task = router.dispatch("parent", "worker", "test", 2000)
        assertFalse(runtime.decide(task.id, task.runId, "change", ToolDecision(true)))
        runCurrent()
        assertTrue(views.flatten().none { it.lastDecision == "APPROVED" })
        assertEquals("EXPIRED", views.last().single().lastDecision)
    }

    @Test fun latestTurnDoesNotBorrowPreviousConsentOrAnotherConversation() = runTest {
        val runtime = TaskRuntime(this, Store()) { _, approver ->
            ChatBackend { messages -> flow {
                if (messages.size == 1) approver.approve("same")
                emit(ChatEvent.TextDelta("a", "done"))
            } }
        }
        val router = TaskRouter(runtime)
        val first = router.dispatch("parent", "worker", "one", 2000)
        assertTrue(runtime.decide(first.id, first.runId, "same", ToolDecision(true)))
        runCurrent()
        assertTrue("APPROVED" in context(router))
        assertTrue(runtime.followUp(first.id, first.runId, "next"))
        runCurrent()
        val other = router.dispatch("other", "worker", "other", 2000)
        assertEquals("", context(router))
        assertFalse("APPROVED" in context(router, full = true))
        assertTrue(runtime.cancel(other.id, other.runId))
    }

    @Test fun truncatedGoalIsMarkedWithoutCountingForeignOrExcludedTasks() {
        val tasks = (0..10).map { index ->
            AgentTask("t$index", if (index < 8) "parent" else "other", "r$index", "a",
                "x".repeat(127) + "😀", 1, AgentTaskStatus.RUNNING)
        }
        val history = tasks.withBoard("parent", listOf(prompt), include = { it.id != "t7" })
        val data = (history.single().parts.last() as DataPart).data.jsonObject
        assertFalse("Omitted records" in data.getValue("description").jsonPrimitive.content)
        val rows = Json.parseToJsonElement(data.getValue("value").jsonPrimitive.content).jsonArray
        assertEquals(7, rows.size)
        for (row in rows) {
            assertEquals("true", row.jsonObject.getValue("goalTruncated").jsonPrimitive.content)
            assertEquals("x".repeat(127), row.jsonObject.getValue("goal").jsonPrimitive.content)
        }
    }

    @Test fun aWaitingTaskSurvivesTheBoardLimitAndUnknownOutcomesStayLocal() {
        val tasks = (0..12).map { index ->
            val status = if (index == 0) AgentTaskStatus.WAITING_INPUT else AgentTaskStatus.RUNNING
            val attempt = TaskAttempt("run-$index", status, 1, decisions = listOf(
                TaskDecisionRecord("private-request", if (index == 11) "private-unexpected" else "INPUT_DECLINED", index.toLong())
            ))
            AgentTask("task-$index", "parent", attempt.runId, "private-agent", "private-goal", 1, status,
                attempts = listOf(attempt))
        }
        val history = tasks.withBoard("parent", listOf(prompt), include = { it.id != "task-12" }, humanOnly = true)
        val value = (history.single().parts.last() as DataPart).data.jsonObject.getValue("value").jsonPrimitive.content
        val rows = Json.parseToJsonElement(value).jsonArray
        assertEquals(8, rows.size)
        val description = (history.single().parts.last() as DataPart).data.jsonObject.getValue("description").jsonPrimitive.content
        assertTrue("total awaiting human response in this snapshot: 1 " in description)
        assertTrue("Omitted records: 4 (awaiting human response: 0)" in description)
        assertTrue("Pending breakdown: 1 shown + 0 omitted = 1 total" in description)
        val waiting = tasks.map {
            val attempt = it.currentAttempt().copy(status = AgentTaskStatus.WAITING_INPUT)
            it.copy(status = attempt.status, attempts = listOf(attempt))
        }
        val partial = waiting.withBoard("parent", listOf(prompt), include = { true }, humanOnly = true)
        val summary = (partial.single().parts.last() as DataPart).data.jsonObject.getValue("description").jsonPrimitive.content
        assertTrue("Pending breakdown: 8 shown + 5 omitted = 13 total" in summary)
        assertTrue("0 approvals, 5 input requests" in summary)
        assertTrue("Omitted records: 5 (awaiting human response: 5)" in summary)
        assertEquals("task-0", rows[0].jsonObject.getValue("taskId").jsonPrimitive.content)
        assertEquals("task-11", rows[1].jsonObject.getValue("taskId").jsonPrimitive.content)
        assertFalse("lastDecision" in rows[1].jsonObject)
        assertFalse("task-12" in value || "private" in value)
        assertEquals("INPUT_DECLINED", rows[2].jsonObject.getValue("lastDecision").jsonPrimitive.content)
    }
}
