package dev.ai.elements.harness.runtime

import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.ToolCategory
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.model.ToolState
import kotlinx.coroutines.CancellationException

/** Reason why a task reply must be held back instead of delivered as a verified final answer. */
enum class DeliveryBlockReason {
    /** The task has not finished (`QUEUED`, `RUNNING`, `WAITING_APPROVAL`, or `WAITING_INPUT`). */
    TASK_NOT_TERMINAL,

    /** The host's authorization or grant generation changed, failed, or was revoked. */
    AUTHORIZATION_CHANGED,

    /** Newer user follow-up instructions queued on this task have not yet been incorporated. */
    FOLLOW_UP_PENDING,

    /** The task ended non-successfully or left a tool call streaming/preliminary. */
    EXECUTION_INCOMPLETE,

    /** A mutating tool started or errored without confirmed completion; never auto-replay. */
    WRITE_UNCONFIRMED,

    /** Host-owned evidence verification (e.g. post-write readback or `GoalPlan`) did not pass. */
    EVIDENCE_UNVERIFIED,
}

/**
 * Payload-free gate result from [reviewBeforeDelivery]. Retains only opaque IDs, enums,
 * counts, and flags so it is safe to inspect or log without leaking user content or secrets.
 */
data class DeliveryVerdict(
    val taskId: String,
    val runId: String,
    val mayDeliver: Boolean,
    val reasons: Set<DeliveryBlockReason>,
    val unconfirmedCalls: List<String>,
    val pendingFollowUpCount: Int,
    val replayAllowed: Boolean,
    val needsUserConfirmation: Boolean,
)

/** Tool categories treated as potentially mutating or side-effecting by default. */
val DEFAULT_WRITE_CATEGORIES: Set<ToolCategory> = setOf(
    ToolCategory.EDIT,
    ToolCategory.DELETE,
    ToolCategory.MOVE,
    ToolCategory.EXECUTE,
)

/** Tool categories treated as read-only observation steps for post-write verification. */
val DEFAULT_OBSERVE_CATEGORIES: Set<ToolCategory> = setOf(
    ToolCategory.READ,
    ToolCategory.SEARCH,
    ToolCategory.FETCH,
)

/**
 * Payload-free outcome of [verifyPostWriteObservation]. Carries only opaque call IDs and tool
 * names — never tool outputs, paths, or user text.
 */
data class EvidenceCheckResult(
    val verified: Boolean,
    val missingObservationCalls: List<String>,
    val missingRequiredTools: List<String>,
    val unconfirmedWriteCalls: List<String>,
)

/**
 * Verify ordered post-write observation and required tool completion within the current attempt
 * (`task.historyStart` onward). Plugs directly into [reviewBeforeDelivery]'s `verifyEvidence`.
 *
 * - Each completed mutating call (excluding `OUTPUT_DENIED`) must be followed by a later
 *   non-mutating observation call (`OUTPUT_AVAILABLE`, not streaming or preliminary).
 * - When [matchLocation] is `true` and a write declared a non-blank [ToolPart.location], only an
 *   observation matching that exact trimmed location satisfies it.
 * - Incomplete, streaming, preliminary, or errored writes populate [EvidenceCheckResult.unconfirmedWriteCalls].
 */
fun verifyPostWriteObservation(
    task: AgentTask,
    writeTools: Set<String> = emptySet(),
    writeCategories: Set<ToolCategory> = DEFAULT_WRITE_CATEGORIES,
    observeTools: Set<String> = emptySet(),
    observeCategories: Set<ToolCategory> = DEFAULT_OBSERVE_CATEGORIES,
    requiredTools: Set<String> = emptySet(),
    matchLocation: Boolean = true,
): EvidenceCheckResult {
    val turnMessages = if (task.historyStart in 0..task.messages.size) {
        task.messages.drop(task.historyStart)
    } else {
        task.messages
    }
    val unconfirmed = linkedSetOf<String>()
    val pending = mutableListOf<Pair<String, String?>>()
    val succeededTools = mutableSetOf<String>()

    fun isMutating(part: ToolPart): Boolean =
        part.name in writeTools || (part.category != null && part.category in writeCategories)

    fun isObserver(part: ToolPart): Boolean =
        part.name in observeTools || (part.category != null && part.category in observeCategories)

    for (message in turnMessages) {
        for (part in message.parts) {
            if (part !is ToolPart) continue
            val mutating = isMutating(part)
            val completed = part.state == ToolState.OUTPUT_AVAILABLE && !part.isStreaming && !part.preliminary
            if (mutating && part.state != ToolState.OUTPUT_DENIED) {
                if (!completed) {
                    unconfirmed += part.id
                } else {
                    val loc = part.location?.trim()?.takeIf { it.isNotEmpty() }
                    pending += part.id to loc
                }
            }
            if (completed) {
                succeededTools += part.name
                if (!mutating && isObserver(part)) {
                    if (!matchLocation) {
                        pending.clear()
                    } else {
                        val observedLoc = part.location?.trim()?.takeIf { it.isNotEmpty() }
                        pending.removeAll { (_, writeLoc) ->
                            writeLoc == null || (observedLoc != null && writeLoc == observedLoc)
                        }
                    }
                }
            }
        }
    }

    val missingObs = pending.map { it.first }.distinct()
    val missingRequired = requiredTools.filter { it !in succeededTools }.sorted()
    val unconfirmedList = unconfirmed.toList()
    return EvidenceCheckResult(
        verified = unconfirmedList.isEmpty() && missingObs.isEmpty() && missingRequired.isEmpty(),
        missingObservationCalls = missingObs,
        missingRequiredTools = missingRequired,
        unconfirmedWriteCalls = unconfirmedList,
    )
}

/**
 * Check a task snapshot before delivering its final answer (e.g. inside `TaskOutbox.flush`
 * or before publishing to the parent conversation).
 *
 * - Fails closed on grant or evidence exceptions while propagating [CancellationException].
 * - Never replays an attempt that already started a mutating tool (based on [writeTools] or
 *   [writeCategories]); instead flags [DeliveryVerdict.needsUserConfirmation] with the opaque
 *   call IDs in [DeliveryVerdict.unconfirmedCalls].
 * - Holds delivery when newer unaddressed [AgentTask.followUps] are present.
 */
fun reviewBeforeDelivery(
    task: AgentTask,
    currentGrant: () -> Boolean,
    writeTools: Set<String> = emptySet(),
    writeCategories: Set<ToolCategory> = DEFAULT_WRITE_CATEGORIES,
    verifyEvidence: (task: AgentTask, toolParts: List<ToolPart>) -> Boolean = { _, _ -> true },
): DeliveryVerdict {
    val reasons = linkedSetOf<DeliveryBlockReason>()
    val unconfirmed = linkedSetOf<String>()

    fun granted() = try {
        currentGrant()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        false
    }
    val grantOk = granted()
    if (!grantOk) reasons += DeliveryBlockReason.AUTHORIZATION_CHANGED

    if (task.isActive) reasons += DeliveryBlockReason.TASK_NOT_TERMINAL
    if (task.followUps.isNotEmpty()) reasons += DeliveryBlockReason.FOLLOW_UP_PENDING
    if (task.status == AgentTaskStatus.INTERRUPTED ||
        task.status == AgentTaskStatus.FAILED ||
        task.status == AgentTaskStatus.CANCELLED
    ) {
        reasons += DeliveryBlockReason.EXECUTION_INCOMPLETE
    }

    fun isMutating(part: ToolPart): Boolean =
        part.name in writeTools || (part.category != null && part.category in writeCategories)

    val turnMessages = if (task.historyStart in 0..task.messages.size) {
        task.messages.drop(task.historyStart)
    } else {
        task.messages
    }
    val replyTools = task.messages.lastOrNull()
        ?.takeIf { it.role == Role.ASSISTANT }
        ?.parts
        ?.filterIsInstance<ToolPart>()
        .orEmpty()
    val turnTools = turnMessages.flatMap { it.parts.filterIsInstance<ToolPart>() }

    var executedWrite = false
    for (part in turnTools) {
        if (isMutating(part) && part.state != ToolState.OUTPUT_DENIED) {
            executedWrite = true
            if (part.isStreaming || part.preliminary || part.state == ToolState.OUTPUT_ERROR) {
                unconfirmed += part.id
                reasons += DeliveryBlockReason.WRITE_UNCONFIRMED
            }
        }
    }
    for (part in replyTools) {
        if (part.isStreaming || part.preliminary) {
            unconfirmed += part.id
            reasons += DeliveryBlockReason.EXECUTION_INCOMPLETE
        }
    }

    val evidenceOk = if (!grantOk) true else try {
        verifyEvidence(task, replyTools)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        false
    }
    if (!evidenceOk) reasons += DeliveryBlockReason.EVIDENCE_UNVERIFIED
    if (grantOk && !granted()) reasons += DeliveryBlockReason.AUTHORIZATION_CHANGED

    val replayAllowed = task.restartable &&
        !executedWrite &&
        DeliveryBlockReason.WRITE_UNCONFIRMED !in reasons &&
        DeliveryBlockReason.AUTHORIZATION_CHANGED !in reasons
    val needsConfirmation = reasons.any {
        it == DeliveryBlockReason.WRITE_UNCONFIRMED ||
            it == DeliveryBlockReason.EXECUTION_INCOMPLETE ||
            it == DeliveryBlockReason.EVIDENCE_UNVERIFIED
    }
    return DeliveryVerdict(
        taskId = task.id,
        runId = task.runId,
        mayDeliver = reasons.isEmpty(),
        reasons = reasons.toSet(),
        unconfirmedCalls = unconfirmed.toList(),
        pendingFollowUpCount = task.followUps.size,
        replayAllowed = replayAllowed,
        needsUserConfirmation = needsConfirmation,
    )
}
