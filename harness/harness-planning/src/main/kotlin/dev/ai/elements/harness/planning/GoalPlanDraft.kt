package dev.ai.elements.harness.planning

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Unapproved step candidate proposed for a multi-step goal DAG.
 * Cannot carry execution status, approval flags, or evidence references.
 */
data class GoalDraftStep(
    val id: String,
    val content: String,
    val dependsOn: Set<String> = emptySet(),
    val activeForm: String = "",
)

/**
 * Candidate DAG plan awaiting explicit host/user approval before becoming an executable [GoalPlan]
 * or feeding [GoalPlan.replan].
 */
data class GoalPlanDraft(
    val steps: List<GoalDraftStep>,
    val source: String = "host",
) {
    init {
        require(steps.isNotEmpty()) { "Draft plan must contain at least one step." }
        val ids = steps.map { it.id }
        require(ids.all { it.isNotBlank() && it == it.trim() }) { "Draft step IDs must be non-blank and trimmed." }
        require(ids.toSet().size == ids.size) { "Draft step IDs must be unique." }
        require(steps.all { it.content.isNotBlank() }) { "Draft step content must be non-blank." }
        val known = ids.toSet()
        for (step in steps) {
            for (dep in step.dependsOn) {
                require(dep in known) { "Unknown prerequisite '$dep' for step '${step.id}'." }
                require(dep != step.id) { "Step '${step.id}' cannot depend on itself." }
            }
        }
        // Validate acyclicity immediately without executing or approving anything.
        GoalPlan(toPlanItems(), prerequisites()) { _, _, _ -> false }
    }

    /** Convert every draft step into a `PENDING` [PlanItem]. */
    fun toPlanItems(): List<PlanItem> = steps.map { step ->
        PlanItem(
            id = step.id,
            content = step.content,
            status = TaskStatus.PENDING,
            activeForm = step.activeForm,
        )
    }

    /** Prerequisite adjacency map suitable for [GoalPlan] and [GoalPlan.replan]. */
    fun prerequisites(): Map<String, Set<String>> =
        steps.filter { it.dependsOn.isNotEmpty() }.associate { it.id to it.dependsOn.toSet() }

    /**
     * Promote this draft into an approved [GoalPlan]. Requires explicit [approvedByHost] = `true`;
     * unapproved drafts fail closed before any task can be claimed or verified.
     */
    fun approve(
        approvedByHost: Boolean,
        verify: (stepId: String, runId: String, reference: String) -> Boolean,
    ): GoalPlan {
        check(approvedByHost) { "Goal plan draft requires explicit host approval." }
        return GoalPlan(toPlanItems(), prerequisites(), verify)
    }

    /**
     * Evolve an existing approved [GoalPlan] atomically from this draft after explicit host approval.
     * Refuses without touching [store] if unapproved or if active `IN_PROGRESS` steps conflict.
     */
    suspend fun replanApproved(
        existing: GoalPlan,
        store: TaskPlanStore,
        approvedByHost: Boolean,
        revisedVerify: (stepId: String, runId: String, reference: String) -> Boolean,
    ): GoalReplanResult {
        check(approvedByHost) { "Goal replan draft requires explicit host approval." }
        return existing.replan(store, toPlanItems(), prerequisites(), revisedVerify)
    }

    companion object {
        /**
         * Strictly parse a JSON DAG draft (`{"steps":[{"id","content","dependsOn","activeForm"}]}`).
         * Strips a single surrounding markdown JSON fence if present. Deliberately ignores any
         * model-supplied `status`, `approved`, `evidence`, or `stamp` fields so proposals can
         * never self-approve or forge completion.
         */
        fun parseJson(raw: String, source: String = "model", maxSteps: Int = 32): GoalPlanDraft {
            require(maxSteps in 1..128) { "maxSteps out of safe range." }
            val trimmed = stripJsonFence(raw.trim())
            require(trimmed.isNotEmpty() && trimmed.length <= 65_536) { "Draft JSON is empty or exceeds size limit." }
            val root = runCatching { Json.parseToJsonElement(trimmed) }.getOrElse {
                throw IllegalArgumentException("Draft JSON could not be parsed.")
            }
            require(root is JsonObject) { "Draft JSON must be an object." }
            val rawSteps = root["steps"] as? JsonArray
                ?: throw IllegalArgumentException("Draft JSON must contain a 'steps' array.")
            require(rawSteps.isNotEmpty() && rawSteps.size <= maxSteps) {
                "Draft step count must be between 1 and $maxSteps."
            }
            val parsed = rawSteps.mapIndexed { index, element ->
                val obj = element as? JsonObject
                    ?: throw IllegalArgumentException("Draft step #$index must be an object.")
                val id = (obj["id"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.trim().orEmpty()
                val content = (obj["content"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.trim().orEmpty()
                val activeForm = (obj["activeForm"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.trim().orEmpty()
                val deps = when (val rawDeps = obj["dependsOn"]) {
                    null -> emptySet()
                    is JsonArray -> rawDeps.map { dep ->
                        (dep as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.trim()
                            ?.takeIf { it.isNotEmpty() }
                            ?: throw IllegalArgumentException("Draft step '$id' has an invalid dependency entry.")
                    }.toSet()
                    else -> throw IllegalArgumentException("Draft step '$id' field 'dependsOn' must be an array.")
                }
                GoalDraftStep(id = id, content = content, dependsOn = deps, activeForm = activeForm)
            }
            return GoalPlanDraft(steps = parsed, source = source)
        }

        private fun stripJsonFence(text: String): String {
            if (!text.startsWith("```")) return text
            val firstNewline = text.indexOf('\n')
            if (firstNewline < 0) return text
            val closing = text.lastIndexOf("```")
            if (closing <= firstNewline) return text
            return text.substring(firstNewline + 1, closing).trim()
        }
    }
}
