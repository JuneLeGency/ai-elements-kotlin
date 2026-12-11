# A2A

`ai-elements-a2a` connects to [Agent2Agent](https://a2a-protocol.org) agents with the official
`a2a-java-sdk` (A2A 1.0 JSON-RPC binding, compatible with 0.3 agents), as a chat provider or as a
sub-agent of your own agent.

```kotlin
val agent = A2aAgent("https://agents.example.com")   // card at /.well-known/agent-card.json
ChatController(backend = { _ -> A2aBackend(agent) }, scope = viewModelScope)
```

The module needs [core library desugaring](https://developer.android.com/studio/write/java8-support#library-desugaring)
because the SDK uses Java 17 library APIs.

## As a provider

Each turn sends the last user message with the conversation's A2A `contextId`. When the previous
reply left the task `input-required` or `auth-required`, the answer continues that task. Both ids
are kept in the reply's `Message.metadata` under `a2a`.

- Artifacts and the agent's final message become text, files and data parts.
- Progress messages while the task is `working` show as a `data-task` checklist.
- `failed`, `rejected` and `canceled` end the turn with an error.
- A2UI parts (`application/a2ui+json`) render as [generative UI](../guides/generative-ui.md); user
  actions go back as A2UI A2A parts.

## As a sub-agent

`A2aAgent.asSubAgent(card)` turns a remote agent into a `SubAgent`, so an in-app agent can delegate
to it with `delegate_task`, and its run shows as a `Subagent` card:

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:a2a-subagent"
```

`cardOrNull()` fetches the card in the background with a timeout and remembers failures for a
while, so an unreachable agent never blocks a turn.

## Agent cards

The `Agent` element renders an A2A agent card: its description and skills.

## Detached tasks and reconnection

With `A2aTaskBackend`, the runtime records the remote task ID and uses Get Task to reconcile the result. Pass a trusted `resumeTaskId` to the same endpoint. Text questions use the host input UI and continue with the original task and context. Resolve authentication at the remote agent before resuming. Cancellation requests a remote stop. Use `A2aAgent.getTask` to verify the final state. See [personal agents](../guides/personal-agent.md).

## Choose a device and verify cancellation

Choose a task destination in the Demo chat menu. Discovery queries configured A2A endpoints only. Filter by a skill ID, name or tag from the card. A selection pins future assignments to that endpoint. The phone displays the current outgoing text for approval. Once the server has accepted work, use the original endpoint, task ID and context ID for status queries. Existing tasks retain their endpoint across app restarts.

`discoverAgents` returns an `AgentTarget` for each reachable peer. Use `supports` to check skills and let the user choose among matching peers. `cancelAndConfirm` checks the context and queries the final state after cancellation. Treat offline, timeout, mismatched context and prior completion as outcomes requiring reconciliation. For `TaskRuntime`, set `cancelOnDisconnect = false` and wire explicit cancellation through the host's `cancelRemote` callback.

The [two-client check](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/tools/check-a2a-handoff.py) passes the same reference server's task receipts between two Android clients. It disconnects only its own USB port forwarding and exercises remote input, reattachment, mismatched contexts and confirmed cancellation.
