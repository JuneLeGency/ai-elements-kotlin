package dev.ai.elements.demo

import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.harness.runtime.TaskAttempt
import dev.ai.elements.harness.runtime.TaskDecisionRecord
import org.junit.Assert.*
import org.junit.Test

class GoalRecoveryTest {
    private val attempt = TaskAttempt("run", AgentTaskStatus.INTERRUPTED, 1, startedAt = 100)
    private val task = AgentTask("id", "room", "run", "model/recover-join/after:refs", "goal", 1,
        attempt.status, attempts = listOf(attempt), restartable = true)

    @Test fun remoteConnectionsKeepTheirNetworkConstraint() {
        assertTrue(localJoinEndpoint("http://127.0.0.1:1234/v1"))
        assertTrue(localJoinEndpoint("http://[::1]/v1"))
        assertFalse(localJoinEndpoint("https://127.0.0.1.example.org/"))
        assertFalse(localJoinEndpoint("https://127.0.0.1@example.org/"))
        assertFalse(localJoinEndpoint("https://example.org/127.0.0.1"))
        assertFalse(localJoinEndpoint(""))
    }

    @Test fun onlyFirstExplicitlyEnabledInterruptedSynthesisIsEligible() {
        assertTrue(task.canRecoverJoin(100))
        assertFalse(task.canRecoverJoin(99))
        assertFalse(task.canRecoverJoin(600100))
        assertFalse(task.copy(agent = "model/after:refs").canRecoverJoin(101))
        assertFalse(task.copy(agent = "model/review-join/recover-join/after:refs").canRecoverJoin(101))
        assertFalse(task.copy(status = AgentTaskStatus.CANCELLED).canRecoverJoin(101))
        assertFalse(task.copy(restartable = false).canRecoverJoin(101))
        assertFalse(task.copy(followUps = listOf("more")).canRecoverJoin(101))
        assertFalse(task.copy(attempts = listOf(attempt, attempt)).canRecoverJoin(101))
        for (other in listOf(attempt.copy(restartedFrom = "old"), attempt.copy(toolCalls = 1),
            attempt.copy(startedAt = null), attempt.copy(runId = "other"),
            attempt.copy(decisions = listOf(TaskDecisionRecord("call", "APPROVED", 50))))) {
            assertFalse(task.copy(attempts = listOf(other)).canRecoverJoin(101))
        }
    }
}
