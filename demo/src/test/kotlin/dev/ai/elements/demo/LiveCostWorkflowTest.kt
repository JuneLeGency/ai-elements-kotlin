package dev.ai.elements.demo

import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.harness.ModelBinding
import dev.ai.elements.harness.model
import dev.ai.elements.harness.runHeadless
import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.harness.runtime.TaskAttempt
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Real inference with a deterministic, pre-dispatch interruption on the second line. */
class LiveCostWorkflowTest {
    @get:Rule val files = TemporaryFolder()

    @Test fun recoverApprovedLineOnly() = runBlocking<Unit> {
        assumeTrue(System.getenv("LIVE_COST_WORKFLOW") == "1")
        val base = requireNotNull(System.getenv("LIVE_OPENAI_BASE_URL"))
        require(base.matches(Regex("""http://127\.0\.0\.1:[0-9]+/v1""")))
        val model = requireNotNull(System.getenv("LIVE_OPENAI_MODEL"))
        val binding = ProviderProfile("local", "Local", ProviderKind.OPENAI, base, model, useTools = true).model()
        val id = UUID.randomUUID().toString()
        val goal = AgentTask(id, "chat", "first", "host/parallel:cost-v1",
            "合计差旅费，车票 3 张每张 86 元，住宿 2 晚每晚 175 元。", 1)
        val sent = ConcurrentLinkedQueue<String>()
        fun session(interrupt: Boolean) = ModelBinding { tools, instructions, approval ->
            val backend = binding.backend(tools, instructions, approval)
            ChatBackend { history ->
                val prompt = history.single().text
                if (interrupt && "Line: calculate 2*175" in prompt) error("Simulated interruption before inference")
                sent += prompt.substringBefore(':')
                backend.stream(history)
            }
        }
        withTimeout(120_000) {
            val first = ParallelGoal(files.root, id)
            assertTrue(runCatching { runHeadless(first.backend(goal, { true }) { session(true) }, "start") }.isFailure)
            val rail = first.children.value!!.single { it.agent == "a" }
            assertEquals("258", rail.parallelResult())
            assertEquals(AgentTaskStatus.FAILED, first.children.value!!.single { it.agent == "b" }.status)
            val restored = ParallelGoal(files.root, id)
            val retry = goal.copy(runId = "second", attempts = listOf(
                TaskAttempt("first", AgentTaskStatus.FAILED, 1),
                TaskAttempt("second", AgentTaskStatus.RUNNING, 2, restartedFrom = "first"),
            ))
            val result = try {
                runHeadless(restored.backend(retry, { true }) { session(false) }, "resume")
            } catch (failure: Exception) {
                // Describe only fixture state. No provider output, arguments, URLs or credentials.
                val diagnostics = restored.children.value.orEmpty().joinToString { row ->
                    val calls = row.messages.flatMap { it.parts.filterIsInstance<ToolPart>() }
                    val verified = restored.costPlan.value?.let { plan -> runCatching { plan.verified(row) }.getOrNull() }
                    val call = calls.singleOrNull()
                    val answer = row.messages.lastOrNull()?.text
                    val agreed = call?.output != null && answer == call.output
                    val exact = call != null && runCatching {
                        call.input.filterNot(Char::isWhitespace) == restored.costPlan.value?.arguments(row.agent)
                    }.getOrDefault(false)
                    "${row.agent}=${row.status}, calls=${calls.size}, verified=$verified, exact=$exact, agreed=$agreed"
                }
                throw IllegalStateException("Cost recovery: $diagnostics", failure)
            }
            assertEquals("608", result.text)
            assertEquals(listOf("Plan expenses", "Line", "Line", "Audit"), sent.toList())
            val plan = requireNotNull(restored.costPlan.value)
            val rows = restored.children.value!!
            assertTrue(plan.audit)
            assertEquals(rail.runId, rows.single { it.agent == "a" }.runId)
            assertEquals(2, rows.count { it.agent == "b" })
            val completed = rows.filter { it.status == AgentTaskStatus.COMPLETED }
            assertEquals(4, completed.size)
            assertTrue(completed.all(plan::verified))
            val tools = completed.flatMap { it.messages.single().parts.filterIsInstance<ToolPart>() }
            assertEquals(1, tools.count { it.name == CostPlan.SUM })
            println("COST_EVAL turns=${sent.size} receipts=${tools.size} total=${result.text} railReused=true")
        }
    }
}
