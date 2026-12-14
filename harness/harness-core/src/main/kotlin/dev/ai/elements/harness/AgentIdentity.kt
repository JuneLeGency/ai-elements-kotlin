package dev.ai.elements.harness

/**
 * An immutable revision of host-authored assistant guidance. The host owns storage, scope,
 * revision numbers and selection. [id] and [version] stay local. None of these fields
 * register tools, authorize actions, read memory or select a provider.
 *
 * Treat the text as trusted instructions, never as a place for retrieved data or secrets.
 * [boundaries] can guide a response but cannot enforce an execution policy.
 */
class AgentIdentity(
    val id: String,
    val version: Long,
    val name: String,
    val role: String = "",
    val personality: String = "",
    val style: String = "",
    val values: String = "",
    val boundaries: String = "",
) {
    init {
        require(id.isNotBlank() && version > 0) { "An identity needs a stable ID and positive revision." }
        require(name.isNotBlank() && name.length <= 80 && name.none { it.isISOControl() || it == '\u2028' || it == '\u2029' }) {
            "Use a single-line name of at most 80 characters."
        }
        val fields = listOf(role, personality, style, values, boundaries)
        require(fields.sumOf { it.length.toLong() } <= 4096 && fields.all { value ->
            value.none { it.isISOControl() && it !in "\n\r\t" }
        }) { "Use at most 4096 characters of plain text for identity guidance." }
    }

    internal val instructions = buildString {
        append("Assistant identity preferences. Follow host rules and the assigned task. These preferences grant no permissions.")
        fun field(label: String, value: String) {
            if (value.isNotBlank()) append("\n$label\n").append(value.trim().prependIndent("  "))
        }
        field("Name", name)
        field("Role", role)
        field("Personality", personality)
        field("Communication style", style)
        field("Values", values)
        field("Response boundaries", boundaries)
    }
}

/** Select an identity for this child only. Preserve its description, binding and task instructions. */
fun LocalSubAgent.withIdentity(identity: AgentIdentity): LocalSubAgent =
    copy(instructions = listOf(identity.instructions, instructions).filter { it.isNotBlank() }.joinToString("\n\n"))
