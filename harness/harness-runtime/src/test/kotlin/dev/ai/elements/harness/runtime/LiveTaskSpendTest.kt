package dev.ai.elements.harness.runtime

import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.harness.AgentHarness
import dev.ai.elements.harness.ModelCandidate
import dev.ai.elements.harness.ModelRouter
import java.math.BigDecimal
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Opt in via -PliveOllama=http://127.0.0.1:11434 -PliveModel=qwen3:4b. Prices are synthetic. */
class LiveTaskSpendTest {
    @get:Rule val dir = TemporaryFolder()

    @Test fun native() = verify(ProviderKind.OLLAMA)
    @Test fun chatCompletions() = verify(ProviderKind.OPENAI)
    @Test fun responses() = verify(ProviderKind.OPENAI_RESPONSES)
    @Test fun anthropicCompatibilityRequiresCompleteUsage() = verify(ProviderKind.ANTHROPIC)

    private fun verify(kind: ProviderKind) = runBlocking<Unit> {
        val host = System.getProperty("live.ollama").orEmpty().trimEnd('/')
        assumeTrue(host.isNotBlank())
        val base = if (kind == ProviderKind.OPENAI || kind == ProviderKind.OPENAI_RESPONSES) "$host/v1" else host
        val name = System.getProperty("live.model").orEmpty().ifBlank { "qwen3:4b" }
        val profile = ProviderProfile("local", "Local", kind, base, name)
        val prices = mapOf(name to ModelPrice(BigDecimal.ONE, BigDecimal.ONE))
        val limits = SpendLimits(BigDecimal.ONE, BigDecimal.ONE, BigDecimal("0.5"))
        val ledger = FileTaskSpend(dir.root.resolve("cost"), "local")
        val router = ModelRouter(listOf(ModelCandidate(name)))
        val usage = mutableListOf<ChatEvent.Usage>()
        val tasks = TaskRuntime(this, FileTaskStore(dir.root.resolve("tasks"))) { task, approver ->
            val model = ledger.model(task, router, profile, limits, prices, stillAuthorized = { true })
            val backend = AgentHarness(model).backend(approver)
            ChatBackend { history -> backend.stream(history).onEach { if (it is ChatEvent.Usage) usage += it } }
        }
        val id = tasks.submit("chat", "local", "Reply only with OK.")
        val run = tasks.tasks.value.single().runId
        val task = withTimeout(120_000) { requireNotNull(tasks.await(id, run)) }
        val entry = ledger.entries(id).single()
        assertEquals(run, entry.runId)
        val input = usage.sumOf { it.inputTokens.toLong() }
        val output = usage.sumOf { it.outputTokens.toLong() }
        assertTrue(output > 0)
        // Ollama 0.15.2 sends zero input_tokens in message_start and only
        // output_tokens in message_delta. Never turn that partial report into a price.
        if (kind == ProviderKind.ANTHROPIC && input == 0L) {
            assertEquals(AgentTaskStatus.FAILED, task.status)
            assertEquals("POLICY", task.attempts.single().failure)
            assertNull(entry.estimatedUsd)
            assertEquals(limits.requestUsd, entry.reservedUsd)
            return@runBlocking
        }
        assertEquals(task.error, AgentTaskStatus.COMPLETED, task.status)
        assertTrue(input > 0)
        assertEquals(input, entry.inputTokens)
        assertEquals(output, entry.outputTokens)
        assertEquals(task.attempts.single().tokens, requireNotNull(entry.estimatedUsd).movePointRight(6).longValueExact())
        assertEquals(BigDecimal.ZERO, entry.reservedUsd)
    }
}
