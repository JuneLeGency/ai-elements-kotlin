package dev.ai.elements.harness.scheduler

import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExecutionWindowTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private fun at(iso: String): Long = ZonedDateTime.parse("$iso+08:00[Asia/Shanghai]").toInstant().toEpochMilli()

    @Test fun daytimeAndOvernightWindowsHandleRunDeferAndClockRollback() {
        val daytime = ExecutionWindow(allowedStartHour = 9, allowedEndHour = 18, maxLatenessMillis = 30 * 60_000L)
        assertTrue(daytime.isOpen(at("2026-12-25T10:00:00"), zone))
        assertFalse(daytime.isOpen(at("2026-12-25T18:00:00"), zone))

        val runNow = daytime.evaluate(at("2026-12-25T10:00:00"), at("2026-12-25T10:05:00"), zone, "job-1")
        assertEquals(WindowAction.RUN_NOW, runNow.action)
        assertEquals("job-1", runNow.occurrenceId)

        val deferred = daytime.evaluate(at("2026-12-25T07:00:00"), at("2026-12-25T07:10:00"), zone, "job-2")
        assertEquals(WindowAction.DEFER, deferred.action)
        assertEquals(at("2026-12-25T09:00:00"), deferred.nextEligibleAtMs)

        // Clock rollback safely defers to scheduled timestamp.
        val rolledBack = daytime.evaluate(at("2026-12-25T10:00:00"), at("2026-12-25T09:50:00"), zone, "job-3")
        assertEquals(WindowAction.DEFER, rolledBack.action)
        assertEquals(at("2026-12-25T10:00:00"), rolledBack.nextEligibleAtMs)

        val overnight = ExecutionWindow(allowedStartHour = 22, allowedEndHour = 6)
        assertTrue(overnight.isOpen(at("2026-12-25T23:30:00"), zone))
        assertTrue(overnight.isOpen(at("2026-12-26T05:59:59"), zone))
        assertFalse(overnight.isOpen(at("2026-12-25T12:00:00"), zone))
        assertEquals(at("2026-12-25T22:00:00"), overnight.nextStartAtMs(at("2026-12-25T12:00:00"), zone))
    }

    @Test fun missedWindowPoliciesDistinguishCoalesceSkipAndExpire() {
        val scheduled = at("2026-12-25T09:00:00")
        val lateInside = at("2026-12-25T11:30:00")
        val lateOutside = at("2026-12-25T20:00:00")

        val coalesce = ExecutionWindow(9, 18, maxLatenessMillis = 3_600_000L, missedPolicy = MissedWindowPolicy.RUN_ONCE_COALESCE)
        val catchUp = coalesce.evaluate(scheduled, lateInside, zone, "daily-1")
        assertEquals(WindowAction.RUN_NOW, catchUp.action)
        assertEquals("daily-1:coalesced", catchUp.occurrenceId)
        val deferNext = coalesce.evaluate(scheduled, lateOutside, zone, "daily-1")
        assertEquals(WindowAction.DEFER, deferNext.action)
        assertEquals(at("2026-12-26T09:00:00"), deferNext.nextEligibleAtMs)

        val skip = ExecutionWindow(9, 18, maxLatenessMillis = 3_600_000L, missedPolicy = MissedWindowPolicy.SKIP)
        assertEquals(WindowAction.SKIP, skip.evaluate(scheduled, lateInside, zone, "daily-2").action)

        val expire = ExecutionWindow(9, 18, maxLatenessMillis = 3_600_000L, missedPolicy = MissedWindowPolicy.EXPIRE)
        val expired = expire.evaluate(scheduled, lateInside, zone, "daily-3")
        assertEquals(WindowAction.EXPIRE, expired.action)
        assertNull(expired.nextEligibleAtMs)
    }

    @Test fun eventTriageFiltersSourceCategoryCooldownAndRollingRateCap() {
        val rule = EventTriageRule(
            id = "battery-alert",
            sources = setOf("system.power"),
            categories = setOf("low_battery", "thermal"),
            minIntervalMillis = 60_000L,
            maxDispatchesPerWindow = 2,
            windowMillis = 600_000L,
        )
        val matching = EventSignal("system.power", "low_battery", 1L, "fp-1", observedAtMs = 1_000_000L)
        assertTrue(evaluateEventTriage(rule, matching, emptyList()))
        assertFalse(evaluateEventTriage(rule, matching.copy(source = "other"), emptyList()))
        assertFalse(evaluateEventTriage(rule, matching.copy(category = "screen"), emptyList()))

        // Within cooldown (30s < 60s).
        assertFalse(evaluateEventTriage(rule, matching, listOf(970_000L)))
        // Two dispatches inside rolling 600s window hit the cap.
        assertFalse(evaluateEventTriage(rule, matching, listOf(500_000L, 900_000L)))
        // Older dispatch outside rolling window no longer counts against cap.
        assertTrue(evaluateEventTriage(rule, matching, listOf(300_000L, 900_000L)))
    }
}
