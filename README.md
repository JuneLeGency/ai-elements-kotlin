<div align="center">

<img src="docs/assets/logo.svg" width="64" height="64" alt="AI Elements logo">

# AI Elements for Kotlin

**Compose UI, in-app agents and personal assistants for Android.**

[English](README.md) · [简体中文](README.zh-CN.md)

[![CI](https://github.com/JuneLeGency/ai-elements-kotlin/actions/workflows/ci.yml/badge.svg)](https://github.com/JuneLeGency/ai-elements-kotlin/actions/workflows/ci.yml)
[![Maven Central](https://img.shields.io/maven-central/v/io.github.junelegency/ai-elements-bom)](https://central.sonatype.com/artifact/io.github.junelegency/ai-elements-bom)
[![License](https://img.shields.io/badge/license-Apache%202.0-blue.svg)](LICENSE)
![Android](https://img.shields.io/badge/Android-minSdk%2024%20%2F%2026-3DDC84)
![UI](https://img.shields.io/badge/UI-Material%203%20Expressive-6750A4)

[Documentation](https://junelegency.github.io/ai-elements-kotlin/) ·
[Components](https://junelegency.github.io/ai-elements-kotlin/components/) ·
[Styles](https://junelegency.github.io/ai-elements-kotlin/guides/element-styles/) ·
[Quick start](https://junelegency.github.io/ai-elements-kotlin/getting-started/choose/) ·
[API reference](https://junelegency.github.io/ai-elements-kotlin/api/)

<img src="docs/assets/screenshots/landing-light-en.webp" width="219" alt="Compose chat with a plan, code and tool approval">
<img src="docs/assets/screenshots/tasks-dark-en.webp" width="340" alt="Task center with a question, an active task and an unread result">

</div>

Build a complete chat screen or use individual elements with your existing backend. The Android UI depends only on `ai-elements-chat` within this library. Model clients, tools and background execution are optional. This is the Compose counterpart of [Vercel AI Elements](https://elements.ai-sdk.dev), built on open protocols.

The [catalog](https://junelegency.github.io/ai-elements-kotlin/components/) includes **68 illustrated scenarios**, compiled examples and API links. The screenshots above show native components with sample data, captured on an emulator and a Xiaomi 17 Pro Max.

## Choose a starting point

| Goal | Start with | Guide |
|---|---|---|
| Render a chat or use an existing backend | `ai-elements-ui` and your protocol adapter, if needed | [Chat UI](https://junelegency.github.io/ai-elements-kotlin/getting-started/pure-client/) |
| Run the agent loop on Android | `harness-core` and the tools you choose | [In-app agent](https://junelegency.github.io/ai-elements-kotlin/getting-started/in-app-agent/) |
| Delegate work and keep chatting | `harness-runtime` | [Personal agent](docs/guides/personal-agent.md) |

The [inspection sample](samples/published-consumer/inspection/README.md) targets Maven Central 0.7.0. Run `tools/check-inspection.sh central` for a three-photo review, grouped questions and a separate write approval.

The [0.7.0 release](docs/guides/harness.md#user-profile) adds user-confirmed profile fields for regular chat and new assistant tasks in `harness-core`. See the [standalone example](samples/published-consumer/identity/src/main/kotlin/UserPreferences.kt). This needs 0.7.0.

[Assistant identities](docs/guides/harness.md#assistant-identity) in 0.6.1 let you apply one versioned style to different direct models and roles. Existing tasks keep their assigned version. Identity changes do not copy notes, register tools or bypass approval.

In the Demo, [Memory center](docs/guides/harness.md#memory-center) isolates notebooks by connection, model and credential generation. Review old notes before copying them and choose whether new assistant tasks may read the main note. The independent `memory` sample uses only `harness-memory` and its dependencies.

The assistant can [continue during a slow read](docs/guides/personal-agent.md#background-reads) with separate consent. The [role and memory guide](docs/guides/harness.md#role-and-memory) explains prompt scope, persistent notes and mutation approvals.

[Parallel reads and step recovery](docs/guides/personal-agent.md#tool-steps) are available in 0.6.1. Approved read tools can overlap within one model step. After a disconnect, a task can reuse the last matching provider exchange on manual restart.

The development Demo can [plan integer expenses](docs/guides/personal-agent.md#parallel-goal) from a single goal. A confirmed recovery can add a cross-check before a local tool totals verified receipts.

The development Demo adds [source checks](docs/guides/personal-agent.md#evidence-task). Search finds candidate links. The task compares a confirmed page with a bundled guide and preserves completed reads across process loss. The checker flags likely copies and differing quoted dates and can request a second page when evidence is weak.

In development builds, [`TaskRuntime.submitFromMessage`](docs/guides/personal-agent.md#run-consent) saves the originating message ID alongside the task. The Demo keeps the user bubble visible across delivery and reopening. Queued follow-ups stay visible as individual messages.

Added opt-in final-text validation so a completed tool alone cannot stand in for a chat answer.

The development build lets hosts choose a wait per delegation and use [PendingReply independently](docs/guides/personal-agent.md#conversational-handoff).

Optional direct stream completion checks block tool dispatch on missing end signals.

Direct models now retain partial text and usage while blocking pending local tools on explicit output limits.

Opt in to scoped receipt IDs to link a handoff to its original run across changes in language or message order.

Development builds of `harness-planning` support [recoverable workflows](docs/guides/personal-agent.md#goal-workflow) without a UI or a task runtime dependency.

[Read-only goals](docs/guides/personal-agent.md#interpreted-goal) use a host-approved tool catalog, verified receipts and a separate model assessment.

In the development Demo, select Personal assistant and send eligible text to the background. Respond to eligible approvals or questions [in the same chat](docs/guides/personal-agent.md#human-feedback). Open progress or results for tool history. See [conversational delivery and independent review](docs/guides/personal-agent.md#autonomous-review). Enable [staged review](docs/guides/personal-agent.md#staged-goals) for a draft, next-day check and suggested follow-up. Create [a durable goal](docs/guides/personal-agent.md#dependent-goals) from selected task runs. Use [task coordination](docs/guides/personal-agent.md#coordination) to review failures and change a goal. The development runtime supports scheduled checks, one approved review and retention after settlement. WorkManager integration is optional. See [reliable delivery and reconciliation](docs/guides/personal-agent.md#effect-delivery).

Development builds can add a read when evidence is insufficient and correct a confirmed failed read under host policy.

Version 0.6.1 also supports [task model budgets](docs/guides/personal-agent.md#task-spend). Supply model prices, reserve spending before dispatch and review estimates by run. The feature is optional and lives in `harness-runtime`.

[Model routing](docs/guides/harness.md#model-routing) can select a compatible model and optionally switch once after a confirmed first-request rejection.

**Coexistence & switching in 0.7.0** · Use [`ExecutionMode`, `ConversationRouting`, and `TaskRouter.conversationBackend`](docs/guides/personal-agent.md#coexistence-switching) to toggle one chat between classic in-app execution (`INLINE`), background task dispatch (`BACKGROUND`), and auto-routing (`AUTO`) without copying Demo glue (demonstrated live in [`samples/personal-agent`](samples/personal-agent)). `AgentProgress.of(taskView)` brings redacted Android 16 Live Updates to background tasks, `A2uiAction.displayText()` supports task-scoped A2UI cards, and the host-routed `VoiceMode(..., onSend)` overload unifies voice and keyboard dispatch. Stage F adds shared provider HTTP primitives (`ProviderSupport`), `OpenAiImageGeneration`, `OpenAiEmbeddings`/`VectorKnowledge`/`HttpReranker`/`withRerank`, `TextDocumentParser`/`OpenAiVisionOcr`, and `OpenAiTranscription`/`OpenAiSpeechSynthesis` with zero new dependencies and no library `INTERNET` permission.

**Optional [proactive updates](docs/guides/personal-agent.md#task-wakeups)** · Batch status counts in the original chat with explicit consent, quiet hours and a task budget in 0.7.0.

Run the [five local repair scenarios](docs/develop/testing.md#adaptive-eval) to compare tools, recovery and model usage.

[Recover a missed local lookup](docs/guides/personal-agent.md) with a host-approved read alternative and the original evidence requirements.

[Start with the Demo](docs/develop/demo-app.md#first-chat) using a scripted example or connect a model directly from chat.

[Repair a goal](docs/guides/personal-agent.md#coordination) by replacing unavailable inputs while keeping valid results in their original order.

**Development build** · [Recover a saved file](docs/guides/personal-agent.md#workspace-recovery) after an interruption. The Demo checks the receipt or reconciles a missing response against the original write intent and file bytes. Reuse requires explicit selection. New background requests recheck the selected file version and access at dispatch.

**Development build** · [Read a live task transcript](docs/guides/personal-agent.md#run-progress) with Markdown, offline Mermaid diagrams with full-screen zoom controls and model-provided reasoning summaries. In the Demo, tap the link icon to quote a result. Long-press an action for its label. Open **Chat options** for conversation and execution settings.

**Development build** · [Attach an exact source to the next turn](docs/guides/elements.md#prompt-references) and present tool summaries without printing raw arguments in a collapsed card.

**Development build** · [Deduplicate explicit background handoffs](docs/guides/personal-agent.md) by opting into `deduplicateBackgroundMessages`. Use `TaskRouter.backgroundCapability` for immediate model delegation with replay protection.

**Development build** · Use [`TaskRouter.hasReadResults`](docs/guides/personal-agent.md) to check the current turn’s authorized reads before requesting a decision. Use `withRequiredResultPages` with per-source and optional total limits for longer results. Check prerequisites before approval and again at tool dispatch with `withToolPrerequisite`.

**Development build** · [Reconcile a local report](docs/guides/personal-agent.md) with `TaskOutbox.confirmLocalDelivery` after an interrupted acknowledgement.

**Development build** · [Align short chats](docs/guides/customizing.md#short-conversations) at the top, center or bottom using `LocalConversationAlignment`.
Use the development build to [locate an existing report by ID](docs/guides/customizing.md#locate-a-report) without calculating lazy list indices.
Trusted single-field edits can [show the exact quoted text in approvals](docs/guides/customizing.md#single-text-approvals) with `LocalApprovalTextArgument`.

**Development build** · [Bind tool decisions and forms to their displayed requests](docs/guides/human-in-the-loop.md) with `decideFromSnapshot` and `answerFromSnapshot`.

**Development build** · [Follow a run, inspect a tool call and add a result action](docs/guides/elements.md#agent-timeline) from a UI-only host.

**Development build** · [Keep unsent form answers in memory](docs/guides/human-in-the-loop.md) while switching between concurrent requests with the UI-only `InputDraftCard`.

**Human feedback in 0.7.0** · [Observe pending questions and decisions](docs/guides/personal-agent.md#human-feedback) from the parent conversation. The original task receives the answer. The next model turn can receive a status-only receipt.

The development UI adapts file actions to large text and narrow screens. [WebPreview](docs/components/generative-ui.md) keeps the current page during resize and starts fresh when content changes. Generated task files use a separate offline viewer.

**Development build** · [Open, revise and export task files](docs/guides/personal-agent.md#task-files) from the original conversation.

**Live run details in 0.7.0** · [Inspect a background task](docs/guides/personal-agent.md#run-progress) from either chat mode. The read-only view stays on the chosen attempt when it finishes or a follow-up starts.

**Run history** · Open [an earlier task report](docs/guides/personal-agent.md#run-history) to inspect its tool calls and embedded screenshots after a follow-up.

**Tool controls** · The in-app harness can [limit model history](docs/guides/harness.md#history-window), [recall authorized turns](docs/guides/harness.md#conversation-search), [discover tools on demand](docs/guides/harness.md#tool-search) and [stop repeated calls](docs/guides/harness.md#tool-loop-detection).

**Try local knowledge offline.** Background reports keep their original sources. [Download the Demo](https://github.com/JuneLeGency/ai-elements-kotlin/releases/tag/v0.7.0), choose the offline model, enable **Settings → In-app agent → Reading and knowledge → Search bundled guides** and send `search_knowledge {"query":"TaskRuntime"}`. No API key is required.

[Search dates and failures](docs/guides/harness.md#search-provenance) cover Bocha, optional call observations and domain restrictions. [Standalone scheduling](docs/getting-started/installation.md#background-work) now exposes per-attempt receipts.

## Try a personal agent offline

With one Android API 26+ device or emulator connected, run this from the repository root.

```bash
./gradlew :samples:personal-agent:installDebug
```

Open the [sample](samples/personal-agent) and tap **Save a note in the background**. Ask `What is 12 * 8?` in the main chat. You should get **96** while the write still awaits your decision in **Inbox**. No server or model key is needed.

## Choose research capabilities

Add [web search](docs/guides/harness.md#web-search), [page reading and local knowledge](docs/guides/harness.md#research-tools) or opt into [Responses hosted search](docs/guides/harness.md#hosted-search). Users supply their own keys. Background use requires a separate grant. Existing connections need no migration.

Already have a task engine? Map its state to `AgentTaskView` for the Compose task list. Try **Settings → Background checks** for per-device instructions and an offline wake-up test. For plain Android jobs, use [`ai-elements-scheduler-bom` and `ai-elements-scheduler`](docs/getting-started/installation.md#background-work). For scheduled agent prompts use `harness-scheduler`. Add `harness-scheduler-runtime` to route schedules and events through the same task center. See [module boundaries](docs/concepts/architecture.md).

## Install

```kotlin
dependencies {
    implementation(platform("io.github.junelegency:ai-elements-bom:0.7.0"))
    implementation("io.github.junelegency:ai-elements-ui")
    implementation("io.github.junelegency:ai-elements-core") // AG-UI, AI SDK, model APIs
}
```

For UI alone, omit `ai-elements-core`. Add `google()` and `mavenCentral()` to your dependency repositories.
See [Installation](https://junelegency.github.io/ai-elements-kotlin/getting-started/installation/) for all artifacts, minSdk, desugaring and the
exact tested toolchain. The UI uses Compose 1.13.1 and Material 3 1.5.0. The optional Google A2UI renderer depends on AndroidX A2UI 1.0.0-alpha03.
Stable public APIs are preserved from the first public release, including 0.x; see the
[compatibility policy](https://junelegency.github.io/ai-elements-kotlin/develop/api-compatibility/).

## Start with a screen

```kotlin
AiElementsTheme {
    Chat(rememberChat { approver ->
        AgUiBackend("https://agents.example.com/api/agui", approver = approver)
    })
}
```

Follow the [quick start](https://junelegency.github.io/ai-elements-kotlin/getting-started/pure-client/) for imports, Android permissions,
a runnable reference server and ViewModel ownership. The reference server's scripted model needs no API key.

## Watch a complete run

Prompt → plan and reasoning → tool approval → on-device execution → streamed reply. Recorded from the real Android app with a deterministic offline demo agent; no model key is needed.

<p align="center">
<img src="docs/assets/workflows/agent-flow-en.gif" width="320" alt="Watch a complete run">
</p>

## Explore the elements

Compare [Plain, Bloom, Ink and Mist](https://junelegency.github.io/ai-elements-kotlin/guides/element-styles/). Switch in **Settings → Appearance → Element style** or from the **Components** palette. The library keeps its original defaults.

| Tools and approvals | Native generated UI | Developer tools |
|:---:|:---:|:---:|
| ![Tool calls](docs/assets/components/tool-calls.webp) | ![A2UI form](docs/assets/components/a2ui.webp) | ![Terminal](docs/assets/components/terminal.webp) |
| [Tools](https://junelegency.github.io/ai-elements-kotlin/components/tools/) | [Generative UI](https://junelegency.github.io/ai-elements-kotlin/components/generative-ui/) | [Developer tools](https://junelegency.github.io/ai-elements-kotlin/components/developer-tools/) |

Also included: [conversation controls](https://junelegency.github.io/ai-elements-kotlin/components/conversation/), [Markdown and diagrams](https://junelegency.github.io/ai-elements-kotlin/components/content/),
[media](https://junelegency.github.io/ai-elements-kotlin/components/attachments-and-media/), [voice](https://junelegency.github.io/ai-elements-kotlin/components/voice/) and [workflow canvas](https://junelegency.github.io/ai-elements-kotlin/components/workflow/).

Protocols: AI SDK v5/v6 + v4 compatibility · AG-UI 1.x · MCP · MCP Apps · A2A · ACP · A2UI · Agent Skills.
Optional capabilities include files, planning, memory, shell/sandbox, browser, device integration,
speech and scheduled tasks. [Compare backends](https://junelegency.github.io/ai-elements-kotlin/getting-started/choose/).

Open **Components → Finance demo** for selectable chart ranges, grouped subtotals and a simulated maturity form. Use **Booking** to filter and confirm a time slot. Both demonstrate [interactive A2UI cards](docs/guides/generative-ui.md#from-model-output-to-an-interactive-card). The optional [presentation catalog](docs/guides/generative-ui.md#carousel-catalog) adds a native carousel.

The harness [checks grants during delivery](docs/guides/personal-agent.md#delivery-check). Run the standalone [document](samples/published-consumer/documents) and [site](samples/published-consumer/sites) examples against local Maven artifacts.

The [Shell](docs/guides/harness.md) bounds both pipes while reading. PRoot commands now request approval by default.

## Run and verify

```bash
./gradlew :demo:installDebug
./gradlew apiCheck testDebugUnitTest lintDebug
tools/check-published-consumer.sh
tools/build-docs.sh
```

The same repository contains the library, demo, samples and bilingual GitHub Pages site.
See [Testing](https://junelegency.github.io/ai-elements-kotlin/develop/testing/), [Contributing](CONTRIBUTING.md), [Releasing](https://junelegency.github.io/ai-elements-kotlin/develop/releasing/),
[CHANGELOG](CHANGELOG.md) and [Roadmap](https://junelegency.github.io/ai-elements-kotlin/project/roadmap/).

## License and security

Apache-2.0; see [LICENSE](LICENSE) and [NOTICE](NOTICE). `harness-sandbox-proot` packages PRoot
(GPL-2.0) as a separate executable with its own [NOTICE](harness/harness-sandbox-proot/NOTICE).
Report vulnerabilities as described in [SECURITY.md](SECURITY.md).
