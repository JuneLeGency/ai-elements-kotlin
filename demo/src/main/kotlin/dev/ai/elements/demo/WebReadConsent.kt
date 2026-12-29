package dev.ai.elements.demo

import dev.ai.elements.core.model.ToolCategory
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.demo.data.ResearchSettings
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** One explicit choice for anonymous HTTPS reads. A grant never follows a redirect or subdomain. */
internal fun webReadHost(call: ToolPart, settings: ResearchSettings): String? {
    if (!settings.web || settings.taskGrant == null || call.name != "web_fetch" ||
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
