package dev.ai.elements.samples.inappagent

import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.harness.AgentHarness
import dev.ai.elements.harness.ModelAttempt
import dev.ai.elements.harness.ModelCandidate
import dev.ai.elements.harness.ModelRouter

/** Only allow a switch on an explicit rejection the host knows has not been processed. */
fun routedAgent(
    profile: ProviderProfile,
    backup: String,
    authorized: () -> Boolean,
    key: suspend () -> String,
    observe: (ModelAttempt) -> Unit,
): AgentHarness {
    val route = ModelRouter(
        listOf(ModelCandidate(profile.model), ModelCandidate(backup)),
        fallbackOn = setOf(429),
    )
    return AgentHarness(route.model(profile, authorized, key, observe))
}
