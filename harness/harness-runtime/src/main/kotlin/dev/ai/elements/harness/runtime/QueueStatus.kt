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
