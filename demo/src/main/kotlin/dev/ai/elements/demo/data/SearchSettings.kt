package dev.ai.elements.demo.data

import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.core.config.SecretStore
import dev.ai.elements.harness.search.FirecrawlSearchProvider
import dev.ai.elements.harness.search.KeenableSearchProvider
import dev.ai.elements.harness.search.SearchMode
import dev.ai.elements.harness.search.BochaSearchProvider
import dev.ai.elements.harness.search.BraveSearchProvider
import dev.ai.elements.harness.search.DuckDuckGoInstantAnswerProvider
import dev.ai.elements.harness.search.ExaSearchProvider
import dev.ai.elements.harness.search.SearchApiProvider
import dev.ai.elements.harness.search.SearchItem
import dev.ai.elements.harness.search.SearXNGSearchProvider
import dev.ai.elements.harness.search.WikipediaSearchProvider
import dev.ai.elements.harness.search.YouSearchProvider
import dev.ai.elements.harness.search.TavilySearchProvider
import dev.ai.elements.harness.search.WebSearch
import dev.ai.elements.harness.withTextOutputLimit
import dev.ai.elements.harness.search.WebSearchProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

@Serializable
enum class SearchService(val label: String, val needsKey: Boolean = true) {
    SAMPLE("AI Elements · Offline", false),
    DUCKDUCKGO("DuckDuckGo · Instant Answers", false),
    WIKIPEDIA("Wikipedia", false),
    SEARCH_API("SearchApi.io"),
    BRAVE("Brave · LLM Context"),
    TAVILY("Tavily"),
    EXA("Exa"),
    YOU("You.com"),
    FIRECRAWL("Firecrawl"),
    KEENABLE("Keenable"),
    KEENABLE_PUBLIC("Keenable · Public", false),
    SEARXNG("SearXNG", false),
    BOCHA("博查 · Bocha"),
}

internal val searchEngines = mapOf(
    "duckduckgo" to "DuckDuckGo", "google" to "Google", "bing" to "Bing", "baidu" to "百度",
    "sogou" to "搜狗", "yahoo" to "Yahoo", "yandex" to "Yandex", "naver" to "Naver",
)

/** Only opaque key references are serialized. Replacing a key never mutates the previous credential. */
@Serializable
data class SearchSettings(
    val service: SearchService = SearchService.SAMPLE,
    val enabled: Boolean = false,
    val tasks: Boolean = false,
    val confirm: Boolean = true,
    val keyIds: Map<String, String> = emptyMap(),
    val revision: String = "",
    val maxUses: Int = 3,
    val maxResults: Int = 5,
    val engine: String = "duckduckgo",
    val wikiLanguage: String = "en",
    val searxUrl: String = "",
    val searxEngines: String = "",
    val mode: SearchMode = SearchMode.EXTERNAL,
) {
    val label: String get() = when (mode) {
        SearchMode.NATIVE -> "OpenAI · Responses"
        SearchMode.AUTO -> "Auto · OpenAI / $externalLabel"
        else -> externalLabel
    }

    private val externalLabel: String get() = when (service) {
        SearchService.SEARCH_API -> "${searchEngines[engine]} · ${service.label}"
        SearchService.WIKIPEDIA -> "${service.label} · $wikiLanguage"
        SearchService.SEARXNG -> "${service.label} · $searxUrl"
        else -> service.label
    }

    val configured: Boolean get() = if (mode == SearchMode.NATIVE) !confirm else externalConfigured
    val externalConfigured: Boolean get() = when (service) {
        SearchService.SEARXNG -> runCatching { searx() }.isSuccess
        else -> !service.needsKey || service.name in keyIds
    }
    val taskGrant: String? get() = revision.takeIf { enabled && tasks && configured && it.isNotEmpty() }

    fun route(profile: ProviderProfile, koog: Boolean): SearchMode {
        if (!enabled || !profile.useTools || profile.kind.serverSideAgent) return SearchMode.DISABLED
        return mode.resolve(profile.supportsNativeSearch(koog), externalConfigured, confirm)
    }

    /** Pin AUTO to the route chosen when a task was assigned, including the selected runtime. */
    fun assignedGrant(profile: ProviderProfile, koog: Boolean): String? {
        val grant = taskGrant ?: return null
        if (mode == SearchMode.EXTERNAL) return grant // keep existing task keys readable
        val path = runCatching { route(profile, koog) }.getOrNull() ?: return "$grant:unavailable"
        return "$grant:${path.name}"
    }

    private fun searx() = SearXNGSearchProvider(
        searxUrl, searxEngines.split(',').map(String::trim).filter(String::isNotEmpty),
    )

    fun provider(key: String): WebSearchProvider = when (service) {
        SearchService.BOCHA -> BochaSearchProvider(key)
        SearchService.BRAVE -> BraveSearchProvider(key)
        SearchService.TAVILY -> TavilySearchProvider(key)
        SearchService.DUCKDUCKGO -> DuckDuckGoInstantAnswerProvider()
        SearchService.WIKIPEDIA -> WikipediaSearchProvider(wikiLanguage)
        SearchService.SEARCH_API -> SearchApiProvider(key, engine)
        SearchService.SEARXNG -> searx()
        SearchService.EXA -> ExaSearchProvider(key)
        SearchService.FIRECRAWL -> FirecrawlSearchProvider(key)
        SearchService.KEENABLE -> KeenableSearchProvider(key)
        SearchService.KEENABLE_PUBLIC -> KeenableSearchProvider()
        SearchService.YOU -> YouSearchProvider(key)
        SearchService.SAMPLE -> WebSearchProvider { request ->
            val docs = "https://junelegency.github.io/ai-elements-kotlin/guides"
            listOf(
                SearchItem("Agent Harness", "$docs/harness/", "Combine a model and capabilities in an Android app. 应用内智能体。"),
                SearchItem("Personal Agent", "$docs/personal-agent/", "Delegate background tasks and follow up. 后台任务与个人助理。"),
            ).map { it.withMetadata(providerId = "offline") }.filter { "${it.title} ${it.snippet}".contains(request.query, ignoreCase = true) }.take(request.maxResults)
        }
    }

    fun capability(secrets: SecretStore, current: () -> SearchSettings) = WebSearch(
        maxUses = maxUses,
        maxResults = maxResults,
        source = externalLabel,
        requiresApproval = confirm,
        provider = WebSearchProvider { request ->
            val key = if (service.needsKey) withContext(Dispatchers.IO) {
                secrets.get("search:${keyIds.getValue(service.name)}")
            } else ""
            // Recheck after any approval wait and key read. Never fall through to another service.
            check(enabled && current() == this && (!service.needsKey || key.isNotBlank()))
            provider(key).search(request)
        },
    ).withTextOutputLimit(12_000)
}

// Deliberate allow-list. An arbitrary Responses-compatible gateway makes no promise about hosted tools.
internal fun ProviderProfile.supportsNativeSearch(koog: Boolean): Boolean =
    !koog && useTools && kind == ProviderKind.OPENAI_RESPONSES && oauth == null &&
        baseUrl.trimEnd('/') == "https://api.openai.com/v1" &&
        model in setOf("gpt-5.2", "gpt-5.2-2025-12-11", "gpt-5.4", "gpt-5.4-2026-03-05")
