package dev.ai.elements.demo

import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.ToolCategory
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.model.ToolState
import dev.ai.elements.demo.data.Detail
import dev.ai.elements.demo.samples.approveAndReplanFromDraft
import dev.ai.elements.demo.ui.toDetail
import dev.ai.elements.demo.ui.toProfileField
import dev.ai.elements.harness.FileUserProfileLedgerStore
import dev.ai.elements.harness.ProfileAction
import dev.ai.elements.harness.ProfileCandidate
import dev.ai.elements.harness.ProfileProposalStatus
import dev.ai.elements.harness.ProfileSource
import dev.ai.elements.harness.UserProfileReview
import dev.ai.elements.harness.planning.GoalPlan
import dev.ai.elements.harness.planning.GoalPlanDraft
import dev.ai.elements.harness.planning.TaskPlanStore
import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.harness.runtime.DeliveryBlockReason
import dev.ai.elements.harness.runtime.reviewBeforeDelivery
import dev.ai.elements.harness.runtime.verifyPostWriteObservation
import dev.ai.elements.harness.scheduler.EventSignal
import dev.ai.elements.harness.scheduler.MissedWindowPolicy
import dev.ai.elements.harness.scheduler.WindowAction
import dev.ai.elements.harness.scheduler.evaluateEventTriage
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AutomationWindowAndProfileReviewTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun deliveryPreferencesBuildExecutionWindowAndCooldownRule() {
        val defaultPrefs = DeliveryPreferences()
        assertNull(defaultPrefs.executionWindow())

        val prefs = DeliveryPreferences(
            windowEnabled = true,
            windowStartHour = 9,
            windowEndHour = 18,
            missedPolicy = MissedWindowPolicy.SKIP,
            minWatchIntervalMinutes = 15,
        )
        val zone = ZoneId.of("Asia/Shanghai")
        val inside = ZonedDateTime.parse("2026-12-25T10:00:00+08:00[Asia/Shanghai]").toInstant().toEpochMilli()
        val outside = ZonedDateTime.parse("2026-12-25T21:00:00+08:00[Asia/Shanghai]").toInstant().toEpochMilli()
        val window = requireNotNull(prefs.executionWindow())
        assertEquals(WindowAction.RUN_NOW, window.evaluate(inside, inside, zone, "w1").action)
        assertEquals(WindowAction.DEFER, window.evaluate(outside, outside, zone, "w1").action)

        val rule = prefs.triageRule("watch-1")
        val sig = EventSignal("system.power", "connected", 1L, "fp", observedAtMs = 1_000_000L)
        assertTrue(evaluateEventTriage(rule, sig, emptyList()))
        assertFalse(evaluateEventTriage(rule, sig, listOf(1_000_000L - 5 * 60_000L)))
        assertTrue(evaluateEventTriage(rule, sig, listOf(1_000_000L - 20 * 60_000L)))
    }

    @Test fun detailMappingAndUserProfileReviewBlockResurrectionAfterWithdraw() = runBlocking<Unit> {
        for (detail in Detail.entries) {
            assertEquals(detail, detail.toProfileField().toDetail())
        }
        val review = UserProfileReview(FileUserProfileLedgerStore.scoped(temp.root, "owner-1"))
        review.withdraw(Detail.NAME.toProfileField(), "owner-1", "Alex", now = 100L)
        val candidate = ProfileCandidate(
            id = "c1",
            field = Detail.NAME.toProfileField(),
            action = ProfileAction.SET,
            scope = "owner-1",
            proposedValue = "Alex",
            source = ProfileSource("chat-1", "turn-1", excerpt = "Call me Alex", recordedAt = 200L),
        )
        val outcome = review.propose(listOf(candidate), currentValue = { _, _ -> null }, now = 200L).single()
        assertEquals(ProfileProposalStatus.SUPPRESSED_WITHDRAWN, outcome.status)
    }

    @Test fun postWriteOptionGatesUnverifiedWritesAndDraftHelperEnforcesApproval() = runBlocking<Unit> {
        assertFalse(DeliveryPreferences().requirePostWriteObservation)
        val write = ToolPart(id = "w1", name = "edit_file", input = "{}", output = "ok", state = ToolState.OUTPUT_AVAILABLE, category = ToolCategory.EDIT, location = "/note.md")
        val read = ToolPart(id = "r1", name = "read_file", input = "{}", output = "ok", state = ToolState.OUTPUT_AVAILABLE, category = ToolCategory.READ, location = "/note.md")
        val task = AgentTask(
            id = "t1", conversationId = "c1", runId = "r1", agent = "assistant", goal = "Edit",
            createdAt = 1L, status = AgentTaskStatus.COMPLETED,
            messages = listOf(Message("m1", Role.ASSISTANT, listOf(write))),
        )
        val held = reviewBeforeDelivery(
            task = task,
            currentGrant = { true },
            verifyEvidence = { candidate, _ -> verifyPostWriteObservation(candidate).verified },
        )
        assertFalse(held.mayDeliver)
        assertTrue(DeliveryBlockReason.EVIDENCE_UNVERIFIED in held.reasons)

        val verified = reviewBeforeDelivery(
            task = task.copy(messages = listOf(Message("m1", Role.ASSISTANT, listOf(write, read)))),
            currentGrant = { true },
            verifyEvidence = { candidate, _ -> verifyPostWriteObservation(candidate).verified },
        )
        assertTrue(verified.mayDeliver)

        val draft = GoalPlanDraft.parseJson("""{"steps":[{"id":"a","content":"Step A"}]}""")
        val verify = { _: String, _: String, _: String -> true }
        val existing = draft.approve(approvedByHost = true, verify = verify)
        val store = TaskPlanStore(temp.root, "goal-sample", "seed")
        store.set(draft.toPlanItems())
        val revisedJson = """{"steps":[{"id":"a","content":"Step A"},{"id":"b","content":"Step B","dependsOn":["a"]}]}"""
        assertTrue(runCatching { approveAndReplanFromDraft(revisedJson, existing, store, approvedByHost = false, verify = verify) }.isFailure)
        val res = approveAndReplanFromDraft(revisedJson, existing, store, approvedByHost = true, verify = verify)
        assertTrue(res.applied)
        assertEquals(listOf("b"), res.addedStepIds)
    }
}
