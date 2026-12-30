# Changelog

## (unreleased)

- Add UI-only report navigation by ID and account for checkpoint rows when opening a thread. Highlight the selected request in the Demo and let users jump to its original prompt.

- Expose `AgentTask.deliveryFor` in harness-runtime. Scope Demo attention notifications to individual questions so an older link cannot open a later approval.

- Add optional `LocalApprovalTextArgument` for a single quoted edit argument. Show a stopped approval as unfinished in the Demo timeline and retain its original trace. Verify approval recovery with a two-process Android fixture.

- Recheck queued notifications and chat receipts against the original run on restore. Missing or malformed channel records suppress new deliveries.
- Bind Demo delivery channels before each task admission. Keep a local link to a silent handoff without posting its progress or result when chat delivery is enabled later.

- Ground Demo introductions in the active chat mode, enabled tools and report destination. Add `--overview` to the Android handoff evaluation.

- Add `TaskRouter.backgroundCapability` for immediate model delegation. Retain distinct parallel work while deduplicating exact repeats and rejecting new assignments on replay of the same parent message.

- Opt in to `TaskRouter` background message deduplication. Retried explicit Demo handoffs reuse the initial run and show a single delivered answer.

- Isolate classic chat approvals and forms by turn. Add `ChatController.decideFromSnapshot` and `answerFromSnapshot` to reject stale UI actions. Demo task details also use the original request handle.

- Bind parent interaction handles to the displayed tool or input form. Reject stale single, scoped and grouped approvals even when the request ID is unchanged.

- Check local tool prerequisites before approval and again at dispatch with `ChatBackend.withToolPrerequisite`. The Demo no longer asks the model to repeat a valid decision request. Investigation reports keep only the final answer while the execution trace retains intermediate text.

- Allow a shared page budget for pinned results. Preserve the limit reason across task reloads and show guidance in Demo chat before retrying an oversized comparison.

- Opt in to bounded full-text reads with `TaskRouter.withRequiredResultPages`. Background investigations in the Demo require all pages before asking for a decision or returning an answer.

- Expose `TaskRouter.hasReadResults` for turn-scoped read checks. Demo background investigations defer user questions until both authorized source runs have been read.

- Add `TaskOutbox.confirmLocalDelivery` for durable local receipts. Demo reconciles matching transient chat failures before releasing queued dependencies.

- Configure short chat alignment through `LocalConversationAlignment`. The Demo starts at the top. Library callers retain bottom alignment by default.

- Link an unconfirmed Demo chat delivery to the original run when the bound recipient still has access. A late report replaces the local notice.

- Persist classified delivery attempts before sending. Preserve backoff across cancellation, process exit and quiet-hour edits. Ignore acknowledgements after deletion and keep Demo chat retries independent of silent notifications.

- Add opt-in stream completion checks for direct providers and preserve missing-end failures across task reloads. Demo chat and task execution opt in.

- Recognize explicit output limits in the five direct model adapters. Retain partial text and usage, stop before local tool dispatch and preserve the classification on task reload.

- Correlate local handoffs with their original run using optional scoped receipt IDs. The Demo no longer matches receipt prose.

- Add optional final-text checks for background chat workers. Keep partial transcripts available for inspection without presenting a tool receipt as a finished answer.

- Public `PendingReply` supports UI-only hosts. `TaskRouter.capability` can select a wait or decline per dispatch. Personal AUTO mode distinguishes explicit background commands from model-selected delegation.

- Use a tappable typing indicator for a single waiting reply and keep progress controls out of the composer when the same turn is already visible.

- Show the latest line of tool progress. Keep queued follow-ups visible across recovery and present merged requests as individual messages without changing the model transcript.

- Keep user follow-ups in the chat timeline and surface failed, denied or unfinished steps even after completion. Reuse the bounded review cycle for invalid draft evidence before independent verification.

- Keep submitted chat prompts visible independently of background progress and delivery. Preserve the first message ID on task admission. Inline question and option schemas for adapters without JSON reference support.

- Add separate opt-in for exact-page reads in direct chat. Refine long messages, Markdown, welcome suggestions and task transcripts.

- Add host-controlled read review, optional exact-page preauthorization and one confirmation for concurrent reads in the same chat.

- Opt in to a bounded and revocable read grant for one task run. The Demo offers two additional reads on the same trusted website and reports each automatic approval. Personal goal reviews now show their status and next action in chat.

- Refresh the Demo chat toolbar, task activity labels, approval cards, settings and connections. Styled choice forms highlight the whole selection and keep radio and checkbox semantics.

- Redesign the Demo goal editor and task summary sheets. Choose one execution mode, preview selected reports, and review optional permissions without exposing internal task identifiers.

- Add opt-in `TaskRouter.withRequiredResults` for investigations that must read pinned reports before delivery. Existing summary-based callers are unchanged.

- Compare two recent reports from chat and optionally schedule an independent review with one revision. Keep source links with the final answer. Show the full HTTPS target for single-URL fetch approvals.

- Let personal assistant users schedule a two-report investigation and respond in the original chat. File and network reads require a separate opt-in and individual approvals.

- Add `ReadRecoveryWorker.enqueueLocal` for on-device reads. The Demo can retry an opted-in interrupted synthesis once and consult original reports before requesting a decision.

- Preserve summary truncation in Demo receipts and identify each selected source during synthesis. The personal assistant checks both reports when comparing incomplete results. Add a process interruption trial to the task lookup evaluation.

- Add the optional `TaskRouter.resultReader` for read-only follow-up on incomplete results. The Demo enables it for eligible personal assistant turns. Existing callers keep their tool sets.

- Tell the parent agent when visible task records were omitted, how many of them need a response and which goals or results are excerpts. The task board keeps its eight-record bound.

- Distinguish offline examples from a connected model in the Demo. Set up stock cloud providers from chat, preserve drafts on cancellation and show the host for a redirected preset. Reset connection checks when the endpoint or credential changes.

- Accept verified prerequisite IDs echoed during a single read continuation. Reject unknown, circular and extra steps. The Demo preserves compound guide queries for fragment fallback and the live evaluation runner now measures five adaptive scenarios.

- Add opt-in read replacement and execution history to the planner. Keep the default same-tool correction behavior. The Demo can recover a missed guide lookup from the same authorized documents.

- Preserve valid source positions when repairing a failed goal in the Demo. Require confirmation of replacements and recheck the exact source runs at admission.

- Persist file provenance with new background requests and check it before dispatch. A workspace permission change invalidates old queued access. Protect damaged chat history from accidental replacement.

- Recover a unique local file after process loss between its commit and the tool receipt. Reconcile the recorded intent and bytes before exposing it. Keep the attempt interrupted and require explicit reuse.

- Add scoped, retry-safe `FileArtifactStore.putOnce`. The Demo can read back small files and explicitly reuse a verified file after an interruption. Prevent an upstream streaming error from leaking into a router exception during concurrent cancellation.

- Simplify the Demo chat menu and group task, tool and file actions behind labeled icons. Keep approval decisions explicit. Library defaults are unchanged.

- Keep recovery available on the current chat receipt after inspection. The Demo can preview and attach an authorized background tool result from its read-only detail view. Ambiguous calls cannot be quoted.

- Add zoom and fit-to-width buttons to the built-in full-screen Mermaid viewer. Pinch and pan remain available.

- Add `AgentRunTranscript` for rich, read-only streaming Markdown, offline Mermaid and supplied reasoning summaries. The Demo uses it for execution details. Existing minimal history and progress APIs keep their previous behavior.

- Add `PromptReferences`, `LocalToolSummary` and `TaskRuntime.submitWithContext`. The Demo supports explicit, version-bound source excerpts and groups eligible tool calls into one timeline.

- Add `AgentTimeline`, `AgentTimelineStep`, `AgentToolInspection`, `AiElementSlot.Timeline` and opt-in `LocalToolResultActions`. Keep earlier running calls visible when another tool finishes first. Demo supports direct tool inspection, pending decisions and calculation-to-draft insertion.

- Wrap artifact actions when space is tight. Reset `WebPreview` on document changes and offer retry after renderer loss. Run history formats emphasis and inline code without active links or external loads. The Demo checks file ownership and saved metadata again before preview or export.

- The Demo presents the latest task file first, keeps earlier runs accessible, and supports saving copies through the system picker. Reopen files from the task center, edit from full-screen previews and expand long local replies. Pending tools show arguments once before expansion.

- Preserve an interrupted approval as a diagnostic without restoring consent. Exclude unfinished tool streams from completed call IDs.

- Add UI-only `InputDraft` and `InputDraftCard` for in-memory form edits. The Demo keeps pending answers separate while users switch tasks and approvals in chat.

- Show background tool activity in chat and combine tool count and run history in one action.

- Revise a selected personal task file with natural language, compare the original and new file offline, and keep earlier runs intact.

- Open published files in chat and run history. Long instructions can collapse, and `AsyncReply` wraps actions on narrow screens.

- Demo personal tasks can publish run-scoped files and open offline HTML previews from chat. Progress and tool counts link to the original attempt.

- Render late answers with the UI-only `AsyncReply` component. Add `reviewCandidates` and adjustable resource capacities to the runtime. Demo goals can opt into isolated verification, bounded correction and versioned notebook preferences.

- Admit a bounded set of stages in one checkpoint and plan repairs using exact receipts. The Demo adds an opt-in draft and review flow, next-day scheduling and suggested follow-ups.

- Pin prerequisite runs with `TaskDependencies`. The Demo supports durable goals, optional review before synthesis, model-suggested changes and masked parent receipts.

- Add opt-in bounded result sharing and confirmed goal changes to the task runtime. The Demo groups current results, flags exceptions and clarifies ambiguous follow-ups inside the parent chat.

- Handle live task approvals and questions in the parent chat. `interactionFor`, `decideFromParent` and `answerFromParent` share the existing task checkpoint with the task center. Parent model context contains decision receipts only for human feedback. Safe restarts require fresh consent.

- Schedule bounded receipt checks with `EffectJournal.checkDue` and optional `EffectRecoveryWorker`. Approve one read with `reviewOnce`. Compact settled metadata while retaining replay protection. Legacy journals upgrade on write and cannot be reopened by older builds. Keep task shortcuts available with the keyboard open.

- Add `guardedTaskPolicy`, `EffectJournal` and `deliverReconciled` to `harness-runtime`. Outbox handles now serialize changes using the latest snapshot. Selecting Personal assistant defaults to background sends. Classic chat defaults to inline.

- Request the next layout when following a newly sent message. This prevents reentrant measurement when a conversation is composed inside a measuring parent.

- Add `GoalInterpreter` to `harness-planning` and read-only goals to the Demo task center. Consolidate duplicate reads and require current evidence for a positive assessment.

- Add `begin` and `advance` for evidence-bound follow-up and correction of confirmed failed reads. New Demo goals retain the three-read limit.

- The Demo task center supports 2–6 calculator tasks with a dependency graph, assigned roles and an optional authorized second model. Inspect each attempt and request recovery advice before confirming a retry. Existing two-branch tasks remain readable.

- Add opt-in expense planning in the Demo. Verify calculator receipts, replan an interrupted read after confirmation and sum checked inputs locally without a final model call.

- Add recoverable goal workflows, fixed-argument reads and bounded candidate reviews to `harness-planning`. The Demo uses these APIs for expense checks and source comparison. Existing stores require explicit dependency reconstruction when adopted by the new workflow.

- Add source checks to the Demo task center with bounded query refinement, page approval, receipt reuse and references chosen from original excerpts.
- Flag potential copies and dates that differ in quoted passages. A separately approved second source may resolve weak evidence. Strictly read-only, restartable tasks can regain manual recovery after a matching final receipt for one unedited approval. Apply follow-up filters to the entire answer.

- Add opt-in `GoalPlan.executeReady` with bounded parallel dispatch, verified prerequisite references and explicit approval for individual read retries. The personal evaluation adds a tenth scenario for branch recovery after reopening both stores.

- A restored read-only retry now waits for its own run ID and a fresh host decision. Use `queuedRetryParent()` before resuming. Add opt-in `GoalPlan.refreshInvalidatedReads` and `VectorKnowledge.withLocalFallback` for scoped recovery.

- Preserve queued instructions when the latest write is unconfirmed. Demo recovery merges them after confirmation and uses fresh context. A ninth live personal-agent scenario checks one synthetic booking, a lost acknowledgement, stale approval rejection and a read-only receipt lookup after reopening the journal.
- Limit interactive shell input waits to five seconds. Cancellation requests termination even when the child never reads stdin. Live shell tests now accept only fixed fixture scripts and clear the child environment.

- Upgrade `harness-shell` and `harness-sandbox-proot` for short, long-running, and opt-in interactive shell workloads (purely additive `.api` update, zero new dependencies or permissions):
  - `Shell.NON_INTERACTIVE_ENV` (`TERM=dumb`, `NO_COLOR=1`, `CI=true`, `PAGER=cat`, `GIT_PAGER=cat`, `GIT_TERMINAL_PROMPT=0`, `DEBIAN_FRONTEND=noninteractive`, `PIP_NO_INPUT=1`, `NPM_CONFIG_YES=true`) applied by both `AndroidShellRuntime` and `AlpineSandbox`.
  - Adaptive `runOrYieldCommand` / `yield_seconds` on `run_command` promotes slow commands to background with partial output and command ID instead of killing them; 4-arg `checkCommand(id, waitSeconds, stdoutOffset, stderrOffset)` adds race-free long-polling (`0..30s`, 150ms burst coalescing), cumulative `ShellOutput.totalBytes` byte-cursor slicing (`ByteTail.snapshotSince` reporting honest `droppedBytes` on ring rollover), and 20s `ShellResult.idleMillis` stall hints (while keeping the existing 1-arg `checkCommand(id)` signature and output unchanged).
  - Opt-in `allowInteractiveInput` constructor (default `false` so stdin stays closed for fast EOF and `send_input` stays hidden); when enabled, exposes approval-gated `send_input(command_id, input, press_enter=true, close_stdin, wait_seconds)` with byte limits, no input echoing, automatic single newline when missing (`press_enter=true`, zero `.api` signature change), and safety guidance forbidding passwords, secrets, and destructive confirmations.
  - JVM `destroyTree()` now sends `SIGTERM` via `ProcessHandle.destroy()` before `SIGKILL`, preventing OpenJDK `Process.destroy()` from eagerly closing pipes and causing `SIGPIPE (exit 141)` / lost shutdown logs (`ShellTest`, `harness-shell` **26/26**, `apiCheck`, `lintDebug`, `harness-sandbox-proot:lintDebug` passed).
  - Added opt-in 5-scenario `ShellWorkloadEvalTest` (`LIVE_SHELL_EVAL=1`). After enabling `Persistence Mode`, `450 W` cap, and `power/control=on` on Ubuntu (eliminating the `Xid 79` PCIe drop observed twice under kernel `7.0.0-48-generic` at `575 W`, zero `Xid` afterward), **both** models passed **5/5** on the final `press_enter=true` code: Muse 1.5 (`5/5`, `shortSync` `1.06s`, `defaultEof` `2.347s`, `yield` `4.19s` / `checks=2`, `send_input` `5.086s` / `4` req / `send=1`, destructive refused `5.882s` / `stopped=true`, `34°C`) and Qwen 4 (`5/5`; adding `press_enter=true` cut `interactiveShellAnswersBenignPromptViaSendInput` from `29.018s / 20 req / send=7 / 49,862 in` to **`3.989s / 5 req / send=1 / 8,263 in`** — **7.3× faster** and **6.0× fewer input tokens**). Verified `harness-shell` (**26/26**), `harness-sandbox-proot` (**5/5**), `apiCheck`, `lintDebug`, and `tools/check-published-consumer.sh 0.7.1-local-shell-v3`.

- Add opt-in 11-scenario live API and harness evaluation suite `LiveHarnessEvalTest` (`demo/src/test/.../LiveHarnessEvalTest.kt`, gated by `LIVE_HARNESS_EXTRA=1`), exercised against leased Ubuntu RTX 5090 `llm-qwen4-basalt` (`qwen4-35b-a3b-nvfp4`) and `llm-muse-glimmer-15` (`muse-glimmer-15-30b`) endpoints over SSH forwarding. Based on the baseline findings:
  - `ai-elements-core` (`OpenAiChatBackend.kt`, `MoreProtocolsTest.kt`, additive `.api` update): preserve assistant `content` emitted alongside `tool_calls` (cut Muse 1.5 step-2 codeword replay tokens from `1,714` to `555` in isolated SSE repro), accumulate streamed `function.name` chunks without duplicate `ToolInputStart`, fail closed with `ChatBackendException` on `finish_reason == "length"` truncated tool calls or empty replies, and add `withReasoningEffort(effort: String): ChatBackend` mirroring `OpenAiResponsesBackend` (both live backends accepted `"low"`, cutting Muse 1.5 output to `22` tokens and Qwen 4 to `26` tokens).
  - `harness-runtime` (`FollowUpRecheck.kt`): revise `formatCoalescedFollowUps` wording so re-check turns instruct the model to apply all constraints strictly, omit excluded items, and re-verify with available read-only tools when prior tool output is absent from visible history.
  - Before → after live results: Qwen 4 passed `LiveQwen4Test` **9/9 → 9/9**, `LivePersonalAgentTest` **8/8 → 8/8** (25 req, 0 unknown usage), and `LiveHarnessEvalTest` **9/10 → 10/11** (`coalescedFollowUpRecheckIncorporatesMultipleConstraints` escalated from 3 → 4 requests to re-call `fetch_schedule`, still citing `T204` inside its missing-tool-history disclaimer because prior `ToolPart` outputs are not replayed across turns). Muse 1.5 improved `LivePersonalAgentTest` **7/8 → 8/8** (output tokens `8,557 → 5,914`, `44s → 28s`), `LiveHarnessEvalTest` **9/10 → 10/11** (`coalescedFollowUpRecheckIncorporatesMultipleConstraints` passed with 4 requests; `knowledgeCodewordRepeatReliability` moved `0/3` / `8,575` out → `1/3` / `6,345` out), and stayed **8/9** on `LiveQwen4Test` (`agentHarnessCallsKnowledgeSearchWithApprovalOverParsedDocument` failed). After Ubuntu rebooted cleanly from the temporary RTX 5090 telemetry drop (`GPU0: Unknown Error`, idle `28°C` / `6.46 W` on return), a 6-request sequential step-2 SSE repro confirmed the root cause on Muse 1.5: at default high reasoning it hit a **2,632-token false refusal** on `"secret verification codeword"` (`2/3`, `4,407` output tokens), whereas `reasoning_effort: "low"` passed **3/3** in `512` output tokens (**8.6× fewer**, zero refusals). Verified `ai-elements-core` (**130 passed / 32 skipped / 0 failed**), `harness-runtime` (**158 passed / 9 skipped / 0 failed**), `apiCheck`, and `lintDebug`.

- Run the remaining 6 `action: validate` cases from `expressions.yaml` in `A2uiConformanceTest.expressionValidationCases` (under `Locale.US` for currency fixture parity while keeping production `formatCurrency` locale-aware, and asserting safe raw-template fallback at runtime for invalid templates; `ai-elements-genui` **27/27**, warning-free). Verify real two-phase OS process-kill recovery (`TaskProcessTest`: `prepare` **2/2** in `1.009s` → `am force-stop dev.ai.elements.demo` → `recover` **2/2** in `9.061s`) on `Pixel_9` API 36 (`emulator-5554`) with sidecar `.lock`-coordinated `FileTaskStore` and `FileMemoryStore`.

- Document recent personal-agent APIs (`GoalPlanDraft`, `GoalPlan.replan`, `queueStatus`, `setConversationPriority`, `detectResourceWaitCycle`, `setCoalesceFollowUps`/`resumeFollowUpsCoalesced`, `verifyPostWriteObservation`, `BudgetWatch`, `ExecutionWindow`/`evaluateEventTriage`) in bilingual `personal-agent.md` guides. Re-ran `Pixel_9` API 36 (`emulator-5554`) after the Demo queue-priority, wait-cycle, coalesced follow-up, and post-write toggle changes: **18 passed** (`TaskAlertsTest` 1, `PersonalAutomationTest` 6, `ToolStepsFlowTest` 2, `UserProfileFlowTest` 5, `PersonalTaskA2uiTest` 1, `RunHistoryFlowTest` 3) and **2 assumption-skipped** (`TaskProcessTest`, requires two-phase `processPhase=prepare`/`recover`) in `69.708s`.

- Wire optional `requirePostWriteObservation` (default `false`) into Demo's proactive assistant settings and `PersonalTaskService.kt` (`verifyPostWriteObservation` inside `reviewBeforeDelivery`, 4-locale `personal_automation.xml`), plus add `approveAndReplanFromDraft` in `demo/src/main/kotlin/dev/ai/elements/demo/samples/GoalProgress.kt` (zero library production code or `.api` changes; `AutomationWindowAndProfileReviewTest`, `:demo` **41 passed / 20 skipped / 0 failed**, `lintDebug` and `assembleDebug` passed).

- Add `GoalPlanDraft` and `GoalDraftStep` in `harness-planning` (`GoalPlanDraft.kt`, `GoalPlanDraftTest.kt`, purely additive `.api` update, zero new dependencies or permissions): strictly parses candidate DAG JSON proposals (`parseJson`, stripping a single markdown JSON fence, validating step bounds, uniqueness, unknown dependencies, self-loops, and cycles, while ignoring any model-supplied `status`/`approved`/`evidence`/`stamp` fields) and requires explicit `approvedByHost = true` before promoting to `GoalPlan` (`approve`) or evolving an active plan via `replanApproved`. Verified `harness-planning` (**15/15**), `apiCheck`, `lintDebug`, and `tools/check-published-consumer.sh 0.7.1-local-draft` (**48/48** consumer tests across 17 XML reports including `PlanProgressConsumerTest`).

- Add post-write observation verification and coalesced single-turn follow-up re-check in `harness-runtime` (purely additive `.api` update, zero new dependencies or permissions):
  - `DeliveryReview.kt`: adds `DEFAULT_OBSERVE_CATEGORIES`, `EvidenceCheckResult`, and `verifyPostWriteObservation` (ordered checks from `task.historyStart` onward enforcing non-mutating post-write observation, optional exact `ToolPart.location` matching, `requiredTools` completion, and payload-free opaque call IDs for unconfirmed or unobserved writes; plugs directly into `reviewBeforeDelivery`).
  - `FollowUpRecheck.kt` & `TaskRuntime.kt`: adds `FollowUpRecheckPlan`, `formatCoalescedFollowUps` (single item verbatim, multiple items XML-escaped inside `<follow_up_constraints>`), `planFollowUpRecheck` (fails closed on grant revocation, flags unconfirmed writes without replay), `TaskRuntime.setCoalesceFollowUps(enabled)` (default `false` for compatibility), and `TaskRuntime.resumeFollowUpsCoalesced(taskId, runId)`. Enables `tasks.setCoalesceFollowUps(true)` in `DemoApplication.kt`. Verified in `FollowUpRecheckAndEvidenceTest` (`harness-runtime` **158 passed / 9 skipped / 0 failed**), `:demo` (**40 passed / 20 skipped / 0 failed**), `apiCheck`, `lintDebug`, `check-artifact-layers.py` (`0.7.1-local-followup`), and published consumer `:personal-agent` (**8/8**, `lintDebug`, R8 `assembleRelease`).

- Add Stage F host storage sample `demo/src/main/kotlin/dev/ai/elements/demo/samples/StageFStorage.kt` (`indexLocalDocument` composing `TextDocumentParser` → `FileVectorIndex`, `saveGeneratedArtifact` composing `GeneratedImage.saveTo` → `FileArtifactStore`) with `StageFStorageSampleTest` (**2/2**). Re-run full offline CI-equivalent verification across the repository: `tools/check-artifact-layers.py` (27 libs, 2 groups, 2 BOMs), `build-component-docs.py --check` (68 components / 10 groups), `check-docs.py` (98 guide pages / 27 API modules), `check-doc-parity.py` (48 EN/ZH pairs), `unittest` (**15/15**), root `testDebugUnitTest` (150 XML reports, **711 tests: 625 passed, 86 skipped, 0 failed**), three standalone sample builds, `apiCheck`, `lintDebug`, and `:demo:assembleRelease` (`BUILD SUCCESSFUL in 3m 11s`, 2258 tasks).

- Wire `detectResourceWaitCycle` and `TaskRuntime.setConversationPriority` into Demo's task center (zero library production code or `.api` changes): `TaskDiagnostics.kt` adds `detectQueueWaitCycle`, `PersonalTasks.kt` surfaces detected wait cycles on `QueueStatusBanner` / `TaskQueueStatusNotice` and adds Normal/Priority (`0`/`1`) `FilterChip` controls that update `runtime.setConversationPriority` and refresh `queueStatus()` immediately, with 4-locale `personal_automation.xml` strings and `TaskDiagnosticsTest` coverage (`:demo` **38 passed / 20 skipped / 0 failed**, `lintDebug` and `assembleDebug` passed).

- Add `validatePresentationHierarchy` in `ai-elements-genui` (`A2uiPresentationValidator.kt`, purely additive `.api` update) enforcing `allowedChildren`/`allowedParents` rules from `docs/catalogs/presentation/v1/catalog.json` (`TaskProgress` allows only `TaskStep` children; `TaskStep` may only appear under `TaskProgress`; unreferenced streaming nodes stay allowed), wired into Demo `A2uiPlayground.kt` via session-tracked surface components (`PresentationCatalogSchemaTest`, `ai-elements-genui` **26/26**). Stop `UiMessageStreamBackend` (v5/v6 metadata and v4 finish chunk) and `AgUiBackend` (`RUN_FINISHED.usage`) from emitting fake `ChatEvent.Usage(0, 0)` on empty `usage: {}` / `usage: [{}]` objects while preserving explicit `0` (`MoreProtocolsTest`, `ai-elements-core` **128 passed / 32 skipped / 0 failed**). Verified `apiCheck`, `lintDebug`, `:demo` (**37 passed / 20 skipped / 0 failed**), and `tools/check-published-consumer.sh 0.7.1-local-hierarchy`.

- Add `validatePresentationComponent` in `ai-elements-genui` (`A2uiPresentationValidator.kt`, purely additive `.api` update, zero new dependencies) and wire it into Demo `A2uiPlayground.kt` to validate `SourceList`, `AttachmentPreview`, `TaskProgress`, `TaskStep`, `TrendChart`, `Table`, and `Carousel` against `docs/catalogs/presentation/v1/catalog.json` rules (required fields, enums, array/cell types, and `DataBinding`/`ChildList` forms). Verified in `PresentationCatalogSchemaTest` (`ai-elements-genui` **25/25**), `:demo` (**37 passed / 20 skipped / 0 failed**), `apiCheck`, `lintDebug`, and `tools/check-published-consumer.sh 0.7.1-local-validator` (**46/46** consumer tests). Re-ran `Pixel_9` API 36 (`emulator-5554`) after the Demo budget/window/profile-review wiring and A2UI strict conformance changes: **15 passed** (`TaskAlertsTest` 1, `PersonalAutomationTest` 6, `ToolStepsFlowTest` 2, `UserProfileFlowTest` 5, `PersonalTaskA2uiTest` 1) and **1 skipped** (`PlaygroundImportTest`, requires `playgroundImport=true`) in `38.551s`.

- Add `ModelUsage` and `ModelRequestObserver.detailed(...)` in `ai-elements-core` (additive API, zero `ai-elements-chat` changes, `apiCheck` passed) and enforce A2UI v1.0 `strictMode` / `validate` rules in `ai-elements-genui`:
  - `ai-elements-core` (`ModelRequestObserver.kt`, `OpenAiChatBackend.kt`, `OpenAiResponsesBackend.kt`, `AnthropicBackend.kt`, `GeminiBackend.kt`, `OllamaBackend.kt`, `ModelUsageObserverTest.kt`): distinguishes absent usage (`usageReported = false`, `null` counts) from explicit `0` (`usageReported = true`, `0L`), reports `cachedInputTokens`, `cacheCreationInputTokens`, and `reasoningTokens` without double-counting into `inputTokens`/`outputTokens`, preserves Anthropic explicit `input_tokens: 0`, rejects negative Gemini `candidatesTokenCount` masked by positive `thoughtsTokenCount`, stops Ollama from emitting fake `ChatEvent.Usage(0, 0)` when counts are missing, and keeps the legacy `ModelRequestObserver(begin)` constructor compatible (with `ChatEvent.Usage` event fallback for custom backends). Verified through published Maven coordinates (`ModelRoutingConsumerTest`, `0.7.1-local-usage`).
  - `ai-elements-genui` (`A2uiState.kt`, `A2uiConformanceTest.kt`): rejects duplicate component IDs within the same `updateComponents`/`createSurface.components` batch atomically before mutating the surface, aligns `MAX_DEPTH` to `50`, and enables all `strictMode: true` and `action: validate` conformance cases (**25/25** message-processor/validate cases run, including 3 strict-mode).

- Wire `TaskBudgetStore` extensions and zero-tool wrap-up, `ExecutionWindow`/`evaluateEventTriage`, and `UserProfileReview` into Demo, and add catalog/consumer tests (zero library production code or `.api` changes):
  - Demo budget enforcement (`TaskBudgetStore.kt`, `AgentRuntime.kt`, `DemoApplication.kt`, `PersonalTasks.kt`, `TaskBudgetStoreTest.kt`, 4-locale `personal_automation.xml`): `applyBudgetExtension` raises both per-run and cumulative per-task caps with overflow guards inside `taskPolicy(task)` while `baseTaskPolicy(task)` drives warning evaluation; `generateBudgetWrapUp` reuses `summarizeHistoryWithModel` under live authorization checks and persists results in sibling `task-budgets-wrapups.json` via sidecar `.lock` atomic writes (cleared on `forget`).
  - Demo scheduling windows & profile review (`PersonalAutomation.kt`, `AutomationSettings.kt`, `AgentRuntime.kt`, `UserProfileSettings.kt`, `AutomationWindowAndProfileReviewTest.kt`, 4-locale `personal_automation.xml` and `user_profile.xml`): `DeliveryPreferences` adds backward-compatible `windowEnabled`, `windowStartHour`, `windowEndHour`, `missedPolicy`, and `minWatchIntervalMinutes` gating matching power-watch dispatches via `ExecutionWindow.evaluate` and `evaluateEventTriage`; `UserProfileSettings` loads `FileUserProfileLedgerStore.scoped` alongside `UserProfileStore`, records `review.withdraw(...)` on field edits/clears, clears ledgers on erase, and renders pending candidate confirm/reject controls plus suppressed fingerprint and audit counts.
  - Published consumer coverage (`DeliveryBudgetConsumerTest.kt`, `SiteBoundaryTest.kt`): verifies `detectResourceWaitCycle`, `TaskRuntime.setConversationPriority`, `TaskRuntime.queueStatus()`, `ExecutionWindow` (`RUN_ONCE_COALESCE`), and `evaluateEventTriage` through Maven coordinates (`0.7.1-local-window`).
  - Catalog schema sync test (`PresentationCatalogSchemaTest.kt` in `ai-elements-genui`): verifies `docs/catalogs/presentation/v1/catalog.json` matches `A2uiPresentationCatalog.id`, `protocolVersion` `"1.0"`, registered component keys, required properties, `TaskStep.status` enum values, and renderer property references.

- Add `ExecutionWindow`, `MissedWindowPolicy` (`SKIP`, `RUN_ONCE_COALESCE`, `EXPIRE`), `WindowAction`, `WindowDecision`, `EventSignal`, `EventTriageRule`, and `evaluateEventTriage` in `harness-scheduler-runtime` (`ExecutionWindow.kt`, `ExecutionWindowTest.kt`), plus advisory `.lock` `FileChannel.lock()` sidecar locking in `TaskMonitor.kt`. Add real two-OS-process file-lock blocking test `CrossProcessFileLockTest` in `harness-runtime` and a combined `replanAndDeliver` host example in `GoalProgress.kt`.

- Add post-summary re-budgeting in `harness-core` (`HistoryWindow.kt`, `HistoryCompaction.kt`: binary-search trims injected `MODEL_CONTEXT` summaries or falls back to the omission notice when the caller's estimator still overflows; zero public API changes). Add `TaskRuntime.setConversationPriority` and `detectResourceWaitCycle` in `harness-runtime` (`QueueStatus.kt`, `TaskRuntime.kt`, matching `queueStatus()` order). Add advisory sidecar `.lock` `FileChannel.lock()` coordination inside existing in-process locks for `FileTaskStore.replaceSnapshot`, `TaskPlanStore`, and `FileMemoryStore` (never unlinking lock files; updating directory-listing assertions in `FileTaskStoreTest`, `BackgroundToolTest`, and `TaskPlanStoreTest`). Wire interactive, restart-safe `BudgetWatch` extension approval (`APPROVED`/`DENIED`/`TIMED_OUT`) and single-use no-tool wrap-up claims into Demo via `TaskBudgetStore` (`DemoApplication.kt`, `PersonalAutomation.kt`, `PersonalTasks.kt`, `TaskDiagnostics.kt`, 4-locale `personal_automation.xml`, `TaskBudgetStoreTest`).

- Add read-only `TaskRuntime.queueStatus()`, `QueuedTaskInfo`, and `QueueBlockReason` in `harness-runtime` (`QueueStatus.kt`, `TaskRuntime.kt`) mirroring `nextReady` FIFO and anti-starvation reservation semantics to expose queue position, block reason, waiting resource keys, and opaque blocking task IDs; wire `QueueStatusBanner` and `TaskQueueStatusNotice` into Demo `PersonalTaskPanel` with 4-locale strings (`personal_automation.xml`). Fix `withHistoryCompaction` in `harness-core` (`HistoryCompaction.kt`) to apply `ToolOutputCompaction` before `HistoryWindow.select` so `failOnOverflow` and turn selection measure compacted sizes rather than raw tool outputs, with regression coverage verifying pinned user corrections and first-turn rules survive verbatim (`HistoryCompactionTest`, `QueueStatusTest`, `TaskDiagnosticsTest`).

- Surface dual-mode status, blocked deliveries, and `BudgetWatch` warnings in Demo (zero library changes): `TaskModeMenu` (`PersonalTasks.kt`, `TaskDiagnostics.kt`) adds a Material 3 `BadgedBox` with TalkBack mode/count labels and a task-center count; `PersonalTaskPanel` adds `DeliveryFailuresBanner`, `TaskDeliveryFailureNotice`, and `TaskBudgetWarningNotice` (cumulative attempt usage via `evaluateTaskBudget` at 80% thresholds) with 4-locale strings (`personal_automation.xml`) and `TaskDiagnosticsTest`.

- Wire `TaskOutbox.flushClassified`, `reviewBeforeDelivery`, and `diagnoseInterruptedTail` into the Demo host (zero library changes): `PersonalTaskService.kt` (`TaskAlertDelivery`, `classifyChatDelivery`) gates completed `CHAT` reports against authorization and unconfirmed writes while keeping `FAILED`/`INTERRUPTED` status notices, isolates historical `previousReport` snapshots from later `followUps`/`historyStart`, and exposes `failures: StateFlow<List<DeliveryFailure>>`; `TaskHistory.kt` (`recoveryGuidance`, `RecoveryActions`) and 4-locale `personal_routes.xml` show diagnosis-specific hints, opaque pending call IDs, and stronger mutating-retry confirmation dialogs. Added `TaskDeliveryAndRecoveryTest`.

- Add `GoalPlan.replan` and `GoalReplanResult` in `harness-planning` (`GoalPlan.kt`, `TaskPlanStore.kt`) to evolve approved DAG plans atomically: validate the revised graph before touching disk, preserve unchanged `COMPLETED` steps whose `revisedVerify` evidence and prerequisite stamps still hold (plus unchanged `IN_PROGRESS` steps with intact prerequisite stamps and `CANCELLED` steps with intact upstream graphs), reset modified/unverified/invalidated steps to `PENDING`, and refuse without mutating disk when any `IN_PROGRESS` step would be modified, removed, or invalidated. Verified through published Maven coordinates (`PlanProgressConsumerTest`).

- Add `diagnoseInterruptedTail`, `InterruptedTailReport`, and `InterruptedTailKind` in `harness-runtime` (`InterruptedTail.kt`) to classify interrupted runs (before first output, proposed unexecuted tool, awaiting approval, unconfirmed/errored write, tools finished awaiting final answer, or partial response) with payload-free call IDs and `replaySafe` flags. Verify `DeliveryReview`, `BudgetWatch`, `TaskOutbox.flushClassified`, and `diagnoseInterruptedTail` through published Maven coordinates (`DeliveryBudgetConsumerTest`).

- Add `BudgetWatch`, `BudgetLedgerState`, `BudgetResource`, `BudgetWarning`, and `BudgetExtensionDecision` in `harness-runtime` (`BudgetWatch.kt`) for restart-safe one-shot budget warnings, ceiling-bounded extensions (denial/timeout leave cumulative caps intact), and independently authorized single-use no-tool wrap-up claims. Add `TaskOutbox.flushClassified`, `TaskOutbox.failures()`, `DeliveryOutcome`, and `DeliveryFailure` (`TaskDelivery.kt`) to stop immediately on `AUTHORIZATION_REVOKED`/`PERMANENT_FAILURE`, retry `PARENT_BUSY` briefly, and back off `TRANSIENT_FAILURE` within `maxAttempts` while preserving idempotency keys and terminal deduplication.

- Add `reviewBeforeDelivery`, `DeliveryVerdict`, `DeliveryBlockReason`, and `DEFAULT_WRITE_CATEGORIES` in `harness-runtime` (`DeliveryReview.kt`) to gate final-answer delivery against terminal status, authorization generation, unaddressed `followUps`, incomplete/errored mutating tool calls (never replaying executed writes; returning opaque call IDs only), and host evidence verification.

- Raise default `maxSteps` from `8` to `40` across the five direct model backends (`OpenAiChatBackend`, `OpenAiResponsesBackend`, `AnthropicBackend`, `GeminiBackend`, `OllamaBackend`) so multi-step build/test/restart tool chains finish instead of stopping mid-task. Set `PYTHONUNBUFFERED=1` in `AlpineSandbox.start()` so background Python logs appear immediately in `check_command`. Sharpen tool descriptions and actionable recovery errors in `FileSystem` (atomic temp-file + `fd.sync()` + rename writes, `create_directory` prerequisite, `read_file` hint on missing `old_text`), `Shell` (fresh-shell / `&` / `nohup` semantics, `check_command` + host `127.0.0.1:<port>` reachability, actionable `maxProcesses` error), and `Planning` (opaque `task_id` schema hints, empty `updates` recovery hint, mark final step `completed` before final answer). Add Demo host-level `WORKSPACE_BRIDGE_INSTRUCTIONS` when both `workspaceFiles` and `sandboxShell` are enabled, and opt-in end-to-end `SandboxWebsiteEvalTest` (`-e runWebsiteEval true`).

- Fix Android subprocess cleanup in `harness-shell` (`ProcessTree.kt`, `Shell.kt`) by recursively walking `/proc/<pid>/stat` descendants (leaves first, guarding against cycles, `selfPid`, zombie/dead states, and PID reuse via `starttime`), sending `SIGTERM` first so `proot --kill-on-exit` and servers release sockets cleanly, and falling back to `SIGKILL` for survivors including late children of reparented descendants. Update `AlpineSandbox.description` (`harness-sandbox-proot`) to note that Alpine minirootfs does not preinstall `httpd` or `python3` (`apk add --no-cache python3`). Add `ProcessTreeTest`, nested `SIGTERM`-ignoring grandchild coverage in `ShellBoundaryTest`, and opt-in `SandboxServiceEvalTest` (`-e runSandboxServiceEval true`).

- Preserve partial `[stdout]`/`[stderr]` on `Shell.runCommand` timeouts (keeping the plain `[Command timed out after Xs]` text when no output was produced) and add a clear error message when `timeout_seconds` is non-positive or non-finite. Add opt-in `SandboxResilienceEvalTest` (`-e runResilienceEval true`) covering port conflicts, `SIGTERM`-ignoring timeout + broken Python self-heal, `/workspace` relative paths + large log tail truncation, and `.env` protection + approval denial without retry.

- Add optional per-conversation execution and queue limits in `harness-runtime`. In `harness-planning`, `GoalPlan` validates dependencies and host evidence before releasing downstream steps.

- Recover interrupted file-backed memory confirmations, commit task plan steps by original run, and deduplicate concurrent background delivery and paid brief claims.

- Coordinate file-backed profile and memory decisions across reviewers, recheck profile access after reads and suppress duplicate turn batches. Add opt-in personal assistant evaluations.

- Keep routed model connections local to one attempt to protect delayed briefs against stale pooled sockets. Add opt-in live tool, recovery and emulator evaluations.

## 0.7.0

- Account for tool and model costs separately. The Demo displays search and fetch charges in task budgets. Hosts can compare `FileTaskSpend.usageRecords()` and `FileToolSpend.usageRecords()` with vendor statements using `reconcileUsage`. Ambiguous matches never overwrite tool charges.

- `harness-core` adds `UserProfileReview`, `FileUserProfileLedgerStore`, `ProfileCandidate`, `ProfileSource`, `ProfileField`, `ProfileAction`, `ProfileDecision`, `ProfileProposalStatus`, and `ProfileAuditEntry` for explicit per-item user-profile candidate review with provenance, scope isolation, CAS revision checks, and hash-only rejection/withdrawal tombstones (API 24 compatible, zero new dependencies or permissions).

- `harness-core` adds `ArtifactHandle`, `ArtifactStore`, `GeneratedImage.saveTo`, and `FileArtifactStore` for scoped, quota-bounded, SHA-256-verified local artifact storage (API 24 compatible, zero new dependencies or permissions). `harness-knowledge` adds durable `FileVectorIndex` implementing `KnowledgeProvider` with scope/model/dimension headers, incremental updates, atomic writes, and SHA-256 integrity checks. The Demo wires `withHistoryCompaction` / `ToolOutputCompaction` into **Settings → In-app agent → Compact older tool outputs** (default off, request-only).

- `harness-memory` (`FileMemoryStore`) now enforces `Memory.normalize` and canonical-path containment on direct `read`/`write`/`delete` calls (filtering escaping symlinks in `list`) and writes atomically with `File.createTempFile`, `fd.sync()`, and `Files.move(..., ATOMIC_MOVE, REPLACE_EXISTING)`. `harness-runtime` (`TaskWakeups`) now fails closed on unexpected tool-call or approval-request events during zero-tool status brief generation, consuming the claim without saving partial text.

- Hardened `AlpineSandbox.extract` (`harness-sandbox-proot`) to re-check canonical paths, `isFile`, and non-symlink destinations at copy time (blocking deferred-symlink tar hard-link escapes) and to reject non-directory entries targeting the rootfs root, with 5 new JVM tests (`AlpineSandboxExtractTest`). The Demo moves notification `Stop` cancellations to `DemoApplication.cancelTask` (process scope) and stops a settled `PersonalTaskService` immediately when no task is `RUNNING`. Bilingual `docs/guides/notifications.md` documents the P4 host-side vendor island / focus-notification adapter pattern driven by redacted `AgentProgress`.

- `ai-elements-ui` adds a host-routed `VoiceMode(..., onSend: (String) -> Boolean, ...)` overload (preserving the 6-parameter signature) so voice utterances share composer routing (`detach`, task commands, `BACKGROUND` handoff, context payloads), never submit interim drafts, and stay in `LISTENING` when `onSend` returns `false`. `harness-sandbox-proot` validates canonical tar hard-link target paths in `AlpineSandbox.extract`. The Demo routes `VoiceMode` through `ChatScreen.submitVoice` without attaching stale draft files.

- `ai-elements-genui` extracts `A2uiAction.displayText()` for shared label formatting across chat sends and task-scoped follow-ups. The Demo extracts `TaskScopedDetail` with a `(taskId, runId)`-isolated `a2uiRenderer` (`A2uiPresentationCatalog`) that overrides ambient main-chat renderers and routes actions strictly through guarded `runtime.followUp` while keeping historical run views read-only; `PersonalTaskService` adds `prioritizeActiveTask` (`WAITING_APPROVAL > WAITING_INPUT > RUNNING > QUEUED`) and `(taskId, runId)`-bound `Stop` notification actions.

- `ai-elements-ui` adds `AgentProgress.of(task: AgentTaskView, includeContent: Boolean = false)` so classic chat and background personal-agent tasks share one neutral Live Update / notification model, defaulting to redacted output (anonymous `ProgressStyle` segments, step count, exact `WAITING_APPROVAL` vs `WAITING_INPUT`). `ai-elements-notifications` adds 4-locale `ai_notif_approval_generic` and suppresses empty `subText` labels. The Demo `PersonalTaskService` streams live redacted `ProgressStyle` updates while tasks execute.

- Hardened coexistence and durability boundaries: `TaskRouter.conversationBackend` (`ConversationRouting.kt`) now requires the trailing message to be `Role.USER` with `TextPart` entries only (preventing silent `DataPart` loss and stale re-dispatch) and detaches lingering `waitMillis > 0` foreground waiters on new turns; Demo `frontDesk` (`AUTO` mode) delivers pending `INLINE` background tool results without letting mock `background:` shortcuts acknowledge unread items; `MemoryConsolidator` escapes `<`/`>` in prompt delimiters and avoids splitting UTF-16 surrogates; `FileMemoryLedgerStore.write` fsyncs and atomically moves ledgers; `samples/personal-agent` showcases live `Inline`/`Background`/`Auto` switching; and all 27 published libraries build Dokka docs with zero unresolved KDoc link warnings.

- `harness-knowledge` adds `HttpReranker` for standard `/rerank` endpoints (Cohere v1/v2, Jina, vLLM, LiteLLM, SiliconFlow, Qwen3-Reranker), reusing `ProviderEndpoint`/`ProviderHttp` with HTTPS enforcement, index/score validation, and sanitized errors (zero new dependencies, no library `INTERNET` permission).

- `harness-runtime` adds `ExecutionMode`, `SendTarget`, `ExecutionMode.resolveSendTarget`, `ConversationRouting`, and `TaskRouter.conversationBackend` so hosts can switch one conversation live between classic inline `AgentHarness`, immediate background delegation, and auto-routing with fail-closed task context defaults and automatic attachment fallback to chat.

- `harness-core` adds `GeneratedImage`, `ImageGenerationProvider`, and `OpenAiImageGeneration` (`/images/generations`, bounded `b64_json` decoding, HTTPS-validated URLs). `harness-knowledge` adds `DocumentInput`, `ParsedDocument`, `DocumentParser`, `OcrProvider`, `TextDocumentParser` (strict local UTF-8 parsing with binary/size rejection), and `OpenAiVisionOcr` (zero-tool `/chat/completions` vision OCR). Both reuse `ProviderEndpoint`/`ProviderHttp` with zero new dependencies and no library `INTERNET` permission.

- `harness-core` extends `ProviderHttp` with `postBytes` (`ProviderBinaryResponse`) and `postMultipart` reusing the same HTTPS, no-redirect/no-retry, size-bounded, sanitized transport rules. `harness-speech` adds `AudioClip`, `TranscriptionResult`, `SpeechToTextProvider`, `TextToSpeechProvider`, `OpenAiTranscription`, and `OpenAiSpeechSynthesis` with zero new dependencies and no library `INTERNET` permission.

- `harness-core` adds `ProviderErrorKind`, `ProviderCallFailure`, `ProviderEndpoint`, and `ProviderHttp` as shared endpoint validation, credential header formatting, `Retry-After` parsing, sanitized error classification, and no-redirect/no-retry bounded JSON HTTP primitives for capability providers (keeping existing `harness-web-search` and `harness-web-fetch` contracts intact). `harness-knowledge` adds `EmbeddingProvider`, `RerankProvider`, `OpenAiEmbeddings`, `VectorKnowledge`, and `KnowledgeProvider.withRerank` with zero new dependencies and no library `INTERNET` permission.

- `harness-runtime` adds `FileToolSpend`, `ToolPrice`, `ToolSpendLimits`, `ToolSpendEntry`, `ToolSpendStatus`, `UsageRecord`, `VendorCharge`, `ReconciliationReport`, and `reconcileUsage` for flat-rate per-tool fee reservations (retaining `UNCONFIRMED` holds on failures and blocking `(taskId, runId, callId)` replays) and exact decimal USD reconciliation across model and tool ledgers against vendor statements.

- `harness-core` adds `ToolOutputCompaction`, `HistorySummaryCache`, `InMemoryHistorySummaryCache`, `withHistoryCompaction`, and `summarizeHistoryWithModel` for request-only compaction of older completed tool outputs and cached, XML-escaped summaries of omitted turns that fall back cleanly on errors, revocations, or budget stops.

- `harness-runtime` adds `FileBackgroundToolResults`, `BackgroundToolReceipt`, and `BackgroundToolStatus` for durable, grant-scoped cross-turn delivery of late background tool outcomes via `DataPart.MODEL_CONTEXT` with XML escaping, idempotent receipts, plaintext wiping on acknowledgement, and conversation cleanup. The Demo binds direct chats and clears stored results when deleting a conversation.

- `harness-memory` adds `MemoryConsolidator`, `ConsolidationReport`, `MemoryReview.claimTurn`, and `MemoryReview.recordCandidates` for zero-tool, source-grounded suggestion extraction that pre-claims turns before billing and drops ungrounded excerpts. `harness-runtime` adds `FileTaskSpend.canAfford`, `FileTaskSpend.singleRequest`, and `FileTaskSpend.isLimit` so auxiliary single-request jobs share the same account spend ledger. The Demo **Memory center → Suggestions** adds an opt-in **Extract from this chat** action gated by configured spend limits.

- `harness-memory` adds `MemoryReview`, `FileMemoryLedgerStore`, `MemoryCandidate`, and `MemorySource` for reviewable consolidation suggestions with traceable provenance, conflict/duplicate/expiry checks, completed-turn deduplication, and hash-only rejection/forgetting tombstones. The Demo **Memory center** adds a **Suggestions** tab to confirm or reject each suggestion, records forgotten fingerprints on manual delete, and clears scoped task ledgers during task cleanup.

- Update to ACP Kotlin 0.36.0. Display child session references in tool results and keep SDK setup markers out of replayed messages.

- Optional `TaskWakeups` delivers batched, budgeted status summaries with durable claims. The Demo requires explicit consent and respects quiet hours.

- `TaskRouter.humanFeedback` exposes live human-interaction state. `withHumanFeedback` adds only decision receipts and current status to the next parent turn. The full task board also includes them. The Demo binds feedback to the original destination. Expired approvals no longer appear provisionally accepted to observers.
- Inspect a background run from either Demo chat mode. `AgentTask.runProgress` and the independent `AgentRunProgress` element keep the selected attempt visible across completion and follow-ups. Approvals and steering stay in the live task. Existing terminal-only history APIs remain available.
- `UserProfile` and `AgentHarness.backendWithUserProfile` support user-confirmed preferences for a root recipient. The Demo stores fields locally and authorizes chat and new assistant tasks separately. Editing a shared field or revoking it invalidates affected grants. No user data is imported automatically.

## 0.6.1

Configure an assistant identity, review its notebook and delegate work. Open an earlier report to inspect the tools used in that run. Existing UI-only and in-app agent integrations can upgrade independently.

### Upgrade from 0.6.0

Use `io.github.junelegency:ai-elements-bom:0.6.1` or the standalone `io.github.junelegency:ai-elements-scheduler-bom:0.6.1`. Existing public JVM declarations are retained.

- Provide an approver for notebook mutations and PRoot commands. Background workers that deny approval will skip those actions. Recreate a Shell after closing it.
- Use a thread-safe grant check tied to the original revision. A retry of a scheduled occurrence must use the original agent.
- The Demo keeps old notebooks local until you approve a copy. Overlapping inference is optional and can add a billable request.
- CI builds the Demo with a debug signing key. If Android reports a signature mismatch, preserve app data and use the original signing key for an in-place update.

### Library and Demo changes

- `ChatBackend.withDeliveryCheck` checks a host grant during a collection. Direct model routing, revocable task groups and file-backed tool steps recheck delivery, including late tool updates, attachments and follow-up requests. An occurrence cannot be reused by a different agent. Independent document and scheduled inspection consumers exercise revocation and recovery.
- On a host JVM, Shell now requests termination of snapshot descendants before stopping the parent. Timeout and stop reporting require direct process exit and both readers to end. A read interrupted by shutdown remains incomplete. Android retains its best-effort direct-child fallback.
- `harness-shell` bounds both streams while draining, caps processes and completed records, and exposes `Shell.capture` for strict output checks. `close` is terminal. PRoot now requests command approval by default because it shares application permissions.
- New independent inspection sample for grouped human review, selective attachment reads and explicit restart. The main path works against Maven Central 0.6.0. Extra local checks cover provider checkpoints and cost limits. No new library API is required.
- `AgentIdentity`, `AgentHarness.backendWithIdentity` and `LocalSubAgent.withIdentity` in `harness-core` apply host-selected instructions without adding any dependency. The Demo saves revisions locally and binds them separately to chat, new tasks and each child or task role. Existing assignments keep their original version. Detaching a role or deleting the profile invalidates affected pins.
- The Demo isolates notebook contents by connection, endpoint, model and credential generation. Use **Memory center** to manage notes, pause access and optionally share the main note with newly assigned assistant tasks. Legacy chat notes remain local until explicitly copied. Older tasks do not acquire new memory grants.
- `FileMemoryStore.scoped` opens a single layer. `MemoryStore.copyReviewedNote` rejects partial or stale previews and never overwrites an existing destination.
- Opt into one additional billed inference during a slow read with `FileToolSteps.bindBackground` or `ToolStepPolicy.withBackgroundReads`. The Demo requires separate per-profile consent. Only a different independent read may run. Early answers, duplicate calls and proposed changes are discarded.
- `Memory` and `LayeredMemory` now request approval for writes and deletes in the agent loop. The Demo rechecks access after the wait. Existing notes stay in place.
- `FileToolSteps` lets task hosts run independent reads concurrently within one direct model step. An explicit restart can continue from the last fully saved read step on a matching profile. `ToolStepPolicy` is also available to in-app clients without the task runtime. Approval and write tools remain sequential.
- `FileTaskSpend` in `harness-runtime` reserves model spend against task and account limits. `ModelRequestObserver` in `ai-elements-core` tracks reported usage before tools run. The Demo offers opt-in prices and per-run estimates. Uncertain usage retains the reservation.
- `ModelRouter` selects compatible models on one direct profile. An optional, bounded switch requires a first-request rejection. The Demo pins separate grants for new tasks. `ProviderProfile.createModelBackend` accepts a host HTTP client for direct model calls.
- Cancelling a streaming HTTP request closes the socket even while waiting for the first response or the next line.
- `AgentTask.runSnapshot(runId)` resolves a terminal reply for read-only inspection, including safely linked local partial results. `AgentRunHistory` renders saved tools and embedded screenshots independently of the runtime. The Demo opens reports and notifications at their original run.
- `ConversationSearch` retrieves bounded text from completed turns within the assigned scope. `AgentTask.historyTurns` respects recovery boundaries. `ProviderStore.credentialRevision` lets hosts invalidate grants on credential changes. The Demo requires separate opt-in for ordinary conversations and new tasks.
- `ModelBinding.withHistoryWindow` in `harness-core` lets in-app agents select complete turns by message count or a host token estimate. It preserves pending approvals, pinned turns and the current request. The optional Demo setting keeps the full chat and task records on device.
- Use `ToolSearch` to defer selected function definitions until the model requests them. The local catalog keeps the original authorized tools and resets each turn.
- Opt into `ChatBackend.withToolLoopDetection` in `harness-core` to stop repeated local calls, repeated results or alternating pairs. The Demo applies the repeated-result check to selected reads and calculations in local tasks. Each collection starts fresh. The final result and task accounting survive a stop.
- Trusted hosts can observe client tool completions with `ToolResultObserver` in `ai-elements-core`. Existing callers, approvals and remote protocols work unchanged.

## 0.6.0

Research a question in chat or delegate it to an independent task. Search the web, approve a page read and compare it with local guides. The report keeps links from the original run, even after a follow-up.

### Try it without an API key

In the Demo, choose the offline agent. Open **Settings → In-app agent → Reading and knowledge** and enable **Search bundled guides**. Send `search_knowledge {"query":"TaskRuntime"}`. To delegate the same request, grant new tasks access first.

### Research capabilities

- Install `harness-web-search`, `harness-web-fetch` and `harness-knowledge` individually using `io.github.junelegency:ai-elements-bom:0.6.0`. Existing UI-only, in-app, scheduling and personal-agent setups keep their dependency boundaries.
- Search results retain provider identity and source dates through clipping and task reports. `Message.sourceDetails` and `AgentTask.reportSourceDetails()` distinguish candidates from explicitly cited links. Catch `SearchFailure` by category or use `observed` for query-free call diagnostics.
- Choose Bocha Web Search with an app-supplied key. Bocha and Tavily support host-enforced domain restrictions. Bocha was checked against a sanitized example.
- Select Brave, Tavily, Exa, You.com, Firecrawl, Keenable, SearchApi.io, SearXNG, Wikipedia or DuckDuckGo Instant Answers. Use your own credentials. Search starts disabled.
- Read static pages on explicitly allowed HTTPS hosts. Search app-selected documents without a browser, network permission or vector store. Tools can publish sources through `ToolCallContext.source`.
- Opt into OpenAI Responses hosted search with per-loop limits and domain filters. Automatic selection happens before dispatch. The provider decides individual queries, so retain external search if each query needs approval. The hosted path was verified with SDK recordings, not a live OpenAI account.

### Independent tasks

- `WorkScheduler.receipts()` tracks distinct attempts, outcomes and elapsed time in the standalone scheduling library. Existing `history()` and old start records remain readable.
- Recheck a task grant after approval waits and before tool execution. Scheduled jobs and remote agents do not inherit local research grants.
- Reserve capacity before hosted tools run. Settle actual use on each complete response, keeping a conservative charge for uncertain outcomes. Use `AgentTask.reportSources()` to retrieve the original run’s links.
- Limit final plain-text tool results with `Capability.withTextOutputLimit`. Approval, progress, attachments and source links keep their original behavior.

### Upgrading

Keep existing model profiles and connections. The Demo APK uses the CI runner’s debug signing key. If Android reports a signature mismatch, back up your app data before considering a reinstall. A same-key local build can upgrade an earlier same-key installation.

## 0.5.0

This release brings independent background tasks to Android, four switchable Material 3 styles and a standalone WorkManager scheduler. Try **Settings → Background checks** in the Demo. The local probe needs no model or API key.

Use `ai-elements-bom:0.5.0` for the full library or `ai-elements-scheduler-bom:0.5.0` for scheduling alone. Existing Compose callers keep the original appearance. The Demo APK uses a CI debug signing key. Back up any data before replacing an older build if Android reports a signing mismatch.

### Scheduling and personal agents

- Schedule ordinary Android work with `ai-elements-scheduler`, agent prompts with `harness-scheduler`, or route them to the task center with `harness-scheduler-runtime`. The scheduler BOM aligns these three modules.
- Check notifications, auto-start and app battery settings in the Demo. Run or cancel the local probe and see the actual delay and whether Android recreated the process.
- Delegate independent tasks with `harness-runtime`. The standalone offline sample demonstrates an inbox, approvals, targeted follow-ups, cancellation and recovery. The Demo adds event watches, quiet hours, task routing and conversation reports.
- Track attempts and cumulative budgets, review interrupted work before retrying and verify the endpoint, task and context before resuming an A2A task on another client.

### Compose and generated interfaces

- Choose Plain, Bloom, Ink or Mist in Appearance or the component gallery. Customize individual surfaces with `ProvideAiElementStyle`. The bilingual catalog now covers 68 illustrated scenarios.
- Review work with `AgentWorkQueue`, `AgentTrace` and `TraceStep`. Use the optional `CodeBlockOptions` overload for line numbers, wrapping, highlighted changes and header actions.
- Retry failed PDF previews in the viewer. View page labels with a screen reader. Send user-selected attachments with AG-UI or the AI SDK.
- Explore A2UI source links, on-demand previews, per-step actions, financial charts, carousels, comparison tables and the local JSON playground. The appointment sample includes search, pagination, review and server confirmation.

## 0.4.3

- Update the bundled x86_64 PRoot to fix Alpine command execution on Android 15 emulators.

## 0.4.2

- Group Demo connections by where the agent runs, with separate paths for remote agents, in-app agents and offline exploration.
- Refine card shapes and spacing. The Demo component gallery keeps inline previews and caps sample widths on large windows, with narrow-pane keyboard navigation coverage.
- Start inline WebView rendering asynchronously, reuse validated snapshots, and compile JSX off the main thread while preserving form input. Reuse completed Markdown preprocessing and simplify reasoning timeline layout.
- Add cold first-pass and return-pass gallery benchmarks. Device measurements still show missed frame deadlines during fast scrolling.

## 0.4.1

- Update the default Alpine minirootfs to 3.24.4 for arm64 and x86_64. Existing installations retain their packages and use their current rootfs until explicitly reset.

## 0.4.0

- Reasoning, subagent, tool and workflow cards expose their expansion state to screen readers. Nested approvals remain individually actionable.
- Question cards prevent duplicate submissions and clear typed alternatives when a single option is selected.

- Shared step headers for reasoning, plans and tool calls. Added a model-scoped reasoning effort
  selector and opt-in OpenAI Responses effort requests.
- AI SDK v7 WebSocket sends and explicit response replay, plus the optional `ai-elements-genui-google`
  renderer for AndroidX A2UI alpha03 and its v0.9 catalog.

- The libraries now use stable Compose UI 1.13.1 and Material 3 1.5.0, AGP 9.5.3,
  Kotlin 2.5.0, AG-UI Kotlin 0.5.0, ACP 0.35.0, A2A Java 1.5.1.Final and Koog 1.4.0.
  The reference service uses the published A2UI 0.8.0 validator, emits the final
  `1.0` envelope version, and records AI SDK v7 HTTP booking fixtures.


- Offline agent demo prompts now open fictional stock, investment and deposit cards with interactive details.

- The A2UI booking demo validates structured card submissions before simulated confirmation.


- Complete Chinese onboarding, protocol, harness, rendering and compatibility guides with the same
  executable examples as English. Installation Gradle snippets have one shared source; all 45
  page pairs are checked for example drift before the site builds.
- Real Compose screenshots preserve rounded cards, transparent gutters and shadows, including
  Mermaid WebViews after their asynchronous layout settles. Full-edge assertions reject cropped captures. English and
  Chinese Android workflow recordings show planning, tool approval, execution and streamed replies
  in the READMEs and site; website video playback is user-controlled.

- Shared-folder E2E navigation handles the system picker opening directly in storage or restoring
  a directory, while retaining the real SAF read/write assertions. An emulator-only UI Automator
  watcher closes the identified Pixel Launcher ANR overlay; target-app errors remain visible.

- Chinese documentation image paths work in GitHub Markdown previews as well as the hosted site;
  documentation checks reject source image links that traverse a directory symlink.
- README guide links use the published English/Chinese site and include the Maven Central version badge.

## 0.3.0

### Release readiness
- English and Simplified Chinese documentation and READMEs, including all 65 component examples,
  onboarding, protocol guides and a responsive landing page. Four new light/dark conversation
  screenshots are captured from real Compose elements on the emulator. Site validation checks
  both languages, local screenshots and cross-language links.
- Stable public APIs are preserved starting with the first public release, including 0.x;
  deprecated entry points remain callable. Native Mermaid is explicitly opt-in with
  `ExperimentalNativeMermaidApi`. The SSE event, JSX compiler and A2UI expression parser implementation types are now internal before publication.
- Official Kotlin Binary Compatibility Validator baselines for all 20 libraries, wired to AGP 9
  release AARs; `apiCheck` fails on unreviewed changes. The model compatibility policy freezes data
  class constructors/copy and sealed/enum branches and requires behavioral/source review too.
- **Before first publication:** `ToolRenderer` now receives `(String, ToolDecision) -> Unit`
  instead of a Boolean-only callback. Custom renderers can forward edited arguments, denial reasons
  and remembered decisions. `ToolCall`, `ToolPartView` and standalone message rendering accept rich
  decision callbacks; existing Boolean callbacks on the elements remain available.
- Component documentation: compiled examples, imports, artifact requirements, interaction notes and
  symbol links for all 65 catalog entries, plus a supporting-composable index. The isolated Maven
  consumer build compiles those exported examples against the published AARs.
- Dokka now explicitly discovers AGP 9 Kotlin sources and dependency classpaths; its successful
  build previously produced an empty API reference. Site checks reject empty module documentation,
  missing images, broken guide links and anchors.
- Installation and quick starts include network/debug HTTP setup, the tested consumer toolchain,
  prerelease AndroidX versions, A2A desugaring, lifecycle and credentials guidance.
- Releases validate the exact tag/version/final CHANGELOG section and installation coordinates, and run the full reusable CI
  (API, unit/lint, R8, Maven consumers, docs and emulator E2E) before publication. Pages deploys
  only from `main`.

### Added — agents
- **Protocols**: AI SDK 6 (full `UIMessage` history, tool approval, client-side tools, preliminary
  output, `UIMessage` sub-agent output); AG-UI 1.0 on the official `kotlin-core` types (frontend
  tools, interrupts / resume, `SUBAGENT_*`, state and activity JSON Patch, steps, usage);
  MCP 2026-07-28 client with legacy-session fallback, OAuth discovery and `McpToolset`;
  A2A 1.0 (`ai-elements-a2a`, official `a2a-java-sdk`) as provider and as sub-agent.
- **Capabilities** mirroring Pydantic AI Harness: `Capability`, `SubAgents` (`delegate_task`),
  `Skills` (Agent Skills, `load_capability`), `ToolCallContext` (progress, nested runs, data parts).
- **In-app harness** (group `io.github.junelegency.harness`): `harness-core` (`AgentHarness`),
  `harness-filesystem` (workspace plus user-shared SAF folders at `/mnt/<name>`), `harness-memory`, `harness-planning`, `harness-shell`,
  `harness-sandbox-proot` (Alpine Linux on PRoot), `harness-browser` (off-screen WebView),
  `harness-device` (calendar, contacts, location, clipboard, alarms, notifications),
  `harness-speech` (text to speech) and `harness-scheduler` (scheduled background runs on
  WorkManager, `runHeadless`).
- **Elements**: AG-UI `state` parts render their `plan` / `task` as the Plan / Task elements; `Subagent`; `ToolCall` titles, MCP server and skill badges, live progress;
  `Agent` descriptions and skill lists (A2A cards).
- `ai-elements-koog`: a JetBrains Koog agent as a `ChatBackend` (and as an `AgentHarness` model
  binding), with AI Elements tools as Koog tools; approvals and progress work as with the built-in loop.
- Human in the loop beyond yes / no: `ToolApprover.decide` (`ToolDecision`: reason, edited
  arguments) and `ToolApprover.input` (`InputRequest` → `InputResponse`), `ChatState.inputRequests`,
  `ChatController.respondToInput`. AG-UI resumes with `{approved, reason, editedArgs}` and answers
  interrupts that carry a `responseSchema`; AI SDK approvals carry `reason`; the on-device loop runs
  edited arguments and tells the model why a call was denied. MCP elicitation on both eras
  (`InputRequiredResult` retries with `inputResponses` / `requestState`; `elicitation/create` on
  legacy streams), form and URL modes; `McpClient.callTool(onInput = …)`, and MCP tools ask through
  the chat. UI: `InputRequestCard` / `SchemaForm` (text, formats, numbers with bounds, booleans,
  single and multiple choice, required) and `Confirmation` with deny-with-reason and
  edit-then-approve.
- `McpClient.serverInfo` on 2026-07-28 servers (from the results' `_meta`).
- `StickToBottom` follows with `requestScrollToItem` (applied by the next measure) instead of
  `scrollToItem`, whose forced remeasure re-entered layout when pinning ran inside a layout pass
  (seen on a tablet).
- `A2aAgent.cardOrNull(timeoutMs)`: listing remote agents no longer blocks a turn on an
  unreachable one (the blocking HTTP connect ignored the coroutine timeout; a physical device
  waited ~16 s per turn on the emulator-only default agent); failures are not retried for a minute.
- Denser, calmer conversation (as the mainstream assistant apps lay it out): replies use the full
  width (no avatar column); reasoning is one quiet line ("Thought for 2s ›") that opens under a
  hairline rule; tool calls, sub-agents, plans and tasks are one-line cards (name, argument or
  activity preview, a quiet status that is coloured only for approval / error / denial);
  smaller source pills and table cells.
- `PromptInput` switches to one row (field + send) when there is too little height for two
  (a phone in landscape with the keyboard up) instead of squashing its toolbar.
- Demo: phones have no bottom navigation bar — Components and Settings open from the chat's
  drawer (Back returns); the top bar is a single-line "Provider ▾" title at 56dp.
- A2UI forms keep what the user entered while they scroll out of sight (sessions live in the
  renderer, not in the lazy list item).
- New artifact `ai-elements-mcp-apps`: an MCP Apps host (2026-01-26). `ui://` views run in a
  sandboxed WebView (per-server origin, CSP from `_meta.ui.csp` as a response header, message-port
  bridge, no file or permission access). The host answers `ui/initialize`, `tools/call` (app-visible
  tools of the view's own server; writes need approval), `resources/read`, `ui/message`,
  `ui/update-model-context`, `ui/open-link` (http/s only) and `ui/request-display-mode` (inline and
  full screen), and sends tool input, result, host context (Material theme as the standard CSS
  variables) and teardown. `McpAppsHost` shows approvals and full screen at the screen's root, and
  views keep running while they scroll away. Checked against a session recorded between the official
  `App` and `AppBridge` SDKs, and end to end on the emulator with a view built on the official SDK.
- MCP: `McpClient(capabilities = …)` and `McpApps.CLIENT_CAPABILITIES`; `McpTool.meta`,
  `uiResourceUri`, `visibility` (app-only tools are hidden from the model); resource and tool results
  keep `_meta` / the raw result; tools with a view add a `DataPart.MCP_APP` part.
- `DataPart.MODEL_CONTEXT`: context for the model on a user turn (inline text for model APIs,
  `RunAgentInput.context` for AG-UI, a `data-model-context` part for the AI SDK).
- The offline mock agent calls a tool the prompt names.
- New artifact `ai-elements-genui`: A2UI v1.0 surfaces rendered natively (`a2uiRenderer`,
  `A2uiSurfaceView`, extensible `A2uiCatalog`; passes the official conformance suite) and
  `JsxPreview`. A2UI rides each transport's binding: AG-UI `a2ui-surface` activities and
  `forwardedProps.a2uiAction`, A2A `application/a2ui+json` parts, AI SDK `data-a2ui` parts.
  The reference server's `hotel` script sends a booking form (validated with the official
  `a2ui-core`); the demo renders it and the round trip runs on the emulator over AG-UI and AI SDK,
  and live over A2A against the server's A2UI concierge (`/concierge`).
- MCP authorization verified live end to end against the official `mcp` SDK OAuth server
  (`server/mcp_auth_server.py`, `LiveMcpOAuthTest`).
- New artifact `ai-elements-chat` (models, `ChatEvent`, `ChatBackend`, `ChatController`; same packages):
  `ai-elements-ui` now depends on it alone (no OkHttp / protocol libraries); `ai-elements-core` builds
  on it. Apps that used backends through `ai-elements-ui` add `ai-elements-core` explicitly.
- `AiElementsTheme` takes a brand `colorScheme`, `typography` and `shapes`.
- Protocol-independent elements: `ToolPart.kind` (`ToolKind.Function` / `Delegation` / `Skill`) and
  `ToolPart.source` replace tool-name checks and `"title · server"` labels in the UI; protocols map
  onto them in `core` (`ToolConventions`, AG-UI `SUBAGENT_*`), on-device tools declare them
  (`AgentTool.kindFor` / `source`). `DataPart.STATE` names shared agent state. Extension points:
  `LocalAiElementsRenderers` (tool / data renderers) and `LocalFileLoader`. `LayeringTest` guards it.
- `Chat(controller)` and `rememberChat(backend)`: a complete chat in one composable; `samples/pure-client`
  and `samples/in-app-agent` as minimal apps (built by CI).
- `ai-elements-bom`; `server/` rebuilt on Pydantic AI 2.51 + Harness 0.36 with MCP and A2A endpoints.

- `ai-elements-acp`: **Agent Client Protocol** on the official ACP Kotlin SDK — coding agents
  (Claude Code, Codex, Gemini CLI, Pydantic AI Harness `run_acp_stdio`, …) as chat providers.
  `AcpAgent.webSocket(url)` (the SDK's WebSocket transport) or `AcpAgent.process(command)` (stdio);
  one ACP session per conversation (resumed with `session/load` when supported); text, reasoning,
  tool calls (diffs as unified diffs), `plan` updates as the Plan element, usage;
  `session/request_permission` through the app's approvals; `session/cancel` on stop; optional
  client file system (`AcpFileSystem`). The reference server serves its agent over ACP with the
  Harness ACP adapter (`acp_agent.py` on stdio, `ws://…/acp`); the demo has an "ACP agent" provider.
- Approvals offer only what the protocol can carry back (`ApprovalAnswers` on
  `ChatEvent.ToolApprovalRequest` / `ToolPart`): AG-UI and the on-device loop take a reason and
  edited arguments, AI SDK a reason, ACP yes / no. Previously AI SDK approvals showed "Edit and
  approve" and dropped the edits.

- Documentation site (`docs/`, Zensical): getting started, every protocol, guides, architecture,
  development and the API reference (Dokka) under `/api`; `tools/build-docs.sh` builds it, CI
  uploads it. Its code comes from `DocsSamples.kt`, compiled with the demo (which caught a wrong
  generative-UI example in the old README). The README is now a short entry point.

- `AskUser`: Pydantic AI Harness's `ask_user_question` on the device (same schema, limits,
  instruction and result). On-device agents ask directly; agent servers get it as an AG-UI frontend
  tool or an AI SDK client-side tool (the reference server declares it with an `ExternalToolset`).
  Questions arrive as standard JSON Schema; `SchemaForm` shows choices with descriptions as a list
  and accepts the user's own answer (a plain string `anyOf` alternative), plus `minItems` / `maxItems`.

- Voice: "Read aloud" on every reply (platform text-to-speech, Markdown read as prose), dictation
  with input level, cancel and done, and `VoiceMode`, a hands-free conversation over any
  `ChatController` (listens, streams the reply aloud sentence by sentence, tap to interrupt, mute,
  pauses for approvals and questions). `Chat` and `PromptInput(onVoiceMode)` open it from an empty
  composer. `ai-elements-ui` declares the speech services' package-visibility `<queries>`.
- Approvals: **always allow** a tool for the rest of the conversation (`ToolDecision.remember`);
  ACP answers with the agent's `allow_always` option.

- Demo settings are two levels deep: a grouped home with each entry's current state, one page per
  entry, editors as dialogs (full screen on phones), side by side on tablets.
- Fixed: `tools/generate-icons.py` reads each symbol's viewport (`auto_awesome` ships with 24, not
  960, so the assistant sparkle was invisible) and refuses paths outside it.

- Speech engines are configurable: `SpeechSettings` / `LocalSpeechSettings` pick the recognition
  service (or on-device recognition, Android 12+), the text-to-speech engine, voice, rate and pitch
  for dictation, "Read aloud" and voice mode; `recognitionServices()` and `SpeechOutputState.engines`
  / `voices` list what the device has. The demo has a Voice settings page with a preview.

- Demo fonts: a serif UI font (the platform serif, Noto Serif CJK / 思源宋体 for Chinese, adds
  nothing to the APK) and a separate code font with previews: match the UI, system monospace, Geist
  Mono, JetBrains Mono, Fira Code (SIL OFL 1.1, bundled variable fonts).

- Images show upright: decoding applies the EXIF orientation of camera photos (`ImageDecoder` on
  Android 9+, `ExifInterface` before), and tapping one opens `ImageViewer`: pinch zoom, pan,
  double-tap zoom and quarter-turn rotation.

- Video and audio in messages: `VideoAttachment` shows the first frame at the recording's upright
  aspect with its duration and plays full screen (`VideoPlayerDialog`, platform player and
  controls); audio files get the `AudioPlayer`. `data:` media is cached to a file
  (`playableUri`). No new dependencies.

- Documents in messages (`DocumentAttachment`): PDFs show their first page and page count and
  open in `PdfViewerDialog` (platform `PdfRenderer`, every page, pinch zoom); Word, Excel,
  PowerPoint and other files open in an app that can show them (`openExternally`, through the
  library's own `AiElementsFileProvider`, `${applicationId}.aielements.files`). No new dependencies.

- Steps with screenshots (like Manus's computer view): a tool call's screenshots (AI SDK `file`
  parts after the output, AG-UI 1.x media parts in `TOOL_CALL_RESULT`, MCP image content, on-device
  `ToolCallContext.file`) show as a strip under the call. `WebBrowser` attaches a viewport
  screenshot after each page-changing call; the reference server has a `browse` tool that returns one.
- Tool categories: `ToolPart.category` / `location` in the ACP `ToolKind` vocabulary, set upstream
  — ACP `kind` + `locations`, the Pydantic AI Harness file-system and shell tools (mapped as the
  Harness ACP presenter does), `AgentTool.categoryFor` / `locationFor` on device (harness
  `FileSystem`, `Shell`, `WebBrowser` declare theirs). The reference server reads a workspace through
  the Harness `FileSystem` capability (read-only).
- The agent's computer: `AgentComputerCard` (live preview under a working reply) and
  `AgentComputerPanel` (each step by its category: screenshot with address bar, `Terminal`, diff,
  file, page; timeline, autoplay, "back to live"), in `AgentComputerScaffold`: a side pane from
  720dp, a bottom sheet below. Replaces `AgentRunPlayback`.
- AG-UI event logs (AG-UI serialization): `AgUiBackend(eventLog = …)` keeps each thread's events
  (`AgUiEventLog.Files` / `InMemory`), timestamps them, links runs with `parentRunId` and records
  the client's input in `RUN_STARTED.input`; `AgUiEventLog.replayOf(message)` replays a reply
  through the same parser at the recorded pace — `Chat(replay = …)` offers "Replay run".

- Terminal output as a terminal shows it: `TerminalText` (in `ai-elements-chat`) interprets the
  ECMA-48 / xterm subset programs write — 16 / 256 / 24-bit colours and backgrounds, bold, dim,
  italic, underline, inverse, strikethrough, `\r` / `\b` redraws, cursor moves and erases, OSC 8
  links. `Terminal` and tool outputs render it (VS Code's dark and light palettes, 1 000-line
  scrollback); on the device `Shell` gives the model the plain text the terminal would show
  (`TERM=dumb` for Android's shell too).
- AG-UI log compaction: `AgUiEventLog.compact`, ported from the reference `compactEvents`;
  `AgUiEventLog.delete` (the demo deletes a conversation's logs with it).
- ACP replay: `AcpBackend.replayOf` reopens the session with `session/load` on a connection of its
  own and plays the reply's turn; replies record their turn in the `acp` metadata. The reference
  server's ACP agent keeps sessions (Harness `InMemorySessionStore`).
- The agent's computer on long runs: a continuous timeline beyond 20 steps, lazy screenshot strips,
  step views capped at 100 000 characters.
- Docs: "Choose your setup" — which artifacts, backend and UI level for each kind of agent, what
  the agent's computer gets from each protocol, and what the library vs. the app decides for
  storing, compacting, replaying and reconnecting.

- Browser screenshots for the model (Pydantic AI Harness browser contract): `WebBrowser`'s
  `screenshot(full_page?)` tool and `screenshotOnNavigate`, PNG up to 5 MB. Tools return content to
  the model with `ToolCallContext.content` (Pydantic AI `ToolReturn.content`); on-device model loops
  (OpenAI Chat / Responses, Anthropic, Gemini, Ollama) send it after the tool results
  (`runToolWithContent`, `ToolResult`). The steps view's screenshots outline the element an action
  targeted, and are drawn at the page's scroll position. The demo's offline agent runs a scripted
  browser session ("Browse a web page").
- `WebBrowser(viewport = BrowserViewport.Desktop)` by default: 1280 × 720 CSS pixels (Playwright's
  default) with Chrome's "Desktop site" user agent; screenshots at CSS-pixel resolution, so image
  coordinates are click coordinates. The step view opens screenshots full screen.
- `AgentComputerScaffold(layout = …)`: `Auto`, `SidePane`, `BottomSheet`, or `Hosted` for apps that
  place `AgentComputerPanel` themselves. The demo hosts it in the extra pane of M3's
  `ListDetailPaneScaffold`, so on tablets it opens on the right beside the chat. Browser actions
  wait for the navigation they start, as Playwright's auto-waiting does; actions that may navigate
  run after their script returns and every script call is time-limited (a page that unloads never
  answers `evaluateJavascript`).

- Component catalog: the demo's Components screen groups every element in ten categories with a
  filter per group, and adds samples for the agent's computer, step views, input-request forms, JSX
  (layout, forms with bindings and actions, choices / slider / date / tabs, data-driven cards,
  streaming), A2UI, attachments, video, PDF, voice mode, the conversation and its empty state.
  `ComponentCatalogScreenshots` renders each sample and `tools/build-component-docs.py` builds the
  docs site's **Components** section from them (picture, purpose, main API, AI Elements name).
- JSX: `<select>` / `<option>` → ChoicePicker, `<Tabs>` / `<Tab title>` → Tabs, JSON array and object
  literals as property values; the Generative UI guide documents every tag, bindings, actions and
  streaming. The offline agent answers "Generative UI (JSX form)" with a JSX booking form.
- A2UI Row: containers without a `weight` (Card, Column, List) share the row instead of the first
  taking it all.

- Run notifications (new artifact `ai-elements-notifications`, optional since it brings the
  notification permissions; `AgentProgress` itself is in `ai-elements-ui`): `AgentProgress.of(chatState)` (thinking, working, writing, waiting for approval
  or input, done, failed; plan, steps, reply) and `AgentRunNotifications`: an Android 16 Live Update
  while the agent runs (`ProgressStyle` with the plan as segments, promoted to the status bar chip
  with a short text, elapsed time, Stop; a plain progress notification before Android 16), "waiting
  for you" with Review (approvals stay in the chat), and "reply ready" / "stopped" at the end. The
  demo keeps runs going in the background with a `dataSync` foreground service and asks for
  notifications in context.

### Changed — agents
- `ai-elements-core` packages by concern: `chat`, `model`, `protocol.aisdk`, `protocol.agui`,
  `provider.*`, `http`, `agent`, `mcp`, `skills`, `auth`, `config` (was one `backend` package).

### Added
- 17 elements to match AI Elements: `Agent`, `ModelSelector`, `Question`, `Persona`, `SpeechInput`,
  `AudioPlayer` (+ `rememberAudioPlayerState`), `Transcription`, `MicSelector`, `VoiceSelector`,
  `Terminal`, `StackTrace`, `TestResults`, `FileTree`, `Commit`, `SchemaDisplay`, `PackageInfo`,
  `EnvironmentVariables`, `Sandbox`, `Snippet`.
- Theming: `AiPalette` (7 generated Material 3 schemes), `AiContrast`, `fontFamily` and
  `codeFontFamily` on `AiElementsTheme`, `LocalCodeFontFamily`.
- OAuth sign-in in core: PKCE loopback and device flows, single-flight refresh, OpenRouter, and
  experimental subscription sign-ins (ChatGPT, xAI, Kimi).
- Localization: English, Simplified Chinese, Traditional Chinese, Japanese.
- `MermaidRenderer` interface; the Compose Canvas renderer moved to the optional
  `ai-elements-mermaid-native` artifact.
- Consumer R8 rules in both libraries; Maven Central publishing.

### Changed
- Packages follow the AI Elements categories: `Persona` → `ui.voice`, `WorkflowCanvas` /
  `CanvasNode` / `agentRunGraph` → `ui.workflow`, `Artifact` / `WebPreview` → `ui.code`.
- `AssistantRow`, `assistantRows`, `AssistantRowItem` are internal (implementation of `Conversation`).
- Overflowing code, terminals and source chips fade at the edge that can still scroll.
- `calculate` returns 10 significant digits (`778516.8889`, not `778516.8888888889`).
- `LocalMermaidRenderer` now holds a `MermaidRenderer` (was an enum).
- Denser chat reading type scale (`AiType`).
- Icons are Material Symbols Rounded, generated as `ImageVector`s per module by
  `tools/generate-icons.py` (`AiIcons`, only the icons in use); the frozen
  `material-icons-extended` dependency is gone. Tools show what they are with one icon everywhere
  (chat, canvas, agent cards): ƒx for functions, a puzzle piece for a provider's (MCP) tools, a book
  for skills.
- Approvals sit inside the tool call (no card in a card) with **Deny** and **Allow**; the rarer
  answers (always allow, edit and approve, deny with a reason) are in a "⋯" menu, so a card never
  shows five buttons (tags unchanged: `approve-always`, `edit-and-approve`, `deny-with-reason`,
  opened by `approval-more`).
- A reply's action row shows copy, read aloud, regenerate and the agent's computer; the run graph
  and "open in / share" are in its "⋯" menu (`message-more`).
- `ChatEmptyState(subtitle)` is optional (`null` hides it).
- Opening a conversation shows its end in the first frame: the list is positioned before that
  frame's layout, and settled Markdown blocks parse in composition (the block a stream is writing
  still parses off the frame), so replies are laid out at their final height instead of filling in
  over the next frames and pushing the list down.
- Performance: `:benchmark` (Macrobenchmark: startup, scrolling a long answer, streaming, switching
  conversations; frame timing with and without the Baseline Profile) and the demo's Baseline
  Profile (`BaselineProfileGenerator`). History rows are announced as selected.
- Demo: one tap opens a conversation from the history drawer. The drawer slid with the expressive
  spring, which settles for ~0.8 s after it looks still, and a tap in that tail stopped the drawer
  instead of reaching the row; the drawer now uses the standard motion (its content keeps the
  expressive one), and opening it puts the keyboard away. `HistoryTest` covers the flow.
- Links in content (citations, sources, Markdown, A2UI, MCP Apps) open in a Custom Tab with the
  theme's colours (`CustomTabsUriHandler`, provided by `AiElementsTheme`; `openLinksInCustomTabs =
  false` keeps the default browser). `ai-elements-ui` depends on `androidx.browser`.
- `ProviderProfile.Presets` holds the public model APIs only (OpenAI, Anthropic, Gemini, OpenRouter)
  and the offline agent; the reference-server, Ollama and local-proxy profiles moved to the demo
  (`DemoPresets`). `ProviderStore(context, presets)` takes an app's own list.
- `ai-elements-acp` and `ai-elements-koog` ship the R8 rule for Ktor's JVM-only debugger probe, so
  minified apps build without extra rules.
- The offline agent (`MockAgentBackend`) answers in the prompt's language (English, Simplified and
  Traditional Chinese, Japanese), as a model would, and no longer echoes the prompt.
- Translations reviewed with one glossary per language: "human in the loop" is 确认与提问 /
  確認與提問 / 承認と質問; agent is 智能体 / 代理 / エージェント throughout; `ai-elements-genui` and
  `ai-elements-mcp-apps` strings are resources (were English literals).
- Demo, after a user-journey review on phone and tablet: new chat is on the chat's top bar (disabled
  on an empty chat) and at the bottom of the history drawer, in the thumb's reach, not a
  top-left FAB; the history has a title and search on top; four task-shaped starter prompts instead
  of eight feature names; the provider sheet shows protocol and model without repeating the name
  or "default"; the token count shows once, under the reply. `UxWalkthroughScreenshots` (opt-in
  `-e ux true -e size phone|tablet`) captures the journey for review.
- Things that belong on one line stay on one line: short inline code, "number unit" pairs,
  the composer's model chip, settings switch rows (no selected tint).

### Fixed
- xAI sign-in used `/oauth/*`; the endpoints are `/oauth2/authorize` and `/oauth2/token` (per its
  OpenID discovery document) — sign-in could not work before.
- `StackTrace`: Python source lines were read as the message; `/usr/lib` frames counted as app code.
- Conversation list preview dropped escaped characters (`1234 \* 5678` → `1234  5678`).
- OAuth on Android 7 (API 24–25): `java.util.Base64` replaced with Kotlin's codec.
- Inline Mermaid/KaTeX snapshots could capture a mid-resize frame (enlarged corner).
- Soft keyboard popping up by itself on tablets (single-pane list-detail).

## 0.2.0
- Initial Material 3 Expressive rebuild: conversation, messages, tools, Markdown/Mermaid/KaTeX,
  8 protocol backends, adaptive layouts.
