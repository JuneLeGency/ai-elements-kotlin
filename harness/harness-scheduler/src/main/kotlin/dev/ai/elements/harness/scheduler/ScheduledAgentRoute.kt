package dev.ai.elements.harness.scheduler

import dev.ai.elements.core.model.Message
import java.time.Duration
import java.time.Instant

/**
 * Opt in to a shared task center on [android.app.Application]. Return null for the original
 * headless path. The selected worker must deny unattended actions or obtain a live decision
 * through its scoped approver. Exclude scheduling tools from the unattended agent.
 *
 * The host owns notifications on this path. WorkManager records the result in the schedule,
 * while the runtime owns the run and its single inbox item.
 */
interface ScheduledTaskRuntimeHost : ScheduledAgentHost {
    fun scheduledRoute(task: ScheduledTask): ScheduledAgentRoute?
}

/** A host-provided executor for a scheduled occurrence. No task runtime is needed by the scheduler. */
interface ScheduledAgentRoute {
    val conversationId: String
    val agent: String
    suspend fun execute(task: ScheduledTask, occurrence: String, stillScheduled: () -> Boolean): Message
}

internal fun ScheduledTask.window(now: Instant, attempt: Int, previous: Long): Long {
    val interval = everyMinutes ?: return 0
    if (attempt > 0 && previous >= 0) return previous
    val elapsed = Duration.between(Instant.parse(firstRunAt), now).toMinutes().coerceAtLeast(0L)
    return elapsed / interval
}
