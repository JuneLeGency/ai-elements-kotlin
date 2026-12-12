# Agent structure

How the agent works through a request: plans, tasks, chains of thought and data parts.

## Agent work queue

Review open work and finished runs with their outcomes.

![Agent work queue](../assets/components/agent-work-queue.webp){ loading=lazy width="400" }

| | |
|---|---|
| API | `AgentWorkQueue(tasks, onOpen)` |
| AI Elements | `Queue` |
| Artifact | `ai-elements-ui` |
| Reference | [AgentWorkQueue](../api/ai-elements-ui/dev.ai.elements.ui.chat/-agent-work-queue.html) |

Use the source build. The queue groups work by state. Open the exact conversation, task and run selected by the user. For messages waiting to be sent use Queue.

```kotlin
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.AgentTaskView
import dev.ai.elements.ui.chat.AgentWorkQueue
```

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:component-agent-work-queue"
```

## Agent trace

Expand one step and inspect its result without losing your place.

![Agent trace](../assets/components/agent-trace.webp){ loading=lazy width="400" }

| | |
|---|---|
| API | `AgentTrace { TraceStep(title, status) }` |
| AI Elements | `Trace` |
| Artifact | `ai-elements-ui` |
| Reference | [AgentTrace](../api/ai-elements-ui/dev.ai.elements.ui.chat/-agent-trace.html) |

Use the source build. Steps can have a leading icon, independent action and expandable detail. Use stable keys for steps that can be reordered.

```kotlin
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.ui.chat.AgentTrace
import dev.ai.elements.ui.chat.TraceStep
```

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:component-agent-trace"
```

## Plan

The agent's plan and the step it is on.

![Plan](../assets/components/plan.webp){ loading=lazy width="400" }

| | |
|---|---|
| API | `Plan(title, description, steps)` |
| AI Elements | `Plan` |
| Artifact | `ai-elements-ui` |
| Reference | [Plan](../api/ai-elements-ui/dev.ai.elements.ui.chat/-plan.html) |

The caller owns step progress. Use COMPLETE/ACTIVE/PENDING; rendering a plan does not schedule or execute tasks.

```kotlin
import androidx.compose.runtime.Composable
import dev.ai.elements.ui.chat.Plan
import dev.ai.elements.ui.chat.StepStatus
import dev.ai.elements.ui.chat.WorkflowStep
```

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:component-plan"
```

## Task

A task and the files it touched.

![Task](../assets/components/task.webp){ loading=lazy width="400" }

| | |
|---|---|
| API | `Task(title, steps)` |
| AI Elements | `Task` |
| Artifact | `ai-elements-ui` |
| Reference | [Task](../api/ai-elements-ui/dev.ai.elements.ui.chat/-task.html) |

items describe task progress and badges; the component does not change files.

```kotlin
import androidx.compose.runtime.Composable
import dev.ai.elements.ui.chat.Task
import dev.ai.elements.ui.chat.WorkflowStep
```

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:component-task"
```

## Chain of thought

The steps of the agent's reasoning, with their sources.

![Chain of thought](../assets/components/chain-of-thought.webp){ loading=lazy width="400" }

| | |
|---|---|
| API | `ChainOfThought(steps)` |
| AI Elements | `ChainOfThought` |
| Artifact | `ai-elements-ui` |
| Reference | [ChainOfThought](../api/ai-elements-ui/dev.ai.elements.ui.chat/-chain-of-thought.html) |

Render available step summaries and sources. This component does not request or reveal reasoning from the model.

```kotlin
import androidx.compose.runtime.Composable
import dev.ai.elements.ui.chat.ChainOfThought
import dev.ai.elements.ui.chat.StepStatus
import dev.ai.elements.ui.chat.WorkflowStep
```

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:component-chain-of-thought"
```

## Data parts (data-plan, data-task)

Custom data parts: known names render as elements, others as data.

![Data parts (data-plan, data-task)](../assets/components/data-parts.webp){ loading=lazy width="400" }

| | |
|---|---|
| API | `DataPartView(part)` |
| Artifact | `ai-elements-ui` |
| Reference | [DataPartView](../api/ai-elements-ui/dev.ai.elements.ui.chat/-data-part-view.html) |

Known plan/task shapes render as elements; custom names can be registered in AiElementsRenderers.data. Unknown data remains visible as structured data.

```kotlin
import androidx.compose.runtime.Composable
import dev.ai.elements.core.model.DataPart
import dev.ai.elements.ui.chat.DataPartView
```

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:component-data-parts"
```
