package dev.ai.elements.demo

import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.harness.runtime.DeliveryChannel
import dev.ai.elements.harness.runtime.TaskStore

/**
 * The runtime serializes store calls. Persist destination ceilings before publishing a new run,
 * including coalesced follow-ups and parallel batches. A later preference change may narrow them.
 * A failed task save can leave an unused route key, never a visible unbound assignment.
 */
internal class DeliveryBoundStore(
    private val delegate: TaskStore,
    private val channels: () -> Set<DeliveryChannel>,
    private val bind: suspend (AgentTask, Set<DeliveryChannel>) -> Unit,
) : TaskStore {
    private var saved = emptySet<String>()

    override suspend fun load(): List<AgentTask> = delegate.load().also { tasks ->
        // Bind only absent records to silence before the runtime publishes the snapshot.
        // A coalesced follow-up may also replay a previous attempt's chat receipt.
        for (task in tasks) {
            bind(task, emptySet())
            for (attempt in task.attempts) if (attempt.runId != task.runId) {
                bind(task.copy(runId = attempt.runId), emptySet())
            }
        }
        saved = tasks.mapTo(mutableSetOf()) { it.runId }
    }

    override suspend fun save(tasks: List<AgentTask>) {
        val selected = channels().toSet()
        for (task in tasks) if (task.runId !in saved) bind(task, selected)
        delegate.save(tasks)
        saved = tasks.mapTo(mutableSetOf()) { it.runId }
    }
}
