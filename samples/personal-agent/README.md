# Personal agent sample

Run `./gradlew :samples:personal-agent:installDebug`. No credentials or reference server are needed. Try **12 * 8** with **Run in background**, then send another question with the regular send button. Open the task bar to review results, stop a running task or see which items need attention.

[MainActivity.kt](src/main/kotlin/dev/ai/elements/samples/personalagent/MainActivity.kt) has two independent owners. The chat controller handles ordinary prompts. The task runtime owns assignments and their histories. Both build backends with the supplied approver. Swap the mock model binding for a configured provider or replace the factory with your own ChatBackend. The file store uses the app's private directory.

Try `save_note {"text":"Review the report"}` in either mode. The offline agent recognizes the tool name. Decline the request or approve it to save a single note in this sample's private preferences. The tool is defined once and supplied to both modes.

This short sample scopes work to a ViewModel. A configuration change retains it. Closing the activity for good cancels the scope. The [Demo](../../demo) shows application lifetime, foreground notification handling, targeted follow-ups, model routing, scheduled triggers and recovery. See the [guide](../../docs/guides/personal-agent.md) for which operations are safe to resume.

To validate the same source from the outside, set your Android SDK location and run `tools/check-published-consumer.sh 0.5.0-local-check`. It builds a local file repository and compiles this sample against the BOM and public AARs.
