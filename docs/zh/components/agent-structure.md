# Agent 执行结构

计划、任务、步骤摘要与结构化数据。

## 任务队列 { #agent-work-queue }

按运行状态分组查看待处理和已结束的任务。

![任务队列](../../assets/components/agent-work-queue.webp){ loading=lazy width="400" }

| | |
|---|---|
| API | `AgentWorkQueue(tasks, onOpen)` |
| AI Elements | `Queue` |
| 依赖模块 | `ai-elements-ui` |
| API 文档 | [AgentWorkQueue](/ai-elements-kotlin/api/ai-elements-ui/dev.ai.elements.ui.chat/-agent-work-queue.html) |

0.5.0 起可用。打开条目时核对会话、任务和运行 ID。尚未发出的聊天消息使用 Queue。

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

## 执行轨迹 { #agent-trace }

展开单个步骤的详情，保留其他步骤的状态。

![执行轨迹](../../assets/components/agent-trace.webp){ loading=lazy width="400" }

| | |
|---|---|
| API | `AgentTrace { TraceStep(title, status) }` |
| AI Elements | `Trace` |
| 依赖模块 | `ai-elements-ui` |
| API 文档 | [AgentTrace](/ai-elements-kotlin/api/ai-elements-ui/dev.ai.elements.ui.chat/-agent-trace.html) |

0.5.0 起可用。每一步都能提供图标、独立操作与可展开内容。可能重排的步骤需要稳定的键。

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

## 任务计划 { #plan }

展示 Agent 的计划与当前步骤。

![任务计划](../../assets/components/plan.webp){ loading=lazy width="400" }

| | |
|---|---|
| API | `Plan(title, description, steps)` |
| AI Elements | `Plan` |
| 依赖模块 | `ai-elements-ui` |
| API 文档 | [Plan](/ai-elements-kotlin/api/ai-elements-ui/dev.ai.elements.ui.chat/-plan.html) |

进度由调用方维护，状态为 COMPLETE、ACTIVE、PENDING。展示计划不等于安排或执行任务。

```kotlin
import androidx.compose.runtime.Composable
import dev.ai.elements.ui.chat.Plan
import dev.ai.elements.ui.chat.StepStatus
import dev.ai.elements.ui.chat.WorkflowStep
```

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:component-plan"
```

## 任务条目 { #task }

展示任务步骤及涉及的文件。

![任务条目](../../assets/components/task.webp){ loading=lazy width="400" }

| | |
|---|---|
| API | `Task(title, steps)` |
| AI Elements | `Task` |
| 依赖模块 | `ai-elements-ui` |
| API 文档 | [Task](/ai-elements-kotlin/api/ai-elements-ui/dev.ai.elements.ui.chat/-task.html) |

items 描述任务进展和文件标记；该组件不会修改文件。

```kotlin
import androidx.compose.runtime.Composable
import dev.ai.elements.ui.chat.Task
import dev.ai.elements.ui.chat.WorkflowStep
```

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:component-task"
```

## 推理步骤 { #chain-of-thought }

展示步骤摘要及其来源。

![推理步骤](../../assets/components/chain-of-thought.webp){ loading=lazy width="400" }

| | |
|---|---|
| API | `ChainOfThought(steps)` |
| AI Elements | `ChainOfThought` |
| 依赖模块 | `ai-elements-ui` |
| API 文档 | [ChainOfThought](/ai-elements-kotlin/api/ai-elements-ui/dev.ai.elements.ui.chat/-chain-of-thought.html) |

只展示实际提供的步骤与来源。组件本身不会请求或提取模型未返回的推理过程。

```kotlin
import androidx.compose.runtime.Composable
import dev.ai.elements.ui.chat.ChainOfThought
import dev.ai.elements.ui.chat.StepStatus
import dev.ai.elements.ui.chat.WorkflowStep
```

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:component-chain-of-thought"
```

## 结构化数据片段 { #data-parts-data-plan-data-task }

把已知计划、任务或自定义数据渲染到对话中。

![结构化数据片段](../../assets/components/data-parts.webp){ loading=lazy width="400" }

| | |
|---|---|
| API | `DataPartView(part)` |
| 依赖模块 | `ai-elements-ui` |
| API 文档 | [DataPartView](/ai-elements-kotlin/api/ai-elements-ui/dev.ai.elements.ui.chat/-data-part-view.html) |

已知 plan/task 结构会使用对应组件。自定义名称可注册到 AiElementsRenderers.data；未知结构仍会以数据视图显示。

```kotlin
import androidx.compose.runtime.Composable
import dev.ai.elements.core.model.DataPart
import dev.ai.elements.ui.chat.DataPartView
```

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:component-data-parts"
```

[Read this page in English](/ai-elements-kotlin/components/agent-structure/)
