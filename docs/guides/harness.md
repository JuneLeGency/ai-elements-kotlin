# In-app agent

`AgentHarness` runs the agent loop in your Android app. A `ModelBinding` connects it to a model, and each `Capability` contributes tools, guidance or context. The result is a `ChatBackend` that works with the same `ChatController` and Compose elements as a server-backed chat. The model can run on another machine.

## User profile { #user-profile }

Version **0.7.0** adds `UserProfile` and `AgentHarness.backendWithUserProfile` in `harness-core`. Import them from `dev.ai.elements.harness`. A classic host needs no Compose, task runtime or memory module. Pass only the confirmed subset for this destination. The optional assistant identity, tools, approvals and budgets remain independent.

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:user-profile"
```

In the Demo, select a direct model and open **Settings → In-app agent → User profile**. Enter a preferred name or reply language (80 characters each), habits or long-term preferences (512 each). Use one line per field. Saving with no boxes checked keeps that field local. Choose regular chat and new assistant tasks separately. Each saved item shows its source and last update.

- Changes invalidate the affected audience’s earlier grant. A task keeps an opaque reference. If its grant is lost, submit a new task. Existing tasks without a grant never inherit a profile. Editing chat-only fields leaves the task grant intact.
- The Demo separates connections, endpoints, models and credential generations. It omits profile data from automatic routing prompts, child and role agents, schedules, remote agents, OAuth, Koog and routes with a fallback. A separately authorized assistant task can still receive its own subset.
- Uncheck a destination to revoke it. Empty a field to delete it. Erasing all profiles also removes data left under old connections. This only controls future use. Recipients may repeat information in messages, tool arguments and history. Protect these independently. The Demo uses app-private local preferences without additional encryption. Do not store secrets.
- Check the original revision on each call. Revocation stops the guarded loop. Protect side effects in the host transaction, and authorize every destination of a custom model binding. The root profile is never automatically added to a local child’s instructions.

## Assistant identity { #assistant-identity }

In the 0.6.1 Demo, select a direct model and open **Settings → In-app agent → Assistant identity**. Create a profile with a name and optional role, personality, communication style, values and response boundaries. The name is limited to 80 characters and the other fields to 4,096 characters combined. Keep secrets and private notes out of this text.

1. Save v1, select **Chat and foreground routing**, then choose **Apply**. Start a fresh chat. Apply the same profile separately to **New assistant tasks** and assign a task.
2. Edit and save v2. Only the recipients you explicitly update get v2. Select a second model and apply the same profile there to reuse it. Notes, tools, budgets and approvals stay with their own configuration. You can start editing from an older version and save a new revision.
3. Open run history to verify the assigned name and version. Queued work, follow-ups and restarts keep that version. Unlinking a role revokes all its historical pins. Deleting a profile removes its revisions and assignments. Tasks that depend on a revoked revision cannot continue. Existing messages and requests already sent remain unaffected.

Chat, assistant tasks, local children and automatically dispatched task roles have separate selections. A new connection, endpoint, primary model or credential generation requires a fresh selection. An approved backup model on that connection may receive the same instructions. Offline and remote profiles can manage the local catalog without applying it. Scheduled work does not inherit a chat identity.

The library requires only `harness-core`. Your host owns storage, selection and revision pinning. Pass an immutable `AgentIdentity` to `backendWithIdentity` for the root run. Apply `withIdentity` separately to a local child. The rendered instructions omit the local profile ID and revision number.

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:assistant-identity"
```

Identity text is guidance supplied by a trusted host. Different models can express it differently. Enforce tool permissions and sensitive actions through the execution policy and approver. Keep user preferences, revocable memory and untrusted retrieved text outside this guidance.

## Role instructions and memory { #role-and-memory }

A direct model profile has a **System prompt**. Give a local sub-agent its own **Instructions** in the Demo agent editor. For example, set the profile to give short answers and ask an editor sub-agent to preserve proper names. Only the editor receives the latter instruction. An external agent controls its own prompts. The `Persona` Compose component displays voice activity.

The optional `harness-memory` artifact supports `MEMORY.md`, topic files and search. Supply trusted role instructions separately from retrieved notes. Use a stable account ID and private directory per owner in production.

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:role-and-memory"
```

`LayeredMemory` reads bounded main-notebook excerpts from user, project, conversation and task scopes. Its tools access the most specific notebook. In 0.6.1, `write_memory` and `delete_memory` request approval. Read and search operations stay available without a mutation prompt. Use a real approver. Direct tool execution and an always-approve host bypass interactive confirmation.

## Memory center { #memory-center }

In the 0.6.1 Demo, select a local agent profile and open **Settings → In-app agent → Memory center**. Verify the target at the top. Search by title or text, create, edit or delete a note. `MEMORY.md` is the main note. Use an English letter or digit first, followed by letters, digits, dots, hyphens or underscores. The 80-character limit includes the automatic `.md` suffix. Notes above 65,536 characters have a read-only partial preview.

- **Ownership.** Classic chat isolates notes by profile ID, protocol, endpoint, model, authentication method and credential generation. Changing the display name or system prompt keeps the same notebook. Replacing a key, signing out or removing the profile changes ownership. Previous files stay local without automatic reassignment. The Demo cannot infer a human identity from an API key. Production hosts should provide stable account IDs.
- **Access.** The global and profile switches both apply. Pausing access still allows local management. Tool-enabled direct chats can send the main note and topic names. Classic chat with a configured backup route skips automatic notebook injection. Children, schedules and remote agents do not automatically inherit parent notes. Deletion cannot recall previous requests or erase past messages.
- **New tasks.** By default each task uses its own notebook. A separate grant lets newly assigned local assistant tasks without a backup route read the current main excerpt. Other topics are excluded. Task tools write only to that task. Revoking a grant prevents further use by bound tasks. Turning it back on cannot revive an earlier grant.
- **Upgrade.** Select **Old notes**, review an individual shared classic-chat note and its destination, then choose **Copy to this model**. Originals stay in place. Choose another name on conflict. Old tasks receive no new grants. This importer excludes legacy task notebooks. Existing task history remains available.

Use `harness-memory` alone. Choose the directory and account in your host and recheck the owner after confirmation.

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:reviewed-memory"
```

`FileMemoryStore.scoped` uses the same paths as `LayeredMemory.files`. A copy requires an untruncated preview matching the source version and content. The destination is created only if absent. On conflict reload and review. Keep notebook storage outside the model workspace. Standalone assistant identity and cross-device synchronization are separate work.

### Memory review suggestions { #memory-review }

In 0.7.0, `MemoryReview` and `FileMemoryLedgerStore.scoped` queue proposed `ADD`, `UPDATE`, and `REMOVE` changes with traceable `MemorySource` provenance (conversation, turn, optional task/run, excerpt, timestamp) without modifying the notebook. Each candidate requires an explicit `confirm` or `reject` call bound to the reviewed ledger revision and a live authorization check.

- **No silent resurrection.** Rejected candidates, `REMOVE` confirmations, and manual deletions record only SHA-256 `(file, normalized text)` fingerprints in the ledger. Deleted plaintext is never retained, and future scans suppress matching suggestions.
- **Duplicates, conflicts, and expiry.** Exact normalized duplicates, conflicting pending updates, stale `baseVersion` values, and expired candidates are rejected before mutating the notebook.
- **Completed-turn scanning.** `MemoryReview.scan` filters to the exact `HistoryScope`, skips streaming, preliminary, and approval-pending turns, and commits processed turn keys atomically with queued candidates so a restart does not re-bill an extractor.
- **Budgeted extraction.** `MemoryConsolidator` runs with zero tools, checks `canAfford` before claiming, commits `MemoryReview.claimTurn` **before** invoking the model (so crashes or unknown outcomes never double-bill), verifies every cited `excerpt` appears verbatim in the turn, snapshots `baseVersion`, and sets `expiresAt`. Pair it with `FileTaskSpend.singleRequest`, `canAfford`, and `isLimit` to share the host's account USD ceiling without coupling `harness-memory` to `harness-runtime`.
- **Demo.** Open **Memory center → Suggestions** to inspect each candidate's source, current text, and proposed change, confirm or reject individually, and view recent decisions. When spend limits are configured for the active connection, **Extract from this chat** runs a budgeted consolidation pass against completed turns owned by that connection. Deleting a note records its lines as forgotten; clearing a task deletes its scoped review ledger.

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:memory-review"
```

## Start with one conversation

Install the [in-app sample](https://github.com/JuneLeGency/ai-elements-kotlin/tree/main/samples/in-app-agent) with `./gradlew :samples:in-app-agent:installDebug`. Its emulator configuration expects Ollama on the development machine at port 11434 with `qwen3:4b` available. On a physical device, use a model endpoint reachable from that device. For a key-free, server-free exercise, try the [offline personal agent](personal-agent.md#try-the-offline-sample).

For this example, add `ai-elements-ui`, `harness-core`, `harness-filesystem` and `harness-planning` using the [installation guide](../getting-started/installation.md). The ViewModel owns the controller. Try asking the model to plan a small change and list the workspace files before writing.

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:minimal-in-app-agent"
```

For independent assignments, add [the task runtime](personal-agent.md). A chat-only app can start with the controller above.

## Capabilities

| Capability | Artifact | Tools |
|---|---|---|
| `FileSystem` | `harness-filesystem` | `read_file`, `write_file`, `edit_file`, `list_directory`, `search_files`, `find_files`, `create_directory`, `file_info` |
| `Shell` + `AlpineSandbox` | `harness-shell`, `harness-sandbox-proot` | `run_command`, `start_command`, `check_command`, `stop_command` |
| `Memory` | `harness-memory` | `write_memory`, `read_memory`, `delete_memory`, `search_memory` |
| `Planning` | `harness-planning` | `write_plan`, `read_plan`, `add_task`, `update_task_status(es)`, `remove_task` |
| `WebFetch` | `harness-web-fetch` | `web_fetch` |
| `KnowledgeSearch` | `harness-knowledge` | `search_knowledge` |
| `WebSearch` | `harness-web-search` | `web_search` |
| `WebBrowser` | `harness-browser` | `navigate`, `snapshot`, `click`, `type_text`, `get_text`, `screenshot`, … |
| `DeviceTools` | `harness-device` | device info, clipboard, calendar, contacts, location, alarms, notifications |
| `Speech` | `harness-speech` | `speak`, `stop_speaking` |
| `Scheduler` | `harness-scheduler` | `schedule_task`, `list_scheduled_tasks`, `cancel_scheduled_task` |
| `Skills` | `ai-elements-core` | `load_capability` |
| `AskUser` | `ai-elements-core` | `ask_user_question` |
| `McpToolset` | `ai-elements-core` | the tools of the user's MCP servers |

To add one business operation, implement `AgentTool` and expose it through `StaticCapability`. Set `requiresApproval` for operations that change user data. Implement `Capability` directly when the agent needs per-turn context. The built-in tools follow [Pydantic AI Harness](https://github.com/pydantic/pydantic-ai-harness) conventions.

This larger example also uses the optional sandbox, shell, memory, skills and MCP integration. Supply the Android context, provider key, `McpServerStore` and ViewModel. For a plan that spans multiple turns, retain the same `Planning` instance per conversation or inject a persistent `PlanStore`. The capability factory is called for each turn.

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:in-app-agent"
```

## Text output limits

Use `withTextOutputLimit(maxChars)` from `harness-core` for plain-text capabilities. It keeps the beginning and end, marks omissions and counts UTF-16 units without splitting surrogate pairs. Approvals, progress, attachments and sources pass through. Avoid this wrapper for lossless JSON or executable content. The Demo caps external search output at 12,000 units.

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:limit-tool-text"
```

## Model routing and fallback { #model-routing }

In 0.6.1, import `ModelCandidate` and `ModelRouter` from `dev.ai.elements.harness`. The host chooses the candidate names and confirms their capabilities. The list replaces the profile's default model selection. The endpoint, provider protocol, credentials, instructions and client tools stay fixed. Use this only with a service whose routing and billing rules you trust.

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:model-router"
```

The router checks the supplied tools and image inputs before reading credentials. It selects the first compatible candidate and fails before dispatch when none qualify. The example excludes the second model for image requests. Supply `toolSearch` to `route.model` and register the same `ToolSearch` capability when using discovery. Direct OpenAI Chat Completions, OpenAI Responses, Anthropic Messages, Gemini and Ollama clients are supported.

| Situation | Behavior |
|---|---|
| No `fallbackOn` | A single eligible model runs. |
| The first request is rejected with a listed 429 or 503 | Try at most one other eligible model, only if the service guarantees rejection before processing. |
| A positive, dated or unknown `Retry-After` | Stop and respect the wait. No automatic sleep or resend. |
| Authorization fails, the call times out, a connection breaks, or a response has started | Stop. Never switch models on uncertain delivery, tool errors, a refusal or an approval decision. |
| A model invokes tools | Keep subsequent requests on that model. Approvals and cumulative task limits still apply. |

Check the original grant and credential revision in `stillAuthorized`. This predicate runs on multiple threads, including at dispatch and after approval. `onAttempt` receives the candidate index, outcome and optional HTTP status only. A switch may change price. A configured gateway can still route upstream according to its own policy.

In **Settings → In-app agent → Backup model**, the Demo remembers one route. Enter a different model ID on the current service and confirm the provider's behavior. Access for new assistant and researcher tasks requires a separate checkbox. Existing tasks cannot gain new routes. Changing the saved route invalidates pinned assignments. Scheduled jobs, remote agents, sub-agents, OAuth, Koog, custom reasoning effort, native search and conversation recall keep their original paths.

## Search earlier turns { #conversation-search }

With 0.6.1, add `ConversationSearch` from `harness-core`. It follows the [Pydantic AI conversation search](https://pydantic.dev/docs/ai/harness/conversation-search/) tool name. The model supplies a keyword query. The host owns the account, conversation, optional task and authorization. Pass a real approver. The app may send the returned text to the current model.

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:conversation-search"
```

- Read completed `HistoryTurn` pairs from the original transcript in chronological order. Label each pair with its recorded `HistoryScope`. Filter at the source before returning data. The capability checks those labels again before ranking. Never relabel an old transcript with the current account. A null task selects the foreground chat only.
- Capture an opaque account and grant revision at assignment. Check it against current permissions in `grantIsCurrent`. When managing a profile through `ProviderStore`, compare `credentialRevision(id)` along with the profile, account and endpoint. Direct writes to `SecretStore` bypass that signal. The host remains responsible for access to regular model history.
- For tasks, pass `task.historyTurns(assignedAccount)` from `harness-runtime`. Only unambiguous completed replies after the recovery boundary qualify. Admit `ConversationSearch.TOOL_NAME` explicitly, wrap the capability in `selectedCapabilities`, and keep it out of replayable reads. See [the standalone example](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/samples/published-consumer/personal-agent/src/main/kotlin/Grants.kt).
- The tool accepts only `query` (up to 1,000 characters and 32 distinct terms). It ranks literal terms using BM25 with text-length normalization. It scans up to 1,000 recent eligible turns, 32,768 characters per message and two million characters total. Limited scans are marked. The default is five excerpts of up to 500 characters each. Only visible user and assistant text is eligible. Files, reasoning, tool input and output, metadata and other branches are excluded. A visible answer that quotes private information still contains it.
- The Demo has two independent switches in **Settings → In-app agent**, both off by default. Enable **Search this conversation** before an ordinary local chat, send `iris document 451` to the offline model, then send `search_conversation_history {"query":"iris"}` and approve the lookup. Only turns recorded under that grant qualify. **History search for new tasks** enables new assistant and researcher tasks to search only their own prior turns. Turning either switch off invalidates its old grants. Scheduled work and remote agents do not inherit access.

## Limit model history { #history-window }

In 0.6.1, use `HistoryWindow` and `withHistoryWindow` from `dev.ai.elements.harness` in `harness-core`. In the Demo, **Settings → In-app agent → Limit history sent to the model** is off by default. When enabled, local conversations and personal tasks aim for 25 messages and pin every turn containing a tool. Remote agent connections keep their original history.

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:history-window"
```

A turn groups consecutive user messages with all their replies. Reserve the first turn, current request, pending work and application pins, then fit the newest complete turns into the remaining space. With a five-message limit, three completed question-answer pairs and a new question, the model receives the first pair, the third pair and the new question. Only a shortened request gets an omission count in its instructions.

- `window.select(history)` previews the messages, `omittedMessages` and `exceedsLimit`. Set `preserveFirstTurn = false` to let an older initial turn expire. Protected turns may exceed the target. Set `failOnOverflow = true` to stop before the model request in that case.
- `HistoryWindow.tokens` uses a non-negative estimate supplied by the host for each message. Reserve space separately for instructions, tools, media overhead and the response. No additional model calls are made.
- Apply the window only to an in-app binding, after filtering the history for the current account and task. The full transcript, original sources and cumulative task budgets stay intact. Continuation receipts and empty histories pass through. A long single turn still needs tool output limits or other controls.

### Compact tool outputs and summarize omitted turns { #history-compaction }

In 0.7.0, `withHistoryCompaction` in `harness-core` pairs `HistoryWindow` with two optional, request-only steps without mutating stored messages, approvals, sources, or attachments:

- **`ToolOutputCompaction`.** Shortens older completed `ToolPart.output` strings beyond `maxHistoricalOutputChars` (preserving head, tail, and a visible marker) while keeping the newest `keepRecentOutputs` completed outputs plus pending, preliminary, and approval-waiting calls intact. This applies to backends that forward full `ToolPart` history (such as AI SDK and AG-UI); the built-in direct model clients send only text and images from earlier turns.
- **`summarizeHistoryWithModel`.** Summarizes plain text from omitted turns using a zero-tool `ModelBinding` (for example, `FileTaskSpend.singleRequest` with `isBudgetStop = FileTaskSpend::isLimit`). Strips tools, reasoning, attachments, and metadata, escapes angle brackets, caches by SHA-256 prefix key via `HistorySummaryCache` (`InMemoryHistorySummaryCache`), and attaches the result as an XML-escaped `DataPart.MODEL_CONTEXT` block. Failures, revocations, tool attempts, or budget stops fall back cleanly to the plain omission notice.

## On-demand tool discovery { #tool-search }

In 0.6.1, use the same `ToolSearch` instance from `harness-core` as a capability and as the model factory. This opts into the [local search_tools approach](https://pydantic.dev/docs/ai/capabilities/tool-search/) for OpenAI Chat Completions, OpenAI Responses, Anthropic Messages, Gemini or Ollama. Other backends and Koog retain their existing registration.

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:discover-tools"
```

The first request omits the selected schemas. `search_tools` accepts `queries`, an array of one to eight keywords or tool names of up to 128 characters each. It ranks exact names first, then whole-word matches in names and descriptions. Ties keep registration order. A miss is a normal result. Each search adds up to five matches by default. Subsequent requests include their definitions. Each new collection starts fresh.

Discovery limits schema size. Capability factories, instructions and context still run. It grants no permissions. For personal agents, admit `ToolSearch.TOOL_NAME` and the target names explicitly and pass both groups through `selectedCapabilities`. Discovery consumes a tool call. The original approvals and authorization checks run when a discovered tool executes.

## Stop repeated tool calls { #tool-loop-detection }

Available in 0.6.1. Import `dev.ai.elements.harness.withToolLoopDetection` from `harness-core`. Use this backend for an ordinary chat turn or return it from a task backend factory. The example stops when a selected call produces the same outcome three times, allowing changing results.

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:tool-loop-detection"
```

The three call checks follow [Pydantic AI Detect Loops](https://pydantic.dev/docs/ai/harness/detect-loops/). Defaults examine the last ten completed local calls, stopping on three identical results for the same call, three alternating A-B pairs or five calls with the same arguments, in that order. Disable a check with `null`. Exclude deliberate polling and tools whose identical responses can still signal progress.

Each collection keeps only digests, comparing JSON objects independently of key order and preserving array order. The check uses the approved arguments, final model-visible output or failure and model attachments. It ignores preliminary output, denials and provider-managed calls. Truncation can make distinct outputs look identical. The triggering call has already executed. Keep approval, pre-execution limits and idempotency checks. Calls already running in parallel cannot be recalled.

A stop throws `ToolLoopException` with a payload-free `pattern` after the final tool event. The task runtime records `TOOL_LIMIT` and releases capacity. Follow-ups and restarts begin a new window. Task-wide limits still apply. No new tool, protocol event or UI dependency is introduced.

## Web search

Available in 0.6.0. On API 26+ add `io.github.junelegency.harness:harness-web-search` and declare INTERNET for external calls. Choose a tool-capable model and pass `offlineSearch()`, `BraveSearchProvider(key)` (LLM Context access) or `TavilySearchProvider(key)` to the function below. The app manages search credentials separately from model credentials.

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:web-search"
```

| Use case | Kotlin provider | Configuration |
|---|---|---|
| Topics and definitions | `DuckDuckGoInstantAnswerProvider()` | No key. Instant answers can be empty and do not provide full web rankings. |
| Encyclopedia | `WikipediaSearchProvider("zh")` | No key. Choose one of seven editions in the Demo. |
| Specific web engine | `SearchApiProvider(key, "duckduckgo")` | SearchApi.io receives the query. All eight engines share the SearchApi.io credential and quota. |
| Self-hosted metasearch | `SearXNGSearchProvider(url, listOf("duckduckgo"))` | Use an HTTPS instance root with JSON enabled. Supply comma-separated engine names or leave blank for instance defaults. |
| Web and snippets | `BraveSearchProvider`, `TavilySearchProvider`, `ExaSearchProvider`, `YouSearchProvider`, `FirecrawlSearchProvider`, `KeenableSearchProvider` | Each service needs its own key. |

SearchApi.io supports `duckduckgo`, `google`, `bing`, `baidu`, `sogou`, `yahoo`, `yandex` and `naver`. The application chooses the engine. Set the per-run limit to 1 to conserve quota. Each connection test sends its own query. The result limit caps the items returned to the model. Billing depends on the provider.

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:search-engines"
```

Tools request approval by default. Pass a real approver to the backend. Each collection allows three attempts by default with up to five results per call. The service sees the query and the model receives snippets and links. Sources list retrieved candidates. Direct calls to `provider.search(SearchRequest(query))` leave approval and budgets to the caller.

In the Demo open **Settings → In-app agent → Web search**, enable the offline example and send `web_search {"query":"Agent"}` to the offline model. Allow new tasks and delegate the same request. In automatic routing mode the main conversation dispatches work. Assistant and researcher tasks pin the current grant. Scheduled runs, watches and remote agents do not inherit it. Submit a new task after changing search settings. Searches may incur charges, so keep them out of replayable `readOnlyTools`.

### Source dates and failures { #search-provenance }

Import `dev.ai.elements.harness.search.*`. This direct call assumes the app has checked consent and the query. Replace the example domain with the host's list. An empty list means success without hits. This example returns null on failure and lets cancellation propagate.

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:search-provenance"
```

- `SearchItem(title, url, snippet)` still works. Read `providerId`, `publishedAt`, `updatedAt` and `retrievedAt` separately. Custom adapters can call `withMetadata`. The built-in clients stamp retrieval once per response. A missing date stays null. A day or local time stays at its original precision. Neither an index date nor a crawl time establishes publication.
- Exa, Keenable, SearXNG and [Bocha](https://docs.bocha.cn/api-reference/web-search) can supply publication dates. [Tavily](https://docs.tavily.com/documentation/api-reference/endpoint/search) and [Brave](https://api-dashboard.search.brave.com/documentation/services/llm-context) can report a mixed publication or modification estimate in `estimatedAt`. Treat snippets and all supplier dates as untrusted.
- `Message.sourceDetails` and `AgentTask.reportSourceDetails()` preserve candidates alongside existing links. Import the former from `dev.ai.elements.core.model`, the latter from `dev.ai.elements.harness.runtime` only when using tasks. `cited` means a valid explicit citation annotation on the original answer. A plain answer without annotations may still use a source. Numeric markers alone are insufficient. The local metadata is excluded from AI SDK requests.
- `provider.capabilities` describes key requirements, the library limit (10) and support for mandatory domain filtering. Bocha and Tavily accept one inclusion or exclusion list of 1–100 DNS names, including subdomains. The host sets this before constructing `WebSearch`. The adapter sends the restriction upstream and checks returned hosts. Unsupported filters fail before transmission. Language, region, time range, safe search and depth have no shared request option yet. Do not silently substitute a provider for a hard requirement.
- Catch `SearchFailure` and branch on `kind`. `httpStatus` can be 200 for a business error. `retryAfter` is an optional [HTTP delay](https://www.rfc-editor.org/rfc/rfc9110.html#section-10.2.3). `retryable` is advisory and can be unknown. By default a failure stops the search. `observed` reports an opaque ID, provider, elapsed milliseconds, count, outcome and error category per call. It omits the query, credentials, bodies and billing estimates.
- In the Demo, choose **博查 · Bocha** and supply your own key. The [fixture](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/harness/harness-web-search/src/test/resources/bocha.json) is based on the documented response. A live test needs both `LIVE_WEB_SEARCH=1` and `BOCHA_API_KEY`. Run only the `SearchProvidersTest.liveBocha` test if you authorize that provider alone.

### Opt-in provider fallback { #search-fallback }

In development builds, create one route per run. Show both recipients before approval. A host can explicitly allow one alternative for the same query if the first provider rejects it with a rate limit (429), unavailability (503) or recognized quota rejection (402, Tavily 432/433). The host must independently confirm no charge. Do not infer this from the status code.

In the Demo, open **Settings → In-app agent → Web search**. Choose the external service mode and select a primary and an optional backup. Credentials are stored separately on the device. Each connection test targets only its named service. Native and automatic modes keep their existing behavior.

Only enable fallback after verifying that the primary does not bill HTTP 429 rejections. The Demo switches only on 429. One approval covers the two displayed recipients. Each service has the selected per-turn request limit. After key rotation confirm the pair again and separately enable new background tasks. The task ledger reserves one logical search at the configured tool rate. Use the higher of the two per-call prices and reconcile actual charges separately.

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:search-fallback"
```

- Bind both endpoint and credential revisions in `stillAuthorized`. Use a thread-safe `reserve` for each provider. `maxUses` counts tool calls and `maxRequests` limits provider attempts, including rejections. A denied reservation consumes a slot. Keep a separate durable ledger for cross-run spending.
- Apply domain restrictions to the whole route. Both adapters must support them. Use `observed` on each adapter to see which one ran. The returned source carries the actual provider.
- Timeouts, uncertain costs, missing permissions, empty results and malformed bodies stop the search. Each adapter observes its own valid Retry-After within the route. A local cooldown cannot trigger another switch.

## Hosted search

The Web search switch enables three routing options. Existing configurations retain their selected service. Firecrawl uses web search only. Public and keyed Keenable are separate choices.

| Choice | Behavior |
|---|---|
| Off | Offers no search tool. |
| Selected service | Uses only the selected provider. Supports approval and a result limit. |
| Model only | The model chooses the query. Disable per-query approval explicitly. Unsupported configurations fail before dispatch. |
| Automatic | Chooses native search only on supported models without individual approval. Otherwise selects the configured external service before dispatch. |

The Demo enables hosted search only for tool-enabled GPT-5.2 and GPT-5.4 Responses profiles and selected snapshots on the official OpenAI API-key endpoint. Subscriptions, compatible gateways and Koog do not implicitly opt in. Remote agents own their tools. The connection test checks only the external provider. Model and search accounts may incur separate charges.

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:hosted-search"
```

Verify model support and consent in the host. With domain restrictions or `externalWebAccess = false`, allow only implementations that enforce the same restrictions. The external result limit does not apply to hosted search. The call cap spans local-tool continuations. Network failure, rejection or truncation never triggers a switch. For independent tasks call `reserveProviderToolCalls("web_search", it)` in the `reserve` callback of `ResponsesWebSearch`. Call `settleProviderToolCalls("web_search", it)` in `settle`. Recheck the original grant in `stillAuthorized`. Checkpoint each request before dispatch and return unused capacity on confirmed completion. An uncertain response retains the reservation. Read UTF-16 citation offsets from `Message.citationSpans`.

## Research tools

Starting in 0.6.0, use `harness-web-fetch` or `harness-knowledge` independently. Both are published under `io.github.junelegency.harness` for API 26+. This combined example also uses `harness-web-search`. Supply only documents the current user can access and pass a real approver to the backend.

- `WebFetch` reads explicit HTTPS hosts. Its default reader runs no scripts, sends no browser cookies and follows no redirects. Approval is requested for each read. Declare INTERNET. Downloads are limited to 1 MiB and the default excerpt to 6000 characters. A trusted host covers all its paths and query parameters. Do not populate the list from model output.
- `LocalKnowledge` ranks paragraphs by terms and full phrase, returning one passage per matching document. Apps can inject their own `KnowledgeProvider`. Local lookup needs no network. The model receives matched excerpts. Documents without public URLs contribute no link.
- In the Demo use **Settings → In-app agent → Reading and knowledge**. With the offline model try `search_knowledge {"query":"TaskRuntime"}` or approve `web_fetch {"url":"https://junelegency.github.io/ai-elements-kotlin/guides/personal-agent/"}`. Background use needs a separate grant. Changing settings cannot give an existing assignment more access.

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:research-tools"
```

### Embeddings, vector retrieval, and reranking { #retrieval }

Stage F extracts shared capability-provider HTTP, endpoint validation, credential formatting, `Retry-After` parsing, and payload-free error classification into `harness-core` (`ProviderErrorKind`, `ProviderCallFailure` with API 24-safe `retryAfterMs`, `ProviderEndpoint`, and `ProviderHttp`). Existing `harness-web-search` and `harness-web-fetch` contracts remain unchanged for compatibility, and new optional providers build on these helpers.

`harness-knowledge` builds on `ProviderEndpoint` and `ProviderHttp` without adding dependencies, a vector database, or an `INTERNET` permission in the library manifest:

- `EmbeddingProvider` and `OpenAiEmbeddings` call any OpenAI-compatible `/embeddings` endpoint (OpenAI, Ollama `/v1`, vLLM, LiteLLM). Remote endpoints must use HTTPS; only loopback addresses may opt into `allowInsecureLocalhost = true`. Responses are sorted by `index`, checked for finite uniform dimensions, capped at `maxResponseBytes` (4 MiB by default), and stripped of raw server bodies on failure. Hosts making remote requests declare `INTERNET` in their own manifest.
- `VectorKnowledge` ranks an immutable, scope-bound document list with exact pure-Kotlin cosine similarity. Supply `precomputed` vectors persisted by your host, or let it lazily embed once under a mutex on the first query. Use a separate instance per access scope.
- In development builds, `withLocalFallback(stillAuthorized, allowLocal)` can switch that same snapshot to local lexical search for the wrapper lifetime. Only matching provider rejections (402 quota, 429 rate limit or 503 upstream) with a provider ID are eligible. Verify the provider, charges and permission in the host callback. Earlier indexing requests may have incurred costs. External reranking and model delivery require separate authorization.
- `KnowledgeProvider.withRerank` pulls a bounded pool of authorized candidates (`min(limit * candidateMultiplier, 20)`), calls a `RerankProvider`, deduplicates, and drops any item not in the original authorized pool so a reranker cannot inject foreign or fabricated passages.
- `HttpReranker` calls any standard `/rerank` endpoint (Cohere v1/v2, Jina, vLLM, LiteLLM, SiliconFlow, Qwen3-Reranker) with HTTPS enforcement (loopback HTTP opt-in only), rejecting out-of-range indices, duplicate indices, and non-finite scores while stripping server error bodies.

### Speech-to-text and text-to-speech providers { #speech-providers }

`ProviderHttp` in `harness-core` adds `postBytes` (bounded raw binary responses via `ProviderBinaryResponse`) and `postMultipart` (bounded JSON object responses for multipart uploads) reusing the same HTTPS, no-redirect, no-retry, cancellation, and error-sanitization rules.

`harness-speech` builds on those primitives without adding dependencies or an `INTERNET` permission in the library manifest (hosts making remote requests declare `INTERNET` themselves):

- `SpeechToTextProvider` and `OpenAiTranscription` call any OpenAI-compatible `/audio/transcriptions` endpoint (OpenAI Whisper / `gpt-4o-transcribe`, Groq, LiteLLM, vLLM). Validates audio byte limits (25 MiB default), safe filenames (rejecting path separators, quotes, and control chars), language tags, and prompt length; requires a string `text` field and strips server error bodies.
- `TextToSpeechProvider` and `OpenAiSpeechSynthesis` call any OpenAI-compatible `/audio/speech` endpoint. Validates supported formats (`mp3`, `opus`, `aac`, `flac`, `wav`, `pcm`), speed (`0.25..4.0`), text length, and non-empty audio responses, rejecting unexpected HTML or JSON returned with HTTP 200. Only loopback hosts may opt into `allowInsecureLocalhost = true`.

### Image generation, document parsing, and OCR { #media-and-documents }

Staying within existing artifacts (`harness-core` and `harness-knowledge`) keeps zero new Maven coordinates, zero new dependencies, and no library `INTERNET` permission:

- `ImageGenerationProvider`, `GeneratedImage`, and `OpenAiImageGeneration` in `harness-core` call any OpenAI-compatible `/images/generations` endpoint via `ProviderEndpoint` and `ProviderHttp`. Supports bounded `b64_json` decoding (`maxImageBytes`, 8 MiB default; `sendResponseFormat` can be disabled for `gpt-image-1`-style endpoints) and validated `url` responses (HTTPS without embedded credentials; loopback HTTP requires `allowInsecureLocalhost = true`). Storage belongs to the host app.
- `DocumentInput`, `ParsedDocument`, `DocumentParser`, `OcrProvider`, `TextDocumentParser`, and `OpenAiVisionOcr` in `harness-knowledge` feed extracted text directly into `LocalKnowledge`, `VectorKnowledge`, or `KnowledgeSearch` via `toKnowledgeDocument(url)`. `TextDocumentParser` handles UTF-8 plain text, Markdown, CSV/TSV, JSON, and XML locally with strict decoding, NUL-byte rejection, size caps, and truncation reporting. `OpenAiVisionOcr` calls `/chat/completions` with zero tools, `temperature = 0`, bounded base64 data URIs, and sanitized error handling.

## Sub-agents

- `localSubAgents`: agents with their own instructions (and optionally another model) that the model
  delegates to with `delegate_task(agent_name, task)`. The roster is a static instruction.
- `remoteSubAgents`: ready-made agents, for example [A2A agents](../protocols/a2a.md#as-a-sub-agent).

Ordinary delegation streams the nested run into a `Subagent` card and returns its final answer to the parent. For a parent that can keep chatting during execution, use [task routing](personal-agent.md#route-work).

## Skills

[Agent Skills](https://agentskills.io) are folders with a `SKILL.md` (YAML frontmatter plus
instructions). `Skills` lists them in the instructions and the model loads one with
`load_capability(id)`, which returns `# Skill: <name>` and the body. Load them from assets, files or
a `.zip`; the demo bundles the skills in the repository's `skills/` folder.

## Files and folders

`FileSystem` works in the app's workspace and in folders the user shares through the Storage Access
Framework (`SharedFolders`), mounted at `/mnt/<name>`. Writes ask for approval.

## The browser

`WebBrowser` gives the agent a browser on an off-screen `WebView`, with the tools of the Pydantic AI
Harness browser: `navigate`, `snapshot` (interactive elements with `aria-ref` handles), `click`,
`type_text`, `press_key`, `select_option`, `hover`, `wait_for`, `get_text`, `scroll`, `go_back`,
`go_forward` and `screenshot`. Only `http(s)` pages load.

The browser presents a desktop page by default (`BrowserViewport.Desktop`: 1280 × 720 CSS pixels,
Playwright's default viewport, which the Harness browser uses). Desktop pages give agents more per
screen, and sites serve their full layout. The browser asks for it the way Chrome's "Desktop site"
does, with Chrome's desktop user agent at the WebView's version. Pass `BrowserViewport.Mobile` for
the phone layout.

Screenshots are taken at CSS-pixel resolution, so an `x,y` the model reads off an image is where
`click("x,y")` lands. The step view opens a screenshot full screen to zoom on a phone.

The model and the user can receive different screenshots.

- **To the model.** `screenshot(full_page?)` returns the viewport, or the whole page, as a PNG for
  vision models, and `screenshotOnNavigate = true` adds one to every `navigate`. Both follow the
  Harness contract: the text says `Screenshot captured. URL: …` and the image goes to the model as
  Pydantic AI `ToolReturn.content`. On-device model loops send it in a user message after the tool
  results, which works with every model API. Images over 5 MB become a short error instead.
- **To the user.** With `screenshots = true` (the default), every call that changes the page also
  attaches a smaller JPEG of the viewport for the agent's computer view. The element the call acted
  on is outlined, the way agent computer views such as Manus mark each action. The model does not
  get these.

A tool of your own returns an image to the model the same way, with
`ToolCallContext.current()?.content(mediaType, url)`.

Choose **Browse a web page** in the Demo to open a page, inspect a snapshot, follow a link and view the resulting screenshot. The offline agent scripts the steps. Loading an external site still needs a connection.

## The Linux sandbox

`AlpineSandbox` runs Alpine Linux through PRoot, with the workspace at `/workspace`. The agent can
install packages with `apk add` and run code. The root filesystem (about 4 MB, pinned and
checksum-verified) downloads on first use. Package native libraries extracted
(`jniLibs.useLegacyPackaging = true`).

In 0.6.1, PRoot shares the app UID and permissions, writable root, home and temp files.
It mounts the workspace and exposes /dev, /proc and /sys. Network denial and group cleanup are unverified.
`AlpineSandbox.isolated` is now false. Connect a real approver for run and start. Require stronger
isolation before launching untrusted code. Never fall back to a system shell on a missing guarantee.

### Bounded shell output { #bounded-shell-output }

Both foreground and background commands drain both pipes concurrently. The original constructor keeps
four bytes per display character per stream, four active commands and eight completed background records.
Set `ShellLimits` independently. The display keeps its labels and tail. For a host-approved calculation,
use raw output and reject invalid UTF-8, missing EOF, truncation and nonzero exit.

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:bounded-shell"
```

Direct calls bypass interactive approval. Inspect `retainedBytes`, `droppedBytes` and `highWaterBytes` on each
stream. `inspectCommand` polls and `awaitCommand` waits for a background ID until eviction or removal.
The timeout starts after launch. `close` requests stop and permanently closes the instance.
`UNCONFIRMED` blocks further launches. Even clean exit only covers the direct process and observed pipes.
Discard affected workspaces. The host owns platform-specific termination and memory limits.

### Non-interactive defaults, promotion, and opt-in stdin { #shell-workloads }

- **Non-interactive defaults**: `AndroidShellRuntime` and `AlpineSandbox` apply `Shell.NON_INTERACTIVE_ENV` (`TERM=dumb`, `NO_COLOR=1`, `CI=true`, `PAGER=cat`, `GIT_PAGER=cat`, `GIT_TERMINAL_PROMPT=0`, `DEBIAN_FRONTEND=noninteractive`, `PIP_NO_INPUT=1`, `NPM_CONFIG_YES=true`), and default shells close `stdin` immediately so unexpected prompts fail fast instead of stalling.
- **Adaptive promotion and incremental polling**: `run_command` accepts optional `yield_seconds` (`runOrYieldCommand`) to promote a still-running command to the background with partial output and its `ID` instead of killing it. `check_command` accepts optional `wait_seconds` (`0..30`) plus `stdout_offset`/`stderr_offset` byte cursors (`ShellOutput.totalBytes`) to wait for new output or exit and return only newly emitted bytes (reporting `droppedBytes` on ring rollover), and warns after 20 seconds without output (`ShellResult.idleMillis`).
- **Opt-in interactive input**: pass `allowInteractiveInput = true` to the 6-argument `Shell` constructor to keep child `stdin` open and expose approval-gated `send_input(command_id, input, press_enter = true, close_stdin = false, wait_seconds = 1.5)`. By default `press_enter = true` appends a single newline when missing, input is never echoed back into output, and tool guidance forbids using it for passwords, secrets, or bypassing destructive confirmations. On JVM, `destroyTree()` sends `SIGTERM` via `ProcessHandle.destroy()` before `SIGKILL` so shutdown traps flush cleanly instead of hitting OpenJDK's eager pipe-closing `SIGPIPE` (`exit 141`).

## Scheduled runs

A schedule sets the earliest run time. Test normal process loss, vendor background restrictions and user force-stop separately. The Demo offers background guidance and leaves system choices to the user. Check the original schedule, run and delivery receipts before resubmitting work. See [device results and limits](../project/milestones.md).

`harness-scheduler` provides the three schedule tools and WorkManager execution on API 26 and
later. For standalone schedules, implement `ScheduledAgentHost` on your `Application`. The worker
calls `runHeadless` and posts the result. This artifact depends on the core harness and WorkManager.

The standalone scheduler is available in 0.5.0. To share the task center, add the optional `io.github.junelegency.harness:harness-scheduler-runtime`
artifact. It brings in the scheduler and `harness-runtime`, and provides `ScheduledRoute` and
`TaskMonitor`. Implement `ScheduledTaskRuntimeHost` on your `Application` and return
`ScheduledRoute(runtime, conversationId, agent)` from `scheduledRoute(task)`. Hosts with their own
executor can implement the base module’s `ScheduledAgentRoute` interface directly. An unbound
schedule can use the original headless path by returning `null`.

Give the front desk `scheduler.forConversation(conversationId, agent)` to bind new schedules
to a chat and worker. Creating and cancelling schedules require approval. The scoped tools can
list and cancel only schedules with that binding. Resolve it via `scheduler.destination(task.id)`
at execution time. A bound schedule refuses dispatch if the host supplies a missing or mismatched
route. Use an unattended worker that denies tool approvals and cannot schedule further work.

Recurring schedules require at least 15 minutes between runs. WorkManager can delay execution. With `ScheduledRoute`, a retry uses the original window and the first run’s result, even if the user has since sent a follow-up. Keep task history until retries finish. The host owns delivery. The worker records the latest result on the schedule. Cancelling the schedule stops future launches and requests cancellation of the scheduled run.

### React to a change

Share one `TaskMonitor(file, runtime)` per app-private file. After consent, use `add` to save
the conversation, worker, goal and a host-defined `condition` identifier. The app receives events
and evaluates conditions locally. Pass a stable increasing source sequence, a small non-sensitive
fingerprint and the match to `observe(id, sequence, value, matches)`. Dispatch occurs on the first
match, a change in matching value or a return to true. Replayed and out-of-order events are ignored.

`watches()` exposes the latest observation and dispatch times. Use `edit` to update the prompt,
condition, deadline or one-shot setting while retaining ownership, worker and sequence. Pause
with `setEnabled(id, false)` or remove with `remove(id)`. Set `expiresAtMs` in epoch milliseconds
to stop future dispatches at a deadline, or `stopAfterMatch = true` to disable a rule after one
match. Already issued runs keep their own stop controls in the task center.

### Delivery and quiet hours

Use one private receipt file per account. Cooperating processes hold an exclusive sidecar lock during each flush. Exit releases ownership. Enqueue can continue during delivery. Bound destination calls with a timeout and avoid nested flushes. Never delete lock files while the account is live. Call `enqueue` with a set of channels and `flush`
to deliver due items. Return `true` to acknowledge each part. Failed items remain pending and
each chat attachment has its own receipt. Before delivery, check `TaskDelivery.matches` against
the live task and use `key` for deduplication. Retain referenced files until delivery or explicit
cleanup. A process can exit after the receiver acted and before the receipt was persisted.

In the demo, open **Proactive assistant** from **In-app agent** settings or **Task center**.
Choose inbox, original-chat reports, completion notifications and requests for attention.
Deselect all channels for silent operation with a task history. Quiet hours defer system alerts
using local time. Chat and inbox updates remain available. The host calls `rescheduleAlerts`
to adjust outstanding alerts and uses WorkManager to wake after the quiet window. Resuming the
app or granting notifications also reconciles outstanding items. **Retry delivery** retries
unacknowledged parts only. Android may delay background work.

With an in-app model or the offline demo, open **Proactive assistant → Add a condition**.
Choose plugged in, on battery, or unplugged at 20% or lower. Saving can trigger a run immediately
if the condition already holds. The rule can expire in 24 hours or 7 days, or run without a
deadline. The live process receives battery broadcasts. WorkManager samples the current state
at intervals of at least 15 minutes. It may miss brief transitions between samples.

## Try the task controls in the demo

Install the [Demo app](../develop/demo-app.md) and open **Chat mode and tasks** in the top bar. Switching layouts sets a send default. Open **Chat options** to select the conversation layout, execution mode and device. Long-press an action icon for its label.

- **Classic chat** starts inline. In the development Demo, choosing **Personal assistant** makes Send queue eligible text in the background. Tap the progress or result card for tool history, or tap the chat bubble beside the composer for one foreground message.
- **One conversation** pins the current chat across launches. **Multiple conversations** restores
  access to the history. Background tasks in other chats keep running.
- The composer shows where Send will route the current draft. Switch back to **Classic chat** for inline sends. Existing tasks keep running.
  **Let the agent choose** enables routing for in-app agents. A2A supports explicit delegation.
  Attachments, ACP, AG-UI and AI SDK server chats use their existing in-chat path.

With the offline agent and **Let the agent choose**, send `wait: long report`, then tap
**Continue in background** or send a new question. Try `background: Copy to clipboard` to see a
pending approval. Open the task to review the tool, add instructions for its next turn or stop it.

## Model bindings

The model is a `ModelBinding`: `ProviderProfile.model(apiKey = …)` for the built-in loop, or
`ai-elements-koog` to run the loop on JetBrains Koog. See [Model APIs](../protocols/model-apis.md).

## Concurrent reviews in development builds

Place `FileMemoryStore` and `FileMemoryLedgerStore` in the same private directory or use matching `scoped` arguments. If the process exits during confirmation, the next ledger access checks the note version. An applied change completes its audit and forgetting records. An unchanged note keeps the suggestion pending under a fresh revision. A third version raises `MemoryConflictException` and preserves both files for review. Recovery never rewrites the note. Temporary ledger version 2 returns to version 1 after resolution. Resolve before downgrading. Hosts coordinate custom stores and separate directories.

Profile reviewers for the same file share an in-process lock. Memory reviewers do the same for their ledger path. Avoid re-entering the same reviewer from a host callback. Coordinate custom storage and separate processes in the host. Candidate changes and audit records persist separately. Apply changes idempotently by candidate ID and reconcile actual state after a crash.

Submit all profile suggestions from one turn to `UserProfileReview.propose` together with a stable `processedTurnKey`. The processed-turn window suppresses replay. Beyond it, recheck consent, provenance and withdrawals. Sources with a run ID but no task ID now retain an empty task slot. Verify provenance before migrating any such old keys stored by the host.

## Retry-safe local publication (development) { #artifact-once }

Use `FileArtifactStore.putOnce(bytes, mediaType, label, stillAuthorized)` when a retry must resolve to the same handle. Use a private scope for each attempt and an exact canonical label. A matching entry is verified against the bytes before quota checks. A collision, ambiguous legacy label, missing payload or changed content fails closed. Ordinary `ArtifactStore.put` still appends and can create duplicate labels.

Writers using this version share a scope lock across processes. The index rename commits the visible entry. An abrupt exit can leave an unindexed payload. Deleting or clearing releases the label. Do not delete an active scope or its sibling lock. This local operation does not commit a task receipt, charge or remote transaction.

## Local storage and review in 0.7.0

- Pair `UserProfileReview` with a per-account `FileUserProfileLedgerStore`. Show the source and both values before calling `confirm` with the current revision. On withdrawal, remove the host value and call `withdraw` to discard pending edits referencing it.
- Save generated content with `FileArtifactStore(root, scopeId)`. Use the returned handle for reads and remove host references on deletion.
- Give each scope and embedding model its own `FileVectorIndex` file. Use `upsert` before `search`. Create a new index when switching models or scopes.
- Map vendor exports to stable model charge IDs from `FileTaskSpend.usageRecords()` and tool call IDs. Compare with `reconcileUsage` first. Only unambiguous matches can update tool charges through `FileToolSpend.reconcile`. Invoice import is a host operation outside the Demo UI.
