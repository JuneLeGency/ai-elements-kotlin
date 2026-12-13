package dev.ai.elements.samples.personalagent

import dev.ai.elements.core.agent.Capability
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.harness.AgentHarness
import dev.ai.elements.harness.ToolSearch
import dev.ai.elements.harness.runtime.TaskPolicy
import dev.ai.elements.harness.runtime.selectedCapabilities
import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.harness.runtime.reportSources

suspend fun capabilitiesForAssignment(
    granted: Set<String>,
    groups: Map<String, suspend () -> Capability>,
    current: () -> Set<String>,
) = selectedCapabilities(granted, groups) { it in current() }

fun sourceLinks(task: AgentTask) = task.reportSources().map { it.url }

suspend fun reserveSearch(requested: Int) = dev.ai.elements.harness.runtime.reserveProviderToolCalls("web_search", requested)
suspend fun settleSearch(used: Int) = dev.ai.elements.harness.runtime.settleProviderToolCalls("web_search", used)

// The search tool and its targets use the same task admission and revocation path.
fun discoverableReads(profile: ProviderProfile, key: String, reads: Capability, stillGranted: () -> Boolean): AgentHarness {
    val catalog = ToolSearch(setOf("read_file", "list_directory"))
    return AgentHarness(catalog.model(profile, key), capabilities = {
        selectedCapabilities(setOf("catalog", "files"), mapOf(
            "catalog" to { catalog }, "files" to { reads },
        )) { stillGranted() }
    })
}

fun discoveryPolicy() = TaskPolicy(
    allowedTools = setOf(ToolSearch.TOOL_NAME, "read_file", "list_directory"),
    maxToolCalls = 8,
)
