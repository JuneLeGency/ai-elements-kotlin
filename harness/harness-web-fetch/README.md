# Web fetch

Use `io.github.junelegency.harness:harness-web-fetch` with the 0.6.0 BOM (Android API 26+). Supply a set of exact, trusted HTTPS hosts to `WebFetch`. Pass the capability to `AgentHarness` or call `fetch(url)` directly. The host declares INTERNET and owns the approval UI. Direct calls enforce the same host, timeout and size checks but leave approval and request budgets to the caller.

The default reader accepts HTTP 200 text and static HTML up to 1 MiB after decompression. It uses jsoup without browser state or JavaScript. Redirects, nonstandard ports and user information in URLs are rejected. A host grant covers all paths and queries on that host. Use only hosts whose content and domain control you trust. Explicit approval is enabled by default. The returned page is untrusted input to the model.

Model tool `web_fetch(url)` follows [Pydantic AI WebFetch](https://pydantic.dev/docs/ai/capabilities/web-fetch/). Per collection the tool allows three reads by default. Titles and URLs use existing source events. A custom `WebFetchProvider` must honor cancellation and read only the approved URL.

The test fixture is a shortened HTML response captured from [the published guide](https://junelegency.github.io/ai-elements-kotlin/guides/personal-agent/). Run `LIVE_WEB_FETCH=1 ./gradlew :harness:harness-web-fetch:testDebugUnitTest --rerun --no-build-cache` to also read the published guide.
