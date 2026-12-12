# Quick start · In-app agent

Use `harness-core` to compose a model, tools and instructions into an `AgentHarness`. Your app runs the agent loop on Android. Inference can run on a different machine. The screen still uses `ChatController` and `Chat`. This path works with Maven Central 0.5.0.

To run the [complete sample](https://github.com/JuneLeGency/ai-elements-kotlin/tree/main/samples/in-app-agent), start Ollama on your computer with `qwen3:4b` installed. Run `./gradlew :samples:in-app-agent:installDebug` from the checkout root. Open the app and ask it to list workspace files or make a plan. Look for a corresponding tool step in chat. For a self-contained example without a model service, try the [offline personal agent](../guides/personal-agent.md).

## Minimal app

Follow [Installation](installation.md) for the BOM and Compose dependencies. Merge the following modules into your app's `dependencies` block, keeping each entry once. The file and planning capabilities in this example require `minSdk` 26.

```kotlin title="build.gradle.kts"
dependencies {
    // Keep the BOM and activity/lifecycle dependencies from Installation.
    implementation("io.github.junelegency:ai-elements-ui")
    implementation("io.github.junelegency.harness:harness-core")
    implementation("io.github.junelegency.harness:harness-filesystem")
    implementation("io.github.junelegency.harness:harness-planning")
}
```

Follow the [network manifest setup](pure-client.md#app-setup) for local HTTP testing. The emulator connects to `http://10.0.2.2:11434`. For a physical phone, use a model endpoint reachable from that phone. Put these imports at the top of your Kotlin file.

```kotlin
import androidx.compose.runtime.Composable
import androidx.lifecycle.viewModelScope
import dev.ai.elements.core.chat.ChatController
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.harness.AgentHarness
import dev.ai.elements.harness.model
import dev.ai.elements.harness.filesystem.FileSystem
import dev.ai.elements.harness.planning.Planning
import dev.ai.elements.ui.chat.Chat
import dev.ai.elements.ui.theme.AiElementsTheme
import java.io.File
```

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:minimal-in-app-agent"
```

Call `AppAgentScreen()` from the activity's `setContent`. The capability factory runs on every turn. This minimal example creates a fresh `Planning()` each time. To keep a plan across turns, hold one `Planning` instance per conversation or supply your own `PlanStore`. See the [harness guide](../guides/harness.md).

## What the capabilities do

- `FileSystem` reads and edits files in the workspace and in folders the user shares.
- `Shell` runs commands in an Alpine Linux sandbox (PRoot) with the workspace mounted at
  `/workspace`. The agent can `apk add` packages.
- `Memory` keeps notes across conversations and injects `MEMORY.md` each turn.
- `Planning` keeps a plan that renders as the `Plan` element.
- `Skills` offers [Agent Skills](https://agentskills.io) (`SKILL.md` folders) that the model loads
  on demand with `load_capability`.
- `mcpServers.toolset()` adds the tools of the MCP servers the user configured.
- `localSubAgents` are other agents the model can delegate to with `delegate_task`.

The tool names and behaviour mirror [Pydantic AI Harness](https://github.com/pydantic/pydantic-ai-harness),
so an on-device agent and a server agent built with it render identically. See
[In-app agent](../guides/harness.md) for every capability.

## Safety defaults

File writes request approval. Pass the supplied approver through the backend factory so the response reaches the waiting tool. MCP approval follows the server configuration. Choose `McpApproval.ALWAYS` to require a decision even when the server marks a tool read-only. See [Human in the loop](../guides/human-in-the-loop.md).

## The Linux sandbox

Add `io.github.junelegency.harness:harness-sandbox-proot` for the optional Linux sandbox. It brings in `harness-shell`. PRoot runs from the native library directory, so configure extracted native libraries.

```kotlin title="build.gradle.kts"
android { packaging { jniLibs.useLegacyPackaging = true } }
```

The Alpine root filesystem (about 4 MB, pinned and checksum-verified) downloads on first use;
`AlpineSandbox.state` reports progress.

## Credentials and lifecycle

Obtain provider credentials from your app's authenticated configuration; provide `apiKey` when switching from local Ollama to a hosted model. Do not embed a shared production provider secret in an APK. Use your backend
or user-owned credentials according to your product's deployment model.

Own the harness and controller in a ViewModel, as in `samples/in-app-agent`. Capability resources
such as browser, sandbox and speech engines must follow their documented lifecycle; configuring
an element does not grant Android permissions. [Harness](../guides/harness.md) covers each capability.
