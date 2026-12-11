package dev.ai.elements.harness.scheduler

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Test

class ScheduledWindowTest {
    private val start = Instant.parse("2026-11-17T12:30:00Z")
    private val schedule = ScheduledTask("test", "Watch", "Check status", start.toString(), everyMinutes = 15)

    @Test
    fun periodicRetry_remainsInOriginalWindow_whenClockCrossesAnInterval() {
        val later = start.plusSeconds(31 * 60)
        assertEquals(0L, schedule.window(start, 0, -1))
        assertEquals(0L, schedule.window(later, 2, 0))
        assertEquals(2L, schedule.window(later, 0, 0))
        assertEquals(0L, schedule.copy(everyMinutes = null).window(later, 0, -1))
    }
}
