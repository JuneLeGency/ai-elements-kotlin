package dev.ai.elements.harness.scheduler

import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

/** Policy applied when a scheduled execution window was missed beyond [ExecutionWindow.maxLatenessMillis]. */
enum class MissedWindowPolicy {
    /** Drop the missed firing and wait for the next allowed window. */
    SKIP,

    /** Collapse all missed firings into a single coalesced run when next eligible. */
    RUN_ONCE_COALESCE,

    /** Permanently expire this occurrence without scheduling another attempt. */
    EXPIRE,
}

/** Action chosen by [ExecutionWindow.evaluate] for one scheduled occurrence. */
enum class WindowAction { RUN_NOW, DEFER, SKIP, EXPIRE }

/**
 * Outcome of evaluating a scheduled occurrence against an [ExecutionWindow].
 * [nextEligibleAtMs] is populated for [WindowAction.DEFER] and [WindowAction.SKIP].
 * [occurrenceId] is populated for [WindowAction.RUN_NOW] and distinguishes coalesced catch-up runs.
 */
data class WindowDecision(
    val action: WindowAction,
    val nextEligibleAtMs: Long? = null,
    val occurrenceId: String? = null,
)

/**
 * Local-time execution window and missed-window policy for scheduled tasks (inspired by Mika
 * `ExecutionWindow`). Supports both daytime windows (e.g. `9..18`) and overnight windows
 * (e.g. `22..8`), handling DST transitions through [ZoneId].
 */
class ExecutionWindow(
    val allowedStartHour: Int,
    val allowedEndHour: Int,
    val maxLatenessMillis: Long = 3_600_000L,
    val missedPolicy: MissedWindowPolicy = MissedWindowPolicy.RUN_ONCE_COALESCE,
) {
    init {
        require(allowedStartHour in 0..23 && allowedEndHour in 0..23 && allowedStartHour != allowedEndHour) {
            "Hours must be in 0..23 and distinct."
        }
        require(maxLatenessMillis >= 0L) { "maxLatenessMillis must be non-negative." }
    }

    /** Check whether [nowMs] falls inside the allowed civil-time hours in [zoneId]. */
    fun isOpen(nowMs: Long, zoneId: ZoneId = ZoneId.systemDefault()): Boolean {
        val hour = ZonedDateTime.ofInstant(Instant.ofEpochMilli(nowMs), zoneId).hour
        return if (allowedStartHour < allowedEndHour) {
            hour in allowedStartHour until allowedEndHour
        } else {
            hour >= allowedStartHour || hour < allowedEndHour
        }
    }

    /** Compute the next epoch timestamp when [allowedStartHour]:00 begins after [nowMs]. */
    fun nextStartAtMs(nowMs: Long, zoneId: ZoneId = ZoneId.systemDefault()): Long {
        val now = ZonedDateTime.ofInstant(Instant.ofEpochMilli(nowMs), zoneId)
        val today = now.toLocalDate().atTime(allowedStartHour, 0).atZone(zoneId)
        val candidate = if (today.isAfter(now)) today else now.toLocalDate().plusDays(1).atTime(allowedStartHour, 0).atZone(zoneId)
        return candidate.toInstant().toEpochMilli()
    }

    /**
     * Decide whether to run, defer, skip, or expire [baseOccurrence] scheduled at [scheduledAtMs].
     * Clock rollbacks (`nowMs < scheduledAtMs`) safely defer back to [scheduledAtMs].
     */
    fun evaluate(
        scheduledAtMs: Long,
        nowMs: Long,
        zoneId: ZoneId = ZoneId.systemDefault(),
        baseOccurrence: String,
    ): WindowDecision {
        require(baseOccurrence.isNotBlank()) { "baseOccurrence must not be blank." }
        if (nowMs < scheduledAtMs) {
            return WindowDecision(WindowAction.DEFER, nextEligibleAtMs = scheduledAtMs)
        }
        val missed = nowMs - scheduledAtMs > maxLatenessMillis
        if (missed) {
            return when (missedPolicy) {
                MissedWindowPolicy.EXPIRE -> WindowDecision(WindowAction.EXPIRE)
                MissedWindowPolicy.SKIP -> WindowDecision(
                    action = WindowAction.SKIP,
                    nextEligibleAtMs = if (isOpen(nowMs, zoneId)) nowMs else nextStartAtMs(nowMs, zoneId),
                )
                MissedWindowPolicy.RUN_ONCE_COALESCE -> if (isOpen(nowMs, zoneId)) {
                    WindowDecision(WindowAction.RUN_NOW, occurrenceId = "$baseOccurrence:coalesced")
                } else {
                    WindowDecision(WindowAction.DEFER, nextEligibleAtMs = nextStartAtMs(nowMs, zoneId))
                }
            }
        }
        return if (isOpen(nowMs, zoneId)) {
            WindowDecision(WindowAction.RUN_NOW, occurrenceId = baseOccurrence)
        } else {
            WindowDecision(WindowAction.DEFER, nextEligibleAtMs = nextStartAtMs(nowMs, zoneId))
        }
    }
}

/** Payload-free event metadata evaluated locally before waking a background task. */
data class EventSignal(
    val source: String,
    val category: String,
    val sequence: Long,
    val fingerprint: String,
    val observedAtMs: Long,
) {
    init {
        require(source.isNotBlank() && category.isNotBlank() && fingerprint.isNotBlank())
    }
}

/** Filtering and rate-limiting rule for host-supplied [EventSignal] triggers (inspired by Mika `TriagePlanner`). */
data class EventTriageRule(
    val id: String,
    val sources: Set<String> = emptySet(),
    val categories: Set<String> = emptySet(),
    val minIntervalMillis: Long = 0L,
    val maxDispatchesPerWindow: Int = Int.MAX_VALUE,
    val windowMillis: Long = 3_600_000L,
) {
    init {
        require(id.isNotBlank())
        require(minIntervalMillis >= 0L && maxDispatchesPerWindow >= 1 && windowMillis > 0L)
    }
}

/**
 * Return `true` only when [signal] matches [rule]'s source/category filters, satisfies the
 * cooldown [EventTriageRule.minIntervalMillis] since the latest dispatch, and stays below
 * [EventTriageRule.maxDispatchesPerWindow] within the rolling [EventTriageRule.windowMillis].
 */
fun evaluateEventTriage(
    rule: EventTriageRule,
    signal: EventSignal,
    recentDispatchTimesMs: List<Long>,
): Boolean {
    if (rule.sources.isNotEmpty() && signal.source !in rule.sources) return false
    if (rule.categories.isNotEmpty() && signal.category !in rule.categories) return false
    val validRecent = recentDispatchTimesMs.filter { it <= signal.observedAtMs }
    val latest = validRecent.maxOrNull()
    if (latest != null && signal.observedAtMs - latest < rule.minIntervalMillis) return false
    val windowStart = (signal.observedAtMs - rule.windowMillis).coerceAtLeast(Long.MIN_VALUE)
    val inWindow = validRecent.count { it > windowStart }
    return inWindow < rule.maxDispatchesPerWindow
}
