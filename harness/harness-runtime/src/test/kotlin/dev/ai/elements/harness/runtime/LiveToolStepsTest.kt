package dev.ai.elements.harness.runtime

import dev.ai.elements.core.agent.AgentTool
import dev.ai.elements.core.agent.CalculatorTool
import dev.ai.elements.core.agent.StaticCapability
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.provider.ModelRequestObserver
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.harness.AgentHarness
import dev.ai.elements.harness.ModelCandidate
import dev.ai.elements.harness.ModelRouter
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.flowOn
import kotlinx.serialization.json.JsonObject
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** A real tool exchange through the four local APIs supported by -PliveOllama. */
class LiveToolStepsTest {
    @get:Rule val dir = TemporaryFolder()

    @Test fun native() = verify(ProviderKind.OLLAMA)
    @Test fun chatCompletions() = verify(ProviderKind.OPENAI)
    @Test fun responses() = verify(ProviderKind.OPENAI_RESPONSES)
    @Test fun anthropic() = verify(ProviderKind.ANTHROPIC)

    private fun verify(kind: ProviderKind) = runBlocking<Unit> {
        val host = System.getProperty("live.ollama").orEmpty().trimEnd('/')
        assumeTrue(host.isNotBlank())
        val base = if (kind == ProviderKind.OPENAI || kind == ProviderKind.OPENAI_RESPONSES) "$host/v1" else host
        val name = System.getProperty("live.model").orEmpty().ifBlank { "qwen3:4b" }
        val profile = ProviderProfile("local", "Local", kind, base, name)
        val steps = FileToolSteps(dir.root.resolve("steps"), "local")
        val reads = setOf(CalculatorTool.name)
        val model = ModelRouter(listOf(ModelCandidate(name, supportsTools = true))).model(profile, { true })
        val tasks = TaskRuntime(this, FileTaskStore(dir.root.resolve("tasks")), policy = {
            TaskPolicy(allowLocalRestart = true, readOnlyTools = reads, maxTaskToolCalls = 6)
        }) { task, approver ->
            AgentHarness(steps.bind(task, model, reads) { true }, capabilities = {
                selectedCapabilities(setOf("math"), mapOf("math" to { StaticCapability(tools = listOf(CalculatorTool)) }))
            }).backend(approver)
        }
        val id = tasks.submit("chat", "local", "Call calculate with expression 1234 * 5678. Return its digits only. /no_think")
        val run = tasks.tasks.value.single().runId
        val task = withTimeout(120_000) { requireNotNull(tasks.await(id, run)) }
        assertEquals(task.error, AgentTaskStatus.COMPLETED, task.status)
        assertTrue(task.messages.last().text.replace(",", "").contains("7006652"))
        val saved = steps.completedCalls(task, run)
        assertTrue(saved >= 1)
        assertEquals(task.attempts.single().toolCalls, saved)
        steps.clear(task)
        assertEquals(0, steps.completedCalls(task, run))
    }

    @Test fun nativeRequestCanAdvanceBeforeASlowToolReturns() = runBlocking<Unit> {
        val host = System.getProperty("live.ollama").orEmpty().trimEnd('/')
        assumeTrue(host.isNotBlank())
        val name = System.getProperty("live.model").orEmpty().ifBlank { "qwen3:4b" }
        val profile = ProviderProfile("local", "Local", ProviderKind.OLLAMA, host, name,
            systemPrompt = "Call calculate exactly once for the requested expression. Once its result is available, copy the number.")
        val entered = CompletableDeferred<Unit>()
        val continuation = CompletableDeferred<Unit>()
        val count = AtomicInteger()
        val slow = object : AgentTool by CalculatorTool {
            override suspend fun execute(arguments: JsonObject): String {
                entered.complete(Unit)
                withTimeout(10_000) { continuation.await() }
                return CalculatorTool.execute(arguments)
            }
        }
        val observer = ModelRequestObserver {
            if (count.incrementAndGet() == 2 && entered.isCompleted) continuation.complete(Unit)
            val complete: suspend (Long, Long) -> Unit = { _, _ -> }
            complete
        }
        val store = FileToolSteps(dir.root.resolve("steps"), "local")
        val reads = setOf(slow.name)
        val model = ModelRouter(listOf(ModelCandidate(name, supportsTools = true))).model(profile, { true })
        val tasks = TaskRuntime(this, FileTaskStore(dir.root.resolve("tasks")), policy = {
            TaskPolicy(allowLocalRestart = true, readOnlyTools = reads, maxTaskToolCalls = 4)
        }) { task, approver ->
            val bound = store.bindBackground(task, model, reads, afterMillis = 200) { true }
            val backend = AgentHarness(bound, capabilities = {
                selectedCapabilities(setOf("math"), mapOf("math" to { StaticCapability(tools = listOf(slow)) }))
            }).backend(approver)
            ChatBackend { history -> backend.stream(history).flowOn(observer) }
        }
        val id = tasks.submit("chat", "local", "Use calculate with expression 17 * 13. /no_think")
        val run = tasks.tasks.value.single().runId
        val task = withTimeout(180_000) { requireNotNull(tasks.await(id, run)) }
        assertEquals(task.error, AgentTaskStatus.COMPLETED, task.status)
        assertTrue(continuation.isCompleted)
        assertTrue(count.get() >= 3)
        assertTrue(task.messages.last().text.contains("221"))
        assertTrue(store.completedCalls(task, run) >= 1)
    }
}
