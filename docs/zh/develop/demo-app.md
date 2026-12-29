# Demo 应用

Demo 把 Compose 组件、本地工具和离线脚本模型组合成完整的 Android 助手。连接一台设备或启动一个模拟器，在仓库根目录运行以下命令安装应用。

```bash
./gradlew :demo:installDebug
```

## 首次对话 { #first-chat }

开发版首屏默认使用脚本示例。点「连接模型」处理自己的任务。选择缺少密钥的官方云端预设会打开配置页，取消后保留原连接和草稿。修改地址或凭证后需重新测试，成功列出模型不代表对话或工具调用一定可用。

自建服务可使用免密地址。标记「模拟器」的预设默认指向模拟器宿主地址。在发送前核对实际主机与模型 ID。本地 Demo 允许 HTTP，Release 构建仍使用调试签名。请使用可信测试服务与模拟数据。

## 验证定时任务 { #try-background-work }

1. 打开**设置 → 后台运行检查**，点**30 秒后自测**，返回桌面。稍后回到该页查看实际延迟和进程是否重建。自测不调用模型，关闭通知后也能查看结果。
2. 要运行 Agent 任务，打开**设置 → 本机智能体 → 定时任务**，选择支持工具调用的模型，发送“十分钟后提醒我核对报告”。确认执行内容和时间后批准，再回到**定时任务**查看或取消计划。
3. 重复间隔至少 15 分钟，Android 可能推迟执行。任务未启动时检查后台用电和自启动。任务已执行却未收到提醒时检查通知与免打扰时段。

[选择调度模块](../getting-started/installation.md#background-work)

## 切换组件风格 { #switch-element-styles }

从**设置 → 外观 → 组件样式**选择素雅、花漾、墨线或雾面。想比较某一个组件时，打开**组件**，先筛选类别，再点筛选栏末端的调色板。换风格后仍停在当前场景。深浅色、颜色来源、对比度和字体可独立调整。

[查看同一段对话的四种外观](../guides/element-styles.md) · [任务队列与执行轨迹](../components/agent-structure.md#agent-work-queue) · [带行号的代码审阅](../components/content.md#code-review)

## 在等待审批时继续聊天 { #try-a-task-while-chatting }

1. 保持选中离线演示模型。在顶栏打开**聊天模式与任务**，选择**个人助理**和**在对话中执行**。
2. 输入 `复制到剪贴板`，点**交给后台**。剪贴板工具会请求审批，先让请求保持待处理状态。
3. 在主输入框输入 `What is 12 * 8?`，正常发送。计算结果为 **96**，另一项任务仍在等待。
4. 打开**任务中心**，选择剪贴板任务，核对参数并拒绝写入。重新打开任务查看**执行记录**。

要体验自动委派，选择**由助理决定**。在离线模式下发送 `等待：写一份长报告`，再点**转到后台**或直接追问。详见[模式设置](../guides/harness.md#try-the-task-controls-in-the-demo)和[任务指令](../guides/personal-agent.md#control-a-task-from-the-demo)。

## 其他体验入口 { #what-else-to-try }

- 在**任务中心**打开**主动服务**，可以选择接收方式、设置免打扰时段、添加电源条件。若保存时条件已满足，任务可能立即运行。详见[条件触发](../guides/harness.md#react-to-a-change)。
- 从**聊天模式与任务**选择**执行设备**，打开**任务执行端**。请先配置 A2A 端点。可以选择符合要求的智能体，或点**接续已有任务**，输入原任务 ID 和上下文 ID。详见 [A2A 接续](../protocols/a2a.md)。
- **连接**可以通过 AI SDK、AG-UI、A2A 或 ACP 连接[参考服务](reference-server.md)，也可以配置 OpenAI、Anthropic、Gemini、OpenRouter、Ollama 等模型 API。选择模型 API 时，Agent 循环运行在应用内。
- **设置**管理 MCP 服务与应用、技能、子 Agent、文件、Shell、记忆、计划、浏览器、语音和设备工具。部分工具需要系统授权或首次下载。Shell 使用可选的 Alpine 沙箱。
- **会话**支持搜索、分支、检查点、消息排队、附件和语音输入。打开**组件**可按类别筛选[独立示例](../components/index.md)。

## 文件位置 { #where-things-live }

下表中的路径均相对于 [Demo Kotlin 源码目录](https://github.com/JuneLeGency/ai-elements-kotlin/tree/main/demo/src/main/kotlin/dev/ai/elements/demo)。

| 文件 | 职责 |
| --- | --- |
| `DemoApplication.kt` | 管理应用级协程作用域、任务存储、恢复和定时任务绑定。 |
| `AgentRuntime.kt` / `TaskToolProfile.kt` | 确认模型和执行目标，选择能力，执行资源与预算策略。 |
| `ChatViewModel.kt` / `TaskCommands.kt` | 驱动当前会话，解析用户指令，再次核对用户选中的运行。 |
| `ui/ChatScreen.kt` / `ui/PersonalTasks.kt` | 接入输入框、模式切换、任务中心、审批和追加要求。 |
| `PersonalAutomation.kt` / `PersonalTaskService.kt` | 监听电源变化、安排周期检查、核对后台交付。 |
| `ui/TaskHistory.kt` | 展示历史尝试及原会话中的汇报。 |
| `ui/SettingsScreen.kt` / `ui/GalleryCatalog.kt` | 配置应用，按类别浏览组件。 |
| `samples/DocsSamples.kt` | 参与编译的文档示例代码。 |

想从更小的项目开始，可以在[三个单文件应用](https://github.com/JuneLeGency/ai-elements-kotlin/tree/main/samples)中选择。`pure-client` 连接 AG-UI 服务，`in-app-agent` 连接模型 API，`personal-agent` 使用本地笔记工具和收件箱，可离线运行。
