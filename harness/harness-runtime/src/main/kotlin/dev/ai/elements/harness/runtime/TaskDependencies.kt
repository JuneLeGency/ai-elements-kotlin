package dev.ai.elements.harness.runtime

import dev.ai.elements.core.chat.AgentTaskStatus
import kotlinx.serialization.Serializable

/** Host-owned route and goal for one stage. Contains no executable callback. */
class TaskStage(val agent: String, val goal: String) {
    init { require(agent.isNotBlank() && goal.isNotBlank()) }
}

/** Retain only results whose exact original receipt still passes the host's checks. */
class DependencyRepair internal constructor(
    val retained: List<TaskDependency>,
    val unresolved: List<TaskDependency>,
)

/** An exact prerequisite. A follow-up or replacement never satisfies this reference. */
@Serializable
data class TaskDependency(val taskId: String, val runId: String) {
    init { require(taskId.isNotBlank() && runId.isNotBlank()) }
}

enum class DependencyState { WAITING, READY, BLOCKED, STALE }

/** Only READY exposes inputs. Their order is the order confirmed by the host. */
class DependencyProgress internal constructor(
    val state: DependencyState,
    val completed: Int,
    val inputs: List<TaskDependency>,
)

/**
 * Persist alongside the downstream assignment. Pin only existing runs so a new task cannot
 * introduce a cycle. Recheck at admission and before using the inputs. The host supplies
 * live ownership and delivery predicates, and chooses the projection sent to the recipient.
 */
@Serializable
class TaskDependencies private constructor(
    val conversationId: String,
    @kotlinx.serialization.SerialName("required") private val entries: List<TaskDependency>,
) {
    val required: List<TaskDependency> get() = entries.toList()
    init {
        require(conversationId.isNotBlank() && required.isNotEmpty())
        require(required.distinctBy { it.taskId }.size == required.size)
    }

    fun evaluate(
        tasks: List<AgentTask>,
        authorized: (AgentTask) -> Boolean,
        delivered: (AgentTask) -> Boolean,
    ): DependencyProgress {
        val ready = mutableListOf<TaskDependency>()
        var state = DependencyState.READY
        for (ref in required) {
            val task = tasks.singleOrNull { it.id == ref.taskId }
            if (task == null || task.runId != ref.runId || task.conversationId != conversationId) {
                state = DependencyState.STALE
            } else if (!authorized(task) || (!task.isActive && task.status != AgentTaskStatus.COMPLETED) ||
                task.followUps.isNotEmpty()) {
                if (state != DependencyState.STALE) state = DependencyState.BLOCKED
            } else if (task.isActive || task.inlinePending || !delivered(task)) {
                if (state == DependencyState.READY) state = DependencyState.WAITING
            } else {
                ready += ref
            }
        }
        return DependencyProgress(state, ready.size, if (state == DependencyState.READY) ready.toList() else emptyList())
    }

    /** Suggest the smallest set of inputs to repair. This never rebinds to a different run. */
    fun repair(tasks: List<AgentTask>, accepted: (AgentTask) -> Boolean): DependencyRepair {
        val (keep, missing) = entries.partition { ref ->
            val row = tasks.singleOrNull { it.id == ref.taskId && it.conversationId == conversationId }
            row != null && row.runId == ref.runId && row.status == AgentTaskStatus.COMPLETED &&
                !row.inlinePending && row.followUps.isEmpty() && accepted(row)
        }
        return DependencyRepair(keep, missing)
    }

    companion object {
        fun capture(conversationId: String, tasks: List<AgentTask>): TaskDependencies {
            require(tasks.all { it.conversationId == conversationId && (it.isActive || it.status == AgentTaskStatus.COMPLETED) })
            return TaskDependencies(conversationId, tasks.map { TaskDependency(it.id, it.runId) })
        }
    }
}
