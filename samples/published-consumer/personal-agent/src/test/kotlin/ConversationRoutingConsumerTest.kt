package dev.ai.elements.samples.personalagent

import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.model.DataPart
import dev.ai.elements.core.model.FilePart
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.TextPart
import dev.ai.elements.harness.AgentHarness
import dev.ai.elements.harness.ModelBinding
import dev.ai.elements.harness.runtime.ExecutionMode
import dev.ai.elements.harness.runtime.FileTaskStore
import dev.ai.elements.harness.runtime.TaskAgent
import dev.ai.elements.harness.runtime.TaskRouter
import dev.ai.elements.harness.runtime.TaskRuntime
import dev.ai.elements.harness.runtime.conversationBackend
import dev.ai.elements.harness.runtime.outputTruncated
import dev.ai.elements.harness.runtime.streamIncomplete
import dev.ai.elements.core.provider.withStreamCompletionCheck
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ConversationRoutingConsumerTest {
    @get:Rule val directory = TemporaryFolder()

    @Test fun unconfirmedResponseKeepsItsOwnFailureCode() = runBlocking<Unit> {
        val store = FileTaskStore(directory.root.resolve("interrupted.json"))
        fun create() = TaskRuntime(this, store) { _, _ ->
            ChatBackend { flow { throw dev.ai.elements.core.chat.ChatBackendException.incompleteStream() } }
                .withStreamCompletionCheck()
        }
        val engine = create()
        val id = engine.submit("chat", "worker", "test")
        engine.await(id, engine.tasks.value.single().runId)
        val restored = create()
        restored.restore()
        val attempt = restored.tasks.value.single().attempts.single()
        assertTrue(attempt.streamIncomplete && !attempt.outputTruncated)
    }

    @Test fun truncationIsAReadableFailureAcrossStorage() = runBlocking<Unit> {
        val file = directory.root.resolve("truncated.json")
        fun create() = TaskRuntime(this, FileTaskStore(file)) { _, _ -> ChatBackend {
            flow {
                emit(ChatEvent.TextDelta("a", "partial"))
                throw dev.ai.elements.core.chat.ChatBackendException.outputTruncated()
            }
        } }
        val engine = create()
        val id = engine.submit("chat", "worker", "check")
        engine.await(id, engine.tasks.value.single().runId)
        val restored = create()
        restored.restore()
        assertTrue(restored.tasks.value.single().attempts.single().outputTruncated)
    }

    @Test fun backgroundAgentReusesThePinnedFirstReceiptOnReplay() = runBlocking<Unit> {
        val file = directory.root.resolve("delegation.json")
        var executions = 0
        repeat(2) {
            val runtime = TaskRuntime(this, FileTaskStore(file)) { _, _ -> ChatBackend { flow {
                executions++
                emit(ChatEvent.TextDelta("text", "private result"))
            } } }
            val router = TaskRouter(runtime, scopedReceiptIds = true)
            val tool = router.backgroundCapability("room", listOf(TaskAgent("read", "Read"))) { _, _ -> true }
                .tools().single()
            val backend = ChatBackend { flow {
                val result = tool.execute(kotlinx.serialization.json.buildJsonObject {
                    put("agent_name", kotlinx.serialization.json.JsonPrimitive("read"))
                    put("task", kotlinx.serialization.json.JsonPrimitive("compare"))
                })
                assertTrue("private result" !in result)
                emit(ChatEvent.Finish)
            } }
            router.withTaskContext("room", backend) { false }
                .stream(listOf(Message("same", Role.USER, listOf(TextPart("text", "compare"))))).toList()
            val task = runtime.tasks.value.single()
            runtime.await(task.id, task.runId)
        }
        assertEquals(1, executions)
    }

    @Test fun singleHarnessSwitchesCleanlyAcrossInlineBackgroundAndAutoModes() = runBlocking<Unit> {
        val model = ModelBinding { tools, _, _ ->
            ChatBackend { history ->
                flow {
                    val toolNames = tools.joinToString(",") { it.name }
                    val hasContext = history.last().parts.any { it is DataPart && it.name == DataPart.MODEL_CONTEXT }
                    emit(ChatEvent.TextDelta("m", "tools=[$toolNames] ctx=$hasContext"))
                    emit(ChatEvent.Finish)
                }
            }
        }
        val runtime = TaskRuntime(this, FileTaskStore(directory.root.resolve("tasks.json"))) { _, _ ->
            AgentHarness(model).backend { false }
        }
        runtime.setConversationLimit("c1", 1)
        val router = TaskRouter(runtime, scopedReceiptIds = true, deduplicateBackgroundMessages = true)
        val inlineHarness = AgentHarness(model)
        val frontDeskHarness = AgentHarness(
            model = model,
            capabilities = { listOf(router.capability("c1", listOf(TaskAgent("worker", "Runs tasks")))) },
        )
        var mode = ExecutionMode.INLINE
        val backend = router.conversationBackend(
            conversationId = "c1",
            mode = { mode },
            inlineBackend = { inlineHarness.backend { false } },
            routerBackend = { frontDeskHarness.backend { false } },
            backgroundAgent = "worker",
            includeInTaskContext = { true },
        )

        val prompt = listOf(Message("u1", Role.USER, listOf(TextPart("p1", "Hi"))))
        assertEquals("tools=[] ctx=false", backend.stream(prompt).toList().filterIsInstance<ChatEvent.TextDelta>().single().delta)

        mode = ExecutionMode.BACKGROUND
        val receipt = backend.stream(prompt).toList().filterIsInstance<ChatEvent.TextDelta>().single()
        val repeated = backend.stream(prompt).toList().filterIsInstance<ChatEvent.TextDelta>().single()
        assertEquals(receipt, repeated)
        val bg = receipt.delta
        val admitted = runtime.tasks.value.single()
        val links = dev.ai.elements.harness.runtime.taskReceiptIndex(admitted.conversationId, listOf(admitted))
        assertEquals(admitted.runId, links.getValue(receipt.id).runId)
        assertTrue(bg.startsWith("Queued task "))
        val withAttachment = listOf(Message("u2", Role.USER, listOf(TextPart("p2", "See"), FilePart("f1", "file:///a.png", "image/png"))))
        assertEquals("tools=[] ctx=false", backend.stream(withAttachment).toList().filterIsInstance<ChatEvent.TextDelta>().single().delta)

        mode = ExecutionMode.AUTO
        assertEquals("tools=[delegate_task] ctx=true", backend.stream(prompt).toList().filterIsInstance<ChatEvent.TextDelta>().single().delta)

        val task = runtime.tasks.value.single()
        runtime.await(task.id, task.runId)
    }
}
