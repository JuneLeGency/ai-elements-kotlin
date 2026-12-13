package dev.ai.elements.harness.runtime

import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.model.CitationSpan
import dev.ai.elements.core.model.SourceDetails
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.TextPart
import dev.ai.elements.core.model.Usage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TaskAttachmentTest {
    private class Store(var snapshot: List<AgentTask> = emptyList()) : TaskStore {
        override suspend fun load() = snapshot
        override suspend fun save(tasks: List<AgentTask>) { snapshot = tasks }
    }

    private val receipt = Message("verified-id", Role.ASSISTANT, metadata = buildJsonObject { put("ref", "remote") })

    @Test
    fun importIsIdempotentAcrossConcurrentRequestsAndRestartAndNeverSendsAPrompt() = runTest {
        val store = Store()
        val histories = mutableListOf<List<Message>>()
        val backend = ChatBackend { history ->
            histories += history
            flowOf(ChatEvent.TextDelta("t", "remote result"))
        }
        val runtime = TaskRuntime(this, store, canReconnect = { it.messages.single().metadata == receipt.metadata }) { _, _ -> backend }
        val ids = List(8) { async { runtime.attach("owner", "peer", "human label", receipt) } }.awaitAll()
        val original = ids.distinct().single()
        runCurrent()
        assertEquals("remote result", runtime.tasks.value.single().messages.single().text)
        val reopened = TaskRuntime(this, store, canReconnect = { true }) { _, _ -> backend }
        assertEquals(original, reopened.attach("owner", "peer", "another label", receipt))
        assertTrue(runCatching { reopened.attach("other", "peer", "mine?", receipt) }.exceptionOrNull() is IllegalArgumentException)
        assertEquals("owner", reopened.tasks.value.single().conversationId)
        assertEquals("human label", reopened.tasks.value.single().goal)
        assertNotEquals(original, reopened.attach("owner", "other-peer", "different endpoint", receipt))
        runCurrent()
        assertEquals(2, histories.size)
        assertTrue(histories.all { it.isEmpty() })
    }

    @Test
    fun importRejectsUnverifiedOrContentBearingMessagesBeforeSavingAnything() = runTest {
        val store = Store()
        val runtime = TaskRuntime(this, store, canReconnect = { it.agent == "trusted" }) { _, _ -> error("must not run") }
        val invalid = listOf(
            receipt.copy(id = " "),
            receipt.copy(metadata = null),
            receipt.copy(metadata = SourceDetails.metadata(listOf(SourceDetails("https://example.org")))),
            receipt.copy(metadata = CitationSpan.metadata(emptyList())),
            receipt.copy(metadata = buildJsonObject {}),
            receipt.copy(role = Role.USER),
            receipt.copy(parts = listOf(TextPart("t", "send"))),
            receipt.copy(usage = Usage(1, 1)),
            receipt.copy(alternatives = listOf(receipt)),
        )
        for (item in invalid) {
            assertTrue(runCatching { runtime.attach("owner", "trusted", "label", item) }.isFailure)
        }
        assertTrue(runCatching { runtime.attach("owner", "unknown", "label", receipt) }.isFailure)
        assertTrue(store.snapshot.isEmpty())
    }

    @Test
    fun restartedImportPollsTheOriginalReceiptAndRequiresACancelAcknowledgement() = runTest {
        val first = Store()
        val runtime = TaskRuntime(backgroundScope, first, canReconnect = { true }) { _, _ ->
            ChatBackend { flow { awaitCancellation() } }
        }
        val id = runtime.attach("owner", "worker", "observe", receipt)
        runCurrent()
        assertFalse(runtime.cancel(id, first.snapshot.single().runId))
        val copy = Store(first.snapshot)
        var accepted = false
        val restored = TaskRuntime(this, copy, canReconnect = { true }, cancelRemote = { accepted }) { task, _ ->
            assertEquals(receipt, task.messages.single())
            ChatBackend { history ->
                assertTrue(history.isEmpty())
                flow { awaitCancellation() }
            }
        }
        restored.restore()
        runCurrent()
        val run = restored.tasks.value.single().runId
        assertNotEquals(first.snapshot.single().runId, run)
        assertFalse(restored.cancel(id, run))
        assertTrue(restored.tasks.value.single().isActive)
        accepted = true
        assertTrue(restored.cancel(id, run))
        assertEquals(AgentTaskStatus.CANCELLED, restored.tasks.value.single().status)
    }

    @Test
    fun revokingAnEndpointWhileQueuedCannotStartAnUnverifiedAttachment() = runTest {
        var authorized = true
        val gate = CompletableDeferred<Unit>()
        val runtime = TaskRuntime(this, Store(), maxConcurrent = 1, canReconnect = { authorized }) { task, _ ->
            assertEquals("local", task.agent)
            ChatBackend { flow { gate.await(); emit(ChatEvent.TextDelta("t", "done")) } }
        }
        runtime.submit("owner", "local", "first")
        runtime.attach("owner", "remote", "observe", receipt)
        assertEquals(AgentTaskStatus.QUEUED, runtime.tasks.value.last().status)
        authorized = false
        gate.complete(Unit)
        runCurrent()
        assertEquals(AgentTaskStatus.FAILED, runtime.tasks.value.last().status)
    }
}
