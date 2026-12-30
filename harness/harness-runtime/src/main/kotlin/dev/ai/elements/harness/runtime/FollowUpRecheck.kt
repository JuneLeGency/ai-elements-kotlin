package dev.ai.elements.harness.runtime

import dev.ai.elements.core.model.ToolCategory

/**
 * Coalesced single-turn re-check plan produced by [planFollowUpRecheck].
 * Combines queued user follow-ups into one prompt while preserving unconfirmed-write guards.
 */
data class FollowUpRecheckPlan(
    val taskId: String,
    val runId: String,
    val mergedFollowUps: List<String>,
    val prompt: String,
    val requiresUserConfirmation: Boolean,
    val unconfirmedWriteCalls: List<String>,
)

private val constraintElement = Regex("""<constraint index="[0-9]+">([^<]*)</constraint>""")

/**
 * Display the separate items in a known merged follow-up. Only accept a complete, canonical
 * [formatCoalescedFollowUps] round trip. A match is not proof of origin or permission.
 * Never use this display projection to re-submit work or replace stored model history.
 */
fun splitCoalescedFollowUps(prompt: String): List<String>? {
    if (!prompt.startsWith("Re-check the current task result against all added user constraints")) return null
    val items = constraintElement.findAll(prompt).map {
        it.groupValues[1].replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")
    }.toList()
    if (items.size < 2 || items.any(String::isBlank)) return null
    return items.takeIf { formatCoalescedFollowUps(it) == prompt }
}

private fun escapeConstraintText(text: String): String =
    text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

/**
 * Format pending user follow-ups for a single turn. A single non-blank item is returned verbatim;
 * multiple items are XML-escaped inside `<follow_up_constraints>` so user text cannot spoof tags.
 */
fun formatCoalescedFollowUps(followUps: List<String>): String {
    val items = followUps.map(String::trim).filter(String::isNotEmpty)
    require(items.isNotEmpty()) { "followUps must contain at least one non-blank item." }
    if (items.size == 1) return items.single()
    val body = items.mapIndexed { index, item ->
        "  <constraint index=\"${index + 1}\">${escapeConstraintText(item)}</constraint>"
    }.joinToString("\n")
    return "Re-check the current task result against all added user constraints in one pass:\n" +
        "<follow_up_constraints>\n$body\n</follow_up_constraints>\n" +
        "For filtering or reformatting, reuse facts in the previous answer when sufficient. " +
        "If facts are missing or need refreshing, use an authorized read-only tool if available. " +
        "Never repeat an earlier write.\n" +
        "Filtering output contract: apply ALL filters privately before writing. Start directly with the " +
        "first match. Every item in the entire reply must satisfy every constraint. " +
        "Return only matching items, one per line unless the user specified a format. " +
        "Omit the filtering process, comparisons and rejected identifiers. If nothing matches, say so in one sentence."
}

/**
 * Build a single-turn re-check plan merging all pending [AgentTask.followUps], or `null` when
 * there are no pending follow-ups or [currentGrant] fails / is revoked.
 *
 * When [reviewBeforeDelivery] flags [DeliveryBlockReason.WRITE_UNCONFIRMED], the returned plan
 * marks [FollowUpRecheckPlan.requiresUserConfirmation] = `true`, lists opaque call IDs, and
 * instructs the model never to replay those mutating calls automatically.
 */
fun planFollowUpRecheck(
    task: AgentTask,
    currentGrant: () -> Boolean,
    writeTools: Set<String> = emptySet(),
    writeCategories: Set<ToolCategory> = DEFAULT_WRITE_CATEGORIES,
): FollowUpRecheckPlan? {
    val pending = task.followUps.map(String::trim).filter(String::isNotEmpty)
    if (pending.isEmpty()) return null
    val verdict = reviewBeforeDelivery(
        task = task,
        currentGrant = currentGrant,
        writeTools = writeTools,
        writeCategories = writeCategories,
    )
    if (DeliveryBlockReason.AUTHORIZATION_CHANGED in verdict.reasons) return null
    val unconfirmed = if (DeliveryBlockReason.WRITE_UNCONFIRMED in verdict.reasons) {
        verdict.unconfirmedCalls
    } else {
        emptyList()
    }
    val basePrompt = formatCoalescedFollowUps(pending)
    val prompt = if (unconfirmed.isEmpty()) {
        basePrompt
    } else {
        basePrompt + "\nDo NOT replay unconfirmed mutating tool calls (${unconfirmed.joinToString(", ")}); report them for user confirmation."
    }
    return FollowUpRecheckPlan(
        taskId = task.id,
        runId = task.runId,
        mergedFollowUps = pending,
        prompt = prompt,
        requiresUserConfirmation = unconfirmed.isNotEmpty(),
        unconfirmedWriteCalls = unconfirmed,
    )
}
