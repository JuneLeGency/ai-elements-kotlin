---
description: Build an Android chat screen, run an agent in your app or delegate background tasks with Kotlin and Jetpack Compose.
hide:
  - navigation
  - toc
---

<div class="aie-hero" markdown>
<div class="aie-intro" markdown>

<p class="aie-eyebrow">Android · Kotlin · Material 3</p>

# Build AI apps with <span>Jetpack Compose</span>

<p class="aie-lead">Connect a chat screen to your backend, run tools on Android, or let a personal agent work in the background while you keep chatting.</p>

[Get started](getting-started/choose.md){ .md-button .md-button--primary }
[Explore 68 examples](components/index.md){ .md-button }

<div class="aie-release" markdown>

[Download demo APK](https://github.com/JuneLeGency/ai-elements-kotlin/releases/download/v0.7.0/ai-elements-demo-0.7.0.apk) · [v0.7.0](https://github.com/JuneLeGency/ai-elements-kotlin/releases/tag/v0.7.0) · Apache 2.0

[Roadmap](project/roadmap.md) · [Milestones and test results](project/milestones.md)

</div>
</div>
<div class="aie-shots">
<img class="aie-chat-shot" src="assets/screenshots/landing-light-en.webp" alt="Compose chat with a plan, code and a tool approval" width="1080" height="2226" fetchpriority="high">
<img class="aie-task-shot" src="assets/screenshots/tasks-dark-en.webp" alt="Task center showing a question, work in progress and an unread result" width="1176" height="1368">
</div>
</div>

<div class="aie-cards" markdown>
<div class="aie-card" markdown>

## Chat UI

Render streaming replies and approvals. Use your own messages or connect an AI SDK, AG-UI, A2A or ACP server.

[Connect a backend →](getting-started/pure-client.md)

</div>
<div class="aie-card" markdown>

## In-app agent

Run the agent loop in Kotlin. Choose a model and add tools for files, memory or planning as needed.

[Add a model and tools →](getting-started/in-app-agent.md)

</div>
<div class="aie-card" markdown>

## Personal agent

Delegate a task, switch chats and return when the agent needs a decision or has a result. Included in 0.5.0.

[Try the offline sample →](guides/personal-agent.md)

</div>
</div>

<div class="aie-workflow" markdown>
<video controls muted playsinline preload="none" poster="assets/workflows/agent-flow-en.webp" aria-label="An offline agent requests approval, runs a tool and streams its reply">
<source src="assets/workflows/agent-flow-en.mp4" type="video/mp4">
</video>
<div markdown>

## From a prompt to a tool call

Watch the offline Demo plan its next steps, wait for approval and stream the result. [View the recording as a GIF](assets/workflows/agent-flow-en.gif).

To connect the same chat UI to an AG-UI server, provide a backend to `rememberChat`.

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:minimal"
```

[Install the UI](getting-started/installation.md) · [Run the reference server](getting-started/pure-client.md) · [Compare four styles](guides/element-styles.md)

</div>
</div>

<div class="aie-sample" markdown>
<div markdown>

## Keep chatting while a task waits

Install the personal agent sample from a source checkout. It runs offline on Android API 26+ and needs no model key.

```bash
./gradlew :samples:personal-agent:installDebug
```

Start a note in the background. While the write waits for approval, ask the chat for `12 * 8`. Check that you get **96** and the note still needs your decision.

[Follow the walkthrough](guides/personal-agent.md) · [Explore the architecture](concepts/architecture.md) · [Sample source](https://github.com/JuneLeGency/ai-elements-kotlin/tree/main/samples/personal-agent)

</div>
<figure>
<img src="assets/screenshots/tasks-light-en.webp" loading="lazy" alt="Tasks for planning a trip, finding cafés and saving places" width="1176" height="1368">
<figcaption>Task center with sample data on Xiaomi 17 Pro Max</figcaption>
</figure>
</div>

## See what you can compose

<div class="aie-gallery" markdown>
<figure markdown>

[![Tool call with progress and output](assets/components/tool-calls.webp){ loading=lazy }](components/tools.md#tool-calls)
<figcaption>Tool calls and approvals</figcaption>
</figure>
<figure markdown>

[![Plan with step status](assets/components/plan.webp){ loading=lazy }](components/agent-structure.md#plan)
<figcaption>Plans and task progress</figcaption>
</figure>
<figure markdown>

[![A native generated form](assets/components/a2ui.webp){ loading=lazy }](components/generative-ui.md#a2ui-surface)
<figcaption>Generated interfaces</figcaption>
</figure>
<figure markdown>

[![Command output in a terminal view](assets/components/terminal.webp){ loading=lazy }](components/developer-tools.md#terminal)
<figcaption>Developer tools</figcaption>
</figure>
<figure markdown>

[![Agent computer and execution timeline](assets/components/agent-computer.webp){ loading=lazy }](components/tools.md#agents-computer)
<figcaption>The agent's computer</figcaption>
</figure>
<figure markdown>

[![An image attachment in the conversation](assets/components/image.webp){ loading=lazy }](components/attachments-and-media.md#image)
<figcaption>Attachments and media</figcaption>
</figure>
</div>

Every catalog entry includes a real screenshot, imports, a compiled example and API links.
[Browse all 68 examples →](components/index.md)

[Custom backend](guides/custom-backend.md) · [API reference](api/index.html) · [Compatibility](develop/api-compatibility.md) · [FAQ](getting-started/faq.md) · [中文文档](/ai-elements-kotlin/zh/)
