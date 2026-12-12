# Quick start: pure client

If your app already has messages or tool state, [install](installation.md) `ai-elements-ui` and pick an [individual element](../guides/elements.md). This example connects to an agent on a server and answers approvals over AG-UI. Add `implementation("io.github.junelegency:ai-elements-core")` in the same `dependencies` block.

For a first run, use the [pure-client sample](https://github.com/JuneLeGency/ai-elements-kotlin/tree/main/samples/pure-client). Start the [reference server](#try-it-against-the-reference-server), then run `./gradlew :samples:pure-client:installDebug` from the repository root in another terminal. Open the app and send `plan` to see a plan or `note` to review a tool request.

## App setup

Declare network access in `src/main/AndroidManifest.xml`:

```xml
<uses-permission android:name="android.permission.INTERNET" />
```

For the local reference server only, allow HTTP in the **debug** manifest
(`src/debug/AndroidManifest.xml`):

```xml
<manifest xmlns:android="http://schemas.android.com/apk/res/android">
    <application android:usesCleartextTraffic="true" />
</manifest>
```

Use HTTPS for a production endpoint. An Android emulator reaches your computer as `10.0.2.2`;
`localhost` on the emulator refers to the emulator itself. If connecting fails, check the server's
`/health`, bind address and firewall before changing your backend.

## One composable

Place these imports at the top of the Kotlin file.

```kotlin
import dev.ai.elements.ui.theme.AiElementsTheme
import dev.ai.elements.ui.chat.Chat
import dev.ai.elements.ui.chat.rememberChat
import dev.ai.elements.core.protocol.agui.AgUiBackend
```

Place the next block inside `setContent { … }`. Replace the example URL with your AG-UI endpoint. For the reference server on an emulator, use `http://10.0.2.2:8788/api/agui`.

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:minimal"
```

`rememberChat` gives the backend an `approver`: the app's human in the loop, which shows approvals
and forms in the conversation.

## In a ViewModel

Keep the controller in a `ViewModel` across configuration changes. For a custom layout, use the following imports and declarations at file scope. Replace the example URL and call `ChatScreen(viewModel())` from `setContent`.

```kotlin
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.ai.elements.core.chat.ChatController
import dev.ai.elements.core.protocol.agui.AgUiBackend
import dev.ai.elements.ui.chat.Conversation
import dev.ai.elements.ui.chat.PromptInput
import dev.ai.elements.ui.theme.AiElementsTheme
```

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:viewmodel"
```

Sub-agents, plans, shared state and activities from the server render on their own. For example, a
`delegate_task` call or an AG-UI `SUBAGENT_*` run becomes a `Subagent` card with the nested run.

## Choose a backend

These are alternative factories for `ChatController(backend = …)`. Choose one expression and omit its trailing comma. Add the matching [protocol adapter](choose.md) and replace its URL or credentials.

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:backends"
```

[Protocols](../protocols/index.md) compares them and explains each one, including how the server
side should be built.

## Try it against the reference server

The repository includes a [reference server](../develop/reference-server.md), a Pydantic AI agent
served over every protocol, with a scripted model that needs no API key:

```bash
cd server
uv sync
uv run uvicorn main:app --host 0.0.0.0 --port 8788
```

Point a backend at `http://10.0.2.2:8788/api/agui` (the Android emulator's alias for your computer),
or use the LAN address of your computer on a device.

## Lifecycle and errors

`rememberChat` is scoped to the composition and is suitable for a prototype. Use a ViewModel for
configuration changes. A ViewModel does not survive process death: persist the messages in your
app's store and supply them as `initialMessages` when creating a new controller.

Call the controller from the main thread and use `viewModelScope`. Stop cancels the current turn;
transport errors become `ChatState.error`. Retry requests a new turn; it does not reconnect to the
middle of the previous stream. See [storage and replay](choose.md#4-storing-compacting-replaying-and-reconnecting).
