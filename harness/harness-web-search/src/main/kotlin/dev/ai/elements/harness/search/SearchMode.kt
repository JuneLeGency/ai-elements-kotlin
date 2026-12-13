package dev.ai.elements.harness.search

import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.core.provider.openai.OpenAiResponsesBackend
import dev.ai.elements.core.provider.openai.ResponsesWebSearch
import dev.ai.elements.harness.ModelBinding

/** Search is resolved before the first model request. AUTO is never a retry strategy. */
enum class SearchMode {
    DISABLED, EXTERNAL, NATIVE, AUTO;

    /**
     * Return DISABLED, EXTERNAL or NATIVE. Report native support only for an endpoint and model
     * verified to enforce every restriction. [externalConfigured] also includes host consent
     * and the ability to enforce those restrictions. Provider-side queries cannot pause for
     * client approval, so [requiresApproval] rules them out.
     */
    fun resolve(nativeSupported: Boolean, externalConfigured: Boolean, requiresApproval: Boolean = true): SearchMode {
        val native = nativeSupported && !requiresApproval
        if (this == DISABLED) return DISABLED
        if (this == NATIVE || (this == AUTO && native)) {
            require(native) { "Native search requires a supported model and permission to search without per-query approval." }
            return NATIVE
        }
        require(externalConfigured) { "No authorized external search provider configured." }
        return EXTERNAL
    }
}

/**
 * Native branch for API-key Responses profiles. The host verifies model support and
 * authorizes the endpoint. Exclude the external search capability from this binding.
 */
fun ProviderProfile.responsesSearchModel(
    apiKey: String,
    search: ResponsesWebSearch,
    reasoningEffort: String? = null,
): ModelBinding {
    require(kind == ProviderKind.OPENAI_RESPONSES && !usesTokens && useTools)
    return ModelBinding { tools, instructions, approver ->
        val backend = createBackend(apiKey, tools, approver, instructions = instructions) as OpenAiResponsesBackend
        backend.withWebSearch(search, reasoningEffort)
    }
}
