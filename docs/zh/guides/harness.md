# 应用内 Agent

`harness-core` 的 `AgentHarness` 在设备上运行 Agent：模型绑定与能力（说明和工具）组合为 `ChatBackend`。能力与 [Pydantic AI Harness](https://github.com/pydantic/pydantic-ai-harness) 的工具名、参数和行为一致，因此设备端和服务端呈现一致。

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:in-app-agent"
```

## 能力

| 能力 | 模块 | 工具 |
|---|---|---|
| `FileSystem` | `harness-filesystem` | `read_file`、`write_file`、`edit_file`、`list_directory`、`search_files`、`find_files`、`create_directory`、`file_info` |
| `Shell` + `AlpineSandbox` | `harness-shell`、`harness-sandbox-proot` | `run_command`、`start_command`、`check_command`、`stop_command` |
| `Memory` | `harness-memory` | `write_memory`、`read_memory`、`delete_memory`、`search_memory` |
| `Planning` | `harness-planning` | `write_plan`、`read_plan`、`add_task`、`update_task_status(es)`、`remove_task` |
| `WebBrowser` | `harness-browser` | `navigate`、`snapshot`、`click`、`type_text`、`get_text`、`screenshot` 等 |
| `DeviceTools` | `harness-device` | 设备信息、剪贴板、日历、联系人、定位、闹钟、通知 |
| `Speech` | `harness-speech` | `speak`、`stop_speaking` |
| `Scheduler` | `harness-scheduler` | `schedule_task`、`list_scheduled_tasks`、`cancel_scheduled_task` |
| `Skills` | `ai-elements-core` | `load_capability` |
| `AskUser` | `ai-elements-core` | `ask_user_question` |
| `McpToolset` | `ai-elements-core` | 用户 MCP 服务器的工具 |

`Capability` 是说明与工具的组合。可实现此接口提供自己的能力，或直接传入 `AgentTool`。

## 子 Agent

- `localSubAgents` 有独立说明，可选不同模型。模型使用 `delegate_task(agent_name, task)` 委派，名单作为静态 instruction。
- `remoteSubAgents` 是现成的远程 Agent，例如 [A2A 子 Agent](../protocols/a2a.md#as-a-sub-agent)。

委派显示为包含嵌套运行的 `Subagent` 卡片。

## 技能

[Agent Skills](https://agentskills.io) 是含 `SKILL.md` 的文件夹（YAML frontmatter 与说明）。`Skills` 在 instruction 中列出技能，模型通过 `load_capability(id)` 加载，返回 `# Skill: <name>` 与正文。可从 assets、文件或 `.zip` 加载；Demo 打包仓库 `skills/`。

## 文件与文件夹

`FileSystem` 操作应用工作区及用户通过 Storage Access Framework 分享的 `SharedFolders`，挂载到 `/mnt/<name>`。写操作请求审批。

## 浏览器 { #the-browser }

`WebBrowser` 在离屏 `WebView` 中提供与 Pydantic AI Harness browser 相同的工具：`navigate`、`snapshot`（交互元素带 `aria-ref`）、`click`、`type_text`、`press_key`、`select_option`、`hover`、`wait_for`、`get_text`、`scroll`、`go_back`、`go_forward`、`screenshot`。只加载 `http(s)` 页面。

默认 `BrowserViewport.Desktop` 为 1280 × 720 CSS 像素，与 Playwright / Harness 默认 viewport 一致，以便 Agent 获取完整桌面布局。使用当前 WebView 版本的 Chrome 桌面 user agent，类似 Chrome 的 Desktop site。需要手机布局时传入 `BrowserViewport.Mobile`。

截图采用 CSS 像素，因此模型从图中读取的 `x,y` 对应 `click("x,y")`。步骤视图可在手机上全屏缩放截图。

截图有两条路径：

- **模型**：`screenshot(full_page?)` 返回 viewport 或整页 PNG；`screenshotOnNavigate = true` 为每次 `navigate` 添加截图。遵循 Harness 契约：文本为 `Screenshot captured. URL: …`，图片通过 Pydantic AI `ToolReturn.content` 发送。设备端循环在工具结果后以用户消息发送图片，适用于各模型 API。超过 5 MB 的图片返回简短错误。
- **用户**：默认 `screenshots = true`，每次改变页面的调用附带较小的 viewport JPEG，供 Agent 电脑视图显示，并勾勒操作元素；这些图片不发给模型。

自定义工具通过 `ToolCallContext.current()?.content(mediaType, url)` 向模型返回图片。

Demo 离线 Agent 提供 scripted browser-use：点击 **Browse a web page**，打开页面、`snapshot`、跟随链接并 `screenshot`，每步显示在 Agent 电脑视图。

## Linux 沙箱

`AlpineSandbox` 用 PRoot 运行 Alpine Linux，工作区位于 `/workspace`，可用 `apk add` 安装包并运行代码。约 4 MB 的 root filesystem 固定版本、校验 checksum，首次使用时下载。应用需解压原生库（`jniLibs.useLegacyPackaging = true`）。

## 定时运行

`harness-scheduler` 提供 WorkManager 调度和三个计划工具，Android 最低版本为 API 26。只接入定时能力的应用可在 `Application` 实现 `ScheduledAgentHost`，由 Worker 调用 `runHeadless` 并发送结果通知。这个模块只依赖核心 Harness 和 WorkManager。

要让定时任务使用现有的任务中心，添加可选模块 `io.github.junelegency.harness:harness-scheduler-runtime`。它引入调度器和 `harness-runtime`，并提供 `ScheduledRoute` 和 `TaskMonitor`。在 `Application` 实现 `ScheduledTaskRuntimeHost`，用 `scheduledRoute(task)` 返回 `ScheduledRoute(runtime, conversationId, agent)`。自有执行器可直接实现基础模块的 `ScheduledAgentRoute`。没有固定路由的计划可返回 `null`，继续使用无界面执行。

向前台助理提供 `scheduler.forConversation(conversationId, agent)`，由宿主绑定原对话和执行目标。创建或取消计划时需要用户批准。此工具集只能列出和取消相同绑定的计划。执行时通过 `scheduler.destination(task.id)` 恢复绑定。绑定缺失或不匹配时，已绑定的计划会拒绝派发。无人值守的执行器应拒绝需要审批的工具，并移除创建新计划的能力。

Worker 在派发前保存时间窗口。跨周期重试仍使用原触发 ID，请保留任务记录直到重试结束。宿主负责交付，Worker 记录计划的最近结果。取消计划会停止后续调度，并请求停止本次运行。

### 变化时触发任务 { #react-to-a-change }

每个应用私有文件只创建一个 `TaskMonitor(file, runtime)`。用户同意后，通过 `add` 保存对话、执行目标、任务说明和宿主定义的 `condition` 标识。应用监听事件，在本地计算条件，把稳定递增序号、不含敏感信息的特征值和匹配结果传给 `observe(id, sequence, value, matches)`。首次匹配、匹配值变化或条件重新成立时才会派单。重复和乱序事件会跳过。

`watches()` 返回最近检查和触发时间。`edit` 可修改任务说明、条件、截止时间和首次匹配后停止的设置，并保留所属对话、执行目标和上次序号。`setEnabled(id, false)` 可暂停规则，`remove(id)` 可删除规则。`expiresAtMs` 为 Unix 毫秒时间戳。到期后新的检查不能派单，使用 `stopAfterMatch = true` 也可让规则触发一次后自动停用。已派出的任务可在任务中心单独停止。

### 结果投递和免打扰 { #delivery-and-quiet-hours }

`TaskOutbox` 将每次执行的渠道回执保存在单独的应用私有文件。每个文件只用一个实例。把要投递的渠道交给 `enqueue`，调用 `flush` 尝试发送到期项目。确认发送成功后返回 `true`。失败项目保留到下次尝试，聊天附件逐个确认。宿主在交付前用 `TaskDelivery.matches` 核对当前任务，用 `key` 去重，并保留引用的文件，直到交付完成或主动清理。进程可能在接收方处理完毕、回执写入前退出。

Demo 的**本机智能体**设置和**任务中心**都提供**主动服务**入口。可选择收件箱、原对话汇报、完成通知或待处理通知。清空选择后，任务中心仍保留记录。免打扰按本地时间推迟系统通知，聊天和收件箱仍可更新。宿主使用 `rescheduleAlerts` 调整未送达的提醒，安排 WorkManager 在免打扰结束后唤醒。返回应用或重新授予通知权限也会触发核对。`重试投递` 只重试尚未完成的交付。Android 可能推迟后台工作。

用本机模型或离线演示在**主动服务 → 添加条件**中选择接通电源、使用电池或未接电源且电量不超过 20%。若条件已满足，保存后可立即派单。规则可选 24 小时、7 天或无截止时间。进程运行时接收电池状态广播，WorkManager 每隔至少 15 分钟补查当前状态。两次采样之间的短暂变化可能会错过。

## 在 Demo 中体验任务控制 { #try-the-task-controls-in-the-demo }

打开顶栏的**聊天模式与任务**，三组设置可独立选择。

- 默认**经典对话**。选择**个人助理**后可在输入框旁点**交给后台**。两种模式都能打开**任务中心**查看结果和待审批事项。
- **单会话**会固定当前对话，重新打开应用时也沿用它。切回**多会话**可恢复访问历史记录。其他对话里的后台任务仍会继续执行。
- 默认**在对话中执行**。选择**在后台执行**后，发送文字会直接派单。**由助理决定**启用应用内 Agent 的自动路由。A2A 支持手动派单。附件、ACP、AG-UI 和 AI SDK 服务端对话沿用原来的聊天路径。

选用离线 Agent 和**由助理决定**，发送 `等待：写一份长报告`，接着点**转到后台**或直接追问。发送 `后台：复制到剪贴板` 可体验审批。打开任务即可查看工具、补充下一轮要求或停止任务。

## 模型绑定

模型为 `ModelBinding`。内置循环使用 `ProviderProfile.model(apiKey = …)`，或通过 `ai-elements-koog` 在 JetBrains Koog 上运行循环，见 [模型 API](../protocols/model-apis.md)。
