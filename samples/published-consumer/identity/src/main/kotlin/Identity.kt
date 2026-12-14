package dev.ai.elements.samples.identity

import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ToolApprover
import dev.ai.elements.harness.AgentHarness
import dev.ai.elements.harness.AgentIdentity
import dev.ai.elements.harness.ModelBinding

/** The caller selects both the identity revision and the destination. */
fun assistant(model: ModelBinding, identity: AgentIdentity, approver: ToolApprover): ChatBackend =
    AgentHarness(model).backendWithIdentity(identity, approver)
