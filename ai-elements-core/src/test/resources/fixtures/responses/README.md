# Responses recordings

- [Pydantic AI SDK cassette](https://github.com/pydantic/pydantic-ai/blob/main/tests/models/cassettes/test_openai_responses/test_openai_responses_model_web_search_tool_stream.yaml) supplied the first request's five web-search events in web-search.sse and its final usage.
- [Vercel AI SDK recording](https://github.com/vercel/ai/blob/main/packages/openai/src/responses/__fixtures__/openai-web-search-tool.1.chunks.txt) supplied the output deltas up to the first real URL annotation in citation.sse, with its original offsets and final usage.

The files keep Responses SSE framing. Unrelated events, obfuscation padding, encrypted reasoning, request details and completed-response fields other than usage were omitted. Never store request headers in fixtures.
