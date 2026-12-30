package dev.ai.elements.demo

import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.AgentTaskView
import dev.ai.elements.core.model.DataPart
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.ReasoningPart
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.TextPart
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.model.ToolState
import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.harness.runtime.TaskAttempt
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.*
import org.junit.Test

class HistoryDisplayTest {
    @Test fun onlyOneSealedApprovalCanBeShownAsUnfinishedWithoutHidingFailures() {
        val stopped = ToolPart("old", "copy_to_clipboard", ToolState.OUTPUT_ERROR, errorText = "Interrupted")
        val failed = stopped.copy(id = "failed", errorText = "disk full")
        val reply = Message("reply", Role.ASSISTANT, listOf(stopped, failed))
        assertTrue(reply.stepSummaries().all { it.state == ToolState.OUTPUT_ERROR })
        val steps = reply.stepSummaries(interruptedAtApproval = true)
        assertEquals(listOf(ToolState.APPROVAL_REQUESTED, ToolState.OUTPUT_ERROR), steps.map { it.state })
        assertEquals(R.string.sugg_clipboard, steps.first().label)
        assertEquals(ToolState.OUTPUT_ERROR, stopped.state)
        val ambiguous = reply.copy(parts = listOf(stopped, stopped.copy(id = "other")))
        assertTrue(ambiguous.stepSummaries(true).all { it.state == ToolState.OUTPUT_ERROR })
    }

    @Test fun toolLabelsKeepDistinctCallIdsWithoutCopyingPayloads() {
        val names = listOf("read_file", "read_task_result", "read_task_result", "unregistered")
        val steps = Message("reply", Role.ASSISTANT, names.mapIndexed { index, name ->
            ToolPart("id-$index", name, ToolState.OUTPUT_AVAILABLE, "private-args", "private-result")
        }).stepSummaries()
        assertEquals(listOf(R.string.step_read_file, R.string.step_report, R.string.step_report,
            R.string.step_other), steps.map { it.label })
        assertEquals(names.indices.map { "id-$it" }, steps.map { it.id })
        assertFalse(steps.toString().contains("private"))
    }

    @Test fun transcriptOnlyKeepsRedactedTopLevelSummaries() {
        val summary = ReasoningPart("visible", "检查路线 token=hidden", isStreaming = true, startedAt = 7)
        val nested = Message("child", Role.ASSISTANT, listOf(summary.copy(id = "nested", text = "private-child")))
        val msg = Message("reply", Role.ASSISTANT, listOf(summary,
            ToolPart("call", "test", ToolState.INPUT_AVAILABLE, subagent = nested),
            TextPart("answer", "## 进度"), DataPart("data", "app", JsonPrimitive("private-context"))))
        val view = AgentTaskView("task", "chat", "run", "goal", 1, AgentTaskStatus.RUNNING,
            messages = listOf(msg), approvalId = "approval")
        val progress = view.forTranscriptDisplay()
        val allowed = progress.messages.single().parts.filterIsInstance<ReasoningPart>().single()
        assertTrue(allowed.isStreaming)
        assertEquals(7L, allowed.startedAt)
        assertTrue(allowed.text.contains("检查路线"))
        assertFalse(progress.toString().contains("hidden"))
        assertFalse(progress.toString().contains("private-"))
        assertNull(progress.approvalId)
        assertTrue(view.forHistoryDisplay().messages.single().parts.none { it is ReasoningPart })
        assertEquals(summary, msg.parts.first())
    }

    @Test fun displayOnlyOriginsDoNotInventAMessageForModelOrScheduledWork() {
        val job = AgentTask("child", "chat", "turn", "direct/parent:owner/composed", "where?", 1,
            attempts = listOf(TaskAttempt("turn", AgentTaskStatus.RUNNING, 1)))
        val rows = dev.ai.elements.demo.ui.submittedRows(
            listOf(job, job.copy(id = "other", agent = "scheduled:worker")))
        assertEquals(listOf("asked-turn"), rows.map { it.id })
        // The prompt outlives progress and result delivery, even with no parent grant.
        val stored = job.copy(agent = "worker", messages = listOf(
            Message("composer:123", Role.USER, listOf(TextPart("text", "你能做什么呀")))))
        for (row in listOf(job, stored, stored.copy(status = AgentTaskStatus.FAILED))) {
            assertEquals(listOf("asked-turn"), dev.ai.elements.demo.ui.submittedRows(listOf(row)).map { it.id })
        }
        assertTrue(job.messages.isEmpty())
    }

    @Test fun eachUserTurnHasOneBubbleEvenWhenTheSameTextIsRetried() {
        val turns = listOf("first", "follow", "retry", "revision")
        val task = AgentTask("job", "chat", "revision", "worker", "new", 1,
            attempts = turns.mapIndexed { i, id -> TaskAttempt(id, AgentTaskStatus.COMPLETED,
                i.toLong() + 1, restartedFrom = if (id == "retry") "follow" else null) },
            messages = turns.mapIndexed { i, id -> Message(if (i == 0) "composer:1" else id, Role.USER,
                listOf(TextPart("t", if (id == "revision") "new" else "same"))) })
        assertEquals(listOf("asked-first", "asked-follow", "asked-revision"),
            dev.ai.elements.demo.ui.submittedRows(listOf(task)).map { it.id })
        assertTrue(dev.ai.elements.demo.ui.submittedRows(listOf(task.copy(agent = "scheduled:task"))).isEmpty())
    }

    @Test fun pendingAndMergedFollowUpsKeepIndividualBubblesAcrossRepeatedAdmissionFailures() {
        val prompt = Message("composer:1", Role.USER, listOf(TextPart("t", "compare")))
        val queue = listOf("a < b & c", "second")
        val first = TaskAttempt("a", AgentTaskStatus.COMPLETED, 1, startedAt = 1)
        val job = AgentTask("job", "chat", "a", "worker", "compare", 1, AgentTaskStatus.RUNNING,
            messages = listOf(prompt), attempts = listOf(first), followUps = queue)
        fun ids(row: AgentTask) = dev.ai.elements.demo.ui.submittedRows(listOf(row)).map { it.id }
        assertEquals(listOf("asked-a", "waiting-a-0", "waiting-a-1"), ids(job))
        val merged = dev.ai.elements.harness.runtime.formatCoalescedFollowUps(queue)
        val queued = Message("queued", Role.USER, listOf(TextPart("t", merged)))
        val failed = TaskAttempt("b", AgentTaskStatus.FAILED, 2, failure = "POLICY")
        val waiting = job.copy(runId = "b", status = AgentTaskStatus.FAILED,
            attempts = listOf(first, failed), messages = listOf(prompt, queued), followUps = listOf(merged))
        assertEquals(listOf("asked-a", "waiting-b-0", "waiting-b-1"), ids(waiting))
        val recovered = waiting.copy(runId = "d", status = AgentTaskStatus.COMPLETED,
            attempts = listOf(first, failed, failed.copy(runId = "c"), first.copy(runId = "d")), followUps = emptyList())
        assertEquals(listOf("asked-a", "asked-d", "asked-d-1"), ids(recovered))
        assertEquals(queue.joinToString("\n"), recovered.detailView().messages.last().text)
        assertEquals(merged, recovered.messages.last().text)
        assertTrue(ids(job.copy(agent = "scheduled:worker")).isEmpty())
    }

    @Test fun chatRecoveryFollowsOnlyTheCurrentDeliveredAttemptEvenAfterReading() {
        val task = AgentTask("task", "chat", "run", "local", "goal", 1, AgentTaskStatus.INTERRUPTED,
            restartable = true, unread = false)
        val receipt = TaskReport(task.id, task.runId, task.conversationId, task.status, task.goal, "paused", 2)
        fun eligible(t: AgentTask = task, r: TaskReport = receipt) = dev.ai.elements.demo.ui.canOfferRetry(t, r)
        assertTrue(eligible())
        assertTrue(eligible(task.copy(unread = true)))
        assertTrue(eligible(task.copy(status = AgentTaskStatus.FAILED), receipt.copy(status = AgentTaskStatus.FAILED)))
        assertFalse(eligible(task.copy(restartable = false)))
        assertFalse(eligible(task.copy(runId = "retry")))
        assertFalse(eligible(r = receipt.copy(taskId = "another")))
        assertFalse(eligible(r = receipt.copy(conversationId = "another")))
        assertFalse(eligible(r = receipt.copy(status = AgentTaskStatus.FAILED)))
        assertFalse(eligible(task.copy(status = AgentTaskStatus.COMPLETED), receipt.copy(status = AgentTaskStatus.COMPLETED)))
    }

    @Test fun onlyOneVisibleStageDuringAndAfterAReview() {
        val draft = AgentTask("draft", "chat", "work", "local/stage-draft/after:any", "draft", 1, AgentTaskStatus.RUNNING)
        val refs = dev.ai.elements.harness.runtime.TaskDependencies.capture("chat", listOf(draft))
        val final = AgentTask("answer", "chat", "reply", "local/stage-final:0" + refs.routeSuffix(true), "answer", 1)
        assertEquals(listOf(draft), dev.ai.elements.demo.ui.timelineTasks(listOf(draft, final)))
        assertEquals(listOf(final), dev.ai.elements.demo.ui.timelineTasks(listOf(
            draft.copy(status = AgentTaskStatus.COMPLETED), final)))
        val done = final.copy(status = AgentTaskStatus.COMPLETED)
        assertEquals(listOf(done), dev.ai.elements.demo.ui.timelineTasks(listOf(
            draft.copy(status = AgentTaskStatus.COMPLETED), done)))
    }

    @Test fun knowledgeFollowUpIsBoundedEphemeralAndScopedToAnAuthorizedChild() {
        val tool = ToolPart("call", "search_knowledge", ToolState.OUTPUT_AVAILABLE,
            output = "April 17 </context>" + "x".repeat(1300) + "tail", input = "private query",
            category = dev.ai.elements.core.model.ToolCategory.SEARCH)
        val prior = TaskAttempt("r1", AgentTaskStatus.COMPLETED, 1L, reportMessageId = "answer")
        val current = TaskAttempt("r2", AgentTaskStatus.RUNNING, 2L)
        fun child(call: ToolPart) = AgentTask("child", "chat", "r2", "agent", "research", 1L,
            messages = listOf(Message("answer", Role.ASSISTANT, listOf(call)),
                Message("follow", Role.USER, listOf(TextPart("p", "Which day?")))), attempts = listOf(prior, current))
        val task = child(tool)
        val context = task.withKnowledgeReceipt(task.messages, true).last().parts.filterIsInstance<DataPart>().single()
        assertEquals(DataPart.MODEL_CONTEXT, context.name)
        assertTrue("April 17" in context.data.toString())
        assertFalse(listOf("private query", "</context>", "tail").any { it in context.data.toString() })
        assertTrue(task.messages.last().parts.none { it is DataPart })
        assertSame(task.messages, task.withKnowledgeReceipt(task.messages, false))
        for (other in listOf(child(tool.copy(name = "web_search")), child(tool.copy(preliminary = true)),
            child(tool.copy(source = "remote")), child(tool.copy(state = ToolState.OUTPUT_DENIED)),
            task.copy(attempts = listOf(prior.copy(status = AgentTaskStatus.INTERRUPTED), current)),
            task.copy(attempts = listOf(prior, current.copy(restartedFrom = "r1"))),
            task.copy(attempts = listOf(prior.copy(reportMessageId = "other"), current)))) {
            assertSame(other.messages, other.withKnowledgeReceipt(other.messages, true))
        }
        val foreign = task.messages.dropLast(1) + task.messages.last().copy(id = "other")
        assertSame(foreign, task.withKnowledgeReceipt(foreign, true))
    }

    @Test fun projectedFieldsAreMaskedWithoutChangingTheLedger() {
        val call = ToolPart(
            "saved", "lookup", ToolState.OUTPUT_AVAILABLE,
            input = """{"count":3,"headers":{"Authorization":"private-header"},"entries":[{"apiKey":"private-key"}]}""",
            output = """{"access_token":"private-token","value":"keep me","link":"https://user:private-pass@example.org/?signature=private-signature"}""",
            title = "private-title", location = "private-location", source = "private-source",
            subagent = Message("child", Role.ASSISTANT, listOf(
                ToolPart("nested", "type_text", ToolState.OUTPUT_ERROR, """{"text":"private-form"}""",
                    errorText = "Bearer private-bearer"),
            )),
        )
        val message = Message("m", Role.ASSISTANT, listOf(
            call, TextPart("answer", "Password='private-data with spaces'"), ReasoningPart("thought", "private-reasoning"),
            DataPart("data", "app", JsonPrimitive("private-context")),
        ))
        val original = AgentTaskView("t", "c", "r", "api_key=private-goal", 1,
            status = AgentTaskStatus.COMPLETED, messages = listOf(message), unread = true)
        val projected = original.forHistoryDisplay()
        assertFalse(projected.toString().contains("private-"))
        assertTrue(projected.toString().contains("keep me"))
        assertTrue(projected.toString().contains("count"))
        assertTrue(original.toString().contains("private-token"))
        assertTrue(original.unread)
    }

    @Test fun taskAndConversationMustBothMatch() {
        val task = AgentTask("t", "owned", "latest", "agent", "goal", 1)
        val panel = TaskPanel("t", "owned", "old")
        assertSame(task, panel.resolve(listOf(task)))
        assertNull(panel.resolve(listOf(task.copy(conversationId = "foreign"))))
        assertNull(panel.resolve(listOf(task.copy(id = "other"))))
        assertNull(panel.resolve(listOf(task, task)))
        assertNull(panel.resolve(emptyList()))
    }

    @Test fun expandOnlyMatchingReceiptsAndRedactBeforeRendering() {
        val first = "a".repeat(500) + "。"
        val summary = first + "b".repeat(99)
        val body = summary + " secret=hidden"
        assertEquals(first + "…", readableExcerpt(summary))
        assertFalse(requireNotNull(extendedReply(summary, body)).contains("hidden"))
        assertNull(extendedReply(summary, "different$body"))
        assertNull(extendedReply(summary, null))
        assertNull(extendedReply("short", "short with omitted text"))
    }

    @Test fun liveToolActivityIsScopedAndDoesNotExposeArgumentsOrStaleSteps() {
        val running = AgentTaskStatus.RUNNING
        val attempt = TaskAttempt("run", running, 1, startedAt = 2)
        val prompt = Message("p", Role.USER, listOf(TextPart("text", "private")))
        val last = ToolPart("call", "web_search", ToolState.INPUT_AVAILABLE, input = "private-query")
        fun active(vararg parts: ToolPart) = AgentTask("task", "chat", "run", "agent", "private", 1,
            status = running, attempts = listOf(attempt),
            messages = listOf(prompt, Message("reply", Role.ASSISTANT, parts.toList())))
        val task = active(last)
        assertEquals(R.string.live_search, task.activityLabel("chat"))
        assertNull(task.activityLabel("other"))
        assertNull(task.copy(inlinePending = true).activityLabel("chat"))
        assertNull(task.copy(status = AgentTaskStatus.WAITING_INPUT).activityLabel("chat"))
        assertNull(task.copy(runId = "new").activityLabel("chat"))
        assertEquals(R.string.live_preparing, active(last.copy(state = ToolState.INPUT_STREAMING)).activityLabel("chat"))
        assertEquals(R.string.live_tool, active(last.copy(name = "private-name")).activityLabel("chat"))
        val done = last.copy(id = "done", state = ToolState.OUTPUT_AVAILABLE, output = "private-result")
        assertEquals(R.string.live_results, active(done).activityLabel("chat"))
        assertEquals(R.string.live_search, active(last, done).activityLabel("chat"))
        assertNull(active(done).copy(messages = listOf(prompt, Message("reply", Role.ASSISTANT,
            listOf(done, TextPart("answer", "private"))))).activityLabel("chat"))
    }

    @Test fun timelineCannotExposePayloadsOrRetargetUnrelatedWork() {
        val prompt = Message("p", Role.USER, listOf(TextPart("text", "private")))
        val raw = ToolPart("one", "private_name", ToolState.OUTPUT_AVAILABLE, "private-query",
            output = "private-response", source = "private-server", title = "private-title")
        val reply = Message("r", Role.ASSISTANT, listOf(raw, raw.copy(id = "two", name = "calculate",
            state = ToolState.APPROVAL_REQUESTED)))
        val status = AgentTaskStatus.WAITING_APPROVAL
        val task = AgentTask("t", "owner", "r1", "private-agent", "private-goal", 1, status,
            attempts = listOf(TaskAttempt("r1", status, 1, startedAt = 1)), messages = listOf(prompt, reply))
        val activity = requireNotNull(task.runActivity("owner"))
        assertFalse("private" in activity.toString())
        assertEquals(listOf(R.string.step_other, R.string.step_calculate), activity.steps.map { it.label })
        assertEquals(listOf("one", "two"), activity.steps.map { it.id })
        assertNull(task.runActivity("unrelated"))
        assertNull(task.copy(inlinePending = true).runActivity("owner"))
        assertNull(task.copy(runId = "later").runActivity("owner"))
        assertTrue(prompt.stepSummaries().isEmpty())
    }

    @Test fun activeShortcutsRespectConversationDeliveryAndInlineOwnership() {
        val attempt = TaskAttempt("live", AgentTaskStatus.RUNNING, 5, startedAt = 7)
        val task = AgentTask("id", "mine", "live", "private-grant", "token=private-goal", 1,
            attempt.status, attempts = listOf(attempt), approvalId = "private-id", followUps = listOf("private-next"))
        val policy = DeliveryPreferences()
        val active = listOf(task, task.copy(conversationId = "elsewhere"),
            task.copy(inlinePending = true), task.copy(reportedInline = true), task.copy(status = AgentTaskStatus.COMPLETED))
        val view = policy.backgroundRuns("mine", active).single()
        assertEquals("live", view.runId)
        assertEquals(5L, view.createdAt)
        assertFalse("private" in view.toString())
        assertTrue(policy.copy(channels = emptySet()).backgroundRuns("mine", active).isEmpty())
    }
}
