package dev.ai.elements.demo

import dev.ai.elements.core.agent.AgentTool
import dev.ai.elements.core.agent.AskUser
import dev.ai.elements.core.chat.ToolApprover
import dev.ai.elements.core.chat.ToolDecision
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.model.ToolState
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import dev.ai.elements.demo.data.CapabilitySettings
import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.harness.runtime.TaskPolicy
import dev.ai.elements.harness.search.SearchMode

internal val AgentTask.investigates get() = isDependentGoal && "/investigate:" in agent
internal val AgentTask.extraReads get() = investigates && agent.substringAfter("/investigate:").substringBefore(':') == "more"
internal val AgentTask.investigationTime get() = if (investigates)
    agent.substringAfter("/investigate:").substringAfter(':').substringBefore(':').toLong().also { require(it >= 0) }
else 0L

internal data class InvestigationReads(val names: Set<String>, val grants: List<String>) {
    fun policy() = TaskPolicy(
        timeoutMillis = 30 * 60_000L, maxTaskMillis = 30 * 60_000L,
        maxToolCalls = 8, maxTaskToolCalls = 8, maxTaskTokens = 64_000L,
        allowedTools = names + setOf("read_task_result", AskUser.TOOL_NAME),
        allowLocalRestart = false,
    )
}

// Never add a new tool to an existing assignment just because a setting was enabled later.
internal fun investigationReads(profile: ProviderProfile, settings: CapabilitySettings, extra: Boolean): InvestigationReads {
    require(profile.useTools && !profile.kind.serverSideAgent && !settings.koogRuntime)
    val names = mutableSetOf<String>()
    val grants = mutableListOf<String>()
    if (extra) {
        if (settings.workspaceFiles) {
            names += "read_file"
            grants += "workspace:${settings.workspaceRevision}"
        }
        settings.research.taskGrant?.let {
            if (settings.research.guides) names += "search_knowledge"
            if (settings.research.web) names += "web_fetch"
            grants += "research:$it"
        }
        settings.search.taskGrant?.let {
            if (settings.search.route(profile, false) == SearchMode.EXTERNAL) {
                names += "web_search"
                grants += "search:$it"
            }
        }
        require(names.isNotEmpty())
    }
    return InvestigationReads(names, grants)
}

internal fun investigationTool(tool: AgentTool): AgentTool {
    require(tool.name in setOf("read_file", "web_search", "web_fetch", "search_knowledge"))
    return object : AgentTool by tool {
        override val requiresApproval = tool.requiresApproval || tool.name != "search_knowledge"
    }
}

/** Provider streams can buffer the arguments while the producer already asks for approval. */
internal fun investigationApprover(
    task: AgentTask, tasks: StateFlow<List<AgentTask>>, delegate: ToolApprover,
) = object : ToolApprover by delegate {
    override suspend fun approve(toolCallId: String) = decide(toolCallId).approved

    override suspend fun decide(toolCallId: String): ToolDecision {
        val ready = withTimeoutOrNull(10_000) {
            tasks.first { rows ->
                val current = rows.singleOrNull { it.id == task.id && it.runId == task.runId }
                current == null || !current.isActive || current.approvalArguments(toolCallId) != null
            }.singleOrNull { it.id == task.id && it.runId == task.runId && it.isActive }
        } ?: return ToolDecision(false)
        if (ready.approvalArguments(toolCallId) == null) return ToolDecision(false)
        return delegate.decide(toolCallId)
    }
}

private fun AgentTask.approvalArguments(callId: String) =
    messages.lastOrNull()?.parts?.filterIsInstance<ToolPart>()?.singleOrNull { it.id == callId }
        ?.takeIf { it.state == ToolState.APPROVAL_REQUESTED && it.input.isNotBlank() }
