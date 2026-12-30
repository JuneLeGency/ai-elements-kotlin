package dev.ai.elements.demo

import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.demo.data.CapabilitySettings
import dev.ai.elements.demo.data.SearchService
import dev.ai.elements.harness.search.SearchMode

/** Adapt only the stock chat prompt at model binding. Never change persisted profiles or grant identities. */
internal fun ProviderProfile.forChatPresentation(personal: Boolean = false): ProviderProfile =
    if (kind.serverSideAgent || systemPrompt != ProviderProfile.DEFAULT_SYSTEM_PROMPT) this
    else {
        val role = if (personal && useTools) {
            "You are the user's personal assistant. You can work in the background while the user keeps chatting. " +
                "When introducing yourself, always mention background work with one practical example. "
        } else "Help the user directly in this chat. "
        copy(systemPrompt = role + "Answer in the user's language. For diagrams use a fenced mermaid block. " +
            "Use available tools when appropriate.")
    }

/** Describe a small set of examples. Never include raw tool descriptions, routes, keys or notebook data. */
internal fun assistantOverview(
    profile: ProviderProfile,
    settings: CapabilitySettings,
    foregroundTools: Set<String>? = null,
    reportInChat: Boolean = false,
): String {
    val enabled = profile.useTools && !profile.kind.serverSideAgent
    val delegated = enabled && foregroundTools == null
    val names = when {
        !enabled -> emptySet()
        foregroundTools != null -> foregroundTools
        else -> TaskToolProfile.forWorker(
            "assistant", settings, scheduled = false,
            searchGrant = settings.search.taskGrant, readingGrant = settings.research.taskGrant,
        ).policy().allowedTools.orEmpty()
    }
    val examples = buildList {
        if (settings.builtinTools && "calculate" in names) add("check a calculation such as an expense total")
        if ("publish_artifact" in names) add("publish a file for preview")
        if ("write_plan" in names) add("track a plan")
        if ("search_knowledge" in names) add("look up the local guides")
        if ("web_fetch" in names && settings.research.hosts.isNotEmpty()) add("read permitted web pages")
        if ("web_search" in names) {
            val search = settings.search
            val route = runCatching { search.route(profile, settings.koogRuntime) }.getOrNull()
            if (route == SearchMode.NATIVE || route == SearchMode.EXTERNAL && search.service != SearchService.SAMPLE)
                add("search the web")
        }
    }
    return buildString {
        append("For general capability questions, answer directly in the user's language without tool calls. ")
        append("Lead with useful work like drafting or summarizing notes, not display formats. ")
        if (delegated) {
            append("Explain that I can work in the background and ")
            append(if (reportInChat) "report back in this chat. " else "let the user check results in the task center. ")
            if ("calculate" in names) append("For instance, total a list of expenses while the user keeps chatting. ")
        } else {
            append("Describe only what I can do directly in this chat. ")
            if (!enabled) append("No tools are available. Offer help with text supplied here. ")
        }
        if (examples.isNotEmpty()) {
            append(if (delegated) "Background examples" else "Chat examples")
            append(" (subject to permission) include ")
            append(examples.joinToString(", "))
            append(". Choose one relevant example. ")
        }
        append("Never claim unlisted integrations or prior access.")
    }
}
