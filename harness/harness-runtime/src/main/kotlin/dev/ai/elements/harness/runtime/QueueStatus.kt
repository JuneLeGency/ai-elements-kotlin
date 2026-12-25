package dev.ai.elements.harness.runtime

/** Reason why a queued task has not started running yet. */
enum class QueueBlockReason {
    /** Next eligible task, awaiting an idle scheduler pass or storage recovery. */
    READY,

    /** All global [TaskRuntime] execution slots are occupied. */
    GLOBAL_CAPACITY,

    /** The task's parent conversation reached its active-task limit. */
    CONVERSATION_LIMIT,

    /** One or more exclusive resources are held or reserved by an earlier task (or prior run). */
    RESOURCE_BUSY,

    /** A remote cancellation request for this task run is still awaiting confirmation. */
    STOPPING_REMOTE,

    /** Task policy evaluation failed; admission will fail closed on the next drain. */
    POLICY_ERROR,
}

/**
 * Payload-free queue snapshot for one `QUEUED` task returned by [TaskRuntime.queueStatus].
 * Exposes only opaque task/run/conversation IDs, resource keys, and block reason.
 */
data class QueuedTaskInfo(
    val taskId: String,
    val runId: String,
    val conversationId: String,
    val position: Int,
    val reason: QueueBlockReason,
    val blockedByTaskIds: List<String>,
    val waitingForResources: List<String>,
)

/**
 * Detect a resource wait cycle (e.g. `A` holds `r1` and waits for `r2` while `B` holds `r2`
 * and waits for `r1`) for hosts that perform dynamic multi-step resource acquisition or nested
 * waits. Returns the opaque cyclic task ID chain (closing back onto the start ID), or an empty
 * list when the wait-for graph is acyclic.
 */
fun detectResourceWaitCycle(
    heldResources: Map<String, Set<String>>,
    waitingResources: Map<String, Set<String>>,
): List<String> {
    val ownersByResource = mutableMapOf<String, MutableList<String>>()
    for ((taskId, resources) in heldResources) {
        for (resource in resources) {
            ownersByResource.getOrPut(resource) { mutableListOf() }.add(taskId)
        }
    }
    val edges = waitingResources.mapValues { (waiter, requested) ->
        requested.flatMap { ownersByResource[it].orEmpty() }.filter { it != waiter }.distinct().sorted()
    }
    val state = mutableMapOf<String, Int>() // 1 = visiting, 2 = done
    val stack = mutableListOf<String>()

    fun dfs(node: String): List<String>? {
        state[node] = 1
        stack.add(node)
        for (next in edges[node].orEmpty()) {
            when (state[next]) {
                1 -> {
                    val start = stack.indexOf(next)
                    return stack.subList(start, stack.size) + next
                }
                null -> dfs(next)?.let { return it }
            }
        }
        stack.removeAt(stack.lastIndex)
        state[node] = 2
        return null
    }

    for (taskId in edges.keys.sorted()) {
        if (state[taskId] == null) dfs(taskId)?.let { return it }
    }
    return emptyList()
}
