# AI Elements 前端交互对照

2026-12-12 按 shadcn/ui 当前列出的 **21 个 AI Elements 模式**核对 Android 源码。每行对应一个用户操作。Web 的基础组件、旧目录中的独立组件和 Android 图册的不同演示场景各有统计口径。[官方模式目录与迁移表](https://ui.shadcn.com/docs/ai-elements) · [2026 年 10 月上游更新](https://ui.shadcn.com/docs/changelog/2026-10-ai-elements)

**版本边界**　下文的 `AgentWorkQueue`、`AgentTrace`、`TraceStep` 和 `CodeBlockOptions` 及配套重载属于当前源码。已发布的 Kotlin 0.4.3 仍可使用原来的 `Queue`、`CodeBlock` 等入口。查阅上游时，Vercel 仓库的 `ai-elements@1.9.1` 是 Web 版本号。[Vercel 2026-10-14 发布记录](https://github.com/vercel/ai-elements/releases/tag/ai-elements%401.9.1) · [本项目变更记录](../CHANGELOG.md)

## 聊天与输入 · 6 项

| 上游模式 | Kotlin 公开入口 | Android 交互与边界 |
| --- | --- | --- |
| Chat | `Chat`、`Conversation`、`rememberStickToBottomState` | 完整聊天页和独立消息列表均可接入。流式输出期间上翻可暂停跟随，点击回到底部后继续。 |
| Message | `MessageItem`、`UserMessage`、`AssistantMessage`、`BranchSelector` | 消息按角色和内容块渲染。重新生成、版本选择等操作由宿主接入。 |
| Prompt Input | `PromptInput` | 支持附件、提交、停止和排队。图片选择、语音入口和额外工具栏由调用方提供。 |
| Suggestion | `Suggestions`、`ChatEmptyState` | 建议可换行排列，点击后交给宿主填入输入框或发送。 |
| Model Selector | `ModelSelector`、`ReasoningEffortSelector` | 模型和推理强度分开选择。宿主提供当前模型支持的选项，并负责请求参数映射。 |
| Checkpoint | `Checkpoint`、`ChatController.restoreCheckpoint` | 用户确认后回到指定消息。已写入的文件或提交到外部服务的操作仍需单独核对。 |

从[纯前端示例](../samples/pure-client/)查看后端接入，或从[仅 UI 的独立消费者](../samples/published-consumer/ui-only/src/main/kotlin/MainActivity.kt)查看如何用自己的数据构造组件。

## 用量、推理与来源 · 4 项

| 上游模式 | Kotlin 公开入口 | Android 交互与边界 |
| --- | --- | --- |
| Context | `ContextUsage`、`Usage` | 展示输入、输出和总词元数。传入 `contextWindow` 后可显示占用比例。分母与用量口径由宿主核实。 |
| Reasoning | `Reasoning`、`ReasoningPart` | 展开查看后端提供的推理内容和耗时，数据范围取决于后端。 |
| Sources | `Sources`、`SourcePart` | 来源以横向可滚动的链接展示，由系统或应用的链接处理器打开。 |
| Inline Citation | `InlineCitation`、`CitationSheet` | 手机端点按引用后打开底部面板，再选择具体来源。 |

来源数据和引用交互的接入见[内容组件图册](../docs/components/content.md)。

## Agent 执行与用户决策 · 7 项

| 上游模式 | Kotlin 公开入口 | Android 交互与边界 |
| --- | --- | --- |
| Chain of Thought | `ChainOfThought`、`WorkflowStep` | 展开整组步骤，查看状态、说明和标签。每一步需要自定义交互时，可改用下方的 `TraceStep`。 |
| Plan | `Plan`、`WorkflowStep` | 显示计划、进度和流式更新。实际执行由 Agent 或任务宿主管理。 |
| Queue | `AgentWorkQueue`、`AgentTaskView` | **源码新增。** 分组查看待处理工作和已结束的运行。失败、取消、中断分别标记。点击回调携带来源会话、任务和运行身份。原 `Queue` 专门处理尚未发出的聊天消息。 |
| Task | `Task`、`WorkflowStep` | 折叠展示一件工作的步骤和关联文件标签。持续运行的任务可另用 `AgentTaskCard` 和 `AgentTaskDetail`。 |
| Tool | `ToolCall`、`ToolPartView` | 显示参数、临时输出、终态和错误。工具的实际调用、权限与取消由执行层控制。 |
| Confirmation | `Confirmation`、`ToolDecision` | 支持批准、拒绝，以及后端允许时的参数编辑和拒绝理由。决定需要绑定当前待处理请求。 |
| Subagent | `Subagent`、`ToolPartView` | 在父消息中查看子 Agent 的进度、工具调用和结果。独立后台委派可接入可选的 `TaskRouter` 和 `TaskRuntime`。 |

[应用内 Agent 示例](../samples/in-app-agent/)展示单轮工具循环。[个人助理示例](../samples/personal-agent/)展示独立派单、审批和定向追问。仅需列出已有任务时，用自己的执行器生成 `AgentTaskView` 即可。[上游 Queue 语义](https://ui.shadcn.com/docs/ai-elements/base/queue) · [Android 工作队列](../ai-elements-ui/src/main/kotlin/dev/ai/elements/ui/chat/AgentWorkQueue.kt)

## 开发工具 · 4 项

| 上游模式 | Kotlin 公开入口 | Android 交互与边界 |
| --- | --- | --- |
| File Tree | `FileTree`、`FileNode` | 支持展开、路径选择和变更标记。宿主提供文件树及选中后的动作。 |
| Stack Trace | `StackTrace` | 解析异常文本、突出应用栈帧、折叠库帧并复制原文。解析采用常见帧格式。 |
| Terminal | `Terminal`、`TerminalStatus` | 展示流式输出、ANSI 样式和退出码。运行命令需要另接执行器。 |
| Test Results | `TestResults`、`TestSuiteResult`、`TestCaseResult` | 展开套件，检查耗时和失败信息。测试运行器负责提供结果。 |

## 两个可复用的基础组件

- **Trace**　源码新增 `AgentTrace` 和 `TraceStep`。每行可独立展开，可替换前导图标、详情正文和操作。操作按钮与展开控件分开，适合在同一列表中查看步骤并打开文件。动态重排时，宿主用稳定的步骤 ID 设置 Compose `key`。[上游 Trace](https://ui.shadcn.com/docs/components/base/trace) · [Android 实现](../ai-elements-ui/src/main/kotlin/dev/ai/elements/ui/chat/AgentTrace.kt)
- **Code Block**　源码新增带 `CodeBlockOptions` 的 `CodeBlock` 重载。支持标题、操作、换行、紧凑模式、起始行号、高亮及增删行。标记范围从输入文本第 1 行开始计算，`startLine` 只改变显示编号。宿主提供差异范围，复制保留原文。[上游 Code Block](https://ui.shadcn.com/docs/components/base/code-block) · [选项定义](../ai-elements-ui/src/main/kotlin/dev/ai/elements/ui/markdown/CodeBlockOptions.kt)

在 [DocsSamples.kt](../demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt) 中搜索 `WorkQueueExample`、`TraceExample` 和 `CodeReviewExample`，可查看三个公开入口的调用方式。

## 下次复核

1. 查看官方模式目录和迁移表，再检查基础组件更新。旧版 Vercel 的 `Question` 对应新版 Questionnaire，Android 可从 `Question` 和 `InputRequestCard` 核对选项、自由填写和取消。[旧版新增提交](https://github.com/vercel/ai-elements/commit/6a9d5b1822ffb10bba4bd97175f01edd7d8651cd) · [上游更新日志](https://ui.shadcn.com/docs/changelog)
2. 针对每个变化，分别核实公开 API、宿主回调和可操作示例。优先复查同名但行为不同的组件，例如两类队列，以及手机上需要改成点按、底部面板的交互。
3. 核实版本时对照 [UI API 基线](../ai-elements-ui/api/ai-elements-ui.api)、[图册登记](../demo/src/main/kotlin/dev/ai/elements/demo/ui/GalleryCatalog.kt)和[独立消费者](../samples/published-consumer/)。把源码、发布产物和设备上的验证范围分别记录在[升级账本](upgrade-2026-12.md)。
