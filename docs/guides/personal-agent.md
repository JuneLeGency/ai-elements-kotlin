# Personal agents

Let a user hand off a task, keep chatting and come back to approve an action or read the result. The task has its own history and lifetime. An app can adopt the Compose controls, the execution runtime or both.

**Availability.** Use the [0.7.0 BOM](../getting-started/installation.md) with `harness-runtime`. Add `harness-scheduler-runtime` for scheduling and event watches.

Version 0.6.0 exposes up to six distinct web sources for the completed run through `AgentTask.reportSources()`. Follow-ups do not change previous reports. UI-only apps can supply an assistant message with `SourcePart` links. Install [research tools](harness.md#research-tools) separately from the runtime.

## Developer preview · Conversational handoff { #conversational-handoff }

Wrap a direct backend with `backend.withStreamCompletionCheck()` from `dev.ai.elements.core.provider`. Each model step must provide its own end signal before tool dispatch. The Demo enables this in classic and task mode. The SDK keeps the legacy default for gateways without terminal frames. Server-side agents and custom backends retain their own protocols.

Inspect `ChatBackendException.isStreamIncomplete` for interrupted streams and `TaskAttempt.streamIncomplete` on stored tasks. A fragment is neither completion nor permission to repeat earlier work. Reconcile uncertain effects before retrying.

Direct adapters expose `ChatBackendException.isOutputTruncated` when a provider explicitly reports an output limit. Already received text and reported usage flow before the exception. Treat partial text as inspection data only. The model router does not switch candidates for this stop. A failed task retains `TaskAttempt.outputTruncated` across reloads. The read-only recovery runner will not retry it as a transient network failure. Older attempts without the marker remain unclassified.

Earlier calls and hosted operations might have side effects. Reconcile them before retrying. Legacy gateways that omit stop reasons are not classified by message length.

**Demo delivery settings.** The Demo binds the allowed channels before saving each new task run. Enabling chat later does not make an older task eligible to post progress or replies. A user-initiated handoff can keep one local link to the original run in the task center. The link carries no result text and gives the model no read access. Existing delivered messages remain in history. On restore, the Demo suppresses new deliveries for any run or previous attempt whose original channel selection is missing or unreadable. Check the task center for pending decisions. The next run uses its own selection. Hosts can implement this policy by wrapping `TaskStore` and rechecking the original channels before posting. A failed store write may leave an unused routing record. The two stores are not a distributed transaction.

**Replay-safe model delegation (development build).** For immediate handoff, register `router.backgroundCapability(chatId, workers, maxAssignments = 4) { worker, goal -> mayDelegate(worker, goal) }` on the parent. Wrap its full reply with `withTaskContext` or `withCoordinatedContext` on the same router. The model still calls `delegate_task(agent_name, task)`. Use stable, unique user-message IDs supplied by the host, even on retry. The live policy must be fast and side-effect free. It runs during admission under the runtime lock and again before returning the receipt. Keep worker permissions in the worker policy.

The first collection admits up to 1–8 distinct assignments (default 8). The same host worker key and goal after trimming whitespace reuse the original task and run. Another collection of the same message cannot append a changed assignment while the original tasks remain. A replay returns identifiers and acceptance only, never the worker’s response. A new message starts a new plan. Separate goals within one collection may still overlap in meaning. Preserve the original tasks while retries are possible. This does not make external writes idempotent or coordinate independent runtimes. Use the existing `capability` for foreground waits.

**Replay-safe explicit handoff (development build).** Construct `TaskRouter(runtime, scopedReceiptIds = true, deduplicateBackgroundMessages = true)` to bind a text-only `conversationBackend` background send to the conversation and user message ID. Provide stable opaque host-generated IDs of 1–256 characters, no control characters. A retry returns the original task and first run, even after follow-ups or restoration. Reusing the ID with different text or an incompatible worker fails. Issue a new ID for an intentional second send. Authorization still applies. A missing acknowledgement does not imply cancellation. Keep the task and its original message until retries are no longer possible. This covers one runtime owner and its restored store. It does not deduplicate direct submissions, model tool calls or external writes. Existing constructors preserve independent sends.

To link acknowledgements without parsing assistant prose, construct `TaskRouter(runtime, scopedReceiptIds = true)`. For each authorized conversation, rebuild `taskReceiptIndex(conversationId, visibleTasks)` after restore and look up the receipt text part ID. For delegation, inspect the nested reply. The value identifies the exact initial attempt. Do not retarget a later run, hide unmatched receipts or use this as authorization. Existing constructors keep task IDs as text IDs. Old messages stay unchanged.

Use `finalTextTaskPolicy(base)` when a task owes a textual answer after its last tool event. Missing output or unsettled tools cause `EMPTY_REPLY` and never trigger automatic replay. The optional predicate receives the admitted task and collected reply. Return false for a separate trusted output contract such as a verified file. Reinstall on restore. This check cannot prove factual correctness or detect every provider truncation.

In the Demo choose **Personal assistant**, then **Let the agent choose** in the mode menu. This is opt-in. Classic chat and explicit background mode keep their original routing. A direct model can answer ordinary questions without a worker. A recognized text command such as `background: compare the reports` takes the host path. The app returns a local acknowledgement only after durable dispatch. In other cases the front desk chooses whether to delegate and writes its reply from the receipt. A receipt never proves completion.

Use the wait callback on `TaskRouter.capability` to decide before each dispatch. Return `null` to decline, `0L` for an immediate receipt or a positive number of milliseconds for a bounded foreground wait. Treat the goal as untrusted input. The registered worker key stays fixed. Enforce revocation with `guardedTaskPolicy` and recheck the audience at delivery. Existing fixed waits work unchanged.

`PendingReply` in `ai-elements-ui` can also run on its own. Pass a stable run ID, optional start time, localized acknowledgement and an optional details callback. Remove the component on actual progress, input or completion. When the parent already acknowledged a task, omit the acknowledgement to avoid duplicates.

```kotlin
val dispatch = router.capability(conversationId, workers) { worker, _ ->
    when {
        !allowed(worker) -> null
        worker.name == "research" -> 0L
        else -> 1_500L
    }
}
```

## Development build · Parallel goals and evidence { #verified-goal }

Give `GoalPlan` the host-approved pending steps and prerequisites. Seed `TaskPlanStore.set` once at goal creation. Supply the same approved definition when reopening. The verifier checks step, execution ID, local evidence reference and current authorization against a fast local snapshot. It runs under the plan lock. Do not make network calls or re-enter the plan store.

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/GoalProgress.kt:verified-goal"
```

- `claim` selects a single owner for a ready step. The host dispatches separately after checking budget and authorization. Use a stable occurrence ID and reconcile running steps before resubmission.
- Call `complete` with the claiming execution ID and a local reference. Keep credentials and raw tool content out of references. Count only `VERIFIED` steps. Review `NEEDS_REVIEW` after an ordinary plan edit marking completion, revoked evidence, recomputation or changed dependencies. Use a fresh ID for every new attempt.
- Configure `setConversationLimit` before each restore. Waiting for a human occupies a slot. A full queue rejects new assignments before persistence. Retried occurrences can recover existing tasks. Follow-ups on retained work remain available and the global cap still applies.
- In development builds, `GoalPlanDraft.parseJson` parses candidate DAG JSON proposals (stripping any model-supplied `status`, `approved`, `evidence`, or `stamp` fields) and requires explicit `approvedByHost = true` for `approve` and `replanApproved`. `GoalPlan.replan` evolves an approved DAG atomically while preserving intact verified steps and refusing `IN_PROGRESS` conflicts.
- Use a fresh execution ID per worker. `GoalPlan.claimNext(store)` checks receipts and claims one ready step in approved order under the plan lock. A null result can also mean the plan is waiting. Inspect `progress` before declaring completion.
- On recovery, check for an existing receipt first. Commit it with `complete` under the original execution ID. Only call `retryInterrupted` with a fresh store and the expected prior owner after confirming the worker stopped, access is still valid and replay is safe. The transfer does not start a worker or roll back external writes. Reconcile uncertain writes with the provider.
- Use `GoalPlan.transferInterrupted` when a process can die between a safe handoff and queue admission. Persist a unique opaque operation ID first. On reopen use the same step, previous owner, new owner and operation ID. `ACQUIRED` records the transfer. `ALREADY_ACQUIRED` means the plan already changed owners. In either case check the durable queue and existing receipts before dispatch. `REJECTED` stops recovery. Keep the plan and queue under a single host coordinator. A plan lock cannot guarantee exactly-once external effects.
- In development builds, call `GoalPlan.refreshInvalidatedReads(store, approvedReadSteps)` with a fresh revision ID and a current allow-list. The returned IDs are in dependency order. Empty means no repairs, and null means the whole change requires review. No task is dispatched. Recheck grants before claiming work.
- `TaskRuntime.queueStatus()`, `TaskRuntime.setConversationPriority`, and `detectResourceWaitCycle` expose payload-free queue diagnostics, FIFO-preserving conversation priority, and deadlock detection. `TaskRuntime.setCoalesceFollowUps(true)` / `resumeFollowUpsCoalesced` merge queued user follow-ups into one XML-escaped `<follow_up_constraints>` re-check turn via `formatCoalescedFollowUps`.
- In development builds, a normal model finish with queued follow-ups and an unconfirmed `EDIT`, `DELETE`, `MOVE` or `EXECUTE` in the latest reply leaves the task `INTERRUPTED`. Check the external result and obtain user confirmation before calling `resumeFollowUps` or `resumeFollowUpsCoalesced`. Previous turns remain visible locally and are excluded from the resumed prompt. Set accurate tool categories. Hosts can also check names with `planFollowUpRecheck`.
- `reviewBeforeDelivery` pairs with `verifyPostWriteObservation` (ordered post-write read-back checks with optional exact `ToolPart.location` matching and `requiredTools` completion) and `TaskOutbox.flushClassified` (`PARENT_BUSY`, `TRANSIENT_FAILURE`, `AUTHORIZATION_REVOKED`, `PERMANENT_FAILURE`). `BudgetWatch` tracks restart-safe one-shot warnings, ceiling-bounded extensions, and single-use no-tool wrap-up claims. `ExecutionWindow` and `evaluateEventTriage` in `harness-scheduler-runtime` add allowed trigger hours, `SKIP`/`RUN_ONCE_COALESCE`/`EXPIRE` missed-window handling, and cooldown/rate-limit rules.

### Recoverable workflows { #goal-workflow }

Development builds of `harness-planning` expose these operations without adding a dependency on the task runtime or UI. Use a dedicated store per goal. The host supplies a tool-free model, a grant check, a policy that approves draft contents and dependencies, and a verifier for opaque references.

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/GoalProgress.kt:goal-workflow"
```

- `prepareGoal` proposes only for an empty store. Concurrent proposals can cost two model calls. Only one can commit. Reopen after a conflict. Existing steps and edges are checked again under the current host policy. Older unbound plans require a trusted `legacy` reconstruction. Keep plain plan edits in a separate store.
- `reconcile` checks missing commits for the original writer. Only approve a read retry after proving the prior worker stopped and no usable receipt exists. `revise` atomically changes the graph and rejects conflicts with active work. Use the returned workflow thereafter.
- `execute` bounds parallelism and steps per invocation. The worker saves evidence before returning its reference. A verified graph does not make an external write atomic with the plan. Reconcile unknown effects separately.
- For ordered alternatives use `reviewCandidates`. A recovered verdict consumes a slot. Only `NEXT` permits another attempt. An exhausted `NEXT` is inconclusive. Persist each decision with its scoped receipt and validate both on recovery. `executePlannedRead` keeps fixed arguments and forwards standard tool events. Persist the events before returning from the callback. The host still enforces tool admission, budget and cancellation.

### Read-only goals { #interpreted-goal }

Choose **Read-only goal** in the personal task center with a direct tool model and default reasoning. Only the calculator is enabled by default. Allow guide searches in background tasks to try “Look up AgentHarness in the guide and calculate 37 × 9”. The dialog lists available tools. The model can receive the goal, descriptions, arguments and receipt excerpts. Plans and results are stored in app-private files. Keep secrets out.

Development builds of `harness-planning` include `GoalInterpreter`. Hosts select permitted read tools and pin the model, policy revision and budget. A proposal never grants access.

- `interpret` returns a candidate `GoalPlanDraft` or null for an empty plan. Use literal arguments. Dependencies gate execution without substituting outputs. Equivalent calls in one snapshot share a read. The consolidated graph is checked for cycles.

- Start with `begin` to plan reads whose inputs are already known. If evidence is insufficient, `advance` can propose one more read from verified excerpts. Host policy must validate literal arguments against the goal and evidence. The plan stores those arguments with their dependencies. Retire the old workflow after an update. Never treat excerpts as instructions.
- Only pass a failed step to `advance` when the host knows the prior read has stopped with a definite failure and no side effects. A correction must change arguments, retain the tool and run at most once per step. Reopen on ownership conflicts or stale evidence. Inference and external calls remain outside the plan transaction.
- For a confirmed local miss, `replaceFailedRead` lets the host expose a subset of the approved read catalog to the planner. The selected replacement retains the original criterion and dependencies. It consumes a step and the original attempt cannot complete it. Use `GoalWorkflow.priorExecutions` only to look up history for the current step. A previous miss proves an attempt, not a fact.
- New Demo goals with access to the bundled guides can try one fragment lookup on the same documents after an empty search. No network permission is added. A second miss stops the search. Earlier routes retain their original catalog.
- New Demo goals count additional reads and corrections within the three-read limit. Empty guide results allow a revised query. A calculator syntax error allows changes to parentheses or spacing only. Denials, unknown outcomes, division by zero and explicit conflicts do not trigger automatic retries. Older goals retain their original behavior.
- Approve new and restored plans with `prepareGoal`. Inspect each tool and its arguments with `read`. The host must validate values again in `execute`. Basic structural checks, required keys and explicitly disallowed extra keys do not replace application validation.
- `assess` requires current verified receipts for all steps. Provide only shareable excerpts. The model can report support, insufficient evidence or conflict. Positive results are rechecked against host policy and receipts. Model judgments remain fallible.

The Demo limits each plan to three steps. Only the calculator and bundled guide library are available. No external search, device control or writes.

### Source checks { #evidence-task }

In personal mode, select a direct tool model with default reasoning. Enable external search, web reading and the guide library for background tasks and set allowed hosts. Select **Check sources** in the task center. Enter public keywords only. The search service receives the query. The primary model may receive keywords and both excerpts.

- Search the bundled guides and the configured provider. If no eligible link is found and the search limit permits it, try one shorter substring of the original query. An invalid proposal falls back to removing the final word.
- Only allowlisted HTTPS links are eligible. Search candidates take priority over guide links. If reading fails, try at most one other page with fresh approval. Denial, retargeting or revocation stops execution.
- Search snippets are discovery aids only. The model selects excerpt indices and a relation. The host supplies quotes and links from receipts. Different numbers prevent an agreement label. Same-site matches are flagged. Separate sites can still share a source. Review conflicts and uncertain findings manually.
- A same-site match, likely copy or inconclusive comparison can lead to a separately approved second search candidate. Stop after two pages or on conflict, differing quoted dates or invalid indices. Dates in text need not be publication dates. No search is sent if the guide library has no usable excerpt.
- After process loss, confirm recovery to reuse completed reads. Pending page approvals must be renewed. The task pins the original model, credential generation, search and reading grants, and configured budget.

### Parallel execution and join { #parallel-goal }

In the development Demo, choose **Parallel task → Plan expenses**. Enter 2–5 positive whole amounts or quantity × price pairs in the same currency, in order, with no dates or unrelated numbers. For example, enter “3 tickets at 86 each, 2 nights at 175 each”. The primary model proposes terms without tools. Local checks restrict each factor to six digits, compare the ordered numbers and validate arithmetic against tool calls. Inspect the generated terms to check the interpretation. This mode does not handle tax rules, decimals, refunds or payments.

Each line uses `calculate`. Confirming recovery with an interrupted line and a blocked total adds one independent calculator step via `GoalPlan.replan`. The `sum_receipts` tool reads the verified lines, excluding the check. A missing receipt, stale authorization or conflicting answer prevents delivery. Planning and execution share the parent model budget.

In personal mode select a direct model with tool support. Disable custom reasoning and deselect remote devices. In **Task center → Parallel task**, enter 2–6 tasks and a summary instruction, each on one line of up to 600 characters. Choose a general, analyst or reviewer role and optional prerequisites from earlier tasks. Up to two workers run at a time. Each gets only its direct inputs and a calculator, with no chat history or memory. The primary model combines all results.

You can assign a step to the backup model authorized for tasks on the same connection. If budgeting is enabled, its price must match the settings. All steps and recovery advice share the parent ledger. Roles change instructions only.

Open the parent to inspect the dependency graph, progress and tool history. After process loss, optional recovery advice sends step IDs, dependencies and statuses to the primary model in one additional request. The app validates suggestions locally. Confirm **Continue missing steps** to reuse completed results and finish pending work. Bound models, credentials and budget must still match. Check possible charges for interrupted requests first.

`GoalPlan.executeReady` claims ready steps up to the supplied concurrency and step limits. Each callback gets only its direct prerequisite references. Resolve them within the original scope. Only verified receipts release dependent steps. `completed` rechecks the entire goal, including work completed before restart.

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/GoalProgress.kt:parallel-goal"
```

Use one coordinator per goal. The limits are per invocation. The host controls overall budgets, deadlines and permissions. A failed, timed-out or unverified worker leaves its claim for reconciliation. Reopen the plan and check the original queue first. Only after confirming that a read is safe to repeat, pass that step ID and its exact former owner in `approvedReadRetries`. Never retry uncertain writes. Parent cancellation propagates. Keep external transfer and retry approvals separate from model-generated plans.

## Development build · Goal progress and delivery { #goal-progress }

Retain the expected step and its last writer. Open `TaskPlanStore` with the same directory and task ID and the current run ID. Call `commitStatus(expected, expectedRunId, status)` to change only the matching step. The same run can safely repeat the same outcome. A stale callback fails after another run changes, deletes or resets the step.

Check the task, run and delivery grant before calling `TaskOutbox.enqueue`. On restart reconcile the completed step before accepting a follow-up. Keep task and delivery records until recovery ends. Deduplicate by `TaskDelivery.key` at the destination because a lost acknowledgement can cause redelivery. See the [host example](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/demo/src/main/kotlin/dev/ai/elements/demo/samples/GoalProgress.kt).

Within one process, overlapping `FileBackgroundToolResults.bind` streams cannot carry the same batch concurrently. Empty, failed or cancelled streams retain it. Repeated registration must match the original tool and grant. Keep one proactive update owner. During handoff, instances using the same file serialize their claims.

### Scheduled comparison of two reports { #background-investigation }

When the latest two independent tasks have reported back in personal mode, select **Compare these reports** on the newest reply. Review the preselected runs, goal and permissions before starting.

Independent review queues both stages atomically. Investigation reads the original reports. Review uses their selected summaries and the investigation result. A separate model context accepts, requests revision or stops. One revision is allowed, with up to four model requests for review. Scheduling for tomorrow delays review until 9 a.m. local time. Without review it delays the investigation itself.

On success the chat shows one final reply with upstream references. The next action opens an editable suggestion. Dismissing it starts no work.

Select two source tasks in the personal assistant's follow-on goal and enable original report verification. Optionally hold for manual release or schedule for 9 a.m. the next day. After both reports arrive and the gate opens, the worker can investigate without a follow-up prompt. A missing decision goes to the original chat and is scoped to that run.

Only report lookup and questions are enabled by default. Opt in separately to configured task research and the app workspace. File and network reads require individual approval. Shared mounts are excluded. The host rechecks the recipient, source runs and grants. The limit is eight tool calls and 30 minutes including user wait time. A scheduled start applies to queued work only. Automatic restart of interrupted tool runs is disabled.

## Optional read-only recovery { #read-recovery }

Use `ReadRecoveryWorker.enqueueLocal` for on-device reads that do not need a validated external network. The same run identity and wake limits apply. Scheduling never grants replay permission. The Demo uses this entry only for loopback hosts `127.0.0.1` and `::1`. Remote services keep using `enqueue`.

Personal assistant users can opt in per synthesis. The option defaults off and excludes review gates, staged work and memory. Before the first request the app schedules a wake with a minimum delay of 15 seconds. Within ten minutes of starting, an interrupted first attempt can retry once after checking grants, budgets and original dependencies. A retry may incur another model charge. Force-stop, background restrictions and delayed scheduling can prevent a wake.

Use `ReadOnlyTaskRunner` with its own store and a local backend exposing only deterministic reads. Set `allowLocalRestart` explicitly and supply a non-null `allowedTools` subset of `readOnlyTools`. Use `selectedCapabilities` to guard execution. Recheck the original grant and spending consent in `policy` on every admission. A tool name alone cannot enforce these guarantees.

Call `runner.recover(taskId, runId)` from a host-owned coroutine. The default is two retries per task, waiting one second and then two. Persisted restarts count toward that limit. `AVAILABLE` permits recovery from interruption only. Backend errors and timeouts require explicit `TRANSIENT_FAILURE` evidence. On `WAIT_FOR_NETWORK`, schedule a wake-up and recheck the latest run ID. Stop on `STALE`, `POLICY_BLOCKED`, `RETRY_LIMIT` or `NEEDS_REVIEW`. Verify receipts separately before delivery. The runner never schedules Android work itself.

Inspect `TaskAttempt.readFailureKind` and `readRetryAfterMillis` in the signal callback. A retryable provider error does not grant consent. Authentication, quota, invalid requests and unknown HTTP errors block automatic retries. The runner waits for the longer of backoff and the remaining provider delay. More than 60 seconds remaining or an unusable hint returns `NEEDS_REVIEW`. A host can schedule a later check for a valid delay. Never replay a request with an uncertain charge based on an HTTP code alone.

### Reopening a queued retry { #queued-retry }

A restored retry in a dedicated `ReadOnlyTaskRunner` waits for confirmation. Calling `runtime.restore()` or waking the previous run does not start it. Compare `row.queuedRetryParent()?.runId` with the failed run pinned to the wake, verify the exact plan transfer and current grant, then call `runner.recover(row.id, row.runId)` with the **queued** ID. Do not call `restart` again. The signal callback receives the queued row. Inspect its parent for the original failure evidence.

The runner rejects changed prompts, completed or already started attempts, follow-ups and unsafe tool history. A network signal alone never proves that a provider failure is safe to retry. Reinstall any external resource gate when reconstructing the runner. This rule applies to queued retries in the read-only runner, leaving ordinary task admission unchanged.

### Waking a read after connectivity returns { #read-wake }

Add the optional `harness-scheduler-runtime` bridge. Implement `ReadRecoveryWorker.recoverRead(taskId, runId)` in the host. Resolve an authorized, process-scoped runner for that exact pair and call `runner.recover(taskId, runId)`. Verify the original destination, billing consent and remaining allowance again on every admission. See the [standalone consumer](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/samples/published-consumer/sites/src/main/kotlin/ReadWake.kt).

After `WAIT_FOR_NETWORK`, call `ReadRecoveryWorker.enqueue(context, ReadWake::class.java, taskId, runId)` with the latest verified run. Only opaque IDs enter WorkManager. Pending wakes for the same pair coalesce. The system requires connectivity and can delay delivery. Only an offline outcome requests another wake, up to three worker attempts. A stale wake stops. If a retry creates a new run that goes offline, explicitly schedule the new pair before returning. Revocation must also close the host grant. Cancelling a wake does not cancel a running tool.

### Demo · Run text tasks when connected { #connected-text }

In **Settings → In-app agent**, use a direct model with tool support, configure a task budget and turn off model fallback. Enable **Run text tasks when connected** and manually delegate a new personal task. The switch defaults to off. Existing tasks, classic chat, automatic delegation, remote devices and schedules keep their original paths.

WorkManager waits for connectivity. Only the task's own text conversation is used. No identity, memory, user profile, other chats or tools are attached. Model charges may apply. Turning off the switch revokes queued access. Reauthorize after changing the model, credentials or budget. Admission expires 24 hours after task creation. Android may delay cleanup. Already sent requests are neither recalled nor automatically replayed.

Pass `gatedTaskPolicy(policy, waitingFor)` directly as the runtime policy. A resource name keeps the task queued without holding capacity or reserving resources. Reinstall the gate on reopen and call `restore()` when conditions change. Use opaque IDs for scheduling. Callbacks execute under the runtime lock and must not perform I/O.

## Development build · Grants, external effects and delivery { #effect-delivery }

Use these mechanisms independently through `harness-runtime`. The host chooses the execution mode, notification channels and authoritative external status.

- Wrap the policy with `guardedTaskPolicy` on each runtime creation. Supply a fast, nonblocking, side-effect-free check of the original account, recipient and grant generation. Checks cover admission, approval, events and completion. Already dispatched effects still need reconciliation.
- Use one private `EffectJournal` file per account and destination. Keep the same opaque `operationId` for the same intent. Call `perform` before acting. It persists UNKNOWN before giving the callback a stable idempotency key. Do not embed secrets, arguments or content in IDs.
- After a lost reply, cancellation or crash, inspect `pending()`. Once the original worker stops, use `reconcile` for a read-only lookup at the receiver. Only authoritative evidence can establish APPLIED or NOT_APPLIED. Timeouts or missing status information remain UNKNOWN. No automatic resend follows a negative verdict. Reauthorize any intentional new attempt separately.
- Use `task.deliveryFor(DeliveryChannel.REQUIRE_ATTENTION).key` for each pending question. The key includes the request ID and kind. On Android, include it in the PendingIntent action so successive alerts cannot overwrite each other through extras. Check the current task again on open. Capture a fresh `interactionFor` handle for any answer. A delivery key alone grants no permission.
- **Development build.** For local chat history, call `TaskOutbox.confirmLocalDelivery(failure, delivery, authorized, committed)` after restoring the account and its durable reports. Reconstruct the delivery from the exact stored task, run, conversation, channel, status, request and attachment. The callbacks run inside a queue transaction. Use fast local checks, avoid network or queue calls, and read the current grant again when invoked. A matching transient failure closes once without a resend. A completed task, matching text or a preview cannot prove delivery. Use `confirmLateDelivery` and the effect journal for remote operations.
- `flushClassified` counts an attempt before calling the destination. Cancellation propagates. After process death, the next flush first settles the interrupted attempt against its original budget. An exhausted transient failure means delivery is unconfirmed. Check the receiver before resending. Quiet-hour changes cannot shorten retry delays. The Boolean `flush` has no retry budget. Use the same policy on every wake-up. Existing snapshots load with no active attempt. Upgrade all processes sharing a queue together. Older readers can reject new in-flight or deferred-alert fields.
- `TaskOutbox` serializes snapshot updates across handles. Concurrent processes serialize flushes on the same local file. The external delivery example requires an idempotent receiver with status lookup. Revocation stops delivery. Ambiguous sends are queried with the original key up to a retry limit. Inspect `failures()` after exhaustion. Use `EffectJournal.overdue(maxAgeMillis)` to surface unresolved intents for review, including legacy entries with unknown age. Before opting into scheduled checks, use `reconcile` for an individual authorized lookup. Once the journal records APPLIED, call `confirmLateDelivery` with the matching transient failure and a live grant check. Repeat this last step on restart even if the journal no longer lists the operation as pending. Do not infer rejection from age. A local ledger cannot atomically commit a remote operation.

**Recovery schedule** · For each authorized destination, call `checkDue(nowMs, intervalMillis, maxChecks, batchSize, authorized, lookup)`. It reserves a check before reading. A cancelled or crashed attempt consumes its slot. Use a bounded read with `withTimeoutOrNull` and return UNKNOWN on timeout. The return value is the earliest due time, or null when no automatic work remains. Once enrolled, plain `reconcile` skips these rows. Collect `pending().filter { it.needsReview }` for the host inbox. Only after user approval call `reviewOnce` with that exact record and current grant. A still-unknown outcome needs fresh approval.

The optional `harness-scheduler-runtime` bridge provides `EffectRecoveryWorker`. Implement `checkEffects` to resolve an opaque account and destination generation, scan the journal, repair late acknowledgements and return the next deadline. Use `enqueue` with `nextCheckAt()` when work appears and at startup. Equal wakes coalesce. Connectivity and OS scheduling may delay work. Revoke the generation before calling `cancel`. Scheduling and file writes have no shared transaction.

**Retention** · Call `compact` with a settlement cutoff and a local eligibility predicate only after all receipts are consumed. Unresolved and undated rows remain. Retired IDs retain a fingerprint to prevent resending. Use random opaque identifiers. Permanently removing this private file also removes replay protection. Retire the account and stop stale workers first. Back up before migration. Older builds cannot read the new journal after its first write.

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/GoalProgress.kt:effect-delivery"
```

## Recheck access before delivery { #delivery-check }

In 0.6.1, bind the original data handle, recipient, approved endpoint and credential revision
at dispatch. Use a fresh revision on every regrant. Switching screens leaves that binding intact.
For a classic backend import `dev.ai.elements.core.agent.withDeliveryCheck` from `ai-elements-core`.

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:delivery-check"
```

Use a quick thread-safe check without side effects. Returning false or failing the check stops the flow.
Nested checks must all pass. The built-in loops check before tool updates, results and new direct model
requests. A custom backend must guard its own transport and side effects. Buffers after this wrapper,
already admitted events and remote work remain under the receiver’s control.

- The `documents` consumer uses `ModelRouter.model(stillAuthorized = …)` and one authorized text destination.
  Image support alone grants no access. With a smaller child grant, supply a separate `SubAgent` and backend.
  `LocalSubAgent` uses the parent capability factory.
- The `sites` consumer resolves the original reference before restoring or starting work. Within `TaskRuntime`,
  every grant selected with `selectedCapabilities(..., stillAuthorized)` must remain valid for the attempt.
  Match task, run and request when answering. Revalidate edited arguments, revision and operation ID inside
  the write transaction. Guard delivery separately and deduplicate by destination and occurrence.
- Keep a single owner per task store and shared account budget. Treat tool checkpoints and replay data as
  sensitive. The standalone headless scheduler can notify with result text. For sensitive routes,
  return only a safe summary to schedule history and let the host deliver status-only alerts. A lost response requires a status lookup using the original
  receipt. Do not retry an uncertain action.
- `ModelRequestObserver` tracks direct logical requests. Its legacy zero counts can also mean absent fields.
  `FileTaskSpend` retains the reservation for incomplete pairs. Cached tokens included in the provider’s
  input count must not be added again. Confirm actual charges on the server.

Run `tools/check-published-consumer.sh 0.7.0 central` at the repository root. The two examples
use synthetic data, temporary storage and local backends. The standalone site registry simulates rehydration.

## Review selected evidence { #inspection-review }

The [independent inspection app](https://github.com/JuneLeGency/ai-elements-kotlin/tree/main/samples/published-consumer/inspection) uses Maven Central 0.7.0, synthetic meter cards and an offline model stub. Run `tools/check-inspection.sh central` from the repository root. The included Android test reads the packaged inspection Skill and rebinds the live request after activity recreation.

- Use opaque IDs and recheck the account, conversation, purpose, original version and image support before opening B. Only the failed reading is eligible for one additional request. The host retains the valid date and exact decimal text.
- `ToolCallContext.content` also emits a file event. In sensitive mode, keep the raw stream private, extract the model-only image from `runToolWithContent` and pass only approved summaries and usage into durable stores.
- Use distinct `AskUser` headers and stable choice codes. Keep localized labels in the UI. Handle `InputResponse.Decline` and `Cancel` before the tool converts them to the same text. An unsure choice leaves that group open. The host uses a separate approval before writing.
- After process loss, restore verified host facts and explicitly restart only a safe interrupted question. A fresh run and request ID invalidate stale answers. Reconcile uncertain writes externally. Never retry them automatically.

The 0.6.1 check includes spending and step persistence. Use `tools/check-inspection.sh candidate` for local changes. The offline APK has no Internet permission. The JVM-only candidate test uses a loopback HTTP fixture.

## Continue during a slow read { #background-reads }

In 0.6.1, enable **Settings → In-app agent → Parallel reads and checkpoints**. Then enable **Continue during slow reads** for the selected direct model. This separate grant applies only to new eligible tasks and can incur one additional model charge. A normal step-only assignment keeps its original policy. Disabling the option invalidates the grant. Scheduled work, remote agents, native search, backup routes, OAuth, Koog and custom reasoning settings stay outside this path.

After one second with a single independent read still pending, the client may ask the model for one other independent read. Both tools can run concurrently. An early answer, a repeated call, multiple calls, a proposed change or a request for approval cannot act on incomplete information. The regular request receives the actual results in call order. The provisional tool response stays out of task history and checkpoints. Stopping the task cancels both the tool and any in-flight request. A request failure stops that run.

Use the following binding inside the task factory [below](#tool-steps). Bind `allowExtraRequest` to the original assignment. Check authorization again inside `grantIsCurrent`. Use `selectedCapabilities` and include each eligible tool in `TaskPolicy.readOnlyTools`. Without a task runtime, use `ToolStepPolicy(reads).withBackgroundReads()` on the direct client stream.

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:background-reads"
```

The additional request counts toward the model step limit and reported usage even if its answer is discarded. When combining with [spending limits](#task-spend), pass the binding from `FileTaskSpend.model` into `bindBackground`. The runtime checks available funds for two reservations before the optional request. Each dispatch still reserves separately. Other tasks can spend funds in between. A restarted attempt cannot start a new overlap. The feature runs inside the current task lifetime and does not keep a process alive.

### Cross-turn background tool results { #background-tool-results }

In 0.7.0, `FileBackgroundToolResults` in `harness-runtime` stores tool outcomes (`COMPLETED`, `FAILED`, `CANCELLED`) that finish after their originating turn ended. Entries are isolated by opaque account ID, conversation ID, and host-supplied `grantRevision`, bounded in output/error length and queue size, and deduplicated by `(conversationId, originRunId, toolCallId)`.

Wrap a backend with `bind(...)` to inject unexpired pending results into the next user turn as a `DataPart.MODEL_CONTEXT` block with XML escaping and untrusted-data framing—without modifying stored history or UI models. Entries are acknowledged only after the turn finishes cleanly without errors while authorization remains valid. Acknowledgement wipes stored output and error plaintext while keeping the idempotency receipt. Delete a conversation with `clearConversation` to erase its entries immediately.

## Parallel reads and step recovery { #tool-steps }

In the 0.6.1 Demo, enable **Settings → In-app agent → Parallel reads and checkpoints**. Assign a new local task to a direct model with tools. Ask it to calculate two expressions in the same step. The Demo can run two independent calculations or eligible workspace reads at a time. The model receives the results in its original order. Approval requests and writes wait for earlier work to finish.

For a model that returns both calculations together, interrupt the connection after the calculations. Open **Run history** to check the saved read count. Confirm the restart from the task. The next request includes the saved model calls and results. **View original run** opens the earlier tools without executing them. The new model request can still incur a charge. Restoring the app alone never resends it.

Use `FileToolSteps` from `harness-runtime` inside the existing task backend. Supply a dedicated app-private directory for each account. Grant only deterministic, thread-safe reads with text results. Recheck the original account, credentials and capabilities in `authorized`. The callback must be fast and thread-safe.

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:tool-steps"
```

- `parallelism` limits work in each group. A group joins before the next model request. Cancellation stops its children. Tools must cooperate with cancellation. Calls count against the original task budget. A batch too large for the remaining allowance is rejected before any call starts.
- Recovery covers a contiguous prefix of fully saved read steps in a restartable request containing just the task prompt. An approval, error, file, source, nested agent or other non-text output ends that prefix. A partially completed group is never restored as a complete step. The original safe-read cache still applies on explicit restart. A non-read effect closes the restart window.
- Use `steps.completedCalls(task, runId)` to inspect a saved count. To forget a conversation use `tasks.forgetConversation(id) { steps.clear(it) }`. Keep the original task store and step files together. The latter include sensitive tool arguments, results and provider-specific items such as signed content. A checksum detects corruption. Protect the directory from untrusted writers.
- A restart requires a matching owner, assignment, model, endpoint, instructions, initial input and tool definitions. A mismatched checkpoint stops before another request. The Demo excludes scheduled tasks, remote agents, OAuth, Koog, native search, backup routes and custom reasoning settings. With the switch off, existing behavior is unchanged.
- For an in-app client without task storage, apply `flowOn(ToolStepPolicy(setOf("calculate"), parallelism = 2))` to the direct backend stream. The policy is in `dev.ai.elements.core.provider`. Without storage callbacks this only schedules independent reads. Preserve the original tool events through any adapters.

## Budget model requests { #task-spend }

In 0.6.1, open **Settings → In-app agent → Task model budget**. Choose a direct model with tools enabled. Enter USD per million input and output tokens, including rates for any approved task backup. Set a positive reservation per request, a task ceiling and an account ceiling, in that order from smallest to largest. Open **Run history** to see the original model, token counts and cost estimate. The settings dialog also shows the account estimate and outstanding reservations.

The Demo applies this opt-in policy to new local task assignments on this profile. Older unmetered assignments keep their original behavior. Editing or disabling a policy stops previously bound tasks at their next check. Changing credentials creates a separate ledger and requires fresh settings. The Demo excludes ordinary chat, remote agents, tool fees and native search. OAuth, Koog and custom reasoning settings are unsupported for budgeted work.

Use `harness-runtime` alone for execution. Give each account a dedicated app-private directory and opaque ID. Bind `task.agent` to an immutable grant and check the original account, destination, price revision and credentials in `grantIsCurrent`. Supply `ModelPrice` and `SpendLimits` as decimal USD amounts constructed from strings. For example, at hypothetical rates of 1.25 and 3.50 per million, two input tokens and one output token cost an estimated USD 0.000006.

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:task-spend"
```

- Every [routed model](harness.md#model-routing) step reserves the full request amount before sending, including continuations after tools. The ledger checks both limits in one operation. Missing prices block dispatch. An authorized fallback after a confirmed rejection transfers the reservation and uses the selected model’s own price.
- Usage is counted at the producer before tool execution. Both token totals must be positive because some clients map missing fields to zero. Unknown usage stops the run. Cancellation or a lost response can leave a hold. A confirmed overrun is recorded in full and stops the run. These policy failures use the existing `POLICY` reason.
- Read `spend.entries(taskId)` and filter by `runId`. An entry with a null `estimatedUsd` counts its full `reservedUsd`. The ledger survives restarts, follow-ups and task deletion. Keep it for the entire budget period. It has no automatic resets or reconciliation. Use a single process and one consistent account ceiling per file. This implementation rewrites the account snapshot and suits small local queues.
- Choose a conservative request bound and verify actual invoices with the provider. The estimate uses the two reported token totals and flat rates. Discounts, cache-specific rates, tool charges and gateway markups may differ. A client cannot enforce a provider-side billing cap.

On a local Ollama 0.15.2 server with `qwen3:4b`, the native, Chat Completions and Responses APIs reported both counts. Its Anthropic-compatible route reported zero input tokens, so the budgeted task stopped with its hold intact. This observation applies to that local endpoint.

### Tool fees and vendor reconciliation { #tool-billing }

In the Demo task budget, set a shared fee per search or fetch and separate tool limits per task and account. Open the original task history to inspect model charges, tool fees and outstanding holds for each run. The host supplies vendor statements.

In 0.7.0, `FileToolSpend` in `harness-runtime` meters flat-rate tool calls (`ToolPrice`, `ToolSpendLimits`) separately from token-based `FileTaskSpend`:

- `wrap(...)` reserves `perCallUsd` atomically before invoking `AgentTool.execute`, rejects missing prices, revoked authorization, or replayed `(taskId, runId, callId)` keys, settles on return, and retains the hold as `UNCONFIRMED` on failure or cancellation. No arguments, outputs, URLs, or credentials are stored.
- `reconcile(vendorCharges, now)` matches vendor statement rows by `callId`, transitions matched entries to `RECONCILED` (releasing excess holds), stays idempotent on identical re-imports, and reports `OVERCHARGED`, `UNDERCHARGED`, `MISSING_LOCAL`, `MISSING_VENDOR`, `DUPLICATE_VENDOR_REF`, or `CONFLICT` discrepancies without overwriting conflicting records.
- `reconcileUsage(localRecords, vendorCharges)` reconciles neutral `UsageRecord` items across both `MODEL` and `TOOL` ledgers using exact decimal USD arithmetic.

## Task files { #task-files }

Open the checklist in the chat header and choose **Files** to find the latest delivered file set per task for the selected assistant. Select **Open chat** for earlier versions. Chat shows the document title if available. HTML runs only after a tap. A temporary thumbnail can appear after opening a page. The Demo does not persist preview frames.

Choose **Save copy** on a file or the download action in a preview and select a destination using Android’s document picker. The copy includes the bundled Three.js r128 dependency when referenced using the supported script below. It is separate from the task sandbox. Opening a copy elsewhere uses that application’s permissions and network policy.

For a completed local task with its original provider selected, tap **Edit** on a file up to 64 KiB. Enter a change such as “add a timer” and confirm sending that version to the task model. A successful edit publishes a separate file in a new run. Use **Original** to open or edit the base again. Version numbers follow task turns, so gaps are possible. Switching the displayed file does not delete a version or persist a new default. File validation does not certify application behavior.

In a development build, enable workspace files and use personal mode with a local assistant and a tool-capable model. Ask it to make a touch-friendly Three.js cube game. Tap the progress row while it runs. Tap the tool count in the reply to inspect the original attempt. Tap the play icon to run offline from chat or the original run history. Long instructions can be expanded below the file.

The host binds `publish_artifact` to one task and run. File names are labels. The tool can create HTML, Markdown, plain text, JSON and CSV up to 512 KiB per file, eight files and 2 MiB per run. It cannot edit workspace paths. The Demo checks the saved bytes with `FileArtifactStore`, uses the UI-only `Artifact` card and deletes the sandbox when forgetting the task. A verified file does not establish that the program works.

HTML runs only on demand with network loads, file access and navigation blocked. Inline scripts and the bundled Three.js r128 script at `https://cdnjs.cloudflare.com/ajax/libs/three.js/r128/three.min.js` are supported. Other external dependencies require a different host policy. A single complete HTML code block in an earlier reply can be saved manually from the original snapshot. A truncated summary cannot be used as a file.

## Continue from a saved file (development Demo) { #workspace-recovery }

A queued background request keeps the approved excerpt, original file version and workspace grant revision together. After relaunch the Demo rechecks the source and recipient. Select the file again if either check fails. Re-enabling workspace access does not revive old grants. Unsent drafts are not part of the persisted task.

With workspace files enabled, the assistant can use `read_artifact` to inspect a UTF-8 file up to 16 KiB by exact label in this attempt. If a task stops after publishing a file, check its card in the original chat. Tap the link icon, review the excerpt and destination, and confirm before sending a new request. The interrupted attempt stays in history. The new request receives only the selected excerpt from the file, with no inherited approval.

The Demo checks the task, run, recipient, grant, publication receipt, file ID and digest. If the app stops after local creation but before the tool returns, the Demo checks a pre-write fingerprint, the original call and the actual file bytes. Only a unique, verified match is recovered in chat, history and the file library. The original task remains interrupted. This is explicit handoff to a new request. It does not automatically resume a write or guarantee that a service will deduplicate an external effect.

## Inspect a background run { #run-progress }

### Continue in the original chat (development Demo)

- When several tasks need attention, choose the action on the corresponding chat message. Switching requests preserves unsubmitted answers in memory. After restart, check the new request before granting approval.
- After inspecting an interruption, return to its chat receipt. The Demo offers retry only for the current restartable attempt delivered to this chat with a valid grant. Verify external effects before confirming. A retry starts a fresh attempt and cannot reuse an old approval.
- Expand a completed task and select a tool step, then tap the link icon. Review the redacted excerpt and destination before adding it to the draft. Sending rechecks the source and grant. Reading does not run the tool again. Quoting grants no permission. Pending, denied, ambiguous and question calls are ineligible.

The Demo connects recovery and references to the runtime and composer. Read-only components hold no grants, input drafts or execution callbacks.

### Formatted read-only transcripts (development build)

Use `AgentRunTranscript` to show one authorized run with the same block rendering as chat. While the model is writing, the detail page shows supplied reasoning summaries expanded and repairs unfinished Markdown in the last block. Completed summaries can be opened again. No summary is inferred if a provider did not supply one. A Mermaid diagram is drawn only after its fence closes. In the built-in full-screen viewer, pinch or use the zoom buttons. The center button restores the diagram to the width of the screen. An incomplete fence in an ended run stays as code.

Only supply parts intended for the viewer. The Demo masks sensitive values and only passes top-level reasoning summaries to this surface. Local diagrams support full-screen viewing. Opening a run does not enable approvals, custom code renderers, remote Markdown images or link navigation. `AgentRunHistory` and `AgentRunProgress` keep their earlier minimal display and omit reasoning. See the [UI-only consumer](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/samples/published-consumer/ui-only/src/main/kotlin/MainActivity.kt).


The development Demo shows activity from the current run, with approvals and questions taking priority. Open the combined steps and tool count action for the original history. A tool result alone cannot certify a task-specific outcome.

In **0.7.0**, open **Chat mode and tasks**. Classic chat and Personal assistant share the same execution choices. The selected layout controls the shortcuts. You can keep chatting while a task runs.

| Choice | Behavior |
|---|---|
| Send in chat | The normal conversation handles the turn. Personal assistant also offers **Run as task** for eligible text. |
| Run in background | Sending text creates an independent task when the selected backend supports it. Attachments stay in chat. |
| Let the agent choose | An eligible message reaches the router. If it is waiting on a delegated task, **Continue in background** releases the wait without starting another request. |

With chat delivery enabled, tap the progress row in the original conversation. You can also use **Task center → task → Run history** in either mode. Expand a tool for its available input, intermediate output, result or error. Use the checklist icon for a pending action. The read-only page follows the selected run as it finishes. A follow-up gets a new run ID and cannot replace that page.

For a host integration, collect `TaskRuntime.tasks` for the authorized owner. Capture all three IDs on click and keep them stable while the page is open. Feed each update to the following code.

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:run-progress"
```

- `harness-runtime` supplies `AgentTask.runProgress`. A queued attempt or mutable remote checkpoint can show status without reply content. An absent or ambiguous link must never fall back to the latest answer. `runSnapshot` remains terminal-only.
- `ai-elements-ui` can render `AgentRunProgress` directly from your own `AgentTaskView`. Supply zero or one assistant message for a live run. No runtime, model or network dependency is needed. Redact before display. No approval controls, hidden reasoning, interactive views or remote file loads appear here.
- The view reflects the latest received state. Intermediate outputs may be replaced and are not a durable event log. An ordinary inline stream cannot be retroactively moved into a new task without replaying work.

## Review a past run { #run-history }

In 0.6.1, open a delivered report or its notification to see the tools used in that specific run. In the Demo you can also open a task, select **Run history** and choose **View run details**. Expanding a card shows its saved arguments, result or error. The header shows timing, reported usage and recorded decisions. **Open task** takes you to the current task if you want to follow up.

For example, delegate `What is 11 + 12?` to the offline agent, wait for its report, then follow up with `What is 6 * 7?`. The earlier report still shows **23**. Opening it does not acknowledge the later result or answer a pending question.

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:run-history"
```

- `harness-runtime` provides `AgentTask.runSnapshot(runId)`. Resolve the task in the authorized account and conversation first. A snapshot contains one saved assistant message. If a link is missing or ambiguous, show an unavailable state. A partial local result can be inspected after a failure, cancellation or interruption. Only completed attempts qualify for delivery as successful reports or for model recall.
- `ai-elements-ui` provides `AgentRunHistory`. An app with its own task engine can pass a terminal `AgentTaskView` containing a single assistant message. This view has no approval callbacks and runs no interactive renderers. It can display embedded screenshots. Remote files are represented by labels without fetching their contents.
- Apply your own access and redaction policy in `prepareForDisplay`. The Demo masks common credential fields and browser form input for this screen only. Free text and screenshots may still contain sensitive information. The task store retains the original saved data under the host's retention policy. Truncated outputs stay truncated. Reviewing a run never executes tools or sends history to a model.

## Try the offline sample

Connect one Android device or emulator. Install the sample from the repository root.

```bash
./gradlew :samples:personal-agent:installDebug
```

Open the installed app. The scripted model and the note tool work offline.

1. Tap **Save a note in the background**. If the starter buttons are hidden, enter `save_note {"text":"Review the report"}` and choose **Run in background**.
2. While the note awaits approval, type `What is 12 * 8?` in the main composer and use ordinary Send. The calculator returns **96**.
3. Open **Inbox**, select the note, enter `What is 6 * 7?` in **Instructions for the next turn** and tap **Queue**. The original request still needs a decision.
4. Inspect the proposed write and choose **Deny**. The note stays untouched. The task advances to **Attempt 2** and calculates **42**. Return to chat to see the original **96**.

The [single-file sample](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/samples/personal-agent/src/main/kotlin/dev/ai/elements/samples/personalagent/MainActivity.kt) also shows how to handle cancellation and storage failures. To try proactive delivery and multiple chats, install the [full Demo](../develop/demo-app.md).

## Add independent work to a chat

| What you need | What to add |
| --- | --- |
| Task views for your own executor | `ai-elements-ui` and its transitive `ai-elements-chat` dependency. Construct `AgentTaskView` from your data. |
| A task owner with no Compose dependency | `io.github.junelegency.harness:harness-runtime`. Supply a scope, a `TaskStore` and a factory for each run's `ChatBackend`. |
| Both | Use `AgentTask.asView()` to project a runtime record into the UI. The [consumer build](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/samples/published-consumer/personal-agent/build.gradle.kts) shows the complete dependencies. |

Keep ordinary turns on `ChatController`. Create one `TaskRuntime` per account and store. Call `start()` when the host starts and `assign` on a user's explicit handoff. In this example one offline agent handles every assignment.

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:task-runtime"
```

Wire the screen in three steps.

1. Collect `tasks.tasks`, filter by the current `conversationId` and map each record with `asView()`. Give `PersonalAgentChat` the controller, the views and callbacks for submission, the task list and a selected task. Return `true` from `onDelegate` after the runtime accepts the prompt.
2. For a custom layout, use `AgentTaskBar`, `AgentTaskCard`, `AgentTaskList`, `AgentTaskDetail`, `AgentAttentionCard`, `AgentReport` or `AgentInbox` independently. The [UI-only example](https://github.com/JuneLeGency/ai-elements-kotlin/tree/main/samples/published-consumer/ui-only) uses its own task data.
3. Capture `id` and `runId` from the displayed task. For `decide` and `answer`, also capture the request ID. If the operation returns `false`, refresh the view before trying again. Call `markRead` for the displayed run after showing its result.

The sample uses `viewModelScope`. Rotation retains the ViewModel. Finishing the activity ends that scope. To outlive a screen, provide an application or service scope and manage the Android lifecycle in the host. The Demo uses an application scope and a foreground service during execution. Android may still reclaim the process.

<figure>
<img src="../assets/screenshots/tasks-light-en.webp" width="355" loading="lazy" alt="Task list with an unanswered question, work in progress and an unread result">
<figcaption>AgentTaskList on a Xiaomi 17 Pro Max with example trip data.</figcaption>
</figure>

## Control a task from the Demo

Open **Chat mode and tasks** in the top bar. In the development Demo, choose **Personal assistant** to queue eligible text with Send or **Chat options → Let the agent choose** to enable automatic routing. See [mode settings](harness.md#try-the-task-controls-in-the-demo).

Use a text-only message in the conversation that owns the task. These examples assume the original goal was exactly `Report` or `周报`.

| Input | What happens |
| --- | --- |
| `/status Report` / `查看任务 周报` | Open the task to see progress and pending requests. |
| `/follow Report: Add prices` / `补充任务 周报：加上价格` | Review the target and confirm the instruction for the next turn. |
| `/stop Report` / `停止任务 周报` | Confirm which active task to stop. |
| `/status` | Choose a task in this conversation. |

The Demo accepts an exact ID or a full goal. Duplicate goals open a chooser. A follow-up runs after the current turn succeeds. Use the pending question or approval card to unblock the current turn.

## Route work

Bind each worker key to an approved endpoint, model and capability set. Resolve the key again when queued work starts. If the configuration has disappeared, surface the failure. Keep credentials in the host's credential store.

Ordinary `SubAgents` waits for the delegated answer. For a responsive parent conversation, give its model the `TaskRouter` capability. It uses the existing `delegate_task` schema. The example gives the writer two seconds to answer. Configure the runtime's backend factory to handle the `writer` key.

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:task-router"
```

Keep the router instance. Call `detach(conversationId)` when the user sends a new message. Waiting also ends on completion, a request for user input or timeout. The worker keeps its own task ID. A new turn receives a new run ID.

`withTaskContext` wraps the entire parent turn. It adds up to eight task records and one recent result summary to a copy of the latest user message. In apps that switch providers, use the `include` predicate to filter by permitted provider and delivery policy before adding any context.

### Look up an incomplete result { #read-task-result }

**Development build.** Within a tool call, use `router.hasReadResults(dependencies)` before asking the user to resolve conflicting reports. This checks the current turn, router, conversation, pinned run IDs and live read permissions. It returns false outside the turn, after a revoked read or if a distinct run is missing. Repeat calls to one source cannot satisfy a two-source requirement. The host decides whether to gather more evidence or ask a question. A read can return an excerpt and does not verify a claim.

**Before tool approval (development build).** Use `dev.ai.elements.core.agent.withToolPrerequisite` on the local backend inside the router scope. Return a public reason for a deferred tool, or null to continue normal approval. For example, the Demo checks `router.hasReadResults(plan)` before additional file, knowledge or web reads. Leave the tools needed to satisfy the prerequisite available. The check runs before requesting approval and again in the execution coroutine just before dispatch. A tool without approval checks once at dispatch. Capture a stable source revision and compare it with live state on every check. Keep checks side-effect free and safe to repeat. An earlier approval can be followed by a denied call if the source changes. A denied attempt may consume a tool-call slot but never invokes the tool or its result observer. Continue to authorize at the destination for any work already dispatched. This applies to `runTool` and `runToolWithContent`. Custom loops must enforce their own checks.

**Full text within a budget (development build).** Use `router.withRequiredResultPages(dependencies, backend, maxPagesPerResult = 2, permitted = mayRead)` with the same router’s `resultReader`. Select one or two runs and allow 1–4 pages per run. Each tool call consumes one page of up to 6,000 UTF-16 units without splitting surrogate pairs. Tell the model to repeat the same selector while `hasNextPage` is true. Page numbers start at 1 for multi-page results. A fresh turn starts over. Each read checks permissions. If a source cannot fit, the wrapper fails before starting the backend. In this mode `hasReadResults` stays false until all selected pages have been read. Budget tool calls and model context separately. This covers the last assistant message’s text only, excluding files. The Demo sets `maxPagesPerResult = 3, maxTotalPages = 4` so a three-page report can share the budget with a one-page report. With the original overload each source retains its own cap. Check `ChatBackendException.resultPageBudgetExceeded` or the persisted `TaskAttempt.resultPageBudgetExceeded` before suggesting a narrower scope. The page count is a text limit, independent of provider token limits and billing.

For mandatory checks, register `resultReader` and use `withRequiredResults(dependencies, backend, permitted)` on the same `TaskRouter`. The initial context indexes one or two exact runs without including their results. The host supplies recipient and delivery checks. Missing runs, revoked access or incomplete reads prevent successful delivery. Text and files produced before all reads are dropped. Tool and usage events still flow. A lookup proves access to the receipt, not the correctness of a conclusion.

Register `router.resultReader(conversationId, mayRead)` on the parent agent and wrap its entire turn with `withCoordinatedContext` on the same router. The Demo opts in for automatic personal routing with eligible tasks.

The model calls `read_task_result` with a `taskId` and `runId` from this turn's board. By default, each turn can read two distinct completed runs, up to 6,000 UTF-16 units from each final assistant message. Treat `resultTruncated` as incomplete evidence. Reading leaves delivery status and approvals untouched and never starts work. Replaced runs and records outside the board are unavailable.

Both the board filter and `mayRead` must synchronously recheck the current account, recipient and credential revision on repeated calls. The built-in loops check delivery throughout the turn. The model receives the excerpt and may quote it. The parent tool transcript keeps a receipt. Revoking access cannot recall data already sent. Custom transports must guard their own sends and logs.

To interpret commands, pass a classifier returning `TaskIntent` to `route`. The app decides whether to act. For `CLARIFY`, show `choices` from that chat. When the user confirms, recheck the parent chat and pass all three IDs to `TaskRouter.followUp` or `cancel`. The [command parser](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/demo/src/main/kotlin/dev/ai/elements/demo/TaskCommands.kt) and [host](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/demo/src/main/kotlin/dev/ai/elements/demo/ChatViewModel.kt) show how to keep approvals in the human interaction path.

## Proactive updates { #task-wakeups }

0.7.0 adds optional `TaskWakeups`. In the Demo, select a direct model without fallback, set a [task budget](#task-spend), then enable chat delivery and proactive updates under Automation. Only new chat assignments to that profile qualify. Pending questions and approvals also require attention alerts. Turning off chat delivery revokes consent.

Use one owner per private file. After restoring tasks and receipts, and whenever tasks or preferences change, schedule the later of `nextAt()` and the end of quiet hours. A null deadline means no work. Read current notes with `reports()` and call `forget(taskId)` on deletion. Check the conversation, recipient, credentials, delivery and budget generation in `maySend`. Pass the guard from `meteredModel` to `FileTaskSpend.model` as `stillAuthorized` with only the original primary model.

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:task-wakeups"
```

Human requests take priority over failures and interruptions. Successes wait five seconds for batching. Up to eight events in one conversation share one read-only update. The model gets fixed instructions and status counts. The leading task and its account pay for at most one additional request. For a waiting task the ledger checks for one additional request worth of headroom for continuation. A durable claim precedes inference. Budget refusal, failure or uncertain outcomes after a crash do not trigger retries. Original reports and decision controls remain independent.

## Development build · Independent review and memory { #autonomous-review }

Ordinary tasks return an answer in the conversation. Only explicit composer sends create a user bubble. The answer replaces progress and has a link to the original run. The task center retains the draft, live requests, failures, receipts and tool calls. `AsyncReply` belongs to the UI artifact and does not dispatch work or edit model history.

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:reviewed-run"
```

- **Review.** Opt into independent review on a staged goal. The Demo authorizes at most five tool-free calls including the draft. A separate request compares the answer with the goal and reports, without the producer's self-assessment or main note. It uses the same selected model. Only an explicit revision verdict allows a second candidate and check. Rejection, malformed evidence, lost transport, cancellation and revocation cannot publish a candidate or retry a write.
- **Memory.** Enable task sharing for the main note and opt in on the goal. A pin ties the note version to the original credential and grant generation. Only a masked preference excerpt (up to 600 characters) goes to the producer. Recheck the note at each request. A result can be submitted for separate approval in the memory center. It is never committed automatically.
- **Resources.** Apply host capacities at startup and on changes. Unspecified keys remain exclusive and zero stops new admissions. Reducing capacity never interrupts active runs. The Demo moves the local inference pool from two slots to one in power saver mode.

## Development build · Staged goals { #staged-goals }

Choose **Review in two stages** to authorize two tool-free model calls. The draft quotes each selected report. The second call checks the draft against those same pinned reports. The Demo checks the verdict, quote order and exact excerpts before publishing either response. This verifies source presence, not the truth of each claim. The final answer proposes one next step. Adopting it opens an editable draft and does not submit a third call.

Optional next-day review fixes the earliest start at 09:00 on the following local calendar date when you confirm. A network-constrained WorkManager request carries only task and run IDs. The OS may delay execution. The queue survives process loss and rechecks authorization and dependencies. The host re-registers outstanding wakes at startup. Queue persistence and system scheduling are separate transactions. Already-started interrupted calls require explicit review.

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:stage-admission"
```

`submitStagesOnce` saves up to 16 assignments in one snapshot. Use a stable occurrence ID, a pure non-blocking builder and a host gate that checks the pinned inputs. The runtime supplies admission and deduplication. The host supplies evaluation, dates, budgets and wake-ups. Keep the full occurrence during its retry window. Use `repair` to retain accepted references and identify replacements. After confirmation, pass `repairOf` to mark the failed assignment read in the same snapshot as its replacement. Never silently substitute a newer run.

## Development build · Durable goals { #dependent-goals }

In Personal assistant mode type “After both tasks finish, compare the two options” or use **New dependent goal** in the summary. Select one to four runs and confirm. The Demo stores the exact references with the task. Waiting consumes no execution slot. After all approved reports arrive the same direct model receives their bounded summaries for a single tool-free turn. When you choose **Wait for my approval**, the goal remains queued across process death. Confirm in the summary. Revising or failing an input blocks synthesis. Select the new runs explicitly.

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:prerequisites"
```

The runtime evaluates references and returns inputs only when all are ready. Persist the plan with the downstream assignment, check ownership again before use, and install the queue gate before restoring tasks. Wake the queue when delivery or authorization changes. Keep one active runtime per task file.

**Parent chat** · A progress row is replaced by a run-linked report with status, a masked preview of up to 600 characters, sources where available and an entry to the original transcript. Tool arguments stay out of the card. A report does not start another model turn. The user can opt into separate budgeted briefs. Classic defaults to inline execution and retains earlier cards and pending decisions. Switching modes never cancels accepted work. The personal Auto router can offer a model-proposed follow-up or revision. Only the host can confirm it. Agent-server connections retain their own execution protocol.

## Development build · Coordinate tasks { #coordination }

If a prerequisite changes before synthesis, the old join stops. Open the task summary and choose to replan. Locked sources retain their delivered runs. Numbers show the input order. Review the version and excerpt before confirming each replacement. A newer run is never preselected. If a retained source changes again, reopen the plan. Create a new goal to change retained inputs or add more sources.

In Personal assistant mode type `/summary` to inspect the current chat's delivered results. Unread failures or interruptions surface above the composer. Open the original run for diagnostics. No model call is needed for this local summary. Auto routing can include up to three recent authorized results from the same direct connection on the next turn. The total result excerpt budget is 1,200 characters. Existing `withTaskContext` callers still receive at most one result.

- Use `follow up on Report: include prices` to add a turn. A vague reference such as `what about that task?` asks you to choose if several local assignments qualify. Confirmation targets one run. The Demo uses conservative local patterns, not a general language classifier.
- Use `/revise Report | Compare only weekend prices` or **Change goal**. Confirm the replacement. It retains history and task budgets, cancels the superseded active run and starts a new run with only the new prompt. No approval carries over. Already completed actions remain effective.
- Supply a fast, side-effect-free live grant predicate. Replacements require restart-safe local policy. Stale targets, queued follow-ups, remote handoffs and uncertain writes must be resolved first. On refusal refresh the snapshot. A failed replacement checkpoint leaves the old request intact.

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:coordination"
```

### Reduce repeated prompts within one run { #run-consent }

Queued follow-ups stay visible as individual messages. Pass a known merged follow-up to `splitCoalescedFollowUps` for display only. This projection neither changes the model history nor resubmits work and cannot establish identity or consent.

Use `TaskRuntime.submitFromMessage` to persist a host-generated message ID in the initial task write. This ID correlates UI rows only and grants no permissions or deduplication.

Reading settings accept up to eight public HTTPS URLs for automatic reads. The list starts empty. Use exact URLs on allowed hosts without queries or fragments. Sites receive paths and models receive page content. Clear and save to revoke. Review two to four simultaneous page requests in the original chat to approve just the listed reads together.

Direct chat requires a separate opt-in under web reading. It shares the exact page list with enabled background tasks. Remote agents, child agents and fallback routes do not inherit this foreground authorization.

`reviewedTaskPolicy` → `ReadReview.AUTOMATIC` / `GROUP` / `INDIVIDUAL`. `TaskRuntime.approveGroup` checks live requests in one conversation. Hosts must verify provenance, arguments and authorization. Classification errors require individual review.

For an eligible personal chat web read, **Allow** approves the current page. **Allow for run** also permits two more reads on exactly the same trusted HTTPS host during this task run. Paths go to the site and results go to the current model. Revoke from chat to stop future admissions. A different approval scope, query string, changed permission or credential cannot use the grant. It does not cover files, writes, paid searches or questions. Investigation tools with separate permissions still require individual approvals.

Call `TaskRuntime.approveForRun` only after the user confirms the specific request and scope. For trusted local reads, validate the tool implementation, recipient, grant revision and actual arguments. A category alone is insufficient. Do not include secrets in the scope label. Observe `approvalScopes` and call `revokeApprovalScope` to withdraw consent. A follow-up, restart or new process receives no prior authority. `APPROVED_SCOPE` and `AUTO_APPROVED` are receipts only. Tool budgets and grants still apply.

Automatic goal review checks the candidate in a separate context. A pass requires both explicit acceptance and successful completion. This never grants permission to run tools or guarantees factual correctness.

## Human decisions and the main agent { #human-feedback }

In 0.7.0 the host can observe human interaction immediately and choose how much context reaches the main model. A task starts independently when submitted. The direct Demo router waits up to two seconds for a quick result. An approval, a question or a manual handoff ends that wait early. Only the worker waits for the decision.

- Collect `TaskRouter.humanFeedback` in the original parent scope. Each snapshot includes task and run IDs, status, decision count and the last decision. Identical snapshots are suppressed. A slow collector can miss intermediate changes. Cancel or rebind on access changes.
- Use `withHumanFeedback` for ordinary chat. It adds only interaction state to a temporary copy of the next user turn. `withTaskContext` already includes that state plus goals and the latest result summary. Use one wrapper per parent. Both paths apply the host filter before selecting up to eight tasks.
- Direct chat delivery in the Demo checks the original conversation, connection, credential generation and chat delivery policy. In development builds, use the card above the composer to approve once, deny or submit a form. Switch between pending requests without opening the task center. Task history stays read-only.
- Bind the card to the displayed snapshot with `interactionFor`. The handle privately references the pending form or tool. Capture it from the original task, localize the UI separately, and discard it when the request changes. Reusing an ID cannot carry consent to different arguments, a changed question, schema, URL or source. A single local approval must also match the proposed invocation. Custom backends that provide no tool details must implement their own argument checks. Check the current conversation, recipient and grant in `allowed` before rendering and at submission. The callback runs under the runtime lock and must be fast and side-effect free. Never send the handle to a model. A false result means refresh the card. An interrupted local run requires explicit restart and fresh consent when restart is safe.

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:human-feedback"
```

For a direct OpenAI Chat Completions child with local guides enabled, the Demo can include up to 1,200 characters from its latest completed local knowledge result in a temporary follow-up context. It skips fallback routes, explicit restarts and remote tools. The original tool receipt stays in the child history.

A decision never grants another action. Match task, run and request before calling `decide` or `answer`. Only the original waiter receives the answer or edited arguments. An expired response cannot resume the task. These wrappers never start a new model request on their own. If the parent needs a separate inference, authorize and budget it in the host.

## Deliver one report per run

A zero `waitMillis` returns an acceptance receipt. A positive wait lets the parent use a quick answer directly. Defer terminal delivery during `inlinePending` and suppress a duplicate when `reportedInline` is true. With `withTaskContext`, a failed, cancelled or empty parent response releases the result for background delivery.

For a timeline, provide `LocalConversationReports` with `ConversationReport(id, createdAt, content)` entries scoped to the visible conversation. Use the run ID as the stable key, epoch milliseconds for time and a composable that opens the matching attempt. Repeated IDs keep the latest content. These reports stay outside model history. Reading a result clears the inbox marker while the report remains in chat. See the [Demo timeline](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/demo/src/main/kotlin/dev/ai/elements/demo/ui/TaskHistory.kt).

## Isolate execution

Use `TaskPolicy.resources` for exclusive keys such as a workspace or browser session. Unrelated jobs can run concurrently. Call `selectedCapabilities` inside the capability factory so local tool filters and budgets apply before execution. Declare `requiresApproval` on tools that change user data and pass the runtime's approver to each backend.

Version 0.6.0 supports revocation. Pin an opaque grant version at assignment and use this example only for an authorized task. Read the current grant from a thread-safe store, returning null on revocation. Checks run before creating the capability, on invocation after approval, before cached reads and after the execution checkpoint. They cannot recall requests already sent. When the original policy is unavailable, `restart` returns false and pending instructions are retained. See [web search](harness.md#web-search).

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:revocable-task-tools"
```

`timeoutMillis`, `maxToolCalls` and `maxTokens` apply to one run. `maxTaskMillis`, `maxTaskToolCalls` and `maxTaskTokens` include previous attempts and follow-ups. Usage is provider-reported, so the last request can cross the token limit. `RunMetrics` gives durations, counts and failure categories without prompt text.

Use `Planning(TaskPlanStore(directory, taskId, runId))` for a persistent plan. `LayeredMemory.files` provides bounded user, project, conversation and task context. Tools write to the most specific supplied layer. After all work stops, use the cleanup callback of `forgetConversation` to remove app-owned data. Make cleanup safe to repeat.

## Switch between classic harness and personal agent { #coexistence-switching }

In 0.7.0, `ExecutionMode` (`INLINE`, `BACKGROUND`, `AUTO`), `SendTarget` (`CHAT`, `TASK`, `ROUTER`), `ExecutionMode.resolveSendTarget`, `ConversationRouting`, and `TaskRouter.conversationBackend` in `harness-runtime` let one conversation switch cleanly between classic in-app execution and personal-agent delegation without recreating `ChatController` or copying the Demo's routing rules.

- **Per-turn evaluation.** Switching `mode` takes effect on the next send while already-running background tasks keep their original `taskId`, `runId`, and grants untouched.
- **Attachments, structured data, and trailing turns.** Turns ending with a non-user message or containing any non-text part (`FilePart` attachments or `DataPart` payloads such as A2UI actions and `DataPart.MODEL_CONTEXT`) always route to `SendTarget.CHAT` so structured data is never dropped and earlier user turns are never re-dispatched. Starting a new turn detaches any lingering foreground wait (`waitMillis > 0`) on that conversation without stopping the background task. When combining with `FileBackgroundToolResults`, wrap `inlineBackend` and `routerBackend` individually rather than wrapping the returned backend.
- **Non-delegatable backends.** Profiles where `canDelegate()` returns `false` always route to `SendTarget.CHAT`.
- **Fail-closed isolation.** `includeInTaskContext` defaults to `{ false }` so switching providers or credentials never leaks task boards or human-feedback receipts across destinations. `INLINE` stays free of `delegate_task` and task-board context unless `includeHumanFeedbackInInline` is explicitly opted into.

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:coexistence-switching"
```

## Restore and deliver

Call `restore()` on startup. Observe `storageError` and retry `restore()` once storage is available. Inspect `AgentTask.attempts` in **Run history** for timings, usage and decision receipts. Receipts omit the content of human answers.

| Situation | Safe next action |
| --- | --- |
| The UI was recreated | Subscribe again. A live request retains its original run and request IDs. |
| The process exited with work queued | `restore()` can admit work that had not started. |
| A local run lost its process | Inspect the interrupted run and verify external effects. Old approvals are invalid. `resumeFollowUps` runs pending instructions without repeating the failed action. |
| A local step is safe to retry | Enable `allowLocalRestart` only for guarded execution. List only deterministic reusable reads in `readOnlyTools`. `restart` creates a fresh run and requires a new decision when applicable. |
| A remote task already exists | Verify the original endpoint, task ID and context ID. Use `reconnect` for a retained failed or interrupted run, or `attach` to open a verified receipt on another client. |

See [scheduled work and delivery](harness.md#scheduled-runs) for `TaskMonitor`, WorkManager and `TaskOutbox`. The [A2A guide](../protocols/a2a.md) covers `verifiedReceipt`, `canReconnect`, empty-history status lookup and cancellation confirmation.
