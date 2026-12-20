# 运行通知与 Live Updates

Agent 可能运行数分钟。用户离开应用后仍应能看到进度，并在回复就绪时收到通知。本库使用 Android 的标准通知能力跟踪运行：

- **运行中**：持续通知跟随运行。Android 16 及以上使用 [Live Update](https://developer.android.com/develop/ui/views/notifications/live-update)，通过 `ProgressStyle` 提升到状态栏 chip 和锁屏（对应 iOS Live Activities / Dynamic Island）。显示当前操作（例如“Running command · ./gradlew test”）、计划进度分段、已用时间、chip 简短文本（“2/5”“Step 3”“Review”）和 **Stop** 操作。较旧 Android 显示相同内容的普通进度通知。
- **等待用户**：显示例如“Waiting for your approval · Save note”，提醒一次，提供 **Review** 打开聊天。审批不在通知中直接回答，用户需先查看调用内容。
- **结束时**：用户不在应用内时，“reply ready” 通知显示回复开头或停止原因。

## 运行进度

`ai-elements-ui` 的 `AgentProgress.of(chatState)` 只读取模型，因此所有协议和设备端 Agent 的行为一致。

| 阶段 | 条件 |
|---|---|
| `THINKING` | 请求已发送或模型正在推理 |
| `WORKING` | 工具调用执行中，`tool` 表示当前步骤 |
| `WRITING` | 回复文本正在流式输出 |
| `NEEDS_APPROVAL` / `NEEDS_INPUT` | 等待审批或用户回答 |
| `DONE` / `FAILED` | 本轮结束或因错误停止 |

`plan` 来自 `plan` 数据 part 或共享状态中的 `plan`（Pydantic AI Harness `Planning`、AG-UI state）；`steps` 统计工具调用，`reply` 是当前回复文本。也可用于 widget 或手表 tile。`ToolPart.activityLabel(resources)` 在 composition 外提供步骤文本。

针对个人助理后台任务，请使用 `AgentProgress.of(taskView, includeContent = false)`。默认 `includeContent = false`，确保锁屏与状态栏胶囊不会泄漏提示词、工具参数、工具名、计划标题、错误正文或回复原文，同时保留准确阶段（区分 `NEEDS_APPROVAL` 与 `NEEDS_INPUT`）、步骤计数及无标签的匿名 `ProgressStyle` 分段；仅在允许展示任务内容的界面显式传入 `includeContent = true`。未提供 `progress.tool` 时，`AgentRunNotifications` 自动使用通用审批文案。

## 通知接入

可选模块 `ai-elements-notifications` 的 `AgentRunNotifications` 根据 `AgentProgress` 构建通知：

```kotlin
val notifications = AgentRunNotifications(context).also { it.ensureChannel() }
val progress = AgentProgress.of(controller.state.value) ?: return
notifications.post(RUN_ID, notifications.running(progress, title = "Fix the build", contentIntent = openChat, stopIntent = stop))
// …when the run ends and the app is in the background:
notifications.post(DONE_ID, notifications.finished(progress, title = "Fix the build", contentIntent = openChat))
```

模块 manifest 声明 `POST_NOTIFICATIONS` 和 Live Update 所需的 `POST_PROMOTED_NOTIFICATIONS`；未引入模块的应用不会获得这些权限。应用需在合适的场景请求运行时 `POST_NOTIFICATIONS`，Demo 在用户首次发送消息时请求。

## 后台持续运行

运行是用户主动发起并期待完成的工作。应用进入后台后，Android 或厂商电池管理可能停止进程。标准做法是 foreground service，并显示运行通知。Demo 的 `AgentRunService`：

- 按 Android 要求，在应用前台且运行开始时启动。
- 使用 `dataSync` foreground service 类型。
- 随聊天状态更新通知。
- 运行结束后移除持续通知，用户在其他页面时留下“reply ready”，然后停止服务。

服务类型和运行时长属于应用策略，因此服务实现位于 Demo；库提供进度模型和通知。

## 厂商界面

Android 16 Live Updates 是平台标准，厂商皮肤可在自己的状态栏区域显示 promoted notification。一些厂商另有私有 API，例如 Xiaomi HyperOS focus notifications。本库不使用私有 API；请将厂商适配器留在应用层，并复用同一份脱敏的 `AgentProgress` 驱动：

```kotlin
fun renderVendorSurface(taskView: AgentTaskView, onReview: () -> Unit, onStop: () -> Unit) {
    val progress = AgentProgress.of(taskView, includeContent = false)
    val chipText = when (progress.phase) {
        AgentProgress.Phase.NEEDS_APPROVAL, AgentProgress.Phase.NEEDS_INPUT -> "Review"
        else -> if (progress.plan.isNotEmpty()) "${progress.planDone}/${progress.plan.size}" else "Step ${progress.steps}"
    }
    // Map phase, chipText, and anonymous plan segments to your optional vendor island / focus API.
    // Bind Review to the exact (taskId, runId) and Stop to application-scoped TaskRuntime.cancel(taskId, runId).
    // Never approve writes or shell commands from a lock-screen or island button.
}
```

| 安全规则 | 宿主职责 |
|---|---|
| 默认脱敏 | 锁屏、胶囊与灵动岛一律传 `includeContent = false`，避免泄漏提示词、工具名、参数与错误原文。 |
| 精确任务绑定 | **Review** 与 **Stop** 均绑定展示的 `(taskId, runId)`，且在应用级作用域执行 `cancel`，防止前台服务销毁时中断取消流程。 |
| 审批边界 | 不在通知或厂商岛上提供一键批准写入/沙箱命令按钮，改为拉起原任务详情页审阅。 |
| 依赖隔离 | 厂商 SDK 与私有焦点通知载荷留在宿主应用内，保持 `ai-elements-notifications` 纯净依赖 AndroidX。 |
