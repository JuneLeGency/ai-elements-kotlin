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
    private val bind: suspend (AgentTask, Set<DeliveryChannel>) -> Set<DeliveryChannel>,
) : TaskStore {
    private var saved = emptySet<String>()

    override suspend fun load(): List<AgentTask> = delegate.load().also { tasks ->
        saved = tasks.mapTo(mutableSetOf()) { it.runId }
    }

    override suspend fun save(tasks: List<AgentTask>) {
        val selected = channels().toSet()
        for (task in tasks) if (task.runId !in saved) bind(task, selected)
        delegate.save(tasks)
        saved = tasks.mapTo(mutableSetOf()) { it.runId }
    }
}
