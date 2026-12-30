package dev.ai.elements.harness.runtime

import java.util.UUID

/** Stable namespaced UI identity only. Keep the text-part ID opaque and never parse it. */
internal fun taskReceiptPartId(owner: String, task: String, run: String): String {
    val name = "handoff-v1:${owner.length}:$owner${task.length}:$task$run"
    return UUID.nameUUIDFromBytes(name.toByteArray(Charsets.UTF_8)).toString()
}

/**
 * Match the receipt text IDs emitted by a [TaskRouter] with scopedReceiptIds enabled.
 * Pass only tasks the host permits this conversation to display. Dispatch acknowledges
 * the first attempt only. Later turns do not inherit that acknowledgement. Ambiguous
 * records, foreign conversations and unknown IDs have no match. Rebuild on restore.
 *
 * This projection does not establish provenance or grant access. Never use it to approve,
 * resume, deliver or authorize work. No new protocol fields are sent to a model.
 */
fun taskReceiptIndex(conversationId: String, tasks: List<AgentTask>): Map<String, TaskDependency> {
    require(conversationId.isNotBlank())
    val owned = tasks.filter { it.conversationId == conversationId }
    val taskCounts = owned.groupingBy { it.id }.eachCount()
    val runCounts = owned.asSequence().flatMap { it.attempts.asSequence() }.groupingBy { it.runId }.eachCount()
    return buildMap {
        for (task in owned) {
            if (task.id.isBlank() || taskCounts[task.id] != 1) continue
            val run = task.attempts.firstOrNull()?.runId ?: continue
            if (run.isBlank() || runCounts[run] != 1) continue
            put(taskReceiptPartId(conversationId, task.id, run), TaskDependency(task.id, run))
        }
    }
}
