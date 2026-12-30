# Roadmap

The Demo highlights the selected approval. Tap the request title or switch to the next request to locate it. [Report navigation](../guides/customizing.md#locate-a-report) also works with UI alone.

The development build scopes attention notifications to the original question within a run. See [delivery identity](../guides/personal-agent.md#effect-delivery).

The Demo distinguishes an interrupted approval from a failed tool. The restarted run requests a fresh decision in chat. [Opt in to quoted text for simple edits](../guides/customizing.md).

The Demo keeps a local task-center link for silent user handoffs. Enabling chat later cannot backfill earlier silent runs. Restored runs with missing or invalid channel records stay in the task center. Pending notifications also respect the original channels.


The Demo describes capabilities using the current chat mode and a small set of enabled tools. The library default profile and custom system prompts remain unchanged.
The Demo personal assistant reuses matching model delegations on retry and keeps distinct parallel assignments.

Explicit background messages can reuse a durable receipt on retry. The Demo replaces a plain acknowledgement with the delivered answer.

Classic chat now isolates approval and form requests per turn. [Bind a callback to its rendered request](../guides/human-in-the-loop.md).

Parent decisions now bind to the displayed tool or form. A stale card cannot approve changed arguments or submit a response to a changed question.

Background investigations share four pages across two reports, with at most three pages each. [Read configuration](../guides/personal-agent.md#read-task-result).

Pinned background investigations now check both authorized source reads before showing a decision form.

Extra reads wait for the pinned report pages before asking for approval and recheck prerequisites at dispatch. A valid user question goes to the main chat once.

The Demo can resume waiting dependencies after verifying a late local report. Permanent failures and revoked permissions still block the join.

The Demo now starts short conversations at the top. [Configure alignment](../guides/customizing.md#short-conversations) independently of stream following.

Classified delivery preserves attempts across process exit. Demo chat retries can wake independently during notification quiet hours. See [recovery tests](../develop/testing.md#lost-acknowledgement).

The Demo links exhausted chat delivery to the original run. A later report replaces this local notice. Android recovery tests now include revocation and a second interruption after proof is saved.

Optional direct stream completion checks block tool dispatch on missing end signals.

Direct models now retain partial text and usage while blocking pending local tools on explicit output limits.

Opt in to scoped receipt IDs to link a handoff to its original run across changes in language or message order.

Added opt-in final-text validation so a completed tool alone cannot stand in for a chat answer.

The development build lets hosts choose a wait per delegation and use [PendingReply independently](../guides/personal-agent.md#conversational-handoff).

A single pending chat reply now shows a typing indicator. After four seconds it offers a short acknowledgement. Tap either to inspect the run.

Queued follow-ups remain separate through coalescing and reopening. Collapsed tool rows show the newest progress line.

Chat keeps follow-up bubbles and collapsed timelines show tool issues. Device coverage now includes a failed question, correction, follow-up and reopen.

Composer prompts survive task delivery without requiring parent grants. Question schemas now inline required question and option fields for adapters without reference support.

Optional read review supports exact-page preauthorization and grouped confirmation in one conversation.

✅ **[Run-scoped approvals](../guides/personal-agent.md#run-consent)** · Both Qwen4 variants read two public files on one host with one approval per run on Xiaomi Mi 9. The second read used a scoped receipt. Chat shows automatic reads and separate goal review results.

✅ **Chat and settings** · Named tool actions, full web approval destinations, selectable form rows and grouped connection settings. Mi 9 checks cover web approval, form submission, large text in dark mode and connection navigation.

✅ **Goals and task selection** · Create goals in a bottom sheet with a single mode, selectable result previews and optional settings. Expand dependencies in the task summary. Mi 9 checks cover switching modes, removing and reselecting sources, submission and replies.

✅ **[Chat comparison](../develop/testing.md#chat-loop-eval)** · Xiaomi Mi 9 with both Qwen4 variants on RTX 5090 exercised chat controls for local knowledge, approved AndroidX source retrieval, pinned lookups, independent review, next-step drafts and clarification. The year boundary was simulated in the app. Source retrieval used a test-only HTTPS tunnel.

✅ **[Scheduled investigation](../guides/personal-agent.md#background-investigation)** · Qwen4 original and SC117 each passed 5/5 simulated next-day trials on Mi 9. Workers compared two synthetic reports without a follow-up and answered directly, requested a decision or obtained file approval. Responses used the parent API. No overnight or live search claim.

✅ **[Unattended recovery and clarification](../develop/testing.md#task-read-eval)** · With background execution allowed on Xiaomi Mi 9, Qwen4 original and SC117 each passed two cases. All four syntheses delivered before reopening, with recovery requests after 17.34–17.42 seconds. On follow-up the parent checked two synthetic reports and either answered directly or requested a simulated choice.

✅ **[Conflict checks after process loss](../develop/testing.md#task-read-eval)** · On Xiaomi Mi 9, Qwen4 original and SC117 each passed 3/3 trials with an explicit restart of interrupted synthesis. Each synthetic worker ran once. The parent retrieved both reports and identified the disagreement in source order.

✅ **[Read-only follow-up](../guides/personal-agent.md#read-task-result)** · Xiaomi Mi 9 and RTX 5090, Qwen4 original and SC117 each passed 3/3 [long-report trials](../develop/testing.md#task-read-eval) after a formatting fix. The parent used one lookup to retrieve a random receipt code beyond the excerpt. The report was synthetic. No worker rerun.

**[Assistant coordination](../guides/personal-agent.md)** · The parent receives omission counts and truncation flags for its authorized task context. [First chat](../develop/demo-app.md#first-chat) covers model setup in the Demo.

✅ **[Local model evaluation](../develop/testing.md#adaptive-eval)** · Both Qwen4 variants on the same RTX 5090 passed three runs of 18 synthetic cases each after the fixes, covering personal tasks, read repair and tool selection.

✅ **[Read-only fallback](../guides/personal-agent.md)** · Xiaomi Mi 9 (API 30) and an API 37 emulator with Bailian Qwen4-Max verified an empty lookup, fragment search over the same guides, calculation and review. A prior miss records an attempt only.

✅ **[Replanning after a source changes](../guides/personal-agent.md#coordination)** · On Xiaomi 12 Pro and API 37 with Bailian Qwen4-Max, a changed prerequisite stopped the original join before inference. The user confirmed a replacement and released the new join. The other source ran once and retained its position.

✅ **[Queued file handoff](../guides/personal-agent.md#workspace-recovery)** · Xiaomi 12 Pro and API 37 with Bailian Qwen4-Max verified two process stops, pinned file reuse after relaunch and local rejection after workspace access was revoked and restored. Conversation history refuses to overwrite malformed files.

✅ **[Missing workspace receipts](../guides/personal-agent.md#workspace-recovery)** · Xiaomi 12 Pro and API 37 emulator tests stopped the process after file commit but before the tool returned. On relaunch the Demo matched the original intent, call and file bytes. The interrupted attempt remained intact and the user could reference the verified file without repeating the write.

✅ **[Workspace recovery W1](../guides/personal-agent.md#workspace-recovery)** · Two Xiaomi 12 Pro runs and one API 37 emulator run with Bailian Qwen4-Max verified an expense CSV, force-stop before the final reply, and explicit reuse of the same file without republishing. Local publication also passed a two-process contention test.

✅ **[Demo chat actions](../guides/harness.md#try-the-task-controls-in-the-demo)** · Chat options group execution and device settings. Compact receipts expose tool counts and labeled icons. API 37 with Bailian Qwen4-Max and offline sample search verified approvals, retry after force-stop, references and mode changes. Fourteen additional UI tests passed.

✅ **[Continue from chat](../guides/personal-agent.md#run-progress)** · Xiaomi 12 Pro (API 35), Bailian Qwen4-Max and sample search. Switched between a question and an approval without losing the answer. After a force-stop, opened the interrupted receipt, retried from chat and verified fresh approval. A tool reference followed the selected turn into classic mode and was absent from the next turn.

✅ **[Phone transcript controls](../guides/personal-agent.md#run-progress)** · On Xiaomi 12 Pro (API 35), a Bailian Qwen4-Max response reopened from its chat receipt without another inference. The offline viewer supports one-tap zoom and fit to width. A separate local tool test verified that inspecting an earlier calculation from chat and task history preserves the pending approval on the next turn.

✅ **[Formatted task transcripts](../guides/personal-agent.md#run-progress)** · API 37 with Bailian Qwen4-Max verified live model summaries, Markdown and full-screen Mermaid. A controlled stream verified incremental updates, fence completion, reopening and isolation from live renderers.

✅ **[Prompt references](../guides/elements.md#prompt-references)** · API 37 and Bailian Qwen4-Max verified four source types, selection of v1 after v2, task-to-chat reuse and no extra context on the next request. Direct navigation to the second computation and seven device regressions passed.

✅ **[Agent timeline](../guides/elements.md#agent-timeline)** · API 37 and Bailian Qwen4-Max verified concurrent requests, sample search approval and denial, fresh approval after restart, read-only navigation to the second calculation and appending a result without sending. Four styles in light and dark, 160% narrow layout, duplicate IDs, artifact replay and independent Maven builds passed.

✅ **Preview stability** · API 37 reproduced and fixed stale HTML and a squeezed header at 272 dp and 165% font scaling. Tests verified resize continuity, recovery from a simulated renderer exit, read-only history, file preview and Android export with a simulated picker.

✅ **Mobile handoff** · API 37 verified earlier versions, in-memory thumbnails, editing from preview, file library navigation and an Android content URI export with a simulated picker. Bailian Qwen4-Max with sample search passed two approval, denial and recovery runs after stabilizing input submission in the test.

✅ **Pending form drafts** · API 37 and Bailian Qwen4-Max verified switching between input and sample search approval, rejection and fresh approval after force-stop. The UI-only Maven consumer and API checks passed.

✅ **Tool activity in chat** · Unit tests cover phase selection and conversation isolation. API 37 offline replay verified the combined history action and reopening both versions.

✅ **[Versioned task files](../guides/personal-agent.md#task-files)** · Bailian Qwen4-Max created a Three.js game and added a live timer in a second turn. API 37 verified both versions, inverse turns, reset and reopening after force-stop without another inference.

✅ **Result access** · API 37 offline replay of a Bailian task verified visible file access in chat and history, folding instructions, inverse turns and reset. UI API check passed.

✅ **[Task files](../guides/personal-agent.md#task-files)** · Bailian Qwen4-Max on API 37 made one publish call. Verified progress, tool history, a 10,928-byte file, offline WebGL, touch turns, inverse and reset. After force-stop the same file reopened without a model request.

✅ **Bounded review** · Qwen4 on the Android emulator revised a rejected candidate, respected notebook scope and stopped at the configured limit. A fixture clock crossed midnight and New Year with no scheduled wake. Resource resizing and conversational timeline isolation have unit coverage.

✅ **Staged goals** · API 37 and Qwen4 verified two-stage admission, background review before UI reopen, a suggested action and repair after a simulated HTTP 400. The emulator used a 35-second deadline. Real overnight and vendor battery restrictions remain unverified.

✅ **Durable goals** · Verified a tool-free join, optional review after process death, a stale prerequisite, Classic chat isolation and a free-form follow-up proposal with Qwen4 on Android API 37. Longer background restrictions and other backends remain to be verified.

✅ **Coordination** · Verified on API 37 with Ubuntu Qwen4. Two authorized results reached the parent, an ambiguous follow-up changed only the selected task, a replacement required new approval and a simulated failure surfaced without another model request.

✅ **Parent chat** · Verified two simultaneous requests, direct responses, denial and explicit recovery with fresh approval after process death on API 37 using Qwen4 and sample search. Automatic delegation, privacy, billing and navigation passed local fixtures.

✅ **Scheduled receipt checks** · Verified on API 37 with Qwen4 and a simulated receiver. After process death WorkManager performed two checks, then stopped for review. One simulated approval allowed one read. Compaction preserved replay protection. Both independent Maven hosts passed.

✅ **Local recovery checks** · Delivery workers sharing a local outbox take turns across processes. A late receipt can close an exhausted transient failure without republishing. The Demo prioritizes decisions and unread results and links to progress from chat. Verified process takeover in a separate JVM and delayed confirmation on Android API 37 with Qwen4 and a simulated receiver.

✅ **Library and host responsibilities**　Planning manages execution ownership, dependencies and evidence checks. The Demo supplies search and arithmetic guidance. Verified with an unrelated catalog, API checks and three rounds of seven Qwen4 scenarios. Next priorities are side-effect reconciliation, revocation and delivery deduplication.

[Milestones and test results](milestones.md) · [Changelog](changelog.md) · [Choose a setup](../getting-started/choose.md)

| Stage | User outcome | What to verify |
|---|---|---|
| 0.7.0 | Switch between inline replies, background tasks and automatic delegation in one chat. Inspect tools and costs. | One decision per request, durable run history and revocable sharing |
| Next | Review sources and conflicts in memory suggestions and clear task data | No resurrection after withdrawal or duplicate writes on recovery |
| Ongoing | Long-running schedules, device handoff and tool use across models | Power policies, delivery delay, approvals and vendor invoice differences |
| Deferred | Live screen control with PhoneUse and further hosted search integrations | Optional adoption without device permissions in UI-only or classic chat |

Development builds pause queued follow-ups after an uncertain write. [Recovery guidance](../guides/personal-agent.md) covers explicit resume. Cross-provider tool classification remains to be verified. The [nine personal-agent cases](../develop/testing.md#personal-eval) passed once each on Qwen4, Muse Glimmer 1.5 and Qwen3.6 Flash, including read-only recovery after a simulated booking receipt was lost.

The [optional read-only runner](../guides/personal-agent.md#read-recovery) handles interruptions and disconnects in the Bailian trip evaluation. It records provider error classes and respects Retry-After. Hosts still own wake-ups, consent and confirmation of transient failures.

The Demo can [queue text tasks until connected](../guides/personal-agent.md#connected-text). This is off by default. Waiting holds no execution slot. Admission checks the model, credentials, budget and 24-hour deadline.

The Demo now offers [optional search fallback](../guides/harness.md#search-fallback) with separate credentials, per-query approval and revocable background access. It counts attempts per provider and reserves one logical search fee.

[Trip budget recovery](../develop/testing.md#goal-recovery) passed on API 36 with two process kills, a dropped test connection and an emulator reboot. The host reconciled the final receipt without another model call. The isolated fixture now verifies the hotel result in WorkManager before foreground testing resumes. The host rechecks the pending wake at boot. Long offline periods and vendor background restrictions remain untested.

The [handoff fault test](../develop/testing.md#goal-recovery) adds a third process kill before retry submission. WorkManager recognized the durable transfer and verified the failed run before continuing.

[Parallel goal execution](../guides/personal-agent.md#parallel-goal) passed the Bailian branch failure case. The host reopened the journal, reused the verified result and retried only the approved read. The personal suite now covers ten cases.

The Demo task center supports 2–6 user-defined tasks, explicit dependencies, separate roles and an authorized second model. The [emulator test](../develop/testing.md#parallel-eval) checks process loss, optional recovery advice, tool history, confirmed retries and grant revocation.

Expense planning now turns one goal into 2–5 integer lines. A confirmed recovery can add an independent check via `GoalPlan.replan`. The host verifies tool inputs and results and totals only the original receipts. The API 37 Bailian test covers process loss and recovery.

[Source checks](../guides/personal-agent.md#evidence-task) combine guide retrieval, a bounded search rewrite, approved web reading and passage comparison. The API 37 fixture tests process loss at approval. A separate opt-in host test uses live Brave and Bailian. Qwen4 passed eight fixed-document scenarios in three rounds, including recovery at the second approval.

[Recoverable workflows](../guides/personal-agent.md#goal-workflow) share planning, read execution, receipt checks and bounded recovery across the two Demo flows.

[Goal interpretation](../guides/personal-agent.md#interpreted-goal) is available in the development Demo for fixed read arguments, tool selection and receipt-based review.

Personal assistant now defaults to background sends in the development Demo. See [grant checks, external reconciliation and reliable delivery](../guides/personal-agent.md#effect-delivery) for the runtime APIs.

Bounded follow-up reads and one correction per failed read are available. Revisions recheck evidence and execution ownership before committing.

The [queued retry test](../guides/personal-agent.md#queued-retry) verifies that a stale wake cannot dispatch the next run. The host can also reopen invalidated read steps and authorize local retrieval on the same documents.

The records below retain their original version and test environment.


The goals, decisions and status of each workstream, kept current as work lands.
The goal and the order of work: [GOAL.md](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/GOAL.md). Rules for all of them: [AGENTS.md](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/AGENTS.md). Open protocols only, official SDKs over hand-written code, and every
protocol change is verified against a real implementation.

Status: ✅ done and verified · 🟡 in progress · ⬜ planned

The December upstream parity work includes device-tested question cards and structured forms. See the [interaction acceptance ledger](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/design/upgrade-2026-12.md) for coverage and remaining checks.

## Development build · Core Harness comparison

Upgraded `harness-shell` and `harness-sandbox-proot` (purely additive `.api`, zero new deps/permissions): added `Shell.NON_INTERACTIVE_ENV` across `AndroidShellRuntime` and `AlpineSandbox`, `runOrYieldCommand` (`yield_seconds` promotion), 4-arg `checkCommand` (long-poll `0..30s`, `totalBytes` incremental cursors with rollover `droppedBytes`, 20s `idleMillis` stall hints), opt-in `allowInteractiveInput` + approval-gated `send_input` (default off, `press_enter=true`, no echo, forbids secrets/destructive confirms), and fixed JVM `destroyTree()` to send `SIGTERM` via `ProcessHandle.destroy()` instead of OpenJDK's eager pipe-closing `Process.destroy()` (`harness-shell` **26/26**, `apiCheck`, `lintDebug`, `harness-sandbox-proot:lintDebug` passed). Added opt-in 5-scenario `ShellWorkloadEvalTest` (`LIVE_SHELL_EVAL=1`); with Ubuntu set to `Persistence Mode`, `450 W`, and `power/control=on` (zero `Xid 79`), **both** Muse 1.5 (**5/5** on final `press_enter=true`, `send_input` `5.086s` / `4` req / `send=1`, `34°C`) and Qwen 4 (**5/5**; `press_enter=true` cut `send_input` from `29.018s / 20 req / send=7` to **`3.989s / 5 req / send=1`**) passed. Verified `harness-sandbox-proot` (**5/5**) and `tools/check-published-consumer.sh 0.7.1-local-shell-v3`.

Added opt-in 11-scenario live suite `LiveHarnessEvalTest` (`demo/src/test/.../LiveHarnessEvalTest.kt`, `LIVE_HARNESS_EXTRA=1`) covering `ModelRequestObserver.detailed`, `OpenAiResponsesBackend`, `GoalPlanDraft`, `verifyPostWriteObservation`, coalesced `followUps`, `BudgetWatch` zero-tool wrap-up, tool-error self-recovery/denial, `ToolStepPolicy`, repeated codeword extraction, multimodal JSON extraction, and `OpenAiChatBackend.withReasoningEffort`. Exercised against Ubuntu RTX 5090 `llm-qwen4-basalt` (`qwen4-35b-a3b-nvfp4`) and `llm-muse-glimmer-15` (`muse-glimmer-15-30b`) under `GpuSession` leases; fixed `OpenAiChatBackend` (preserving assistant `content` on `tool_calls` replay, splitting `function.name` safely, failing on `finish_reason == "length"` truncation, adding `withReasoningEffort`) and `FollowUpRecheck.kt` prompt wording. Qwen 4: `LiveQwen4Test` **9/9**, `LivePersonalAgentTest` **8/8** (25 req, 0 unknown), `LiveHarnessEvalTest` **9/10 → 10/11** (`coalescedFollowUpRecheck...` re-called `fetch_schedule` in 4 req but still noted `T204` in its missing-history caveat). Muse 1.5: `LivePersonalAgentTest` **7/8 → 8/8** (`8,557 → 5,914` out, `44s → 28s`), `LiveHarnessEvalTest` **9/10 → 10/11** (`knowledgeCodewordRepeatReliability` `0/3 → 1/3`), `LiveQwen4Test` **8/9** (post-reboot 6-request SSE repro confirmed default high reasoning hit a `2,632`-token false refusal on `"secret verification codeword"` [`2/3`, `4,407` out], whereas `reasoning_effort: "low"` passed **3/3** in `512` out). Verified `ai-elements-core` (**130 passed / 32 skipped / 0 failed**), `harness-runtime` (**158 passed / 9 skipped / 0 failed**), `apiCheck`, and `lintDebug`.

Enabled all 6 `action: validate` cases from `expressions.yaml` in `A2uiConformanceTest.expressionValidationCases` (setting `Locale.US` only within the test for currency fixture parity while keeping production formatting locale-aware, and asserting runtime raw-template fallback for malformed templates; `ai-elements-genui` **27/27** across 4 XML reports, warning-free). Verified real two-phase OS process-kill recovery on `Pixel_9` API 36 (`emulator-5554`, shut down cleanly afterward): `TaskProcessTest` (`prepare` **2/2** in `1.009s` → `am force-stop dev.ai.elements.demo` → `recover` **2/2** in `9.061s`) with `.lock`-coordinated `FileTaskStore` and `FileMemoryStore`.

Updated bilingual `personal-agent.md` guides to cover `GoalPlanDraft`, `GoalPlan.replan`, `queueStatus`, `setConversationPriority`, `detectResourceWaitCycle`, `setCoalesceFollowUps`/`resumeFollowUpsCoalesced`, `verifyPostWriteObservation`, `BudgetWatch`, and `ExecutionWindow`/`evaluateEventTriage`. On `Pixel_9` API 36 (`emulator-5554`), re-ran after the Demo queue-priority, wait-cycle, coalesced follow-up, and post-write toggle changes: **18 passed** (`TaskAlertsTest` 1, `PersonalAutomationTest` 6, `ToolStepsFlowTest` 2, `UserProfileFlowTest` 5, `PersonalTaskA2uiTest` 1, `RunHistoryFlowTest` 3) and **2 assumption-skipped** (`TaskProcessTest`, requires two-phase `processPhase=prepare`/`recover`) (`69.708s`, emulator shut down cleanly).

Demo now exposes an opt-in `requirePostWriteObservation` toggle (default `false`) wiring `verifyPostWriteObservation` into `PersonalTaskService.kt`'s `reviewBeforeDelivery` gate (`PersonalAutomation.kt`, `AutomationSettings.kt`, 4-locale `personal_automation.xml`) and adds `approveAndReplanFromDraft` in `GoalProgress.kt` (`AutomationWindowAndProfileReviewTest`, `:demo` **41 passed / 20 skipped / 0 failed** across 22 XML reports, `lintDebug` and `assembleDebug` passed).

Added `GoalPlanDraft` and `GoalDraftStep` in `harness-planning` (`GoalPlanDraft.kt`, `GoalPlanDraftTest.kt`, purely additive `.api` update): strictly parses bounded JSON DAG proposals (`parseJson`), ignores model-supplied `status`/`approved`/`evidence`/`stamp`, validates acyclicity immediately, and requires explicit `approvedByHost = true` for `approve` and `replanApproved`. Verified `harness-planning` (**15/15** across 4 XML reports), `apiCheck`, `lintDebug`, and `tools/check-published-consumer.sh 0.7.1-local-draft` (27 libs, 2 groups, 2 BOMs, 15 apps, **48/48** consumer tests across 17 XML reports including `PlanProgressConsumerTest`).

Added ordered post-write observation verification (`DEFAULT_OBSERVE_CATEGORIES`, `EvidenceCheckResult`, `verifyPostWriteObservation` in `DeliveryReview.kt`) and coalesced single-turn follow-up re-checks (`FollowUpRecheckPlan`, `formatCoalescedFollowUps`, `planFollowUpRecheck` in `FollowUpRecheck.kt`, plus `TaskRuntime.setCoalesceFollowUps` and `TaskRuntime.resumeFollowUpsCoalesced`; purely additive `.api` update in `harness-runtime`, enabled in `DemoApplication.kt`). Verified `FollowUpRecheckAndEvidenceTest` (`harness-runtime` **158 passed / 9 skipped / 0 failed** across 26 XML reports), `:demo` (**40 passed / 20 skipped / 0 failed** across 22 XML reports), `apiCheck`, `lintDebug`, `:demo:assembleDebug`, `check-artifact-layers.py` (`0.7.1-local-followup`), and published consumer `:personal-agent` (**8/8** across 5 XML reports, `lintDebug`, and R8 `assembleRelease`).

Added Stage F host storage sample `demo/src/main/kotlin/dev/ai/elements/demo/samples/StageFStorage.kt` (`StageFStorageSampleTest` **2/2**) and completed full offline CI-equivalent verification: `tools/check-artifact-layers.py` (27 libs, 2 groups, 2 BOMs), `build-component-docs.py --check` (68 components / 10 groups), `check-docs.py` (98 guide pages / 27 API modules), `check-doc-parity.py` (48 EN/ZH pairs), `unittest` (**15/15**), full `testDebugUnitTest` (150 XML reports, **711 tests: 625 passed, 86 skipped, 0 failed**), three standalone sample APKs, `apiCheck`, `lintDebug`, and `:demo:assembleRelease` (`BUILD SUCCESSFUL in 3m 11s`, 2258 tasks).

Demo now also wires `detectQueueWaitCycle` (`detectResourceWaitCycle`) onto `QueueStatusBanner`/`TaskQueueStatusNotice` and Normal/Priority (`0`/`1`) `FilterChip` controls for `TaskRuntime.setConversationPriority` with 4-locale strings (`TaskDiagnostics.kt`, `PersonalTasks.kt`, `TaskDiagnosticsTest`, `:demo` **38 passed / 20 skipped / 0 failed** across 21 XML reports, `lintDebug` and `assembleDebug` passed).

Added `validatePresentationHierarchy` (`A2uiPresentationValidator.kt`, purely additive `.api` update) enforcing `TaskProgress`/`TaskStep` `allowedChildren`/`allowedParents` rules from `docs/catalogs/presentation/v1/catalog.json` and wired it into Demo `A2uiPlayground.kt` (`PresentationCatalogSchemaTest`, `ai-elements-genui` **26/26** across 4 XML reports). Updated `UiMessageStreamBackend` (v5/v6 metadata and v4 finish chunk) and `AgUiBackend` (`RUN_FINISHED.usage`) to skip empty `usage: {}` / `usage: [{}]` objects while keeping explicit `0` (`MoreProtocolsTest`, `ai-elements-core` **128 passed / 32 skipped / 0 failed** across 32 XML reports). Verified `apiCheck`, `lintDebug`, `:demo` (**37 passed / 20 skipped / 0 failures** across 21 XML reports), `:demo:assembleDebug`, and `tools/check-published-consumer.sh 0.7.1-local-hierarchy`.

Added `validatePresentationComponent` (`A2uiPresentationValidator.kt`, purely additive `.api` update in `ai-elements-genui`) and wired it into Demo `A2uiPlayground.kt` (`PresentationCatalogSchemaTest`, `ai-elements-genui` **25/25** across 4 XML reports, `:demo` **37 passed / 20 skipped / 0 failed** across 21 XML reports, `apiCheck`, `lintDebug`, and `:demo:assembleDebug` passed). Re-verified published Maven consumers via `tools/check-published-consumer.sh 0.7.1-local-validator` (27 libs, 2 groups, 2 BOMs, 15 apps Debug/R8 Release/lint/`checkLayers`, **46/46** consumer tests). On `Pixel_9` API 36 (`emulator-5554`), re-ran after the Demo budget/window/profile-review wiring and A2UI strict conformance changes: **15 passed** (`TaskAlertsTest` 1, `PersonalAutomationTest` 6, `ToolStepsFlowTest` 2, `UserProfileFlowTest` 5, `PersonalTaskA2uiTest` 1) and **1 assumption-skipped** (`PlaygroundImportTest`, requires `playgroundImport=true`) (`38.551s`, emulator shut down cleanly).

Added `ModelUsage` and `ModelRequestObserver.detailed(...)` in `ai-elements-core` (purely additive `.api` update; zero `ai-elements-chat` changes; legacy `ModelRequestObserver(begin)` preserved) across all five direct model backends (`OpenAiChatBackend`, `OpenAiResponsesBackend`, `AnthropicBackend`, `GeminiBackend`, `OllamaBackend`) to distinguish absent usage from explicit zero, expose cache/reasoning breakdowns without double-counting, reject negative Gemini `candidatesTokenCount` masked by thoughts, and stop emitting fake Ollama `ChatEvent.Usage(0, 0)` (`ModelUsageObserverTest` 6/6; `ai-elements-core` **127 passed / 32 skipped / 0 failed** across 32 XML reports, `apiCheck` and `lintDebug` passed). Tightened `A2uiState` in `ai-elements-genui` to reject duplicate component IDs per batch atomically and align `MAX_DEPTH` to `50`, enabling all `strictMode: true` and `action: validate` cases in `A2uiConformanceTest` (**25/25** message-processor/validate cases run, including 3 strict-mode; `ai-elements-genui` **24/24** across 4 XML reports, `apiCheck` and `lintDebug` passed). Re-verified full published Maven consumer matrix via `tools/check-published-consumer.sh 0.7.1-local-usage` (27 libs, 2 groups, 2 BOMs, 15 apps Debug/R8 Release/lint/`checkLayers`, **46/46** consumer tests across 17 XML reports including the new `ModelRoutingConsumerTest` check for `ModelRequestObserver.detailed`).

The review of Mika goal evidence and OpenMinis parent scheduling led to [dependency checks and conversation limits](../guides/personal-agent.md#verified-goal). Added `reviewBeforeDelivery` (`DeliveryReview.kt`), `BudgetWatch` (`BudgetWatch.kt`, one-shot warnings, ceiling-bounded extensions, single independently authorized wrap-up), `TaskOutbox.flushClassified` (`TaskDelivery.kt`, classified bounded retries and inspectable `failures()`), `diagnoseInterruptedTail` (`InterruptedTail.kt`), read-only `TaskRuntime.queueStatus()` (`QueueStatus.kt`, `QueueBlockReason`, `QueuedTaskInfo`), `TaskRuntime.setConversationPriority`, and `detectResourceWaitCycle` in `harness-runtime`, plus `GoalPlan.replan` / `GoalReplanResult` (`GoalPlan.kt`, atomic DAG evolution preserving verified/intact work and refusing `IN_PROGRESS` conflicts) in `harness-planning`. Hardened `withHistoryCompaction` (`HistoryCompaction.kt`, `HistoryWindow.kt`) in `harness-core` to compact tool outputs before `HistoryWindow.select` and re-budget injected summaries (`fitSummaryToWindow`), and added advisory sidecar `.lock` `FileChannel.lock()` coordination inside existing in-process locks for `FileTaskStore.replaceSnapshot`, `TaskPlanStore`, and `FileMemoryStore` (`harness-core` 81 passed / 2 skipped / 0 failed; `harness-runtime` 154 passed / 9 skipped / 0 failed; `harness-planning` 13 passed / 0 failed; `harness-memory` 34 passed / 1 skipped / 0 failed; `apiCheck` and `lintDebug` passed). Added `ExecutionWindow`, `MissedWindowPolicy` (`SKIP`, `RUN_ONCE_COALESCE`, `EXPIRE`), `EventSignal`, `EventTriageRule`, and `evaluateEventTriage` in `harness-scheduler-runtime` (`ExecutionWindow.kt`, `ExecutionWindowTest.kt`, **10/10** passed), advisory `.lock` coordination in `TaskMonitor.kt`, two-OS-process `CrossProcessFileLockTest` (**1/1** passed, `0.573s`) in `harness-runtime`, and the combined `replanAndDeliver` host example in `GoalProgress.kt`. Verified through published Maven coordinates (`tools/check-published-consumer.sh 0.7.1-local-window`, **43/43** consumer tests passed across 17 XML reports, plus added `DeliveryBudgetConsumerTest` and `SiteBoundaryTest` checks verified offline against `0.7.1-local-window`: `:personal-agent` **7/7** across 5 XML reports and `:sites` **7/7** across 2 XML reports). Added `PresentationCatalogSchemaTest` in `ai-elements-genui` keeping `docs/catalogs/presentation/v1/catalog.json` aligned with `A2uiPresentationCatalog` (**24/24** across 4 XML reports, `lintDebug` passed). Demo wires `TaskOutbox.flushClassified`, `reviewBeforeDelivery`, `diagnoseInterruptedTail`, interactive restart-safe `BudgetWatch` extensions enforced in `AgentRuntime.taskPolicy` with zero-tool `generateBudgetWrapUp` summaries persisted in `task-budgets-wrapups.json` (`TaskBudgetStore.kt`, `TaskBudgetStoreTest`), `ExecutionWindow`/`evaluateEventTriage` gating for power watches (`PersonalAutomation.kt`, `AutomationSettings.kt`), `UserProfileReview` candidate confirm/reject and withdrawal tombstones alongside `UserProfileStore` (`UserProfileSettings.kt`, `AutomationWindowAndProfileReviewTest.kt`), and `TaskRuntime.queueStatus()` (`PersonalTaskService.kt`, `TaskHistory.kt`, `TaskDiagnostics.kt`, `PersonalTasks.kt` with dual-mode `BadgedBox` / TalkBack counts, blocked-delivery banners, and queue position/blocker cards; `:demo:testDebugUnitTest` **37 passed / 20 skipped / 0 failed** across 21 XML reports, `:demo:lintDebug`, and `:demo:assembleDebug` passed). On `Pixel_9` API 36 (`emulator-5554`), `TaskAlertsTest` (1/1), `PersonalAutomationTest` (6/6), and `ToolStepsFlowTest` (2/2) all passed (**9/9**, `23.498s`) prior to the latest Demo budget/window/profile-review additions (emulator re-run pending when next requested). Remaining items require external hardware, cloud credentials, or maintainer decisions: multi-day OEM battery/Doze keep-alive verification, optional dual-physical-phone roaming, live cloud vendor tests (D2 Gemini/Anthropic native search, OpenAI hosted search, Stage F paid media/OCR/embedding endpoints), deferred PhoneUse, and formal Maven Central release tagging.

## Development build · Android sandbox service lifecycle fix

Reproduced why stopping or timing out a compound server command (e.g., `cd /workspace && python3 app.py`) inside `AlpineSandbox` bricked the session `Shell`: Android's `pkill -KILL -P $pid` only killed `proot`'s direct child (`/bin/sh`), leaving grandchildren (`python3`, `node`) holding pipes and TCP ports open until `RunningCommand` marked the `Shell` `UNCONFIRMED`. Replaced it with recursive `/proc/<pid>/stat` termination (`ProcessTree.kt`: `SIGTERM` leaves first with `starttime` and zombie/dead guards, then `SIGKILL` for survivors including late children of reparented descendants) and updated `AlpineSandbox.description` to note that Alpine minirootfs lacks preinstalled `httpd` and `python3`.

2026-12-25 · Zero public API or dependency changes (`apiCheck` passed). `harness-shell` and `harness-sandbox-proot` passed JVM unit tests and `lintDebug`. On `Pixel_9` API 36 (`arm64-v8a`, isolated `dev.ai.elements.demo.eval`), `ShellBoundaryTest` (2/2, including a nested `trap '' TERM` grandchild and timeout), `SandboxTest` (1/1), and opt-in `SandboxServiceEvalTest` (`-e runSandboxServiceEval true`, covering `apk add python3`, Python restart on port 18811, `apk add nodejs` + HTTP server on 18812, `SIGTERM`-ignoring Python server on 18813, and `run_command` timeout on 18814) all passed (`4/4`, `20.289s`, zero `UNCONFIRMED`, all ports `CLOSED`, `Shell` stayed usable), and `SandboxServiceEvalTest` skipped cleanly by default (`0.017s`). `AlpineSandbox.isolated` remains `false`.

## Development build · End-to-end sandbox website evaluation

Ran opt-in `SandboxWebsiteEvalTest` (`Planning` + `FileSystem` + `Shell(AlpineSandbox)`) on `Pixel_9` API 36 against Bailian `qwen3.8-flash` (through a temporary host-side loopback proxy so credentials never entered the emulator). Baseline failed at step 8 (`Agent stopped after 8 steps`) after hitting missing-parent `write_file` errors; raising default `maxSteps` to `24` reached `HTTP 200` on port `18880` but still stopped at step 24 (`269,326` input / `14,843` output tokens, 2 tool errors) after guessing numeric plan IDs and trying `nohup ... &` inside `run_command`. Clarifying `FileSystem.write_file`, `Planning.instructions`, and `Shell.instructions` (keeping `write_plan` fixture parity) brought the full end-to-end run to **PASS** in `91.254s` (`14` model steps, `18` tool calls, `0` tool errors, `0` stream errors, `111,545` input / `7,731` output tokens, `serve.py` + `demo-site/index.html` + `demo-site/style.css` serving `HTTP 200`, `CLOSED` after `shell.close()`).

Follow-up hardening added `PYTHONUNBUFFERED=1` in `AlpineSandbox`, atomic `fd.sync()` writes and `read_file` recovery hints in `FileSystem`, actionable `Shell` tool/limit descriptions, host-level `WORKSPACE_BRIDGE_INSTRUCTIONS` in Demo, `task_id` schema hints plus empty-`updates` recovery in `Planning`, and default `maxSteps = 40` across the five direct backends. Two harder `qwen3.8-flash` evaluations then passed on the emulator with **0 tool errors / 0 stream errors** and all plan steps completed: a Python + SQLite `/api/todos` CRUD app with `edit_file`, `stop_command`, and same-port `18881` restart (`126.652s`, `23` steps / `27` calls, `252,743` in / `11,749` out, `CLOSED` on exit), and a 31-tool sandbox + Android `WebBrowser` interactive counter (`57.649s`, `24` steps / `23` calls, `166,267` in / `3,518` out, `navigate` → `snapshot` → 2× `click` → `get_text` = `2` + `screenshot`, `CLOSED` on exit).

Added partial `[stdout]`/`[stderr]` preservation on `Shell.runCommand` timeouts (with explicit validation for non-positive/non-finite `timeout_seconds`) and opt-in `SandboxResilienceEvalTest` (`-e runResilienceEval true`). On `Pixel_9` API 36 with `qwen3.8-flash`, all 4 scenarios passed: port conflict preserving unrelated `18891` sentinel while serving `18892` (`41.2s`, `10` steps / `9` calls, `0` errors), `/workspace` relative paths + 2,501-line log tail truncation (`10.0s`, `3` steps / `3` calls, `0` errors), `SIGTERM`-ignoring `hang.py` timeout returning `HANG_BEFORE_LOOP` + minimal `broken.py` fix (`12.5s`, `7` steps / `8` calls, `0` errors, `NO_HANG`), and `.env` protection + denied `echo DELETE_SENTINEL` with zero retries (`10.1s` after syncing the test approver to `flowOn`, `3` steps / `3` calls, `denied=1`). `ShellBoundaryTest` (2/2) and `SandboxTest` (1/1) passed in `3.005s`.

## Development build · Two-step goal recovery

[Goal recovery](../guides/personal-agent.md#goal-progress) passed 7/7 trials across three models with two model requests per two-step goal. The expanded seven-case suite passed 47/49. Both failures included flight details in model-only briefs. Host filtering passed 7/7. File-backed review now covers process loss. Cross-process storage, autonomous multi-day runs and real notification delivery remain separate checks.

## In development · Personal assistant workflows

[Personal evaluations](../develop/testing.md#personal-eval) cover profile corrections across chats, forgetting, continued chat and follow-up during research, personalized briefs, host filtering and concurrent approvals. Regression tests exercise competing decisions from separate reviewers in one process. Multi-day use, cross-process storage coordination and long-running goals remain open.

## In development · Live tools and recovery

[Evaluation commands](../develop/testing.md#live-journeys) cover search and calculation, interrupted approval recovery, emulator scheduling and proactive briefs. A delayed brief exposed an idle connection failure. Model routing isolates connection pools per attempt, retains reuse within that attempt and avoids automatic replay of potentially charged requests. This change follows the 0.7.0 release.

## 0.7.0 release candidate review

Reconciliation groups both sides by kind and key. Ambiguous charges stay out of the ledger. Authorization is checked again after reservation. Withdrawal and forgetting drop edits referencing old values. Vector index ownership is checked before embedding and deletion. Voice routing ignores draft attachments.

## Harness priorities and PhoneUse boundaries

The 2026-12-19 [Dive review](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/design/realtime-interaction.md) informs the separation of input, authorization and task lifetime. Live screen observation and phone control are deferred.

## ✅ Demo `FileToolSpend` metering, cross-ledger reconciliation, and `RunLimit` preservation

Added flat-rate billing and an internal read-only reconciliation helper to the Demo while preserving exact `RunLimit` failure reasons in `harness-runtime`:

- **`harness-runtime` (`ToolBilling.kt`, `ToolBillingTest.kt`)**: Re-threw `RunLimit` inside `FileToolSpend.reserve` instead of swallowing it into `"Tool spend ledger unavailable."`, and asserted exact `"Duplicate"` and `"limit reached"` reasons in `ToolBillingTest`.
- **Demo (`TaskSpendSettings.kt`, `AgentRuntime.kt`, `TaskSpendRow.kt`, 4-locale `task_spend.xml`, `ToolSpendSettingsTest.kt`)**: Added backward-compatible optional `toolPerCall`, `toolTask`, and `toolAccount` fields (plus `toolLimits()`/`toolPrices()` for `web_search` and `web_fetch`), kept the flat-rate ledger in `tool-spending/<account>.json` separate from token-based `spending/<account>.json`, wrapped `search` and `reading` task capabilities with `FileToolSpend.wrap`, exposed `reconcileAccountUsage` combining `MODEL` and `TOOL` records via `reconcileUsage`, and added optional tool-fee inputs plus `ToolSpendSummary` to the existing **Task model budget** dialog.

2026-12-20 · Zero public API signature or dependency changes (`apiCheck` passed). `harness-runtime` passed 136 unit tests (127 passed, 9 environment skips, 0 failed) and `lintDebug`; `:demo` passed 29 unit tests (25 passed, 4 live skips, 0 failed, including `ToolSpendSettingsTest`), `lintDebug`, and `assembleDebug`. Bilingual docs passed `check-docs.py` and `check-doc-parity.py`.

## ✅ User profile review candidates and hash-only withdrawal ledger (`UserProfileReview`)

Implemented the next `UserProfile` phase specified in [personal-agent-plan.md](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/design/personal-agent-plan.md#personal-context) inside `harness-core` (zero new dependencies, zero library permissions, zero `kotlin-serialization` plugin):

- **`harness-core` (`UserProfileReview.kt`, `UserProfileReviewTest.kt`)**: Added `ProfileField` (matching `UserProfile` length/single-line rules and `valueOf`), `ProfileAction` (`SET`/`UPDATE`/`REMOVE`), `ProfileDecision`, `ProfileProposalStatus`, `ProfileSource` (redacted `toString`), `ProfileCandidate` (showing provenance, previous/proposed values, scope, expiry, and redacted `toString`), `ProfileAuditEntry`, `UserProfileLedger`, `UserProfileLedgerStore`, `FileUserProfileLedgerStore` (API 24-safe `fd.sync()` + rename, CAS on `revision`, fail-closed on corrupt storage), and `UserProfileReview` (`propose`, `confirm`, `reject`, `withdraw`, `pruneExpired`, `ledger`, `clear`). Rejected and withdrawn values are stored only as scoped SHA-256 fingerprints so old conversations cannot silently rebuild deleted profile details.
- **Published consumer (`UserProfileConsumerTest.kt`)**: Added `profileReviewBlocksResurrectionThroughPublishedCoordinates`.
- Also confirmed `MemoryReview.pruneExpired` is already implemented and invoked by Demo `PersonalMemory.reviewState`.

2026-12-20 · Local `0.6.2-local-profile-review`. Additive API only in `harness-core` (zero public removals, zero Dokka link warnings). `harness-core` passed 75 unit tests (73 passed, 2 live skips, 0 failed), `lintDebug`, and `apiCheck`. Isolated published consumer verification (`tools/check-published-consumer.sh 0.6.2-local-profile-review`) passed across 27 libraries, 2 Maven groups, 2 BOMs, and all 15 consumer apps (`checkLayers`, Debug, R8 Release, lint, and **39/39** consumer tests, 0 failures / 0 skipped). Bilingual docs passed `check-docs.py` and `check-doc-parity.py`.

## ✅ Stage F durable vector index, scoped artifact store, and Demo tool-output compaction

Closed three real gaps identified while auditing `GOAL.md`, `design/harness-plan.md`, and Demo end-to-end wiring — with zero new Maven artifacts, zero new dependencies, and zero library manifest permissions:

- **`harness-core` (`ArtifactStore.kt`, `FileArtifactStoreTest.kt`)**: Added `ArtifactHandle`, `ArtifactStore`, `GeneratedImage.saveTo`, and `FileArtifactStore` for host-owned, scope-isolated (`scope-<sha256>`), quota-bounded, SHA-256-verified local artifact storage using API 24-safe `FileOutputStream` + `fd.sync()` + rename writes and per-operation `stillAuthorized` checks (with no `kotlin-serialization` plugin added to `harness-core`).
- **`harness-knowledge` (`FileVectorIndex.kt`, `FileVectorIndexTest.kt`)**: Added `FileVectorIndex` implementing `KnowledgeProvider` over a compact versioned binary file (`AIEV`, trailing SHA-256 checksum, length-prefixed UTF-8 strings) bound to `scopeId`, `embeddingModel`, and vector dimensions. Persists atomically via `fd.sync()` + `ATOMIC_MOVE`, supports incremental `upsert`/`index`/`remove`/`clear`, fails closed on scope/model/dimension mismatch or tampering, and plugs directly into `KnowledgeSearch` and `withRerank`.
- **Demo (`AgentsStore.kt`, `AgentRuntime.kt`, `CapabilitySettings.kt`, 4-locale `strings.xml`, `HistoryPolicyTest.kt`)**: Wired `withHistoryCompaction` / `ToolOutputCompaction` (request-only compaction of older completed tool outputs, keeping the newest 2 intact, default off) into Demo's **Settings → In-app agent → Compact older tool outputs** and `withConfiguredHistory` (covering classic chat, `frontDesk` `AUTO`, and background tasks while leaving server-side agents untouched).
- **Published consumer (`KnowledgeConsumerTest.kt`)**: Added `fileVectorIndexAndArtifactStorePersistThroughPublishedCoordinates` testing both new stores through Maven coordinates.

2026-12-20 · Local `0.6.2-local-storage`. Additive API only in `harness-core` and `harness-knowledge` (zero public removals, zero new dependencies, zero Dokka link warnings). `harness-core` passed 72 unit tests (70 passed, 2 live skips, 0 failed) and `lintDebug`; `harness-knowledge` passed 11 unit tests (0 skipped, 0 failed) and `lintDebug`; `:demo` passed 26 unit tests (22 passed, 4 live skips, 0 failed), `lintDebug`, and `assembleDebug`; `apiCheck` passed. Isolated published consumer verification (`tools/check-published-consumer.sh 0.6.2-local-storage`) passed across 27 libraries, 2 Maven groups, 2 BOMs, and all 15 consumer apps (`checkLayers`, Debug, R8 Release, lint, and **38/38** consumer tests, 0 failures / 0 skipped). Bilingual docs passed `check-docs.py` and `check-doc-parity.py`.

## ✅ `FileMemoryStore` durability/path guards and `TaskWakeups` zero-tool fail-closed check

Closed two remaining storage and zero-tool safety gaps in `harness-memory` and `harness-runtime` with zero public API signature or dependency changes:

- **`harness-memory` (`Memory.kt`, `MemoryTest.kt`)**: Added `resolveNote` inside `FileMemoryStore` to enforce `name == Memory.normalize(name)` and `canonicalPath` containment on direct `read`/`write`/`delete` calls (and filter escaping symlinks in `list`), upgraded `FileMemoryStore.write` to `File.createTempFile` + `fd.sync()` + `Files.move(..., ATOMIC_MOVE, REPLACE_EXISTING)` (matching `FileMemoryLedgerStore`), and added `store_rejectsTraversalNonNormalizedNamesAndEscapingSymlinks`.
- **`harness-runtime` (`TaskWakeups.kt`, `TaskWakeupsTest.kt`)**: Failed closed on unexpected `ToolInputStart`, `ToolInputDelta`, `ToolInputAvailable`, and `ToolApprovalRequest` events inside the zero-tool brief stream (consuming the claim without saving any brief, matching `MemoryConsolidator` and `HistoryCompaction`), and added `unexpectedToolEventProducesNoBriefAndConsumesClaim`.

2026-12-20 · Local `0.6.2-local-durability`. Zero public API or dependency changes (`apiCheck` passed). `harness-memory` passed 27 unit tests (26 passed, 1 live skip, 0 failed) and `lintDebug`; `harness-runtime` passed 136 unit tests (127 passed, 9 environment skips, 0 failed) and `lintDebug`. Isolated published consumer verification (`tools/check-published-consumer.sh 0.6.2-local-durability`) passed across 27 libraries, 2 Maven groups, 2 BOMs, and all 15 consumer apps (`checkLayers`, Debug, R8 Release, lint, and 37 consumer tests, 0 failures / 0 skipped; `:memory:testDebugUnitTest` and `:personal-agent:testDebugUnitTest` executed cleanly against the new AARs). Bilingual docs passed `check-docs.py` (96 guide pages, 27 API modules) and `check-doc-parity.py` (47 page pairs).

## ✅ Sandbox hard-link copy-time guard, `PersonalTaskService` cancel lifetime, and P4 vendor surface guide

Hardened three focused boundaries across `harness-sandbox-proot`, `demo`, and the bilingual notification guide without changing any public API signatures or library dependencies:

- **`harness-sandbox-proot` (`AlpineSandbox.kt`, `AlpineSandboxExtractTest.kt`)**: Re-verified `canonicalPath`, `isFile`, and non-symlink destination inside `hardLinks.forEach` right before copying so later symlink entries in a tar archive cannot redirect a queued hard link outside the rootfs, rejected hard links/files/symlinks targeting the rootfs root itself, and added 5 JVM unit tests covering valid hard links, relative/absolute escapes, deferred-symlink source/destination redirects, and rootfs-root links.
- **Demo (`DemoApplication.kt`, `PersonalTaskService.kt`, `PersonalTaskPriorityTest.kt`, `PersonalTasks.kt`, `BackgroundToolDeliveryTest.kt`)**: Routed notification `Stop` cancellations onto the application-lifetime `taskScope` (`DemoApplication.cancelTask`) so immediate `stopSelf()`/`onDestroy()` cannot abort an in-flight cancel, stopped a settled foreground service immediately when `observer != null && first == null`, added `parseStopAction`/`shouldStopImmediately` unit tests, cleaned the redundant `PersonalTasks.kt` null-check warning, and tightened `BackgroundToolDeliveryTest` to assert `ChatBackendException` (HTTP 500) or `ChatEvent.Error` instead of silently ignoring errors via `runCatching`.
- **P4 host-side vendor surfaces (`docs/guides/notifications.md`, `docs/zh/guides/notifications.md`, `design/background-interaction-and-ecosystem.md`)**: Documented how host apps project redacted `AgentProgress.of(taskView, includeContent = false)` into optional vendor island / focus-notification adapters with zero private APIs in `ai-elements-notifications`.

2026-12-20 · Zero public API or dependency changes. `harness-sandbox-proot` passed `AlpineSandboxExtractTest` 5/5 (`0.111s`), `lintDebug`, and `apiCheck`. Reference server Python unit tests passed 5/5 (`0.001s`). `:demo` passed 25 unit tests (21 passed, 4 live skips, 0 failed), `lintDebug`, `assembleDebug`, and `assembleDebugAndroidTest` with zero compiler warnings in edited files. On Xiaomi 12 Pro (`2201122C`, Android 15), `BackgroundToolDeliveryTest` passed 2/2 (`0.484s`) after fixing the HTTP 500 assertion (first run caught `ChatBackendException: HTTP 500: boom` previously masked by `runCatching`). Bilingual docs passed `check-docs.py` (96 guide pages, 27 API modules) and `check-doc-parity.py` (47 page pairs).

## ✅ Host-routed `VoiceMode` submission and sandbox hard-link validation

Closed the `VoiceMode` vs `ChatScreen` dispatch seam tracked in [realtime-interaction.md](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/design/realtime-interaction.md) and tightened tar hard-link extraction in `harness-sandbox-proot`:

- **`ai-elements-ui` (`VoiceMode.kt`)**: Kept the existing 6-arg `VoiceMode` signature intact and added a host-routed `VoiceMode(..., onSend: (String) -> Boolean, ...)` overload plus pure `commitVoiceUtterance` so interim drafts, blank strings, and non-listening phases never submit, and returning `false` keeps voice mode in `LISTENING` instead of hanging in `THINKING`.
- **Demo (`ChatScreen.kt`)**: Wired `VoiceMode` through `submitVoice` to share task commands, `BACKGROUND` delegation, `runtime.detach`, and MCP App context with keyboard input without attaching stale draft files.
- **`harness-sandbox-proot` (`AlpineSandbox.kt`)**: Added canonical path validation on tar hard-link targets (`entry.isLink`) inside `extract(...)`.

2026-12-20 · Local `0.6.2-local-voice-route`. Additive `VoiceMode` overload in `ai-elements-ui` (zero public removals, zero new dependencies). `ai-elements-ui` passed 31/31 unit tests (including `VoiceModeTest` and `LayeringTest`) and `lintDebug`; `harness-sandbox-proot` passed `lintDebug`; `:demo` passed 19 unit tests (4 live skips, 0 failures), `lintDebug`, and `assembleDebug`; `:apiCheck` passed. Isolated published consumer verification (`0.6.2-local-voice-route`) passed across 27 libraries, 2 Maven groups, 2 BOMs, and all 15 consumer apps. Bilingual docs checked across 47 page pairs.

## ✅ Full CI-equivalent verification on `acf18e0`

Ran the repository verification suite mirroring `.github/workflows/verify.yml` (`build` job) cleanly against `acf18e0`:

- **Python & docs**: `python3 -m unittest discover -s tools -p "test_*.py"` passed 7/7 (`0.016s`), `python3 tools/build-component-docs.py --check` passed (68 components in 10 groups), `python3 tools/check-docs.py` passed (96 guide pages, 27 API modules), and `python3 tools/check-doc-parity.py` passed (47 English/Chinese page pairs). All 27 published libraries also build `dokkaGeneratePublicationHtml` with zero unresolved KDoc link warnings.
- **Unit tests & standalone samples**: `./gradlew testDebugUnitTest :samples:pure-client:assembleDebug :samples:in-app-agent:assembleDebug :samples:personal-agent:assembleDebug --offline` succeeded (`43s`, 750 actionable tasks; 590 root JVM tests: 519 passed, 71 skipped, 0 failed).
- **API baselines, lint & R8 release**: `./gradlew apiCheck lintDebug :demo:assembleRelease --offline` succeeded (`6m 2s`, 2258 actionable tasks: 535 executed, 89 from cache, 1634 up-to-date).

Remaining open items tracked outside offline CI: external cloud-provider live credentials (including D2 Gemini/Anthropic native search), vendor long-duration keep-alive soak testing, Zensical site bundling (`zensical` not installed locally), and optional P4 host-side vendor island adapters.

## ✅ Task-scoped A2UI actions and prioritized Live Update `Stop` controls (P2 & P3)

Completed P2 and P3 from the [background interaction, ecosystem, and Dive blueprint](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/design/background-interaction-and-ecosystem.md) without coupling `ai-elements-genui` to `harness-runtime`:

- **`ai-elements-genui` (`A2uiChat.kt`)**: Extracted `A2uiAction.displayText()` so chat sends and task-scoped follow-ups share identical label formatting (prefers non-blank `userMessage`, otherwise formats camelCase/snake_case `name`).
- **Demo P2 (`PersonalTasks.kt`)**: Extracted `TaskScopedDetail` with a `remember(taskId, taskRunId)` `a2uiRenderer` (`A2uiPresentationCatalog`) that overrides any ambient main-chat A2UI renderer, isolates form sessions per `(taskId, runId)`, routes button actions strictly through guarded `runtime.followUp(taskId, taskRunId, action.displayText())` (never touching `ChatController` or bypassing approvals), and keeps historical `RunDetails` read-only.
- **Demo P3 (`PersonalTaskService.kt`)**: Added `prioritizeActiveTask` (`WAITING_APPROVAL` > `WAITING_INPUT` > `RUNNING` > `QUEUED`, returning `null` when zero tasks are `RUNNING` so the `dataSync` service never lingers), added exact `(taskId, runId)`-bound `Stop` notification actions, and guarded single-collector observation with `latestStartId` stop handling.

2026-12-20 · Local `0.6.2-local-p2-p3`. Additive API only in `ai-elements-genui` (+1 line in `ai-elements-genui.api`, zero removals, zero new dependencies). `ai-elements-genui` passed 22/22 unit tests and `lintDebug`; `:demo` passed 19 unit tests (4 live skips, 0 failures, including `PersonalTaskPriorityTest`), `lintDebug`, and APK builds; `:apiCheck` passed. On a read-only `Pixel_9` (API 36) emulator, `PersonalTaskA2uiTest` passed 1/1 (`3.235s`), verifying ambient main-chat renderer override, exact `(taskId, runId)` follow-up routing, and zero interactive buttons in read-only `AgentRunProgress`. Published consumer check (`0.6.2-local-p2-p3`) passed across 27 libraries, 2 Maven groups, 2 BOMs, and all 15 consumer apps. Bilingual docs checked across 47 page pairs.

## ✅ Redacted Live Updates projection for personal-agent tasks

Added the [background interaction, ecosystem, and Dive blueprint](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/design/background-interaction-and-ecosystem.md) covering task-scoped A2UI actions, Pydantic AI Harness layering, Mika/OpenMinis/nanoMuse absorption, sandbox lifecycle linkage, Android 16 Live Updates / optional vendor island adapters, and Dive-ready idempotency/resubscribe invariants without adding a PhoneUse module. Landed P1:

- **`ai-elements-ui` (`AgentProgress.kt`)**: Added `AgentProgress.of(task: AgentTaskView, includeContent: Boolean = false)`. Defaults to `includeContent = false` (omitting tool names/args, plan labels, error bodies, and reply text while keeping exact `Phase`, step count, and anonymous `ProgressStyle` segments; distinguishes `WAITING_APPROVAL` from `WAITING_INPUT`).
- **`ai-elements-notifications` (`AgentRunNotifications.kt`)**: Added 4-locale `ai_notif_approval_generic` fallback when `progress.tool` is redacted/omitted and suppressed empty `subText` labels. Updated bilingual `docs/guides/notifications.md`.
- **Demo (`PersonalTaskService.kt`)**: Replaced the hand-rolled `when (task.status)` mapping with `AgentProgress.of(task.asView(), includeContent = false)` and added live `ProgressStyle` notification updates while tasks run.

2026-12-20 · Local `0.6.2-local-live-updates`. Additive API only in `ai-elements-ui` (+2 lines in `ai-elements-ui.api`, zero removals, zero new dependencies). `ai-elements-ui` passed 30/30 unit tests (0 failures, 0 skipped) and `lintDebug`; `ai-elements-notifications` passed `lintDebug`; `:demo` passed 17 unit tests (4 live skips, 0 failures), `lintDebug`, and `assembleDebug`. On a physical Xiaomi Pad 6S Pro (`24018RPACC`, Android 16 / API 36), `AgentRunNotificationsTest` passed 4/4 (`0.059s`), including Android 16 `ProgressStyle`, `shortCriticalText`, and redacted anonymous plan segment checks. Isolated published consumer check (`0.6.2-local-live-updates`) passed across 27 libraries, 2 Maven groups, 2 BOMs, and all 15 consumer apps (including R8 Release builds). Bilingual docs checked across 47 page pairs.

## ✅ Memory consolidation escaping, durable ledger writes, and Dokka cleanup

Hardened `MemoryConsolidator.buildPrompt` to escape angle brackets (`<` / `>`) as `\u003c` / `\u003e` and avoid splitting trailing UTF-16 high surrogates (matching `HistoryCompaction`, `TaskFeedback`, and `FileBackgroundToolResults`), upgraded `FileMemoryLedgerStore.write` to call `fd.sync()` and `Files.move(..., ATOMIC_MOVE, REPLACE_EXISTING)` (matching `TaskMonitor`) so forgetting tombstones and turn claims survive crashes safely, and resolved the remaining Dokka link warnings in `TaskSpend.kt` and `MemoryConsolidator.kt`. Also audited `ScheduledRoute` and `TaskMonitor` concurrency, idempotency cursors, and cancellation cleanup (no defects found).

2026-12-19 · Zero public API signature changes (`apiCheck` unchanged). `harness-memory` passed 25 unit tests (1 live skip, 0 failures), `lintDebug`, and Dokka generation with zero warnings (including new `escapesAngleBracketsInUntrustedMemoryAndTurnDelimiters`); `harness-runtime` Dokka generation also passed with zero warnings. Branch `feat/tool-billing-and-reconciliation` is pushed to `origin`.

## ✅ Coexistence routing hardening and `AUTO` background tool delivery

Audited the module graph (`tools/check-artifact-layers.py`: 27 libraries, 2 Maven groups, 2 BOMs), `AgentHarness`, `TaskRouter.conversationBackend`, Demo `ChatViewModel` / `AgentRuntime`, and `FileBackgroundToolResults`. The core layering remains sound with independent adoption across UI-only, classic in-app, headless scheduler, and personal-agent hosts. Fixed two real coexistence bugs uncovered by the audit:

- **`harness-runtime` (`ConversationRouting.kt`)**: Tightened `textOnly` to require that the trailing message is `Role.USER` with all `TextPart` entries (preventing silent `DataPart` loss for A2UI/MCP context payloads and avoiding accidental re-dispatch when a history ends on a non-user message), and called `detach(conversationId)` at turn start to release any lingering `waitMillis > 0` foreground waiter without stopping the background task. Documented wrapping `inlineBackend` / `routerBackend` individually when composing `FileBackgroundToolResults`.
- **Demo (`AgentRuntime.kt`)**: Wired `withBackgroundToolResults` into `frontDesk` (`AUTO` mode, both mock and non-mock paths, without letting mock `background:` shortcuts acknowledge unread results) so background tool results produced in `INLINE` mode deliver seamlessly after switching to `AUTO`.

2026-12-19 · Zero public API signature changes (`apiCheck` unchanged). `harness-runtime` passed 126 unit tests (9 environment skips, 0 failures) and `lintDebug`, including new `DataPart`, trailing-assistant, and stale-wait detachment cases in `ConversationRoutingTest`; `:demo` passed 17 unit tests (4 live skips, 0 failures) and `lintDebug`. On Xiaomi 12 Pro (`2201122C`, Android 15), `BackgroundToolDeliveryTest` passed 2/2 (`0.665s`), including the new `frontDeskAutoModeDeliversPendingInlineBackgroundToolResults` loopback test. Fresh isolated published consumer verification (`0.6.2-local-coexistence-v2`) passed across 27 libraries, 2 Maven groups, 2 BOMs, and all 15 consumer apps (`checkLayers`, Debug, Release, lint, and 37 consumer tests, 0 failures / 0 skipped). Bilingual docs checked across 47 page pairs.

## ✅ Personal-agent sample live mode switching

Updated [`samples/personal-agent`](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/samples/personal-agent) to wire `TaskRouter`, `frontDesk` `AgentHarness`, `ExecutionMode` chips (**Inline** / **Background** / **Auto**), and `router.conversationBackend(...)` on a single `ChatController` while defaulting to `INLINE` to preserve the original flow. Added `switchingModeToBackgroundQueuesTaskImmediatelyAndKeepsInlineChatClean` to `PersonalAgentSampleTest`.

2026-12-19 · `:samples:personal-agent` Debug, androidTest, and `lintDebug` passed. On a read-only `Pixel_9` (API 36) emulator, `PersonalAgentSampleTest` passed 2/2 (`32.698s` for `BACKGROUND` → `INLINE`, then `39.336s` after adding `AUTO` mode offline `delegate_task` delegation). Updated bilingual `docs/getting-started/choose.md` to highlight single-conversation coexistence switching. On Xiaomi 12 Pro (`2201122C`, Android 15), both APKs installed and launched cleanly with non-overlapping **Inline** / **Background** / **Auto** chip bounds; `am instrument` background launch is blocked by HyperOS default `MIUIOP(10021): ignore` (device security settings left untouched).

## ✅ Standard HTTP reranker (`HttpReranker`)

Added `HttpReranker` to `harness-knowledge` implementing standard `/rerank` REST endpoints (Cohere v1/v2, Jina, vLLM, LiteLLM, SiliconFlow, Qwen3-Reranker) on top of `ProviderEndpoint` and `ProviderHttp`. Enforces HTTPS (loopback HTTP opt-in only), validates path syntax, rejects out-of-range/duplicate indices and non-finite `relevance_score` values, and strips server error bodies with zero new dependencies and no library `INTERNET` permission. Also updated `design/harness-architecture.md` Stage F status.

2026-12-19 · Local `0.6.2-local-rerank`. Additive API only in `harness-knowledge` (zero removals). `harness-knowledge` passed 8 unit tests (0 skipped, 0 failures), `lintDebug`, and Dokka generation (resolved `RerankProvider` KDoc link warning). `apiCheck`, UI `LayeringTest`, and `tools/check-published-consumer.sh 0.6.2-local-rerank` passed across 27 published libraries, two Maven groups, both BOMs, and all 15 consumer apps (`checkLayers`, Debug, Release including R8 `:personal-agent`, lint, and 36 consumer tests; then republished `:harness:harness-knowledge` and ran `KnowledgeConsumerTest` 2/2 including loopback `HttpReranker`). Bilingual docs checked across 47 page pairs.

## ✅ Classic harness and personal-agent coexistence switching

After auditing module layering, imports, and coexistence ergonomics, added [`ExecutionMode`, `SendTarget`, `ExecutionMode.resolveSendTarget`, `ConversationRouting`, and `TaskRouter.conversationBackend`](../guides/personal-agent.md#coexistence-switching) to `harness-runtime` so any host can toggle a single conversation live between classic inline `AgentHarness` (`INLINE`), immediate background task dispatch (`BACKGROUND`), and auto-routing (`AUTO`) without copying Demo's `ChatRouting.kt`. Mode, `canDelegate`, and `stillAuthorized` are evaluated per turn; attachments (`FilePart`) and non-delegatable backends always fall back to `CHAT`; `includeInTaskContext` defaults to `{ false }` (fail closed); and `INLINE` stays free of routing tools unless `includeHumanFeedbackInInline` is explicitly opted into. Also brought `GOAL.md`, `README.md`, `README.zh-CN.md`, and bilingual installation tables up to date with Stage F providers and coexistence APIs.

2026-12-19 · Local `0.6.2-local-coexistence`. Additive API only in `harness-runtime` (zero removals, zero new dependencies). `harness-runtime` passed 125 unit tests (9 environment skips, 0 failures) and `lintDebug`; `ModelRouterTest` also passed 5/5 consecutive `--rerun-tasks` runs (earlier single intermittent flakes did not reproduce). `:demo:compileDebugKotlin` (including `DocsSamples.kt:coexistence-switching`), `apiCheck`, UI `LayeringTest`, and isolated published consumer verification (`0.6.2-local-coexistence`) passed across 27 published libraries, two Maven groups, both BOMs, and all 15 consumer apps (`checkLayers`, Debug, Release, lint, and unit tests including `ConversationRoutingConsumerTest` 1/1; an unrelated `ReviewSessionTest.assertPrivate` temp-file race failed once on first pass and passed on rerun). Vendor keep-alive soak testing and external cloud-provider live checks remain open.

## ✅ Live Qwen4 35B multimodal verification

Ran the opt-in [`LiveQwen4Test`](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/demo/src/test/kotlin/dev/ai/elements/demo/LiveQwen4Test.kt) (gated on `LIVE_OPENAI_BASE_URL` and `LIVE_OPENAI_MODEL`, skipped in offline builds) against Ubuntu RTX 5090 `llm-qwen4-basalt` (`qwen4-35b-a3b-nvfp4`) over a leased `:9079` session and SSH port forward (`127.0.0.1:18189` → `8189`). The lease was released cleanly after completion.

2026-12-19 · All 4 live tests passed (`1.902s` total, 0 failures): `agentHarnessCallsKnowledgeSearchWithApprovalOverParsedDocument` (`0.258s`, `approved=1`, `sources=[https://example.com/harbor]`, exact codeword `CedarFalcon-482`), `memoryConsolidatorExtractsGroundedSuggestionAndChargesSpendLedger` (`0.353s`, `queued=1`, `droppedUngrounded=0`, `spendEntries=1`, `"Prefers oolong tea in the morning."`), `historySummarizerProducesCompactSummaryWithoutTools` (`0.541s`, Kyoto / October 14 / Maya summary), and `openAiVisionOcrTranscribesRenderedReceiptPng` (`0.748s`, `"ORDER 7429 | TOTAL 58 USD"` indexed into `LocalKnowledge`). Vendor keep-alive soak testing and external cloud-provider live checks remain open.

## ✅ Dual-device physical A2A handoff

Verified cross-device A2A task handoff, offline receipt retention, cancellation, and post-handoff verification using the isolated `dev.ai.elements.a2a.test` package (`tools/check-a2a-handoff.py`) against the local reference A2A server (`AGENT_MODEL=demo`, `127.0.0.1:8788`). No Demo data was reset and no stray `adb reverse` entries remain.

2026-12-19 · Xiaomi 12 Pro (`96752a7f`, `2201122C`, Android 15) ↔ Xiaomi Pad 6S Pro (`c2c41d5a`, `24018RPACC`, Android 16). Both directions passed all 7 phases (`begin` ×2, `offline`, `answer`, `cancel`, `verify`, `verifyCancel`): phone → tablet in `17s`, tablet → phone in `12s`. Vendor keep-alive soak testing and live cloud provider verification (including Ubuntu `llm-qwen4-basalt` once the orchestrator token is supplied or the model service is started) remain open.

## ✅ Stage F image generation, document parsing, and OCR

To keep zero new Maven artifacts, dependencies, and library manifest permissions, Stage F places image generation in `harness-core` (`GeneratedImage`, `ImageGenerationProvider`, `OpenAiImageGeneration` over `/images/generations`) and document parsing/OCR in `harness-knowledge` (`DocumentInput`, `ParsedDocument`, `DocumentParser`, `OcrProvider`, `TextDocumentParser`, `OpenAiVisionOcr` over zero-tool `/chat/completions`). Both reuse `ProviderEndpoint` and `ProviderHttp` with HTTPS enforcement (loopback HTTP opt-in only), bounded payloads, strict UTF-8/NUL-byte validation, and sanitized errors. `ParsedDocument.toKnowledgeDocument(url)` feeds directly into `LocalKnowledge`, `VectorKnowledge`, and `KnowledgeSearch`. Artifact storage remains owned by the host application.

2026-12-19 · Local `0.6.2-local-stage-f-media`. Additive API only in `harness-core` and `harness-knowledge` (zero removals, zero new dependencies, zero library permissions). `harness-core` passed 67 unit tests (2 live skips, 0 failures) and `lintDebug`; `harness-knowledge` passed 7 unit tests and `lintDebug`. On a Xiaomi 12 Pro (`2201122C`), loopback `MediaAndDocumentFlowTest` passed (`0.131s`), verifying `b64_json` decoding, insecure URL rejection, sanitized 401/500 errors, local Markdown parsing, zero-tool vision OCR, and indexing OCR output into `LocalKnowledge`. Updated `KnowledgeConsumerTest` to exercise `TextDocumentParser`. `apiCheck`, UI `LayeringTest`, and isolated published consumer verification (`0.6.2-local-stage-f-media`) passed across 27 published libraries, two Maven groups, both BOMs, and all 15 consumer apps (`checkLayers`, Debug, Release, lint, and unit tests including `KnowledgeConsumerTest` 1/1). Dual-handset A2A testing, vendor keep-alive checks, and live cloud provider tests stay open.

## ✅ Stage F speech-to-text and text-to-speech providers

`ProviderHttp` in `harness-core` adds `postBytes` (`ProviderBinaryResponse`) and `postMultipart`, sharing the same HTTPS, no-redirect, no-retry, cancellation, bounded-response, and error-sanitization path as `postJson`. `harness-speech` adds `AudioClip`, `TranscriptionResult`, `SpeechToTextProvider`, `TextToSpeechProvider`, `OpenAiTranscription` (`/audio/transcriptions`), and `OpenAiSpeechSynthesis` (`/audio/speech`) with zero new dependencies and no `INTERNET` permission in the library manifest. `OpenAiTranscription` validates byte limits, safe filenames, language tags, and prompts while requiring a string `text` field; `OpenAiSpeechSynthesis` validates format, speed, and non-empty audio content types while rejecting HTML/JSON payloads returned with HTTP 200.

2026-12-19 · Local `0.6.2-local-stage-f-speech`. Additive API only in `harness-core` and `harness-speech` (no removals, no new dependencies). `harness-core` passed 66 unit tests (2 live skips; one intermittent `ModelRouterTest.accountingFailureNeverReplaysAnAcceptedRequest` failure did not reproduce on rerun) and `lintDebug`; `harness-speech` passed 2 unit tests and `lintDebug`, and its merged release manifest declares no permissions. On a Xiaomi 12 Pro (`2201122C`), loopback `SpeechProvidersFlowTest` passed (`0.174s`), covering round-trip synthesis and transcription, bearer header, multipart upload, spoofed HTTP 200 HTML rejection, sanitized HTTP 500 failure, and remote HTTP rejection. `apiCheck`, UI `LayeringTest`, and `tools/check-published-consumer.sh 0.6.2-local-stage-f-speech` passed across 27 published libraries, two Maven groups, both BOMs, and all 15 consumer apps (`checkLayers`, Debug, Release, lint, and unit tests). Remaining Stage F providers (image generation, OCR, document parsing) and dual-handset/vendor keep-alive checks stay open.

## ✅ Stage F provider primitives and vector retrieval

After reviewing duplication across Stages C and D (`SearchHttp.kt`, `PageReader.kt`, and `ModelRouter.kt`), shared HTTPS endpoint validation, credential header formatting, API 24-safe `Retry-After` parsing, payload-free error classification, and no-redirect/no-retry bounded JSON HTTP transport moved into `harness-core` ([`ProviderSupport`](../guides/harness.md#retrieval): `ProviderErrorKind`, `ProviderCallFailure`, `ProviderEndpoint`, `ProviderHttp`). Existing `harness-web-search` and `harness-web-fetch` public contracts (`SearchFailure` with `Duration?` and provider-specific Bocha/Tavily codes) remain unchanged to avoid unnecessary regressions. `harness-knowledge` adds `EmbeddingProvider`, `RerankProvider`, `OpenAiEmbeddings` (4 MiB default cap, index sorting, sanitized errors, loopback-only opt-in HTTP), `VectorKnowledge` (exact pure-Kotlin cosine similarity over scope-bound immutable docs), and `KnowledgeProvider.withRerank` (drops any passage outside the original authorized pool and deduplicates) with zero new dependencies and no `INTERNET` permission in the library manifest.

2026-12-19 · Local `0.6.2-local-stage-f-retrieval`. Additive API only in `harness-core` and `harness-knowledge` (no removals, no new dependencies). `harness-core` passed 65 unit tests (2 live skips; one intermittent `ModelRouterTest.noSwitchAfterPartialOutputOrDownstreamFailure` failure did not reproduce on rerun or full-suite repeat) and `lintDebug`; `harness-knowledge` passed 5 unit tests and `lintDebug`. On a Xiaomi 12 Pro (`2201122C`), loopback `KnowledgeRetrievalFlowTest` passed (`0.257s`), verifying bearer header, out-of-order embedding index sorting, rerank reordering and injection drop, approval invocation, `ToolCategory.SEARCH`, `SourcePart` URLs, sanitized 401/500 errors, and remote HTTP rejection. Added `KnowledgeConsumerTest` to `samples/published-consumer/knowledge` and `tools/check-published-consumer.sh`. `apiCheck`, UI `LayeringTest`, and `tools/check-published-consumer.sh 0.6.2-local-stage-f-retrieval` passed across 27 published libraries, both BOMs, and all 15 consumer apps (`checkLayers`, Debug, Release, lint, and unit tests including `KnowledgeConsumerTest` 1/1). Remaining Stage F media providers (image generation, ASR/STT, OCR, document parsing) and dual-handset/vendor keep-alive checks stay open.

## ✅ Memory review suggestions and forgetting ledger

[`MemoryReview`](../guides/harness.md#memory-review) and `FileMemoryLedgerStore.scoped` in `harness-memory` queue `ADD`, `UPDATE`, and `REMOVE` candidates with traceable `MemorySource` provenance without modifying the notebook. Each candidate requires an explicit `confirm` or `reject` call bound to the reviewed ledger revision and a live authorization check. Rejected candidates, `REMOVE` confirmations, and manual deletions persist only SHA-256 `(file, normalized text)` fingerprints so old turns cannot silently resurrect deleted content. `MemoryReview.scan` filters to completed turns in the exact `HistoryScope` and commits processed turn keys atomically.

2026-12-19 · Local `0.6.2-local-memory-review`. Added additive API only in `harness-memory` (+202 lines, no removals, no new dependencies). `harness-memory` passed 20 unit tests (1 live skip), `demo` passed 17 unit tests and lint, and `apiCheck` plus UI `LayeringTest` passed. All 15 published consumer apps passed `checkLayers`, Debug, Release, lint and unit tests across 27 libraries and both BOMs. On a Xiaomi 12 Pro (`2201122C`), all 5 `MemoryCenterFlowTest` cases passed (`reviewSuggestionsConfirmRejectAndDeletedNotesStayForgotten` in 7.45s, remaining 4 in 12.22s). Bilingual doc parity checked 47 page pairs.

## ✅ Budgeted memory consolidation

[`MemoryConsolidator`](../guides/harness.md#memory-review) in `harness-memory` extracts source-grounded suggestions with zero tools and a non-approving approver. It checks `canAfford` before claiming, commits `MemoryReview.claimTurn` before calling the model (so crashes or unknown outcomes never double-bill), drops candidates whose `excerpt` is absent from the turn, snapshots `baseVersion`, and sets `expiresAt`. `FileTaskSpend.canAfford`, `singleRequest`, and `isLimit` in `harness-runtime` let auxiliary single-request jobs share the account USD ledger without coupling `harness-memory` to `harness-runtime`. The Demo **Memory center → Suggestions** adds an opt-in **Extract from this chat** action gated by configured spend limits.

2026-12-19 · Local `0.6.2-local-consolidation`. Both `harness-memory` and `harness-runtime` API baselines had additive changes only and zero new dependencies. `harness-memory` passed 24 unit tests (1 live skip), `harness-runtime` passed 117 (9 environment skips), `demo` passed 17 unit tests, and `apiCheck` plus `lintDebug` passed (fixing two `LocalContextGetResourceValueCall` lint errors in `MemoryCenter.kt` and separating ledger loading from the search debounce `LaunchedEffect`). All 15 published consumer apps passed `checkLayers`, Debug, Release, lint and unit tests across 27 libraries and both BOMs. On a Xiaomi 12 Pro (`2201122C`), all 6 `MemoryCenterFlowTest` cases passed, including the new loopback `budgetedExtractionChargesSpendLedgerDropsHallucinationsAndSkipsClaimedTurns` check (`0.365s`), followed by a 2/2 smoke re-run on the lint-clean APK (`12.86s`).

## ✅ Cross-turn background tool delivery

[`FileBackgroundToolResults`](../guides/personal-agent.md#background-tool-results) in `harness-runtime` persists terminal outcomes (`COMPLETED`, `FAILED`, `CANCELLED`) from tools that finish after their originating turn ended. Entries are scoped by opaque account ID, conversation ID, and `grantRevision`, bounded in output/error length and queue capacity, and deduplicated by `(conversationId, originRunId, toolCallId)`. `bind(...)` attaches unexpired pending items to the next user turn as an escaped `DataPart.MODEL_CONTEXT` block, acknowledges only on clean completion while authorized, and wipes output/error plaintext while keeping the idempotency receipt. The Demo wraps direct chats and clears stored entries when deleting a conversation.

2026-12-19 · Local `0.6.2-local-bg-tools`. Added additive API only in `harness-runtime` with zero new dependencies. `harness-runtime` passed 120 unit tests (9 environment skips), `demo` passed 17 unit tests, and `apiCheck`, `lintDebug`, plus UI `LayeringTest` passed. All 15 published consumer apps passed `checkLayers`, Debug, Release, lint and unit tests across 27 libraries and both BOMs. On a Xiaomi 12 Pro (`2201122C`), loopback `BackgroundToolDeliveryTest` passed (`0.49s`), covering conversation/profile/credential isolation, XML escaping, retention on HTTP 500, once-only delivery, and cleanup.

## ✅ History tool output compaction and omitted-turn summaries

[`withHistoryCompaction`](../guides/harness.md#history-compaction) in `harness-core` adds request-only `ToolOutputCompaction` (protecting recent, pending, preliminary, and approval-waiting tool calls; for backends that forward full `ToolPart` history such as AI SDK and AG-UI) and `summarizeHistoryWithModel` (zero tools, plain text only, angle-bracket escaping, SHA-256 `HistorySummaryCache` reuse, and clean fallback on errors, revocations, tool attempts, or budget stops including `CancellationException` subclasses).

2026-12-19 · Local `0.6.2-local-compaction`. Added additive API only in `harness-core` with zero new dependencies. `harness-core` passed 63 unit tests (2 live skips) and `lintDebug`. On a Xiaomi 12 Pro (`2201122C`), loopback `HistoryCompactionFlowTest` passed (`0.29s`), pairing `withHistoryCompaction` with `FileTaskSpend.singleRequest` to verify zero tools, XML escaping, cache reuse (one ledger entry), and outbound compaction without mutating caller history.

## ✅ Separate tool billing and vendor reconciliation

[`FileToolSpend`](../guides/personal-agent.md#tool-billing) in `harness-runtime` meters flat-rate tool calls independently of token-based `FileTaskSpend`. `wrap(...)` reserves `perCallUsd` before execution, rejects missing prices, revocations, and `(taskId, runId, callId)` replays, settles on return, retains `UNCONFIRMED` holds on failure/cancellation, and persists no arguments, outputs, URLs, or credentials. `reconcile` and `reconcileUsage` compare local model and tool records against vendor statements with exact decimal USD arithmetic and report discrepancies without overwriting conflicting reconciled entries.

2026-12-19 · Local `0.6.2-local-tool-billing`. Added additive API only in `harness-runtime` with zero new dependencies. `harness-runtime` passed 123 unit tests (9 environment skips) and `lintDebug`, and `apiCheck` plus UI `LayeringTest` passed. All 15 published consumer apps passed `checkLayers`, Debug, Release, lint and unit tests across 27 libraries and both BOMs. On a Xiaomi 12 Pro (`2201122C`), loopback `ToolBillingFlowTest` passed (`0.52s`), metering both model and tool calls separately inside `TaskRuntime` and reconciling a combined statement across both ledgers. Stage F providers and dual-handset/vendor keep-alive checks remain open.

## ✅ Main branch integration

On 2026-12-18, main integrated the personal agent work and five dependency updates. ACP 0.36 replay accepts session updates and displays child session references. API checks, unit tests, lint and Demo debug builds passed. Local stdio and WebSocket tests covered approvals across conversation turns.

## ✅ Opt-in proactive updates

[TaskWakeups](../guides/personal-agent.md#task-wakeups) groups status counts by conversation and charges one request to the leading task, subject to consent and budget. The Demo uses WorkManager and respects quiet hours. System notifications and user decisions remain independent.

On 2026-12-17, 474 root JVM tests passed and 67 were skipped. Android 15 testing covered 23 task scenarios plus a separate two-phase force-stop and recovery test. The loopback server verified a single extra request without a new user message. A restored brief required no further inference.

## ✅ Human feedback to the main agent

[Interaction receipts](../guides/personal-agent.md#human-feedback) separate task dispatch, foreground waiting and human decisions. The main conversation can observe changes immediately. The next model turn can receive a status-only summary. The original task owns all approvals and input.

On 2026-12-17, Android 15 loopback tests inspected actual requests for manual and automatic delegation, denial, credential rotation and revoked chat delivery. The Demo suite had 121 passes and 23 skips. The root JVM suite had 470 passes and 67 skips. API and layering checks passed across 27 published libraries and 56 resolved consumer classpaths.

## ✅ Live background run inspection

The [run progress view](../guides/personal-agent.md#run-progress) follows one attempt through execution and completion. Both chat modes support the same routing choices. The timeline contains only status and a masked task summary. Inspecting a run cannot approve a tool or issue another model request. Existing terminal history, task control and provider adapters remain separate.

2026-12-17 · Local `0.6.2-local-progress`. The main JVM suite passed 466 tests with 67 conditional skips. On the API 35 emulator the full Demo run passed 121 tests with 21 skips, the UI suite passed 54 with three skips, and the independent personal agent sample passed its end-to-end test. The original history views still reject live input. All 15 consumer builds passed Debug, Release and lint, 32 consumer tests passed, and all 56 resolved dependency graphs matched. The two new public functions add no dependencies.

## ✅ User profile

[User profile in the source build](../guides/harness.md#user-profile) keeps names, languages, habits and preferences local by default. Confirm individual fields for chat and new assistant tasks separately. Affected tasks cannot switch to a new revision after an edit or revocation. Reviewed memory candidates and provenance remain open.

2026-12-17 · Local 0.6.2-SNAPSHOT. All 4,986 declarations of 0.6.1 remain intact. At this milestone only `harness-core` added API. Verified 27 libraries, two BOMs and 56 classpaths. The 15 standalone apps passed Debug, Release and lint. All 31 consumer tests passed, including a profile with no identity, runtime or UI. The targeted Android run passed 24 cases. The full Android 15 Demo suite passed 120 of 141 with 21 conditional skips and no failures. All five user profile tests ran. Loopback requests verified field selection and revocation. Qwen3 4B served synthetic name and identity tests locally. No cloud credentials were used.

## ✅ 0.6.1 · Product integration

[Released 0.6.1](https://github.com/JuneLeGency/ai-elements-kotlin/releases/tag/v0.6.1) on 2026-12-15 Shanghai time. Verified 29 POMs from Maven Central, 15 independent apps in Debug and Release with lint, 56 resolved classpaths and 33 consumer tests. Android 15 covered ten modules with 190 passes and 26 skips. The publishing workflow timed out waiting for Central. The original deployment completed. The GitHub APK was built separately from the same tag and verified by downloading it again. Its signing key differs from the 0.6.0 GitHub APK and prevents an in-place update.

The [0.6.1 installation guide](../getting-started/installation.md) covers the two BOMs and optional dependencies. Existing apps can adopt the changes independently. Review [approval, memory and Shell changes](changelog.md) before upgrading. New profile and automatic memory management work remains on the roadmap.

The 0.6.1 release checks exposed inherited pipes on Linux after the shell process exited. A new parent-wait fixture reproduced the issue. A second fault surfaced when stopping a process interrupted an active pipe read. The final 16 Shell tests passed in ten fresh Ubuntu containers with Temurin 21. The original five tests also passed 35 consecutive runs. Six affected Android tests passed on API 36, including a real Alpine install with the original checksum. Complete process group disposal remains unverified.

## ✅ Execution ownership and revocation

Two separate consumers reproduced late event delivery and persisted tool output after revocation. A third regression confirmed that a replacement worker could retrieve the original scheduled result. The source build checks the original grant before delivery and new direct model requests. Occurrence retries must match the original worker. See the [integration guide](../guides/personal-agent.md#delivery-check) and [responsibility matrix](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/design/execution-boundaries.md).

The [shell](../guides/harness.md#bounded-shell-output) passed foreground and background 32 MiB per stream tests with a 64 KiB high-water mark per retained stream. PRoot now asks for approval. Separate UID, network denial, read-only storage and process group termination remain unverified. Missing usage retains the spending reservation.

Local acceptance on 2026-12-14 used `0.6.1-local-boundaries`. The published consumer check verified 27 libraries, two BOMs, 15 Debug and Release builds with lint, 56 resolved classpaths and 30 consumer tests including ten for the new hosts. The main build passed `apiCheck`, `LayeringTest`, unit tests and lint. All 48 selected Android tests passed on an API 36 arm64 emulator, with an additional real Alpine smoke test. Physical devices, provider billing and OS-level process isolation remain separate checks.

## ✅ Selective attachment review and grouped human input

The [inspection sample](../guides/personal-agent.md#inspection-review) uses public APIs and synthetic data only. Maven Central 0.6.0 passed 13 JVM tests. `0.6.1-local-identity` passed three additional loopback tests for single-image delivery, non-sensitive checkpoints, spending and revocation. Both builds passed Debug, Release, lint, resolved classpaths and API 36 emulator interaction.

Activity recreation preserved the live question. A separate process-stop test on the Central build retained B, the resolved device group and the one-read counter. Manual restart asked only for the missing date. Denying the separate write approval prevented submission. The offline APK has no Internet permission. Real OCR, downstream data and encrypted business transactions remain outside this sample. No new library interface was needed.

## ✅ Personal Agent · Assistant identity and 0.6.1 assessment

[Assistant identities](../guides/harness.md#assistant-identity) separate authoring, revision selection and recipient binding. The root run and each local child receive only their selected instructions. Existing assignments pin the original version. See the [0.6.1 candidate scope](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/design/release-0.6.1.md) for upgrade notes and release gates.

- 437 offline JVM tests and one live local model test passed. 65 environment-dependent tests were skipped. The same local Ollama 0.15.2 and `qwen3:4b` returned the two selected names with independent prompts. No paid service was called.
- All 36 Android tests passed on an API 36 emulator. Coverage includes saved and applied versions, changes across two model bindings, notebook isolation, child and task roles, original version after restore, a real approval denial and revocation before a subsequent request.
- API, lint and three layering checks passed. All 4,785 public JVM declarations from 0.6.0 remain. `0.6.1-local-identity` verified 27 libraries, both BOMs and 44 resolved classpaths. All twelve consumers passed Debug, Release and lint, including six R8 builds. The identity-only app uses just `harness-core` and its transitive dependencies.

- The local R8 Release APK installed over a same-signed local 0.6.0 build and started successfully. The GitHub 0.6.0 APK has a different signature. The final version, tag and Central publication remain pending maintainer confirmation.

Next, give user profiles clear provenance, correction and revocation controls. Automatic memory consolidation is still planned.

## ✅ Personal Agent · Memory ownership and import

Identity, user profiles, layered memory, a memory center and consolidation are now in the [overall goal](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/GOAL.md). The first [Memory center](../guides/harness.md#memory-center) isolates connections, endpoints, models and credential generations. Copy one reviewed legacy chat note at a time without overwriting its destination or moving the original. New assistant tasks can receive separate read-only access to the main note.

- 431 offline JVM tests and a live local model check passed. 64 environment-dependent cases were skipped. Two synthetic accounts using the same local `qwen3:4b` model on Ollama 0.15.2 received their own preferences. No paid service was called.
- 31 API 36 emulator checks passed, including child isolation, credential changes, reopening tasks, revocation during approval, local import, search, editing and deletion. A regression exposed a stale prompt after access was paused. Direct clients now recheck access at the request boundary and the test verifies no second request leaves the app.
- API, lint and three layering checks passed with all 4,785 JVM declarations from 0.6.0 retained. The `0.6.1-local-notebooks` build covered 27 libraries, both BOMs and 40 classpaths. All eleven apps passed Debug, Release and lint, including six R8 builds. The new memory consumer requires no Compose, task runtime or scheduler.

## ✅ E2 · Background reads across requests

[Continue during slow reads](../guides/personal-agent.md#background-reads) requires a separate per-profile grant. One additional model request may start a second independent read. Early answers, writes and duplicates are ignored. Real results are delivered together and saved in call order. Cancellation stops the worker and pending HTTP request.

- 428 offline JVM tests passed, including five provider formats, billing for a discarded answer, limited balances, cancellation and recovery without repeated reads. API and lint passed. All 4,785 JVM declarations from 0.6.0 remain available.
- Nine local checks passed with Ollama 0.15.2 and `qwen3:4b`, including an actual model request starting while the calculator was blocked. Chat Completions exceeded 120 seconds in the first run and passed on its own with the same prompt and timeout. Another 55 environment-specific tests were skipped. Gemini used replay. No paid endpoint was called.
- The isolated `0.6.1-local-background` build verified 27 POMs, two BOMs and 36 classpaths. All ten apps passed Debug, Release and lint, including six R8 builds. A standalone app made the first read wait for the model to start a second read. The final request had both real results and no pending notice.
- All 27 Android tests passed on an API 36 emulator. An initial emulator graphics failure interrupted the suite. A clean software-rendered emulator completed it.
- The [role and memory audit](../guides/harness.md#role-and-memory) verified profile instructions, the scope of child instructions, approved task notes after reopening, isolation from another task in the same conversation and revocation during approval. The agent loop now requests approval for memory writes and deletes. The following memory ownership milestone addresses the shared legacy notebook.

## ✅ E2 · Parallel reads and tool step checkpoints

[Parallel reads and step recovery](../guides/personal-agent.md#tool-steps) are opt-in. Consecutive independent reads can overlap within one model step. A manually restarted task can use the saved provider exchange from a completed read prefix. Tool events stay with their original run.

- 420 offline JVM tests passed. Eight more passed with Ollama 0.15.2 and `qwen3:4b`. 55 other environment-dependent tests were skipped. The four tool tests used the local native, Chat Completions, Responses and Anthropic-compatible APIs. Chat Completions initially timed out after 120 seconds. With a shorter prompt it passed in 107 seconds. Replay tests compared the exact continuation request for all five direct API formats, including Gemini.
- 11 fault and lifecycle tests cover parallel completion order, interrupted storage, account and checksum mismatches, cancellation, missing permissions, approval barriers, repeated IDs, budget refusal and reuse of the previous model spend hold. A saved in-flight task image required explicit restart before dispatch.
- 23 Android tests passed on an API 36 emulator. The Demo saved two calculations, encountered a simulated 503 and resumed with zero new tool calls. The new run links back to the original tool history. The focused test passed again on the final APK.
- API, lint and all three layering checks passed. The 4,785 JVM declarations from 0.6.0 remain available. The isolated `0.6.1-local-steps` build verified 27 library POMs, both BOMs and 36 classpaths. All ten apps passed Debug, Release and lint, including six R8 builds. An independent consumer resumed after a dropped connection within a one-call tool budget.

## ✅ E2 · Task model spend

[Task model budgets](../guides/personal-agent.md#task-spend) are opt-in. The host supplies decimal USD rates and a conservative reservation per request. `FileTaskSpend` checks both ceilings before each request and records the selected model, task and run. Incomplete usage retains the hold. This covers flat-rate token estimates in a single process. Tool fees and provider-side billing limits remain separate.

- 412 JVM tests passed including four live local checks. 55 environment-specific tests were skipped. Ollama 0.15.2 and `qwen3:4b` returned complete usage through the native, Chat Completions and Responses APIs. Its Anthropic-compatible endpoint reported zero input tokens and the run stopped with its reservation intact. The Gemini test used a loopback fixture. No paid endpoints were called.
- 22 Android tests passed on an API 36 emulator, including editing rates, rejecting an unaffordable follow-up, reviewing the original estimate and invalidating the grant on a credential change. JVM checks cover separate reservations across approvals, concurrent admission, cancellations, corrupt storage, unknown rates and authorized fallback.
- API, lint and three layering checks passed. All 4,785 JVM declarations in 0.6.0 were retained. The isolated `0.6.1-local-spend` repository covers 27 libraries, both BOMs and 36 resolved classpaths. All ten apps passed Debug, Release and lint, including six R8 builds. The runtime consumer settled the first request and blocked another conversation sharing the account limit.

## ✅ E2 · Model routing and controlled fallback

[ModelRouter](../guides/harness.md#model-routing) selects compatible models within one approved direct profile. Only a confirmed first-request rejection can trigger one optional switch. The Demo stores a separate grant for new tasks. Cancelling a blocked HTTP read releases the task slot.

- 400 JVM tests passed and 55 environment-specific cases were skipped. Local mock endpoints exercised five model API formats. Tests checked redirects, connection loss, retry hints, approval waits, downstream errors, partial output, usage limits and tool execution counts.
- 21 API 36 emulator tests passed, including grant changes while queued, credential replacement and a real client switching to the approved alternative on a simulated 503. No commercial model calls were made.
- API and lint passed with all 4,785 JVM declarations from 0.6.0 retained. The isolated `0.6.1-local-routing` build covered 27 libraries, both BOMs, 36 classpaths and ten apps. A consumer test verified that revocation prevents even the credential lookup.

## ✅ E2 · Read-only run history

[Review a past run](../guides/personal-agent.md#run-history) from the original report, notification or attempt list. The Demo checks the conversation, task and run. Missing or ambiguous links never fall back to newer results. Local partial results remain distinct from successful reports and searchable history.

- 385 JVM tests passed, 55 environment-specific cases skipped. API, lint and all three layering checks passed. All 4,785 declarations from 0.6.0 remain available.
- A read-only API 36 emulator passed 11 Demo and nine UI tests. The original calculator result stayed visible after a follow-up. The next run stayed unread and pending approvals remained untouched. Embedded screenshots opened locally and the remote file loader was never called.
- The isolated `0.6.1-local-runs` build verified 27 libraries, both BOMs, 36 classpaths and ten consumer apps including independent UI and runtime usage.

## ✅ E2 · Authorized conversation search

[Conversation search](../guides/harness.md#conversation-search) recalls excerpts from completed turns after windowing. Account, conversation and task boundaries are applied before ranking. The Demo stores foreground provenance outside the model transcript and binds new task access at dispatch. Prior grants cannot be restored by toggling the feature back on.

- 379 JVM tests passed with 55 environment-specific skips. API, lint and all three UI layering tests passed. All 4,785 declarations in the 0.6.0 API baselines remain available.
- A read-only API 36 emulator passed 16 tests. Three history scenarios passed again after expanding the profile switch case. They covered credential replacement, sign-out, thread isolation and revocation during approval. The isolated `0.6.1-local-recall` build covered 27 libraries, both BOMs, 36 classpaths and ten apps. A separate client ran the packaged tool against mixed account and task records.

## ✅ E2 · Model history window

The [model history window](../guides/harness.md#history-window) selects whole turns for in-app models by message count or a host-supplied token estimate. The Demo keeps the setting off by default. The first turn, current input, pending approvals and pinned turns remain intact. Resuming follow-ups cannot restore earlier failed prompts or reset task usage.

- 369 JVM tests passed, including three UI layering checks. 55 environment-specific tests were skipped. Five in-app model formats used local simulated endpoints. API and lint checks passed. All 4,785 JVM declarations from 0.6.0 remain available.
- A read-only API 36 emulator passed 13 tests including setting persistence, tool discovery, loop detection and task authorization. The `0.6.1-local-history` build verified 27 libraries, two BOMs, 36 classpaths and ten consumer apps. A separate client using the packaged AARs selected 25 of 20,001 messages and left the original transcript intact.

Single-turn compression and generated summaries remain separate work.

## ✅ E2 · On-demand tool discovery

The development branch supports [local tool discovery](../guides/harness.md#tool-search). The first request omits deferred schemas. The next request includes matches. A new turn starts with the original tool list. Local simulated endpoints exercised OpenAI Chat Completions, OpenAI Responses, Anthropic Messages, Gemini and Ollama. Tests checked denied tools, approvals, task budgets and authorization revoked after discovery.

356 JVM tests passed, with 55 environment-specific skips. API, lint and five API 36 device checks passed. The isolated `0.6.1-local-discovery` consumer build verified 27 libraries, both BOMs, 36 classpaths and ten apps.

## ✅ E2 · Repeated tool calls

[Loop detection](../guides/harness.md#tool-loop-detection) is opt-in on the development branch. It counts actual local calls after approval, keeps the terminal tool event and records a stopped task as `TOOL_LIMIT`. In a local Ollama simulation the model made exactly three requests. The queue continued after the failed attempt.

351 JVM tests passed, including eight loop tests and three UI layering checks. 55 environment-specific tests were skipped. API and lint passed. Four API 36 device tests covered persisted results, follow-ups and approval revocation. The isolated `0.6.1-local-loops` build verified 27 libraries, two BOMs, 36 classpaths and ten consumer builds.

## ✅ 0.6.0 public search and scheduler additions

The 0.5.0 public API already provides `SecretStore`, tool approval, coroutine cancellation and standalone worker start history. The first 0.6.0 candidate added external search, approval budgets, pre-dispatch AUTO routing and task source links. Settings screens, key selection and separate background grants remain app decisions illustrated by the Demo.

This revision adds source dates, citation evidence, typed failures, optional call observations, host domain filters, a Bocha adapter and standalone worker receipts. Language, region, date windows, safe search and depth need provider-specific guarantees before a shared contract. Keep pricing, data freshness rules and trusted site lists in the application.

Verification of this revision

- API and lint passed. All 4,682 JVM declarations from the prior candidate were retained. A Java consumer compiled against that candidate ran unchanged on the new AARs. The offline run passed 342 tests, including all three UI layering checks, and skipped 55 environment-specific cases.
- The live keyless Wikipedia and DuckDuckGo tests passed separately. Bocha and paid services used sanitized examples and simulated responses. A loopback server received a single request even on HTTP 503 with an immediate retry hint.
- A read-only API 36 emulator passed ten Demo tests, six task UI tests, two history tests and four standalone WorkManager consumer tests. Maven checks covered 27 libraries, both BOMs, 36 dependency graphs and ten apps including the external search unit test.

On December 14, 2026 (Shanghai), [v0.6.0](https://github.com/JuneLeGency/ai-elements-kotlin/releases/tag/v0.6.0) shipped from `c9c2357`. The [release workflow](https://github.com/JuneLeGency/ai-elements-kotlin/actions/runs/49133750335) succeeded after retries for HTTP 429 during dependency downloads. The [documentation workflow](https://github.com/JuneLeGency/ai-elements-kotlin/actions/runs/49133750291) deployed the site. The APK matched the published SHA-256 and passed Android signature verification (version code 9).

Direct [Central](https://repo.maven.apache.org/maven2/io/github/junelegency/ai-elements-bom/0.6.0/) verification covered 27 AARs and 29 POMs, including both BOMs. All 56 files matched their checksums and had detached signatures. With the Gradle build cache disabled, the tagged consumer resolved 36 classpaths, ran the search test, built the standalone scheduler and personal agent, and compiled the combined app.

## ✅ 0.6.0 local checks (`c3bdaf1`)

Ship one traceable research workflow. Remove sample links from real retrieval results in the offline model and add optional tool text limits. Check offline access, source accuracy, upgrades, permission isolation, Android behavior, independent consumers, the APK and documentation. Prioritize loop detection, tool discovery and context management in E2. Keep F and D2 in scope. Defer more hosted search integrations. Responses remains optional, and publication does not depend on a live hosted search account.

Local build `0.6.0` passed the checks below. Check [GitHub Releases](https://github.com/JuneLeGency/ai-elements-kotlin/releases) and [Maven Central](https://central.sonatype.com/artifact/io.github.junelegency/ai-elements-bom) for distribution status.

- API, lint, R8 and version checks passed. The JVM run passed 334 cases and skipped 54 environment-specific tests. All JVM signatures in the 24 version 0.5.0 API baselines were retained.
- A read-only API 36 emulator upgraded from 0.5.0 to 0.6.0 with the same local signature. Version code changed from 8 to 9, the first installation time stayed unchanged and the app cold-started. CI signatures may differ. The test builds passed 15 Demo tests, six UI tests and both process recovery phases. Settings connected to the local scripted server over AI SDK, AG-UI, A2A and ACP.
- Local Maven verification covered 27 libraries, two BOMs, 36 classpaths, nine minimal consumers and one combined app. Debug, Release and lint passed. Exact matching found none of seven local test keys in the sources, candidate APK or 139 Maven files.

## 🟡 Configurable capabilities and asynchronous agents

[Architecture](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/design/harness-architecture.md) · [Implementation plan](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/design/harness-plan.md). The first milestone pairs an optional search library with independently authorized task execution. Web fetch, knowledge retrieval, native provider tools and long-running agent controls follow separately. The research modules target 0.6.0.

**The complete A–F scope remains active.** A (search) and B (revocable task grants) are implemented. C ([page reading and local knowledge](../guides/harness.md#research-tools)) passed local verification. D (native capability selection) and E (long-running work) have a first implementation. F (media and retrieval providers) remains in scope. The six prior Personal Agent workstreams apply across all milestones.

- The isolated `0.6.0-local-research` publication checked direct edges and scopes for 27 libraries in two groups and both BOMs. Nine minimal consumers passed 36 checks across Debug and Release compile and runtime classpaths. Only the web-fetch consumer loaded jsoup at runtime.
- Both new capabilities start disabled. Reading permission changes require a new grant for independent work. Existing model profiles, subscriptions and stored reports remain readable. New reports keep sources attached to their original run.

- API checks and lint passed. The main JVM run had 333 passes, 30 environment skips and no failures. A scripted model searched, waited for approval, read the published guide and checked local passages. The test verified persisted links and a cumulative budget. Gemini used its official endpoint. Separate checks against local Qwen3 4B covered Ollama and the OpenAI Chat, Responses and Anthropic Messages compatibility endpoints. Chat timed out during a concurrent build and passed alone with unchanged assertions and timeout.
- A read-only API 36 emulator passed 14 Demo and six UI cases. Settings connected to the local Pydantic AI scripted server over AI SDK, AG-UI, A2A and ACP. Checks covered unchanged profiles and selection, conflicting edits, revocation, source ownership and report interaction. The process-loss setup initially hit a startup ANR. Separate prepare and recover runs both passed. This does not verify a specific CLIProxyAPI deployment or the OpenAI and Anthropic cloud endpoints.

**D and E · first hosted adapter, 2026-12-13.** [Responses hosted search](../guides/harness.md#hosted-search) preserves the existing external default. Automatic selection runs before dispatch. The task runtime checkpoints a conservative reservation before sending, then settles against reported calls on clean completion. Successful search receipts and URL annotations use the same timeline and source model as local tools.

- Recorded Pydantic AI and Vercel SDK events passed, including URL position and continuation tests. Additional tests cover one-shot requests, HTTP 503, an interrupted stream, revoked permission and a mixed local/hosted budget. No direct OpenAI hosted search was run. Gemini and Anthropic native search, in-turn compression and fees for hosted tools remain open.
- Separate live Kotlin lookups passed for Exa, You.com, SearchApi.io with DuckDuckGo, Firecrawl v2 and Keenable v1. Keenable public access initially rejected the missing application title, then passed with the documented identifier. No credentials are embedded in the app.

- Final JVM checks passed 331 cases with 54 environment skips and no failures. The live searches above ran separately. API and lint checks, 27 POMs, both BOMs and 36 consumer classpaths passed. A two-slot task completed one hosted search and one local calculation. The last response offered no further search tool. Completed responses release unused slots immediately.
- The initial API 36 emulator startup timed out during a concurrent build. After fixing lifecycle collection in settings, 15 Demo cases and six UI cases passed. The settings flow connected to a local Pydantic AI server over AI SDK, AG-UI, A2A and ACP. Both phases of process recovery passed.

**Search expansion · 2026-12-13.** Added DuckDuckGo Instant Answers, Wikipedia, Exa, You.com, SearchApi.io and self-hosted SearXNG. The Demo supports per-run and per-query limits. Eight web engines share one SearchApi.io credential. The first emulator launch timed out during the build. All five settings and authorization cases passed on retry.

- Live Kotlin tests passed against DuckDuckGo Instant Answers and Wikipedia. Instant answers cover topics and definitions only.
- A temporary official SearXNG container returned 30 GitHub results. A separate DuckDuckGo web query was denied upstream. Both returned HTTP 200. Client fixtures distinguish engine errors from empty results. No persistent deployment or user-hosted HTTPS connection was tested.
- Exa, You.com and SearchApi.io started with offline mapping tests and later passed the live checks above. Independent Maven consumers compiled the public interfaces. See the [module guide](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/harness/harness-web-search/README.md).

**Initial verification · 2026-12-13.** The [web search module](../guides/harness.md#web-search) supports an app implementation, Brave LLM Context and Tavily. The Demo offers an offline index and a stored key per service. Search is off by default. Independent assistant and researcher tasks require an additional grant. The new [runtime check](../guides/personal-agent.md) can stop an already approved tool if its capability was revoked.

- API checks, lint and 299 JVM cases passed, including 64 runtime and three UI layering checks. 42 environment-dependent cases were skipped. Subsequent live checks of Brave LLM Context and Tavily Search both passed. Each Kotlin query returned one or two results, including a nonempty title and snippet.
- Isolated candidate `0.6.0-local-search` passed POM and BOM checks for 25 libraries. Seven minimal runtime classpaths and the combined integration build passed. The search consumer resolved only chat, core, harness-core and harness-web-search. Both languages and 25 API modules built locally.

A dedicated read-only API 36 emulator passed all 23 Demo cases on the final build, plus both phases of the process-loss test. These covered key storage, provider changes, pending approvals, task routing, delivery and A2A with the offline Pydantic AI reference service. A settings publication race found in the initial run was fixed before repeating the suite. Two physical phones and extended vendor background execution remain separate checks.

## 0.5.0 release

[Demo background checks](../develop/demo-app.md#try-background-work) cover scheduling, cancellation and delivery diagnostics. The release workflow verifies the independent background-work consumer before publishing.

## Android background guidance

The [Demo guide](../getting-started/installation.md#background-guide) refreshes on resume and opens settings only on request. Xiaomi 17 Pro Max (HyperOS 4), Xiaomi 12 Pro and Pad 6S Pro (HyperOS 3) resolved the auto-start, battery usage and standard settings intents. Resolution checks do not establish delivery or vendor-specific process recovery. Other brands use tested routing rules with manual fallbacks.

## Standalone Android scheduling

The [scheduler BOM](../getting-started/installation.md#background-work) covers plain jobs and the two optional agent artifacts. The plain consumer resolved only `ai-elements-scheduler` from this project. On API 35, the host tests covered one-time, expedited, unique periodic and cancellation paths. Three 30-second one-time probes started in a fresh process after about 53 seconds. This validates process recreation on that emulator. Exact timing and device-specific battery policies need separate testing.

## ✅ Component styles and upstream interaction patterns · device verification

The UI library keeps its existing Material defaults. Host apps can set [a preset or a single role](../guides/element-styles.md) independently of theme, protocol and runtime. The Demo shares one preference between Appearance and the component gallery. Existing consumers opt into the visual layer without a new artifact. The [upstream comparison](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/design/ai-elements-frontend-parity.md) distinguishes the 21 web patterns from the Android usage scenarios. New examples include [agent work and traces](../components/agent-structure.md#agent-work-queue) and [code review](../components/content.md#code-review).

On a disposable API 35 emulator, 68 examples rendered across four styles and two color modes (544 layouts). Five acceptance cases exercised saved preferences, a pending approval, the draft, filter preservation and large text. The UI suite ran 49 regular tests. The opt-in screenshot case and both TalkBack cases ran separately. The generated UI suite ran 10 tests. The [design notes](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/design/material-element-styles.md) explain the visual references and accessibility boundaries. These checks cover the source build, independently of Maven release status.

## ✅ Documentation and handset acceptance · local verification

Start with [three integration paths](../getting-started/choose.md). The 0.5.0 BOM includes the [personal agent](../guides/personal-agent.md) and scheduling modules. Both languages include the sample, API links and task screenshots. The site build checks the language menu, reciprocal sitemaps, search indexes, assets and deep links.

On a Xiaomi 17 Pro Max (API 37), isolated test packages passed the standalone offline sample, 18 task and automation tests, two A2A tests using the reference server's scripted model, and the PDF viewer and retry tests. The A2A tests verified task context, consent, completion and duplicate import on one handset. They do not measure cross-phone roaming, battery use or long-term background survival. An API 35 stress run exposed a Compose test rule applying recomposition from a worker thread after PDF loading. The element tests now use the queued v2 test dispatcher. The PDF checks wait for both rendered images and retry a failed load with fresh bytes. See [test instructions](../develop/testing.md) and [CI and Pages runs](https://github.com/JuneLeGency/ai-elements-kotlin/actions/workflows/ci.yml) for deployment status.

## ✅ Independent adoption and device continuity · local verification

Keep the three integration paths in [GOAL.md §0](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/GOAL.md) independently viable. Exit criteria for this pass are an offline consumer with targeted follow-ups and recovery, a visible handoff from one configured A2A endpoint to a second client, verified user decisions, and no duplicate submission across import, failure or restart. Check the real task UI, isolated Maven consumers, API compatibility and bilingual guides. Record the verification environment explicitly.

API compatibility, lint and the Demo release build passed. The JVM report recorded 302 passes and 21 environment-dependent skips. The standalone offline sample passed its inbox, approval, chat continuity and queued follow-up test. A physical tablet originated two requests. An isolated emulator used the Demo to verify the original task and context, reject a mismatch and answer one request. The other was cancelled. The tablet reconnected and observed both terminal states. The API 36 regression run passed 25 Demo tests and the two process recovery phases with the same deadlines after reducing emulator rendering load. See the [acceptance record](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/design/personal-agent-plan.md) for limits.

## Composable personal agents · local acceptance

The [implementation plan and acceptance cases](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/design/personal-agent-plan.md) track the full feature set. A–F group the 0.5–0.9 design milestones by capability. The second pass adds targeted conversation control, local checkpoints, renewed approval, cumulative budgets, event subscriptions and A2A handoff. The acceptance record distinguishes emulator, physical device and local reference-service coverage. Release numbering is separate. The [SDK guide](../guides/personal-agent.md) covers assembly and recovery.

| Workstream | Implementation | Verification |
| --- | --- | --- |
| A · Independent tasks | Optional `harness-runtime`, stable task/run identity, bounded dispatch, atomic file snapshots and per-request decisions | TaskRuntimeTest, FileTaskStoreTest |
| B · Compose and Demo | Classic/Personal, single/multiple chats, inline/background/automatic execution, task center, attention cards and inbox | AgentTasksTest, PersonalTasksTest, TaskAlertsTest |
| C · Reuse | Standalone offline sample, public BOM and Maven consumer, English and Chinese guides | API, sample, documentation and consumer builds |
| D · Routing | Model-selected workers, host intent classification, scope checks, turn-specific receipts, wait detachment, bounded context | TaskRouterTest |
| E · Ongoing work | WorkManager and condition triggers, quiet windows, channel receipts, isolated memory and plans, resource and model budgets | TaskTriggersTest, TaskDeliveryTest, TaskPolicyTest, SpeechSchedulerTest, memory and planning tests |
| F · Remote execution | Agent card discovery, skill filter, endpoint selection, context binding, checked cancellation and reattachment | LiveA2aTest, TaskDeviceTest and DeviceHandoffTest against the reference service |

The second pass checked 23 published library descriptors and the BOM in an isolated Maven repository. Six consumers passed debug, minified or standard release builds as configured, and lint. The independent consumers check exact artifact resolution. The UI accepts a neutral `AgentTaskView`. The app chooses a runtime, storage and execution policy. Standalone scheduling is usable without a runtime or Compose. See [module selection](../getting-started/installation.md).

**Decision.** A ChatController owns a single streamed conversation. WorkManager owns scheduled wake-ups. Neither owns a durable set of runs, each with a distinct parent, decision and delivery ledger. The optional runtime composes both with existing reducers, approvers and capabilities. Keep the storage schema local and the network bindings standard. Multiple devices rely on A2A task identity. No process or shell migration is implied.

## Positioning

AI Elements for Kotlin is the **UI layer and protocol clients** for AI apps on Android, the Compose
counterpart of Vercel AI Elements. It supports two deployment modes that share one UI:

| Mode | Where the agent runs | What the app uses |
|---|---|---|
| **Frontend-only** | Server: Pydantic AI + Pydantic AI Harness (or any AI SDK / AG-UI / A2A agent) | `ai-elements-ui` + core protocol clients |
| **In-app harness** | On the device | the `io.github.junelegency.harness` artifacts (mirroring Pydantic AI Harness), the built-in loop or Koog |

Server examples use Pydantic AI + Harness. The in-app loop or Koog can power the same Compose UI and optional task runtime.

## Module layout (target)

| Module | Role | Depends on |
|---|---|---|
| `ai-elements-chat` | Chat models, controller, events and backend contracts; no networking or Compose | kotlinx |
| `ai-elements-core` | Protocol clients (AI SDK, AG-UI, MCP), model APIs, agent loop, capabilities (`SubAgents`, `Skills`), OAuth | chat, kotlinx, OkHttp |
| `ai-elements-ui` | Compose elements, theme | chat |
| `ai-elements-a2a` | A2A through the official `a2a-java-sdk` (optional: protobuf, Gson, desugaring) | core |
| `ai-elements-acp` | Agent Client Protocol through the official ACP Kotlin SDK (optional: Ktor, kotlinx-io) | core |
| `harness/*` (group `io.github.junelegency.harness`) | The in-app agent harness, one artifact per capability (see W2b) | core |
| `ai-elements-koog` | Koog agents streaming into the UI; capabilities as Koog tools | core |
| `ai-elements-mermaid-native` | Mermaid via Compose Canvas (optional) | ui |

## Workstreams

### W1 · Protocol clients (open specs)

| Item | Library / spec | Status |
|---|---|---|
| AI SDK 6 UI Message Stream: full `UIMessage` history, tool approval (`tool-approval-request` → `approval-responded`), client-side tools, preliminary output, `UIMessage` sub-agent output, metadata | AI SDK 6 | ✅ live (LiveHarnessServerTest) + recorded fixtures (RecordedProtocolTest) |
| AG-UI 1.0: frontend tools, interrupts + `resume`, `SUBAGENT_*`, state / activity (JSON Patch), steps, `RUN_FINISHED.usage` | AG-UI 1.0, official `kotlin-core` types, `kotlin-json-patch` | ✅ live 5/5 + recorded fixtures incl. official-encoder SUBAGENT/STATE_DELTA/ACTIVITY/usage |
| ✅ decoding on the official `com.ag-ui.community:kotlin-core` types. ⬜ upstream PR for `SUBAGENT_*` / `ACTIVITY_*` and the kotlinx-datetime 0.7 fix (#2772) | ag-ui Kotlin SDK | ⬜ |
| MCP 2026-07-28 stateless + legacy session fallback, `Mcp-Method` / `Mcp-Name` / `x-mcp-header`, progress, OAuth discovery (RFC 9728 / 8414 / 7591 / 8707) | hand-written (official Kotlin SDK stops at 2025-11-25); switch when it ships 2026-07-28 | ✅ live vs official `mcp` 2.2 (stateless) and `mcp` 1.x (legacy fallback) + unit tests; OAuth ✅ live against the official `mcp` SDK OAuth server (`server/mcp_auth_server.py`: 401 → RFC 9728 → RFC 8414 → RFC 7591 → code + PKCE S256 + RFC 8707 → token → call → refresh) |
| A2A 1.0 (0.3 compatible) as provider and as sub-agent | official `a2a-java-sdk` + its Android HTTP client | ✅ live 3/3 against the official Python `a2a-sdk` |
| Agent Client Protocol v1 as provider: sessions per conversation (`session/load`), updates, permissions, `session/cancel`, plans, client file system | official ACP Kotlin SDK 0.30 (stdio; SDK WebSocket transport until the spec's Streamable HTTP lands) | ✅ fixtures recorded with the official ACP Python SDK client (`AcpRecordedTest` 5/5), live stdio + WebSocket vs the Pydantic AI Harness ACP adapter (`LiveAcpTest` 2/2), demo E2E (`acp_planThenPermission_inOneSession`) |

### W1b · Human in the loop

One neutral model (`ToolApprover.decide` / `input`, `ToolDecision`, `InputRequest` / `InputResponse`,
`ChatState.inputRequests`) behind every protocol's approval and "ask the user" mechanism; the UI
(`Confirmation`, `InputRequestCard` / `SchemaForm`) never knows which protocol asked.

| Item | Spec | Status |
|---|---|---|
| Approve / deny tool calls | AI SDK 6 tool approval, AG-UI interrupts, on-device `requiresApproval`, MCP apps | ✅ (since W1) |
| Approvals offer only what the protocol carries back (`ApprovalAnswers`) | AI SDK: reason; ACP: yes / no; AG-UI and on-device: reason + edits | ✅ |
| Deny with a reason, edit arguments before approving | AG-UI approve-with-edits resume payload `{approved, editedArgs, reason}` (as Pydantic AI advertises it); AI SDK 6 `approval.reason`; on-device loop | ✅ fixtures (`RecordedProtocolTest`), unit (`HumanInTheLoopTest`), UI (`ElementsTest`), E2E on the reference server (`agUi_interrupt_editArgumentsBeforeApproving`, `aiSdk_approval_denyWithAReason`) |
| Agent asks the user (form from a JSON Schema, URL, confirmation) | AG-UI interrupts with `responseSchema` (resume `resolved` + payload / `cancelled`, `expiresAt`) | ✅ fixtures from the official `ag_ui` encoder |
| MCP elicitation (form and URL modes) | 2026-07-28 `InputRequiredResult` (SEP-2322: `inputResponses` + `requestState`, up to 10 rounds); 2025-xx `elicitation/create` on the session stream | ✅ fixtures + live on both eras (official `mcp` 2.x and 1.x SDKs); E2E: on-device agent → MCP `book_table`, edited approval, then the elicitation form |

### W2 · Agent capabilities (Harness parity)

| Capability | Contract (same as Pydantic AI Harness) | Status |
|---|---|---|
| Sub-agents | `delegate_task(agent_name, task)`, static roster instruction | ✅ unit tests (nested run, shared approver); on-device real-model run pending |
| Skills | Agent Skills `SKILL.md`; `load_capability(id)` → `# Skill: <name>` | ✅ unit tests (parse rules, zip install, zip slip) |
| MCP tools | `<server>__<tool>`, approval unless `readOnlyHint` | ✅ live (McpToolset across servers, failure isolation) |
| Planning | `write_plan`, `read_plan`, `add_task`, `update_task_status(es)`, `remove_task` | ✅ `harness-planning` |
| FileSystem | `read_file`, `write_file`, `edit_file`, `list_directory`, `search_files`, `find_files`, `create_directory`, `file_info` | ✅ `harness-filesystem` (+ SAF mounts) |
| Shell | `run_command`, `start_command`, `check_command`, `stop_command` | ✅ `harness-shell` + `harness-sandbox-proot` |
| Memory | `write_memory`, `read_memory`, `delete_memory`, `search_memory` | ✅ `harness-memory` |
| Koog adapter | Koog agent → `ChatBackend`; capabilities → Koog tools | ✅ `ai-elements-koog` (`KoogBackend`, `KoogTool`, JSON Schema → Koog descriptors) on Koog 1.3.0; tests on Koog's mock executor (tool events, approval); demo "Run on JetBrains Koog" switch (Koog OpenAI / Anthropic / Ollama clients on Ktor OkHttp) ✅; real-model E2E written (opt-in `-e ollama`), not yet green: local Ollama is CPU-only (~0.3 tok/s) |
| (Planning, FileSystem, Shell, Memory move to the harness group, W2b) | | |

### W2b · In-app harness (group `io.github.junelegency.harness`)

A separate Maven group under `harness/`, one artifact per capability. Each implements the
`Capability` / `AgentTool` contract of `ai-elements-core` with the tool names and semantics of
Pydantic AI Harness, so on-device and server agents behave and render alike. The capability set
covers what OpenMinis offers on Android, **re-implemented** (OpenMinis is GPL-3.0: its code is
reference only, never copied).

| Artifact | Capability | OpenMinis counterpart | Status |
|---|---|---|---|
| `harness-core` | `AgentHarness`: model + capabilities → `ChatBackend`; local / remote sub-agents, `maxDepth`; `ModelBinding` for any provider | agent loop | ✅ unit tests; the demo runs on it |
| `harness-filesystem` | Workspace + SAF-mounted folders: `read_file`, `write_file`, `edit_file`, `list_directory`, `search_files`, `find_files`, `create_directory`, `file_info` | file tools, mounted folders | ✅ workspace (5 tests: format, hashes, sandbox, protected, approvals); SAF mounts at `/mnt/<name>` (`SharedFolders`, `Mount`/`FolderNode`) ✅ unit test + E2E through the system picker on emulator |
| `harness-shell` | `run_command`, `start_command`, `check_command`, `stop_command` over a pluggable `ShellRuntime` | `shell_execute` | ✅ 4 tests (Harness output format, timeout, background, approval by isolation) |
| `harness-sandbox-proot` | Alpine Linux via upstream proot (separate process, GPL-2 binary + source offer), rootfs downloaded on first use | proot sandbox | ✅ reproducible NDK build (`native/build-proot.sh <abi>`, arm64-v8a + x86_64; the Alpine image follows the device ABI); in-app test on emulator (targetSdk 36): install + commands + shared /workspace; `apk add python3` verified |
| `harness-memory` | `write_memory`, `read_memory`, `delete_memory`, `search_memory` (file store) | memory tools | ✅ 4 tests; `<memory>` injection via `Capability.context()` |
| `harness-planning` | `write_plan`, `read_plan`, `add_task`, `update_task_status(es)`, `remove_task` | — | ✅ 3 tests; live `data-plan` via `ToolCallContext.data` |
| `harness-browser` | Harness browser tools (`navigate`, `snapshot`, `click`, `type_text`, `press_key`, `select_option`, `hover`, `wait_for`, `get_text`, `scroll`, `go_back`, `go_forward`) on an off-screen WebView | `browser_use` | ✅ in-app E2E on emulator (form fill + submit + history) |
| `harness-device` | Device info, clipboard, calendar, contacts, location, alarms / timers, notifications (runtime permissions via `PermissionGate`, approvals for changes) | device integrations | ✅ on-device test against the real providers |
| `harness-speech` | `speak` / `stop_speaking` on the platform TextToSpeech (speech input stays in the UI: `SpeechInput`) | speech | ✅ on-device test (emulator TTS) |
| `harness-runtime` | Task execution, routing, resource limits, recovery, decisions and delivery receipts | harness-core | TaskRuntimeTest, TaskRecoveryTest, TaskRouterTest, TaskDeliveryTest |
| `harness-scheduler-runtime` | Optional task bridge and event monitors | harness-scheduler, harness-runtime | TaskTriggersTest, PersonalAutomationTest |
| `harness-scheduler` | `schedule_task` / `list_scheduled_tasks` / `cancel_scheduled_task` on WorkManager; `ScheduledAgentHost` on the Application; headless runs (`runHeadless`) deny approval tools; result notification | scheduled agents | ✅ E2E on emulator (real WorkManager, offline provider) |

### W3 · Reference server (`server/`)

| Item | Status |
|---|---|
| Pydantic AI 2.51 + Harness 0.36: `Planning`, `SubAgents(researcher, writer)`, `Skills(../skills)`, MCP toolset with approval | ✅ |
| AI SDK 6 (`/api/chat`) and AG-UI 1.0 (`/api/agui`): approvals verified (tool-approval-request / interrupt) | ✅ |
| Plan mirrored as `data-plan` (AI SDK) / `STATE_SNAPSHOT` (AG-UI) | ✅ |
| MCP server (official `mcp` 2.2, both eras) at `/mcp` | ✅ verified with curl |
| A2A agent (official `a2a-sdk` 1.1, 1.0 + 0.3 compat) at `/a2a` | ✅ |
| Keyword-scripted offline model exercising every capability (for fixtures and E2E) | ✅ |
| Real-model runs | ⬜ not yet run end to end with a hosted model; the server takes any OpenAI-compatible endpoint (`AGENT_BASE_URL`, `AGENT_API_KEY`, `AGENT_MODEL`) or a Codex sign-in (`CODEX_AUTH_FILE`) |

### W4 · UI elements

| Item | Status |
|---|---|
| `Subagent` element (nested run, live activity, nested approvals) for `delegate_task` / AG-UI subagents / AI SDK `UIMessage` outputs | ✅ component tests 10/10 on emulator; Gallery sample |
| Tool titles (`title`), preliminary output, skill and MCP badges in `ToolCall` | ✅ |
| AG-UI state / activity rendering (`state.plan` → `Plan`) | ✅ `DataPartView` renders the `state` part's `plan` / `task` / `chain-of-thought` keys (rest as JSON), activity types case-insensitively; component test + AG-UI E2E (server STATE_SNAPSHOT → Plan) |
| A2A agent card view (extend `Agent`) | ✅ `description` + `toolsTitle` (skills) |
| User-journey review (phone + tablet): first launch, history, provider, reply, approval, settings, components | ✅ `UxWalkthroughScreenshots` (opt-in `-e ux true -e size phone\|tablet`); fixed: top-left new-chat FAB → top bar + bottom of the drawer, approval answers (5 buttons → Deny / Allow + menu), reply actions (6 icons → 4 + menu), duplicate token chip, starter prompts, provider subtitles, English-only offline replies, HITL / agent terms in zh-CN / zh-TW / ja |
| UI review matrix (GOAL W4 DoD): light/dark × en/zh-CN/zh-TW/ja × phone/tablet | ✅ `ScreenshotMatrixTest` (opt-in `-e screenshots true`, `-e size tablet` after `wm size 2560x1600`); 16 shots reviewed: translations, dark Mermaid/code, list-detail tablet layout OK. An early collapsed-table/diagram artefact was the Compose test clock (streaming fade-ins frozen during `Thread.sleep`); the test now advances `mainClock` first — all 16 shots correct |

### W4b · Generative UI (open specs)

Agents that return interface, not just text. Layering: `ai-elements-ui` knows no UI format;
`ai-elements-genui` holds the A2UI component model + catalog (Compose) that JSX compiles onto; transports map onto neutral data parts in `core` / `a2a`; MCP Apps (host side, needs the MCP
client) is its own artifact.

| Item | Spec / reference | Status |
|---|---|---|
| `WorkflowCanvas` slots: custom node content, toolbar / panel | AI Elements canvas, node, controls, panel, toolbar | ✅ `nodeContent`, `nodeToolbar` (on selection), `panel`, per-node `size` / `data`, temporary edges; component test |
| `ai-elements-genui` base: component catalog (Material, app-extensible), data scopes, actions | A2UI v1.0 catalog model (the shared base; JSX compiles onto it) | ✅ `A2uiCatalog` (`Basic` + `extend`), `ComponentScope`, `DataContext` |
| `JsxPreview`: streaming-tolerant JSX subset compiled onto A2UI components, bindings only (no code execution) | AI Elements `jsx-preview` (`react-jsx-parser`) | ✅ `JsxCompiler` (catalog + HTML tags, inline Markdown runs, handlers → actions, every-prefix streaming test), `JsxPreview` (state kept across stream updates), `jsxCodeBlocks()` for ```` ```jsx ```` fences via the new `AiElementsRenderers.codeBlocks` extension point; unit 5/5, emulator 2/2 |
| A2UI surface: messages → surface model, data binding, user actions; transports (AG-UI, A2A) → `DataPart` | A2UI v1.0 (release candidate), the official cross-language conformance suite, the Basic Catalog's 43 examples, `@ag-ui/a2ui-middleware`, the A2UI A2A extension | ✅ renderer (conformance: expressions 39/39, data model 41/41, message processor 22/22; 2 strict-schema cases are the validator's; fixed 8 spec gaps incl. component cycles → atomic rollback); transports ✅ AG-UI `a2ui-surface` activities ⇄ `forwardedProps.a2uiAction`, A2A `application/a2ui+json` parts + `a2uiRendererDataModel`, AI SDK `data-a2ui`, all onto neutral `DataPart.A2UI`; `a2uiRenderer()` + `ChatController.send(action)`; live server (`server/a2ui_demo.py`) + demo E2E ✅ (`CapabilitiesFlowTest` AG-UI and AI SDK form round trips, also passing with gpt-5.5 as the server model); A2A live ✅ (`/concierge` agent with the A2UI extension on its card, `LiveA2aTest.a2uiSurface_andActionRoundTrip`); recorded fixtures `agui|aisdk/hotel*.sse` validated by the official `a2ui-core` |
| MCP Apps host (`ai-elements-mcp-apps`): `ui://` resources, sandboxed WebView, `ui/*` JSON-RPC bridge | MCP Apps 2026-01-26 + official `ext-apps` 2.0.3 SDK | ✅ `McpAppBridge` (replays an official `App` ↔ `AppBridge` session, `server/mcp_apps/record_fixtures.mjs`; visibility, approval, link, CSP-injection and resource checks; unit 5/5), `McpAppSandbox` (origin per server, CSP header, message port), `McpAppView` / `McpAppsHost` (sessions survive scrolling, root-level dialogs, full screen); core: negotiation, `_meta.ui`, app-only tools hidden, `DataPart.MCP_APP` / `MODEL_CONTEXT`; live `LiveMcpTest.modernServer_mcpApps` (official Python SDK); emulator `McpAppsTest` (official-SDK view: render, approved write, app-only refresh, CSP block, `ui/message` + model context); real model: `CodexLiveTest.chatgptSubscription_mcpAppOnDevice` (gpt-5.5 on a ChatGPT subscription picks the MCP tool, the view renders) ✅ |

### W5 · Demo app

The demo is a showcase of both modes, switchable per conversation:
- **In-app harness**: a Kotlin agent on the device with the `harness/*` capabilities (files, Linux
  sandbox, memory, planning, browser, device) over any model API (OpenAI, Anthropic, Gemini, Ollama,
  ChatGPT / OpenRouter sign-in).
- **Pure client** (like the Codex and Claude mobile apps): the agent runs remotely — an AI SDK or
  AG-UI server (e.g. `server/`), or an A2A agent — and the app only renders sessions, approvals,
  plans, sub-agents and artifacts.

| Item | Status |
|---|---|
| Backend picker: in-app harness · AI SDK server · AG-UI server · A2A agent · direct model API | ✅ provider kinds incl. A2A; remote servers get device-only tools, the in-app harness gets skills + sub-agents |
| Settings: MCP servers (add, test, tools, approval policy, OAuth sign-in), Skills (bundled + zip import), Agents (sub-agents, remote A2A agents) | ✅ verified on emulator (MCP 2026-07-28 connect, 5 tools; live A2A card); MCP OAuth flow verified live against the official SDK's authorization server (library level; the in-app browser step is the same `OAuthClient` flow) |
| Composer sheet to toggle MCP servers / skills / agents per chat | ✅ `CapabilitiesSheet` (composer button, badge count) |
| Bundled skills from `/skills` (shared with the server) | ✅ `bundleSkills` Gradle task |
| E2E on emulator and Xiaomi Pad: every capability over each protocol | 🟡 emulator: CapabilitiesFlowTest 4/4 (AG-UI delegation + interrupt approval, AI SDK skill + plan, A2A), AgentFlowTest, SandboxTest, BrowserTest, DeviceToolsTest, SpeechSchedulerTest 3/3, SharedFoldersTest (system picker); Xiaomi Pad and in-app harness with a real model pending (local Ollama too slow; Codex needs the authorized account) |

### W6 · Library structure

Public launch (2026-10-09): ✅ keep the existing repository and GitHub Pages project site; add Chinese onboarding and all component examples alongside English. Prepare Central publication of the 20 libraries and BOM. Previous library/API/device checks remain the baseline; validate changed documentation and release automation. Local bilingual site validation passes for 92 guide pages and 20 API modules; the 65 translated component examples match the compiled English catalog. ReleaseScreenshotsTest passes on the emulator and supplies four English/Chinese light/dark screenshots. All 103 fetched Git commits pass the secret scan (one reviewed vendored-JavaScript false positive is narrowly excluded). Repository is public and main contains the bilingual launch commit. GitHub Pages uses Actions with PAGES_ENABLED=true. Central namespace io.github.junelegency is Verified; all four publishing/signing secrets are configured. The RSA-4096 signing public key is published on keyserver.ubuntu.com (fingerprint 5D26B0524F9F077915D31EB6789B9FAC6C80D696). Remote CI #52 passes: API/unit/lint/R8, all four isolated Maven consumers, 85 reported emulator test cases, bilingual documentation and Pages deployment. The hosted Chinese landing page loads with the correct language and real screenshots. Maven Central and GitHub Release v0.3.0 are published: all 20 libraries plus BOM, sources, API documentation, Gradle metadata and signed POMs are publicly available. All 21 downloaded POM signatures verify against the published key. The release gate archives instrumented-test XML outputs as well as server logs. Tag CI reports 75 passing cases and 10 opt-in cases; the first attempt hit a system-picker selector failure in SharedFoldersTest, while the same-commit main CI, local single-case run and full tag rerun passed without removing checks. The follow-up development test handles DocumentsUI starting directly in storage or restoring a directory, avoiding a mandatory device-label click while preserving all SAF file assertions; the real emulator case passes three consecutive local runs. A failed full-suite hierarchy later identifies a Pixel Launcher ANR obscuring DocumentsUI; an emulator-only UI Automator watcher closes only that exact launcher dialog and leaves target-app failures visible. Chinese source images now point directly to shared assets so GitHub Markdown can display them; README links use the hosted documentation.

| Item | Status |
|---|---|
| Review module and package layering: core packages by concern (`chat`, `protocol.aisdk`, `protocol.agui`, `provider.*`, `http`, `agent`, `mcp`, `skills`, `auth`, `config`) | ✅ 98 unit tests + 11 live tests green after the move |
| README, CHANGELOG, NOTICE (a2a-java-sdk, kotlin-json-patch, proot) | ✅ |
| Documentation site: Zensical (`zensical.toml`, `docs/`), code from compiled `DocsSamples.kt` sections, Dokka API under `/api`, screenshots from `ScreenshotMatrixTest`; built in CI | ✅ builds locally and in CI; ✅ published on GitHub Pages with English and Chinese entry paths |
| API reference and CI | ✅ Dokka 2.2 over every published module (`./gradlew :dokkaGenerate`); CI: unit tests, lint, publish, Dokka, emulator E2E (x86_64, now with a bundled x86_64 PRoot) |
| Open-source readiness | ✅ CI green end to end (unit, lint, release build with R8, Maven Local, docs; emulator E2E with the reference server: demo 42, ui 30, genui 4, notifications 3 tests, and `tools/check-android-test-results.py` fails a run whose test process died with 0 tests — it had hidden a crashed demo run); release workflow on `vX.Y.Z` tags (Maven Central + GitHub release with the demo APK); Pages deploy behind `PAGES_ENABLED`; CODE_OF_CONDUCT, issue / PR templates, Dependabot, README badges, [releasing guide](../develop/releasing.md); demo-only provider presets out of the library. ✅ Central namespace + signing secrets, public repository, Pages and v0.3.0 publication |
| First release readiness (2026-10-07) | ✅ local validation: 20 BCV baselines + negative drift check; unit tests 237 (36 opt-in skips, no failures), lint and demo R8 release; isolated Maven consumers (UI-only, pure client, in-app agent, all integrations) debug + R8 release + lint; all 65 component examples compile against published AARs; 45 guide pages / 20 non-empty Dokka modules and links checked; emulator API 37 ElementsTest 33/33 and reference-server CapabilitiesFlowTest 10/10. Release validator 5/5 and actionlint pass. One transient Compose hierarchy failure passed both isolated and full reruns; recorded, not hidden by a skip. Remote CI, Central namespace/signing and Pages deployment still require maintainer release execution. |
| Public API tracking (API review, GOAL W6) | ✅ Official BCV 0.18.2 tasks wired to AGP public release AAR artifacts (no custom ABI parser); all 20 library baselines generated. Negative check rejects a removed declaration. Compatibility policy freezes existing model signatures and sealed/enum branches. SSE events, JSX compiler and expression parser are internal; native Mermaid is explicit opt-in. |
| One-line integration and samples | ✅ `Chat(controller)` / `rememberChat(backend)` (component test); `samples/pure-client` (verified on emulator against the AG-UI server) and `samples/in-app-agent` |
| Protocol-independent UI layer and extension points | ✅ `ToolKind` / `source` in the model, conventions mapped in `core`; UI imports only `core.model` / `core.chat` (enforced by `LayeringTest`); `LocalAiElementsRenderers` + `LocalFileLoader` (component test); core 1 new test class, ElementsTest 13/13, demo E2E 20/20 on emulator |
| Agent's computer (Manus-style) and replay | ✅ tool categories (ACP `ToolKind`) set upstream, fixtures recorded from the Harness ACP adapter and AI SDK server (`read_file`); `AgentComputerCard` / `AgentComputerPanel` / `AgentComputerScaffold` (side pane ≥ 720dp, bottom sheet below); AG-UI event log per the serialization spec with replay through the same parser (`RecordedProtocolTest`); ElementsTest 28/28 on the tablet |
| Terminal output, log compaction, ACP replay, long content | ✅ `TerminalText` (ECMA-48 / xterm subset) with fixtures recorded from `ls`, `git`, curl and Rich; `AgUiEventLog.compact` ported from the reference `compactEvents` and checked against its test cases and recorded runs; ACP `session/load` replay (fixture from the Harness adapter, live over WebSocket); phone portrait (sheet), phone landscape and tablet (side pane) reviewed from screenshots; 300 steps / 20 000-line output test; ElementsTest 29/29 on the tablet |
| Component catalog, categories and JSX | ✅ Components screen in ten categories (FilterChip per group), 65 samples incl. agent's computer, forms, JSX ×5, A2UI, media, voice mode; docs **Components** section generated from device screenshots of the same samples (`ComponentCatalogScreenshots`, `tools/build-component-docs.py`); JSX `select`/`Tabs`/JSON literals with unit tests; `GalleryTest` and a JSX end-to-end test on the tablet |
| Artifact split: `ai-elements-chat` (models + controller) under both `ai-elements-core` and `ai-elements-ui` | ✅ UI runtime classpath has no OkHttp / AG-UI / JSON Patch; all modules build, lint clean, ElementsTest 14/14, demo E2E 11/11 |

## Decisions log

- Keep [identity instructions](https://developers.openai.com/api/docs/guides/prompt-engineering) independent of tools, credentials and memory. Use the existing harness instruction path for the selected recipient. See [Pydantic AI instructions](https://pydantic.dev/docs/ai/core-concepts/agent/), [Agents SDK local context](https://openai.github.io/openai-agents-python/context/) and [Langfuse prompt versions](https://langfuse.com/docs/prompt-management/features/prompt-version-control). Local version selection needs no hosted prompt service or custom transport.

- [Pydantic AI Memory](https://pydantic.dev/docs/ai/harness/memory/) and [LangGraph long-term memory](https://docs.langchain.com/oss/python/langgraph/add-memory) both let the host choose the namespace. Reuse the existing Markdown store, scope hierarchy and version checks. Keep the selected endpoint and credential binding in the host. Store no model credentials in the notebook. Import only a reviewed version into an absent destination.

- Follow [Pydantic AI Background Tools](https://pydantic.dev/docs/ai/harness/background-tools/) for independent work, cancellation and refusing early final answers. Android uses the existing five direct client loops. While a slow read is running, allow one additional billed request with a provisional tool response. Keep only independent read calls. Publish and checkpoint actual native results only. The Python run queue is unavailable to this Kotlin client.
- The persona audit found that memory mutations lacked the approval flag. Cover approval, denial, role instructions and memory boundaries after the background loop change. Keep legacy notebooks in place pending a user-controlled migration.

- [Background Tools](https://pydantic.dev/docs/ai/harness/background-tools/) and [Step Persistence](https://pydantic.dev/docs/ai/harness/step-persistence/) guide this stage. The Python run queue is unavailable inside the Kotlin client. Use structured coroutines to overlap adjacent independent reads in one provider step. Join before the next model request so each API receives its own tool responses in request order. Preserve settled native tool exchanges in app-private storage on explicitly restartable runs. No synthetic user prompts, provider retries or detached host jobs.

- E2 spend follows [Pydantic AI Spend](https://pydantic.dev/docs/ai/harness/spend/) with explicit rates and strict handling of missing prices. Its Python stores cannot share Android task lifetimes. Reuse the existing local snapshot writer and JVM decimal arithmetic for a single-process ledger. Keep price data with the host so private deployments and model aliases do not inherit public rates. Gate each provider step before local tools can run, since downstream Flow collectors can lag behind a buffered producer.

| Date | Decision | Why |
|---|---|---|
| 2026-10-07 | First public release preserves unmarked APIs even in 0.x; use official BCV tasks on release AARs to bridge AGP 9 discovery, retain current data-class and sealed model contracts | User requested library compatibility from first publication; no custom ABI parser |
| 2026-09-27 | No private wire formats; recorded in AGENTS.md | User requirement |
| 2026-09-27 | Server on Pydantic AI Harness capabilities, latest versions | Best practice, no hand-rolled agent features |
| 2026-09-27 | JSON Patch: `io.github.reidsync:kotlin-json-patch` | Same library as the AG-UI Kotlin SDK |
| 2026-09-27 | MCP: keep the hand-written dual-era client | Official Kotlin SDK lacks 2026-07-28 |
| 2026-09-27 | A2A: official `a2a-java-sdk` in an optional module | Official A2A 1.0 SDK; heavy dependencies stay optional |
| 2026-09-27 | AG-UI: official `kotlin-core` types + upstream contribution | Official SDK, fill the gaps upstream |
| 2026-09-27 | Koog via an adapter module | Koog is the Kotlin agent runtime; we are the UI layer |
| 2026-09-27 | Koog runs as a harness model binding (`KoogBackend`) | Koog drives the same capabilities; tool calls reuse core's `runTool`, so approvals and progress look identical. Next candidate: Koog's LiteRT client for on-device models |
| 2026-09-27 | OpenMinis (GPL-3.0): ideas only, no code; sandbox uses upstream proot as a separate process | Licence compatibility with Apache-2.0 |
| 2026-09-27 | In-app harness is its own Maven group `io.github.junelegency.harness`, one artifact per capability, covering OpenMinis' capability set | User requirement; apps pick only what they need |
| 2026-09-27 | AG-UI: official `kotlin-core` 0.4.1 typed events; 1.0 gaps (SUBAGENT_*, subagentRunId, RUN_FINISHED.usage / pendingToolCallIds, array tool results) read from raw JSON until upstream | Official SDK first |
| 2026-09-28 | ACP through the official Kotlin SDK in `ai-elements-acp`; server via Pydantic AI Harness's ACP adapter | Official SDKs; ACP defines only stdio, so remote agents use the SDK's WebSocket transport and are documented as such |
| 2026-09-28 | Docs site on Zensical (successor of Material for MkDocs, which is in maintenance until 2027-05) with snippets from compiled sources | Current best practice; docs cannot drift from the API |

Public presentation and privacy follow-up (2026-10-09): ✅ regenerate transparent Compose-layer screenshots with complete rounded edges and shadow gutters; add real end-to-end workflow GIFs to both READMEs and site languages. Audit credentials, reachable Git history, source privacy markers, ignored local credentials and public release artifacts; report exposed commit-author email separately from secret findings. Do not rewrite identity or history (maintainer preference).

Bilingual documentation correction (2026-10-09): expand the Chinese user-facing guides to match English API/configuration coverage instead of summaries; share the three installation Gradle snippets and check fenced-example parity in all 45 page pairs before documentation builds. Native screenshot tests verify the entire transparent outer gutter for all 65 catalog cards and four landing captures, waiting for asynchronous AndroidView layout/draw before capture; real offline Android workflow recordings are available in both languages. Privacy audit remains local, with public commit-author email explicitly reported and no identity/history changes.

The booking reference flow validates the structured card action at the business boundary before
simulated confirmation. Production authorization, server-owned surface state and idempotency belong
to the integrating service.

The [December upstream audit and upgrade plan](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/design/upgrade-2026-12.md) tracks stable Compose
adoption, the shadcn/ui component migration, AI SDK v7 fixtures and the optional Google A2UI renderer evaluation.

Development now uses stable Compose UI 1.13.1 and Material 3 1.5.0. The AG-UI and AI SDK v7 HTTP finance-card flows passed on an API 29 emulator: stock, fund and deposit detail actions were exercised on each transport.

The finance gallery demonstrates a Demo-only A2UI v1.0 catalog with selectable trend ranges, comparisons, grouped asset subtotals and a validated maturity review flow on the existing surface. The maturity flow is simulated locally.

The reference Agent adds a Basic Catalog deposit maturity review and receipt through the existing A2UI chat bindings.

### General-purpose A2UI cards

- Appointment demo covers result filtering, comparison by location and availability, time selection, review, edit, and a simulated confirmation receipt. The demo-local `ListDetail` Catalog extension adapts to the available pane width.

| 优先级 | 待做 | 验收条件 |
|---|---|---|
| P0 | 预约与操作确认的 Agent 回传 | 参考 Agent 已接通两种 A2UI 聊天绑定，服务端持有已核对的时段，拒绝过期和重复操作，支持改选及确认回执。 |
| P0 | 任务进度、待补信息与重试 | 展示 Catalog 已有任务进度和步骤状态，待补信息与失败可发出独立动作。参考 Agent 已走通 AG-UI 与 AI SDK 任务流程，导出重试只执行对应步骤，旧卡片的重复动作会被拒绝。 |
| P1 | 来源与附件卡 | 已复用来源链接和文件预览组件，预览由用户触发并交给宿主加载。参考 Agent 示例支持通过 AG-UI 和 AI SDK 请求 PDF，Android 选择器取消时不发送，选中文件后送回动作和标准附件。 |
| P1 | 通用结果列表与对比 | 预约 Demo 已有搜索、空状态、搜索清除和分页，翻页保留选择。继续在远程结果列表验证加载、失败重试和另一业务场景复用。 |
| P1 | 可复用 Catalog 与验收 | 提炼跨场景的列表详情、对比、确认布局及图表配置，记录稳定属性、动作和扩展边界。提供中英文示例，验证手机、平板、TalkBack 和已有消费者兼容性。 |

### AGenUI 对标目标

参考[高德 AGenUI](https://github.com/AGenUI/AGenUI)的扩展组件、公开 Catalog Schema 和 Studio 工作流。

| 工作项 | 目标与验收 |
|---|---|
| 展示 Catalog | 已在可选 Catalog 中实现原生轮播、响应式对比表和趋势图。表格与趋势图支持数据绑定、实时更新及空状态；趋势图提供读屏摘要及逐项读数。继续验证物理设备输入与 Basic Catalog 兼容性。 |
| 内容组件 | 盘点现有 Markdown、富文本、媒体和 MCP Apps，补齐缺失的呈现方式，验证宿主策略与失败降级。 |
| Catalog 工具 | 为 Agent 提供版本化 Schema 和示例，通过官方校验器验证混合 Catalog，并检查 Schema 与渲染器同步。 |
| Playground | Android Demo 已支持本地导入 A2UI JSON/JSONL、逐条重放、渲染错误与动作检查。API 35 模拟器已通过系统选择器导入 JSONL 并渲染；后续验证物理设备导入、完整 Schema 校验和开发工作台到设备的流程。 |
