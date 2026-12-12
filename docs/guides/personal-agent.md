# Personal agents

Try the [offline app](https://github.com/JuneLeGency/ai-elements-kotlin/tree/main/samples/personal-agent) with `./gradlew :samples:personal-agent:installDebug`. Enter “What is 12 * 8?” and choose the background action. Send a second question in chat, then open the task bar to inspect the calculation. The sample uses only public APIs and needs no account, model key or server. The development branch includes the new artifacts. Build them locally until a release includes them.

Tap **Save a note in the background**. While approval is pending, use regular Send to calculate `12 * 8`. Open **Inbox**, queue `6 * 7` on the note and decline the write. Chat retains 96, the note stays untouched and the second attempt returns 42. This path uses the offline model and public components. See [A2A handoff](../protocols/a2a.md) to continue on another client.

## Add independent work to a chat

Combine `ai-elements-ui` with `io.github.junelegency.harness:harness-runtime`. Keep ordinary prompts on the existing `ChatController`. In the example, `start` calls `TaskRuntime.restore()` on host startup and `assign` calls `submit` from a user action. Use an application or service scope to outlive a screen. The small sample uses the ViewModel lifetime. The full Demo uses an application scope and a foreground service for active work. Android can still reclaim the process.

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:task-runtime"
```

Use `PersonalAgentChat` to combine normal send and explicit handoff. Pass only the current conversation's tasks. You can also embed `AgentTaskBar`, `AgentTaskCard`, `AgentTaskList`, `AgentTaskDetail`, `AgentAttentionCard`, `AgentReport` or `AgentInbox` individually. Reuse the task ID and the displayed run ID for every action, plus the exact request ID for approvals and answers. A false response indicates a stale action. Mark the specific result read after displaying it. Keep task actions available when the user changes presentation modes.

The UI needs only `AgentTaskView` from `ai-elements-chat`. Construct it from your own executor or call `AgentTask.asView()` with `harness-runtime`. Routing keys, attempts and recovery cursors stay in the host. Route both chat and task decisions through the host callbacks.

The projection belongs to `ai-elements-chat`. The optional `harness-runtime` owns `AgentTask`, `TaskAttempt` and `TaskDecisionRecord`. The [UI-only consumer](https://github.com/JuneLeGency/ai-elements-kotlin/tree/main/samples/published-consumer/ui-only) builds a card from its own data. The Demo filters model context by originating conversation, provider binding and chat delivery policy. Switching providers does not automatically forward task context to the new provider.

## Control a task from the Demo

Open **Chat mode and tasks** in the Demo's top bar and select **Personal assistant** or **Let the agent choose**. The first adds explicit handoff beside Send. The second lets an in-app agent delegate. The [mode guide](harness.md#try-the-task-controls-in-the-demo) covers chat history and execution preferences.

Try these text-only commands in a chat where you have assigned a task named `Report`.

| Input | What happens |
| --- | --- |
| `/status Report` / `查看任务 周报` | Open the task, including progress, questions and approval details. |
| `/follow Report: Add prices` / `补充任务 周报：加上价格` | Review the target and the exact instruction before queuing a new turn. |
| `/stop Report` / `停止任务 周报` | Confirm which task to cancel. Other tasks keep running. |
| `/status` | Choose a task from this chat. |

Use the full goal or task ID. Duplicate names open a chooser. The Demo recognizes a few phrases such as “show my tasks” and “cancel that task”. Commands are parsed from the composer. Unrecognized messages follow the selected execution mode. A follow-up runs **after** a successful turn. Use the task's pending question or approval card to unblock the current turn.

With the offline provider and **Let the agent choose**, send `wait: long report`. Tap **Continue in background** or type another question. The original task stays in **Task center**. To try a remote handoff, configure a remote agent and open **Execution device**. The skill filter uses the remote agent card. A choice applies to new assignments. Existing work stays bound to its original endpoint.

## Route work

The app supplies a stable agent key and a backend factory. Bind each key to the intended endpoint and model. A queued job must fail visibly if its provider disappears. Keep API keys in the application's credential store. `TaskRouter` can route existing `delegate_task` calls to independent workers through the front desk's capability. Ordinary `SubAgents` still waits for the final answer. The front desk can use a smaller model while the worker uses a specialist model.

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:task-router"
```

Retain the router to call `detach(conversationId)` on new input. A wait ends when the worker finishes, needs a user, reaches the waiting deadline or detaches. The worker keeps its original identity. Use `resolveTarget` inside the current conversation and ask the user to pick when multiple tasks share a name. A follow-up queues a new turn with its own run ID. Bind every user action to the card the user saw.

Use `route` with a rule or a classifier. It proposes an action for the host to confirm and apply. If the result requires clarification, display only the candidate tasks from that chat. `withTaskContext` adds up to eight task statuses and the latest completed summary to a copy of the current user message. The stored transcript stays compact.

For a command implementation, see the Demo's [parser](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/demo/src/main/kotlin/dev/ai/elements/demo/TaskCommands.kt) and [host](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/demo/src/main/kotlin/dev/ai/elements/demo/ChatViewModel.kt). Return a `TaskIntent` from the classifier. For `CLARIFY`, present `choices`, then capture the selected task and run IDs. Recheck the originating conversation when the user confirms. Call `TaskRouter.followUp` or `cancel` with all three IDs. A stale target requires a fresh choice. Approvals and answers always use the request ID from the live task.

## Deliver one report per run

With `TaskRouter.dispatch`, a positive `waitMillis` gives the parent a chance to use the answer directly. Defer terminal delivery while `inlinePending` is true. When `reportedInline` is true, the reply has already gone back to the parent. A zero wait returns a receipt and leaves the result for background delivery.

The Demo keeps a separate ledger of delivered chat summaries, keyed by run ID. When rendering `Conversation`, scope `LocalConversationReports` to the visible chat and supply a list of `ConversationReport(id, createdAt, content)`. Use a stable run ID, epoch milliseconds and a composable that opens the task. The timeline keeps the latest copy for a repeated ID. These entries stay out of the backend history and have no regenerate or rewind actions. Reading a result clears its inbox marker. Its chat summary remains available when the chat reopens. The [Demo integration](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/demo/src/main/kotlin/dev/ai/elements/demo/ui/TaskHistory.kt) opens the matching trace for an earlier run.

## Isolate execution

Use `TaskPolicy` for resource names, timeout, tool allow-list, tool count and reported token budgets. Only jobs holding disjoint resources can run together. For local enforcement, call `selectedCapabilities` inside the harness capability factory before invoking any tool. Data-changing tools still require approval. Usage reports may arrive after a model request, so the last request can exceed the budget. `RunMetrics` records timing and counts without prompts. Keep one runtime per store and account.

Use `Planning(TaskPlanStore(directory, taskId, runId))` to trace a step's last writer. `LayeredMemory.files` reads bounded user, project, conversation and task context. Its tools write to the narrowest supplied layer. Delete task files via the cleanup callback on `forgetConversation` after work stops. Store transcripts in app-private storage and choose a retention policy for attachments.

## Restore and deliver

Call `restore()` before displaying recovered tasks. Queued work may run again. Local work that had started is marked interrupted after process loss. A live waiter can reattach to a new UI. A lost waiter cannot accept an old approval. A published result and its unread marker share one record. Check `storageError` and retry persistence after correcting the cause.

Open **Run history** in a task to review `AgentTask.attempts`. Each attempt carries its run ID, timing, usage, failure category and decision receipts. Decision receipts omit the user's answers. The per-task budget fields `maxTaskMillis`, `maxTaskToolCalls` and `maxTaskTokens` include previous attempts and follow-ups.

After a failure or interruption, check any external effects first. **Run queued instructions** calls `resumeFollowUps` to start the remaining requests in fresh context. **Retry last instruction** calls `restart` for an eligible local run. Opt into `TaskPolicy.allowLocalRestart` only when all effects go through `selectedCapabilities`. List only deterministic, reusable reads in `readOnlyTools`. Starting any other tool closes that attempt's restart window. A new attempt gets a fresh ID and requests approval again when required.

Use `TaskMonitor` for source events and [WorkManager](harness.md) for scheduled wake-ups. `TaskOutbox` stores per-channel receipts and individual attachment acknowledgements. An empty channel set is silent. Choose inbox, chat, notification or attention channels. Defer alerts with `quietUntilMs`, then call `flush` on startup, at the deadline and when connectivity returns. The host schedules these wake-ups. Before acting, verify the delivery still matches the current run. Use the stable delivery key at the destination because a process may die after sending and before saving its receipt.

For [A2A](../protocols/a2a.md), bind the server task ID and context ID to the original provider. Opt into `canReconnect` only for a backend that can look up existing work. Pass the saved values as `resumeTaskId` and `resumeContextId` to `A2aTaskBackend`. The runtime supplies an empty history on reconnection. **Check remote task status** calls `reconnect` for a failed or interrupted remote task with a valid receipt. Authenticate at the remote service before retrying an authentication request. Wire `cancelRemote` to `A2aAgent.cancelAndConfirm` when stopping a remote run requires confirmation. Check the server's final state before repeating external actions.
