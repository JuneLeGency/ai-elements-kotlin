package dev.ai.elements.harness.scheduler

import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Role
import dev.ai.elements.harness.runtime.TaskRuntime
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** Bind a schedule to a stable conversation and worker. Keep its history across retries. */
class ScheduledRoute(
    val runtime: TaskRuntime,
    override val conversationId: String,
    override val agent: String,
) : ScheduledAgentRoute {
    override suspend fun execute(task: ScheduledTask, occurrence: String, stillScheduled: () -> Boolean): Message {
        check(stillScheduled()) { "Schedule was cancelled" }
        val taskId = runtime.submitOnce(conversationId, agent, task.prompt, occurrence)
        fun snapshot() = requireNotNull(runtime.tasks.value.firstOrNull { it.id == taskId }) { "Schedule was removed" }
        val taskState = snapshot()
        // The occurrence owns exactly the first attempt. A subsequent human follow-up may
        // already be running by the time WorkManager retries or attaches an observer.
        val runId = taskState.attempts.firstOrNull()?.runId ?: taskState.runId
        try {
            check(stillScheduled()) { "Schedule was cancelled" }
            val result = runtime.await(taskId, runId) ?: snapshot()
            val attempt = result.attempts.firstOrNull { it.runId == runId }
            val status = attempt?.status ?: result.status.takeIf { result.runId == runId }
            check(status == AgentTaskStatus.COMPLETED) {
                result.error?.takeIf { result.runId == runId } ?: "Scheduled run ended: $status"
            }
            val reply = if (attempt?.reportMessageId != null) {
                result.messages.firstOrNull { it.id == attempt.reportMessageId }
            } else {
                result.messages.lastOrNull()?.takeIf { result.runId == runId }
            }
            return requireNotNull(reply?.takeIf { it.role == Role.ASSISTANT }) { "Scheduled result is no longer available" }
        } finally {
            // An OS stop can be retried and reattach. Explicit schedule cancellation stops the run.
            if (!stillScheduled()) withContext(NonCancellable) { runtime.cancel(taskId, runId) }
        }
    }
}
