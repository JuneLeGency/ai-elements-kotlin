# Architecture

[Three integration paths](../getting-started/choose.md) share the message model. Your app can supply all data for the UI, add a harness to execute tools on-device, or host independent tasks that outlive a screen.

## Artifacts

Arrows point from a consumer to its dependency. This diagram covers the main modules. Task runtime and scheduler bridge features use the [0.6.1 BOM](../getting-started/installation.md).

```mermaid
flowchart BT
    ui["ai-elements-ui"] --> chat["ai-elements-chat"]
    core["ai-elements-core"] --> chat
    adapters["ai-elements-a2a / acp / koog"] --> core
    harness["harness-core"] --> core
    search["harness-web-search"] --> harness
    reading["harness-web-fetch"] --> harness
    reading --> parser["jsoup"]
    knowledge["harness-knowledge"] --> harness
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

[Web search](../guides/harness.md#web-search) is independent of the UI and task runtime. The app binds the authorized configuration at dispatch and [rechecks the grant](../guides/personal-agent.md) before execution.

- **Presentation.** `ai-elements-ui` depends on `ai-elements-chat`. An app can project tasks from its own engine into `AgentTaskView` for `AgentTaskCard` or `AgentInbox`.
- **Classic agents.** `harness-core` composes a model and capabilities with `AgentHarness`. `harness-scheduler` runs agent prompts. Plain host jobs can use `ai-elements-scheduler` independently.
- **Personal agents.** `harness-runtime` adds independent execution, routing, storage and delivery. `harness-scheduler-runtime` connects schedules and event watches to that same runtime.

### Maven layers

Gradle paths such as `:harness:*` group projects in the build. Published artifacts use two Maven groups. Consumers need no parent POM from the project. Importing the main BOM aligns versions without installing libraries. The scheduler BOM constrains only the standalone scheduler, agent scheduler and runtime bridge.

| Artifact | Direct project dependencies | Purpose |
|---|---|---|
| `ai-elements-chat` | None | Neutral events, messages and controller |
| `ai-elements-ui`, `ai-elements-core` | Each depends on `ai-elements-chat` | The UI renders neutral messages. Core supplies protocols and model clients. |
| `harness-core` | `ai-elements-core` | In-app agent composition |
| `harness-web-search`, `harness-web-fetch`, `harness-knowledge`, `harness-runtime` | Each depends on `harness-core` | Independent, optional siblings. Only web fetch adds jsoup at runtime. |
| `harness-scheduler-runtime` | `harness-scheduler` and `harness-runtime` | Optional bridge from scheduled jobs to independent tasks |

The [POM check](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/tools/check-artifact-layers.py) verifies coordinates, scopes, direct project edges and both BOMs. [Independent consumers](https://github.com/JuneLeGency/ai-elements-kotlin/tree/main/samples/published-consumer) check compile and runtime classpaths in Debug and Release.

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
