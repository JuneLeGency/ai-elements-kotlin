package dev.ai.elements.demo

import dev.ai.elements.demo.samples.BriefItem
import dev.ai.elements.demo.samples.checkpointStep
import dev.ai.elements.harness.planning.GoalPlan
import dev.ai.elements.harness.planning.GoalDispatch
import dev.ai.elements.harness.planning.GoalDispatchOutcome
import dev.ai.elements.harness.planning.executeReady
import dev.ai.elements.core.chat.ChatBackend
import kotlinx.coroutines.flow.flow
import dev.ai.elements.harness.planning.GoalStepState
import dev.ai.elements.harness.planning.PlanItem
import dev.ai.elements.core.agent.AgentTool
import dev.ai.elements.core.agent.CalculatorTool
import dev.ai.elements.core.agent.StaticCapability
import dev.ai.elements.harness.planning.TaskPlanStore
import dev.ai.elements.harness.planning.TaskStatus
import dev.ai.elements.harness.runtime.TaskOutbox
import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.demo.samples.selectedBrief
import dev.ai.elements.core.agent.Capability
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.ChatBackendException
import dev.ai.elements.core.chat.ToolApprover
import dev.ai.elements.core.chat.ToolDecision
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.core.model.DataPart
import dev.ai.elements.core.model.ToolCategory
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.model.ToolState
import dev.ai.elements.harness.AgentHarness
import dev.ai.elements.harness.AgentIdentity
import dev.ai.elements.harness.FileUserProfileLedgerStore
import dev.ai.elements.harness.ModelBinding
import dev.ai.elements.harness.ModelCandidate
import dev.ai.elements.harness.ModelRouter
import dev.ai.elements.harness.ProfileAction
import dev.ai.elements.harness.ProfileCandidate
import dev.ai.elements.harness.ProfileField
import dev.ai.elements.harness.ProfileProposalStatus
import dev.ai.elements.harness.ProfileSource
import dev.ai.elements.harness.UserProfile
import dev.ai.elements.harness.UserProfileReview
import dev.ai.elements.harness.knowledge.KnowledgeDocument
import dev.ai.elements.harness.knowledge.KnowledgeProvider
import dev.ai.elements.harness.knowledge.KnowledgeSearch
import dev.ai.elements.harness.knowledge.LocalKnowledge
import dev.ai.elements.harness.memory.FileMemoryLedgerStore
import dev.ai.elements.harness.memory.FileMemoryStore
import dev.ai.elements.harness.memory.Memory
import dev.ai.elements.harness.memory.MemoryAction
import dev.ai.elements.harness.memory.MemoryCandidate
import dev.ai.elements.harness.memory.MemoryReview
import dev.ai.elements.harness.memory.MemorySource
import dev.ai.elements.harness.memory.ProposalStatus
import dev.ai.elements.harness.runHeadless
import dev.ai.elements.harness.runtime.FileTaskSpend
import dev.ai.elements.harness.runtime.FileTaskStore
import dev.ai.elements.harness.runtime.EffectJournal
import dev.ai.elements.harness.runtime.EffectStatus
import dev.ai.elements.harness.runtime.ModelPrice
import dev.ai.elements.harness.runtime.SpendLimits
import dev.ai.elements.harness.runtime.TaskPolicy
import dev.ai.elements.harness.runtime.TaskRouter
import dev.ai.elements.harness.runtime.TaskRuntime
import dev.ai.elements.harness.runtime.reportSources
import dev.ai.elements.harness.runtime.interactionFor
import dev.ai.elements.harness.runtime.runSnapshot
import dev.ai.elements.harness.runtime.selectedCapabilities
import java.math.BigDecimal
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Fresh chats and synthetic notes only. Each case exercises an actual model through the public APIs. */
class LivePersonalAgentTest {
    @get:Rule val temp = TemporaryFolder()

    private val model by lazy { requireNotNull(System.getenv("LIVE_OPENAI_MODEL")) }
    private val url by lazy { requireNotNull(System.getenv("LIVE_OPENAI_BASE_URL")) }
    private val profile by lazy { ProviderProfile("eval", "Personal", ProviderKind.OPENAI, url, model, useTools = true) }
    private val router by lazy { ModelRouter(listOf(ModelCandidate(model, supportsTools = true))) }
    private val spend by lazy { FileTaskSpend(temp.root.resolve("spend.json"), "owner") }
    private val limits = SpendLimits(BigDecimal.TEN, BigDecimal.ONE, BigDecimal("0.1"))
    private val rates by lazy { mapOf(model to ModelPrice(BigDecimal.ONE, BigDecimal("2"))) }
    private val deny = ToolApprover { false }
    private val identity = AgentIdentity("host-only", 1, "Juniper", style = "Use concise answers.")

    private suspend fun key(): String {
        if (System.getenv("LIVE_BAILIAN") != "1") return ""
        require(url == "https://dashscope.aliyuncs.com/compatible-mode/v1")
        return requireNotNull(System.getenv("BAILIAN_API_KEY"))
    }

    private fun direct(turn: String) = spend.singleRequest("chat", turn, router, profile, limits, rates, { true }, ::key)

    private fun scenario(name: String, block: suspend CoroutineScope.() -> Unit) = runBlocking<Unit> {
        assumeTrue(System.getenv("LIVE_PERSONAL_AGENT") == "1")
        try {
            withTimeout(180_000, block)
        } finally {
            val rows = spend.entries()
            println("PERSONAL_EVAL $name ${rows.size} ${rows.count { it.estimatedUsd == null }} " +
                "${rows.sumOf { it.inputTokens ?: 0L }} ${rows.sumOf { it.outputTokens ?: 0L }}")
        }
    }

    @Test fun reviewedProfileAcrossChats() = scenario("reviewedProfileAcrossChats") {
        fun review() = UserProfileReview(FileUserProfileLedgerStore.scoped(temp.root, "owner"))
        var saved: String? = null
        var revision = 0
        val first = ProfileCandidate("first", ProfileField.PREFERRED_NAME, ProfileAction.SET,
            "chat", proposedValue = "Maple", source = ProfileSource("chat1", "one", excerpt = "Call me Maple", recordedAt = 1))
        suspend fun accept(item: ProfileCandidate) {
            val owner = review()
            val result = owner.propose(listOf(item), { _, _ -> saved }, 10, processedTurnKey = item.source.turnKey)
            assertEquals(ProfileProposalStatus.QUEUED, result.single().status)
            val pending = owner.ledger()
            review().confirm(item.id, pending.revision, { _, _ -> saved }, {
                saved = it.proposedValue
                revision++
            }, 20)
        }
        val question = "Give your assistant name, then my confirmed preferred name. If mine is absent use UNKNOWN."
        fun backend(chat: String) = AgentHarness(ModelBinding { tools, instructions, approver ->
            assertTrue("CHECK_PROFILE_TOOLS", tools.isEmpty())
            assertTrue("CHECK_IDENTITY_CONTEXT", "Juniper" in instructions)
            assertEquals("CHECK_INITIAL_CONTEXT", saved == "Maple", "Maple" in instructions)
            assertEquals("CHECK_CORRECTED_CONTEXT", saved == "Linden", "Linden" in instructions)
            direct(chat).backend(tools, instructions, approver)
        }).let { agent ->
            val version = revision
            saved?.let { value ->
                agent.backendWithUserProfile(UserProfile(preferredName = value), deny, identity) { version == revision }
            } ?: agent.backendWithIdentity(identity, deny)
        }
        accept(first)
        val original = backend("second")
        val greeting = runHeadless(original, question).text
        assertTrue("CHECK_FIRST_GREETING", "Juniper" in greeting && "Maple" in greeting)
        accept(first.copy(id = "change", action = ProfileAction.UPDATE, previousValue = "Maple",
            proposedValue = "Linden", source = ProfileSource("chat2", "two", excerpt = "Now use Linden", recordedAt = 2)))
        val charged = spend.entries().size
        assertTrue(runCatching { runHeadless(original, question) }.exceptionOrNull() is ChatBackendException)
        assertEquals(charged, spend.entries().size)
        val corrected = runHeadless(backend("third"), question).text
        assertTrue("CHECK_CORRECTED_GREETING", "Juniper" in corrected && "Linden" in corrected && "Maple" !in corrected)
        accept(first.copy(id = "remove", action = ProfileAction.REMOVE, previousValue = "Linden",
            proposedValue = null, source = ProfileSource("chat3", "three", excerpt = "Forget my name", recordedAt = 3)))
        val replay = review().propose(listOf(first.copy(id = "late")), { _, _ -> saved }, 30,
            processedTurnKey = first.source.turnKey)
        assertEquals(ProfileProposalStatus.DUPLICATE, replay.single().status)
        assertTrue(review().ledger().pending.isEmpty())
        val forgotten = runHeadless(backend("fourth"), question).text
        assertFalse("CHECK_REMOVED_NAME", "Maple" in forgotten || "Linden" in forgotten)
        assertTrue("CHECK_ASSISTANT_NAME", "Juniper" in forgotten)
        assertTrue("CHECK_UNKNOWN_MARKER", "UNKNOWN" in forgotten)
    }

    @Test fun memoryCorrectionAndForgetting() = scenario("memoryCorrectionAndForgetting") {
        fun store(scope: String) = FileMemoryStore.scoped(temp.root, scope)
        fun review() = MemoryReview(store("owner"), FileMemoryLedgerStore.scoped(temp.root, "owner"))
        suspend fun read(turn: String, scope: String = "owner"): String {
            val notes = Memory(store(scope))
            val readOnly = object : Capability { override suspend fun context() = notes.context() }
            return AgentHarness(direct(turn), capabilities = { listOf(readOnly) })
                .runHeadless("What is my saved favorite tea? Reply with its name only, or UNKNOWN if no tea is saved.").text
        }
        val old = "My favorite tea is Oolong."
        val fresh = "My favorite tea is Rooibos."
        val initial = MemoryCandidate("add", Memory.MAIN, MemoryAction.ADD, proposedText = old,
            source = MemorySource("one", "a", excerpt = old, recordedAt = 1))
        suspend fun queue(item: MemoryCandidate) {
            assertEquals(ProposalStatus.QUEUED, review().propose(item, 10).status)
        }
        suspend fun confirm(id: String) {
            review().confirm(id, review().state().revision, 20) { true }
        }
        queue(initial)
        assertNull(store("owner").read(Memory.MAIN, 512))
        confirm("add")
        assertTrue(read("second").contains("Oolong", true))
        assertTrue("UNKNOWN" in read("other", "other-owner"))
        queue(initial.copy(id = "edit", action = MemoryAction.UPDATE, previousText = old, proposedText = fresh,
            source = MemorySource("two", "b", excerpt = fresh, recordedAt = 2)))
        confirm("edit")
        val current = read("third")
        assertTrue(current.contains("Rooibos", true) && !current.contains("Oolong", true))
        queue(initial.copy(id = "remove", action = MemoryAction.REMOVE, previousText = fresh, proposedText = null,
            source = MemorySource("three", "c", excerpt = "Forget my tea", recordedAt = 3)))
        confirm("remove")
        assertTrue("UNKNOWN" in read("fourth"))
        val restored = review().propose(initial.copy(id = "replay", proposedText = fresh), 30)
        assertEquals(ProposalStatus.SUPPRESSED_FORGOTTEN, restored.status)
    }

    @Test fun researchWhileChattingThenFollowUp() = scenario("researchWhileChattingThenFollowUp") {
        val file = temp.root.resolve("research.json")
        val article = KnowledgeDocument("Harbor exhibition", "The Harbor exhibition is Blue Lanterns. It opens on April 17.",
            "https://example.org/harbor")
        fun runtime() = TaskRuntime(this, FileTaskStore(file), policy = { TaskPolicy(maxToolCalls = 2) }) { task, approver ->
            val binding = spend.model(task, router, profile, limits, rates, { true }, ::key)
            val observed = ModelBinding { tools, instructions, decisions ->
                val backend = binding.backend(tools, instructions, decisions)
                ChatBackend { history ->
                    if (task.attempts.size > 1) {
                        val calls = history.flatMap { it.parts.filterIsInstance<ToolPart>() }
                        check(calls.singleOrNull()?.output?.contains("April 17") == true) { "MISSING_RESTORED_RECEIPT" }
                        check(history.last().parts.filterIsInstance<DataPart>().any {
                            it.name == DataPart.MODEL_CONTEXT && "April 17" in it.data.toString()
                        }) { "MISSING_MODEL_EVIDENCE" }
                    }
                    backend.stream(history)
                }
            }
            val agent = AgentHarness(observed, capabilities = {
                if (task.attempts.size > 1) emptyList() else selectedCapabilities(setOf("docs"),
                    mapOf("docs" to { KnowledgeSearch(LocalKnowledge(listOf(article)), maxUses = 1) }))
            }).backend(approver)
            ChatBackend { history -> agent.stream(task.withKnowledgeReceipt(history, allowed = true)) }
        }
        val original = runtime()
        var active = original
        try {
            val start = TaskRouter(original).dispatch("home", "researcher",
                "Use search_knowledge once for Harbor exhibition. Report the title and opening date.", 90_000)
            assertEquals("CHECK_RESEARCH_APPROVAL", AgentTaskStatus.WAITING_APPROVAL, start.status)
            val request = requireNotNull(start.approvalId)
            val answer = AgentHarness(direct("foreground")).runHeadless("What is 6 times 7? Only give the integer.")
            assertTrue("CHECK_FOREGROUND", "42" in answer.text)
            assertEquals(request, original.tasks.value.single().approvalId)
            assertTrue(original.decideFromParent(requireNotNull(start.interactionFor("home")), true) {
                it.conversationId == "home" && it.agent == "researcher"
            })
            val end = requireNotNull(original.await(start.id, start.runId))
            assertEquals(AgentTaskStatus.COMPLETED, end.status)
            val receipt = end.messages.flatMap { it.parts.filterIsInstance<ToolPart>() }.single()
            assertTrue("CHECK_INITIAL_RECEIPT", receipt.output?.contains("April 17") == true)
            assertTrue("CHECK_RESEARCH_TITLE", "Blue Lanterns" in end.messages.last().text)
            assertTrue("CHECK_SOURCE", end.reportSources().any { it.url == article.url })
            active = runtime()
            active.restore()
            val routes = TaskRouter(active)
            assertFalse(routes.followUp("other", start.id, start.runId, "Read the date"))
            assertTrue(routes.followUp("home", start.id, start.runId,
                "Use the earlier research only. What day in April does it open? Give just the day number."))
            val next = active.tasks.value.single().runId
            assertNotEquals(start.runId, next)
            val result = requireNotNull(active.await(start.id, next))
            assertEquals(AgentTaskStatus.COMPLETED, result.status)
            assertTrue(result.messages.none { m -> m.parts.any { it is DataPart && it.name == DataPart.MODEL_CONTEXT } })
            assertTrue("CHECK_FOLLOW_UP_AFTER_VERIFIED_RECEIPT", "17" in result.messages.last().text)
            val trace = requireNotNull(result.runSnapshot(start.runId))
            assertEquals("search_knowledge", trace.messages.flatMap { it.parts }.filterIsInstance<ToolPart>().single().name)
            assertFalse(routes.followUp("home", start.id, start.runId, "stale"))
        } finally {
            active.tasks.value.filter { it.isActive }.forEach { active.cancel(it.id, it.runId) }
        }
    }

    @Test fun personalizedBriefUsesOnlySelectedTopic() = scenario("personalizedBriefUsesOnlySelectedTopic") {
        val agent = AgentHarness(direct("brief"))
        val backend = agent.backendWithUserProfile(
            UserProfile(preferences = "For my morning brief include only the train item. Omit all flight news."),
            deny, identity,
        ) { true }
        val report = runHeadless(backend, "Prepare my morning brief. Select the item matching my preferences, " +
            "give its route identifier and departure time. Train T452 departs at 08:35. Flight F883 departs at 11:50.")
        assertTrue("CHECK_TRAIN_MISSING", "T452" in report.text && "8:35" in report.text)
        assertFalse("CHECK_FLIGHT_INCLUDED", "F883" in report.text || "11:50" in report.text)
        assertTrue(report.parts.none { it is ToolPart })
    }

    @Test fun hostFilteredBrief() = scenario("hostFilteredBrief") {
        val trains = listOf(
            BriefItem("T913", "train", "Train T913 departs at 10:40."),
            BriefItem("F883", "flight", "Flight F883 departs at 11:50."),
            BriefItem("T452", "train", "Train T452 departs at 08:35."),
        )
        val report = selectedBrief(trains, { it.topic == "train" }) { allowed ->
            val facts = allowed.joinToString("\n") { it.summary }
            assertFalse("CHECK_FILTER_INPUT", "F883" in facts || "11:50" in facts)
            assertEquals(2, allowed.size)
            val agent = AgentHarness(direct("filtered"))
            val reply = agent.runHeadless("Which departure is earliest? Reply only with its route identifier, " +
                "without formatting or explanation.\n$facts")
            reply.text
        }
        assertEquals("CHECK_FILTER_OUTPUT", trains.last().summary, report)
    }

    @Test fun parallelRequestsKeepSeparateApprovals() = scenario("parallelRequestsKeepSeparateApprovals") {
        val lookups = java.util.concurrent.ConcurrentLinkedQueue<String>()
        val runtime = TaskRuntime(this, FileTaskStore(temp.root.resolve("parallel.json")),
            maxConcurrent = 2, policy = { TaskPolicy(maxToolCalls = 1) }) { task, approver ->
            val binding = spend.model(task, router, profile, limits, rates, { true }, ::key)
            val provider = KnowledgeProvider { _, _ ->
                lookups.add(task.id)
                val title = if (task.agent == "east") "Blue Lanterns" else "Red Kites"
                listOf(KnowledgeDocument("Festival programme", "The show title is $title."))
            }
            AgentHarness(binding, capabilities = {
                selectedCapabilities(setOf("docs"), mapOf("docs" to { KnowledgeSearch(provider, maxUses = 1) }))
            }).backend(approver)
        }
        val prompt = "First call search_knowledge exactly once with query Festival. The show title is unknown until " +
            "the tool returns. Wait for its result. Only if the tool explicitly reports denial, reply DENIED " +
            "and stop. Otherwise return only the title from the tool result."
        try {
            val east = runtime.submit("home", "east", prompt)
            val west = runtime.submit("home", "west", prompt)
            val pending = runtime.tasks.first { list -> list.size == 2 && list.all { it.needsAttention || !it.isActive } }
            assertTrue("CHECK_PARALLEL_APPROVALS " + pending.map { it.status to it.attempts.lastOrNull()?.failure },
                pending.all { it.status == AgentTaskStatus.WAITING_APPROVAL })
            val a = pending.single { it.id == east }
            val b = pending.single { it.id == west }
            val aid = requireNotNull(a.approvalId)
            val bid = requireNotNull(b.approvalId)
            assertFalse("CHECK_WRONG_RUN", runtime.decide(west, a.runId, aid, ToolDecision(true)))
            assertTrue("CHECK_DENIAL", runtime.decide(west, b.runId, bid, ToolDecision(false)))
            val denied = requireNotNull(runtime.await(west, b.runId))
            assertEquals(AgentTaskStatus.COMPLETED, denied.status)
            assertTrue(denied.messages.flatMap { it.parts }.filterIsInstance<ToolPart>().single().state == ToolState.OUTPUT_DENIED)
            assertTrue(lookups.isEmpty())
            assertEquals(aid, runtime.tasks.value.single { it.id == east }.approvalId)
            assertTrue(runtime.decide(east, a.runId, aid, ToolDecision(true)))
            val accepted = requireNotNull(runtime.await(east, a.runId))
            assertEquals(AgentTaskStatus.COMPLETED, accepted.status)
            assertEquals("Only the accepted lookup may execute", listOf(east), lookups.toList())
            val output = accepted.messages.flatMap { it.parts }.filterIsInstance<ToolPart>().single().output.orEmpty()
            assertTrue("Missing approved result", "Blue Lanterns" in output)
            assertFalse("Unapproved tool data", "Red Kites" in output)
            val answer = accepted.messages.last().text
            assertFalse("CHECK_UNAPPROVED_TITLE", "Red Kites" in answer)
            assertTrue("CHECK_APPROVED_TITLE", "Blue Lanterns" in answer)
        } finally {
            runtime.tasks.value.filter { it.isActive }.forEach { runtime.cancel(it.id, it.runId) }
        }
    }

    @Test fun recoverBookingAfterLostReceipt() = scenario("recoverBookingAfterLostReceipt") {
        // The supplier commits, then the connection drops. Only the read capability survives recovery.
        val journal = temp.root.resolve("booking.json")
        val supplier = temp.root.resolve("supplier.txt")
        val writes = java.util.concurrent.atomic.AtomicInteger()
        val reads = java.util.concurrent.atomic.AtomicInteger()
        val effectFile = temp.root.resolve("booking-effects.json")
        fun bookingTool(write: Boolean, task: AgentTask) = object : AgentTool {
            override val name = if (write) "reserve_train" else "lookup_booking"
            override val description = if (write) "Reserve the selected train once." else "Read the current booking receipt."
            override val parameters = buildJsonObject {
                put("type", "object")
                putJsonObject("properties") {}
                put("additionalProperties", false)
            }
            override val requiresApproval = write
            override fun categoryFor(arguments: JsonObject) = if (write) ToolCategory.EDIT else ToolCategory.READ
            override suspend fun execute(arguments: JsonObject): String {
                if (write) {
                    EffectJournal(effectFile).perform("reserve", task.id, task.runId, { true }) { claim ->
                        writes.incrementAndGet()
                        supplier.writeText(claim.key + "\nConfirmed train T731, seat 18B. Fare 95.00.")
                        throw java.io.IOException("Receipt timed out. Stop. Do not retry.")
                    }
                    error("Already dispatched")
                }
                val ledger = EffectJournal(effectFile)
                val unknown = ledger.pending().single()
                val resolved = ledger.reconcile(unknown, { task.id == unknown.taskId }) { claim ->
                    reads.incrementAndGet()
                    check(supplier.readLines().first() == claim.key)
                    EffectStatus.APPLIED
                }
                check(resolved.status == EffectStatus.APPLIED && ledger.pending().isEmpty())
                return supplier.readLines().last()
            }
        }
        fun runtime(write: Boolean) = TaskRuntime(this, FileTaskStore(journal),
            policy = { TaskPolicy(maxToolCalls = 1, allowLocalRestart = true) }) { task, approver ->
            val binding = spend.model(task, router, profile, limits, rates, { true }, ::key)
            val tool = bookingTool(write, task)
            AgentHarness(binding, capabilities = { listOf(StaticCapability(tools = listOf(tool))) }).backend(approver)
        }
        var owner = runtime(true)
        try {
            val pending = TaskRouter(owner).dispatch("home", "travel",
                "Call reserve_train once. On timeout report uncertainty and stop without retrying.", 90_000)
            assertEquals("CHECK_BOOKING_APPROVAL", AgentTaskStatus.WAITING_APPROVAL, pending.status)
            val id = pending.id
            val run = pending.runId
            val approval = requireNotNull(pending.approvalId)
            assertTrue(owner.followUp(id, run, "Call lookup_booking once to verify my current reservation."))
            assertTrue(owner.followUp(id, run, "Return only the train number and seat. Omit the fare."))
            assertTrue(owner.decide(id, run, approval, ToolDecision(true)))
            val interrupted = requireNotNull(owner.await(id, run))
            assertEquals("CHECK_BOOKING_PAUSE", AgentTaskStatus.INTERRUPTED, interrupted.status)
            assertEquals(1, writes.get())
            owner = runtime(false)
            owner.restore()
            val restored = owner.tasks.value.single()
            assertEquals(2, restored.followUps.size)
            assertFalse(owner.restart(id, run))
            assertFalse(owner.decide(id, run, approval, ToolDecision(true)))
            assertTrue(owner.resumeFollowUpsCoalesced(id, run))
            assertFalse(owner.resumeFollowUpsCoalesced(id, run))
            val next = owner.tasks.value.single().runId
            assertNotEquals(run, next)
            val result = requireNotNull(owner.await(id, next))
            assertEquals(AgentTaskStatus.COMPLETED, result.status)
            assertEquals(2, result.attempts.size)
            assertTrue(result.followUps.isEmpty())
            val history = result.messages.drop(result.historyStart)
            assertTrue("CHECK_BOOKING_ISOLATION", history.none { "reserve_train" in it.text })
            assertEquals("CHECK_BOOKING_WRITES", 1, writes.get())
            assertEquals("CHECK_BOOKING_READS", 1, reads.get())
            val original = requireNotNull(result.runSnapshot(run))
            assertEquals(ToolState.OUTPUT_ERROR, original.messages.flatMap { it.parts }.filterIsInstance<ToolPart>().single().state)
            val answer = history.last().text
            assertTrue("CHECK_BOOKING_FACTS", "T731" in answer && "18B" in answer)
            assertFalse("CHECK_BOOKING_FARE", "95" in answer)
        } finally {
            owner.tasks.value.filter { it.isActive }.forEach { owner.cancel(it.id, it.runId) }
        }
    }

    @Test fun resumeGoalAndDeliverWithoutReplayingWork() = scenario("resumeGoalAndDeliverWithoutReplayingWork") {
        val directory = temp.newFolder("plans")
        val queue = temp.root.resolve("deliveries.json")
        val journal = temp.root.resolve("goal.json")
        fun runtime() = TaskRuntime(this, FileTaskStore(journal)) { task, approver ->
            val binding = spend.model(task, router, profile, limits, rates, { true }, ::key)
            AgentHarness(binding).backend(approver)
        }
        val prompt = "A garden has 4 rows of 12 trees. Report the total tree count as an integer."
        var owner = runtime()
        val first = PlanItem("count", prompt, TaskStatus.IN_PROGRESS)
        val second = PlanItem("expand", "Using the previous count, add 7 trees. Report the new total as an integer.")
        val taskId = owner.submitOnce("home", "worker", prompt, "garden:1")
        fun task() = owner.tasks.value.single { it.id == taskId }
        fun current(row: AgentTask) = row.conversationId == "home" && row.agent == "worker" &&
            row.id == taskId && row.runId == task().runId && row.status == task().status
        val initialRun = task().runId
        fun plan(run: String) = TaskPlanStore(directory, taskId, run)
        try {
            plan("seed").set(listOf(first, second))
            val result = requireNotNull(owner.await(taskId, initialRun))
            assertTrue("CHECK_COUNT", "48" in result.messages.last().text)
            assertTrue(plan(initialRun).commitStatus(first, "seed", TaskStatus.COMPLETED))

            // Restart after committing the step but before enqueueing its delivery.
            owner = runtime()
            owner.restore()
            assertEquals(taskId, owner.submitOnce("home", "worker", prompt, "garden:1"))
            assertEquals(initialRun, task().runId)
            assertEquals(1, spend.entries(taskId).size)
            val original = TaskOutbox(queue)
            assertFalse(checkpointStep(directory, task(), first, "seed", original) { false })
            assertTrue(checkpointStep(directory, task(), first, "seed", original, ::current))
            val sent = mutableSetOf<String>()
            val remaining = original.flush { event ->
                assertTrue(event.matches(task()))
                sent.add(event.key)
                false // Receiver acted, then its acknowledgement was lost.
            }
            assertEquals(1, remaining.size)
            val recovered = TaskOutbox(queue)
            assertTrue(checkpointStep(directory, task(), first, "seed", recovered, ::current))
            var retries = 0
            assertTrue(recovered.flush { event ->
                retries++
                assertEquals(initialRun, event.runId)
                assertFalse(sent.add(event.key))
                true
            }.isEmpty())
            assertEquals(1, retries)
            assertTrue(checkpointStep(directory, task(), first, "seed", recovered, ::current))
            recovered.flush { error("Duplicate report") }
            assertEquals(1, spend.entries(taskId).size)

            assertTrue(plan(initialRun).commitStatus(second, "seed", TaskStatus.IN_PROGRESS))
            assertTrue(TaskRouter(owner).followUp("home", taskId, initialRun, second.content))
            val next = requireNotNull(owner.await(taskId, task().runId))
            assertNotEquals(initialRun, next.runId)
            assertTrue("CHECK_EXPANDED_COUNT", "55" in next.messages.last().text)
            assertFalse(checkpointStep(directory, result, first, "seed", recovered, ::current))
            assertTrue(checkpointStep(directory, next, second.copy(status = TaskStatus.IN_PROGRESS),
                initialRun, recovered, ::current))
            recovered.flush { event ->
                assertEquals(next.runId, event.runId)
                assertTrue(sent.add(event.key))
                true
            }
            assertEquals(2, sent.size)
            assertEquals(2, spend.entries(taskId).size)
            assertEquals(initialRun, plan("check").executionFor(first.id))
            assertEquals(next.runId, plan("check").executionFor(second.id))
            assertTrue(plan("check").get().all { it.status == TaskStatus.COMPLETED })
        } finally {
            owner.tasks.value.filter { it.isActive }.forEach { owner.cancel(it.id, it.runId) }
        }
    }

    @Test fun parallelBranchFailureResumesWithoutReplayingSibling() =
        scenario("parallelBranchFailureResumesWithoutReplayingSibling") {
            val folder = temp.newFolder("trip-plan")
            val journal = temp.root.resolve("trip-tasks.json")
            val steps = listOf(PlanItem("rail", "3 * 86"), PlanItem("hotel", "2 * 175"),
                PlanItem("net", "Subtract 40 from the sum"))
            val expected = mapOf("rail" to "258", "hotel" to "350", "net" to "568")
            val fault = java.util.concurrent.atomic.AtomicBoolean(true)
            val simultaneous = kotlinx.coroutines.CompletableDeferred<Unit>()
            val started = java.util.concurrent.atomic.AtomicInteger()
            fun runtime() = TaskRuntime(this, FileTaskStore(journal), maxConcurrent = 2,
                policy = { TaskPolicy(allowedTools = setOf("calculate"), maxToolCalls = 1) }) { task, approver ->
                if (task.agent.startsWith("hotel/") && fault.compareAndSet(true, false)) {
                    ChatBackend { flow { throw java.io.IOException("fixture stopped before provider dispatch") } }
                } else {
                    val binding = spend.model(task, router, profile, limits, rates, { true }, ::key)
                    AgentHarness(binding, capabilities = {
                        selectedCapabilities(setOf("math"), mapOf("math" to { StaticCapability(tools = listOf(CalculatorTool)) }))
                    }).backend(approver)
                }
            }
            var owner = runtime()
            fun plan(run: String) = TaskPlanStore(folder, "trip", run)
            fun proof(step: String, worker: String, reference: String): String? {
                val task = owner.tasks.value.singleOrNull {
                    it.agent == "$step/$worker" && it.conversationId == "home" && it.runId == reference
                } ?: return null
                if (task.status != AgentTaskStatus.COMPLETED) return null
                val call = task.messages.flatMap { it.parts }.filterIsInstance<ToolPart>().singleOrNull() ?: return null
                return call.output?.takeIf { call.name == "calculate" && !call.preliminary &&
                    call.state == ToolState.OUTPUT_AVAILABLE && it == expected[step] }
            }
            fun graph() = GoalPlan(steps, mapOf("net" to setOf("rail", "hotel"))) { id, worker, ref ->
                proof(id, worker, ref) != null
            }
            suspend fun execute(job: GoalDispatch): String {
                if (started.incrementAndGet() == 2) simultaneous.complete(Unit)
                simultaneous.await()
                val id = job.item.id
                val expression = if (id == "net") {
                    val inputs = job.inputs.associate { it.stepId to requireNotNull(proof(it.stepId, it.runId, it.reference)) }
                    "${inputs.getValue("rail")} + ${inputs.getValue("hotel")} - 40"
                } else job.item.content
                val task = owner.submitOnce("home", "$id/${job.runId}",
                    "Use calculate exactly once for $expression. Return only its integer result. Do not repeat the call.",
                    "trip-${job.runId}")
                val run = owner.tasks.value.single { it.id == task }.runId
                check(owner.await(task, run)?.status == AgentTaskStatus.COMPLETED)
                return run
            }
            try {
                plan("seed").set(steps)
                val first = graph().executeReady(plan("session"), 2, 3, stillAuthorized = { true }, execute = ::execute)
                assertEquals("CHECK_SIBLING_PROOF", GoalDispatchOutcome.VERIFIED, first.outcomes["rail"])
                assertEquals(GoalDispatchOutcome.FAILED, first.outcomes["hotel"])
                assertEquals(GoalStepState.BLOCKED, first.progress.single { it.item.id == "net" }.state)
                val failed = first.progress.single { it.item.id == "hotel" }.runId
                val before = owner.tasks.value.single { it.agent.startsWith("rail/") }.runId
                owner = runtime()
                owner.restore()
                val idle = graph().executeReady(plan("reopened"), 2, 3, stillAuthorized = { true }, execute = ::execute)
                assertTrue("CHECK_NO_BLIND_REPLAY", idle.outcomes.isEmpty())
                val done = graph().executeReady(plan("approved"), 2, 2, mapOf("hotel" to failed), { true }, ::execute)
                assertTrue("CHECK_BRANCH_JOIN", done.completed)
                assertEquals(listOf("hotel", "net"), done.outcomes.keys.toList())
                assertEquals(before, owner.tasks.value.single { it.agent.startsWith("rail/") }.runId)
                assertEquals(4, owner.tasks.value.size)
                assertEquals("CHECK_NO_EXTRA_REQUEST", 6, spend.entries().size)
                assertTrue("CHECK_NET_AMOUNT", "568" in owner.tasks.value.single { it.agent.startsWith("net/") }.messages.last().text)
            } finally {
                owner.tasks.value.filter { it.isActive }.forEach { owner.cancel(it.id, it.runId) }
            }
        }

    @Test fun parallelGoalRequiresVerifiedInputs() = scenario("parallelGoalRequiresVerifiedInputs") {
        val steps = listOf(PlanItem("east", "12 * 4"), PlanItem("west", "7 * 5"), PlanItem("total", "Add the two counts"))
        val expected = mapOf("east" to "48", "west" to "35", "total" to "83")
        val directory = temp.newFolder("verified")
        fun plan(run: String) = TaskPlanStore(directory, "garden", run)
        val journal = temp.root.resolve("garden.json")
        fun runtime() = TaskRuntime(this, FileTaskStore(journal), maxConcurrent = 2,
            policy = { TaskPolicy(maxToolCalls = 1) }) { task, approver ->
            val binding = spend.model(task, router, profile, limits, rates, { true }, ::key)
            AgentHarness(binding, capabilities = {
                selectedCapabilities(setOf("math"), mapOf("math" to { StaticCapability(tools = listOf(CalculatorTool)) }))
            }).backend(approver)
        }
        var owner = runtime()
        val assignments = steps.associate { it.id to "garden-worker-${it.id}" }
        fun proof(id: String, worker: String, reference: String): String? {
            if (assignments[id] != worker) return null
            val task = owner.tasks.value.singleOrNull {
                it.agent == worker && it.conversationId == "garden" && it.runId == reference
            } ?: return null
            val view = task.runSnapshot(reference) ?: return null
            if (view.status != AgentTaskStatus.COMPLETED) return null
            val tool = view.messages.single().parts.filterIsInstance<ToolPart>().singleOrNull() ?: return null
            return tool.output?.takeIf { tool.name == "calculate" && tool.state == ToolState.OUTPUT_AVAILABLE &&
                !tool.preliminary && it == expected[id] }
        }
        fun graph() = GoalPlan(steps, mapOf("total" to setOf("east", "west"))) { id, worker, reference ->
            proof(id, worker, reference) != null
        }
        suspend fun launch(id: String, expression: String): String {
            val worker = assignments.getValue(id)
            assertTrue(graph().claim(plan(worker), id, "seed"))
            return owner.submitOnce("garden", worker,
                "Use calculate exactly once for $expression. Return the resulting integer only.", "garden-$id")
        }
        suspend fun collect(id: String, taskId: String): AgentTask {
            val run = owner.tasks.value.single { it.id == taskId }.runId
            val result = requireNotNull(owner.await(taskId, run))
            assertTrue("CHECK_GOAL_EVIDENCE", graph().complete(plan(assignments.getValue(id)), id, result.runId))
            return result
        }
        try {
            owner.setConversationLimit("garden", 2)
            plan("seed").set(steps)
            val east = launch("east", steps[0].content)
            val west = launch("west", steps[1].content)
            val a = collect("east", east)
            assertFalse(graph().claim(plan("early"), "total", "seed"))
            assertFalse(graph().complete(plan(assignments.getValue("west")), "west", a.runId))
            val b = collect("west", west)
            owner = runtime()
            owner.setConversationLimit("garden", 2)
            owner.restore()
            assertEquals(listOf("total"), graph().progress(plan("read"))
                .filter { it.state == GoalStepState.READY }.map { it.item.id })
            val x = requireNotNull(proof("east", a.agent, a.runId))
            val y = requireNotNull(proof("west", b.agent, b.runId))
            val total = collect("total", launch("total", "$x + $y"))
            assertTrue("CHECK_GOAL_ANSWER", "83" in total.messages.last().text)
            assertTrue(graph().progress(plan("read")).all { it.state == GoalStepState.VERIFIED })
            assertEquals(3, owner.tasks.value.size)
            assertEquals(6, spend.entries().size)
        } finally {
            owner.tasks.value.filter { it.isActive }.forEach { owner.cancel(it.id, it.runId) }
        }
    }
}
