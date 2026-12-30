package dev.ai.elements.demo

import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.TextPart
import dev.ai.elements.core.model.ToolCategory
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.model.ToolState
import dev.ai.elements.demo.ui.recoveryGuidance
import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.harness.runtime.DeliveryChannel
import dev.ai.elements.harness.runtime.DeliveryOutcome
import dev.ai.elements.harness.runtime.DeliveryFailure
import dev.ai.elements.harness.runtime.DependencyState
import dev.ai.elements.harness.runtime.TaskDependencies
import dev.ai.elements.harness.runtime.InterruptedTailKind
import dev.ai.elements.harness.runtime.TaskAttempt
import dev.ai.elements.harness.runtime.TaskOutbox
import dev.ai.elements.harness.runtime.reviewBeforeDelivery
import java.io.File
import java.time.ZonedDateTime
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TaskDeliveryAndRecoveryTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun restoreCannotBorrowCurrentPreferencesForMissingAttempts() = runBlocking<Unit> {
        val task = AgentTask("a", "chat", "current", "worker", "goal", 1L, attempts = listOf(
            TaskAttempt("old", AgentTaskStatus.COMPLETED, 1L),
            TaskAttempt("known", AgentTaskStatus.COMPLETED, 2L),
        ))
        val disk = object : dev.ai.elements.harness.runtime.TaskStore {
            override suspend fun load() = listOf(task)
            override suspend fun save(tasks: List<AgentTask>) = Unit
        }
        val chat = setOf(DeliveryChannel.CHAT)
        val routes = mutableMapOf("known" to chat)
        val store = DeliveryBoundStore(disk, { chat }) { run, selected ->
            if (run.runId !in routes) routes[run.runId] = selected
        }
        assertEquals(listOf(task), store.load())
        assertEquals(emptySet<DeliveryChannel>(), routes["old"])
        assertEquals(emptySet<DeliveryChannel>(), routes["current"])
        assertEquals(chat, routes["known"])
        store.save(listOf(task.copy(runId = "next")))
        assertEquals(chat, routes["next"])
    }

    @Test fun bindBeforeSavingEachRunAndNeverBroadenABatchWhileSaving() = runBlocking<Unit> {
        val first = AgentTask("a", "chat", "r1", "worker", "goal", 1L)
        val second = first.copy(id = "b", runId = "r2")
        val bound = mutableMapOf<String, Set<DeliveryChannel>>()
        var channels = emptySet<DeliveryChannel>()
        var writes = 0
        var fail = true
        val disk = object : dev.ai.elements.harness.runtime.TaskStore {
            override suspend fun load() = emptyList<AgentTask>()
            override suspend fun save(tasks: List<AgentTask>) {
                check(tasks.all { it.runId in bound })
                writes++
            }
        }
        val store = DeliveryBoundStore(disk, { channels }) { task, selected ->
            channels = setOf(DeliveryChannel.CHAT)
            if (fail) throw java.io.IOException("cannot bind")
            check(task.runId !in bound)
            bound[task.runId] = selected
        }
        assertTrue(runCatching { store.save(listOf(first)) }.isFailure)
        assertEquals(0, writes)
        fail = false
        channels = emptySet()
        store.save(listOf(first, second))
        store.save(listOf(first.copy(status = AgentTaskStatus.RUNNING), second))
        store.save(listOf(first.copy(runId = "next"), second))
        assertTrue(bound.getValue("r1").isEmpty() && bound.getValue("r2").isEmpty())
        assertEquals(setOf(DeliveryChannel.CHAT), bound.getValue("next"))
        assertEquals(3, writes)
    }

    @Test fun onlyCurrentAuthorizedMissingChatReportsGetOneNotice() {
        val task = AgentTask("job", "chat", "run", "worker", "private", 1L, AgentTaskStatus.COMPLETED)
        val failure = dev.ai.elements.harness.runtime.DeliveryFailure("key", "job", "run", DeliveryChannel.CHAT,
            DeliveryOutcome.TRANSIENT_FAILURE, 5, 100L)
        val policy = DeliveryPreferences()
        fun visible(
            item: dev.ai.elements.harness.runtime.DeliveryFailure = failure,
            current: AgentTask = task,
            reports: List<TaskReport> = emptyList(),
            config: DeliveryPreferences = policy,
            eligible: Boolean = true,
        ) = config.undeliveredChatRuns("chat", listOf(current), reports, listOf(item, item.copy(key = "attachment"))) { eligible }
        assertEquals(listOf(failure), visible())
        assertTrue(visible(failure.copy(reason = DeliveryOutcome.AUTHORIZATION_REVOKED)).isEmpty())
        assertTrue(visible(failure.copy(channel = DeliveryChannel.NOTIFY)).isEmpty())
        assertTrue(visible(failure.copy(runId = "old")).isEmpty())
        assertTrue(visible(current = task.copy(conversationId = "another")).isEmpty())
        assertTrue(visible(current = task.copy(status = AgentTaskStatus.RUNNING)).isEmpty())
        assertTrue(visible(eligible = false).isEmpty())
        assertTrue(visible(config = DeliveryPreferences(emptySet())).isEmpty())
        val report = TaskReport("job", "run", "chat", task.status, task.goal, "done", 101L)
        assertTrue(visible(reports = listOf(report)).isEmpty())
        assertEquals(listOf(failure), visible(reports = listOf(report.copy(runId = "old"))))
    }

    @Test fun transientReceiptWaitsWithoutExposingInputsAndRevocationStillBlocks() {
        val source = AgentTask("job", "chat", "run", "agent", "goal", 1L, AgentTaskStatus.COMPLETED)
        val other = source.copy(id = "second", runId = "second-run")
        val rows = listOf(source, other)
        val plan = TaskDependencies.capture("chat", rows)
        val reports = rows.map { TaskReport(it.id, it.runId, it.conversationId, it.status, it.goal, "done", 2L) }
        val failure = DeliveryFailure("k", source.id, source.runId, DeliveryChannel.CHAT, DeliveryOutcome.TRANSIENT_FAILURE, 2, 3L)
        fun progress(reason: DeliveryOutcome) =
            plan.chatProgress(rows, reports, listOf(failure.copy(reason = reason))) { true }
        val waiting = progress(DeliveryOutcome.TRANSIENT_FAILURE)
        assertEquals(DependencyState.WAITING, waiting.state)
        assertTrue(waiting.inputs.isEmpty())
        assertEquals(DependencyState.BLOCKED, progress(DeliveryOutcome.AUTHORIZATION_REVOKED).state)
        assertEquals(DependencyState.BLOCKED, progress(DeliveryOutcome.PERMANENT_FAILURE).state)
        assertEquals(DependencyState.BLOCKED, plan.chatProgress(rows, reports, listOf(failure)) { false }.state)
        assertEquals(DependencyState.STALE, plan.chatProgress(listOf(source.copy(runId = "new"), other),
            reports, emptyList()) { true }.state)
        assertEquals(DependencyState.WAITING, plan.chatProgress(rows, reports.drop(1), emptyList()) { true }.state)
        assertEquals(plan.required, plan.chatProgress(rows, reports, emptyList()) { true }.inputs)
    }

    @Test fun committedReportAfterCancelledFlushMustClearTheFailureWithoutRepublishing() = runBlocking<Unit> {
        val file = temp.root.resolve("cancelled.json")
        val task = AgentTask("job", "chat", "run", "agent", "goal", 1L, AgentTaskStatus.COMPLETED,
            messages = listOf(Message("m", Role.ASSISTANT, listOf(TextPart("p", "done")))))
        val snapshots = MutableStateFlow(listOf(task))
        val policy = MutableStateFlow(DeliveryPreferences(setOf(DeliveryChannel.CHAT)))
        val reports = MutableStateFlow(emptyList<TaskReport>())
        var calls = 0
        var granted = true
        fun owner() = TaskAlertDelivery(
            snapshots, TaskOutbox(file), policy, cancel = {}, post = { _, _, _ -> false },
            report = {
                calls++
                reports.value = listOf(TaskReport(it.id, it.runId, it.conversationId, it.status, it.goal, "done", 10L))
                throw kotlinx.coroutines.CancellationException("after local commit")
            }, forget = {}, wake = {}, maxDeliveryAttempts = 1, currentGrant = { granted }, reports = reports,
        )
        assertTrue(runCatching { owner().reconcile() }.exceptionOrNull() is kotlinx.coroutines.CancellationException)
        val failure = TaskOutbox(file).failures().single()
        assertEquals(DeliveryOutcome.TRANSIENT_FAILURE, failure.reason)
        val proof = reports.value.single()
        granted = false
        owner().reconcile()
        assertEquals(failure, TaskOutbox(file).failures().single())
        granted = true
        for (other in listOf(proof.copy(conversationId = "other"), proof.copy(runId = "later"),
            proof.copy(taskId = "other"), proof.copy(status = AgentTaskStatus.FAILED))) {
            reports.value = listOf(other)
            owner().reconcile()
            assertEquals(failure, TaskOutbox(file).failures().single())
        }
        reports.value = listOf(proof)
        val resumed = owner()
        resumed.reconcile()
        assertTrue(resumed.failures.value.isEmpty())
        assertTrue(TaskOutbox(file).failures().isEmpty())
        owner().reconcile()
        assertEquals(1, calls)
    }

    @Test fun crossingQuietHoursDoesNotPostponeChatRetryUntilMorning() = runBlocking<Unit> {
        val file = temp.root.resolve("alerts.json")
        val task = AgentTask("task", "chat", "run", "worker", "goal", 1L, AgentTaskStatus.COMPLETED, unread = true,
            messages = listOf(Message("m", Role.ASSISTANT, listOf(TextPart("p", "done")))))
        val start = ZonedDateTime.parse("2026-12-25T21:59:59+08:00[Asia/Shanghai]")
        var now = start
        var reports = 0
        var alerts = 0
        val wakes = mutableListOf<Long>()
        fun owner() = TaskAlertDelivery(
            MutableStateFlow(listOf(task)), TaskOutbox(file),
            MutableStateFlow(DeliveryPreferences(linkedSetOf(DeliveryChannel.CHAT, DeliveryChannel.NOTIFY), quiet = true)),
            cancel = {}, post = { _, _, _ -> alerts++; true },
            report = {
                if (++reports == 1) {
                    now = start.plusSeconds(1)
                    throw java.io.IOException("chat storage busy")
                }
            },
            forget = {}, wake = { wakes += it }, clock = { now }, retryDelayMillis = 30_000,
        )
        val retry = start.plusSeconds(30)
        val morning = start.plusDays(1).withHour(8).withMinute(0).withSecond(0)
        assertEquals(retry.toInstant().toEpochMilli(), owner().reconcile())
        assertEquals(listOf(retry.toInstant().toEpochMilli()), wakes)
        now = retry
        assertEquals(morning.toInstant().toEpochMilli(), owner().reconcile())
        assertEquals(2, reports)
        assertEquals(0, alerts)
        now = morning
        owner().reconcile()
        assertEquals(2, reports)
        assertEquals(1, alerts)
    }

    @Test fun classifyChatDeliveryBlocksUnverifiedCompletedReportsAndPassesFailuresThrough() {
        val erroredWrite = ToolPart(
            id = "call-err",
            name = "delete_file",
            state = ToolState.OUTPUT_ERROR,
            category = ToolCategory.DELETE,
            errorText = "timeout",
        )
        val completedWithWriteError = AgentTask(
            id = "t1",
            conversationId = "c1",
            runId = "r1",
            agent = "local",
            goal = "Clean folder",
            createdAt = 1L,
            status = AgentTaskStatus.COMPLETED,
            messages = listOf(Message("m1", Role.ASSISTANT, listOf(erroredWrite))),
        )
        assertEquals(
            DeliveryOutcome.PERMANENT_FAILURE,
            classifyChatDelivery(completedWithWriteError) { reviewBeforeDelivery(it, currentGrant = { true }) },
        )
        assertEquals(
            DeliveryOutcome.AUTHORIZATION_REVOKED,
            classifyChatDelivery(completedWithWriteError) { reviewBeforeDelivery(it, currentGrant = { false }) },
        )

        val failedTask = completedWithWriteError.copy(status = AgentTaskStatus.FAILED)
        assertEquals(
            DeliveryOutcome.ACCEPTED,
            classifyChatDelivery(failedTask) { reviewBeforeDelivery(it, currentGrant = { false }) },
        )
        val interruptedTask = completedWithWriteError.copy(status = AgentTaskStatus.INTERRUPTED)
        assertEquals(
            DeliveryOutcome.ACCEPTED,
            classifyChatDelivery(interruptedTask) { reviewBeforeDelivery(it, currentGrant = { true }) },
        )
    }

    @Test fun alertDeliveryRecordsBlockedCompletedReportAndAllowsHistoricalReportWithoutFollowUpLeak() = runBlocking<Unit> {
        val outboxFile = File(temp.root, "alerts.json")
        val erroredWrite = ToolPart(
            id = "call-w1",
            name = "write_file",
            state = ToolState.OUTPUT_ERROR,
            category = ToolCategory.EDIT,
            input = "secret-body",
        )
        val blockedTask = AgentTask(
            id = "t-blocked",
            conversationId = "c1",
            runId = "r-blocked",
            agent = "local",
            goal = "Update config",
            createdAt = 1L,
            status = AgentTaskStatus.COMPLETED,
            messages = listOf(Message("m1", Role.ASSISTANT, listOf(erroredWrite))),
        )
        val tasks = MutableStateFlow(listOf(blockedTask))
        val reports = mutableListOf<String>()
        val delivery = TaskAlertDelivery(
            snapshots = tasks,
            outbox = TaskOutbox(outboxFile),
            policy = MutableStateFlow(DeliveryPreferences(setOf(DeliveryChannel.CHAT))),
            cancel = {},
            post = { _, _, _ -> true },
            report = { reports += it.runId },
            forget = {},
            wake = {},
            clock = { ZonedDateTime.parse("2026-12-25T12:00:00+08:00[Asia/Shanghai]") },
            reviewDelivery = { reviewBeforeDelivery(it, currentGrant = { true }) },
        )

        delivery.reconcile()
        assertTrue(reports.isEmpty())
        assertEquals(0, delivery.pending.value)
        assertEquals(1, delivery.failures.value.size)
        assertEquals(DeliveryOutcome.PERMANENT_FAILURE, delivery.failures.value.single().reason)
        assertEquals("r-blocked", delivery.failures.value.single().runId)

        // A historical COMPLETED attempt must not be blocked by the next run's followUps.
        val done = TaskAttempt("old-run", AgentTaskStatus.COMPLETED, 1L, finishedAt = 2L, reportMessageId = "hist-1")
        val continued = AgentTask(
            id = "t-hist",
            conversationId = "c1",
            runId = "new-run",
            agent = "local",
            goal = "Draft",
            createdAt = 1L,
            status = AgentTaskStatus.RUNNING,
            attempts = listOf(done),
            messages = listOf(Message("hist-1", Role.ASSISTANT, listOf(TextPart("p1", "done")))),
            followUps = listOf("add summary"),
            historyStart = 1,
        )
        tasks.value = listOf(blockedTask, continued)
        delivery.reconcile()
        assertEquals(listOf("old-run"), reports)
    }

    @Test fun recoveryGuidanceReflectsInterruptedTailSafetyAndMutatingCalls() {
        val base = AgentTask(
            id = "t1",
            conversationId = "c1",
            runId = "r1",
            agent = "local",
            goal = "Do work",
            createdAt = 1L,
            status = AgentTaskStatus.INTERRUPTED,
        )

        val beforeOutput = recoveryGuidance(base)
        assertEquals(InterruptedTailKind.BEFORE_FIRST_OUTPUT, beforeOutput.report.kind)
        assertEquals(R.string.route_recovery_before_output, beforeOutput.hintRes)
        assertEquals(R.string.route_restart_confirm, beforeOutput.confirmRes)
        assertFalse(beforeOutput.isWarning)

        val unconfirmed = recoveryGuidance(
            base.copy(
                messages = listOf(
                    Message(
                        "m1",
                        Role.ASSISTANT,
                        listOf(ToolPart("exec-1", "run_command", ToolState.OUTPUT_ERROR, category = ToolCategory.EXECUTE)),
                    ),
                ),
            ),
        )
        assertEquals(InterruptedTailKind.TOOL_UNCONFIRMED, unconfirmed.report.kind)
        assertEquals(listOf("exec-1"), unconfirmed.report.pendingToolCallIds)
        assertEquals(R.string.route_recovery_unconfirmed, unconfirmed.hintRes)
        assertEquals(R.string.route_restart_mutating_confirm, unconfirmed.confirmRes)
        assertTrue(unconfirmed.isWarning)

        val finishedTools = recoveryGuidance(
            base.copy(
                messages = listOf(
                    Message(
                        "m1",
                        Role.ASSISTANT,
                        listOf(ToolPart("read-1", "read_file", ToolState.OUTPUT_AVAILABLE, category = ToolCategory.READ)),
                    ),
                ),
            ),
        )
        assertEquals(InterruptedTailKind.TOOLS_FINISHED_AWAITING_ANSWER, finishedTools.report.kind)
        assertEquals(R.string.route_recovery_tools_finished, finishedTools.hintRes)
        assertEquals(R.string.route_restart_confirm, finishedTools.confirmRes)
        assertFalse(finishedTools.isWarning)

        val failed = recoveryGuidance(base.copy(status = AgentTaskStatus.FAILED))
        assertEquals(InterruptedTailKind.NONE, failed.report.kind)
        assertEquals(R.string.route_recovery_hint, failed.hintRes)
        assertFalse(failed.isWarning)
    }
}
