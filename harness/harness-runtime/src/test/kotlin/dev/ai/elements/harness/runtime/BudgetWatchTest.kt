package dev.ai.elements.harness.runtime

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class BudgetWatchTest {
    @Test fun warnsOncePerResourceAndSurvivesSerializationRestart() {
        val watch = BudgetWatch(warningFraction = 0.80)
        val initial = BudgetLedgerState.from(
            "task-1",
            TaskPolicy(maxTaskMillis = 1000L, maxTaskToolCalls = 10, maxTaskTokens = 100L),
        )
        // Below threshold -> no warnings
        val (s0, w0) = watch.evaluate(initial, "run-1", elapsedMillis = 700, toolCalls = 7, tokens = 79)
        assertTrue(w0.isEmpty())

        // Cross TIME and TOKENS thresholds
        val (s1, w1) = watch.evaluate(s0, "run-1", elapsedMillis = 800, toolCalls = 7, tokens = 85)
        assertEquals(listOf(BudgetResource.TIME, BudgetResource.TOKENS), w1.map { it.resource })
        assertEquals(200L, w1[0].remaining)
        assertEquals(15L, w1[1].remaining)

        // Persist & reload across simulated restart; already warned resources must not repeat.
        val restored = Json.decodeFromString<BudgetLedgerState>(Json.encodeToString(s1))
        val (s2, w2) = watch.evaluate(restored, "run-2", elapsedMillis = 950, toolCalls = 8, tokens = 95)
        assertEquals(listOf(BudgetResource.TOOL_CALLS), w2.map { it.resource })
        assertEquals(setOf(BudgetResource.TIME, BudgetResource.TOOL_CALLS, BudgetResource.TOKENS), s2.warned)
        assertEquals(1000L, s2.effectiveTimeMillis)
        assertEquals(10, s2.effectiveToolCalls)
        assertEquals(100L, s2.effectiveTokens)
    }

    @Test fun extensionApprovalRespectsCeilingAndDenialOrTimeoutKeepCaps() {
        val watch = BudgetWatch(
            warningFraction = 0.80,
            maxTimeExtensionMillis = 500L,
            maxToolExtension = 4,
            maxTokenExtension = 50L,
        )
        val base = BudgetLedgerState.from(
            "task-2",
            TaskPolicy(maxTaskMillis = 1000L, maxTaskToolCalls = 10, maxTaskTokens = 100L),
        )
        val denied = watch.applyExtension(base, BudgetExtensionDecision.DENIED, addTimeMillis = 200, addToolCalls = 2, addTokens = 20)
        assertEquals(1000L, denied.effectiveTimeMillis)
        assertEquals(10, denied.effectiveToolCalls)
        assertEquals(100L, denied.effectiveTokens)
        assertEquals(1, denied.extensionDecisions)

        val timedOut = watch.applyExtension(denied, BudgetExtensionDecision.TIMED_OUT, addTimeMillis = 200, addToolCalls = 2, addTokens = 20)
        assertEquals(1000L, timedOut.effectiveTimeMillis)
        assertEquals(2, timedOut.extensionDecisions)

        val extended = watch.applyExtension(timedOut, BudgetExtensionDecision.APPROVED, addTimeMillis = 300, addToolCalls = 2, addTokens = 30)
        assertEquals(1300L, extended.effectiveTimeMillis)
        assertEquals(12, extended.effectiveToolCalls)
        assertEquals(130L, extended.effectiveTokens)

        // Exceeding cumulative extension ceiling is rejected.
        assertThrows(IllegalArgumentException::class.java) {
            watch.applyExtension(extended, BudgetExtensionDecision.APPROVED, addTimeMillis = 250)
        }
    }

    @Test fun wrapUpRequiresIndependentAuthorizationAndRunsAtMostOnceAcrossRestarts() {
        val watch = BudgetWatch()
        val state = BudgetLedgerState.from("task-3", TaskPolicy(maxTaskTokens = 100L))

        val (afterDenied, okDenied) = watch.claimWrapUp(state) { false }
        assertFalse(okDenied)
        assertFalse(afterDenied.wrapUpUsed)

        val (afterErr, okErr) = watch.claimWrapUp(afterDenied) { error("billing unavailable") }
        assertFalse(okErr)
        assertFalse(afterErr.wrapUpUsed)

        val (afterGrant, okGrant) = watch.claimWrapUp(afterErr) { true }
        assertTrue(okGrant)
        assertTrue(afterGrant.wrapUpUsed)

        val restored = Json.decodeFromString<BudgetLedgerState>(Json.encodeToString(afterGrant))
        val (_, okSecond) = watch.claimWrapUp(restored) { true }
        assertFalse(okSecond)

        assertThrows(CancellationException::class.java) {
            watch.claimWrapUp(state) { throw CancellationException("stop") }
        }
    }
}
