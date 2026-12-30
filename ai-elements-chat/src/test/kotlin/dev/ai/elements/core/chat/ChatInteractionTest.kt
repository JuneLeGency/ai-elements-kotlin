package dev.ai.elements.core.chat

import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.model.ToolState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ChatInteractionTest {
    private fun calls(results: MutableList<Boolean>): (ToolApprover) -> ChatBackend = { human ->
        ChatBackend { flow {
            emit(ChatEvent.ToolInputAvailable("reused", "write", "{}"))
            emit(ChatEvent.ToolApprovalRequest("reused"))
            val approved = human.decide("reused").approved
            results += approved
            emit(if (approved) ChatEvent.ToolApproved("reused") else ChatEvent.ToolDenied("reused"))
            emit(ChatEvent.Finish)
        } }
    }

    @Test fun sameIdAfterStopRejectsTheOldCardEvenWhenContentMatches() = runTest {
        val decisions = mutableListOf<Boolean>()
        val chat = ChatController(calls(decisions), backgroundScope)
        chat.send("old")
        runCurrent()
        val old = chat.state.value
        chat.load(emptyList())
        chat.send("new")
        runCurrent()
        assertFalse(chat.decideFromSnapshot(old, "reused", ToolDecision(true, remember = true)))
        assertTrue(chat.decideFromSnapshot(chat.state.value, "reused", ToolDecision(false)))
        assertFalse(chat.decideFromSnapshot(chat.state.value, "reused", ToolDecision(true)))
        runCurrent()
        assertEquals(listOf(false), decisions)
    }

    @Test fun reusedFormIdAfterLoadRequiresTheNewSnapshot() = runTest {
        val form = InputRequest("same", "Choose")
        val chat = ChatController({ human -> ChatBackend { flow {
            human.input(form)
            emit(ChatEvent.TextDelta("text", "done"))
        } } }, backgroundScope)
        chat.send("old")
        runCurrent()
        val old = chat.state.value
        chat.load(emptyList())
        chat.send("new")
        runCurrent()
        assertEquals(listOf(form), chat.state.value.inputRequests)
        assertFalse(chat.answerFromSnapshot(old, form.id, InputResponse.Accept()))
        val current = chat.state.value
        assertTrue(chat.answerFromSnapshot(current, form.id, InputResponse.Decline))
        assertFalse(chat.answerFromSnapshot(current, form.id, InputResponse.Accept()))
        runCurrent()
        assertTrue(chat.state.value.inputRequests.isEmpty())
    }

    @Test fun queuedTurnCannotUseTheLastApprovalAndQueueingDoesNotExpireTheLiveCard() = runTest {
        val decisions = mutableListOf<Boolean>()
        val chat = ChatController(calls(decisions), backgroundScope)
        chat.send("first")
        runCurrent()
        val first = chat.state.value
        chat.send("second")
        assertTrue(chat.decideFromSnapshot(first, "reused", ToolDecision(true)))
        runCurrent()
        assertFalse(chat.decideFromSnapshot(first, "reused", ToolDecision(true)))
        assertTrue(chat.decideFromSnapshot(chat.state.value, "reused", ToolDecision(false)))
        runCurrent()
        assertEquals(listOf(true, false), decisions)
    }

    @Test fun changedArgumentsCannotBeApprovedFromEitherViewOfTheCall() = runTest {
        val change = CompletableDeferred<Unit>()
        val chat = ChatController({ human -> ChatBackend { flow {
            emit(ChatEvent.ToolInputAvailable("id", "write", """{"name":"first"}"""))
            emit(ChatEvent.ToolApprovalRequest("id"))
            change.await()
            emit(ChatEvent.ToolInputAvailable("id", "write", """{"name":"second"}"""))
            assertFalse(human.approve("id"))
            emit(ChatEvent.ToolDenied("id"))
        } } }, backgroundScope)
        chat.send("start")
        runCurrent()
        val first = chat.state.value
        change.complete(Unit)
        runCurrent()
        assertFalse(chat.decideFromSnapshot(first, "id", ToolDecision(true)))
        assertFalse(chat.decideFromSnapshot(chat.state.value, "id", ToolDecision(true)))
        assertTrue(chat.decideFromSnapshot(chat.state.value, "id", ToolDecision(false)))
        runCurrent()
        assertFalse(chat.state.value.isBusy)
    }

    @Test fun stoppedBackendCannotPublishAQuestionIntoTheNextConversation() = runTest {
        lateinit var prior: ToolApprover
        val chat = ChatController({ human -> ChatBackend { flow {
            prior = human
            human.input(InputRequest("id", "question"))
        } } }, backgroundScope)
        chat.send("old")
        runCurrent()
        val retired = prior
        chat.load(emptyList())
        chat.send("new")
        runCurrent()
        assertFalse(retired.approve("late"))
        assertEquals(InputResponse.Cancel, retired.input(InputRequest("another", "old question")))
        assertEquals("question", chat.state.value.inputRequests.single().message)
        chat.stop()
    }

    @Test fun queuedApprovalCannotBeConsumedAfterItsArgumentsChange() = runTest {
        val change = CompletableDeferred<Unit>()
        val results = mutableListOf<ToolDecision>()
        val chat = ChatController({ human -> ChatBackend { flow {
            emit(ChatEvent.ToolInputAvailable("id", "write", """{"name":"first"}"""))
            emit(ChatEvent.ToolApprovalRequest("id"))
            change.await()
            emit(ChatEvent.ToolInputAvailable("id", "write", """{"name":"second"}"""))
            results += human.decide("id")
            emit(ChatEvent.ToolDenied("id"))
            emit(ChatEvent.ToolInputAvailable("next", "write", "{}"))
            emit(ChatEvent.ToolApprovalRequest("next"))
            results += human.decide("next")
            emit(ChatEvent.ToolDenied("next"))
        } } }, backgroundScope)
        chat.send("start")
        runCurrent()
        assertTrue(chat.decideFromSnapshot(chat.state.value, "id", ToolDecision(true, remember = true)))
        change.complete(Unit)
        runCurrent()
        assertEquals(listOf(ToolDecision(false)), results)
        assertTrue(chat.decideFromSnapshot(chat.state.value, "next", ToolDecision(false)))
        runCurrent()
        assertEquals(listOf(ToolDecision(false), ToolDecision(false)), results)
    }

    @Test fun concurrentDuplicateApprovalsCannotShareConsent() = runTest {
        val decisions = mutableListOf<Boolean>()
        val chat = ChatController({ human -> ChatBackend { flow {
            emit(ChatEvent.ToolInputAvailable("id", "write", "{}"))
            emit(ChatEvent.ToolApprovalRequest("id"))
            val first = async { human.approve("id") }
            val second = async { human.approve("id") }
            decisions += first.await()
            decisions += second.await()
            emit(ChatEvent.ToolDenied("id"))
        } } }, backgroundScope)
        chat.send("go")
        runCurrent()
        assertEquals(listOf(false, false), decisions)
        assertFalse(chat.state.value.isBusy)
    }

    @Test fun nestedToolDoesNotInheritAParentGrantWithTheSameName() = runTest {
        val decisions = mutableListOf<Boolean>()
        val chat = ChatController({ human -> ChatBackend { flow {
            emit(ChatEvent.ToolInputAvailable("top", "read", "{}"))
            emit(ChatEvent.ToolApprovalRequest("top"))
            decisions += human.approve("top")
            emit(ChatEvent.ToolApproved("top"))
            emit(ChatEvent.ToolInputAvailable("worker", "delegate", "{}"))
            val child = ToolPart("child", "read", ToolState.APPROVAL_REQUESTED, "{}")
            emit(ChatEvent.SubagentUpdate("worker", Message("m", Role.ASSISTANT, listOf(child))))
            decisions += human.approve("child")
            emit(ChatEvent.Finish)
        } } }, backgroundScope, publishIntervalMs = 0)
        chat.send("go")
        runCurrent()
        assertTrue(chat.decideFromSnapshot(chat.state.value, "top", ToolDecision(true, remember = true)))
        runCurrent()
        assertEquals(listOf(true), decisions)
        assertTrue(chat.decideFromSnapshot(chat.state.value, "child", ToolDecision(false)))
        runCurrent()
        assertEquals(listOf(true, false), decisions)
    }

    @Test fun idleAndLateTapsCannotApproveFutureTurns() = runTest {
        val decisions = mutableListOf<Boolean>()
        val chat = ChatController(calls(decisions), backgroundScope)
        chat.respondToApproval("reused", true)
        chat.send("one")
        runCurrent()
        assertTrue(decisions.isEmpty())
        chat.respondToApproval("reused", false)
        runCurrent()
        chat.respondToApproval("reused", true)
        chat.send("two")
        runCurrent()
        assertEquals(listOf(false), decisions)
        chat.respondToApproval("reused", false)
        runCurrent()
        assertEquals(listOf(false, false), decisions)
    }

    @Test fun concurrentDuplicateQuestionsDoNotShareAnAnswer() = runTest {
        val results = mutableMapOf<String, InputResponse>()
        val chat = ChatController({ human -> ChatBackend { flow {
            val first = async { human.input(InputRequest("same", "first")) }
            val second = async { human.input(InputRequest("same", "second")) }
            results["first"] = first.await()
            results["second"] = second.await()
            emit(ChatEvent.TextDelta("t", "done"))
        } } }, backgroundScope)
        chat.send("go")
        runCurrent()
        assertEquals("first", chat.state.value.inputRequests.single().message)
        chat.respondToInput("same", InputResponse.Accept())
        runCurrent()
        assertEquals(InputResponse.Accept(), results["first"])
        assertEquals(InputResponse.Cancel, results["second"])
    }

    @Test fun tappingAfterDisplayButBeforeBackendWaitIsNotLost() = runTest {
        val proceed = CompletableDeferred<Unit>()
        val chat = ChatController({ human -> ChatBackend { flow {
            emit(ChatEvent.ToolInputAvailable("id", "read", "{}"))
            emit(ChatEvent.ToolApprovalRequest("id"))
            proceed.await()
            assertTrue(human.approve("id"))
            emit(ChatEvent.ToolApproved("id"))
            emit(ChatEvent.Finish)
        } } }, backgroundScope)
        chat.send("go")
        runCurrent()
        val part = chat.state.value.messages.last().parts.single() as ToolPart
        assertEquals(ToolState.APPROVAL_REQUESTED, part.state)
        chat.respondToApproval("id", true)
        proceed.complete(Unit)
        runCurrent()
        assertFalse(chat.state.value.isBusy)
    }
}
