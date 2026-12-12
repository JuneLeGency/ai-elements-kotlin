# Installation

[Choose a setup](choose.md) for your app. Maven Central **0.4.3** includes Compose elements, protocol clients and classic in-app agents. For independent tasks, task UI and the scheduler bridge, [use the source build](#use-the-source-build).

## Install from Maven Central

Check that your project's `settings.gradle.kts` lists Google and Maven Central. If you already have a `dependencyResolutionManagement` block, add any missing repositories to it.

```kotlin title="settings.gradle.kts"
--8<-- "tools/doc-snippets/installation-repositories.gradle.kts"
```

Add the following dependencies in the app module's `build.gradle.kts`. The BOM aligns AI Elements versions. For UI alone, `ai-elements-ui` brings in the chat model transitively.

```kotlin title="build.gradle.kts"
--8<-- "tools/doc-snippets/installation-dependencies.gradle.kts"
```

Add the coordinates for your feature to the same app module.

| Feature | Additional coordinate |
| --- | --- |
| AI SDK, AG-UI or a model API | `io.github.junelegency:ai-elements-core` |
| In-app model and tools | `io.github.junelegency.harness:harness-core` |
| A2A client | `io.github.junelegency:ai-elements-a2a`, plus desugaring below |
| Standalone scheduled work | `io.github.junelegency.harness:harness-scheduler` |

For example, add `implementation("io.github.junelegency:ai-elements-core")` inside the same `dependencies` block to connect to AG-UI. The [integration consumer](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/samples/published-consumer/integrations/build.gradle.kts) shows optional dependencies and packaging settings together.

## Use the source build

From the checkout root, install the offline sample on an Android API 26+ device or emulator.

```bash
./gradlew :samples:personal-agent:installDebug
```

Open the app, tap **Save a note in the background**, then review the write request in **Inbox**. See [Personal agents](../guides/personal-agent.md) for the full flow.

To use the development modules in another app, run the [verification script](#verify-the-packages) from the checkout root. It writes a BOM and AARs to `build/consumer-repository`. Add that directory to your consumer's repositories as in the [standalone consumer settings](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/samples/published-consumer/settings.gradle.kts). Resolve the BOM, UI and `io.github.junelegency.harness:harness-runtime` from that same build. `AgentTaskView`, `PersonalAgentChat` and `harness-scheduler-runtime` also require the source version.

## Artifacts

The following modules use group `io.github.junelegency`.

| Artifact | What it is | minSdk |
|---|---|---|
| `ai-elements-chat` | The protocol-independent layer: the chat model (≈ AI SDK `UIMessage`), `ChatEvent`, `ChatBackend`, `ChatController` (≈ `useChat`). No networking, no Compose. | 24 |
| `ai-elements-core` | Protocol clients (AI SDK, AG-UI), model APIs, the agent loop, `SubAgents`, `Skills`, MCP, OAuth. Each is a `ChatBackend` or a capability on top of `ai-elements-chat`. No Compose. | 24 |
| `ai-elements-ui` | The Compose elements and `AiElementsTheme`. It depends on `ai-elements-chat` only, so it renders any backend, including your own. | 24 |
| `ai-elements-genui` | Generative UI: A2UI v1.0 surfaces rendered natively (Basic Catalog, extensible), `JsxPreview`. | 26 |
| `ai-elements-genui-google` | Optional Google A2UI renderer for negotiated v0.9/v0.9.1 sessions. Uses AndroidX A2UI 1.0.0-alpha03. | 26 |
| `ai-elements-mcp-apps` | An MCP Apps host: `ui://` views of MCP tools in a sandboxed WebView, bridged to their server. | 24 |
| `ai-elements-notifications` | Agent run notifications: an Android 16 Live Update while the agent works, "reply ready" when it ends. Optional, as it brings the notification permissions. | 24 |
| `ai-elements-a2a` | A2A 1.0 on the official Java SDK: remote agents as providers or sub-agents. Needs core library desugaring. | 26 |
| `ai-elements-acp` | Agent Client Protocol on the official Kotlin SDK: coding agents as providers. | 24 |
| `ai-elements-koog` | A JetBrains Koog agent as a `ChatBackend` or harness model binding. | 26 |
| `ai-elements-mermaid-native` | Mermaid drawn with Compose Canvas instead of a WebView (experimental). | 24 |
| `ai-elements-bom` | Aligns the versions of everything here. | — |

In-app agent capabilities (group `io.github.junelegency.harness`):

| Artifact | Tools | minSdk |
|---|---|---|
| `harness-core` | `AgentHarness`: a model plus capabilities make a `ChatBackend`; local and remote sub-agents. | 24 |
| `harness-runtime` | Task dispatch, routing, storage and delivery on the development branch. | 24 |
| `harness-filesystem` | `read_file`, `write_file`, `edit_file`, `list_directory`, `search_files`, `find_files`, `create_directory`, `file_info`, in the workspace and in folders the user shares. | 26 |
| `harness-memory` | `write_memory`, `read_memory`, `delete_memory`, `search_memory`; `MEMORY.md` injected each turn. | 26 |
| `harness-planning` | `write_plan`, `read_plan`, `add_task`, `update_task_status(es)`, `remove_task`; drives the `Plan` element. | 26 |
| `harness-shell` | `run_command`, `start_command`, `check_command`, `stop_command` over a pluggable runtime. | 26 |
| `harness-sandbox-proot` | Alpine Linux via PRoot (bundled executable, GPL-2.0, see its NOTICE). | 26 |
| `harness-browser` | `navigate`, `snapshot`, `click`, `type_text`, `get_text`, `screenshot`, … on an off-screen WebView. | 26 |
| `harness-device` | Device info, clipboard, calendar, contacts, location, alarms, notifications (asks for permissions). | 26 |
| `harness-speech` | `speak`, `stop_speaking` on the platform text-to-speech engine. | 26 |
| `harness-scheduler` | `schedule_task`, `list_scheduled_tasks`, `cancel_scheduled_task`: background runs on WorkManager. | 26 |
| `harness-scheduler-runtime` | Connect scheduled runs and event watches to the optional task runtime on the development branch. | 26 |

Add `harness-scheduler-runtime` to share the task center with WorkManager jobs and event watches. This bridge brings in both scheduling and the task runtime. The libraries ship R8 consumer rules.

## Requirements

- The tested consumer baseline is JDK 21, Gradle 9.8.0, AGP 9.5.3 and Kotlin 2.5.0,
  `compileSdk` 37.2 and Java 17 bytecode. Older consumer toolchains have not been certified. `ai-elements-a2a` needs
  [core library desugaring](https://developer.android.com/studio/write/java8-support#library-desugaring).
- Compose with Material 3 1.5 (Expressive). The libraries are built with AGP 9.5.3, Kotlin 2.5.0 and
  Compose 1.13.1.
- `harness-sandbox-proot` runs PRoot from the native library directory, so package native libraries
  extracted: `android { packaging { jniLibs.useLegacyPackaging = true } }`.

Compose UI 1.13.1 and Material 3 1.5.0 are stable. The optional Google renderer uses AndroidX A2UI 1.0.0-alpha03. The AI Elements BOM aligns the library modules. Your app manages its AndroidX versions. See [API stability](../develop/api-compatibility.md).

For a new Compose app, enable the Compose compiler plugin and `buildFeatures.compose = true`,
set Java source/target compatibility to 17, and add `androidx.activity:activity-compose:1.13.0`.
The ViewModel example also uses `androidx.lifecycle:lifecycle-viewmodel-compose:2.11.0` and
`androidx.lifecycle:lifecycle-runtime-compose:2.11.0`.

### A2A consumer configuration

```kotlin
--8<-- "tools/doc-snippets/installation-a2a.gradle.kts"
```

Keep the dependencies' license notices in your distribution when resolving duplicate metadata.
See the repository NOTICE. These packaging exclusions alone do not replace license attribution.

### Verify the packages { #verify-the-packages }

Run the following from the repository root with a distinct local version.

```bash
tools/check-published-consumer.sh 0.5.0-local-check
```

The [standalone consumer build](https://github.com/JuneLeGency/ai-elements-kotlin/tree/main/samples/published-consumer) resolves six examples from the generated Maven repository, checks dependency boundaries and runs Debug, Release (with R8) and Lint. It covers UI alone, the pure client, the classic agent, the personal agent, standalone scheduling and optional integrations.
