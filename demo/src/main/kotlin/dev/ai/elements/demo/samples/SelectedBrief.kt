package dev.ai.elements.demo.samples

/** Example host policy. Only a trusted host assigns topics and renders the final text. */
internal data class BriefItem(val id: String, val topic: String, val summary: String)

/** [allowed] must check both the selection and the current recipient grant. */
internal suspend fun selectedBrief(
    items: List<BriefItem>,
    allowed: (BriefItem) -> Boolean,
    choose: suspend (List<BriefItem>) -> String,
): String? {
    val candidates = items.filter(allowed)
    if (candidates.isEmpty()) return null
    require(candidates.all { it.id.isNotBlank() } && candidates.distinctBy { it.id }.size == candidates.size)
    // Preserve the original list for validation even if the callback changes its copy.
    val id = choose(candidates.toList()).trim()
    val selected = candidates.singleOrNull { it.id == id } ?: return null
    return selected.summary.takeIf { allowed(selected) }
}
