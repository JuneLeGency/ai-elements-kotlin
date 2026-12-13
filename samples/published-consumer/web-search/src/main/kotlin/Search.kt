package dev.ai.elements.samples.websearch

import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.core.provider.openai.ResponsesWebSearch
import dev.ai.elements.harness.search.responsesSearchModel
import dev.ai.elements.harness.search.SearchMode
import dev.ai.elements.harness.search.FirecrawlSearchProvider
import dev.ai.elements.harness.search.KeenableSearchProvider
import dev.ai.elements.harness.AgentHarness
import dev.ai.elements.harness.withTextOutputLimit
import dev.ai.elements.harness.ModelBinding
import dev.ai.elements.harness.search.BraveSearchProvider
import dev.ai.elements.harness.search.DuckDuckGoInstantAnswerProvider
import dev.ai.elements.harness.search.ExaSearchProvider
import dev.ai.elements.harness.search.SearchApiProvider
import dev.ai.elements.harness.search.SearXNGSearchProvider
import dev.ai.elements.harness.search.WikipediaSearchProvider
import dev.ai.elements.harness.search.YouSearchProvider
import dev.ai.elements.harness.search.SearchRequest
import dev.ai.elements.harness.search.TavilySearchProvider
import dev.ai.elements.harness.search.WebSearch
import dev.ai.elements.harness.search.WebSearchProvider

fun research(model: ModelBinding, provider: WebSearchProvider) =
    AgentHarness(model, capabilities = { listOf(WebSearch(provider).withTextOutputLimit(12_000)) })

suspend fun lookup(query: String, key: String, brave: Boolean) =
    (if (brave) BraveSearchProvider(key) else TavilySearchProvider(key)).search(SearchRequest(query))

fun references(): List<WebSearchProvider> = listOf(DuckDuckGoInstantAnswerProvider(), WikipediaSearchProvider("zh"))

fun engines(exa: String, you: String, searchApi: String, instance: String): List<WebSearchProvider> = listOf(
    ExaSearchProvider(exa), YouSearchProvider(you), SearchApiProvider(searchApi, "duckduckgo"),
    SearXNGSearchProvider(instance, listOf("duckduckgo")),
)

fun native(profile: ProviderProfile, key: String): AgentHarness {
    val model = profile.responsesSearchModel(key, ResponsesWebSearch(maxUses = 2, allowedDomains = setOf("kotlinlang.org")))
    return AgentHarness(model)
}

fun path(supported: Boolean) = SearchMode.AUTO.resolve(supported, externalConfigured = true, requiresApproval = false)

fun additional(firecrawlKey: String, keenableKey: String) =
    listOf(FirecrawlSearchProvider(firecrawlKey), KeenableSearchProvider(keenableKey), KeenableSearchProvider())
