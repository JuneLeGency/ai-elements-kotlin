# Personal agent in one Kotlin file

Run `./gradlew :samples:personal-agent:installDebug` from the repository root. This Android app uses an offline model and a real tool that writes one note to private preferences. It needs no account, server or model key.

## Try the full flow

1. Use the **Inline**, **Background**, and **Auto** chips below the header to switch execution mode live on the same conversation without recreating `ChatController` or interrupting active tasks.
2. Tap **Save a note in the background**. While the task waits for approval, type `What is 12 * 8?` in the main composer and use the normal Send button.
3. Open **Inbox** and select the note. Open **View run 1** to inspect the waiting tool without granting approval. Tap **Back** to return to task controls. Type `What is 6 * 7?` under **Instructions for the next turn** and tap **Queue**. The current approval remains pending.
4. Inspect the tool arguments. Approve to save the note, or deny to leave the note untouched. The offline agent finishes its answer and processes the queued calculation as **Attempt 2**.
5. Return to chat and start another task with **Run in background** and `save_note {"text":"Review the report"}`. Open it and tap **Stop task**. Check the task bar's **All** filter to find the cancelled task. Inbox shows open requests and unread results.
6. To exercise recovery, start another note and close the activity while it awaits approval. Reopen the app and review the interrupted task. **Retry last instruction** starts a fresh attempt and requires a new decision. If you had queued a follow-up, **Run queued instructions only** skips the interrupted instruction and starts with fresh context.

On a short screen the starter buttons may be hidden. The same `save_note` prompt works from the composer. The offline model recognizes literal tool names and basic arithmetic.

## Copy it into an app

[MainActivity.kt](src/main/kotlin/dev/ai/elements/samples/personalagent/MainActivity.kt) contains the entire example. The [standalone consumer](../published-consumer/personal-agent/build.gradle.kts) compiles this file against the BOM, `ai-elements-ui` and `harness-runtime`, alongside AndroidX Activity Compose and Lifecycle ViewModel Compose. The runtime is available on Maven Central. To build the local Maven artifacts and verify external consumption, run `tools/check-published-consumer.sh 0.6.0-local-check`.

- In `Assistant`, replace the mock `ModelBinding` with a [configured model](../../docs/guides/harness.md#model-bindings). Add your own capability factories in `groups`. Keep the supplied approver on both execution paths.
- `ChatController` drives normal chat through `TaskRouter.conversationBackend` so **Inline**, **Background**, and **Auto** share one controller. `TaskRuntime` owns each assignment, approval and follow-up. Pass `task.asView()` to the UI, and use the original task ID, run ID and current request ID for actions.
- The sample enables local retry only for a guarded worker. Its only reusable tool is `calculate`. Running a write closes that attempt's retry window. Keep restart disabled for backends whose side effects bypass the runtime.
- Keep the selected run ID separate from the current task. Feed `task.runProgress(selectedRunId)` to `AgentRunProgress` for inspection. Resolve ownership and redact content first when replacing the offline fixture.
- `FileTaskStore` persists tasks in the app's private directory. This sample uses one conversation and a ViewModel lifetime. Rotation retains the runtime. Finishing the activity ends that scope, and ordinary chat history is in memory. The [Demo](../../demo) shows application-scoped execution, notifications, multiple conversations and routing.

See the [personal agent guide](../../docs/guides/personal-agent.md) for delivery and recovery policies.
