package dev.ai.elements.samples.personalagent

import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.TextPart
import dev.ai.elements.core.model.ToolCategory
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.model.ToolState
import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.harness.runtime.TaskRouter
import dev.ai.elements.core.agent.withToolPrerequisite
import dev.ai.elements.harness.runtime.interactionFor
import dev.ai.elements.core.chat.InputRequest
import dev.ai.elements.core.chat.InputResponse
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import dev.ai.elements.harness.runtime.BudgetExtensionDecision
import dev.ai.elements.harness.runtime.BudgetLedgerState
import dev.ai.elements.harness.runtime.BudgetResource
import dev.ai.elements.harness.runtime.BudgetWatch
import dev.ai.elements.harness.runtime.DeliveryBlockReason
import dev.ai.elements.harness.runtime.deliveryFor
import dev.ai.elements.harness.runtime.DeliveryChannel
import dev.ai.elements.harness.runtime.DeliveryOutcome
import dev.ai.elements.harness.runtime.InterruptedTailKind
import dev.ai.elements.harness.runtime.QueueBlockReason
import dev.ai.elements.harness.runtime.TaskOutbox
import dev.ai.elements.harness.runtime.EffectJournal
import dev.ai.elements.harness.runtime.EffectStatus
import dev.ai.elements.harness.runtime.deliverReconciled
import dev.ai.elements.harness.runtime.reviewedTaskPolicy
import dev.ai.elements.harness.runtime.ReadReview
import dev.ai.elements.harness.runtime.guardedTaskPolicy
import dev.ai.elements.harness.runtime.TaskPolicy
import dev.ai.elements.harness.runtime.TaskRuntime
import dev.ai.elements.harness.runtime.TaskStore
import dev.ai.elements.harness.runtime.detectResourceWaitCycle
import dev.ai.elements.harness.runtime.diagnoseInterruptedTail
import dev.ai.elements.harness.runtime.formatCoalescedFollowUps
import dev.ai.elements.harness.runtime.planFollowUpRecheck
import dev.ai.elements.harness.runtime.reviewBeforeDelivery
import dev.ai.elements.harness.runtime.verifyPostWriteObservation
import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatEvent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DeliveryBudgetConsumerTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun verifiedCandidateAndResourceCapacityUseOnlyPublishedRuntime() = runBlocking<Unit> {
        val checked = dev.ai.elements.harness.runtime.reviewCandidates(2, { true }, { it }) {
            if (it == 1) dev.ai.elements.harness.runtime.Assessment.REVISE
            else dev.ai.elements.harness.runtime.Assessment.ACCEPT
        }
        assertEquals(2, checked.accepted)
        val runtime = TaskRuntime(this, object : TaskStore {
            override suspend fun load() = emptyList<AgentTask>()
            override suspend fun save(tasks: List<AgentTask>) = Unit
        }) { _, _ -> error("no tasks") }
        runtime.setResourceCapacities(mapOf("shared" to 2))
        assertTrue(runtime.approvalScopes.value.isEmpty())
        assertFalse(runtime.revokeApprovalScope("missing", "stale"))
        assertNull(dev.ai.elements.core.agent.currentToolApproval())
    }

    @Test fun stageAdmissionAndRepairDoNotRequireTheAndroidScheduler() = runBlocking<Unit> {
        val store = object : TaskStore {
            override suspend fun load() = emptyList<AgentTask>()
            override suspend fun save(tasks: List<AgentTask>) { assertEquals(2, tasks.size) }
        }
        val runtime = TaskRuntime(this, store,
            policy = dev.ai.elements.harness.runtime.gatedTaskPolicy({ TaskPolicy() }) { "waiting" }) { _, _ -> error("paused") }
        val refs = runtime.submitStagesOnce("room", "review", 2) { index, earlier ->
            dev.ai.elements.harness.runtime.TaskStage(if (index == 0) "first" else earlier.single().runId, "goal")
        }
        val links = dev.ai.elements.harness.runtime.TaskDependencies.capture("room", runtime.tasks.value)
        assertEquals(refs, links.repair(runtime.tasks.value) { true }.unresolved)
    }

    @Test fun dependentsReceiveReferencesOnlyWhenEveryResultIsReady() {
        val job = AgentTask("job", "room", "first", "worker", "read", 1, AgentTaskStatus.COMPLETED)
        val links = dev.ai.elements.harness.runtime.TaskDependencies.capture("room", listOf(job))
        assertTrue(links.evaluate(listOf(job), { true }, { false }).inputs.isEmpty())
        assertEquals("first", links.evaluate(listOf(job), { true }, { true }).inputs.single().runId)
        assertEquals(dev.ai.elements.harness.runtime.DependencyState.STALE,
            links.evaluate(listOf(job.copy(runId = "second")), { true }, { true }).state)
    }

    @Test fun submissionPreservesTheHostMessageId() = runBlocking<Unit> {
        val store = object : TaskStore {
            override suspend fun load() = emptyList<AgentTask>()
            override suspend fun save(tasks: List<AgentTask>) = Unit
        }
        val runtime = TaskRuntime(this, store, policy = dev.ai.elements.harness.runtime.finalTextTaskPolicy({ TaskPolicy(allowLocalRestart = true) })) { _, _ ->
            ChatBackend { history -> flow { emit(ChatEvent.TextDelta("text", history.single().text)) } }
        }
        val submitted = runtime.submitFromMessage("chat", "local", "prompt", "sent-1")
        val row = runtime.tasks.value.single { it.id == submitted }
        assertEquals("sent-1", row.messages.first().id)
        runtime.await(row.id, row.runId)
    }

    @Test fun revisedTaskAndScopedSummariesUseRuntimeOnly() = runBlocking<Unit> {
        val store = object : TaskStore {
            override suspend fun load() = emptyList<AgentTask>()
            override suspend fun save(tasks: List<AgentTask>) = Unit
        }
        val runtime = TaskRuntime(this, store, policy = { TaskPolicy(allowLocalRestart = true) }) { _, _ ->
            ChatBackend { history -> flow { emit(ChatEvent.TextDelta("text", history.single().text)) } }
        }
        val router = TaskRouter(runtime)
        val research = dev.ai.elements.harness.runtime.TaskAgent("research", "Compare sources")
        val handoff = router.capability("room", listOf(research)) { route, _ ->
            if (route == research) 0L else null
        }
        assertEquals("delegate_task", handoff.tools().single().name)
        val first = router.dispatch("room", "local", "old", 5000)
        assertTrue(runtime.reviseGoal(first, "fresh") { it.conversationId == "room" })
        val updated = withTimeout(5000) { runtime.tasks.first { !it.single().isActive }.single() }
        assertEquals("fresh", updated.messages.last().text)
        assertFalse(runtime.reviseGoal(first, "stale") { true })
        val plan = dev.ai.elements.harness.runtime.TaskDependencies.capture("room", listOf(updated))
        val reader = router.resultReader("room") { it.runId == updated.runId }
        val backend = ChatBackend { history -> flow {
            assertTrue(history.last().parts.size > 1)
            val args = kotlinx.serialization.json.buildJsonObject {
                put("taskId", kotlinx.serialization.json.JsonPrimitive(updated.id))
                put("runId", kotlinx.serialization.json.JsonPrimitive(updated.runId))
            }
            assertFalse(router.hasReadResults(plan))
            assertTrue("fresh" in reader.execute(args))
            assertTrue(router.hasReadResults(plan))
            emit(ChatEvent.Finish)
        } }
        router.withRequiredResults(plan, backend) { true }
            .stream(listOf(Message("u", Role.USER, listOf(TextPart("p", "status"))))).first()
    }

    @Test fun evidenceCanSpanPagesWithoutPersistingRawToolOutput() = runBlocking<Unit> {
        val store = object : TaskStore {
            override suspend fun load() = emptyList<AgentTask>()
            override suspend fun save(tasks: List<AgentTask>) = Unit
        }
        val router = TaskRouter(TaskRuntime(this, store) { _, _ ->
            ChatBackend { flow { emit(ChatEvent.TextDelta("text", "a".repeat(6000) + "private-tail")) } }
        })
        val source = router.dispatch("room", "worker", "report", 5000)
        val plan = dev.ai.elements.harness.runtime.TaskDependencies.capture("room", listOf(source))
        val reader = router.resultReader("room") { true }
        val args = kotlinx.serialization.json.buildJsonObject {
            put("taskId", kotlinx.serialization.json.JsonPrimitive(source.id))
            put("runId", kotlinx.serialization.json.JsonPrimitive(source.runId))
        }
        val backend = ChatBackend { flow {
            val first = reader.execute(args)
            assertFalse(router.hasReadResults(plan))
            assertFalse("private-tail" in first)
            val second = reader.execute(args)
            assertTrue("private-tail" in second)
            assertTrue(router.hasReadResults(plan))
            emit(ChatEvent.ToolOutput("r2", second))
            emit(ChatEvent.Finish)
        } }
        val guarded = backend.withToolPrerequisite { name ->
            if (name == "read_file" && !router.hasReadResults(plan)) "Read the report first" else null
        }
        val chat = router.withRequiredResultPages(plan, guarded, maxPagesPerResult = 3, maxTotalPages = 2) { true }
        val receipt = chat.stream(listOf(Message("u", Role.USER, listOf(TextPart("p", "check"))))).first()
        assertFalse("private-tail" in receipt.toString())
    }

    @Test fun parentCanDeliverOnlyToItsOwnLiveInteraction() = runBlocking<Unit> {
        val store = object : TaskStore {
            override suspend fun load() = emptyList<AgentTask>()
            override suspend fun save(tasks: List<AgentTask>) = Unit
        }
        val runtime = TaskRuntime(this, store) { _, approver ->
            ChatBackend { flow {
                assertEquals(InputResponse.Decline, approver.input(InputRequest("question", "Confirm?")))
                assertTrue(approver.approve("call"))
                emit(ChatEvent.TextDelta("answer", "confirmed"))
                emit(ChatEvent.Finish)
            } }
        }
        withTimeout(5000) {
            val pending = TaskRouter(runtime).dispatch("parent", "worker", "start", 2000)
            assertTrue(pending.interactionFor("unrelated") == null)
            val old = pending.copy(input = requireNotNull(pending.input).copy(message = "old question"))
            assertFalse(runtime.answerFromParent(requireNotNull(old.interactionFor("parent")), InputResponse.Accept()) { true })
            val question = requireNotNull(pending.interactionFor("parent"))
            assertTrue(runtime.answerFromParent(question, InputResponse.Decline) { true })
            val next = runtime.tasks.first { it.single().approvalId == "call" }.single()
            assertTrue(runtime.decideFromParent(requireNotNull(next.interactionFor("parent")), true) { true })
            val end = runtime.tasks.first { !it.single().isActive }.single()
            assertEquals(AgentTaskStatus.COMPLETED, end.status)
            assertEquals("confirmed", end.messages.last().text)
            assertEquals(listOf("INPUT_DECLINED", "APPROVED"), end.attempts.last().decisions.map { it.outcome })
        }
    }

    @Test fun automaticAndHumanReadsUseTheSameIntent() = runBlocking<Unit> {
        val journal = EffectJournal(temp.root.resolve("read.json"))
        val original = journal.perform("report", "job", "run", { true }) { EffectStatus.UNKNOWN }
        assertEquals(0L, journal.nextCheckAt())
        journal.checkDue(1, 100, 1, 1, { true }) { EffectStatus.UNKNOWN }
        val ticket = journal.pending().single()
        assertTrue(ticket.needsReview)
        val done = journal.reviewOnce(ticket, { true }) {
            assertEquals(original.key, it.key)
            EffectStatus.APPLIED
        }
        assertEquals(EffectStatus.APPLIED, done.status)
        assertEquals(1, journal.compact(Long.MAX_VALUE) { it.key == done.key })
    }

    @Test fun appOwnedHistoryCanReconcileACommittedLocalResultAcrossReopens() = runBlocking<Unit> {
        val path = temp.root.resolve("local.json")
        val task = AgentTask("job", "room", "run", "worker", "report", 1, AgentTaskStatus.COMPLETED)
        val queue = TaskOutbox(path)
        val receipt = temp.root.resolve("committed.txt")
        lateinit var delivery: dev.ai.elements.harness.runtime.TaskDelivery
        queue.enqueue(task, setOf(DeliveryChannel.CHAT))
        queue.flushClassified(maxAttempts = 1) {
            delivery = it
            receipt.writeText(it.key)
            DeliveryOutcome.TRANSIENT_FAILURE
        }
        val failure = TaskOutbox(path).failures().single()
        assertEquals(task.deliveryFor(DeliveryChannel.CHAT).key, delivery.key)
        val saved = receipt.readText()
        assertTrue(TaskOutbox(path).confirmLocalDelivery(failure, delivery, { true }) { it.key == saved })
        queue.enqueue(task, setOf(DeliveryChannel.CHAT))
        assertTrue(queue.flushClassified { error("repeated write") }.isEmpty())
        assertTrue(queue.failures().isEmpty())
    }

    @Test fun cancelledFinalSendNeedsAuthorizedProofBeforeClosure() = runBlocking<Unit> {
        val queue = temp.root.resolve("cancelled-queue.json")
        val ledger = temp.root.resolve("cancelled-journal.json")
        val task = AgentTask("job", "room", "run", "worker", "report", 1, AgentTaskStatus.COMPLETED)
        val box = TaskOutbox(queue)
        box.enqueue(task, setOf(DeliveryChannel.CHAT))
        val stopped = runCatching {
            box.flushClassified(maxAttempts = 1) {
                it.deliverReconciled(EffectJournal(ledger), { true }, {
                    throw kotlinx.coroutines.CancellationException("lost acknowledgement")
                }, { error("unexpected lookup") })
            }
        }
        assertTrue(stopped.exceptionOrNull() is kotlinx.coroutines.CancellationException)
        val reopened = TaskOutbox(queue)
        val failure = reopened.failures().single()
        assertEquals(DeliveryOutcome.TRANSIENT_FAILURE, failure.reason)
        assertEquals(1, failure.attempts)
        val journal = EffectJournal(ledger)
        assertFalse(reopened.confirmLateDelivery(failure, journal) { true })
        journal.reconcile(journal.pending().single(), { true }) { EffectStatus.APPLIED }
        assertFalse(reopened.confirmLateDelivery(failure, journal) { false })
        assertTrue(reopened.confirmLateDelivery(failure, journal) { true })
        reopened.enqueue(task, setOf(DeliveryChannel.CHAT))
        assertTrue(reopened.flushClassified { error("duplicate") }.isEmpty())
        assertTrue(reopened.failures().isEmpty())
    }

    @Test fun lateAcknowledgementClearsExhaustedDeliveryAcrossReopens() = runBlocking<Unit> {
        val queue = temp.root.resolve("late-queue.json")
        val ledger = temp.root.resolve("late-journal.json")
        val task = AgentTask("job", "room", "run", "worker", "report", 1, AgentTaskStatus.COMPLETED)
        val box = TaskOutbox(queue)
        box.enqueue(task, setOf(DeliveryChannel.CHAT))
        box.flushClassified(maxAttempts = 1) {
            it.deliverReconciled(EffectJournal(ledger), { true }, { EffectStatus.UNKNOWN }, { error("First call") })
        }
        val row = EffectJournal(ledger).overdue(0).single()
        assertTrue(row.recordedAtMs != null)
        EffectJournal(ledger).reconcile(row, { true }) { EffectStatus.APPLIED }
        val failed = TaskOutbox(queue).failures().single()
        assertTrue(TaskOutbox(queue).confirmLateDelivery(failed, EffectJournal(ledger)) { true })
        assertTrue(box.failures().isEmpty())
    }

    @Test fun ambiguousPublicationReconcilesFromAnotherInstance() = runBlocking<Unit> {
        val effectFile = temp.root.resolve("external.json")
        val queue = temp.root.resolve("queue.json")
        val task = AgentTask("opaque", "room", "attempt", "worker", "deliver", 1, AgentTaskStatus.COMPLETED)
        var authorized = true
        val policy = reviewedTaskPolicy(guardedTaskPolicy({ TaskPolicy() }) { authorized }) { _, _ -> ReadReview.INDIVIDUAL }
        policy(task)
        val box = TaskOutbox(queue)
        box.enqueue(task, setOf(DeliveryChannel.CHAT))
        var external = ""
        box.flushClassified(nowMs = 1L, retryDelayMillis = 1L) { item ->
            item.deliverReconciled(EffectJournal(effectFile), { authorized && item.matches(task) },
                { external = it.key; EffectStatus.UNKNOWN }, { error("First call") })
        }
        assertTrue(EffectJournal(effectFile).overdue(0).single().key == external)
        var checked = false
        val left = TaskOutbox(queue).flushClassified(nowMs = 2L) { item ->
            item.deliverReconciled(EffectJournal(effectFile), { authorized && item.matches(task) },
                { error("Already applied") }) {
                checked = it.key == external
                EffectStatus.APPLIED
            }
        }
        assertTrue(checked && left.isEmpty())
        authorized = false
        assertTrue(runCatching { policy(task) }.isFailure)
    }

    @Test fun runtimeReviewBudgetRetryAndTailDiagnosticsWorkThroughPublishedCoordinates() = runBlocking<Unit> {
        val write = ToolPart("w1", "publish", ToolState.OUTPUT_ERROR, category = ToolCategory.OTHER)
        val interrupted = AgentTask(
            id = "task-c",
            conversationId = "chat-c",
            runId = "run-c",
            agent = "assistant",
            goal = "Publish update",
            createdAt = 1L,
            status = AgentTaskStatus.INTERRUPTED,
            messages = listOf(
                Message("u", Role.USER, listOf(TextPart("ut", "publish"))),
                Message("a", Role.ASSISTANT, listOf(write)),
            ),
            restartable = true,
        )
        val tail = diagnoseInterruptedTail(interrupted, writeTools = setOf("publish"))
        assertEquals(InterruptedTailKind.TOOL_UNCONFIRMED, tail.kind)
        assertFalse(tail.replaySafe)

        val verdict = reviewBeforeDelivery(
            task = interrupted.copy(status = AgentTaskStatus.COMPLETED, followUps = listOf("Stop")),
            currentGrant = { true },
            writeTools = setOf("publish"),
        )
        assertFalse(verdict.mayDeliver)
        assertTrue(DeliveryBlockReason.WRITE_UNCONFIRMED in verdict.reasons)
        assertTrue(DeliveryBlockReason.FOLLOW_UP_PENDING in verdict.reasons)
        assertFalse(verdict.replayAllowed)

        val watch = BudgetWatch(warningFraction = 0.80, maxToolExtension = 2)
        val ledger = BudgetLedgerState.from("task-c", TaskPolicy(maxTaskToolCalls = 10))
        val (warned, warnings) = watch.evaluate(ledger, "run-c", 0L, 8, 0L)
        assertEquals(listOf(BudgetResource.TOOL_CALLS), warnings.map { it.resource })
        val extended = watch.applyExtension(warned, BudgetExtensionDecision.APPROVED, addToolCalls = 2)
        assertEquals(12, extended.effectiveToolCalls)
        assertTrue(watch.claimWrapUp(extended) { true }.second)

        val outbox = TaskOutbox(java.io.File(temp.root, "outbox.json"))
        val done = interrupted.copy(status = AgentTaskStatus.COMPLETED)
        outbox.enqueue(done, setOf(DeliveryChannel.NOTIFY))
        val pending = outbox.flushClassified(nowMs = 100L, maxAttempts = 2) { DeliveryOutcome.AUTHORIZATION_REVOKED }
        assertTrue(pending.isEmpty())
        assertEquals(DeliveryOutcome.AUTHORIZATION_REVOKED, outbox.failures().single().reason)
    }

    @Test fun queuePriorityDiagnosticsAndWaitCycleDetectionWorkThroughPublishedCoordinates() = runBlocking<Unit> {
        val cycle = detectResourceWaitCycle(
            heldResources = mapOf("a" to setOf("r1"), "b" to setOf("r2")),
            waitingResources = mapOf("a" to setOf("r2"), "b" to setOf("r1")),
        )
        assertEquals(listOf("a", "b", "a"), cycle)

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val order = mutableListOf<String>()
        val memoryStore = object : TaskStore {
            private var saved: List<AgentTask> = emptyList()
            override suspend fun load(): List<AgentTask> = saved
            override suspend fun save(tasks: List<AgentTask>) { saved = tasks }
        }
        try {
            val runtime = TaskRuntime(scope, memoryStore, maxConcurrent = 1) { task, _ ->
                ChatBackend {
                    flow {
                        synchronized(order) { order += task.agent }
                        if (task.agent == "blocker") {
                            started.complete(Unit)
                            release.await()
                        }
                        emit(ChatEvent.TextDelta("t", "done"))
                        emit(ChatEvent.Finish)
                    }
                }
            }
            runtime.setConversationPriority("vip", 5)
            val blocker = runtime.submit("std", "blocker", "Hold slot")
            started.await()
            val low = runtime.submit("std", "low", "Low priority")
            val high = runtime.submit("vip", "high", "High priority")

            val queue = runtime.queueStatus()
            assertEquals(listOf(high, low), queue.map { it.taskId })
            assertEquals(listOf(QueueBlockReason.GLOBAL_CAPACITY, QueueBlockReason.GLOBAL_CAPACITY), queue.map { it.reason })

            release.complete(Unit)
            for (id in listOf(blocker, high, low)) {
                val runId = runtime.tasks.value.single { it.id == id }.runId
                runtime.await(id, runId)
            }
            assertEquals(listOf("blocker", "high", "low"), order)
        } finally {
            release.complete(Unit)
            scope.cancel()
        }
    }

    @Test fun postWriteEvidenceAndCoalescedFollowUpRecheckWorkThroughPublishedCoordinates() = runBlocking<Unit> {
        val write = ToolPart(id = "w1", name = "edit_file", input = "{}", output = "ok", state = ToolState.OUTPUT_AVAILABLE, category = ToolCategory.EDIT, location = "/app.txt")
        val read = ToolPart(id = "r1", name = "read_file", input = "{}", output = "ok", state = ToolState.OUTPUT_AVAILABLE, category = ToolCategory.READ, location = "/app.txt")
        val unverified = AgentTask(
            id = "ev-1", conversationId = "c1", runId = "r1", agent = "assistant", goal = "Edit",
            createdAt = 1L, status = AgentTaskStatus.COMPLETED,
            messages = listOf(Message("m1", Role.ASSISTANT, listOf(write))),
        )
        assertFalse(verifyPostWriteObservation(unverified).verified)
        val verified = unverified.copy(messages = listOf(Message("m1", Role.ASSISTANT, listOf(write, read))))
        assertTrue(verifyPostWriteObservation(verified).verified)

        val pending = unverified.copy(followUps = listOf("Check <edge>", "Keep short"))
        val plan = requireNotNull(planFollowUpRecheck(pending, currentGrant = { true }))
        assertEquals(2, plan.mergedFollowUps.size)
        assertTrue(plan.prompt.contains("&lt;edge&gt;"))
        assertTrue(formatCoalescedFollowUps(listOf("One")) == "One")
        val constraints = listOf("One", "Two & three")
        assertEquals(constraints, dev.ai.elements.harness.runtime.splitCoalescedFollowUps(formatCoalescedFollowUps(constraints)))

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val seen = mutableListOf<String>()
        val store = object : TaskStore {
            private var saved: List<AgentTask> = listOf(
                AgentTask(
                    id = "co-1", conversationId = "c2", runId = "old", agent = "assistant", goal = "Draft",
                    createdAt = 1L, status = AgentTaskStatus.INTERRUPTED,
                    messages = listOf(Message("u", Role.USER, listOf(TextPart("t", "Start")))),
                    followUps = listOf("Bullet list", "Concise"),
                ),
            )
            override suspend fun load(): List<AgentTask> = saved
            override suspend fun save(tasks: List<AgentTask>) { saved = tasks }
        }
        try {
            val rt = TaskRuntime(scope, store, maxConcurrent = 1) { _, _ ->
                ChatBackend { history ->
                    flow {
                        synchronized(seen) { seen += history.lastOrNull()?.text.orEmpty() }
                        emit(ChatEvent.TextDelta("t", "ok"))
                        emit(ChatEvent.Finish)
                    }
                }
            }
            rt.setCoalesceFollowUps(true)
            rt.restore()
            assertTrue(rt.resumeFollowUpsCoalesced("co-1", "old"))
            val run = rt.tasks.value.single { it.id == "co-1" }.runId
            assertEquals(AgentTaskStatus.COMPLETED, rt.await("co-1", run)?.status)
            assertEquals(1, seen.size)
            assertTrue("Bullet list" in seen.single() && "Concise" in seen.single())
        } finally {
            scope.cancel()
        }
    }
}
