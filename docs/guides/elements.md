# Elements

The elements are Compose counterparts of [Vercel AI Elements](https://elements.ai-sdk.dev): every one
of its 49 components has one. The [component catalog](../components/index.md) shows each with a
picture, what it is for and its main API. The demo app's **Components** screen shows them live,
grouped the same way, with a filter per group.

Where the names differ:

| AI Elements | Here |
|---|---|
| `Canvas`, `Node`, `Edge`, `Connection`, `Controls`, `Panel`, `Toolbar` | `WorkflowCanvas` (custom nodes, toolbar and panel slots) |
| `Image` | `FileImage` (and `FileAttachment` in messages) |
| `Attachments` | `FileAttachment`, `AttachmentStrip` |
| `Context` | `ContextUsage` |
| `Suggestion` | `Suggestions` |
| `Shimmer` | `ShimmerText` |
| `JSXPreview` | `JsxPreview` in `ai-elements-genui` |
| `Question` | `Question`, and the choice lists of `InputRequestCard` when an agent asks |

| Group (package) | Elements |
|---|---|
| Chat (`ui.chat`) | `Chat` · `Conversation` · `AgentComputerPanel` · `MessageItem` · `PromptInput` · `Suggestions` · `Reasoning` · `ToolCall` + `Confirmation` · `InputRequestCard` · `Subagent` · `Sources` · `InlineCitation` · `ContextUsage` · `BranchSelector` · `Checkpoint` · `Queue` · `OpenInChat` · `ModelSelector` · `Question` · `Agent` |
| Agent structure (`ui.chat`) | `ChainOfThought` · `Plan` · `Task` · `DataPartView` |
| Workflow (`ui.workflow`) | `WorkflowCanvas` · `agentRunGraph` |
| Content (`ui.markdown`) | `MarkdownContent` · `CodeBlock` · `MermaidDiagram` · `MathBlock` · attachments |
| Voice (`ui.voice`) | `VoiceMode` · `Persona` · `SpeechInput` · read aloud (`SpeechOutputState`) · `AudioPlayer` · `Transcription` · `MicSelector` · `VoiceSelector` |
| Vibe coding (`ui.code`) | `Artifact` · `WebPreview` · `Terminal` · `StackTrace` · `TestResults` · `FileTree` · `Commit` · `SchemaDisplay` · `PackageInfo` · `EnvironmentVariables` · `Sandbox` · `Snippet` |

## Conversation

`Chat` is the whole screen: `Conversation` (the message list) and `PromptInput`, wired to a
`ChatController`. Use the parts directly when you need your own layout; see
[Quick start: pure client](../getting-started/pure-client.md#in-a-viewmodel).

`Conversation` renders each message part with the matching element:

| Part | Element |
|---|---|
| `TextPart` | `MarkdownContent`: GitHub-flavoured Markdown, code with highlighting, Mermaid, KaTeX |
| `ReasoningPart` | `Reasoning`: one quiet line ("Thought for 2s") that expands |
| `ToolPart` | `ToolCall`, `Subagent` for delegations, a skill badge for skill loads, `Confirmation` while it waits for approval; its screenshots as a strip; replies that browse, run commands or edit files get the agent's computer: a live `AgentComputerCard` and an `AgentComputerPanel` beside the chat or in a bottom sheet ([Steps and replay](steps-and-replay.md)) |
| `SourcePart` | `Sources`, and `InlineCitation` for `[n]` markers |
| `FilePart` | images (upright by EXIF; tap for `ImageViewer`: zoom, pan, rotate), videos (`VideoAttachment`: first frame, duration, full-screen player), audio (`AudioPlayer`) and documents (`DocumentAttachment`: PDF preview and viewer; other formats open in an app) |
| `DataPart` | `Plan`, `Task`, A2UI surfaces, MCP Apps views, or your own renderer |

Long conversations stay at the bottom while they stream, unless the user scrolls up.

## Prompt references { #prompt-references }

In a development build, choose a direct in-app model without fallback. Tap the link icon in the composer to select from this conversation’s recent messages, completed tool results, delivered tasks or file versions. Open a reference to review the excerpt and remove it with the close button. A selected file is identified by its original run and checksum. The source excludes bundled viewer dependencies.

The Demo lists up to 80 recent chat messages and 40 delivered runs. Select up to four excerpts of at most 16,384 UTF-16 units each. The draft selection stays in memory. Sending saves the selected excerpts with that turn. Subsequent turns omit the extra context, but earlier answers may themselves mention it. Switching conversations or providers clears the selection. Automatic routing uses the foreground path for references. Explicit background delivery requires the local assistant. Voice input does not inherit selected context.

- `PromptReference` and `PromptReferences` render host-owned labels and preview/remove actions. They never read files or invoke a model.
- `LocalToolSummary` and `ToolSummary` give built-in cards short labels and details. Approvals keep the original evidence. The Demo groups completed multi-tool replies into a single timeline while retaining their original messages for inspection.
- `TaskRuntime.submitWithContext` admits a goal with non-empty, uniquely identified `DataPart.MODEL_CONTEXT` parts in one store operation. The host verifies permissions and selects a compatible backend. See the [independent runtime test](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/samples/published-consumer/personal-agent/src/test/kotlin/RunProgressConsumerTest.kt).

## Agent timeline { #agent-timeline }

Development build. A UI-only host needs `ai-elements-ui` and its own source of run snapshots. See the [compiled Maven example](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/samples/published-consumer/ui-only/src/main/kotlin/MainActivity.kt).

- Supply `AgentTimeline` with one stable run ID, a status, a localized headline and ordered `AgentTimelineStep` values. Derive labels from a trusted display catalog. Keep arguments, output, credentials and approval handles out of these values. The compact expansion shows the most recent six steps. `onOpen` leads to all steps.
- Resolve `onInspect` against that same conversation, task and run. Render `AgentToolInspection` with a **redacted**, single-reply `AgentTaskView`. An ambiguous ID has no selected tool. Neither navigation callback authorizes a tool. Put a separate response affordance in `action` and resolve fresh decisions through the host.
- Use `LocalToolResultActions` to add controls by tool name to expanded, successful built-in calls. The callback receives a tool to render. Check its provenance before using it, and make changes only after a user gesture. Preliminary, denied and failed calls do not mount the extension. Read-only records and custom `ToolRenderer` layouts stay independent.
- The Demo uses this slot to insert a finite calculation result into the current draft. It does not send the draft. An inline response gets a timeline when it contains multiple tools. Background runs retain their own timeline and delivery receipts. Neither UI path sends timeline content as a user message.

## Voice

- **Read aloud.** Every reply has a read-aloud action (platform text-to-speech; code, diagrams and
  math are skipped). `Conversation` creates the engine; provide `LocalSpeechOutput` to share one.
- **Dictation.** `SpeechInput` in the composer; with `onCancel` it shows the input level with
  cancel and done while listening.
- **Voice mode.** With nothing typed, the send button of `Chat` (or `PromptInput(onVoiceMode = …)`)
  opens `VoiceMode`: a hands-free conversation over the same `ChatController`. It listens, sends what
  the user said, reads the reply sentence by sentence while it streams, and listens again. Tap the
  persona to interrupt; mute or end at any time. When the agent asks for approval or an answer it
  pauses and offers to go back to the chat.

The engines are the device's: `LocalSpeechSettings` picks the recognition service (or on-device
recognition), the text-to-speech engine, voice and rate; `recognitionServices()` and
`SpeechOutputState.engines` / `voices` list the choices for a settings screen.

Voice uses the platform speech engines (`SpeechRecognizer`, `TextToSpeech`) and works with every
backend; no protocol is involved. `ai-elements-ui` declares the package-visibility `<queries>` for
both services; the app declares `RECORD_AUDIO`. Voice features hide themselves on devices without a
speech recognizer.

## Terminal output

`Terminal`, and tool outputs that contain terminal control codes, render what a program writes for a
terminal. `TerminalText` in `ai-elements-chat` interprets the ECMA-48 / xterm subset that programs
use for output:

- SGR colours: 16, 256 and 24-bit, foreground and background;
- bold, dim, italic, underline, inverse, strikethrough;
- `\r` and `\b` redraws, so progress bars end in their final state;
- cursor moves and erases in the line and the display;
- OSC 8 hyperlinks.

The 16 theme colours follow VS Code's terminal in dark and light. The scrollback is 1 000 lines.

On the device, `Shell` gives the model the same text as plain text, as the terminal would show it,
so escape codes and redrawn progress bars cost no tokens. The sandbox sets `TERM=dumb`, as agent
shells do, so most programs print plain text anyway. Interactive full-screen programs (`vim`, `top`)
need a pseudo-terminal and a terminal emulator, and are out of scope for command output.

## Documents

Mobile best practice for artifacts such as reports and slides:

- **PDF** renders in the app with the platform `PdfRenderer`: the first page and page count in the
  message, every page in `PdfViewerDialog`. The viewer labels rendered pages for accessibility and offers **Retry** if the file or a page fails to load. For text selection and search, Jetpack's `androidx.pdf`
  viewer (Android 9+) is the upgrade path.
- **Word, Excel, PowerPoint** have no platform renderer. They open in an app the user has (WPS,
  Microsoft Office, Google Docs, …) through `openExternally`, which shares the file with a
  `content:` URI from the library's own `FileProvider`. When the agent can produce a PDF rendition,
  send it too: it previews inline.
- Embedding an online viewer (for example Google's document viewer in a WebView) is not used: it
  sends the file's URL to a third party, needs a public URL and is unavailable in some regions.

## Layout

Elements adapt to the window: phones get a compact single column; tablets and foldables show the
conversation history as a list–detail pane in the demo.

![The conversation on a tablet, with the history pane](../assets/screenshots/tablet-light-en.webp){ loading=lazy }

## Theme

`AiElementsTheme` applies Material 3 Expressive with dynamic color by default. Pass your own
`colorScheme`, `typography` and `shapes` to use your brand; `AiSpacing` and `AiType` are the
elements' spacing and chat type scale. Icons are Material Symbols Rounded, generated as
`ImageVector`s (`AiIcons`), so the libraries add no icon dependency.

## Languages and accessibility

Strings ship in English, 简体中文, 繁體中文 and 日本語. Elements have content descriptions,
48 dp touch targets and TalkBack semantics.

<div class="grid" markdown>

![简体中文](../assets/screenshots/phone-light-zh-CN.webp){ loading=lazy width="240" }
![日本語](../assets/screenshots/phone-light-ja.webp){ loading=lazy width="240" }

</div>
