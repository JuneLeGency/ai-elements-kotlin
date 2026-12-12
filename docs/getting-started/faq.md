# Frequently asked questions

## Can I use a single Compose element?

Yes. [Install](installation.md) `ai-elements-ui` to get the chat models it renders. Copy the [element example](../guides/elements.md) and its imports, then supply your own state and callbacks inside `AiElementsTheme`. If you already have a task engine, use the source build's `AgentTaskView` to feed task components directly.

## Why can't Gradle find the task runtime?

Maven Central 0.4.3 covers classic chat and in-app agents. The independent `harness-runtime`, the `harness-scheduler-runtime` bridge and UI APIs such as `PersonalAgentChat` belong to the development build. Follow the [source instructions](installation.md#use-the-source-build) to install a sample or resolve the development BOM and all selected modules from the same local repository. Check both groups, `io.github.junelegency` and `io.github.junelegency.harness`.

## Do I need the reference server or Pydantic AI?

You can connect to an existing compatible service. The pure-client sample uses the AG-UI reference server and the in-app agent sample uses Ollama. The [personal agent sample](../guides/personal-agent.md) includes an offline model for a first run entirely on the phone.

## Why does the local endpoint fail?

Check the reference server's `/health` or Ollama's `/api/tags` on your computer. The emulator reaches your computer at `10.0.2.2`. A physical phone needs its own reachable address. Check the `INTERNET` permission, server bind address and firewall. For local HTTP tests, configure cleartext access in the debug manifest. See [App setup](pure-client.md#app-setup).

## Why does a tool keep waiting for approval?

Use `Chat(controller)` or forward `Conversation.onToolDecision` to `controller.respondToApproval` and `onInputResponse` to `controller.respondToInput`. For an independent task, call `TaskRuntime.decide` or `answer` with the task, run and current request IDs. If an action returns false, refresh the card and review the outstanding request.

## What happens to chats and tasks after process death?

A ViewModel retains state across configuration changes. When the process restarts, load messages from your app's store and pass them as `initialMessages` to a new controller. For independent work, use a durable `TaskStore` and call `TaskRuntime.restore()` at startup. Check any effects of an interrupted operation before retrying. See [Restore and deliver](../guides/personal-agent.md#restore-and-deliver).

## Why do some modules require API 26?

Your minimum Android version depends on the highest requirement among selected modules. UI, the basic harness and the task runtime start at API 24. Workspace files and WorkManager scheduling require API 26. See the [installation matrix](installation.md).

## Which dependencies are stable?

The repository builds with Compose UI 1.13.1 and Material 3 1.5.0. The optional Google A2UI renderer uses AndroidX A2UI 1.0.0-alpha03. The AI Elements BOM aligns this library's versions. Your app manages AndroidX versions. See the [compatibility policy](../develop/api-compatibility.md).
