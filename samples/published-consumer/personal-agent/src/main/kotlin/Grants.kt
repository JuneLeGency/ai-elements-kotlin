package dev.ai.elements.samples.personalagent

import dev.ai.elements.core.agent.Capability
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
