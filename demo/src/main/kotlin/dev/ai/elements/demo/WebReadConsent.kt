package dev.ai.elements.demo

import dev.ai.elements.core.agent.currentToolApproval
import dev.ai.elements.core.chat.ToolApprover
import dev.ai.elements.core.chat.ToolDecision
import dev.ai.elements.core.model.ToolCategory
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.demo.data.ResearchSettings
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** One explicit choice for anonymous HTTPS reads. A grant never follows a redirect or subdomain. */
internal fun webReadHost(call: ToolPart, settings: ResearchSettings): String? {
    if (settings.taskGrant == null) return null
    return verifiedPageHost(call, settings)
}

private fun verifiedPageHost(call: ToolPart, settings: ResearchSettings): String? {
    if (!settings.web || call.name != "web_fetch" ||
        call.category != ToolCategory.FETCH || call.source != null || call.subagent != null) return null
    val args = runCatching { Json.parseToJsonElement(call.input) as? JsonObject }.getOrNull() ?: return null
    val raw = (args["url"] as? JsonPrimitive)?.takeIf { args.size == 1 && it.isString }?.content ?: return null
    return if (call.location == raw) publicPageHost(raw, settings.hosts) else null
}

internal fun publicPageHost(raw: String, hosts: Set<String>): String? {
    if (raw.length > 2048) return null
    val url = raw.toHttpUrlOrNull() ?: return null
    if (url.toString() != raw || !url.isHttps || url.port != 443 ||
        url.username.isNotEmpty() || url.password.isNotEmpty() || url.query != null || url.fragment != null ||
        url.host !in hosts) return null
    return url.host
}

/** Root foreground model only. No reuse of task grants or approval by name alone. */
internal fun ResearchSettings.permitsChatRead(call: ToolPart): Boolean =
    automaticInChat && revision.isNotEmpty() && call.location in automaticPages && verifiedPageHost(call, this) != null

internal fun chatReadApprover(
    human: ToolApprover, policy: ResearchSettings, current: () -> Boolean,
): ToolApprover = object : ToolApprover by human {
    override suspend fun decide(toolCallId: String): ToolDecision {
        val call = currentToolApproval()
        if (call == null || call.id != toolCallId || !policy.permitsChatRead(call)) return human.decide(toolCallId)
        return ToolDecision(current())
    }
}
