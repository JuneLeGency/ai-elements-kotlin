package dev.ai.elements.samples.identity

import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ToolApprover
import dev.ai.elements.harness.AgentHarness
import dev.ai.elements.harness.ModelBinding
import dev.ai.elements.harness.UserProfile

/** Only project the fields approved for this model. Keep provenance and grant keys in the host. */
fun personalGreeting(
    model: ModelBinding,
    name: String,
    approvedRevision: String,
    currentRevision: () -> String?,
): ChatBackend = AgentHarness(model).backendWithUserProfile(
    UserProfile(preferredName = name), ToolApprover { false },
) { approvedRevision.isNotBlank() && currentRevision() == approvedRevision }
