# Demo app

Use the Demo to try a complete Android assistant with real Compose controls, local tools and a scripted offline model. From the repository root, connect one device or emulator and install the app.

```bash
./gradlew :demo:installDebug
```

## First chat { #first-chat }

The development Demo starts with scripted examples. Choose **Connect a model** for your own requests. Stock cloud endpoints with no key open the connection editor. Closing the editor keeps the old connection and your draft. Changing the address or credential clears the previous test result. A model list alone does not verify chat or tool support.

For a self-hosted model, check its address and model ID. Custom keyless endpoints are supported. Presets marked **Emulator** point to the emulator host alias. Check the actual destination before sending a prompt. This local Demo allows HTTP and uses a debug signing key even for release builds. Use trusted test endpoints and synthetic data.

## Try background work

1. Open **Settings → Background checks**. Start the 30-second test and return Home. Reopen this screen to see the actual delay and whether the app process restarted. The probe needs no model, and works without notification access.
2. For an agent task, enable **Settings → In-app agent → Scheduled tasks**. Select a tool-capable model and ask it to remind you to check the report in ten minutes. Inspect the prompt and time before approving. Return to **Scheduled tasks** to inspect or cancel the job.
3. Repeating work has a minimum interval of 15 minutes. Android may defer it. If work is delayed, check the app battery and startup guidance. If a job ran but no alert appeared, check notifications and quiet hours.

[Choose scheduling modules](../getting-started/installation.md#background-work)

## Switch element styles

Open **Settings → Appearance → Element style** to choose Plain, Bloom, Ink or Mist. To compare one element, go to **Components**, filter the catalog and use the palette at the end of the filter row. The current example stays in view. Dark mode, dynamic color, contrast and fonts remain independent.

[Compare the same conversation](../guides/element-styles.md) · [Task queue and trace](../components/agent-structure.md#agent-work-queue) · [Code review with line numbers](../components/content.md#code-review)

## Try a task while chatting

1. Keep the offline provider selected. Open **Chat mode and tasks** in the top bar. Choose **Personal assistant** and **Send in chat**.
2. Enter `Copy to clipboard` and tap **Run as task**. The clipboard tool waits for approval. Keep that request open.
3. Use ordinary Send for `What is 12 * 8?`. The calculation returns **96** while the other task waits.
4. Open **Task center**, select the clipboard task, check its arguments and deny the write. Reopen the task to inspect **Run history**.

For automatic delegation, select **Let the agent choose**. With the offline provider, send `wait: long report` and tap **Continue in background** or send another question. See [mode settings](../guides/harness.md#try-the-task-controls-in-the-demo) and [task commands](../guides/personal-agent.md#control-a-task-from-the-demo).

## What else to try

- **Proactive assistant** in **Task center** lets you choose delivery channels, set quiet hours and add a power condition. A matching condition can run immediately when you save it. See [event triggers](../guides/harness.md#react-to-a-change).
- **Execution device** in **Chat mode and tasks** opens **Task destination**. Configure an A2A endpoint first. Select a matching agent or choose **Open existing task** with the original task and context IDs. See [A2A handoff](../protocols/a2a.md).
- **Connections** connects to the [reference server](reference-server.md) over AI SDK, AG-UI, A2A or ACP. You can also configure model APIs such as OpenAI, Anthropic, Gemini, OpenRouter and Ollama. The agent runs in the app when you select a model API.
- **Settings** controls MCP servers and apps, skills, sub-agents, files, shell, memory, planning, browser, speech and device tools. Some tools require permission or an initial download. The shell uses the optional Alpine sandbox.
- **Conversations** includes search, branches, checkpoints, queued messages, attachments and voice input. **Components** offers a filterable [catalog](../components/index.md) of standalone examples.

## Where things live

The following paths are relative to [the Demo Kotlin package](https://github.com/JuneLeGency/ai-elements-kotlin/tree/main/demo/src/main/kotlin/dev/ai/elements/demo).

| File | Responsibility |
| --- | --- |
| `DemoApplication.kt` | Own the application scope, task store, recovery and schedule binding. |
| `AgentRuntime.kt` / `TaskToolProfile.kt` | Resolve provider and worker identities, choose capabilities and enforce resource budgets. |
| `ChatViewModel.kt` / `TaskCommands.kt` | Drive the active chat, resolve user commands and recheck the selected run. |
| `ui/ChatScreen.kt` / `ui/PersonalTasks.kt` | Connect the composer, mode controls, task center, approvals and follow-ups. |
| `PersonalAutomation.kt` / `PersonalTaskService.kt` | Observe power changes, schedule checks and reconcile background delivery. |
| `ui/TaskHistory.kt` | Show earlier attempts and reports in the originating chat. |
| `ui/SettingsScreen.kt` / `ui/GalleryCatalog.kt` | Configure the app and explore components by category. |
| `samples/DocsSamples.kt` | Compile the code examples embedded in this guide. |

For a smaller starting point, choose one of the [three single-file apps](https://github.com/JuneLeGency/ai-elements-kotlin/tree/main/samples). `pure-client` uses an AG-UI server, `in-app-agent` connects to a model API and `personal-agent` runs offline with a note tool and an inbox.
