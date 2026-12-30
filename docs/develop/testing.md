# Testing

Run these commands from the repository root. Start with local API, unit, recorded-fixture and lint checks. See [Installation](../getting-started/installation.md) for the toolchain.

```bash
./gradlew apiCheck testDebugUnitTest lintDebug
```

## Lost acknowledgement

`EffectProcessTest` starts a loopback HTTP receiver and a disposable sender JVM. After the receiver records a write, the test terminates the sender before it receives the acknowledgement. Two competing wake-ups must produce one status lookup after backoff and no second write. No credentials or Android device are needed.

```bash
./gradlew :harness:harness-runtime:testDebugUnitTest --tests '*EffectProcessTest*' --tests '*TaskReliabilityTest*'
```

### Android process loss

Use a dedicated, signed debug pair built with `-I tools/eval-demo.gradle -PrecoveryFixture=start9trial`. Verify both packages on the intended test device before running. This command uses a temporary ADB reverse mapping, kills only the isolated instrumentation process and keeps logs in the printed evidence directory. It does not install packages. Never point it at a regular Demo.

The receiver persists the operation key before signaling the sender to exit without a response. Normal recovery must read status once. Revocation must prevent any lookup. The late case interrupts the app a second time after recording proof and before acknowledging the queue. The next process must require authorization and reuse that proof without another request. A process-crash line is expected only in these designated phases.

```bash
python3 tools/evaluate-effect-recovery.py --serial "$SERIAL" --package dev.ai.elements.demo.recovery.start9trial
```

## Recorded fixtures

Protocol behaviour is tested against responses recorded from real implementations (see
[Recording fixtures](reference-server.md#recording-fixtures)): AI SDK and AG-UI streams from the
Pydantic AI adapters, MCP elicitation from the official `mcp` SDK, A2UI surfaces checked by the
official `a2ui-core` processor, and Agent Client Protocol sessions replayed to the official ACP
Kotlin SDK.

## Live tests

Start the [reference server](reference-server.md) in a separate terminal. Its default scripted model requires no credentials. For legacy MCP and OAuth coverage, start `uv run --directory server python legacy_mcp_server.py` and `uv run --directory server python mcp_auth_server.py` in two additional terminals.

```bash
uv run --directory server uvicorn main:app --host 127.0.0.1 --port 8788
```

Check the server in another terminal, then run the matching tests. Review skipped counts in the reports. Some cases skip when their Gradle property is absent.

```bash
curl -fsS http://127.0.0.1:8788/health
./gradlew :ai-elements-core:testDebugUnitTest --tests '*LiveHarnessServerTest*' -PliveAgentServer=http://localhost:8788
./gradlew :ai-elements-core:testDebugUnitTest --tests '*LiveMcpTest*' -PliveMcp=http://localhost:8788/mcp -PliveMcpLegacy=http://localhost:8790/mcp
./gradlew :ai-elements-core:testDebugUnitTest --tests '*LiveMcpOAuthTest*' -PliveMcpOAuth=http://127.0.0.1:8791/mcp
./gradlew :ai-elements-a2a:testDebugUnitTest -PliveA2a=http://localhost:8788
./gradlew :ai-elements-acp:testDebugUnitTest --tests '*LiveAcpTest*' \
    -PliveAcpCommand="uv run --directory server python acp_agent.py" -PliveAcp=ws://localhost:8788/acp
```

## Live tool and recovery evaluations { #live-journeys }

Choose one command. Each round uses synthetic prompts and makes at most one real Brave search on the approved path. Model requests may also incur charges. Set `BRAVE_API_KEY`, `LIVE_OPENAI_BASE_URL` and `LIVE_OPENAI_MODEL` through the environment. For Bailian set `LIVE_BAILIAN=1` and `BAILIAN_API_KEY`. Only the Beijing compatibility endpoint is accepted. Keep credentials out of commands, app configuration and reports.

```bash
python3 tools/evaluate-live-harness.py --journeys --rounds 1 > journeys.json
python3 tools/evaluate-live-harness.py --journeys --emulator emulator-5578 > android.json
```

- The first command runs JVM tasks. Verify a source, arithmetic and tool order following approval. Denial must produce zero search requests. The recovery case snapshots a pending approval, opens a new runtime, rejects the stale decision, explicitly restarts and answers the new request. This simulates process loss without force-stopping Android.
- The second adds two emulator tests. Start a disposable emulator and a keyless `http://127.0.0.1:PORT/v1` model. The runner installs and resets only the separate `dev.ai.elements.demo.eval` fixture. It removes its `adb reverse` mapping on exit. WorkManager schedules a job 12 seconds ahead. The test switches back to classic mode and checks delivery to the original chat. A separate authorized chat task produces exactly one proactive brief. Scheduled work does not inherit that permission.
- `--usd INPUT_PER_M OUTPUT_PER_M SEARCH` accepts USD per million input and output tokens and per search. With no prices or incomplete usage, `estimatedUsd` is `null`. Synthetic budget limits guard the test and cannot verify an invoice. Durations include waiting and scheduling. Medians use successful cases by scenario. Failures, skips and missing evidence result in a nonzero exit. Reports omit raw prompts, source contents and replies.

## Parent result lookup { #task-read-eval }

Use a dedicated test device. This test resets conversations and configuration inside its disposable package. Build `:demo:assembleDebug :demo:assembleDebugAndroidTest` with `-I tools/eval-demo.gradle -PrecoveryFixture=startreader` and install both APKs on the selected device. Provide the port and model ID of a keyless OpenAI-compatible loopback endpoint.

```sh
python3 tools/evaluate-task-read.py --serial "$SERIAL" --port "$PORT" --model "$MODEL"
```

The runner checks both installed APK hashes before opening a temporary reverse port. The worker receives a fixture report with a fresh random code at the end. Two live model calls drive the parent. Only the second may contain the code. The report separates `lookup` and `exact`. Extra wording fails the trial. This exercises the Demo runtime without driving the chat UI.

Add `--conflict` to run two synthetic reports through a process interruption. This option force-stops **only the verified disposable package** when the synthesis request reaches the relay, before forwarding it to the model. The runner opens a new process and explicitly requests a restart twice with the original run ID. Only one restart may succeed. It checks the amount disagreement in the delivered summary, then asks the live parent to compare the two receipt codes outside the excerpts. Sequential and batched lookups are both valid. This does not test autonomous OS wake-up or a lost remote write receipt.

Use `--unattended resolve` or `--unattended ask` instead of `--conflict` on a disposable fixture allowed to run in the background. The test process exits when the relay receives the first synthesis request. The script waits up to 100 seconds for a model request from a new process and checks durable delivery before reopening the app. It neither changes system permissions nor forces a scheduled job to run. Package force-stop can suppress jobs.

The test then submits a follow-up. Two synthetic reports disagree. The live parent must consult both originals. In the first case they share a final determination. In the second, the parent must ask one structured question and use a simulated user response. `preflight` indicates a question returned for evidence before display. `clarified` indicates receipt of a form answer. This tests the runtime without driving the form UI.

Run `python3 tools/replay-early-read.py --serial "$SERIAL"` on the same dedicated fixture to inject an early file request without a model service. The replay expects a denied prerequisite before any user approval, all four pages in order per source, one approved file read and an exact answer without preliminary analysis.

Use `--uneven-reports` to test a three-page source alongside a one-page source. Add `--long-reports` to any of the three background checks below. Each report puts its verification code and decision after the first 6,000 characters. The relay compares each page with the source, checks the run IDs and refuses early answers or actions. The device checks tool outcomes and that only receipts remain in the parent’s tool history.

Use `--background resolve`, `--background ask` or `--background file` for a single submitted verification goal. The fixture clock advances from 23:59 to 09:00 the next day through the normal deadline handler. These trials cover sufficient evidence, a missing decision and an approved synthetic workspace file. Answers and approvals use the original chat interface programmatically. The trials do not exercise overnight OS wake-up or UI clicks.

### Real chat journey { #chat-loop-eval }

Use the same disposable package, unlocked with the screen on. This resets fixture conversations and settings. Choose a new output directory. The test operates the composer, web approval, comparison action, independent review, next-step draft and clarification form. It checks tool results from the bundled guide and AndroidX source, links, task attempts and live model request stages. The directory contains test screenshots and logs.

When a local relay uses an alias, set `--model-label` to the public upstream model ID so the screenshot and evaluation report identify the actual model.

```sh
python3 tools/evaluate-task-read.py --serial "$SERIAL" --port "$PORT" --model "$MODEL" --chat-ui "$OUTPUT"
```

If the device cannot reach the source host directly, `--source-relay` allows one tunnel to `raw.githubusercontent.com:443` for the test process. The phone still validates HTTPS.

With `--tomorrow`, the test selects next-day review and advances the app fixture clock across New Year. It checks that an early wake leaves work queued, the deadline releases it and a duplicate wake is stale. This does not change system time or test overnight OS scheduling.

### Trace and screen checks

Use `--chat-ui OUTPUT --disconnect` separately. The fixture relay closes the real response after ten visible deltas, withholding terminal frames. Check partial text, the error classification and no duplicate requests in both modes. The task summary must stay empty.

Use `--chat-ui OUTPUT --truncate` on the isolated fixture. The relay sets a 16-token output limit for two synthetic number-list requests without rewriting responses. Verify the classic chat error, preserved task stop reason and partial transcript in details, and the absence of a partial report summary.

Run `TaskAuditFlowTest.queuedMessagesRemainSeparateWhenOneMergedTurnRuns`. Add two requirements through the task composer during the first turn. Verify separate chat bubbles, one merged model request and no internal template in the reopened chat or task detail.

Run `TaskAuditFlowTest.repairedQuestionAndFollowUpRetainTheOriginalTrace` on the isolated fixture. An on-device Ollama protocol replay supplies a malformed question, valid choices, an answer and a follow-up. Check for one accepted input, an inspectable failed step and both user bubbles on reopen. Review the five screenshots named `audit-question`, `audit-completed`, `audit-expanded`, `audit-error` and `audit-reopened`. This replay does not measure model self-repair.

`LiveChatLoopTest` recursively checks for unexpected tool failures, denials and unfinished calls. Declare expected exceptions only in fault scenarios. Invalid draft formats or quotes consume the existing second round. Explicit refusals stop the run and delivery still requires an independent verdict. Keep first failures and inspect `requests.json` and screenshots separately from reruns.

Add `--task-center-only` to `--handoff` to verify completion with all delivery channels disabled. Use `--explicit` for a direct assignment or omit it for model delegation. Inspect the local link in `delivery.png`. The device checks the exact run opens and the result is absent from chat.

Use `--overview` with `--handoff` to repeat the same Chinese capability question in personal AUTO mode and in two fresh classic conversations with tools on and off. Inspect `hello.png`, `classic.png` and `plain.png`. The test checks that the introductions do not use tools or start tasks, that the relay sees the expected tool exposure, and that the background example is confined to the personal response. The wording checks are specific to this fixture.

Run `--chat-ui OUTPUT --handoff` on the isolated fixture with a local model. Add `--explicit` separately for the host command path. The relay delays worker inference until the acknowledgement screenshot exists. This verifies ordering and delivery counts, not model speed. The loopback `PersonalHandoffTest` covers the same ordering with fixed answers.

Run `--direct` separately to read one preauthorized page in chat and confirm a second page on the same host.

Use `--scoped --automatic` for two preauthorized reads. Separately run `--grouped` for two background tasks sharing one confirmation in chat.

Add `--scoped` to verify two distinct public source files with one approval. The test selects **Allow for run**, checks the manual and automatic receipts and verifies cleanup. With `--source-relay`, this permits at most two TLS connections to the same source host.

## Local read repair evaluation { #adaptive-eval }

Set `LIVE_OPENAI_BASE_URL=http://127.0.0.1:PORT/v1` and `LIVE_OPENAI_MODEL` to a leased local endpoint and its actual model ID. Keep the lease through the entire evaluation. Run models sequentially because they share a JUnit report path.

```bash
python3 tools/evaluate-live-harness.py --adaptive --rounds 3 > adaptive.json
```

Each round exercises calculator syntax repair, retrieval-to-calculator handoff, a rewritten search, stopping after repeated misses and a Chinese fragment lookup followed by calculation. The fixtures use synthetic inputs and live inference. Reports retain failures and skips, per-case medians for successful attempts, model request counts, missing usage counts and reported tokens. No external search is needed.

## Personal agent evaluation { #personal-eval }

Use the same model environment as above. This suite sends synthetic preferences, itineraries and exhibition facts to a real model. It needs no search key or emulator. Each round runs ten independent cases and can incur model charges.

```bash
python3 tools/evaluate-live-harness.py --personal --rounds 3 > personal.json
```

1. Confirm, correct and withdraw a preferred name, then rescan the old turn. Check model inputs, stale grants and assistant identity.
2. Save an approved preference, reopen the notebook, switch accounts, edit and forget. Check that a stale candidate cannot restore the deleted value.
3. Continue foreground chat while research awaits approval. Check sources, reopen the task store and follow up. Reject stale and foreign targets.
4. Select one itinerary item for a personalized brief. This tests content choice. The preceding section exercises scheduling separately.
5. Compare host-side filtering. The model sees only two train entries and returns an ID. Recheck authorization and render the original entry. Reject invalid IDs and extra text.
6. Pause two tasks for approval. Deny one and approve the other through the test host. Check execution count, tool results and model answers.
7. Complete one step of a two-step goal, reopen the task store and delivery queue and lose an acknowledgement. Verify the same delivery key on retry and exactly two model requests overall.
8. Dispatch two independent calculations. Reject early aggregation and a receipt from the wrong task. Reopen the task store and aggregate only verified inputs.
9. Approve a simulated train booking and lose its receipt after the local fixture commits. Reopen the journal, reject stale approval and restart, merge two pending instructions and verify the seat using a read-only tool. Require one write and one lookup. No actual booking is made.
10. Dispatch fare and hotel calculations concurrently. Fail the hotel worker before its first model request. Reopen both stores, verify no automatic replay and authorize only the failed read. Check the retained fare receipt, final amount and six model requests.

Reports include case, trial, elapsed time, request counts, token usage and unconfirmed charges. Some assertions include fixed failure labels. Reports omit raw replies. Synthetic limits do not measure vendor invoices. Failures, skips and incomplete evidence return a nonzero exit status.

For extended direct-API and Harness contract checks (detailed token/cache/reasoning accounting, `OpenAiResponsesBackend` tool loops, `GoalPlanDraft`, `verifyPostWriteObservation`, coalesced `followUps`, `BudgetWatch` wrap-up, tool-error recovery, `ToolStepPolicy`, multimodal extraction, and `OpenAiChatBackend.withReasoningEffort`), run `LiveHarnessEvalTest` directly with `LIVE_HARNESS_EXTRA=1` and the same model environment variables:

```bash
LIVE_HARNESS_EXTRA=1 ./gradlew :demo:testDebugUnitTest --rerun --tests '*LiveHarnessEvalTest*'
LIVE_SHELL_EVAL=1 ./gradlew :demo:testDebugUnitTest --rerun --tests '*ShellWorkloadEvalTest*'
```

### Search fallback { #search-fallback-eval }

Set `BAILIAN_API_KEY` on the host. The model receives synthetic facts and may incur charges. Both external search endpoints use local HTTP fixtures. Check that one tool approval yields two search attempts and the answer cites the backup source.

```bash
LIVE_BAILIAN=1 LIVE_SEARCH_FALLBACK=1 ./gradlew :harness:harness-web-search:testDebugUnitTest --rerun --tests '*SearchFallbackTest*'
```

### Parallel task center { #parallel-eval }

Append `--cost` instead of the other scenario flags for a Chinese expense goal. The relay leaves tool choice to the model. Assert one planning request, no replay of the first line, a new check after confirmed recovery and a verified total of 608. Use the shared `api37` role for the existing API 37 Pixel 9 or `phone` for API 36.

Use `--evidence` alone with the same isolated package and `BAILIAN_API_KEY`. Sample search produces a reproducible miss. Kill the app before page approval, reopen and approve only the project guide. The relay validates both indices. For live external search, run `LIVE_EVIDENCE=1 ./gradlew :demo:testDebugUnitTest --rerun --tests "*EvidenceRunTest.liveBravePageAndBailian"` with `BRAVE_API_KEY` and `BAILIAN_API_KEY`. This reads a Kotlin page and compares it with a synthetic guide.

For local inference hold a GPU lease and set `LIVE_EVIDENCE_PLAN=1`, `LIVE_OPENAI_BASE_URL=http://127.0.0.1:PORT/v1` (replace PORT) and `LIVE_OPENAI_MODEL`. Run `./gradlew :demo:testDebugUnitTest --rerun --tests '*LiveEvidencePlanTest'`. The eight cases use fixed documents, live inference and a file-backed task runtime. The second approval case reconstructs a runtime from a saved snapshot.

The same loopback configuration works with `LIVE_COST_WORKFLOW=1` and `*LiveCostWorkflowTest`. The test fails the second item before it reaches the model. A new host reopens the plan, reconciles receipts, adds a check and verifies a single total. For the Android fixture, hold the lease through teardown and append `--local --cost` or `--local --evidence` to the shared-device invocation. Each run needs a fresh package. Local mode requires a keyless loopback endpoint, suppresses redirects and never falls back to a cloud provider. The evidence fixture still reads the project guide over HTTPS.

With the same leased loopback endpoint use `LIVE_GOAL_INTERPRETER=1` and `*LiveGoalInterpreterTest`. Three synthetic venue requests test model tool selection and conflict detection. `--local --interpret` exercises the Demo task center with guide search and arithmetic on a fresh recovery fixture.

Use `*LiveAdaptiveGoalTest` with the same model settings for handoff, empty-result correction, stopping after two misses and calculator repair. Run `--local --adaptive` with an isolated emulator fixture to derive a value from the guides, calculate with it and repair a seeded malformed expression.

For bounded review use `--local --loop`. A synthetic notebook preference must reach the producer but not the blind verifier. The relay requests a revision on the first check. The second check is live. Verify that a candidate stays pending in the memory center and revocation invalidates the route.

`--local --loop` uses a fixture-only clock in Asia/Shanghai. Advance from December 31 at 23:59:58 through midnight to January 1 at 08:59:59.999 and 09:00:00, then deliver a duplicate wake. Check the queue remains blocked until due and dispatches once. The test schedules no WorkManager jobs and leaves system time unchanged.

For staged review, run `--local --staged` on a fresh isolated package. The fixture selects the next-day UI but supplies a 35-second deadline to the same admission path. It does not change device time. Kill only the fixture after the draft. Verify the exact final run completed in the background before restarting instrumentation, open the action suggestion, then inject a local HTTP 400 after approving sample search. Confirm a replacement, preserve one good receipt and check the failed assignment was acknowledged. Expect six upstream requests and one injected failure. This is process-loss coverage, not an overnight soak.

Use a new isolated package and `--local --durable` on the shared emulator to verify dependency gating. Create automatic and review-required goals for the same two inputs. Kill the fixture after only the automatic turn finishes. The original queue and user confirmation must survive separately. After reopening, confirm the held goal, switch to Classic and verify the direct turn sees neither result. In Personal Auto, ask for an update and dismiss the suggestion. Change one prerequisite and verify the stale goal never starts. The search receiver is a sample.

Use a separate fresh fixture with `--local --coord` to change the goal while a sample search awaits approval, verify a new authorization, combine two results on the main model and route a vague follow-up to only one run. The relay rejects one synthetic request locally with HTTP 400. Expect six upstream requests and no old goal in the new turn. Failure previews exclude provider error bodies.

For parent interactions use a fresh fixture and `--local --parent` with the same shared-device wrapper. The live model must request a color and a sample search in parallel tasks. Switch cards in chat, approve one search, submit the answer and deny another search. Kill the fixture during a third approval. Reopen the original conversation, reject the stale request, explicitly restart and approve a new run. Check seven requests before interruption and two more after restart. Four offline cases cover model feedback, automatic delegation, metering and navigation. The sample search has no external account.

With the same fresh fixture and `--local --background`, send a personal task with the ordinary button. The relay holds the task until a foreground message completes. Open the new result in the task center and inspect its tools. Kill the fixture after a simulated receiver commits. After reopening, WorkManager checks twice and receives UNKNOWN twice. Simulate approval of one read-only review, then verify the late receipt closes the failure, compaction prevents republication and credential rotation blocks further delivery.

Build a fresh isolated APK pair as described below. Append `--parallel` to the Python command. The test creates the goal through the regular settings and task UI. The relay holds the hotel request locally. Once the fare receipt is visible, the script kills only the fixture process and uses a second instrumentation to inspect the same history and confirm resumption. The test expects six upstream requests, plus an unconfirmed local reservation for the interrupted call. It uses a synthetic trip and forces the calculator for each step. The fixture captures only the task panel.

Use `--parallel-dag` instead for three branches. The primary qwen3.6-flash runs A and B and combines the results. A qwen-plus reviewer on the same connection checks both. After process loss, request metadata-only advice before confirming the retry. Check nine upstream requests in order, one unresolved reservation, the subtotal 608, the final 568 and rejection after revoking the backup grant.

### Connected text mode { #connected-text-eval }

Build a fresh fixture as described below and append `--connected-text` to the Python invocation. This mode exercises the regular settings UI, spend ledger and WorkManager. The relay accepts one synthetic question for Bailian and rejects tools, additional messages and duplicate requests. It checks revocation, expiry and credential changes without rebooting or changing device networking.

### Bailian trip budget recovery { #goal-recovery }

Append `--handoff` to the Python command to kill the app once more after ownership changes but before the retry enters the queue. The worker must recover the original failed run, recognize the same transfer and preserve the model request count. Use a fresh fixture for each run.

Use `--queued-retry` instead to kill the process after the retry is durably queued but before it starts. Require the original failed wake to return stale, then match the queued ID to the first post-boot attempt. The test also checks 429 backoff and completion without repeating the final call.

The isolated manifest supplied by `tools/eval-demo.gradle` registers a boot receiver. Before reboot the script opens the fresh fixture once and checks that two wake submissions leave one pending work item. After reboot the host reconnects the relay and waits for the worker to verify the hotel receipt before starting instrumentation again. Normal Demo manifests omit the receiver. The relay requires the approved calculator for arithmetic and disables further tools once a receipt exists. Plan proposals remain model-driven.

After reboot the relay rejects the first hotel request locally with HTTP 429 and a five-second Retry-After. It checks elapsed time with a monotonic clock and fails on early retry. The rejected request never reaches Bailian.

This opt-in macOS workflow needs the shared device and JDK wrappers. Check `~/.local/bin/android-sim-share list` first. Use the Pixel 9 phone with API 36, arm64 and 4 KiB pages. Set `BAILIAN_API_KEY` on the host. Live calls may incur charges. Each run installs and retains fresh fixture packages and logs, refuses existing packages and reboots only the emulator it starts under the exclusive lock.

```bash
fixture="r$(python3 -c 'import secrets; print(secrets.token_hex(5))')"
~/.local/bin/gradle-share 21 -- ./gradlew --no-configuration-cache -I tools/eval-demo.gradle \
  -PrecoveryFixture="$fixture" :demo:assembleDebug :demo:assembleDebugAndroidTest
~/.local/bin/android-sim-share phone -- python3 tools/evaluate-goal-recovery.py
```

The model proposes a three-step graph. The host checks prerequisites and binds approved calculations. The runner kills the app during a hotel request and cuts only the test relay connection on retry. After a system reboot it reuses the rail receipt and requests a revised plan. A second kill after the net amount has been recorded checks that reconciling the original claim makes no additional model request.

## Android end-to-end tests

**Use a disposable test environment.** Demo tests reset providers, saved chats and tool settings. The picker tests read and write test files in shared storage. Connect an emulator with no personal data and keep it awake, unlocked and in portrait. Replace the example serial with the target shown by `adb devices -l`. The following sections reuse `ANDROID_SERIAL` in this terminal.

```bash
adb devices -l
export ANDROID_SERIAL=emulator-5554
./gradlew connectedDebugAndroidTest --max-workers=2
python3 tools/check-android-test-results.py
```

The full run follows `.github/workflows/verify.yml`. CI prebuilds the test APKs and uses an API 35 Pixel 6 x86_64 emulator with the host service at `10.0.2.2:8788`. Some Demo tests accept `-e agentServer <url>`. For a targeted `:demo:connectedDebugAndroidTest` run, inspect the Demo report alone. The full validator requires nonempty results from every module with Android tests, including the personal agent sample, and checks for crashed runners.

### Test A2A through adb reverse

On a disposable emulator or a dedicated test handset, install the current debug Demo and its test APK. These replace matching app installations. The standalone screenshot instructions below use the same APKs.

```bash
./gradlew :demo:assembleDebug :demo:assembleDebugAndroidTest --max-workers=2
adb -s "$ANDROID_SERIAL" install -r -t demo/build/outputs/apk/debug/demo-debug.apk
adb -s "$ANDROID_SERIAL" install -r -t demo/build/outputs/apk/androidTest/debug/demo-debug-androidTest.apk
```

Leave the reference server running. The `localA2a` option sends `TaskDeviceTest` to `127.0.0.1:18788` on the device. This Bash subshell forwards it to port `8788` on your computer, refuses to replace another mapping and removes its own mapping on exit.

```bash
(
  set -e
  adb -s "$ANDROID_SERIAL" reverse --no-rebind tcp:18788 tcp:8788
  trap 'adb -s "$ANDROID_SERIAL" reverse --remove tcp:18788' EXIT
  adb -s "$ANDROID_SERIAL" shell am instrument -w \
    -e class dev.ai.elements.demo.TaskDeviceTest -e localA2a true \
    dev.ai.elements.demo.test/androidx.test.runner.AndroidJUnitRunner
)
```

The full class currently reports `OK (5 tests)`. Check for skips, failures or runner crashes as well. The class covers skill selection, handoff consent, rejection of the wrong context and deduplication when reattaching to a remote task. It exercises one client against a local service. For a two-client run, see the [handoff script](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/tools/check-a2a-handoff.py).

## Performance

Smoothness is measured with [Macrobenchmark](https://developer.android.com/topic/performance/benchmarking/macrobenchmark-overview)
on a release build, in the `:benchmark` module, over the chat's hot paths:

| Benchmark | What it measures |
|---|---|
| `startup` | cold start (`StartupTimingMetric`) |
| `scrollLongConversation` | flinging a long answer up and down |
| `scrollComponentGalleryFirstPass` | first pass through the component gallery |
| `scrollComponentGalleryReturnPass` | returning to previously rendered gallery entries |
| `streamLongAnswer` | a 24-section Markdown answer streaming in |
| `openHistoryAndSwitchConversation` | opening the history drawer and another long conversation |

Each runs twice: without ahead-of-time compilation (a fresh install) and with the Baseline Profile
(what users get). Read `frameDurationCpuMs` (P50 / P90 / P99) and `frameOverrunMs` (above 0 is a
missed frame) in the results. For performance measurements, set `ANDROID_SERIAL` to the ID of a dedicated physical test device.

```bash
./gradlew :benchmark:connectedBenchmarkReleaseAndroidTest \
    -Pandroid.testInstrumentationRunnerArguments.class=dev.ai.elements.benchmark.ChatBenchmarks
```

The demo ships a [Baseline Profile](https://developer.android.com/topic/performance/baselineprofiles/overview)
(`demo/src/release/generated/baselineProfiles/`), generated by `BaselineProfileGenerator` over the
same journeys. Regenerate it after large UI changes:

```bash
./gradlew :demo:generateReleaseBaselineProfile
```

Apps using AI Elements should generate their own profile over their screens: the library's code on
those paths is included.

## API reference

```bash
./gradlew :dokkaGenerate      # build/dokka/html
```


## First-release and upgrade checks

```bash
./gradlew apiCheck testDebugUnitTest lintDebug :demo:assembleRelease
tools/check-published-consumer.sh
tools/build-docs.sh
python3 -m unittest discover -s tools -p 'test_*.py'
```

The consumer build uses a separate Gradle settings file and an exclusive file Maven repository.
Its exported component examples are compiled with the exact imports printed on the site. The
site checker verifies that Dokka emitted symbol pages for every library, not just an index page.
See [API compatibility](api-compatibility.md) for reviewing intentional baseline changes.

## Bilingual landing screenshots

Install `adb` and `cwebp`, then select a disposable portrait emulator with `ANDROID_SERIAL`. The script installs both debug APKs, runs instrumentation directly and checks the JUnit output. Direct instrumentation leaves the app in place while screenshots are collected.

```bash
export ANDROID_SERIAL=emulator-5554
tools/capture-release-screenshots.sh "$ANDROID_SERIAL"
```

`ReleaseScreenshotsTest` captures chat and `PersonalAgentScreenshotsTest#taskCenter` captures the task center. Both use the real Compose components and fixed example data, in English and Simplified Chinese with light and dark themes. Inspect all eight `landing-*.webp` and `tasks-*.webp` files under `docs/assets/screenshots/` for clipping, localization and transparent gutters. Screen size and font scale affect the result.

To capture just the task center PNGs, first [install both debug APKs](#test-a2a-through-adb-reverse), then run the following. This capture works offline.

```bash
adb -s "$ANDROID_SERIAL" shell am instrument -w \
  -e class 'dev.ai.elements.demo.PersonalAgentScreenshotsTest#taskCenter' \
  -e personalScreenshots true \
  dev.ai.elements.demo.test/androidx.test.runner.AndroidJUnitRunner
```

Check for `OK (1 test)` before collecting images. Use the debug app's package name with `run-as` to read the private output directory.

```bash
mkdir -p build/task-screens
for lang in en zh-CN; do
  for theme in light dark; do
    name="tasks-$theme-$lang.png"
    adb -s "$ANDROID_SERIAL" exec-out run-as dev.ai.elements.demo \
      cat "files/task-screens/$name" > "build/task-screens/$name"
  done
done
```

`ComponentCatalogScreenshots` captures the component gallery with `-e catalog true`. A separate opt-in suite, `ScreenshotMatrixTest`, accepts `-e screenshots true` for reviewing chat at different locales and screen sizes.

## Style regression

Use the disposable emulator above. Install the debug app and generate the light and dark comparisons in both languages. Then exercise every sample while changing the active theme and style in place. The final command checks preferences, filtering, drafts, approvals and large text.

```bash
tools/capture-element-styles.sh "$ANDROID_SERIAL"
adb -s "$ANDROID_SERIAL" shell am instrument -w -e styleMatrix true \
  -e class dev.ai.elements.demo.GalleryStylesTest \
  dev.ai.elements.demo.test/androidx.test.runner.AndroidJUnitRunner
adb -s "$ANDROID_SERIAL" shell am instrument -w \
  -e class dev.ai.elements.demo.ElementLookTest,dev.ai.elements.demo.ElementLookLayoutTest \
  dev.ai.elements.demo.test/androidx.test.runner.AndroidJUnitRunner
```

Check the JUnit summary for each command. The matrix exercises layout and recomposition. Test individual actions, visual output and TalkBack focus separately. See [Element styles](../guides/element-styles.md).

## Bilingual documentation and preview

Edit English sources under `docs/` and Chinese sources under `docs/zh/`. Examples use named sections in `DocsSamples.kt` and Gradle fragments in `tools/doc-snippets/`. Component usage translations live in `tools/component-usage.zh.json`. Run `python3 tools/check-doc-parity.py` to compare code fences, section structure and API names in tables.

Use `uvx zensical serve` for a quick English preview. To inspect the same site that CI builds, run the following from the repository root. The full build compiles the Demo snippets, generates the Dokka API reference and checks both languages, alternate links, anchors and assets. The preview directory mirrors the Pages URL prefix.

```bash
tools/build-docs.sh
mkdir -p build/docs-preview
ln -sfn ../../site build/docs-preview/ai-elements-kotlin
python3 -m http.server 8000 --bind 127.0.0.1 --directory build/docs-preview
```

Open `http://127.0.0.1:8000/ai-elements-kotlin/` in a browser. Switch languages on a guide and check its code, screenshots and API links.

## W1 · Recover an expense file

Use an expendable Demo fixture only. Build with `-I tools/eval-demo.gradle -PrecoveryFixture=workspacewone :demo:assembleDebug :demo:assembleDebugAndroidTest`. Install both debug APKs on the selected device. Use an unused fixture suffix for a new environment. The test resets the isolated Demo profile and conversation and deliberately force-stops **that package only**. Keep the phone unlocked and the test in front.

With `BAILIAN_API_KEY` set on the host, run `python3 tools/evaluate-workspace.py --serial SERIAL --output NEW_DIRECTORY`. Add `--xiaomi` for an explicit test Activity launch on Xiaomi. The runner compares both APK hashes before starting. A loopback proxy supplies the fixed Qwen4-Max scenario with a 12-request guard. It withholds the final inference after the read-back and waits for the device proof before stopping. The held request does not reach the provider. The second phase must continue with the selected file, compute 280 and avoid publishing another file. Preserve requests.json, logs and screenshots. Use synthetic data only.

Add `--receipt-gap` to stop the debug fixture **after** the file commits and **before** the tool returns. The test checks an absent output before stopping and a matching reconciliation record after relaunch. No paid inference runs during reconciliation.

Add `--handoff resume` after `--receipt-gap` to hold dispatch and stop again after the approved follow-up enters the queue. On relaunch check the same request ID, pinned source, result and write count. Use `--handoff revoke` to turn workspace access off and back on while queued. The old request must stop locally. The proxy rejects unexpected inference after revocation and any request carrying local file bindings. Choose a new evidence directory each time.

Use `--replan` by itself on the same isolated fixture for P3. Change one of two synthetic reservation records while the join waits for review. Check that the original join never starts, the retained source runs only once, the user chooses the new version, and the four model requests produce an ordered answer.

Use `--guide-repair` by itself to test an empty guide lookup, a replacement fragment search, a calculator receipt of 1200 and revocation. Bailian receives a fixed Chinese goal and bundled excerpts. The relay checks that final review includes the original miss.
