# Choose your setup

Start with who should execute the work. [Installation](installation.md) lists the Maven coordinates, Android requirements and source build options.

| What your app needs | Smallest setup | First check |
|---|---|---|
| Compose elements or a client for an existing agent | `ai-elements-ui`, plus the adapter for your protocol | Send `plan` to the reference server in [the pure client](pure-client.md) and see a plan card. |
| A model and tools running through the app's agent loop | `ai-elements-ui` + `harness-core`, plus selected capabilities | Ask the [in-app agent](in-app-agent.md) to make a plan or read a workspace file. |
| Independent tasks while the chat stays responsive | `ai-elements-ui` + `harness-runtime` | Start a note in the [offline personal agent](../guides/personal-agent.md), then keep chatting while it waits for approval. |
| One conversation switching between classic in-app and personal agent | `ai-elements-ui` + `harness-runtime` | Toggle **Inline**, **Background**, and **Auto** in [`samples/personal-agent`](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/samples/personal-agent) via `TaskRouter.conversationBackend`. |

If you already have a task engine, map its state to `AgentTaskView` and use `ai-elements-ui` for the task list and inbox. Your app keeps its model, tools, storage and execution policies. To switch a single conversation live between classic inline `AgentHarness`, immediate task dispatch, and auto-routing without recreating `ChatController`, see [coexistence switching](../guides/personal-agent.md#coexistence-switching).

## 1. How do you connect to the agent?

| Your situation | Add | Entry point | Guide |
|---|---|---|---|
| Your app already supplies messages or tool state | `ai-elements-ui` | Individual components or your own `ChatBackend` | [Custom backend](../guides/custom-backend.md) |
| Vercel AI SDK or Pydantic AI's `VercelAIAdapter` | `ai-elements-ui`, `ai-elements-core` | `UiMessageStreamBackend` | [AI SDK](../protocols/ai-sdk.md) |
| AG-UI server | `ai-elements-ui`, `ai-elements-core` | `AgUiBackend` | [AG-UI](../protocols/ag-ui.md) |
| Coding agent over ACP | `ai-elements-ui`, `ai-elements-acp` | `AcpBackend` | [ACP](../protocols/acp.md) |
| Remote agent with an Agent Card | `ai-elements-ui`, `ai-elements-a2a` | `A2aBackend`, also `A2aTaskBackend` | [A2A](../protocols/a2a.md) |

For [MCP](../protocols/mcp.md) tools on the device, use `ai-elements-core`. The in-app harness brings it in transitively. A server agent can also connect to MCP itself.

## 2. How much UI do you want?

| Level | Use | You keep control of |
|---|---|---|
| Everything | `Chat(controller)` | the theme |
| Personal assistant | `PersonalAgentChat` | Task ownership, handoff, navigation and read receipts |
| Your own screen | `Conversation` + `PromptInput` (+ `AgentComputerScaffold` for the agent's computer) | layout, app bars, input, where state lives |
| Your own rendering of some parts | `LocalAiElementsRenderers` (tools by name, data parts by name) | how one tool or data part looks |
| Single elements | `ToolCall`, `Terminal`, `CodeBlock`, `Plan`, `AgentComputerPanel`, … | everything else |

See [Quick start: pure client](pure-client.md#in-a-viewmodel) and [Customizing](../guides/customizing.md).

## 3. Agents that work on a computer (Manus-style)

Replies that browse, run commands or edit files get a live preview card and the agent's computer
panel ([Steps and replay](../guides/steps-and-replay.md)). What each setup gives it:

| Setup | Step categories (terminal, diff, browser…) | Screenshots | Replay a run |
|---|---|---|---|
| AI SDK | Harness file and shell tools by name; others as plain steps | `file` parts after a tool output | from stored messages |
| AG-UI | Harness file and shell tools by name | media parts in tool results | **event by event** from the AG-UI event log (`AgUiBackend(eventLog = …)`) |
| ACP | the agent's `kind` and `locations` | image content | **the agent's own record**, through `session/load` (`AcpBackend.replayOf`) |
| A2A | — | image parts | from stored messages |
| In-app agent | declared by each tool (`categoryFor`) | `ToolCallContext.file` (the browser attaches one per page change) | from stored messages |

Terminal output keeps its colours, progress bars and links. The terminal renders what programs write
for a terminal: ECMA-48 / xterm escape codes, `\r` redraws and OSC 8 links.

### Phones, tablets and foldables

- **The computer panel fits the space the chat has.** It is a side pane when the chat is at least
  720 dp wide (tablets, unfolded foldables, phones in landscape) and a bottom sheet below that
  width. It measures its own container, so it also works inside a list–detail layout. With Material
  3's `ListDetailPaneScaffold`, host it in the extra pane instead: on tablets it then opens on the
  right, beside the chat, in place of the history list
  ([details](../guides/steps-and-replay.md#the-agents-computer)).
- **Long content stays fast.**
  - A step view shows at most 100 000 characters.
  - Terminal output keeps a scrollback of 1 000 lines and says how many earlier lines it left out.
  - Long lines scroll horizontally, and titles and paths are shortened with an ellipsis.
- **Long runs stay navigable.** Steps are a lazy list. The timeline marks each step with a tick up
  to 20 steps and scrubs continuously beyond that. Screenshots are a lazy row.

### Notifications

Apps can add `ai-elements-notifications` to show progress outside the chat. The host starts the service, requests permission and chooses when to notify. See [Run notifications](../guides/notifications.md).

## 4. Storing, compacting, replaying and reconnecting

The library provides the mechanisms for these standards; your app decides the policy (where to
store, when to compact, what to keep). The demo app shows one policy.

| Concern | Standard | In the library | Your app decides |
|---|---|---|---|
| Keep conversations | AI SDK `UIMessage[]`; AG-UI messages | `Message` is serializable; a store is up to you | where to save and for how long (the demo uses files) |
| Keep AG-UI runs | AG-UI serialization (append-only event log) | `AgUiEventLog` (`Files`, `InMemory`, or your own); `AgUiBackend(eventLog = …)`; `delete` | where logs live and for how long (the demo deletes a conversation's logs with it) |
| Compact logs | AG-UI `compactEvents` | `AgUiEventLog.compact` (ported from the reference implementation) | when to compact, e.g. when archiving a thread. Compaction reorders a run's state to its end, so keep logs uncompacted while you still want event-level replay. |
| Replay a run | AG-UI event log; ACP `session/load` | `AgUiEventLog.replayOf`, `AcpBackend.replayOf`; `Chat(replay = …)` | which replies offer it |
| Replay a retained response | AI SDK 7 WebSocket | `UiMessageStreamBackend.resume(chatId)` | The server must retain the response. Replay into a fresh assistant message. Retry after an HTTP interruption sends another request. |
| Reattach to an independent task | A2A | `A2aTaskBackend`, `TaskRuntime.reconnect` | Keep the endpoint, task and context IDs. Verify the remote receipt before attaching. |

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:replay"
```
