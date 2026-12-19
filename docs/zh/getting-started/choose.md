# 选择接入方式

先确定谁负责执行任务，再选择需要的界面。[安装说明](installation.md) 列出了 Maven 模块、最低 Android 版本和源码构建方式。

| 应用要做什么 | 最小组合 | 第一次验证 |
|---|---|---|
| 接入已有后端或只用 Compose 组件 | `ai-elements-ui`，按协议选适配器 | [纯客户端](pure-client.md)连上参考服务后发送 `plan`，查看计划卡片 |
| 在应用里调用模型和工具 | `ai-elements-ui` + `harness-core`，按需添加能力 | [应用内 Agent](in-app-agent.md)在设备上执行规划或读取工作区文件 |
| 把工作交给独立任务，主对话继续接收问题 | `ai-elements-ui` + `harness-runtime` | [个人助理](../guides/personal-agent.md)离线发起保存笔记的任务，在等待审批时继续聊天 |
| 同一会话在传统应用内 Harness 与个人助理间实时切换 | `ai-elements-ui` + `harness-runtime` | 在 [`samples/personal-agent`](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/samples/personal-agent) 中通过 `TaskRouter.conversationBackend` 切换 **Inline** / **Background** / **Auto** |

如果你已有执行引擎，可以把它的任务映射为 `AgentTaskView`，用 `ai-elements-ui` 渲染任务列表和收件箱。模型、工具、存储及运行策略继续由应用管理。如需在不重建 `ChatController` 的情况下让同一会话在传统 `AgentHarness`、即时后台派单和自动路由间切换，见[共存切换](../guides/personal-agent.md#coexistence-switching)。

## 1. 如何连接执行端？

| 场景 | 添加模块 | 接入点 | 说明 |
|---|---|---|---|
| 应用已有消息或工具状态 | `ai-elements-ui` | 单个组件或自定义 `ChatBackend` | [自定义后端](../guides/custom-backend.md) |
| Vercel AI SDK 或 Pydantic AI 的 `VercelAIAdapter` | `ai-elements-ui`、`ai-elements-core` | `UiMessageStreamBackend` | [AI SDK](../protocols/ai-sdk.md) |
| AG-UI 服务 | `ai-elements-ui`、`ai-elements-core` | `AgUiBackend` | [AG-UI](../protocols/ag-ui.md) |
| 使用 ACP 的编码 Agent | `ai-elements-ui`、`ai-elements-acp` | `AcpBackend` | [ACP](../protocols/acp.md) |
| 发布 Agent Card 的远程 Agent | `ai-elements-ui`、`ai-elements-a2a` | `A2aBackend`，也提供 `A2aTaskBackend` | [A2A](../protocols/a2a.md) |

设备端通过 `ai-elements-core` 接入 [MCP](../protocols/mcp.md) 工具。应用内 Harness 已传递引入该模块。服务端也可以自行连接 MCP。

## 2. 需要多少 UI？

| 层次 | 使用 | 自己控制 |
|---|---|---|
| 完整聊天 | `Chat(controller)` | 主题 |
| 个人助理入口 | `PersonalAgentChat` | 任务归属、派单、详情导航和已读状态 |
| 自己的页面 | `Conversation` + `PromptInput`，需要 Agent 电脑时加 `AgentComputerScaffold` | 布局、app bar、输入和状态位置 |
| 定制部分渲染 | `LocalAiElementsRenderers`，按工具或数据 part 名称选择 | 指定工具或数据 part 外观 |
| 单个组件 | `ToolCall`、`Terminal`、`CodeBlock`、`Plan`、`AgentComputerPanel` 等 | 其余全部 |

参见 [纯客户端快速开始](pure-client.md#in-a-viewmodel) 和 [自定义](../guides/customizing.md)。

## 3. 操作电脑的 Agent（Manus 风格）

浏览、运行命令或编辑文件的回复有实时预览卡片和 Agent 电脑面板，见 [步骤与回放](../guides/steps-and-replay.md)。

| 接入 | 步骤分类（terminal、diff、browser 等） | 截图 | 回放 |
|---|---|---|---|
| AI SDK | 按名称映射 Harness 文件和 shell 工具，其他为普通步骤 | 工具输出后的 `file` part | 保存的消息 |
| AG-UI | 按名称映射 Harness 文件和 shell 工具 | 工具结果中的 media part | `AgUiBackend(eventLog = …)` 保存的事件日志，可逐事件回放 |
| ACP | Agent 的 `kind` 和 `locations` | image content | 使用 `session/load` 和 `AcpBackend.replayOf` 读取 Agent 自己的记录 |
| A2A | — | image part | 保存的消息 |
| 应用内 Agent | 每个工具通过 `categoryFor` 声明 | `ToolCallContext.file`；浏览器每次页面变化附带一张 | 保存的消息 |

Terminal 保留颜色、进度条和链接，支持 ECMA-48 / xterm 转义、`\r` 重绘和 OSC 8 链接。

### 手机、平板和折叠屏

- 电脑面板按聊天容器宽度适配：至少 720 dp 时为侧栏，较窄时为 bottom sheet；适用于平板、展开的折叠屏、横屏手机及 list–detail 布局。使用 Material 3 `ListDetailPaneScaffold` 时可放在 extra pane，平板上在聊天右侧替换历史列表，见 [详情](../guides/steps-and-replay.md#the-agents-computer)。
- 长内容保持流畅：步骤最多显示 100 000 字符；Terminal 保留 1 000 行 scrollback 并提示省略行数；长行横向滚动，标题与路径用省略号缩短。
- 长运行可导航：步骤为 lazy list；时间轴在最多 20 步时逐步标记，更多步骤连续 scrub；截图为 lazy row。

### 通知

应用可选用 `ai-elements-notifications` 在聊天页外显示进度。宿主负责启动服务、请求权限和决定提醒时机。见[运行通知](../guides/notifications.md)。

## 4. 保存、压缩、回放和重连 { #4-storing-compacting-replaying-and-reconnecting }

库提供标准机制，应用决定保存位置、压缩时间和保留策略。Demo 展示一种策略。

| 事项 | 标准 | 库能力 | 应用决定 |
|---|---|---|---|
| 保存会话 | AI SDK `UIMessage[]`；AG-UI messages | `Message` 可序列化，store 自行实现 | 保存位置与期限；Demo 使用文件 |
| 保存 AG-UI 运行 | AG-UI serialization，append-only event log | `AgUiEventLog`（`Files`、`InMemory` 或自定义）、`AgUiBackend(eventLog = …)`、`delete` | 日志位置与期限；Demo 删除会话时一并删除日志 |
| 压缩日志 | AG-UI `compactEvents` | 从参考实现移植的 `AgUiEventLog.compact` | 何时压缩，例如归档时。压缩会将运行状态重排到末尾，仍需逐事件回放时不要压缩 |
| 回放运行 | AG-UI event log；ACP `session/load` | `AgUiEventLog.replayOf`、`AcpBackend.replayOf`、`Chat(replay = …)` | 哪些回复提供回放 |
| 取回保留的响应 | AI SDK 7 WebSocket | `UiMessageStreamBackend.resume(chatId)` | 服务端需保留响应。将回放内容写入新的助手消息。普通 HTTP 断流后点重试会重新请求。 |
| 接续独立任务 | A2A | `A2aTaskBackend`、`TaskRuntime.reconnect` | 保留原端点、任务和上下文标识。接续前核对远端回执。 |

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:replay"
```
