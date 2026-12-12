# Architecture

[Three integration paths](../getting-started/choose.md) share the message model. Your app can supply all data for the UI, add a harness to execute tools on-device, or host independent tasks that outlive a screen.

## Artifacts

Arrows point from a consumer to its dependency. This diagram covers the main modules. Task runtime and scheduler bridge features use the [source build](../getting-started/installation.md#use-the-source-build).

```mermaid
flowchart BT
    ui["ai-elements-ui"] --> chat["ai-elements-chat"]
    core["ai-elements-core"] --> chat
    adapters["ai-elements-a2a / acp / koog"] --> core
    harness["harness-core"] --> core
    runtime["harness-runtime"] --> harness
    plain["ai-elements-scheduler"] --> wm["AndroidX WorkManager"]
    scheduler["harness-scheduler"] --> harness
    scheduler --> wm
    bridge["harness-scheduler-runtime"] --> scheduler
    bridge --> runtime
    views["ai-elements-genui / notifications"] --> ui
    apps["ai-elements-mcp-apps"] --> ui
    apps --> core
```

- **Presentation.** `ai-elements-ui` depends on `ai-elements-chat`. An app can project tasks from its own engine into `AgentTaskView` for `AgentTaskCard` or `AgentInbox`.
- **Classic agents.** `harness-core` composes a model and capabilities with `AgentHarness`. `harness-scheduler` runs agent prompts. Plain host jobs can use `ai-elements-scheduler` independently.
- **Personal agents.** `harness-runtime` adds independent execution, routing, storage and delivery. `harness-scheduler-runtime` connects schedules and event watches to that same runtime.

## Chat turns

```mermaid
sequenceDiagram
    participant UI as Compose
    participant C as ChatController
    participant B as ChatBackend
    participant A as Agent / model
    UI->>C: send(text)
    C->>B: stream(history)
    B->>A: request
    A-->>B: events
    B-->>C: ChatEvent
    C-->>UI: ChatState
    opt Tool approval
        B->>C: approver.decide(toolCallId)
        C-->>UI: Confirmation
        UI->>C: respondToApproval(toolCallId, decision)
        C-->>B: ToolDecision
    end
```

A `ChatController` owns one conversation. It reduces backend events into messages, publishes `ChatState` and manages queued prompts, reply versions and conversation checkpoints. Call the controller on a single thread, typically in `viewModelScope`. Ordinary `SubAgents` waits for the delegate's final answer.

## Independent tasks

```mermaid
sequenceDiagram
    participant H as App
    participant R as TaskRuntime
    participant S as TaskStore
    participant W as ChatBackend
    H->>R: submit(conversationId, agent, goal)
    R->>S: save queued task
    par Admission receipt
        R-->>H: taskId
    and Execution when capacity is available
        R->>S: save RUNNING checkpoint
        R->>W: stream(task history)
        W-->>R: events
        R-->>H: tasks (StateFlow)
        R->>S: save terminal state and unread flag
    end
    H->>R: markRead(taskId, runId)
```

`TaskRuntime` executes work in the scope your app supplies. The `conversationId` identifies the origin and the `taskId` identifies the assignment. Each retry or follow-up gets a new `runId`. Call `AgentTask.asView()` for display. Approval also checks the request ID so that a stale button cannot approve another turn.

`TaskRouter` can release the parent conversation while the worker continues. When the parent successfully delivers an answer, the host can suppress the duplicate background report. Use `TaskOutbox` for delivery receipts and `LocalConversationReports` to insert summaries into the chat timeline. The host supplies the `TaskStore` and manages Android execution lifetime and notification permissions. See [Personal agents](../guides/personal-agent.md).

## UI elements are protocol-independent

The UI reads in-process models. Tools or protocol adapters supply fields such as `ToolPart.kind` and `ToolPart.source`. Shared state uses `DataPart.STATE`. Register custom rendering with `LocalAiElementsRenderers`. An adapter for a new protocol implements `ChatBackend` in core or a dedicated module, and existing elements render its output.

## Packages and artifacts

`ai-elements-chat` supplies `dev.ai.elements.core.chat` and `dev.ai.elements.core.model`. `ai-elements-core` holds protocol clients, model providers, agent tools, MCP, skills and auth. `harness-runtime` supplies `dev.ai.elements.harness.runtime`. `LayeringTest` and the [standalone consumer build](https://github.com/JuneLeGency/ai-elements-kotlin/tree/main/samples/published-consumer)'s `checkLayers` verify dependency boundaries.
