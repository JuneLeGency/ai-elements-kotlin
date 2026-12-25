# 执行归属、授权、隔离和用量

2026-12-14 · [GOAL](../GOAL.md) / [PLAN](harness-plan.md) / [架构](harness-architecture.md)

## 边界决策

保持两套 A–F 的工作顺序和独立接入。归属、当前授权、运行身份、预算分别判断。应用负责账号和资料归属、授权版本、凭证、模型候选、存储、通知、加密和清理。把这些选择绑定到后端、能力工厂与存储实例，库只复核和停止。模型、人格、页面、会话 ID 和预算相同，都不代表可以共享资料。需要汇总时，由应用构造明确授权、脱敏的只读视图。默认不挂载更宽的记忆层。

- [文档助理](../samples/published-consumer/documents/src/main/kotlin/DocumentAssistant.kt)只引入 `harness-core`，minSdk 24。派单固定配置、授权代次和单段文本。工具参数为空，缓存属于项目，重新授权会清缓存并换代。回环模型无需凭证，实际部署还须固定凭证版本。该示例拒绝原图和外来历史。
- [站点巡检](../samples/published-consumer/sites/src/main/kotlin/SiteHost.kt)只直接引入 `harness-scheduler-runtime`，minSdk 26。`task.agent` 是宿主签发的本地不透明引用。宿主解析原记录、检查派单一致性并固定读取和通知目标。删除后旧引用不能重新登记。原始标识留在宿主。合成注册表快照模拟重新打开，任务另用临时 `FileTaskStore`。生产环境应事务性保存绑定与任务，或拒绝孤立记录。每份整表存储仅一个写入协调者。重新打开测试在原执行结束后进行。
- 两个应用均无需 Compose。站点不依赖 Shell，文档不依赖任务和调度。共享准入上限由同一宿主协调，跨进程扣额与结算交给服务端。任务锁只约束该 runtime。
- 派单后切换页面不换来源。退出账号、撤销能力或更换凭证是否终止执行由宿主明确决定。授权检查使用原代次和目标，失败后只能另行授权新任务。业务写入在同一事务内复核归属、最终参数、资料版本及操作 ID。示例见 [ApprovalBoundaryTest](../samples/published-consumer/sites/src/test/kotlin/ApprovalBoundaryTest.kt)。

## 修改依据和候选比较

稳定基线 `v0.6.0`（`c9c2357`）有能力组、任务、审批、调度和记忆。开发基线 `77efba9` 另有路由、步骤、费用和人格。先在其本地制品 `0.6.1-local-identity` 上运行两个外部消费者的首批 6 个测试，4 个通过，2 个按预期失败。这里没有把开发版特性归给 0.6.0。

| 复现 | 第一次失守 | 宿主能做什么 | 修复 |
|---|---|---|---|
| 文档已读取，返回前撤销 | 下一次 HTTP 被拦截，但 `ToolCallContext` 仍可交出工具事件。结果观察器在最终事件之后 | 自有工具可逐条自查，无法控制库内队列、第三方工具和后续推理 | 在汇入和排出事件、最终输出、观察器与直接请求处复核 |
| 巡检挂起后撤销 | `selectedCapabilities` 只在调用前检查，返回值已进入 `FileTaskStore`。下一个请求和通知已被宿主拒绝 | 事务与通知检查仍然必要，但不能消除已经写入的正文 | 能力工厂、上下文、工具列表、缓存与执行返回都复核。任务持有该次尝试选入的全部检查 |
| 同会话同一触发窗口把执行者从 A 换成 B | `TaskTriggersTest.sameWindowCannotExpose…` 在修复前失败。只按会话和触发标识复用，B 能拿到 A 的回报 | 宿主仍需签发唯一稳定引用。仅在返回回报后过滤无法阻止内部等待及取消旧任务 | 保留旧 ID 算法，复用前核对原 agent，不重复派发 |
| Shell 长输出 | 前台全量读入，后台累计字符串，展示才截断 | 调低展示或模型文本上限无法限制管道保留 | 读取时按流保留有界字节尾部，单独提供完整性判断 |

只在宿主末端过滤的方案无法控制生产端。增加统一业务空间对象会要求每个调用方提供无关参数，也无法替代写入事务。采用 `ai-elements-core` 的一个可选扩展 `ChatBackend.withDeliveryCheck`，无新依赖，无 UI、工具 schema、HTTP 或事件格式变化。本轮新保证需要修复后的本地候选，不能依赖已发布的 0.6.0 提供。独立调用示例见[指南](../docs/zh/guides/personal-agent.md#delivery-check)。现有 `ModelRouter`、`FileToolSteps` 和带回调的任务能力组复用原回调。旧构造方法和工具接口保留。未决定发布结构化脚本接口，先用测试原型验证。

## 实际顺序与原子性

1. `ScheduledRoute.execute` 先查调度，`submitOnce` 按原会话和发生标识去重，再核对执行者，等待首次尝试。宿主另查原站点授权，通知按站点和发生标识去重。调度存活不能替代资料授权。
2. `TaskRuntime` 恢复原任务、检查策略、安装本次 `RunBudget`。`AgentHarness` 每次收集重新组装能力。`TaskPolicy.selectGroups` 在工厂、上下文和工具列表前后复核。每个选入的可撤销组在当前尝试中持续有效，任一失效均停止。新一轮重新选择。普通前台仅使用 `selectedCapabilities` 时，流式输出还需在外层绑定检查。
3. `ModelRouter` 先筛选宿主允许的候选，再取密钥。`modelStep` 在生产端检查，执行 `ModelRequestObserver.begin`，等待预留后再检查，随后请求。路由还在网络发送前检查配置授权。后台推理与工具后续请求复用该顺序。明确拒绝时仅限已授权的同配置候选，已产生输出、断网或未知处理状态不触发换模型。
4. `AgentLoop.runToolWithContent` 处理审批及修改后的输入。`executeReporting` 在执行前和 `ToolCallContext` 的进度、文件、来源、元数据、子任务、数据更新进入队列及转发前检查。补充输入返回时再查。工具返回或抛错时检查通过才发出结果或错误，最后才通知 `ToolResultObserver`。撤销通过停止路径传播，不能作为普通工具失败交还模型重试。
5. 并发读取按原顺序合入模型历史。`FileToolSteps` 等待各结果确认落盘后，在 IO 写入或恢复副本前复查。只保存可恢复的完整只读前缀。任务文件与步骤文件各自原子替换，跨文件没有事务。失效、缺少绑定、校验失败或写入失败均不可自动重放收费请求或写入。
6. 授权检查是每次交付的准入点。检查与外部效果之间存在时间窗口。已经准入的内容、下游缓冲区、导出和远程请求无法撤回。自定义后端只获得收集与事件转发保护，裸工具、自己启动的协程、内部外发和存储仍需宿主复核。回调应快速、线程安全、无副作用且不记录正文。嵌套检查取交集。取消请求、确认停止和远端未知分开记录。

## 故障矩阵

“新增”指本轮测试或对原测试补充断言。“沿用”指已有回归。通过范围限于列出的宿主和接收端。

| 编号 | 责任和可观测结果 | 本轮复测依据 |
|---|---|---|
| A1 | 宿主按项目分缓存。并发同名文件和同参数只到原端点。站点额度共用 | 新增 `DocumentBoundaryTest.sameNamesAndParameters…`、`SiteBoundaryTest.occurrenceDedup…` |
| A2 | 切页后 A 继续，B 不收到 A 正文。按绑定送达状态通知 | 新增 `changingPagesDoesNotRetargetRunningWork`，检查两个任务及通知目标 |
| A3 | 宿主换授权代次，旧读取、旧上下文不交付。新绑定可完成。原请求总数保持一次 | 新增两个消费者撤销测试、`TaskPolicyTest.cacheMatch…` 和 `DeliveryCheckTest`。沿用 `ConversationSearchTest` 检索中撤销 |
| A4 | 旧轮次、重复审批、越权编辑、旧版本不写，合法提交一次。批准也不能绕过撤权 | 新增 `ApprovalBoundaryTest`，沿用 `TaskPolicyTest`、`TaskRuntimeTest`、`TaskRecoveryTest` |
| A5 | 已送附件留在原任务，迟到附件、进度、来源、数据、子任务、异常、观察器和后续请求被截断，无可复用步骤 | 新增 `BackgroundToolTest.parallelRevocation…`、`revokedFailureBody…`、`DeliveryCheckTest`，沿用后台推理、取消与支出测试 |
| A6 | 子任务无父级私密记忆或写工具，图像授权按目的地判断 | 新增 `DelegationBoundaryTest` 与 `destinationAndAttachmentAccess…`。沿用 `ModelRouterTest` 合法视觉模型对照。较小权限需独立后端，`LocalSubAgent` 复用父能力工厂 |
| A7 | 孤立任务保留失败状态，不借当前资料。中断后只恢复已确认前缀 | 新增 `orphanedQueuedWork…`，沿用 `BackgroundToolTest` 进程丢失、损坏、失败写入与预留测试。合成故障不证明任意掉电一致性 |
| A8 | 同时刻分别执行，重复 A 不重发请求或通知，删除 A 后 B 可继续，预算用尽拒绝 | 新增 `occurrenceDedupSurvivesReopeningAndRemoval`，真实任务文件加模拟宿主快照 |
| A9 | 已收到远端受理回执，随后断线。取消不能宣称已停止。原回执只查状态，派发一次 | 增补 `TaskRuntimeTest.reconnectAfterLostPoll…`，沿用 `TaskRecoveryTest.remoteCancellationRequiresConfirmation…`，模拟远端 |
| S1 | 双流高水位、UTF-8、超时、滞留管道、取消、启动竞态、淘汰与重复关闭 | 新增 `ShellBoundsTest`、`ShellBoundaryTest`，沿用 `ShellTest`。整组清理未确认 |
| S2 | 无法证明独立 UID、只读根或禁网时拒绝，启动零次。允许的两次调用输入互不混用 | 新增 `BoundScriptTest`，仅可信 JVM 原型。Android 验证默认审批 |
| M1 | 空回执与显示零按可见证据区分，缓存子项不重复加，观察器异常不重发 | 增补 `ModelRouterTest`，沿用 `TaskSpendTest`。旧观察器和部分协议映射仍存在歧义，见下表 |

## Shell 支持范围

[Java Process](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/lang/Process.html) 提醒管道缓冲可能阻塞进程。[PRoot Distro](https://github.com/termux/proot-distro) 说明用户态路径映射的局限。验证结果依据仓库适配器和下列实测。

| 项目 | 结论与迁移 |
|---|---|
| 输出 | 前后台使用独立读线程，持续排空两个管道。字节环形缓冲保留尾部，快照时对齐 UTF-8，再解码有界数据，避免按块破坏字符。无效 UTF-8 只用于展示。每流 32 MiB 即 33,554,432 字节，无换行，保留和高水位各 65,536 字节，丢弃 33,488,896 字节。JVM 与 Android 系统 Shell 均验证。该上限不含读取块、解码、终端渲染、调用者保留的快照和进程自身内存。 |
| 容量 | 旧构造方式按每展示字符四字节设置每流上限。`ShellLimits` 默认每流 200,000 字节，启动中与活动命令合计四个，完成后台记录八个。原始缓冲预算为两倍每流上限乘以活动与完成记录总上限。关闭是终态，另起会话请新建实例。 |
| 可信计算 | 宿主可用 `capture`、`inspectCommand`、`awaitCommand` 取原始结果。`requireCompleteOutput` 要求正常零退出、两管道完整、编码有效、未截断。超时从启动返回后开始，启动、准备、排空与回收另计。协程取消保持取消语义。后台观察者取消不代表停止后台命令。 |
| 回收 | 检查直接进程退出和管道 EOF。超时或停止时尽力回收。无法确认时报告 `UNCONFIRMED`，拒绝在该实例继续启动。`close` 异步请求停止，不能作为整组已退出的凭据。假进程模拟退出后管道滞留，真实进程覆盖双流与取消。任何平台都未证明所有后代已退出。 |
| Android 系统 Shell | 共享应用 UID、权限和所选可写目录，默认请求审批。网络与文件的实际可见性取决于宿主。没有独立 UID、强制禁网、只读挂载、进程组、FD 数量或总内存上限承诺。 |
| Alpine + PRoot | `isolated` 改为 false，默认运行和启动都需批准。根文件系统、HOME、包缓存与临时路径可写，挂载工作区及 /dev、/proc、/sys。即使工作区分开也可能共享其他可写路径。仅凭 `--kill-on-exit` 或用户同意都不能推导安全隔离。宿主直接调用绕过审批。 |
| 结构化执行 | [BoundScriptTest](../harness/harness-shell/src/test/kotlin/dev/ai/elements/harness/shell/BoundScriptTest.kt) 为测试原型。固定解释器和参数列表，脚本与输入流分离，数据经 stdin 提供，无正文进入 argv。临时目录一次一份，finally 清理。只读输入描述符不能防止同 UID 重新打开文件。无法验证必需能力就拒绝，绝不切换执行环境。禁止用于不可信脚本，生产适配器仍需平台证明。 |

### 0.6.1 发布前 Linux 复测

首次 GitHub 校验的 Ubuntu 运行器上，父进程已退出，子进程仍继承管道，原来的前台超时和后台停止用例均失败。隔离的 Ubuntu 24.04 与 Temurin 21 容器复现了两项失败，新增强制父进程等待子进程的测试也在修复前失败。支持 [Process.descendants](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/lang/Process.html#descendants()) 的宿主先请求停止快照中的后代，再收尾父进程。Android 仍使用原来的尽力清理路径。修复后容器连续三轮各 15 项通过，保留原时限和清理未确认状态。该快照不能涵盖新生或已脱离的进程。

追加的 Android 试验与多次 Linux 冷启动还复现了另一种竞态。请求停止后，Android 可中断正在等待的读取，JDK 可在两次读取之间关闭管道。两路读取都已结束且直接进程退出时保留超时或停止原因，未读到 EOF 的结果仍不能用于完整计算。主动停止前的读取异常、关闭失败、读取仍未结束或退出码缺失都保持 `UNCONFIRMED`。最终 16 个 Shell 用例在 10 个全新 Temurin 21 Ubuntu 容器中通过。原有 5 项契约另通过 35 轮。API 36 模拟器核对了超时、拒绝不完整计算和继续启动新命令。

2026-12-25 补充：Android 复现了复合命令（`cd /workspace && python3 app.py`）停止或超时时 `pkill -KILL -P $pid` 仅杀掉 `proot` 直接子进程、留下孙进程占用管道与 TCP 端口并导致 `Shell` 进入 `UNCONFIRMED` 的问题。Android 现改用 [ProcessTree.kt](../harness/harness-shell/src/main/kotlin/dev/ai/elements/harness/shell/ProcessTree.kt) 递归扫描 `/proc/<pid>/stat`（先叶子后父级发 `SIGTERM`，以 `starttime` 与 `Z`/`X` 状态过滤，超时后补发 `SIGKILL` 给存活后代及已重挂载后代的晚生子进程）。`Pixel_9` API 36 上 `ShellBoundaryTest`（2/2）、`SandboxTest`（1/1）及显式 `SandboxServiceEvalTest`（Python、Node.js、忽略 `SIGTERM` 服务与超时，`4/4`，`20.289s`）均通过且端口全部释放。已脱离父链的双重 fork 孤儿仍不在 `/proc` 树遍历保证内，`AlpineSandbox.isolated` 保持 `false`。

## 通知和外部交付

站点示例直接测试 `ScheduledRoute` 和合成收件箱。示例应用清单声明独立调度 worker 所需的通知权限，未请求或授予系统权限。Demo 的个人任务通知只含状态。独立 `ScheduledAgentWorker` 的无路由模式保留原有行为，会保存并可能通知标题、结果或错误文字。路由模式也会更新调度历史。敏感工作应走绑定路由，只返回可保存的摘要，另由宿主检查通知目标与锁屏策略。实际厂商推送、第三方导出和系统锁屏未作验证。

## 用量与审计

| 路径 | 能观察到的事实 | 不能据此认定 |
|---|---|---|
| 内置五种直连循环 | `ModelRequestObserver` 每次逻辑请求一次 begin，包括工具后续请求和获准的后台推理。收到用量后合并分段，工具执行前结算。`ModelAttempt` 记录候选序号、结果和 HTTP 状态 | 一次工具对应一次请求、实际扣费、服务端重试次数 |
| 宿主自定义后端 | 宿主提供的事件及 `RunMetrics` 的本地轮次汇总。需要请求级观察时在自己的传输入口实现 | 库观察到所有内部请求、转发或缓存 |
| 直连协议网关 | 客户端发往网关的逻辑调用及其返回的字段 | 网关下游的模型、倍率、隐藏调用和退款 |
| 远程 Agent | 公开协议提供的事件、回执和可查询状态。取消确认取决于远端 | 已停止、零花费、补发安全 |

- 预检拒绝可确定本地没有派发。首个请求明确被拒绝时路由按既定条件最多切换一次，HTTP 状态不能单独证明免计费。断线、取消、未完成和用量不足时保留未知，`FileTaskSpend` 继续占用预留。确认用量与账单分开。
- 回环 OpenAI Chat 样本中，缺少整个 usage 时没有 `ChatEvent.Usage`，显式零则有事件。输入 11 中已包含缓存 8，观察值仍为 11。原有 `ModelRequestObserver` 对缺失和零均可能给出零，部分客户端会把缺字段映射为零。无原始证据时只能归为未知。不能从这些接口恢复逐字段存在性、完整缓存明细或所有厂商的真实价格。
- 2026-12-26 补充（M1）：已在 `ai-elements-core` 新增纯增量 `ModelUsage` 与 `ModelRequestObserver.detailed(...)`（保留旧构造器兼容与 `ai-elements-chat` 原 `ChatEvent.Usage` 不变），覆盖五个直连模型后端（`OpenAiChatBackend`、`OpenAiResponsesBackend`、`AnthropicBackend`、`GeminiBackend`、`OllamaBackend`）：区分未返回用量（`usageReported = false`，计数为 `null`）与显式 `0`（`usageReported = true`，`0L`），独立记录 `cachedInputTokens`、`cacheCreationInputTokens` 与 `reasoningTokens`（不重复计入输入/输出），保留 Anthropic 显式 `input_tokens: 0`，拦截被 `thoughtsTokenCount` 掩盖的负 `candidatesTokenCount`，停止 Ollama 在缺字段时发出伪造的 `ChatEvent.Usage(0, 0)`。`ModelUsageObserverTest`（6/6）与独立消费端 `ModelRoutingConsumerTest`（`0.7.1-local-usage`，46/46）均已通过。协议网关 `UiMessageStreamBackend`（v5/v6 metadata、v4 finish）与 `AgUiBackend`（`RUN_FINISHED.usage`）也已跳过空 `usage: {}` / `usage: [{}]` 对象并保留显式 `0`（`MoreProtocolsTest`）。厂商真实价格仍遵循原契约。
- `onAttempt` 诊断失败不重放。请求观察器 begin 失败应阻断外发，完成回调失败停止后续工作。并发时按不透明 task、run、请求关联号分别记录，终态缺失保留未知。`ToolResultObserver` 能读正文，仅供可信执行逻辑，禁止直接导出为遥测。
- 审计核对了 Demo `PersonalTaskService.deliverAlert` 的状态通知、`RunMetrics`、`ModelAttempt` 与费用存储。未引入遥测、崩溃上报或导出。费用文件含宿主提供的归属、模型和本地关联值，禁止用实名或密钥。消息、工具快照、AG-UI 回放、宿主错误及步骤文件可能有原文，不能当作无正文日志。加密、保留、备份、清除和第三方崩溃 SDK 脱敏仍由宿主负责。

## 本地验收记录

本地候选 `0.6.1-local-boundaries`，未打正式标签，未发布。原始失败在本地 `0.6.1-local-identity` 验证，修复后用 `0.6.1-local-checks` 首次复测，再以完整消费工程验收。下列命令从仓库根目录运行，需要 JDK 21 和项目指定 Android SDK。

```sh
./gradlew apiCheck testDebugUnitTest lintDebug :demo:assembleDebug :demo:assembleDebugAndroidTest
tools/check-published-consumer.sh 0.6.1-local-boundaries
tools/check-inspection.sh candidate 0.6.1-local-boundaries
tools/build-docs.sh
```

| 检查 | 结果及范围 |
|---|---|
| 全仓 | `apiCheck`、`LayeringTest`、单测、lint、Demo 和测试 APK 构建通过。常规 JVM 报告 521 项，455 通过、66 跳过、0 失败。联调另列，不能把跳过项算成通过 |
| ABI | 按模块、所属类型和成员逐条比较 27 份 API 清单。保留 `v0.6.0` 的 4,785 项及 `77efba9` 的 4,947 项。新增 39 项，合计 4,986 项。ABI 检查不保证全部运行行为不变，升级注意事项见 [0.6.1 候选](release-0.6.1.md) |
| Maven | 两组 27 个库、两个 BOM 的 POM 边正确。15 个应用 Debug、Release、lint 均通过。14 个最小应用分别核对 Debug 和 Release 的编译与运行依赖，共 56 组。另一个集成应用组合可选库。30 个消费者用例全部通过，包括文档 4 个、站点 6 个。另启用巡检候选集后共 33 个不同用例通过 |
| Android | 本次专用 Pixel_9 只读模拟器，sdk_gphone64_arm64、API 36。选定 48 项，按 15 和 33 两组通过。初跑记忆撤销用例在审批事件送达前撤权，调整为等待可见审批和挂起状态后复测，保留原断言。另两项界面超时，按原超时分组通过。最终另复测系统 Shell 双流与真实 Alpine 3.24.4 运行、工作区共享，2 项通过，双流项与前面重复。未操作现有实体设备 |
| 联调 | 临时启动仅监听回环的 Ollama `qwen3:4b` 和 Pydantic 参考服务。直连原生、Chat Completions、Responses、Anthropic 兼容接口由本机模型提供。AI SDK 与 AG-UI 使用参考服务的 demo 模型。`LiveAgentTest` 6 项、`LiveHarnessServerTest` 7 项、人格和笔记各 1 项、费用 4 项、工具步骤 5 项。首轮 22 通过，工具步骤的 Anthropic 兼容和原生接口分别触发 120 秒超时。相同断言和时限下，前者预热后 111.482 秒通过，后者再次超时后单项 116.955 秒通过。耗时接近上限，尚无稳定延迟保证。按用例去重，合计 479 通过、42 跳过，不含消费端与 Android。临时服务均已结束 |
| 文档 | 严格构建首次发现中文 Shell 锚点缺失，修正后通过。双语 47 对页面内容检查、96 个指南页面、27 个 API 模块及 7 个工具测试通过 |
| 未证明 | 真实厂商付费和缓存规则、跨进程预算事务、任意断电恢复、实体设备上的进程组清理与长时保活、禁网与 UID 隔离。需要硬隔离的宿主应拒绝未知适配器。用户资料、记忆来源、自动整理及跨轮次投递留在总 GOAL |
