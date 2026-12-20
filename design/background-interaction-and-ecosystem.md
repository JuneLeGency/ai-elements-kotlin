# 后台交互、生态联动与 Dive 基建蓝图

2026-12-20 · 对应 [GOAL.md](../GOAL.md) §0、§4–5，衔接 [人工交互回传](human-feedback.md)、[执行边界](execution-boundaries.md) 与 [Dive 分层边界](realtime-interaction.md)。

本文件沉淀五个核心方向的统一设计决策，**不新增私有协议、不增加必选依赖、不提前引入 PhoneUse 权限或模块**，每一步都落在现有 Maven 分层内按需启用。

## 1. A2UI 与 AI Elements 在个人助理后台模式下的交互

| 场景 | 责任层 | 规则与数据流 |
|---|---|---|
| 主会话中发出的 A2UI 卡片（如表单、确认、日程） | `ai-elements-genui` + `ChatController` | 按钮动作生成 `DataPart.A2UI` 回到当前会话；`ConversationRouting` 已保证包含 `DataPart` 的消息留在 `SendTarget.CHAT`，不会在 `BACKGROUND` 模式下静默丢弃。 |
| 后台任务（`AgentTask.messages`）里渲染的 A2UI / AI Elements 卡片 | `ai-elements-ui` + `ai-elements-genui` + 宿主 | **禁止**将任务内卡片动作直接发送回主会话 `ChatController`，避免跨会话串扰或绕过原任务授权版本。动作必须绑定展示快照的 `(taskId, runId)`。 |
| 待审批 / 待回答卡片（`WAITING_APPROVAL`、`WAITING_INPUT`） | `AgentAttentionCard` + `TaskRuntime` | 必须携带精确 `(taskId, runId, requestId)`，经宿主显式调用 `TaskRuntime.decide` / `answer`；自然语言“同意”或主会话回执不得替用户批准。 |
| 任务内步骤卡片（`PresentationTask` / `PresentationTaskStep` 的 Retry / Continue） | `ai-elements-genui`（仅依赖 `ui`）+ 宿主 | 宿主通过 `LocalAiElementsRenderers` 注入任务作用域回调，将合法动作转为受控的 `TaskRuntime.followUp` / `restart` 或显式确认，不直接执行任意工具调用。 |
| 历史轮次回看（`AgentRunProgress` / 只读快照） | `ai-elements-ui` | 只读展示，禁用写操作与审批按钮；查看旧轮次不清除新轮次的未读状态，也不触发新的模型请求。 |

**后续增量点**：在 `AgentTaskDetail` 保持仅依赖 `ai-elements-chat` 的前提下，可通过 `CompositionLocal` 或可选参数向渲染器传递只读 `(taskId, runId)` 作用域，使 `ai-elements-genui` 无需依赖 `harness-runtime` 即可安全渲染任务内交互卡片。

## 2. 持续对齐 Pydantic AI Harness 的分层演进

保持 `tools/check-artifact-layers.py` 强制校验的单向 27 库依赖图：

```mermaid
flowchart TD
    L0["Layer 0 · ai-elements-chat / ai-elements-scheduler"]
    L1["Layer 1 · ai-elements-core / ai-elements-ui"]
    L2["Layer 2 · harness-core / protocols / genui / notifications / mcp-apps"]
    L3["Layer 3 · harness-* capabilities / harness-runtime"]
    L4["Layer 4 · harness-sandbox-proot / harness-scheduler-runtime"]
    Host["Host App · 权限、凭证、厂商岛/聚焦通知适配、导航与生命周期"]
    L0 --> L1 --> L2 --> L3 --> L4 --> Host
```

- **单轮能力与持久执行分离**：`harness-core` 与全部 `harness-*` 工具能力（文件、Shell、记忆、搜索、抓取、知识、检索/重排、语音、OCR、浏览器、设备）保持无 `harness-runtime` 依赖，传统 `AgentHarness` 独立可用。
- **展示投影下沉为中立模型**：经典 `ChatState` 与个人助理 `AgentTaskView` 统一投影到 `AgentProgress`（`ai-elements-ui`），让通知栏、桌面组件、手表和灵动岛适配层**共用同一套状态机**，避免宿主各写一份映射逻辑。
- **OS 能力留在可选适配器或宿主**：Android 通知/Live Updates 留在 `ai-elements-notifications`；设备权限留在 `harness-device`；厂商私有扩展（如 HyperOS 焦点通知、原子岛等）一律留在宿主适配层，不进入通用库。

## 3. 吸收 Mika / OpenMinis / nanoMuse + 沙箱与 Android 生态联动

### 3.1 灵动岛 / Android 16 Live Updates / 通知交互

- **统一投影，默认脱敏**：本轮已落地 `AgentProgress.of(task: AgentTaskView, includeContent: Boolean = false)`：
  - 默认 `includeContent = false` 时，锁屏/状态栏胶囊仅输出安全的 `Phase`、工具步骤数与**无标签匿名进度段**（保留 `ProgressStyle` 的 `1/3`、`2/3` 分段进度和 `shortCriticalText`，但不泄漏提示词、工具参数、文件名、计划标题、错误正文或回复原文）。
  - 精确区分 `WAITING_APPROVAL`（`NEEDS_APPROVAL`）与 `WAITING_INPUT`（`NEEDS_INPUT`），不再合并为通用提示。
  - `AgentRunNotifications` 在无工具名时回退到 `ai_notif_approval_generic`（4 语言），空步骤标签传 `null` 给 `setSubText`。
- **优先级与实时刷新**（吸收 Mika `ReportPolicy`）：Demo `PersonalTaskService` 在任务执行期间实时订阅并刷新 `ProgressStyle` Live Update 通知；多任务并行时宿主按 `NEEDS_APPROVAL` → `NEEDS_INPUT` → `RUNNING` → `QUEUED` → 终态优先级选择胶囊展示，避免次要任务遮蔽阻塞人工的任务。
- **通知动作安全边界**：
  - 允许在通知栏/胶囊提供的安全动作：**去处理（Review）**（直达精确 `taskId + runId + requestId`）、**停止（Stop）**（调用 `TaskRuntime.cancel(taskId, runId)`）。
  - **禁止**在锁屏通知上直接批准写入或 PRoot 命令执行（通知无法展示完整修改参数、目标范围和沙箱边界）。
- **厂商岛 / 焦点通知适配**：宿主可消费同一个 `AgentProgress` / `AgentTaskView` 映射到 HyperOS 焦点通知、Oppo 流体云或 Vivo 原子岛，库层仅依赖 AndroidX 标准 `NotificationCompat.ProgressStyle` 与 `setRequestPromotedOngoing(true)`。

### 3.2 沙箱联动（吸收 OpenMinis / nanoMuse 能力，零 GPL 代码复用）

- **状态与进度打通**：`AlpineSandbox.state`（`NotInstalled` / `Installing(progress, step)` / `Ready` / `Failed`）与 `Shell` 的有界流式输出（每流 64 KiB 环形尾部）保持在 `harness-sandbox-proot` / `harness-shell`；在任务模式下，执行进度经 `ToolPart.preliminary` 与 `ToolCategory.EXECUTE` 流入 `AgentTaskView` 与 `AgentProgress`。
- **审批与停止闭环**：PRoot 当前 `isolated = false`，运行命令默认需审批；审批卡片展示命令详情，通知栏胶囊显示 `Review`（脱敏）并直达原任务。触发通知栏 `Stop` 或 `TaskRuntime.cancel` 时同步中止 `Shell` 进程；若后代进程退出未获确认，保留 `UNCONFIRMED` 状态并拒绝继续复用该实例（参见 [执行边界](execution-boundaries.md)）。
- **诚实隔离原则**：在独立 UID、禁网、只读根挂载和完整进程组回收获得平台证明前，不得将 PRoot 标记为 `isolated = true`。

## 4. Dive 模式的基建前置支持（不提前引入 PhoneUse）

严格遵守 [realtime-interaction.md](realtime-interaction.md)：当前阶段**不新增 PhoneUse 模块、无障碍服务或抓屏权限**，仅复用并巩固四条无设备可测的基建不变量：

1. **草稿与提交分离**：持续草稿/观察只更新 UI 状态，不触发工具；只有明确提交才进入发送管线。
2. **提交幂等与独立语义**：复用 `TaskRuntime.submitOnce(conversationId, agent, goal, idempotencyKey)`——同一提交键重复到达只派单一次，相同文本的两次独立提交使用不同键、绝不误合并。
3. **重订阅与重发分离**：复用 `TaskRouter.detach(conversationId)`、`TaskRouter.humanFeedback(...)`、`AgentTask.runProgress(runId)` 与 `AgentProgress.of(view, includeContent = false)`——关闭界面、断开音频流或切换模式只释放前台订阅/等待，不取消任务；恢复时按原 `(taskId, runId)` 重订阅，不重放未知结果的写入。
4. **过期观察与撤权即停**：临时的窗口/语音观察只作为有期限、带来源的 `DataPart.MODEL_CONTEXT`（遵循 `<tag>` 转义），不自动进入长期记忆或 `UserProfile`，工具执行前继续复核原始授权版本。

## 5. 分阶段推进顺序与完成标准

| 阶段 | 内容 | 最小消费方 | 完成标准 |
|---|---|---|---|
| **P1（本轮已落地）** | `AgentProgress.of(AgentTaskView, includeContent = false)` + `AgentRunNotifications` 脱敏审批文案/4 语言资源 + `PersonalTaskService` Live Update 实时刷新 | `ai-elements-ui`、`ai-elements-notifications`、`demo` | 单测、通知真机构建测试、`LayeringTest`、`apiCheck`、隔离消费者校验通过 |
| **P2（已落地）** | `A2uiAction.displayText()` + Demo `TaskScopedDetail` 按 `(taskId, runId)` 隔离的 `a2uiRenderer`（保持 `genui` 仅依赖 `ui`，动作走受控 `followUp`，历史视图只读） | `ai-elements-genui`、`demo` | 验证任务内 A2UI 按钮覆盖主会话渲染器、不串发主会话，且只读历史 `AgentRunProgress` 无交互按钮 |
| **P3（已落地）** | `PersonalTaskService` 多任务优先级汇总（`WAITING_APPROVAL > WAITING_INPUT > RUNNING > QUEUED`）与绑定 `(taskId, runId)` 的通知栏 `Stop` 动作（单收集器防重、`latestStartId` 安全停止） | `demo`（可选宿主参考） | `PersonalTaskPriorityTest` 覆盖优先级与无 `RUNNING` 返回 `null`；等待与停止均绑定原 `(taskId, runId)` |
| **P4（宿主适配指南已补齐）** | 双语 [运行通知与厂商界面指南](../docs/zh/guides/notifications.md) 补充宿主侧可选厂商岛/焦点通知适配器映射模式与安全边界（零私有 API 进入库层）；未来 Dive/PhoneUse 独立扩展模块按需单列评估 | 独立可选扩展 / 宿主 | 不影响 UI-only、经典 Agent、Personal Agent 与无界面调度的默认依赖图 |
