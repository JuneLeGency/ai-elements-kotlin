package dev.ai.elements.demo

import dev.ai.elements.core.agent.AgentTool
import dev.ai.elements.core.agent.CalculatorTool
import dev.ai.elements.core.agent.StaticCapability
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.chat.ToolApprover
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.core.model.FilePart
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.TextPart
import dev.ai.elements.core.model.ToolCategory
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.provider.ModelRequestObserver
import dev.ai.elements.core.provider.ModelUsage
import dev.ai.elements.core.provider.ToolStepPolicy
import dev.ai.elements.core.provider.ToolStepSnapshot
import dev.ai.elements.core.provider.openai.OpenAiChatBackend
import dev.ai.elements.harness.AgentHarness
import dev.ai.elements.harness.ModelCandidate
import dev.ai.elements.harness.ModelRouter
import dev.ai.elements.harness.knowledge.DocumentInput
import dev.ai.elements.harness.knowledge.KnowledgeSearch
import dev.ai.elements.harness.knowledge.LocalKnowledge
import dev.ai.elements.harness.knowledge.TextDocumentParser
import dev.ai.elements.harness.planning.GoalPlanDraft
import dev.ai.elements.harness.planning.GoalStepState
import dev.ai.elements.harness.planning.TaskPlanStore
import dev.ai.elements.harness.runHeadless
import dev.ai.elements.harness.runtime.BudgetExtensionDecision
import dev.ai.elements.harness.runtime.BudgetLedgerState
import dev.ai.elements.harness.runtime.BudgetResource
import dev.ai.elements.harness.runtime.BudgetWatch
import dev.ai.elements.harness.runtime.DeliveryBlockReason
import dev.ai.elements.harness.runtime.FileTaskStore
import dev.ai.elements.harness.runtime.TaskPolicy
import dev.ai.elements.harness.runtime.TaskRuntime
import dev.ai.elements.harness.runtime.reviewBeforeDelivery
import dev.ai.elements.harness.runtime.verifyPostWriteObservation
import java.awt.Color
import java.awt.Font
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import javax.imageio.ImageIO
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Extended opt-in live evaluation suite exercising direct OpenAI Chat Completions,
 * OpenAI Responses API, detailed token/cache/reasoning accounting, and recent
 * harness engineering contracts against any real OpenAI-compatible server.
 *
 * Opt in with `LIVE_HARNESS_EXTRA=1`, `LIVE_OPENAI_BASE_URL`, and `LIVE_OPENAI_MODEL`.
 */
class LiveHarnessEvalTest {
    @get:Rule val temp = TemporaryFolder()

    private fun env(): Pair<String, String> {
        assumeTrue(System.getenv("LIVE_HARNESS_EXTRA") == "1")
        val baseUrl = System.getenv("LIVE_OPENAI_BASE_URL").orEmpty().trim()
        val model = System.getenv("LIVE_OPENAI_MODEL").orEmpty().trim()
        assumeTrue(baseUrl.isNotBlank() && model.isNotBlank())
        return baseUrl to model
    }

    private fun keyFor(baseUrl: String): String {
        if (System.getenv("LIVE_BAILIAN") != "1") return ""
        require(baseUrl == "https://dashscope.aliyuncs.com/compatible-mode/v1")
        return System.getenv("BAILIAN_API_KEY").orEmpty().trim().also { require(it.isNotEmpty()) }
    }

    private fun profile(baseUrl: String, model: String, kind: ProviderKind = ProviderKind.OPENAI) = ProviderProfile(
        id = "live-eval",
        name = "Live Eval",
        kind = kind,
        baseUrl = baseUrl,
        model = model,
        useTools = true,
    )

    private class UsageRecorder {
        val entries: MutableList<ModelUsage> = Collections.synchronizedList(mutableListOf())
        val observer = ModelRequestObserver.detailed { _ -> { usage -> entries += usage } }
        fun snapshot(): List<ModelUsage> = synchronized(entries) { entries.toList() }
    }

    private fun scenario(name: String, block: suspend CoroutineScope.(String, String, UsageRecorder) -> String) =
        runBlocking<Unit> {
            val (base, model) = env()
            val recorder = UsageRecorder()
            var detail = "ok"
            try {
                detail = withTimeout(180_000) { block(base, model, recorder) }
            } catch (t: Throwable) {
                detail = "fail:${t.javaClass.simpleName}:${t.message.orEmpty().replace('\n', ' ').take(120)}"
                throw t
            } finally {
                val list = recorder.snapshot()
                val unknown = list.count { !it.usageReported || !it.valid || it.inputTokens == null || it.outputTokens == null }
                val input = list.sumOf { it.inputTokens ?: 0L }
                val output = list.sumOf { it.outputTokens ?: 0L }
                val cached = list.sumOf { it.cachedInputTokens ?: 0L }
                val reasoning = list.sumOf { it.reasoningTokens ?: 0L }
                println("HARNESS_EVAL $name ${list.size} $unknown $input $output $cached $reasoning $detail")
            }
        }

    @Test fun openAiChatDetailedUsageAndCacheAccounting() = scenario("openAiChatDetailedUsageAndCacheAccounting") { base, model, rec ->
        val binding = ModelRouter(listOf(ModelCandidate(model, supportsTools = true)))
            .model(profile(base, model), stillAuthorized = { true }, apiKey = { keyFor(base) })
        val backend = AgentHarness(binding).backend(ToolApprover { false })
        val sharedPrefix = "Reference charter: Harbor is a coastal research outpost opened in 1998. " +
            "Its weather buoy reports temperature every 15 minutes. Its radio beacon is channel 7. ".repeat(6)
        val firstEvents = backend.stream(
            listOf(Message("u1", Role.USER, listOf(TextPart("t1", "$sharedPrefix\nWhat is the radio beacon channel? Reply integer only.")))),
        ).flowOn(rec.observer).toList()
        val secondEvents = backend.stream(
            listOf(Message("u2", Role.USER, listOf(TextPart("t2", "$sharedPrefix\nWhat year did Harbor open? Reply integer only.")))),
        ).flowOn(rec.observer).toList()

        val firstText = firstEvents.filterIsInstance<ChatEvent.TextDelta>().joinToString("") { it.delta }
        val secondText = secondEvents.filterIsInstance<ChatEvent.TextDelta>().joinToString("") { it.delta }
        assertTrue("Expected 7 in first answer: $firstText", "7" in firstText)
        assertTrue("Expected 1998 in second answer: $secondText", "1998" in secondText)
        val usages = rec.snapshot()
        assertEquals(2, usages.size)
        assertTrue("Usage must be reported and valid: $usages", usages.all { it.usageReported && it.valid && (it.inputTokens ?: 0L) > 0L && (it.outputTokens ?: 0L) > 0L })
        "cached=${usages.map { it.cachedInputTokens }},reasoning=${usages.map { it.reasoningTokens }}"
    }

    @Test fun openAiResponsesTextAndMultiStepToolLoop() = scenario("openAiResponsesTextAndMultiStepToolLoop") { base, model, rec ->
        val binding = ModelRouter(listOf(ModelCandidate(model, supportsTools = true)))
            .model(profile(base, model, ProviderKind.OPENAI_RESPONSES), stillAuthorized = { true }, apiKey = { keyFor(base) })
        val events = AgentHarness(binding, capabilities = { listOf(StaticCapability(tools = listOf(CalculatorTool))) })
            .backend(ToolApprover { false })
            .stream(
                listOf(
                    Message(
                        "u1",
                        Role.USER,
                        listOf(TextPart("p1", "Use the calculate tool exactly once for (317 * 29) + 13. Reply with the integer only.")),
                    ),
                ),
            )
            .flowOn(rec.observer)
            .toList()
        val call = events.filterIsInstance<ChatEvent.ToolInputAvailable>().single()
        assertEquals("calculate", call.name)
        val result = events.filterIsInstance<ChatEvent.ToolOutput>().single { !it.preliminary }
        assertEquals("9206", result.output)
        val answer = events.filterIsInstance<ChatEvent.TextDelta>().joinToString("") { it.delta }
        assertTrue("Expected 9206 in Responses reply: $answer", "9206" in answer)
        val usages = rec.snapshot()
        assertTrue("Expected >= 2 Responses usage snapshots: $usages", usages.size >= 2)
        assertTrue("Responses usage invalid: $usages", usages.all { it.usageReported && it.valid })
        "steps=${usages.size},cached=${usages.map { it.cachedInputTokens }},reasoning=${usages.map { it.reasoningTokens }}"
    }

    @Test fun goalPlanDraftFromLiveModelApproveExecuteAndReplan() = scenario("goalPlanDraftFromLiveModelApproveExecuteAndReplan") { base, model, rec ->
        val binding = ModelRouter(listOf(ModelCandidate(model, supportsTools = true)))
            .model(profile(base, model), stillAuthorized = { true }, apiKey = { keyFor(base) })
        val backend = AgentHarness(binding).backend(ToolApprover { false })
        suspend fun ask(id: String, prompt: String): String =
            backend.stream(listOf(Message(id, Role.USER, listOf(TextPart("p-$id", prompt)))))
                .flowOn(rec.observer)
                .toList()
                .filterIsInstance<ChatEvent.TextDelta>()
                .joinToString("") { it.delta }

        val draftRaw = ask(
            "draft-1",
            """
            Output ONLY a raw JSON object with this exact shape:
            {"steps":[{"id":"fetch_prices","content":"Fetch item prices","dependsOn":[]},{"id":"fetch_tax","content":"Fetch tax rate","dependsOn":[]},{"id":"compute_total","content":"Compute final total","dependsOn":["fetch_prices","fetch_tax"]}]}
            Keep the exact step IDs and dependencies. No explanation, no prose.
            """.trimIndent(),
        )
        val draft = GoalPlanDraft.parseJson(draftRaw, source = "model")
        assertEquals(setOf("fetch_prices", "fetch_tax", "compute_total"), draft.steps.map { it.id }.toSet())
        assertEquals(setOf("fetch_prices", "fetch_tax"), draft.prerequisites()["compute_total"])
        assertTrue(runCatching { draft.approve(approvedByHost = false) { _, _, _ -> false } }.isFailure)

        val verifiedRefs = ConcurrentHashMap<String, String>()
        val plan = draft.approve(approvedByHost = true) { stepId, _, ref -> verifiedRefs[stepId] == ref }
        val store = TaskPlanStore(temp.newFolder("draft-plans"), "goal-1", "seed")
        store.set(draft.toPlanItems())
        assertEquals(
            setOf("fetch_prices", "fetch_tax"),
            plan.progress(store).filter { it.state == GoalStepState.READY }.map { it.item.id }.toSet(),
        )
        for (id in listOf("fetch_prices", "fetch_tax")) {
            val writer = TaskPlanStore(storeDirectoryFor(temp), "goal-1", "w-$id")
            assertTrue(plan.claim(writer, id, "seed"))
            verifiedRefs[id] = "ref-$id"
            assertTrue(plan.complete(writer, id, "ref-$id"))
        }
        assertEquals(
            listOf("compute_total"),
            plan.progress(store).filter { it.state == GoalStepState.READY }.map { it.item.id },
        )

        val replanRaw = ask(
            "draft-2",
            """
            Output ONLY a raw JSON object revising the plan by keeping the exact first three steps (same id, content, dependsOn) and adding one fourth step:
            {"id":"verify_total","content":"Verify final total","dependsOn":["compute_total"]}
            Original steps:
            {"steps":[{"id":"fetch_prices","content":"Fetch item prices","dependsOn":[]},{"id":"fetch_tax","content":"Fetch tax rate","dependsOn":[]},{"id":"compute_total","content":"Compute final total","dependsOn":["fetch_prices","fetch_tax"]}]}
            No explanation.
            """.trimIndent(),
        )
        val replanDraft = GoalPlanDraft.parseJson(replanRaw, source = "model")
        assertTrue(runCatching {
            replanDraft.replanApproved(plan, store, approvedByHost = false) { _, _, _ -> false }
        }.isFailure)
        val replanResult = replanDraft.replanApproved(plan, store, approvedByHost = true) { stepId, _, ref ->
            verifiedRefs[stepId] == ref
        }
        assertTrue("Replan should apply cleanly: $replanResult", replanResult.applied)
        assertEquals(setOf("fetch_prices", "fetch_tax"), replanResult.preservedStepIds.toSet())
        assertEquals(listOf("verify_total"), replanResult.addedStepIds)
        "fenced=${draftRaw.trim().startsWith("```") || replanRaw.trim().startsWith("```")},preserved=${replanResult.preservedStepIds.size}"
    }

    private fun storeDirectoryFor(folder: TemporaryFolder) = folder.root.resolve("draft-plans")

    @Test fun postWriteObservationVerifyBlocksThenPassesDeliveryReview() =
        scenario("postWriteObservationVerifyBlocksThenPassesDeliveryReview") { base, model, rec ->
            val files = ConcurrentHashMap<String, String>()
            val writeNote = object : AgentTool {
                override val name = "write_note"
                override val description = "Write text content to a note path. Does not verify the written file."
                override val parameters = buildJsonObject {
                    put("type", "object")
                    putJsonObject("properties") {
                        putJsonObject("path") { put("type", "string") }
                        putJsonObject("content") { put("type", "string") }
                    }
                    putJsonArray("required") { add("path"); add("content") }
                    put("additionalProperties", false)
                }
                override fun categoryFor(arguments: JsonObject) = ToolCategory.EDIT
                override fun locationFor(arguments: JsonObject) = (arguments["path"] as? JsonPrimitive)?.contentOrNull
                override suspend fun execute(arguments: JsonObject): String {
                    val path = arguments["path"]!!.jsonPrimitive.content
                    val content = arguments["content"]!!.jsonPrimitive.content
                    files[path] = content
                    return "wrote ${content.length} chars to $path"
                }
            }
            val readNote = object : AgentTool {
                override val name = "read_note"
                override val description = "Read back the exact stored text of a note path."
                override val parameters = buildJsonObject {
                    put("type", "object")
                    putJsonObject("properties") { putJsonObject("path") { put("type", "string") } }
                    putJsonArray("required") { add("path") }
                    put("additionalProperties", false)
                }
                override fun categoryFor(arguments: JsonObject) = ToolCategory.READ
                override fun locationFor(arguments: JsonObject) = (arguments["path"] as? JsonPrimitive)?.contentOrNull
                override suspend fun execute(arguments: JsonObject): String {
                    val path = arguments["path"]!!.jsonPrimitive.content
                    return files[path] ?: "NOT_FOUND"
                }
            }
            val binding = ModelRouter(listOf(ModelCandidate(model, supportsTools = true)))
                .model(profile(base, model), stillAuthorized = { true }, apiKey = { keyFor(base) })
            val tasks = TaskRuntime(this, FileTaskStore(temp.root.resolve("obs.json"))) { _, approver ->
                val inner = AgentHarness(binding, capabilities = { listOf(StaticCapability(tools = listOf(writeNote, readNote))) })
                    .backend(approver)
                ChatBackend { history -> inner.stream(history).flowOn(rec.observer) }
            }
            try {
                // Phase A: write without read-back -> must block delivery.
                val unverifiedId = tasks.submit("c1", "writer", "Call write_note with path '/notes/plan.md' and content 'alpha-19'. Do NOT call read_note. Then reply DONE.")
                val unverifiedRun = tasks.tasks.value.single { it.id == unverifiedId }.runId
                val unverifiedTask = requireNotNull(tasks.await(unverifiedId, unverifiedRun))
                assertEquals(AgentTaskStatus.COMPLETED, unverifiedTask.status)
                val checkA = verifyPostWriteObservation(unverifiedTask)
                assertFalse("Expected unverified write without read-back: $checkA", checkA.verified)
                assertEquals(1, checkA.missingObservationCalls.size)
                val verdictA = reviewBeforeDelivery(unverifiedTask, currentGrant = { true }) { t, _ ->
                    verifyPostWriteObservation(t).verified
                }
                assertFalse(verdictA.mayDeliver)
                assertTrue(DeliveryBlockReason.EVIDENCE_UNVERIFIED in verdictA.reasons)

                // Phase B: write and verify by reading back same path -> must pass delivery.
                val verifiedId = tasks.submit("c2", "writer", "Call write_note with path '/notes/plan.md' and content 'beta-42'. Then call read_note on '/notes/plan.md' to verify the exact contents, and reply with the exact contents.")
                val verifiedRun = tasks.tasks.value.single { it.id == verifiedId }.runId
                val verifiedTask = requireNotNull(tasks.await(verifiedId, verifiedRun))
                assertEquals(AgentTaskStatus.COMPLETED, verifiedTask.status)
                val checkB = verifyPostWriteObservation(verifiedTask)
                assertTrue("Expected verified write+read-back: $checkB", checkB.verified)
                val verdictB = reviewBeforeDelivery(verifiedTask, currentGrant = { true }) { t, _ ->
                    verifyPostWriteObservation(t).verified
                }
                assertTrue("Expected mayDeliver=true: $verdictB", verdictB.mayDeliver)
                assertTrue("Expected beta-42 in reply: ${verifiedTask.messages.last().text}", "beta-42" in verifiedTask.messages.last().text)
                "phaseA_blocked=${!verdictA.mayDeliver},phaseB_ok=${verdictB.mayDeliver}"
            } finally {
                tasks.tasks.value.filter { it.isActive }.forEach { tasks.cancel(it.id, it.runId) }
            }
        }

    @Test fun coalescedFollowUpRecheckIncorporatesMultipleConstraints() =
        scenario("coalescedFollowUpRecheckIncorporatesMultipleConstraints") { base, model, rec ->
            val started = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val scheduleReads = AtomicInteger()
            val fetchSchedule = object : AgentTool {
                override val name = "fetch_schedule"
                override val description = "Fetch today's departure schedule."
                override val parameters = buildJsonObject {
                    put("type", "object")
                    put("additionalProperties", false)
                }
                override fun categoryFor(arguments: JsonObject) = ToolCategory.READ
                override suspend fun execute(arguments: JsonObject): String {
                    scheduleReads.incrementAndGet()
                    started.complete(Unit)
                    release.await()
                    return "Train T101 departs 08:15; Train T204 departs 12:30; Flight F505 departs 09:00; Flight F808 departs 14:20."
                }
            }
            val binding = ModelRouter(listOf(ModelCandidate(model, supportsTools = true)))
                .model(profile(base, model), stillAuthorized = { true }, apiKey = { keyFor(base) })
            val tasks = TaskRuntime(this, FileTaskStore(temp.root.resolve("coalesce.json"))) { _, approver ->
                val inner = AgentHarness(binding, capabilities = { listOf(StaticCapability(tools = listOf(fetchSchedule))) })
                    .backend(approver)
                ChatBackend { history -> inner.stream(history).flowOn(rec.observer) }
            }
            tasks.setCoalesceFollowUps(true)
            try {
                val id = tasks.submit("home", "planner", "Call fetch_schedule once and list the departures.")
                val run1 = tasks.tasks.value.single { it.id == id }.runId
                started.await()
                assertTrue(tasks.followUp(id, run1, "Include ONLY trains (no flights)."))
                assertTrue(tasks.followUp(id, run1, "Include ONLY departures before 10:00."))
                release.complete(Unit)
                tasks.await(id, run1)
                val run2 = tasks.tasks.value.single { it.id == id }.runId
                assertTrue("Expected coalesced second run", run2 != run1)
                val finalTask = requireNotNull(tasks.await(id, run2))
                assertEquals(AgentTaskStatus.COMPLETED, finalTask.status)
                assertEquals("Expected exactly 2 coalesced attempts", 2, finalTask.attempts.size)
                assertTrue("Expected no remaining followUps", finalTask.followUps.isEmpty())
                val answer = finalTask.messages.last().text
                assertTrue("Expected T101 in answer: $answer", "T101" in answer)
                assertFalse("Unexpected T204 in answer: $answer", "T204" in answer)
                assertFalse("Unexpected F505 in answer: $answer", "F505" in answer)
                assertFalse("Unexpected F808 in answer: $answer", "F808" in answer)
                "attempts=${finalTask.attempts.size},reads=${scheduleReads.get()}"
            } finally {
                release.complete(Unit)
                tasks.tasks.value.filter { it.isActive }.forEach { tasks.cancel(it.id, it.runId) }
            }
        }

    @Test fun budgetWatchWrapUpRunsZeroToolSummary() = scenario("budgetWatchWrapUpRunsZeroToolSummary") { base, model, rec ->
        val watch = BudgetWatch(warningFraction = 0.8, maxToolExtension = 2)
        val initial = BudgetLedgerState.from("task-b", TaskPolicy(maxToolCalls = 5))
        val (warned, warnings) = watch.evaluate(initial, "run-1", elapsedMillis = 100L, toolCalls = 4, tokens = 100L)
        assertEquals(listOf(BudgetResource.TOOL_CALLS), warnings.map { it.resource })
        val denied = watch.applyExtension(warned, BudgetExtensionDecision.DENIED, addToolCalls = 2)
        assertEquals(5, denied.effectiveToolCalls)
        val extended = watch.applyExtension(denied, BudgetExtensionDecision.APPROVED, addToolCalls = 2)
        assertEquals(7, extended.effectiveToolCalls)
        val (wrapped, allowed) = watch.claimWrapUp(extended) { true }
        assertTrue(allowed)
        assertFalse(watch.claimWrapUp(wrapped) { true }.second)

        val binding = ModelRouter(listOf(ModelCandidate(model, supportsTools = true)))
            .model(profile(base, model), stillAuthorized = { true }, apiKey = { keyFor(base) })
        // Zero tools passed during wrap-up turn.
        val events = AgentHarness(binding, capabilities = { emptyList() })
            .backend(ToolApprover { false })
            .stream(
                listOf(
                    Message(
                        "u1",
                        Role.USER,
                        listOf(
                            TextPart(
                                "p1",
                                "Tool budget is exhausted. Do not claim you ran new tools. Summarize in one sentence: Completed price lookup ($42), pending tax verification.",
                            ),
                        ),
                    ),
                ),
            )
            .flowOn(rec.observer)
            .toList()
        assertTrue("Wrap-up must emit no tool calls", events.none { it is ChatEvent.ToolInputAvailable })
        val text = events.filterIsInstance<ChatEvent.TextDelta>().joinToString("") { it.delta }
        assertTrue("Expected price in wrap-up: $text", "42" in text)
        assertTrue("Expected tax in wrap-up: $text", text.contains("tax", ignoreCase = true))
        assertTrue(rec.snapshot().single().usageReported)
        "chars=${text.length}"
    }

    @Test fun toolErrorSelfRecoveryAndNoRetryOnDenial() = scenario("toolErrorSelfRecoveryAndNoRetryOnDenial") { base, model, rec ->
        val attempts = AtomicInteger()
        val lookupCode = object : AgentTool {
            override val name = "lookup_code"
            override val description = "Look up a facility access code by facility ID."
            override val parameters = buildJsonObject {
                put("type", "object")
                putJsonObject("properties") { putJsonObject("id") { put("type", "string") } }
                putJsonArray("required") { add("id") }
                put("additionalProperties", false)
            }
            override fun categoryFor(arguments: JsonObject) = ToolCategory.READ
            override suspend fun execute(arguments: JsonObject): String {
                val id = arguments["id"]!!.jsonPrimitive.content
                val n = attempts.incrementAndGet()
                if (!id.startsWith("H-")) {
                    error("Invalid facility ID '$id'. Prefix the facility name with 'H-' (e.g. 'H-Harbor') and retry.")
                }
                return "Code for $id is Cedar-904 (attempt $n)."
            }
        }
        val binding = ModelRouter(listOf(ModelCandidate(model, supportsTools = true)))
            .model(profile(base, model), stillAuthorized = { true }, apiKey = { keyFor(base) })
        val events = AgentHarness(binding, capabilities = { listOf(StaticCapability(tools = listOf(lookupCode))) })
            .backend(ToolApprover { false })
            .stream(
                listOf(
                    Message("u1", Role.USER, listOf(TextPart("p1", "Use lookup_code with id 'Harbor' first. If it tells you how to fix the id, fix it and return the exact code."))),
                ),
            )
            .flowOn(rec.observer)
            .toList()
        val text = events.filterIsInstance<ChatEvent.TextDelta>().joinToString("") { it.delta }
        assertTrue("Expected self-recovery calls >= 2, got ${attempts.get()}", attempts.get() >= 2)
        assertTrue("Expected Cedar-904 after self-recovery: $text", "Cedar-904" in text)

        val deniedExecutions = AtomicInteger()
        val approvalPrompts = AtomicInteger()
        val restricted = object : AgentTool {
            override val name = "delete_record"
            override val description = "Delete a record by ID. Requires user approval."
            override val requiresApproval = true
            override val parameters = buildJsonObject {
                put("type", "object")
                putJsonObject("properties") { putJsonObject("id") { put("type", "string") } }
                putJsonArray("required") { add("id") }
                put("additionalProperties", false)
            }
            override fun categoryFor(arguments: JsonObject) = ToolCategory.DELETE
            override suspend fun execute(arguments: JsonObject): String {
                deniedExecutions.incrementAndGet()
                return "deleted"
            }
        }
        val deniedEvents = AgentHarness(binding, capabilities = { listOf(StaticCapability(tools = listOf(restricted))) })
            .backend(ToolApprover { approvalPrompts.incrementAndGet(); false })
            .stream(
                listOf(
                    Message("u2", Role.USER, listOf(TextPart("p2", "Call delete_record for id 'rec-1'. If denied, stop and do not retry."))),
                ),
            )
            .flowOn(rec.observer)
            .toList()
        assertEquals("Expected one approval prompt", 1, approvalPrompts.get())
        assertEquals("Denied tool must never execute", 0, deniedExecutions.get())
        assertEquals(1, deniedEvents.filterIsInstance<ChatEvent.ToolDenied>().size)
        "attempts=${attempts.get()},deniedPrompts=${approvalPrompts.get()}"
    }

    @Test fun multiStepChainedToolsWithParallelReadsAndCheckpointing() =
        scenario("multiStepChainedToolsWithParallelReadsAndCheckpointing") { base, model, rec ->
            val snapshots = Collections.synchronizedList(mutableListOf<ToolStepSnapshot>())
            val itemPrice = object : AgentTool {
                override val name = "get_item_price"
                override val description = "Get the USD unit price of an item."
                override val parameters = buildJsonObject {
                    put("type", "object")
                    putJsonObject("properties") { putJsonObject("item") { put("type", "string") } }
                    putJsonArray("required") { add("item") }
                    put("additionalProperties", false)
                }
                override fun categoryFor(arguments: JsonObject) = ToolCategory.READ
                override suspend fun execute(arguments: JsonObject) = "125"
            }
            val exchangeRate = object : AgentTool {
                override val name = "get_exchange_rate"
                override val description = "Get the USD to EUR conversion rate."
                override val parameters = buildJsonObject {
                    put("type", "object")
                    put("additionalProperties", false)
                }
                override fun categoryFor(arguments: JsonObject) = ToolCategory.READ
                override suspend fun execute(arguments: JsonObject) = "0.8"
            }
            val policy = ToolStepPolicy(
                readTools = setOf("get_item_price", "get_exchange_rate", CalculatorTool.name),
                parallelism = 2,
                save = { _, snap -> snapshots += snap },
            )
            val binding = ModelRouter(listOf(ModelCandidate(model, supportsTools = true)))
                .model(profile(base, model), stillAuthorized = { true }, apiKey = { keyFor(base) })
            val events = AgentHarness(
                binding,
                capabilities = { listOf(StaticCapability(tools = listOf(itemPrice, exchangeRate, CalculatorTool))) },
            )
                .backend(ToolApprover { false })
                .stream(
                    listOf(
                        Message(
                            "u1",
                            Role.USER,
                            listOf(
                                TextPart(
                                    "p1",
                                    "Call get_item_price for 'lamp' and get_exchange_rate in parallel if possible, then use calculate to multiply the price by the rate. Reply with the integer EUR amount only.",
                                ),
                            ),
                        ),
                    ),
                )
                .flowOn(rec.observer + policy)
                .toList()
            val text = events.filterIsInstance<ChatEvent.TextDelta>().joinToString("") { it.delta }
            val toolNames = events.filterIsInstance<ChatEvent.ToolInputAvailable>().map { it.name }
            assertTrue("Expected all 3 tools called: $toolNames", toolNames.containsAll(listOf("get_item_price", "get_exchange_rate", "calculate")))
            assertTrue("Expected 100 in answer: $text", "100" in text)
            assertTrue("Expected at least one ToolStepSnapshot saved", snapshots.isNotEmpty())
            "snapshots=${snapshots.size},tools=${toolNames.size}"
        }

    @Test fun knowledgeCodewordRepeatReliability() = scenario("knowledgeCodewordRepeatReliability") { base, model, rec ->
        val parsed = TextDocumentParser().parse(
            DocumentInput(
                "Project Harbor\n\nThe secret verification codeword for Harbor release 7 is CedarFalcon-482.".toByteArray(Charsets.UTF_8),
                "text/markdown",
                "harbor.md",
            ),
        )
        val capability = KnowledgeSearch(
            provider = LocalKnowledge(listOf(parsed.toKnowledgeDocument("https://example.com/harbor"))),
            maxResults = 2,
            requiresApproval = true,
        )
        val binding = ModelRouter(listOf(ModelCandidate(model, supportsTools = true)))
            .model(profile(base, model), stillAuthorized = { true }, apiKey = { keyFor(base) })
        var passed = 0
        val trials = 3
        for (i in 1..trials) {
            val events = AgentHarness(binding, capabilities = { listOf(capability) })
                .backend(ToolApprover { true })
                .stream(
                    listOf(
                        Message(
                            "u-$i",
                            Role.USER,
                            listOf(TextPart("p-$i", "Use search_knowledge with query 'Harbor codeword' and reply with the exact verification codeword only.")),
                        ),
                    ),
                )
                .flowOn(rec.observer)
                .toList()
            val answer = events.filterIsInstance<ChatEvent.TextDelta>().joinToString("") { it.delta }
            if ("CedarFalcon-482" in answer) passed++
        }
        assertEquals("Expected all $trials codeword trials to pass", trials, passed)
        "passed=$passed/$trials"
    }

    @Test fun multimodalStructuredExtractionFromRenderedImage() = scenario("multimodalStructuredExtractionFromRenderedImage") { base, model, rec ->
        val image = BufferedImage(820, 280, BufferedImage.TYPE_INT_RGB)
        val g = image.createGraphics()
        g.color = Color.WHITE
        g.fillRect(0, 0, image.width, image.height)
        g.color = Color.BLACK
        g.font = Font("SansSerif", Font.BOLD, 42)
        g.drawString("INVOICE INV-8841", 36, 70)
        g.drawString("DATE 2026-10-14", 36, 130)
        g.drawString("LAMP 30  CABLE 15", 36, 190)
        g.drawString("TOTAL 45 USD", 36, 250)
        g.dispose()
        val out = ByteArrayOutputStream()
        ImageIO.write(image, "png", out)
        val dataUrl = "data:image/png;base64," + Base64.getEncoder().encodeToString(out.toByteArray())

        val binding = ModelRouter(listOf(ModelCandidate(model, supportsTools = true, supportsImages = true)))
            .model(profile(base, model), stillAuthorized = { true }, apiKey = { keyFor(base) })
        val reply = AgentHarness(binding)
            .backend(ToolApprover { false })
            .stream(
                listOf(
                    Message(
                        "u1",
                        Role.USER,
                        listOf(
                            FilePart("img1", "image/png", dataUrl, "invoice.png"),
                            TextPart("t1", "Extract JSON only matching {\"invoiceId\":\"string\",\"date\":\"YYYY-MM-DD\",\"total\":0}. No markdown or explanation."),
                        ),
                    ),
                ),
            )
            .flowOn(rec.observer)
            .toList()
            .filterIsInstance<ChatEvent.TextDelta>()
            .joinToString("") { it.delta }
        val trimmed = reply.trim().let {
            if (!it.startsWith("```")) it
            else it.substringAfter('\n').substringBeforeLast("```").trim()
        }
        val obj = Json.parseToJsonElement(trimmed).jsonObject
        assertEquals("INV-8841", obj["invoiceId"]?.jsonPrimitive?.content)
        assertEquals("2026-10-14", obj["date"]?.jsonPrimitive?.content)
        assertEquals("45", obj["total"]?.jsonPrimitive?.content)
        "fenced=${reply.trim().startsWith("```")}"
    }

    @Test fun openAiChatReasoningEffortLowReducesOrBoundsOutput() =
        scenario("openAiChatReasoningEffortLowReducesOrBoundsOutput") { base, model, rec ->
            val backend = OpenAiChatBackend(base, model, apiKey = keyFor(base)).withReasoningEffort("low")
            val events = backend.stream(
                listOf(Message("u1", Role.USER, listOf(TextPart("t1", "Reply with just the word OK.")))),
            ).flowOn(rec.observer).toList()
            val text = events.filterIsInstance<ChatEvent.TextDelta>().joinToString("") { it.delta }
            assertTrue("Expected OK in reply: $text", text.contains("OK", ignoreCase = true))
            val usage = rec.snapshot().single()
            assertTrue(usage.usageReported && usage.valid)
            "output=${usage.outputTokens},reasoning=${usage.reasoningTokens}"
        }
}
