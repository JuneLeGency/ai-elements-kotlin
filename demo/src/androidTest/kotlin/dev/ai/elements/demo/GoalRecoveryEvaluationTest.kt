package dev.ai.elements.demo

import androidx.test.platform.app.InstrumentationRegistry
import dev.ai.elements.core.agent.CalculatorTool
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.harness.scheduler.ReadRecoveryWorker
import dev.ai.elements.core.provider.openai.OpenAiChatBackend
import dev.ai.elements.harness.planning.ClaimTransfer
import dev.ai.elements.harness.planning.GoalPlanDraft
import dev.ai.elements.harness.planning.GoalStepState
import dev.ai.elements.harness.planning.TaskPlanStore
import dev.ai.elements.harness.ProviderErrorKind
import dev.ai.elements.harness.runHeadless
import dev.ai.elements.harness.runtime.readFailureKind
import dev.ai.elements.harness.runtime.gatedTaskPolicy
import dev.ai.elements.harness.runtime.queuedRetryParent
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
        val queueFault = args.getString("queuedRetry") == "true"
        val runner = ReadOnlyTaskRunner(this, FileTaskStore(root.resolve("tasks.json")), maxRetries = 3, policy = gatedTaskPolicy({
            TaskPolicy(allowLocalRestart = true, allowedTools = setOf("calculate"),
                readOnlyTools = setOf("calculate"), maxToolCalls = 1)
        }) { row ->
            if (queueFault && phase == "offline" && row.attempts.size == 3) "fixture-hold" else null
        }, signal = { task ->
            // Only this fixture knows which request was dropped by the relay.
            when {
                task.agent != "hotel" -> ReadRecoverySignal.STOP
                phase == "offline" && task.status == AgentTaskStatus.INTERRUPTED -> ReadRecoverySignal.AVAILABLE
                phase == "offline" -> ReadRecoverySignal.OFFLINE
                else -> ReadRecoverySignal.STOP
            }
        }) { _, approver ->
            OpenAiChatBackend(endpoint, model, tools = listOf(CalculatorTool), approver = approver, extraHeaders = headers)
        }
        val runtime = runner.runtime
        fun task(id: String) = runtime.tasks.value.single { it.agent == id }
        suspend fun await(row: AgentTask) = requireNotNull(runtime.await(row.id, row.runId))
        fun verify(id: String, writer: String, reference: String) =
            tripProof(runtime.tasks.value, id, writer, reference)
        withTimeout(180_000) {
            runtime.restore()
            val draft = if (phase == "prepare") {
                check(!draftFile.exists() && runtime.tasks.value.isEmpty())
                val raw = runHeadless(OpenAiChatBackend(endpoint, model, extraHeaders = headers),
                    "Plan a trip budget for 3 rail tickets at 86 each and 2 hotel nights at 175 each. " +
                        "Return JSON only with a steps array, exactly three objects in order rail, hotel, total. " +
                        "Each has id, content (short task description), dependsOn (array of prerequisite IDs). " +
                        "Minimize dependencies so independent work can run concurrently.").text
                tripDraft(raw).also {
                    draftFile.writeText(raw)
                    store("seed").set(it.toPlanItems())
                }
            } else tripDraft(draftFile.readText())
            // The host binds operations by validated ID. Never execute the model's free-form text.
            val plan = draft.approve(true, ::verify)
            val revision = root.resolve("revision.json")
            fun revise(raw: String): GoalPlanDraft {
                val proposed = tripDraft(raw, "net")
                // Accept only the new aggregation. The previously approved sources cannot be rewritten.
                return draft.copy(steps = draft.steps.take(2) + proposed.steps.last())
            }
            if (phase == "reconcile") {
                val updated = revise(revision.readText()).approve(true, ::verify)
                val total = task("net")
                assertEquals(1, total.attempts.size)
                assertEquals("568", tripReceipt(total))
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
            fun prompt(expression: String) = "Use calculate exactly once for $expression. " +
                "If you already have its result, return the integer immediately without another call."
            suspend fun start(id: String, expression: String): AgentTask {
                val claim = requireNotNull(plan.claimNext(store("$id-1")))
                assertEquals(id, claim.item.id)
                runtime.submitOnce("trip", id, prompt(expression), "trip-$id")
                return task(id)
            }
            if (phase == "prepare") {
                val rail = await(start("rail", "3 * 86"))
                assertEquals("rail status=${rail.status} failure=${rail.attempts.last().failure} " +
                    "calls=${rail.attempts.last().toolCalls}", "258", tripReceipt(rail))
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
            if (phase == "offline") {
                assertEquals(GoalStepState.RUNNING, before.getValue("hotel").state)
                assertEquals(GoalStepState.BLOCKED, before.getValue("total").state)
                assertNull(plan.claimNext(store("early")))
                assertEquals(AgentTaskStatus.INTERRUPTED, hotel.status)
                assertTrue(plan.retryInterrupted(store("hotel-2"), "hotel", "hotel-1", true))
                assertEquals(ReadRecoveryResult.WAIT_FOR_NETWORK, runner.recover(hotel.id, hotel.runId))
                val failed = task("hotel")
                assertEquals(AgentTaskStatus.FAILED, failed.status)
                assertEquals(2, failed.attempts.size)
                assertEquals(ProviderErrorKind.NETWORK, failed.attempts.last().readFailureKind)
                val boot = android.provider.Settings.Global.getInt(app.contentResolver, android.provider.Settings.Global.BOOT_COUNT)
                check(app.getSharedPreferences("trip-wake", android.content.Context.MODE_PRIVATE).edit()
                    .putString("id", failed.id).putString("run", failed.runId)
                    .putInt("port", port).putInt("boot", boot)
                    .putString("relay", args.getString("fixtureId"))
                    .putLong("expires", System.currentTimeMillis() + 600_000L).commit())
                repeat(2) {
                    ReadRecoveryWorker.enqueue(app, TripRecoveryWorker::class.java, failed.id, failed.runId, 35_000)
                }
                val work = androidx.work.WorkManager.getInstance(app)
                    .getWorkInfosByTag(TripRecoveryWorker::class.java.name).get(10, java.util.concurrent.TimeUnit.SECONDS)
                assertEquals(androidx.work.WorkInfo.State.ENQUEUED, work.single().state)
                if (args.getString("handoff") == "true") {
                    // The task journal still points to the failed run. Lose the process just
                    // after the plan changes ownership and before any new attempt can start.
                    assertEquals(ClaimTransfer.ACQUIRED,
                        plan.transferInterrupted(store("hotel-3"), "hotel", "hotel-2", failed.runId, true))
                    if (queueFault) {
                        check(runtime.restart(failed.id, failed.runId))
                        val persisted = FileTaskStore(root.resolve("tasks.json")).load().single { it.id == failed.id }
                        assertEquals(failed.runId, persisted.queuedRetryParent()?.runId)
                        root.resolve("queued-id").writeText(persisted.runId)
                    }
                    root.resolve("handoff-ready").writeText("ready")
                    kotlinx.coroutines.awaitCancellation()
                }
                return@withTimeout
            }
            assertTrue(root.resolve("worker-done").isFile)
            if (args.getString("handoff") == "true") {
                assertEquals(ClaimTransfer.ALREADY_ACQUIRED.name, root.resolve("transfer-result").readText())
            }
            assertEquals(GoalStepState.VERIFIED, before.getValue("hotel").state)
            assertEquals(GoalStepState.READY, before.getValue("total").state)
            val old = "hotel-2"
            val owner = store("hotel-3")
            assertEquals("hotel-3", before.getValue("hotel").runId)
            val done = hotel
            assertEquals(4, done.attempts.size)
            val rejected = done.attempts[2]
            assertEquals(done.attempts[1].runId, rejected.restartedFrom)
            if (queueFault) assertEquals(root.resolve("queued-id").readText(), rejected.runId)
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
            val expression = "${requireNotNull(tripReceipt(rail))} + ${requireNotNull(tripReceipt(done))} - 40"
            runtime.submitOnce("trip", "net", prompt(expression), "trip-net")
            val total = await(task("net"))
            assertEquals("568", tripReceipt(total))
            assertEquals("568", total.messages.last().text.trim())
            root.resolve("receipt-ready").writeText("ready")
            kotlinx.coroutines.awaitCancellation()
        }
    }
}
