# Customizing

Elements are protocol-independent: they render the chat model (`ToolPart.kind` / `source`, data
parts, messages), whichever backend produced it. Customize how things render app-wide, without
forking `Conversation`.

## Single text approvals

In the development build, provide `dev.ai.elements.ui.chat.LocalApprovalTextArgument` around your chat to select a single text field by key. Only opt in trusted local edits whose title names the action and destination. The card quotes the exact string including whitespace. The original arguments and approval callbacks stay intact. Remote tools, extra fields, duplicate keys and noncanonical input keep the standard presentation.

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:approval-text"
```

## Locate a report

The development build of `ai-elements-ui` lets a host locate an existing `ConversationReport` by ID. Remember one `ConversationReportNavigator` per conversation. Supply it through `LocalConversationReportNavigator` around `Chat`, `PersonalAgentChat` or `Conversation`. Call `reveal` on the UI dispatcher after a user action. It leaves a fully visible row alone and returns false for a missing ID, a detached list or a navigator attached to multiple lists. A later report update never replays a previous jump. This grants no right to read or answer a task.

The example assumes the host supplied a report with ID `review`.

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:report-navigation"
```

## Short conversations

The development build of `ai-elements-ui` adds `dev.ai.elements.ui.chat.LocalConversationAlignment`. The default is `Alignment.Bottom` for compatibility. Use `Alignment.Top` like the Demo or `Alignment.CenterVertically` for a centered thread. Supply the value around `Chat`, `PersonalAgentChat` or `Conversation`. This moves messages and reports together within the available space. Long conversations still open at the latest message. Scrolling up pauses stream following. The composer stays in place.

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:chat-alignment"
```

## Renderers

`LocalAiElementsRenderers` replaces how parts render:

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:renderers"
```

| Key | Replaces |
|---|---|
| `tools` | a tool call, by tool name |
| `tool` | any tool call you choose (return `null` to keep the built-in rendering) |
| `data` | a data part, by name (`data-chart` → `"chart"`), including keys of the agent's shared state |
| `codeBlocks` | a fenced code block, by language |

Tool renderers receive the full `ToolDecision` callback, including reason, edited arguments and
remember choice. A null callback means read-only rendering. Use `ToolCall` inside a renderer to
keep the standard approval controls; do not call `ToolPartView` there, which would select the same
renderer recursively.

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:custom-tool-decisions"
```

`LocalFileLoader` loads attachment previews with your HTTP stack, cache or authentication.

## Theme

See [Element styles](element-styles.md) to switch looks without recreating the controller or to change a single card.

```kotlin
AiElementsTheme(colorScheme = brandColors, typography = brandType, shapes = brandShapes) {
    Chat(controller)
}
```

Inline questions, input requests and approvals use the theme’s `medium` shape. In `Conversation`, agent input forms center within a 600 dp maximum, constrained by `maxContentWidth`. For standalone cards, use `Modifier.widthIn` to set the width for your layout.

## Links

Web links in content (citations, sources, Markdown links, A2UI and MCP Apps links) open in a
[Custom Tab](https://developer.chrome.com/docs/android/custom-tabs): the user's browser inside the
app, with the theme's colours and a way back to the chat. `mailto:`, `tel:` and other schemes go to
the app that handles them. Every element opens links through Compose's `LocalUriHandler`, which
`AiElementsTheme` sets to a `CustomTabsUriHandler`:

- `AiElementsTheme(openLinksInCustomTabs = false)` keeps the platform handler (the default browser);
- `CustomTabsUriHandler(context, preferNativeApp = true)` opens a link in an installed app that
  handles it (a video in its app, for example) before the Custom Tab;
- provide your own `LocalUriHandler` inside the theme to route links in the app.

## Tools say what they are

A tool's meaning is a model field, never guessed from its name: `ToolKind.Function`,
`ToolKind.Delegation` (renders as a `Subagent`) or `ToolKind.Skill` (a skill badge), and `source`
(for example an MCP server's name, shown as a chip). On-device tools declare them with
`AgentTool.kindFor` and `AgentTool.source`, so custom tools render like built-in ones. Protocol
mappings in `ai-elements-core` set them for server tools.

If an element needs more information, extend the model rather than matching a tool name in the UI.


## Native Mermaid

The default Mermaid renderer is bundled and offline. To select the optional native renderer,
add `ai-elements-mermaid-native` and provide `NativeMermaidRenderer` through
`LocalMermaidRenderer`. Annotate the composable that references it with
`@OptIn(dev.ai.elements.mermaid.ExperimentalNativeMermaidApi::class)`.
This opt-in is required because native layout and its interface remain experimental;
the stable default renderer needs no such opt-in.

In the demo chat, the model menu shows reasoning effort for the OpenAI Responses GPT-5.2
model and its documented 2025-12-11 snapshot. The supported levels come from the
[provider's model card](https://developers.openai.com/api/docs/models/gpt-5.2).
Tap the selected level again to return to the provider default. Changing the model or provider
in the chat clears the choice. Compatible proxies can advertise different capabilities.
