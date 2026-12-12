package dev.ai.elements.harness.runtime

import dev.ai.elements.core.chat.AgentTaskStatus
import java.util.UUID

/** Old stores have no attempt list. Preserve the last observable turn when they are first updated. */
internal fun AgentTask.currentAttempt(): TaskAttempt = attempts.lastOrNull { it.runId == runId }
    ?: TaskAttempt(runId, status, createdAt, finishedAt = finishedAt)

internal fun AgentTask.record(attempt: TaskAttempt): AgentTask {
    check(attempt.runId == runId)
    val previous = if (attempts.lastOrNull()?.runId == runId) attempts.dropLast(1) else attempts
    return copy(attempts = previous + attempt, status = attempt.status)
}

internal fun AgentTask.nextAttempt(restartedFrom: String? = null): AgentTask {
    val next = TaskAttempt(UUID.randomUUID().toString(), AgentTaskStatus.QUEUED, System.currentTimeMillis(), restartedFrom = restartedFrom)
    return copy(
        runId = next.runId, status = next.status, unread = false, error = null, finishedAt = null,
        approvalId = null, input = null, inlinePending = false, reportedInline = false, restartable = false,
        attempts = attempts.ifEmpty { listOf(currentAttempt()) } + next,
    )
}

internal fun AgentTask.decision(requestId: String, outcome: String, mayAct: Boolean): AgentTask {
    val attempt = currentAttempt()
    val key = UUID.nameUUIDFromBytes("$runId:$requestId".toByteArray()).toString()
    val receipt = TaskDecisionRecord(key, outcome, System.currentTimeMillis())
    return record(attempt.copy(status = AgentTaskStatus.RUNNING, decisions = attempt.decisions + receipt))
        .copy(approvalId = null, input = null, restartable = restartable && !mayAct)
}

/** Convert the remaining task-wide budget into stricter per-turn ceilings at admission. */
internal fun TaskPolicy.remaining(task: AgentTask): TaskPolicy {
    var timeLeft = maxTaskMillis
    var tokensLeft = maxTaskTokens
    var callsLeft = maxTaskToolCalls
    // Consume bounded balances instead of adding arbitrary restored counters. A long or
    // corrupted history must never wrap back into a positive budget.
    for (attempt in task.attempts) {
        if (attempt.runId == task.runId) continue
        val started = attempt.startedAt
        val finished = attempt.finishedAt
        if (started != null && finished != null) {
            val elapsed = (finished.coerceAtLeast(0) - started.coerceAtLeast(0)).coerceAtLeast(0)
            timeLeft = timeLeft?.let { (it - elapsed).coerceAtLeast(0) }
        }
        tokensLeft = tokensLeft?.let { (it - attempt.tokens.coerceAtLeast(0)).coerceAtLeast(0) }
        callsLeft = callsLeft?.let { (it - attempt.toolCalls.coerceAtLeast(0)).coerceAtLeast(0) }
    }
    if (timeLeft != null && timeLeft <= 0) throw RunLimit(RunFailure.TIMEOUT, "Task time budget exhausted")
    if (tokensLeft != null && tokensLeft <= 0) throw RunLimit(RunFailure.TOKEN_LIMIT, "Task token budget exhausted")
    return copy(
        resources = resources.toSet(), allowedTools = allowedTools?.toSet(), readOnlyTools = readOnlyTools.toSet(),
        timeoutMillis = listOfNotNull(timeoutMillis, timeLeft).minOrNull(),
        maxToolCalls = listOfNotNull(maxToolCalls, callsLeft).minOrNull(),
        maxTokens = listOfNotNull(maxTokens, tokensLeft).minOrNull(),
    )
}
