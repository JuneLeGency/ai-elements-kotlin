# 架构

[三种接入方式](../getting-started/choose.md)共用消息模型。仅展示 UI 时，由应用提供数据。需要在设备上调用工具时，加入 Harness。需要跨页面跟进任务时，再由应用提供长期运行的宿主和存储。

## 模块依赖 { #artifacts }

箭头从使用方指向依赖。图中展示主要模块，任务运行时和调度桥接来自[0.7.0 BOM](../getting-started/installation.md)。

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

[联网搜索](../guides/harness.md#web-search)独立于 UI 和任务运行时。由应用在派单时绑定允许使用的配置，在工具执行前[复核授权](../guides/personal-agent.md)。

- **展示层**。`ai-elements-ui` 依赖 `ai-elements-chat`。应用可以直接把自己的任务投影为 `AgentTaskView`，传给 `AgentTaskCard` 或 `AgentInbox`。
- **传统 Agent**。`harness-core` 用 `AgentHarness` 组合模型及能力。`harness-scheduler` 调度 Agent 提示词。普通后台检查可以单独使用 `ai-elements-scheduler`。
- **个人助理**。`harness-runtime` 提供独立任务、路由、存储和交付。`harness-scheduler-runtime` 把定时任务和条件订阅接入同一个运行时。

### Maven 分层与发布校验 { #maven-layers }

Gradle 的 `:harness:*` 是工程路径。发布后使用两个 Maven 组，应用无需继承本仓库的父 POM。主 BOM 只约束版本，导入它不会安装所有库。独立调度 BOM 只约束普通调度、Agent 调度和运行时桥接三个模块。

| 发布模块 | 直接依赖的本项目模块 | 说明 |
|---|---|---|
| `ai-elements-chat` | 无 | 中立消息、控制器、事件 |
| `ai-elements-ui`、`ai-elements-core` | 分别依赖 `ai-elements-chat` | UI 只渲染中立模型，core 提供传输和模型客户端 |
| `harness-core` | `ai-elements-core` | 普通 Agent 的组装入口 |
| `harness-web-search`、`harness-web-fetch`、`harness-knowledge`、`harness-runtime` | 分别依赖 `harness-core` | 四个同级可选模块。jsoup 只在网页读取的运行类路径中出现 |
| `harness-scheduler-runtime` | `harness-scheduler` 和 `harness-runtime` | 只有需要把定时任务接入个人助理时才选这个桥 |

[依赖检查](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/tools/check-artifact-layers.py)核对两个组的坐标、直接依赖、作用域与 BOM。[独立消费工程](https://github.com/JuneLeGency/ai-elements-kotlin/tree/main/samples/published-consumer)同时比较 Debug 和 Release 的编译、运行类路径。

## 聊天轮次 { #chat-turns }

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

每个 `ChatController` 管理一条对话。它把后端事件归并成消息、发布 `ChatState`，并管理排队消息、回复版本和对话检查点。控制器遵循单线程约定，通常用 `viewModelScope`。常规 `SubAgents` 会等到被委托方给出最终回答。

## 独立任务 { #independent-tasks }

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

`TaskRuntime` 在应用传入的作用域内执行。`conversationId` 确定来源，`taskId` 标识委托，每次重试或追加轮次都有新的 `runId`。展示时调用 `AgentTask.asView()`。审批还要核对请求 ID，避免旧卡片作用于新轮次。

`TaskRouter` 可以结束主会话的等待，保留工作任务。父会话成功交付答案后，后台渠道据此跳过重复汇报。应用用 `TaskOutbox` 管理交付回执，并用 `LocalConversationReports` 把摘要插入聊天时间线。任务记录保存在宿主的 `TaskStore`，Android 运行时长和通知权限由应用管理。详见[个人助理指南](../guides/personal-agent.md)。

## UI 与协议无关 { #ui-elements-are-protocol-independent }

UI 只读取进程内模型。工具类别和来源由上游声明或由协议适配器映射到 `ToolPart.kind`、`ToolPart.source` 等字段。共享状态使用 `DataPart.STATE`。自定义渲染可通过 `LocalAiElementsRenderers` 注册。新增协议时在 core 或独立模块实现 `ChatBackend`，并用现有组件展示其输出。

## 包与模块 { #packages-and-artifacts }

`dev.ai.elements.core.chat` 和 `dev.ai.elements.core.model` 由 `ai-elements-chat` 提供。`ai-elements-core` 包含协议客户端、模型适配器、Agent 工具、MCP、技能和认证。`dev.ai.elements.harness.runtime` 由 `harness-runtime` 提供。依赖边界通过 `LayeringTest` 以及[独立消费工程](https://github.com/JuneLeGency/ai-elements-kotlin/tree/main/samples/published-consumer)的 `checkLayers` 验证。
