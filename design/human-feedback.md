# 异步委派与人工回传

2026-12-17 · 0.6.2-SNAPSHOT · [总架构](harness-architecture.md) · [接入示例](../docs/zh/guides/personal-agent.md#human-feedback)

## 什么时候决定异步

发送、派单和等待是三个独立决定。经典与个人模式共用发送规则。普通前台请求不能在执行一半后复制到另一个后端，避免重复写入和计费。

| 时点 | 决策者 | 行为 |
|---|---|---|
| 用户发送 | 宿主 `ChatRouting` | 显式后台文本在支持委派时直接派单。附件和不支持委派的连接留在原会话。普通前台模式直接回答。 |
| 自动路由 | 主 Agent 与宿主 | 主 Agent 在宿主提供的名单中选择 `delegate_task`，宿主绑定原会话、执行者、接收方和授权。只有实际发生委派才创建独立任务。普通同步子 Agent 保留原行为。 |
| 任务接收 | `TaskRuntime` | 先登记和持久化，随后根据并发容量、资源和策略排队或开始。等待不改变任务归属。 |
| 主会话等待 | `TaskRouter` | 不等待就返回受理回执。Demo 自动路由的直连模型最多等待 2 秒，离线演示的显式等待最多 30 秒。完成、人工介入、手动转后台或等待超时都会结束等待，等待超时不会取消任务。 |
| 人工处理 | 原任务、用户 | 任务挂起。前台可打开请求，只有用户通过精确匹配的任务、轮次、请求作答。回答、批准、拒绝和取消均只唤醒原等待者。 |
| 回传 | 主会话宿主与主模型 | 宿主实时观察当前状态。等待期间遇到人工介入，委派工具本轮带回状态。已结束的主模型调用不会自行重启，下一次用户回合按当时权限读取回执。 |

## 参考实现与取舍

阅读了两份本机源码快照，以下结论限定在对应版本。公开接口和实现由本项目独立设计。

| 参考 | 核对到的机制 | 本项目的决定 |
|---|---|---|
| Mika [FrontDesk](https://github.com/wangzan101/Mika/blob/5e59d28732914bfdd0b0ceb4e105c9a541022af1/core/src/main/kotlin/com/wangzan101/mika/core/frontdesk/FrontDesk.kt#L125-L227)、[DeskBoard](https://github.com/wangzan101/Mika/blob/5e59d28732914bfdd0b0ceb4e105c9a541022af1/core/src/main/kotlin/com/wangzan101/mika/core/frontdesk/DeskBoard.kt)、[ReportPolicy](https://github.com/wangzan101/Mika/blob/5e59d28732914bfdd0b0ceb4e105c9a541022af1/core/src/main/kotlin/com/wangzan101/mika/core/frontdesk/ReportPolicy.kt) | 前台观察任务，在需要回答、确认、接管和完成时分别处理。进展可限频，恢复观察不重报已知状态。任务板可包含问题和选项。 | 进度入口与人工操作分离。主会话观察的是最新状态，历史用原执行记录。问题、选项和确认参数由原任务显示，普通主模型只收状态。 |
| Mika [DeskToolExecutor](https://github.com/wangzan101/Mika/blob/5e59d28732914bfdd0b0ceb4e105c9a541022af1/core/src/main/kotlin/com/wangzan101/mika/core/frontdesk/DeskToolExecutor.kt#L166-L179)、[AppDeskTaskPort](https://github.com/wangzan101/Mika/blob/5e59d28732914bfdd0b0ceb4e105c9a541022af1/app/src/main/java/com/wangzan101/mika/frontdesk/AppDeskTaskPort.kt#L192-L204) | 普通答复需要核对任务、用户原话和正在等待输入的状态。 | 不把自然语言“同意”自动转换成批准。多任务同时提问时分别点开对应请求。 |
| nanoMuse [WebUI](https://github.com/nano-muse/nanoMuse/blob/85b5b789224bc308ec37446fdecffdcc2afab07e/nanomuse/server/webui.py#L542-L647)、[Agent](https://github.com/nano-muse/nanoMuse/blob/85b5b789224bc308ec37446fdecffdcc2afab07e/nanomuse/agent/core.py#L146-L183) | 先注册等待者，再展示交互。审批按 ID、问题按线程等待。运行中的追加输入在模型调用边界处理，有独立执行目的的消息保留自己的回合。 | 等待者由运行时唯一持有。主 Agent 收到的回执不能成为执行许可。正常追问沿用原有排队语义，不在工具执行中改写请求。 |
| nanoMuse [Android 队列](https://github.com/nano-muse/nanoMuse/blob/85b5b789224bc308ec37446fdecffdcc2afab07e/android/src/android/app/src/main/java/com/openminis/app/ui/chat/ChatViewModel.kt#L6058-L6075)、[Holds](https://github.com/nano-muse/nanoMuse/blob/85b5b789224bc308ec37446fdecffdcc2afab07e/nanomuse/agent/holds.py) | 追加内容保留来源，非本地消息不能继承本地授权。人工接管后需要重新观察。 | 记录接收方及凭证代次，交互完成继续复核授权。浏览器或设备交接后的重新观察仍由相应工具负责。 |

## 数据边界

- `TaskRuntime` 在锁内先提交决定，再尝试唤醒等待者，最后向订阅者发布。若请求在提交期间过期，发布 `EXPIRED`。进程崩溃不能靠持久化的决定重新授予写入许可，未知结果仍按恢复策略核对。
- `TaskRouter.humanFeedback` 从同一份任务状态生成当前轮次的非操作性快照，按会话和宿主条件筛选，去除相同状态。订阅时可见已有决定。快速变化可能合并，不能将它作为只消费一次的事件总线。宿主在退出或授权变更时取消或重建订阅。
- `withHumanFeedback` 与 `withTaskContext` 二选一。前者仅附带任务和轮次标识、状态、决定次数和最近决定。后者还包含原有的目标和最近结果摘要，可能含模型复述的内容，使用前须分别确认可外发。主会话上下文以现有 `DataPart.MODEL_CONTEXT` 作用于最新用户消息的副本，最多八项，优先保留最近完成项和待人工任务。
- Demo 仅给新建的直连聊天派单绑定本地接收方引用。经典直连路径不向备用模型、Koog、OAuth 或远程服务透传回执。换凭证、关闭聊天投递或会话不符时停止附加。任务列表与用户操作不依赖模型在线。已有任务的回执不补绑。不会把用户输入、审批理由、修改后参数、原始请求标识或凭证放入新增反馈字段。
- 决定属于原轮次。追问开始后，新轮次从零开始。任务板显示当前情况，旧决定保留在原轮次详情。主动再调用主模型涉及额外费用和去重策略，本轮没有默认开启。没有引入私有协议、后台轮询、第二份任务库或新模型权限。

## 主动汇报

用户在任务预算和聊天投递均已配置后，可以单独授权主模型为新派单生成状态简报。经典与个人模式共享同一套策略。此能力只依赖运行时，应用负责调度、接收方授权和界面。默认路径保持原有回执机制。

1. 派单时将汇报授权代次、主模型接收方和预算版本固定在本地任务上。只处理同一配置的直连任务，静默派单、远端、备用路由、旧任务和已当场回复的结果不补发。待审批和提问还需要原有的人工提醒授权。
2. 原投递流程独立写入聊天回执。宿主在恢复任务、回执加载、偏好更新和任务变化后检查下一截止时间，使用 WorkManager 唤醒。静默时段延迟模型请求，原任务仍可处理。Android 可能推迟后台执行，五秒是合并窗口，不保证送达时间。
3. 人工请求优先于失败和中断，成功结果排在最后。首项到期时合并同会话最多八项。每批只发送各状态数量和固定提示，按设备语言生成短文。用户资料、任务正文、模型历史、原始参数、工具、记忆和身份提示不进入请求。只在原会话显示一条可点开的纯文本简报，保留每个任务原有的详情入口。系统通知按原任务独立投递。
4. 以任务、轮次、状态和请求的稳定事件键记账。先原子写入批次，再从首项任务和账户的共同账本预留一次模型费用。等待人工时须同时满足汇报和一次续跑的预算余量。该检查不锁定未来额度。额度不足或响应不明时保留已尝试记录，不再次调用。完成前复核整批授权，用户已回答或已有新轮次则丢弃过时简报。删除任务同时移除涉及它的简报，保留其余任务的去重凭据。
5. 恢复时重新扫描尚未认领的当前状态并读取已完成简报。远端返回与本地写入之间发生崩溃可能少一条简报。该路径选择避免重复付费，原投递和人工处理继续可用。模型没有批准、重试、改写会话或创建下一轮任务的权限。
