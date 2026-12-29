package dev.ai.elements.demo.data

import dev.ai.elements.harness.fetch.WebFetch
import kotlinx.serialization.Serializable

/** Independent from search and model credentials. One revision binds a complete reading policy. */
@Serializable
data class ResearchSettings(
    val web: Boolean = false,
    val guides: Boolean = false,
    val tasks: Boolean = false,
    val hosts: Set<String> = setOf("junelegency.github.io", "kotlinlang.org", "en.wikipedia.org", "zh.wikipedia.org"),
    val revision: String = "",
    val automaticPages: Set<String> = emptySet(),
    val automaticInChat: Boolean = false,
) {
    val active get() = web || guides
    val taskGrant get() = revision.takeIf { tasks && active && it.isNotEmpty() }

    fun webReader() = WebFetch(hosts, requiresApproval = true)
}
