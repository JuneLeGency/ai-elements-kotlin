# Web search

Optional Android module for API 26+. Add `io.github.junelegency.harness:harness-web-search` with the 0.6.0 BOM. The app needs INTERNET for an external service. The library depends on harness-core and works without a UI, WebView or scheduler.

Pass a `BraveSearchProvider(key)`, `TavilySearchProvider(key)` or your own `WebSearchProvider` to `WebSearch`. Supply a real approver to the backend. For direct use, call `provider.search(SearchRequest(query))`. Only the tool enforces approvals and a per-collection call limit. See the [guide](../../docs/guides/harness.md#web-search).

## Provider selection

| Implementation | Protocol | Live test variable |
|---|---|---|
| DuckDuckGoInstantAnswerProvider | [Instant Answers, community reference v1](https://apis.io/apis/duckduckgo/duckduckgo-instant-answers-api/) | None |
| WikipediaSearchProvider | [MediaWiki REST v1](https://www.mediawiki.org/wiki/API:REST_API/Reference#Search_pages) | None |
| SearchApiProvider | [SearchApi.io v1 organic web links](https://www.searchapi.io/docs/duckduckgo-api) | `SEARCHAPI_API_KEY` or `SEARCHAPI_KEY` |
| SearXNGSearchProvider | [SearXNG 2026.12.12](https://docs.searxng.org/dev/search_api.html) | `SEARXNG_URL` (HTTPS root with JSON enabled) |
| FirecrawlSearchProvider | [Firecrawl v2](https://docs.firecrawl.dev/api-reference/endpoint/search) | `FIRECRAWL_API_KEY` |
| KeenableSearchProvider | [Keenable v1](https://docs.keenable.ai/api-reference/search) | `KEENABLE_API_KEY` or explicit public constructor |
| ExaSearchProvider | [Exa Search 2.0.0](https://exa.ai/docs/reference/search) | `EXA_API_KEY` |
| YouSearchProvider | [You.com Search v1](https://you.com/docs/api-reference/search/v1-search) | `YOU_API_KEY` or `YDC_API_KEY` |

DuckDuckGo Instant Answers serves topics and definitions. To request ranked DuckDuckGo web results choose SearchApi.io or an instance of SearXNG that supports the duckduckgo engine. Only send queries to an instance you trust. It can forward queries to upstream services. Never embed credentials or tokens in the instance address.

## Verification

Run `./gradlew :harness:harness-web-search:testDebugUnitTest`. The Tavily fixture contains a shortened hit from [Pydantic AI's recorded response](https://github.com/pydantic/pydantic-ai/blob/main/tests/cassettes/test_tavily/test_basic_search.yaml). The Brave fixture uses the [LLM Context v1 standard response example](https://api-dashboard.search.brave.com/documentation/services/llm-context). For opt-in billable live checks set `LIVE_WEB_SEARCH=1` and the corresponding `BRAVE_SEARCH_API_KEY` (also accepts `BRAVE_API_KEY` as a fallback) or `TAVILY_API_KEY` in the test environment. Run the test task with `--rerun --no-build-cache` to ensure the requests actually run. Keep credentials out of Gradle arguments.

The DuckDuckGo and Wikipedia fixtures were captured from their public JSON endpoints with the query Kotlin and trimmed to the fields used in tests. SearchApi.io and You.com samples come from their respective API documentation. The SearXNG fixture was recorded from the official container (digest `sha256:2c7656ab9a5f6d50783c9345174d126c070de859ac784045b603b90db7effcd0`) using its Flask test client with an offline result, following [the upstream webapp test](https://github.com/searxng/searxng/blob/master/tests/unit/test_webapp.py). The live fixtures retain a shortened GitHub hit and the unavailable DuckDuckGo engine report from separate searches in the same container. Exa uses a synthetic response matching the published schema. Live tests run independently of the fixtures. To run only a named service, use `--tests '*SearchProvidersTest.liveDuckDuckGo'` or the corresponding method name.

The Firecrawl and Keenable fixtures contain selected fields of one live result each, with shortened snippets and URL query strings removed. For public Keenable search use `KeenableSearchProvider()`. Invalid keys do not trigger a public retry.

[Hosted search](../../docs/guides/harness.md#hosted-search) is optional. The Responses integration has an opt-in billable check in `ai-elements-core`. Set `LIVE_RESPONSES_SEARCH=1` and `OPENAI_API_KEY` in the environment and select `--tests '*ResponsesSearchTest.liveHostedSearch'`. The model chooses whether to call search. Normal builds use recorded SDK events.
