# Generative UI

Agents can answer with interface, not only text. AI Elements supports two open formats:

- **[A2UI](https://a2ui.org) v1.0** surfaces, rendered natively with Compose (`ai-elements-genui`);
- **[MCP Apps](../protocols/mcp-apps.md)** views of MCP tools, rendered in a sandboxed WebView
  (`ai-elements-mcp-apps`).

## A2UI

A2UI surfaces arrive as `DataPart.A2UI` whichever protocol carried them: AG-UI `a2ui-surface`
activities, A2A `application/a2ui+json` parts, or AI SDK `data-a2ui` parts. User actions go back on
the same binding (`forwardedProps.a2uiAction`, an A2UI A2A part, a `data-a2ui` part).

Register the renderer:

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:genui"
```

`controller.send(action)` is an extension in `dev.ai.elements.genui.a2ui`: it sends the action's
user message together with its data parts.

- **Catalogs.** The Basic Catalog is built in. Add your design system with
  `A2uiCatalog.Basic.extend(id = "https://example.com/catalog", components = …)`.
- **State.** A form keeps what the user typed while more messages stream in and while it scrolls out
  of sight: sessions live in the renderer, not in the lazy list.
- **Outside the chat.** `A2uiSurfaceView` and `A2uiState` render a surface anywhere.
- **Lifecycle.** A part holding `{"status": "building" | "retrying" | "failed"}` (the AG-UI
  middleware's pre-paint lifecycle) shows as a placeholder.

The [reference server](../develop/reference-server.md)'s hotel concierge (`hotel`) answers with an
A2UI booking form on AG-UI, AI SDK and A2A.

## JSX

`JsxPreview` renders JSX (the AI Elements `JSXPreview`) natively: the JSX compiles onto A2UI
components and renders with the same catalog as A2UI surfaces, so it looks like the rest of the app.
It evaluates data only, never code, and renders while the JSX streams in.

```kotlin
JsxPreview(
    jsx = source,                                            // what the model wrote
    bindings = buildJsonObject { put("email", "") },         // the data model {name} reads
    onAction = { action -> controller.send(action) },        // onClick={subscribe} → "subscribe"
)
```

In a chat, `jsxCodeBlocks` renders ```` ```jsx ```` (and ```` ```tsx ````) fences in answers as live
previews, with a toggle to show the source. Register it with
`AiElementsRenderers(codeBlocks = mapOf("jsx" to jsxCodeBlocks(), "tsx" to jsxCodeBlocks()))`.

### What it understands

| JSX | Renders as |
|---|---|
| `h1`–`h6`, `p`, `span`, `b` / `strong`, `i` / `em`, `code`, `small` | Text (headings and inline styles as Markdown) |
| `div`, `section`, `main`, … (`className="flex …"` or `flex-row` makes a Row) | Column / Row |
| `ul` / `ol` with `li` | a bulleted or numbered Column |
| `hr` | Divider |
| `img src alt` | Image |
| `a href` | a link button (opens the URL) |
| `button` / `<Button variant>` | Button, with `onClick` as its action |
| `input` (`type` text, `email`, `password`, `number`), `textarea` | TextField; `name="x"` binds it to `/x` |
| `input type="checkbox" checked={x}` | CheckBox |
| `select name` with `option value` | ChoicePicker (`multiple` for several) |
| `<Tabs>` with `<Tab title>` | Tabs |
| Any Basic Catalog component by name: `Card`, `Row`, `Column`, `List`, `Text`, `Image`, `Icon`, `Video`, `AudioPlayer`, `Slider`, `CheckBox`, `ChoicePicker`, `DateTimeInput`, `TextField`, `Modal`, … | that component, with its properties |
| Unknown tags (`<Fragment>`, `<section>`, …) | their children |

### Values

- **Bindings.** `{name}` or `{a.b}` read the data model (`bindings`). Inputs bound to a path write
  back into it, locally, and an action carries the current data model.
- **Literals.** Strings, numbers, `true` / `false`, and JSON arrays and objects (`options={[{"label": "S", "value": "s"}]}`).
- **Nothing else runs.** `{alert(1)}`, arrow functions and other code are dropped, never evaluated:
  model output cannot execute in the app.
- **Actions.** `onClick={save}` or `onClick="save"` sends the action `save` to `onAction`.

### While it streams

Half-written tags wait until they close, and unclosed tags close at the end. The preview keeps one
surface for the whole stream, so what the user typed stays while more JSX arrives.

See every JSX sample, with its source, under [Generative UI](../components/generative-ui.md) in the
component catalog. In the demo app, tap **Generative UI (JSX form)**: the offline agent answers
with a JSX booking form.

## From model output to an interactive card

Keep ordinary model text in Markdown. For interactive UI, give the model a typed tool such as
`show_booking_form(city)`. Implement the tool on the agent side as an adapter from business
arguments to A2UI v1.0 messages. Send the messages through the existing AG-UI, AI SDK or A2A
binding. The client renders the card and returns a standard A2UI action with the current field values.
The demo's `confirm_booking` reads only that structured submission and validates it before returning
a simulated confirmation. Telling the assistant to book a room in plain text cannot submit the form.

In production, look up the issued surface in trusted session state, authorize the operation for the
current user, validate all values server-side and deduplicate submissions before any external write.
A surface ID and component ID supplied by the client are routing hints, not proof of authorization.

With the reference server running in demo mode, send `股票卡片`, `理财卡片` or `银行存单卡` in separate turns. Tap **查看详情** to request a second A2UI card with the fictional quote range, holding value or maturity amount. These examples use fixed data and perform no financial transactions.

## Choosing a renderer

Use the existing genui renderer for v1.0 messages. The optional source module
`ai-elements-genui-google` hosts the AndroidX alpha03 Material catalog for a conversation
negotiated as v0.9 or v0.9.1. Create one `GoogleCardSession(catalog)` in the conversation
owner, collect its messages and outbound actions in that owner's coroutine scope, pass
incoming envelopes to `receive`, and display `GoogleCardSurfaces(session)`. Route client
events back through the negotiated transport. Media loading and URL opening are host policies.

For AI SDK v7 WebSocket servers pass their ws/wss endpoint to `UiMessageStreamBackend`.
Each tool round opens a connection. Cancellation sends an abort frame. A dropped connection
fails the turn. To replay a retained response, collect `resume(chatId)` into a fresh message.

The Demo’s **Components → Finance demo** includes a local A2UI v1.0 example catalog. It extends Basic with a trend line and a holding with a detail action, and uses the shared presentation table for comparison. The preview switches between 7- and 30-day sample trends, shows grouped asset subtotals, and validates a deposit maturity choice before the review and confirmation steps. The simulated actions update the existing surface with `updateDataModel` and `updateComponents`. The reference server still serves the Basic Catalog for broad client compatibility.

To try a server round trip, connect the Demo to the reference Agent via AG-UI or AI SDK and send `银行存单卡`. Open the deposit details, choose a maturity option, review it, and confirm on the review card. The Agent returns a receipt as a new chat card. The reference Agent's scripted mode uses fictional data and simulates the transaction.

### Appointment workflow

Open **Components → Booking** for an example of searching, filtering and paging through results, comparing location and availability, selecting a time, reviewing it, and confirming. Paging keeps the selected time. If a changed search excludes that appointment, the selection clears. The demo assembles cards with Basic Catalog components and adds a `ListDetail` layout extension using `A2uiCatalog.Basic.extend`. At 640 dp of available content width, the results and details sit side by side. On smaller panes, they stack. The simulated flow handles actions locally and updates the same A2UI surface.

### Carousel catalog

Register `A2uiPresentationCatalog` alongside Basic by passing `catalogs = listOf(A2uiPresentationCatalog)` to `A2uiState` and `A2uiSurfaceView`, or to `a2uiRenderer` in chat. On a Basic surface, set the Carousel component's `@catalogId` to the presentation catalog ID. Its `children` accepts an array of component IDs or a data-bound child template. Users can swipe or use Previous and Next. A single page renders without pagination controls. The booking demo uses it to preview candidates. [Presentation Catalog JSON](../catalogs/presentation/v1/catalog.json) · [A2UI catalog guide](https://a2ui.org/guides/defining-a-catalog/)

The same optional catalog includes `Table` for short comparisons. Supply ordered string labels in `columns` and matching cell arrays in `rows`, either inline or through A2UI `@path` bindings. Use `title` and `emptyText` to label the data and explain an empty result. The renderer aligns columns when space allows and repeats the labels beside their records as the pane narrows or the font grows. The finance demo uses this component for deposit comparisons.

Use `TrendChart` for an ordered series of observations. Provide numbers or `null` gaps in `values`, with optional labels in the same order and a display unit. The series can use `@path` so an agent can replace it with `updateDataModel`. The chart exposes the latest, lowest and highest observations to screen readers, and **Show values** reveals the individual readings. The finance demo uses this chart for its 7- and 30-day examples.

The v1.0 renderer accepts the standard `@path`, `@call`, `@checks`, `@catalogId`, and `@accessibility` properties. Earlier spellings remain supported for existing messages.

### Preview messages on Android

Open **Components → A2UI** in the Demo. Paste messages or import a local JSON or JSONL file. **Next message** applies one message at a time, and **Preview** replays the stream from the beginning. The preview reports malformed input, unavailable catalogs, unsupported components, and errors returned by the renderer. Tap a card action to inspect the A2UI event produced by the renderer. The Playground displays these events locally.

Use `TaskProgress` with `TaskStep` children to show a task's completed steps and outstanding work. Each step takes a bindable `status` of `pending`, `running`, `waiting`, `failed`, or `complete`. Attach a standard A2UI `action` to a waiting or failed step and include that step's ID in the event context. The host handles the action, retries only that step, and updates its status when the result arrives.

For a live reference example, connect the Demo via AG-UI or AI SDK and send `Report task demo`. Choose **Retry step** on the failed export, then **Continue** on the review step. The reference Agent regenerates the two-record sample export in memory and returns a new task card for each stage. It checks the originating conversation, surface, and expected step before advancing. A card from an earlier stage cannot run the export again.

To exercise appointment confirmation over a live connection, send `Appointment demo` to the reference Agent over AG-UI or AI SDK. Choose a time, review it, and either edit the selection or confirm to get a receipt. The server uses the reviewed selection and refuses stale, expired or duplicate actions. The example uses fictional availability and does not create a real booking.

Use `SourceList` for HTTPS citations. Each entry has a URL and an optional title. Use `AttachmentPreview` for a remote PDF or supported image. It asks the host's `LocalFileLoader` for bytes only after the user selects **Preview file**, and displays a retry control if loading fails or the host returns no file. Use a standard `Button` action to ask the host to open its attachment picker.

To try a card that requests a file, send `Supporting PDF demo` over AG-UI or AI SDK to the reference Agent. The **Choose and send PDF** button opens Android's document picker. Cancel to stay on the current card, or choose a synthetic PDF up to 4 MB to receive a confirmation. The file travels as a standard attachment on the turn containing the A2UI action. The reference server validates the submitted PDF header and size and does not store the file.
