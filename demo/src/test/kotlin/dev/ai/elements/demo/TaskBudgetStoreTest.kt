package dev.ai.elements.demo

import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.demo.ui.evaluateTaskBudget
import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.harness.runtime.BudgetExtensionDecision
import dev.ai.elements.harness.runtime.TaskAttempt
import dev.ai.elements.harness.runtime.TaskPolicy
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TaskBudgetStoreTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun extensionsRespectCeilingsDenialsAndRestartPersistence() = runBlocking<Unit> {
        val file = File(temp.root, "task-budgets.json")
        val policy = TaskPolicy(maxTaskToolCalls = 10, maxTaskTokens = 1_000L)
        val task = AgentTask(
            id = "task-1",
            conversationId = "c1",
            runId = "r1",
            agent = "local",
            goal = "Work",
            createdAt = 1L,
            status = AgentTaskStatus.RUNNING,
            attempts = listOf(TaskAttempt("r1", AgentTaskStatus.RUNNING, 1L, startedAt = 1L, toolCalls = 9, tokens = 900L)),
        )
        val store = TaskBudgetStore(file)

        // Initial warning fires at >= 80%.
        val initialStatus = evaluateTaskBudget(task, policy)
        assertEquals(2, initialStatus.warnings.size)

        // Denial and timeout record decision count without adding allowance.
        val denied = store.decideExtension(task.id, policy, BudgetExtensionDecision.DENIED)
        val timedOut = store.decideExtension(task.id, policy, BudgetExtensionDecision.TIMED_OUT)
        assertEquals(0, timedOut.addedToolCalls)
        assertEquals(0L, timedOut.addedTokens)
        assertEquals(2, timedOut.extensionDecisions)
        assertEquals(0, denied.addedToolCalls)

        // Approved extension persists across reopen and clears the warning via higher effective cap.
        val approved = store.decideExtension(task.id, policy, BudgetExtensionDecision.APPROVED, addToolCalls = 16, addTokens = 25_000L)
        assertEquals(16, approved.addedToolCalls)
        assertEquals(25_000L, approved.addedTokens)
        assertTrue(evaluateTaskBudget(task, policy, approved).warnings.isEmpty())

        val reopened = TaskBudgetStore(file)
        val loaded = reopened.load().getValue(task.id)
        assertEquals(16, loaded.addedToolCalls)
        assertEquals(3, loaded.extensionDecisions)

        // Repeated approvals cannot exceed host ceiling (+64 tools / +100k tokens).
        repeat(10) {
            reopened.decideExtension(task.id, policy, BudgetExtensionDecision.APPROVED)
        }
        val capped = reopened.states.value.getValue(task.id)
        assertEquals(TaskBudgetStore.MAX_ADD_TOOLS, capped.addedToolCalls)
        assertEquals(TaskBudgetStore.MAX_ADD_TOKENS, capped.addedTokens)
        assertFalse(reopened.canExtend(capped))

        // Wrap-up requires explicit authorization and is single-use across restarts.
        assertFalse(reopened.claimWrapUp(task.id, policy, authorized = false))
        assertTrue(reopened.claimWrapUp(task.id, policy, authorized = true))
        assertFalse(TaskBudgetStore(file).claimWrapUp(task.id, policy, authorized = true))

        reopened.forget(task.id)
        assertTrue(TaskBudgetStore(file).load().isEmpty())
    }
}
