package dev.ai.elements.a2a

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import org.a2aproject.sdk.spec.AgentCard

/** One configured endpoint and its A2A Agent Card. The app retains authority over endpoint selection. */
class AgentTarget(val agent: A2aAgent, val card: AgentCard) {
    /** Match stable skill IDs, names and tags from A2A §4.4.5. Descriptions are display text. */
    fun supports(skill: String): Boolean {
        val key = skill.trim()
        return key.isNotEmpty() && card.skills().orEmpty().any { capability ->
            capability.id().equals(key, true) || capability.name().equals(key, true) ||
                capability.tags().orEmpty().any { it.equals(key, true) }
        }
    }
}

/**
 * Query only configured peers. Return all matching targets so the caller can disambiguate.
 * No prompt or task data is sent during discovery. Unreachable peers are omitted.
 */
suspend fun discoverAgents(
    agents: List<A2aAgent>,
    skill: String? = null,
    timeoutMs: Long = 5_000,
): List<AgentTarget> = coroutineScope {
    require(timeoutMs > 0)
    agents.distinctBy { it.agentUrl }.map { agent ->
        async {
            agent.cardOrNull(timeoutMs)?.let { AgentTarget(agent, it) }
        }
    }.awaitAll().filterNotNull().filter { skill.isNullOrBlank() || it.supports(skill) }
}
