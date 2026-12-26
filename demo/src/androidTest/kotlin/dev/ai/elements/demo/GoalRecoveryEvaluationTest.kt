package dev.ai.elements.demo

import androidx.test.platform.app.InstrumentationRegistry
import dev.ai.elements.core.agent.CalculatorTool
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.model.ToolState
import dev.ai.elements.core.provider.openai.OpenAiChatBackend
import dev.ai.elements.harness.planning.GoalPlanDraft
import dev.ai.elements.harness.planning.GoalStepState
import dev.ai.elements.harness.planning.TaskPlanStore
import dev.ai.elements.harness.ProviderErrorKind
import dev.ai.elements.harness.runHeadless
import dev.ai.elements.harness.runtime.readFailureKind
import dev.ai.elements.harness.runtime.readRetryAfterMillis
import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.harness.runtime.FileTaskStore
import dev.ai.elements.harness.runtime.TaskPolicy
import dev.ai.elements.harness.runtime.ReadOnlyTaskRunner
import dev.ai.elements.harness.runtime.ReadRecoveryResult
import dev.ai.elements.harness.runtime.ReadRecoverySignal
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Opt-in only. Use tools/evaluate-goal-recovery.py with a fresh, isolated test package. */
class GoalRecoveryEvaluationTest {
    @Test fun travelBudget() = runBlocking<Unit> {
        val args = InstrumentationRegistry.getArguments()
        val phase = args.getString("goalPhase")
        assumeTrue(phase in setOf("prepare", "offline", "recover", "reconcile"))
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        check(app.packageName.startsWith("dev.ai.elements.demo.recovery."))
        val port = requireNotNull(args.getString("evalPort")).toInt()
        require(port in 1024..65535)
        val endpoint = "http://127.0.0.1:$port/v1"
        val model = "qwen3.6-flash"
        val headers = mapOf("X-Evaluation" to requireNotNull(args.getString("fixtureId")))
        val root = app.filesDir.resolve("trip").apply { mkdirs() }
        val draftFile = root.resolve("approved.json")
        fun store(writer: String) = TaskPlanStore(root, "trip", writer)
        val runner = ReadOnlyTaskRunner(this, FileTaskStore(root.resolve("tasks.json")), maxRetries = 3, policy = {
            TaskPolicy(allowLocalRestart = true, allowedTools = setOf("calculate"),
                readOnlyTools = setOf("calculate"), maxToolCalls = 1)
        }, signal = { task ->
            // Only this fixture knows which request was dropped by the relay.
            when {
                task.agent != "hotel" -> ReadRecoverySignal.STOP
                phase == "offline" && task.status == AgentTaskStatus.INTERRUPTED -> ReadRecoverySignal.AVAILABLE
                phase == "offline" -> ReadRecoverySignal.OFFLINE
                phase == "recover" && task.attempts.last().readFailureKind in
                    setOf(ProviderErrorKind.NETWORK, ProviderErrorKind.RATE_LIMITED) -> ReadRecoverySignal.TRANSIENT_FAILURE
                else -> ReadRecoverySignal.STOP
            }
        }) { _, approver ->
            OpenAiChatBackend(endpoint, model, tools = listOf(CalculatorTool), approver = approver, extraHeaders = headers)
        }
        val runtime = runner.runtime
        fun task(id: String) = runtime.tasks.value.single { it.agent == id }
        suspend fun await(row: AgentTask) = requireNotNull(runtime.await(row.id, row.runId))
        val expected = mapOf("rail" to "258", "hotel" to "350", "net" to "568")
        fun receipt(row: AgentTask): String? {
            val call = row.messages.flatMap { it.parts }.filterIsInstance<ToolPart>().singleOrNull() ?: return null
            return call.output?.takeIf { row.status == AgentTaskStatus.COMPLETED && call.name == "calculate" &&
                call.state == ToolState.OUTPUT_AVAILABLE && !call.preliminary && it == expected[row.agent] }
        }
        fun verify(id: String, writer: String, reference: String): Boolean {
            val row = runtime.tasks.value.singleOrNull { it.agent == id && it.conversationId == "trip" } ?: return false
            // A rejected HTTP request consumes an attempt, not a new plan ownership transfer.
            val expectedWriter = if (id == "hotel") "hotel-3" else "$id-1"
            return row.runId == reference && writer == expectedWriter && receipt(row) != null
        }
        fun parse(raw: String, last: String = "total"): GoalPlanDraft {
            val draft = GoalPlanDraft.parseJson(raw, maxSteps = 3)
            require(draft.steps.map { it.id } == listOf("rail", "hotel", last))
            require(draft.prerequisites() == mapOf(last to setOf("rail", "hotel")))
            return draft
        }
        withTimeout(180_000) {
            runtime.restore()
            val draft = if (phase == "prepare") {
                check(!draftFile.exists() && runtime.tasks.value.isEmpty())
                val raw = runHeadless(OpenAiChatBackend(endpoint, model, extraHeaders = headers),
                    "Plan a trip budget for 3 rail tickets at 86 each and 2 hotel nights at 175 each. " +
                        "Return JSON only with a steps array, exactly three objects in order rail, hotel, total. " +
                        "Each has id, content (short task description), dependsOn (array of prerequisite IDs). " +
                        "Minimize dependencies so independent work can run concurrently.").text
                parse(raw).also {
                    draftFile.writeText(raw)
                    store("seed").set(it.toPlanItems())
                }
            } else parse(draftFile.readText())
            // The host binds operations by validated ID. Never execute the model's free-form text.
            val plan = draft.approve(true, ::verify)
            val revision = root.resolve("revision.json")
            fun revise(raw: String): GoalPlanDraft {
                val proposed = parse(raw, "net")
                // Accept only the new aggregation. The previously approved sources cannot be rewritten.
                return draft.copy(steps = draft.steps.take(2) + proposed.steps.last())
            }
            if (phase == "reconcile") {
                val updated = revise(revision.readText()).approve(true, ::verify)
                val total = task("net")
                assertEquals(1, total.attempts.size)
                assertEquals("568", receipt(total))
                val pending = updated.progress(store("probe")).single { it.item.id == "net" }
                assertEquals(GoalStepState.RUNNING, pending.state)
                assertEquals("net-1", pending.runId)
                // The task has a durable receipt. Finish the original claim without launching any work.
                repeat(2) { assertTrue(updated.complete(store(pending.runId), "net", total.runId)) }
                assertTrue(updated.progress(store("probe")).all { it.state == GoalStepState.VERIFIED })
                assertNull(updated.claimNext(store("repeat")))
                assertEquals(3, runtime.tasks.value.size)
                return@withTimeout
            }
            fun prompt(expression: String) = "Call calculate once for $expression. Reply with just the integer."
            suspend fun start(id: String, expression: String): AgentTask {
                val claim = requireNotNull(plan.claimNext(store("$id-1")))
                assertEquals(id, claim.item.id)
                runtime.submitOnce("trip", id, prompt(expression), "trip-$id")
                return task(id)
            }
            if (phase == "prepare") {
                val rail = await(start("rail", "3 * 86"))
                assertEquals("258", receipt(rail))
                check(plan.complete(store("rail-1"), "rail", rail.runId))
                val hotel = start("hotel", "2 * 175")
                await(hotel)
                error("Expected external process termination during the hotel request")
            }
            val rail = task("rail")
            assertEquals(1, rail.attempts.size)
            val hotel = task("hotel")
            val before = plan.progress(store("probe")).associateBy { it.item.id }
            assertEquals(GoalStepState.VERIFIED, before.getValue("rail").state)
            assertEquals(GoalStepState.RUNNING, before.getValue("hotel").state)
            assertEquals(GoalStepState.BLOCKED, before.getValue("total").state)
            assertNull(plan.claimNext(store("early")))
            if (phase == "offline") {
                assertEquals(AgentTaskStatus.INTERRUPTED, hotel.status)
                assertTrue(plan.retryInterrupted(store("hotel-2"), "hotel", "hotel-1", true))
                assertEquals(ReadRecoveryResult.WAIT_FOR_NETWORK, runner.recover(hotel.id, hotel.runId))
                val failed = task("hotel")
                assertEquals(AgentTaskStatus.FAILED, failed.status)
                assertEquals(2, failed.attempts.size)
                assertEquals(ProviderErrorKind.NETWORK, failed.attempts.last().readFailureKind)
                return@withTimeout
            }
            assertEquals(AgentTaskStatus.FAILED, hotel.status)
            val old = before.getValue("hotel").runId
            assertFalse(plan.retryInterrupted(store("unsafe"), "hotel", old, false))
            val owner = store("hotel-3")
            assertEquals("hotel-2", old)
            assertTrue(plan.retryInterrupted(owner, "hotel", old, true))
            assertEquals(ReadRecoveryResult.COMPLETED, runner.recover(hotel.id, hotel.runId))
            val done = task("hotel")
            assertEquals(4, done.attempts.size)
            val rejected = done.attempts[2]
            assertEquals(ProviderErrorKind.RATE_LIMITED, rejected.readFailureKind)
            assertEquals(5_000L, rejected.readRetryAfterMillis)
            assertEquals(rejected.runId, done.attempts.last().restartedFrom)
            assertFalse(plan.complete(store(old), "hotel", done.runId))
            assertTrue(plan.complete(owner, "hotel", done.runId))
            // New requirement on recovery. Keep both verified inputs and change only the aggregation.
            val raw = runHeadless(OpenAiChatBackend(endpoint, model, extraHeaders = headers),
                "Replan the trip. Rail and hotel costs are verified independently. Replace total with net " +
                    "to subtract a 40 credit from their sum. Return JSON only with a steps array of exactly " +
                    "three objects in order rail, hotel, net. Each has id, content (short description), " +
                    "dependsOn (array of prerequisite IDs). Keep independent inputs parallel.").text
            val revised = revise(raw)
            revision.writeText(raw)
            val update = revised.replanApproved(plan, store("revision"), true, ::verify)
            assertTrue(update.applied)
            assertTrue(update.preservedStepIds.containsAll(listOf("rail", "hotel")))
            val updated = revised.approve(true, ::verify)
            val claim = requireNotNull(updated.claimNext(store("net-1")))
            assertEquals("net", claim.item.id)
            val expression = "${requireNotNull(receipt(rail))} + ${requireNotNull(receipt(done))} - 40"
            runtime.submitOnce("trip", "net", prompt(expression), "trip-net")
            val total = await(task("net"))
            assertEquals("568", receipt(total))
            assertEquals("568", total.messages.last().text.trim())
            root.resolve("receipt-ready").writeText("ready")
            kotlinx.coroutines.awaitCancellation()
        }
    }
}
