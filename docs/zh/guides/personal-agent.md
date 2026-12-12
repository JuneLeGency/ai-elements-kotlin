# 个人助理

用 `./gradlew :samples:personal-agent:installDebug` 安装[离线示例](https://github.com/JuneLeGency/ai-elements-kotlin/tree/main/samples/personal-agent)。输入「12 * 8 等于多少」，选择后台执行。在聊天里继续提问，再从任务栏查看计算结果。示例只依赖公开 API，离线可用，无需账号、模型密钥或服务端。新模块随开发分支提供，发版前请从源码构建。

点击 **Save a note in the background**，在审批卡片等待期间用普通发送计算 `12 * 8`。打开 **Inbox**，给笔记任务排入 `6 * 7`，拒绝写入。主会话应保留 96，笔记内容不变，任务第二轮返回 42。这个流程只用本地示例模型和公开组件。跨客户端操作见[接续已有任务](../protocols/a2a.md)。

## 给聊天加上独立任务

组合 `ai-elements-ui` 和 `io.github.junelegency.harness:harness-runtime`。普通消息沿用 `ChatController`。下方示例的 `start` 在宿主启动时调用 `TaskRuntime.restore()`，`assign` 在用户派单时调用 `submit`。若任务需跨页面运行，把作用域放在 Application 或 Service。最小示例使用 ViewModel 生命周期，完整 Demo 使用应用级作用域和前台服务。Android 仍可能回收进程。

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:task-runtime"
```

`PersonalAgentChat` 同时提供普通发送和后台委托，传入当前会话的任务即可。也可以单独使用 `AgentTaskBar`、`AgentTaskCard`、`AgentTaskList`、`AgentTaskDetail`、`AgentAttentionCard`、`AgentReport` 或 `AgentInbox`。操作时携带界面上的任务 ID 和运行 ID，审批和回答还要带具体请求 ID。返回 false 时刷新卡片。结果展示后再标记该轮已读。切换展示模式后仍应保留任务入口。

界面只需要 `ai-elements-chat` 的 `AgentTaskView`。使用自己的执行器时，直接构造这份视图状态并接入任务卡片。使用 `harness-runtime` 时，调用 `AgentTask.asView()` 即可，执行端键、历史尝试和恢复游标留在宿主。普通聊天和任务详情都通过宿主回调提交决定。

任务的公开展示投影属于 `ai-elements-chat`，`AgentTask`、`TaskAttempt` 和 `TaskDecisionRecord` 位于可选的 `harness-runtime`。查看[仅 UI 的独立消费者](https://github.com/JuneLeGency/ai-elements-kotlin/tree/main/samples/published-consumer/ui-only)，该应用直接使用自有数据构造任务卡片。Demo 给模型附带任务上下文时，按会话、原模型配置和聊天交付策略过滤。在一个模型下运行的任务不会因为用户切换模型就自动发给另一个模型。

## 在 Demo 中控制任务 { #control-a-task-from-the-demo }

从 Demo 顶栏打开**聊天模式与任务**，选择**个人助理**或**由助理决定**。前者会在输入框旁增加手动派单入口，后者允许应用内 Agent 判断何时委派。会话历史和执行偏好见[模式说明](harness.md#try-the-task-controls-in-the-demo)。

在已经派发过「周报」任务的对话中，可以试试以下纯文字指令。

| 输入 | 效果 |
| --- | --- |
| `/status Report` / `查看任务 周报` | 打开任务，查看进度、问题和审批详情。 |
| `/follow Report: Add prices` / `补充任务 周报：加上价格` | 核对目标和要求，确认后排入下一轮。 |
| `/stop Report` / `停止任务 周报` | 确认要停止的任务，其他任务继续执行。 |
| `/status` | 在当前会话的任务列表中选择。 |

可以用完整任务描述或任务 ID 定位。同名时会弹出选择列表。Demo 还识别「做到哪了」「停止这个任务」等常用表达。指令只从输入框解析，未识别的消息按当前执行模式处理。追加要求在**当前轮次成功结束后**执行。当前轮次正在等人时，请直接使用任务里的提问或审批卡。

选择离线 Agent 和**由助理决定**，发送 `等待：写一份长报告`，再点**转到后台**或直接追问。原任务会保留在**任务中心**。体验远端委派时，先配置远程 Agent，再打开**执行设备**，按远端 Agent Card 声明的技能筛选。新选择只影响后续派单，已经提交的任务继续使用原端点。

## 分派工作

应用提供稳定的执行目标键和后端工厂。将键绑定到实际端点和模型，排队期间若原配置消失，向用户报告失败。密钥留在应用的凭据存储中。给前台模型装配 `TaskRouter` 的能力后，可以通过既有的 `delegate_task` 委派独立任务。普通 `SubAgents` 继续等待最终答案。前台和工作任务可以分别使用轻量模型与专用模型。

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:task-router"
```

保留路由实例，收到新消息时调用 `detach(conversationId)`。任务完成、需要用户参与、等待到期或手动切到后台都会结束等待。执行仍使用原任务 ID。用 `resolveTarget` 在当前会话内定位任务，同名时让用户选择。追加指令进入下一轮并取得新的运行 ID。用户操作必须绑定到他实际看到的卡片。

调用 `route` 可接入现有规则或分类模型。它返回候选动作，宿主决定是否执行。需要澄清时展示同一会话内的候选。通过 `withTaskContext` 给当前用户消息的副本附加最多八项任务状态和最近完成的一份摘要，主会话持久记录保持精简。

接入方式可参考 Demo 的[指令解析](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/demo/src/main/kotlin/dev/ai/elements/demo/TaskCommands.kt)和[宿主逻辑](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/demo/src/main/kotlin/dev/ai/elements/demo/ChatViewModel.kt)。分类器返回 `TaskIntent`。收到 `CLARIFY` 时展示 `choices`，记录用户选中的任务和运行 ID。用户确认时再次核对来源会话，用这三个 ID 调用 `TaskRouter.followUp` 或 `cancel`。目标已失效时请用户重新选择。审批和回答还要匹配当前等待中的请求 ID。

## 每次运行只汇报一次 { #deliver-one-report-per-run }

调用 `TaskRouter.dispatch` 时，正数 `waitMillis` 让主会话有机会直接使用答案。`inlinePending` 为真时暂缓交付终态。`reportedInline` 为真表示答案已交回主会话。等待时间设为零时立即返回派单回执，结果稍后通过后台渠道交付。

Demo 按运行 ID 单独保存已回投的聊天摘要。渲染 `Conversation` 时，通过 `LocalConversationReports` 提供当前会话的 `ConversationReport(id, createdAt, content)` 列表。使用稳定的运行 ID、Unix 毫秒时间戳和点击后打开任务的可组合组件。时间线会保留同一 ID 的最新内容。这些条目只用于展示，不进入模型历史，也不会出现重新生成和回退操作。查看结果会清除收件箱未读标记，重新打开对话仍能看到原摘要。点击较早轮次的汇报会打开对应的执行记录。详见 [Demo 的汇报组件](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/demo/src/main/kotlin/dev/ai/elements/demo/ui/TaskHistory.kt)。

## 隔离执行

通过 `TaskPolicy` 配置独占资源、超时、工具白名单、调用次数和 Token 预算。资源冲突的工作依次执行。在 Harness 的能力工厂中调用 `selectedCapabilities`，让本地工具执行前先检查策略。修改数据的工具仍需审批。用量统计可能在模型请求结束后才送达，最后一次调用可能超过阈值。`RunMetrics` 记录耗时和计数，排除提示词。每个账号的存储交由一个运行时管理。

用 `Planning(TaskPlanStore(directory, taskId, runId))` 追踪最近修改每个步骤的运行。`LayeredMemory.files` 读取有长度上限的用户、项目、会话、任务记忆，工具写入最具体的一层。任务停下后通过 `forgetConversation` 的清理回调删除对应文件。记录存入应用私有目录，附件保留期限由应用决定。

## 恢复和交付

展示历史前调用 `restore()`。尚未执行的排队任务可以重新派发。进程丢失时，已开始的本地任务标记为中断。页面重建后可以重新连接仍在等待的运行。原等待者已消失时旧审批失效。结果和未读标记共用一条记录。观察 `storageError`，处理故障后重试保存。

打开任务的**执行记录**可查看 `AgentTask.attempts`。每次尝试都有运行 ID、时间、用量、失败类型和决定回执。回执不保存用户回答的内容。任务级预算 `maxTaskMillis`、`maxTaskToolCalls` 和 `maxTaskTokens` 累计此前尝试和追加轮次的消耗。

失败或中断后，先核对外部操作是否已经生效。**执行排队中的要求**调用 `resumeFollowUps`，使用新上下文继续处理剩余要求。**重试上一条指令**调用 `restart`，仅对符合条件的本地运行开放。只有在所有外部操作都经过 `selectedCapabilities` 时才应启用 `TaskPolicy.allowLocalRestart`。`readOnlyTools` 只列出结果可安全复用的确定性读取工具。其他工具一旦开始执行，本次运行就失去重试资格。重新执行会生成新的运行 ID，需要时重新申请审批。

应用事件接入 `TaskMonitor`，定时唤醒接入 [WorkManager](harness.md)。`TaskOutbox` 按渠道和附件记录回执。传入空渠道集合可静默处理，也可选择收件箱、聊天、通知或需要参与的提醒。用 `quietUntilMs` 推迟打扰，宿主负责在启动时、安静时段结束或网络恢复后调用 `flush`。送达前核对运行身份。目标渠道应按稳定的投递键去重，覆盖发出后尚未保存回执就退出的情况。

对接 [A2A](../protocols/a2a.md) 时，将远端任务 ID 和上下文 ID 绑定到原端点。只有能查询已有工作状态的后端才启用 `canReconnect`。构建 `A2aTaskBackend` 时把保存的值分别传给 `resumeTaskId` 和 `resumeContextId`。重连时运行时传入空历史。失败或中断的远端任务如果有有效回执，可以点**查询远程任务状态**调用 `reconnect`。远端要求身份认证时，先在该服务完成登录。若需核实远端停止结果，可将 `cancelRemote` 接到 `A2aAgent.cancelAndConfirm`。重做外部操作前应核对服务端最终状态。
