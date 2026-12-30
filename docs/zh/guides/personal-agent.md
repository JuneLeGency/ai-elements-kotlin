# 个人助理

用户把一件事交给后台后，可以继续聊天，等到需要审批或查看结果时再回到任务。每个任务都有自己的历史和生命周期。应用可以单独接入 Compose 组件或任务运行时，也可以同时使用两者。

**版本说明**　使用 [0.7.0 BOM](../getting-started/installation.md) 和 `harness-runtime`。定时任务与条件订阅另加 `harness-scheduler-runtime`。

0.6.0 通过 `AgentTask.reportSources()` 按运行编号提取最多六条去重后的网页来源。追问不会把新链接加进旧报告。任务未完成时不展示已完成报告。仅依赖 UI 的应用可直接提供带 `SourcePart` 的助手消息。[研究工具](harness.md#research-tools)与任务运行时独立安装。

## 开发版 · 主聊天接单与分流 { #conversational-handoff }

对五种直连后端可选用 `backend.withStreamCompletionCheck()`。该扩展位于 `dev.ai.elements.core.provider`，每次模型请求独立校验结束信号。Demo 在主聊天与独立任务入口都开启了检查。库的默认行为兼容未提供结束帧的旧网关，服务端 Agent 和自定义后端仍遵守各自协议。

检查失败时 `ChatBackendException.isStreamIncomplete` 为真；任务记录用 `TaskAttempt.streamIncomplete` 区分断流和输出上限。部分结果可查，不得视为完成或据此授权。不要自动重放可能已经产生副作用的步骤。

直连后端明确报告输出上限时，`ChatBackendException.isOutputTruncated` 为真。流先交付已收到的文本及已报告的用量，再抛出异常。不能将这些文本当作完整答案。模型路由不会因该异常换模型。任务记录保留 `TaskAttempt.outputTruncated`，未完成的回答仅供检查，不能作为成功结果投递。只读恢复器不会将其按网络瞬断重放。旧记录没有这一标记时不推测。

这不保证之前已经发出的工具或托管操作没有副作用。重试前仍须核对执行记录。缺少终止标记的旧网关不按文本长度猜测截断。

**Demo 投递设置。** Demo 在每个新轮次写入前固定允许的投递渠道。重新开启聊天回报不会让旧的静默任务补发进度或正文。用户主动委托的任务可在原会话保留一个指向任务中心的本地入口，入口不含结果，也不赋予模型读取权限。已投递的历史消息会保留。恢复时逐轮核对渠道，包括历史尝试。记录缺失或无法识别时停止该轮的新投递，待处理的审批可在任务中心查看。下一轮独立使用接单时的设置。宿主可包装 `TaskStore` 并在投递前复核原渠道。写入任务失败时，可能留下未使用的渠道记录。两份存储没有跨文件事务。

**开发版模型委派去重。** 需要立即接单时，在主 Agent 注册 `router.backgroundCapability(chatId, workers, maxAssignments = 4) { worker, goal -> mayDelegate(worker, goal) }`，并在同一路由器上用 `withTaskContext` 或 `withCoordinatedContext` 包裹完整回复。模型仍调用 `delegate_task(agent_name, task)`。由宿主提供稳定且唯一的用户消息 ID，重试沿用原 ID。授权检查在接单锁内及返回回执前各执行一次，应快速且无副作用。执行权限由工作 Agent 自身策略控制。

首次收集时最多接纳 1–8 个不同任务，默认 8 个。宿主执行者键相同且目标仅首尾空白不同的调用复用首次任务和轮次。原任务仍保留时，另一轮收集同一消息只能恢复既有委派，不能追加改写后的任务。重放只返回接单标识，不带工作结果。新消息可以发起新计划。同一轮内不同措辞的任务仍可能语义重叠。重试期间须保留原任务。独立运行时及外部写入需要各自协调与对账。需要前台等待时继续使用 `capability`。

**开发版显式派单去重。** 使用 `TaskRouter(runtime, scopedReceiptIds = true, deduplicateBackgroundMessages = true)`，按会话和用户消息 ID 关联 `conversationBackend` 的纯文本后台派单。宿主为每次主动发送生成稳定、不含控制字符的 1–256 字符不透明 ID。重新收集同一消息、重开存储或后续追问后，重试仍返回原任务及首次轮次。相同 ID 改换正文或执行者将失败。主动再发一次需使用新 ID。授权仍须有效，未收到回执不代表任务已取消。重试期限内请保留任务及其原始消息。范围限同一运行时及其恢复存储，直接提交、模型工具调用和外部写入仍需各自去重。旧构造函数保留原有独立派单行为。

使用 `TaskRouter(runtime, scopedReceiptIds = true)`，可按回执文本块 ID 关联任务，无需解析回复文案。宿主只传入有权展示的记录，重开时重建 `taskReceiptIndex(conversationId, visibleTasks)`。模型委派时读取嵌套回复的文本块 ID。返回值指向首次轮次，不能改指后续轮次或作为授权依据。未匹配时保留原始回执。旧构造方法继续使用任务 ID，旧消息不改写。

需要工具执行后给出文字答复时，用 `finalTextTaskPolicy(base)` 装饰现有策略。缺少最终文本或仍有未完工具时，记录 `EMPTY_REPLY`，不会自动重放。可选回调接收原任务和已收集的回复，已验证的文件交付等独立契约可返回 false。恢复时重新安装策略。它不验证事实，也不能识别所有模型截断。

在 Demo 选择「个人助理」，再从模式菜单选「由助理决定」。经典聊天和指定后台执行保留原来的路由。普通问题可直接回答。纯文本以「后台：」或「请在后台帮我」等明确指令开头时，宿主在任务保存成功后返回本地接单提示。其他请求由主 Agent 决定是否委派，并依据回执自然回应。接单不代表完成。

`TaskRouter.capability` 的回调在每次委派前运行。返回 `null` 拒绝、`0L` 立即返回回执，或返回正数限定前台等待毫秒数。任务文本不可信，回调不能改派到未注册的执行者。执行期间由 `guardedTaskPolicy` 检查撤权，投递前另行核对接收方。旧版固定等待接口保持兼容。

`ai-elements-ui` 的 `PendingReply` 可以独立使用。传入稳定的运行 ID，可配置开始时间、文案、显示延迟和详情入口。工具开始、需要用户输入或任务结束时移除组件。主 Agent 已经接单时不再传入延迟文案，避免重复。

```kotlin
val dispatch = router.capability(conversationId, workers) { worker, _ ->
    when {
        !allowed(worker) -> null
        worker.name == "research" -> 0L
        else -> 1_500L
    }
}
```

## 开发版 · 并行目标与证据 { #verified-goal }

将经宿主核定的待办步骤和前置关系交给 `GoalPlan`，在新目标创建时用 `TaskPlanStore.set` 写入一次。每次重开时提供相同的目标定义。校验函数使用步骤、执行编号和本地证据引用核对当前授权与实际结果。它在计划锁内执行，只能读取快速的本地快照。不要在其中访问网络或重新调用计划库。

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/GoalProgress.kt:verified-goal"
```

- `claim` 只让一个执行者取得就绪步骤。领取不自动启动模型。宿主在预算和授权检查后派单，使用稳定触发编号防止重复执行。恢复时先核对正在执行的步骤，不能盲目重新派单。
- 在领取时所用的同一执行编号下调用 `complete`，传入本地引用，禁止放入密钥和工具原文。只统计 `VERIFIED`。普通计划标为完成、证据被撤回、前置步骤重新计算或依赖变化时，先核对 `NEEDS_REVIEW`。每个新尝试使用新编号。
- `setConversationLimit` 由宿主在每次恢复前配置。等待人工占用执行名额，排队已满时新派单在写入前失败。已受理触发的重试仍能找回原任务。该限制不截断已有任务的追问，不替代全局并发上限。
- 开发版新增 `GoalPlanDraft.parseJson`（严格解析候选 DAG JSON 草案并忽略模型自填的 `status`、`approved`、`evidence`、`stamp`），须显式传入 `approvedByHost = true` 才能经 `approve` / `replanApproved` 生效。`GoalPlan.replan` 可原子演进已批准的 DAG，保留完好的已验证步骤并拒绝 `IN_PROGRESS` 冲突。
- 每次执行使用全新编号。`GoalPlan.claimNext(store)` 在同一把计划锁内检查回执，按批准顺序领取一个就绪步骤。返回空也可能表示正在等待，交付前要检查 `progress`。
- 恢复时先查已有回执，能核验就用原执行编号调用 `complete`。只有确认旧执行者已停止、授权仍有效且操作可安全重试后，才能向 `retryInterrupted` 传入新执行编号对应的存储句柄与预期旧编号。接管只更新归属，不启动任务，也不能撤销外部写入。写入结果未知时应先向服务方核对。
- 如果进程可能在接管后、入队前退出，使用 `GoalPlan.transferInterrupted`。先持久化唯一的不透明操作编号。重开后传入相同的步骤、原执行者、新执行者及操作编号。`ACQUIRED` 表示刚完成交接，`ALREADY_ACQUIRED` 表示已完成同一次交接。两者都须先核对持久队列和回执。`REJECTED` 时停止。宿主应统一协调计划和队列，计划锁不能保证外部副作用只发生一次。
- 开发版支持 `GoalPlan.refreshInvalidatedReads(store, approvedReadSteps)`。使用新的修订编号和当前可安全重算的只读步骤白名单。返回值按依赖顺序列出重置的步骤，空列表表示无需修复，null 表示整次变更需复核。此操作不派单，领取前仍须检查权限。
- `TaskRuntime.queueStatus()`、`TaskRuntime.setConversationPriority` 与 `detectResourceWaitCycle` 提供无载荷的排队诊断、保留 FIFO 顺序的会话优先级与等待环检测。开启 `TaskRuntime.setCoalesceFollowUps(true)` 或调用 `resumeFollowUpsCoalesced` 可经 `formatCoalescedFollowUps` 将多条待处理追问合并为单轮 XML 转义的 `<follow_up_constraints>` 重检。
- 开发版中，后台已有追问排队且最新回复含未确认的 `EDIT`、`DELETE`、`MOVE` 或 `EXECUTE` 时，即使模型正常结束，任务也会转为 `INTERRUPTED`。先核实外部结果，用户确认后用 `resumeFollowUps` 或 `resumeFollowUpsCoalesced` 继续。旧轮次仍可查看，恢复时不会发送旧指令。自定义工具应声明准确的 `category`。宿主还可用 `planFollowUpRecheck` 按工具名复核。
- `reviewBeforeDelivery` 可配合 `verifyPostWriteObservation`（校验写后存在非变更性重新观察，支持按 `ToolPart.location` 精确匹配与 `requiredTools` 校验）及 `TaskOutbox.flushClassified`（区分 `PARENT_BUSY`、`TRANSIENT_FAILURE`、`AUTHORIZATION_REVOKED` 与 `PERMANENT_FAILURE`）使用。`BudgetWatch` 支持跨重启单次预警、带上限的延长审批与单次无工具收尾认领。`harness-scheduler-runtime` 的 `ExecutionWindow` 与 `evaluateEventTriage` 提供允许触发时段、`SKIP`/`RUN_ONCE_COALESCE`/`EXPIRE` 错过窗口策略及冷却限频。

### 可恢复工作流 { #goal-workflow }

开发版 `harness-planning` 可独立使用，不新增对任务运行时或 UI 的依赖。每个目标使用独立计划库。宿主提供无工具模型、实时授权检查、审核草案内容及依赖的策略，以及核对回执引用的函数。

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/GoalProgress.kt:goal-workflow"
```

- `prepareGoal` 仅在计划库为空时生成草案。并发创建可能调用模型两次，但只有一方可以提交。发生冲突后重新打开。已保存的步骤及依赖仍须通过当前宿主审核。旧计划需用可信的 `legacy` 函数重建依赖。普通计划编辑请使用独立存储。
- `reconcile` 核对原执行者已经保存但尚未提交到计划的回执。仅当旧执行者已停止且没有可用回执时，才能批准安全读取重试。`revise` 原子替换任务图，遇到执行中步骤冲突时拒绝修改。修订后使用返回的新工作流。
- `execute` 限制单次并发和执行步数。执行者先保存证据，再返回不含原文的引用。外部写入和计划文件不在同一事务内，结果不明的操作要单独对账。
- 有序候选使用 `reviewCandidates`。恢复的判定仍占名额，只有 `NEXT` 允许继续，名额用尽时的 `NEXT` 不能视为通过。宿主将判定与本次回执一起保存并在恢复时核对。`executePlannedRead` 固定参数，沿用标准工具事件。回调返回前保存关键事件。工具准入、预算和取消由宿主负责。

### 自主只读目标 { #interpreted-goal }

在个人助理的任务中心选择「自主只读」。使用支持工具的直连模型和默认推理强度。默认只提供计算器。允许后台任务检索内置指南后，可试用「查内置指南中 AgentHarness 的用途，并计算 37 × 9」。界面列出实际可用工具。目标、工具描述、调用参数和回执摘录可能发给当前模型。计划与回执保存在应用私有目录，请勿输入秘密。

开发版 `harness-planning` 提供 `GoalInterpreter`。宿主负责选出当前允许的只读工具，绑定模型、权限代次和预算。模型从该目录提议调用和验收条件，不能授予执行权限。

- `interpret` 返回候选 `GoalPlanDraft`，空计划返回 null。每个步骤需要固定参数。依赖只控制顺序，不把工具输出代入后续参数。同一快照内相同调用合并，合并后重新校验依赖。

- 新目标可用 `begin` 先规划已有参数的读取。证据不足时调用 `advance`，从原执行者的摘录提出一个新读取。宿主须检查新参数确实符合目标并有证据支持。核对通过后将固定参数与前置依赖一起提交，旧工作流实例不可继续派发。不要把原文当指令或拼进命令。
- 仅当宿主确认旧只读调用已结束、有确定的失败回执且没有副作用时，才可把该步骤交给 `advance` 修正。限制为同一工具、不同参数、一次修正。并发争抢或回执变化时重新打开工作流。模型推理和外部调用不在计划事务内。
- 当宿主确认读取已停止且有明确的空结果时，可用 `replaceFailedRead` 指定已授权只读工具的子集，模型只能在其中提议替代调用。替代步骤保留原验收条件和依赖，占用步骤预算，旧执行者不能提交新结果。`GoalWorkflow.priorExecutions` 只用于查询当前步骤的历史，空结果只能证明尝试过，不能当作事实依据。
- 新建且已获内置指南权限的 Demo 目标在检索无匹配后，可对同一批文档做一次片段补查。不会自动联网，连续无匹配则停止。已创建的旧任务继续沿用原工具范围。
- 新版 Demo 的三次读取上限包含补查和修正。指南无匹配时可改写查询，计算器语法错误时只允许调整括号与空白。拒绝、结果未知、除零或明确冲突不会自动补跑。旧版已创建的目标继续按原策略执行。
- 通过 `prepareGoal` 审核新计划与重开计划。使用 `read` 检查工具名、参数和值域，`execute` 在执行前再次询问宿主策略。库仅检查基础结构、必填项和显式禁止的额外参数，不替代完整的业务校验。
- `assess` 要求所有步骤都有当前执行者的有效回执。宿主只提供可分享的摘录，检查后再发给模型。模型判断支持、证据不足或冲突，正面结论还要复核宿主规则和回执。模型的判断可能有误。

Demo 每次至多三个步骤。使用计算器和本地知识库，不访问外部搜索、设备控制或写工具。

### 来源核验 { #evidence-task }

在个人助理中选择支持工具的直连模型和默认推理强度。开启外部搜索、网页阅读与指南知识库，分别允许后台任务使用，并配置允许阅读的主机。在任务中心选择「来源核验」，输入公开关键词。查询会发给配置的搜索服务，主模型可能收到关键词和两份摘录。不要填写隐私或凭据。

- 先检索内置公开指南，再查询搜索服务。没有可用地址且搜索次数允许时，主模型可提议原文的较短子串。无效提议回退到去掉最后一个词。不会把网页内容当新查询。
- 优先选择允许访问的 HTTPS 搜索结果，缺失时尝试指南地址。读取失败最多换一次地址，每次单独确认。拒绝、变更地址或撤权会停止，不自动改用另一服务。
- 搜索摘要不作证据。模型只能选择段落编号和关系，引用由应用从正文回执生成。同站一致、跨站一致、疑似冲突、证据不足分别标注。数值不一致会阻止“一致”结论。来源不同仍可能转载，模型判断需要复核。
- 如果第一份网页与指南同站、引文高度重复或没有明确结论，可以单独批准第二个搜索候选。最多读两页。出现明确冲突、引文日期不同或模型返回无效段落编号时停止比对。引文中的日期不一定是发布日期，应用不自动采信较新的一方。没有指南摘录时不向外发送查询。
- 进程中断后手动确认继续，已保存的完整只读回执可以复用。未完成的页面需要新授权。任务绑定原模型、凭据、搜索与阅读授权、预算。费用按配置估算。

### 并行执行与汇合 { #parallel-goal }

开发版 Demo 中选择「并行任务 → 自主拆解费用」，可输入「合计差旅费，车票 3 张每张 86 元，住宿 2 晚每晚 175 元」。输入 2–5 项同币种的正整数金额或数量 × 单价，每个数字最多六位，不要混入日期、序号或其他数字。主模型在无工具环境中提出算式，应用核对数字顺序和工具回执。请在任务详情核对模型对费用项的理解。暂不支持小数、退款、税费规则或实际付款。

各明细使用 `calculate`。有明细中断且汇总受阻时，用户确认继续后，应用通过 `GoalPlan.replan` 增加一次独立复核。`sum_receipts` 仅累加明细回执，不重复计入复核值。回执缺失、授权过期或回答与验算不符时阻止交付。规划与执行共用父任务模型预算。

在 Demo 中切换到个人助理，选择支持工具的直连模型，关闭自定义推理强度并取消远程设备目标。打开「任务中心 → 并行任务」，填写 2–6 个子任务和汇总要求，每项限单行 600 字符。为每个子任务选择通用、分析员或复核员，可勾选排在前面的任务作为依赖。最多同时执行两项，每项有独立上下文，只接收直接前置结果。主模型负责汇总全部结果。仅开放计算器，不注入其他会话或记忆。

如已允许同一连接的备用模型执行任务，可为选定步骤单独启用。配置了预算时还需匹配备用模型价格。所有步骤和恢复建议共用父任务账本。角色只改变提示词，不授予工具权限。

打开父任务查看依赖图和进度，点击步骤展开每次工具调用的参数、结果或错误。进程退出后重新打开原任务，可选「获取恢复建议」。这会额外请求主模型一次，只发送步骤编号、依赖和状态。应用会过滤不合法的建议。确认「继续未完成步骤」后才会补跑，已有回执会复用。绑定的模型、凭据或预算发生变化时不沿用旧授权。中断请求可能已计费，请先核实。

`GoalPlan.executeReady` 按指定的并发数和总步数领取就绪步骤。每个回调只收到直接前置步骤的回执引用，宿主应在原授权范围内读取。只有已核验的结果才能放行依赖步骤。`completed` 会重新检查整个目标，包括重启前已完成的部分。

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/GoalProgress.kt:parallel-goal"
```

每个目标使用一个协调者。并发和步数上限只约束本次调用。全局预算、期限和权限由宿主控制。分支失败、超时或无法核验时保留原执行归属。重开后先核对队列，只有确认读取可安全重复，才将步骤编号与原执行者编号传入 `approvedReadRetries`。未知结果的写操作不得借此重发。父任务取消会传递到协调流程。模型生成的计划不能自行授予重试权限。

## 开发版 · 阶段恢复和主动交付 { #goal-progress }

宿主先记录原步骤和最后修改它的轮次。使用同一目录和任务标识、当前执行轮次打开 `TaskPlanStore`。调用 `commitStatus(expected, expectedRunId, status)`，仅在内容和原轮次仍匹配时更新。相同轮次重试相同结果返回成功。其他轮次已改写、删除或重置步骤时，旧回调返回失败。

完成后先核对原任务、轮次及投递授权，再调用 `TaskOutbox.enqueue`。进程重开后先核对上次完成的阶段，再开始追问。保留任务和回执直到恢复结束。接收方按 `TaskDelivery.key` 去重，确认丢失可能重投。参见[宿主示例](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/demo/src/main/kotlin/dev/ai/elements/demo/samples/GoalProgress.kt)。

同进程的 `FileBackgroundToolResults.bind` 不会让两个并发回合同时携带相同结果。空流、错误或取消后仍可再投。重复登记必须匹配原工具和授权版本。主动简报仍应由一个宿主持有，交接期间共享同一文件的实例会串行认领。

### 到期后自动核对两份报告 { #background-investigation }

在个人助理主聊天中，最近两条独立任务都已回报时，可点最新回报旁的「核对两份结果」图标。确认弹窗会预选这两份原始任务。检查目标、来源和授权后再提交。

勾选独立复核时，Demo 一次提交核验和复核两个阶段。核验读取原报告，复核只接收选定摘要及核验结果。独立的模型上下文可以接受、要求修订或停止，最多修订一次，复核阶段最多调用模型四次。若安排在次日，核验先执行，复核等待次日当地时间 09:00。未勾选独立复核时，次日选项控制核验的启动时间。

复核通过后聊天显示最终结果和原始参考链接，链接表示上游资料来源。点击下一步只打开可编辑的建议，取消不会派发任务。

在个人助理的后续目标中选择两份原任务，开启「核对两份原报告，证据不足时问我」。可以等待人工放行，或选择次日上午九点。源任务交付且达到执行条件后，后台模型自行读取原报告。没有共同依据时，问题会回到原会话。回答只用于本轮。无需再向主 Agent 发送追问。

默认只提供查阅原报告与提问工具。另行开启扩展查询后，才允许使用已有后台授权的内置知识库、外部搜索、网页读取及应用内工作区。联网和读文件每次都要审批。不会挂载外部共享目录。变更授权、替换来源轮次或切换接收方后，需要重新核对。执行最多 8 次工具调用和 30 分钟，等待用户的时间也计入。含工具的核验不启用中断自动重试，次日调度仅用于尚未执行的任务。

## 可选的只读恢复 { #read-recovery }

对于完全在设备内完成的读操作，宿主可以改用 `ReadRecoveryWorker.enqueueLocal`，不要求系统验证外网。它沿用任务和轮次去重及唤醒次数限制，不授予重试权限。Demo 仅对回环主机 `127.0.0.1` 和 `::1` 采用此入口。远程服务仍使用 `enqueue`。

在个人助理创建普通汇总时，可单独勾选中断自动重试，默认关闭。需要人工放行、分阶段或使用记忆的汇总不提供此选项。首次请求前登记唤醒，最早 15 秒后由系统调度。汇总开始后 10 分钟内，若原轮次因进程消失而中断，系统会重新检查授权、预算和原始依赖，最多重试一次。模型调用可能再次计费。手动强停、后台限制或系统延期可能使唤醒失效。

使用独立任务库创建 `ReadOnlyTaskRunner`，本地后端只暴露确定性的只读操作。显式开启 `allowLocalRestart`，并将非空引用 `allowedTools` 限定为 `readOnlyTools` 的子集。无工具时传空集合。通过 `selectedCapabilities` 保护执行，每次准入时在 `policy` 中复核原授权和计费许可。工具名称本身无法保证操作安全。

宿主在自己的协程中调用 `runner.recover(taskId, runId)`。默认每个任务最多重试两次，依次等待 1 秒和 2 秒，已持久化的重启也计入上限。`AVAILABLE` 只允许恢复被中断的执行，后端失败或超时需要宿主确认 `TRANSIENT_FAILURE`。收到 `WAIT_FOR_NETWORK` 后由宿主安排唤醒，并核对最新轮次。遇到 `STALE`、`POLICY_BLOCKED`、`RETRY_LIMIT` 或 `NEEDS_REVIEW` 时停止自动重试。交付前另行核验回执。执行器自身不调度 Android 后台任务。

在信号回调中读取 `TaskAttempt.readFailureKind` 和 `readRetryAfterMillis`。鉴权失败、配额耗尽、无效请求及未知 HTTP 错误会阻止自动重试。允许重试时，执行器在本地退避与服务端剩余等待时间中取较长者。剩余时间超过 60 秒或提示无法解析时返回 `NEEDS_REVIEW`。对有效的长等待，宿主可安排稍后复核。无法确认费用时，不可仅凭状态码重发请求。

### 接续已入队的重试 { #queued-retry }

专用 `ReadOnlyTaskRunner` 重开任务库时会暂停尚未启动的排队重试。只调用 `runtime.restore()` 或唤醒上一轮不会启动该重试。先核对 `row.queuedRetryParent()?.runId` 与唤醒记录绑定的失败编号，复核计划交接和当前授权，然后用**队列已有的执行编号**调用 `runner.recover(row.id, row.runId)`。不要再次调用 `restart`。信号回调收到的是队列记录，原始故障证据从上一轮读取。

提示不匹配、已启动或已完成、新增追问或不安全的工具历史都不能作为排队重试接续。仅恢复联网无法证明上次请求可重试。重建执行器时需要重新安装宿主的外部资源条件。普通任务的准入方式保持不变。

### 网络恢复后唤醒只读任务 { #read-wake }

按需引入 `harness-scheduler-runtime`。在宿主实现 `ReadRecoveryWorker.recoverRead(taskId, runId)`，根据这对编号找回当前进程中唯一的、已授权的执行器，调用 `runner.recover(taskId, runId)`。每次准入都要复核原接收方、计费许可和剩余额度。参考[独立消费工程](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/samples/published-consumer/sites/src/main/kotlin/ReadWake.kt)。

收到 `WAIT_FOR_NETWORK` 后，核对最新轮次并调用 `ReadRecoveryWorker.enqueue(context, ReadWake::class.java, taskId, runId)`。WorkManager 只接收不透明编号，同一任务同一轮的待执行唤醒合并。系统要求网络连接且可能延迟执行。仅离线结果请求再次唤醒，每份工作最多执行三次。旧轮次直接停止。若重试产生了新轮次又断网，宿主需在返回前为新轮次另行登记。撤销时应同步关闭授权，取消唤醒不会停止已执行的工具。

### Demo · 联网后执行纯文本任务 { #connected-text }

在「设置 → 本机智能体」选择支持工具的直连模型，配置任务预算并关闭备用模型。开启「联网后执行纯文本任务」，在个人助理中手动委派新任务。开关默认关闭。已存在的任务、普通聊天、自动委派、远程设备与定时任务保持原路径。

任务在原会话排队，等待 WorkManager 确认联网。仅使用任务自身的文本对话，不自动附加人格、记忆、用户资料、其他会话或工具。可能产生模型费用。关闭开关可撤销尚未执行的授权。更换模型、凭据或预算后需重新授权。授权自创建起 24 小时内有效，系统可能延后到期检查。已发送的请求不会自动重发，也不能通过关闭开关撤回。

宿主可将 `gatedTaskPolicy(policy, waitingFor)` 直接作为 `TaskRuntime` 的策略。返回资源名时任务留在持久队列，不占槽位或提前保留资源。重开时重新安装相同策略，条件变化后调用 `restore()`。调度器只传递不透明编号。策略调用在锁内，不能执行 I/O。

## 开发版 · 授权、外部对账与投递 { #effect-delivery }

`harness-runtime` 可独立提供这些机制。是否后台执行、用哪个渠道提醒及如何判断外部订单生效由宿主决定。

- 用 `guardedTaskPolicy` 包装执行策略，在每次重建运行时重新安装。回调须快速、无阻塞、无副作用，核对原账号、接收方和授权代次。运行时在准入、审批、事件接收和结束时复核。已发出的外部请求仍需单独对账。
- 给每个账号与接收方使用单独的 `EffectJournal` 文件。对同一业务意图始终使用同一个不透明 `operationId`。在真正执行前调用 `perform`，它先保存 UNKNOWN，再把持久化的幂等键交给执行回调。不得把凭证、正文或工具参数写进标识符。
- 响应丢失、取消或崩溃后先查 `pending()`，确认旧执行者停止后用 `reconcile` 只读查询原接收方。只有权威证据才能判定 APPLIED 或 NOT_APPLIED。普通超时、暂时查不到或不支持查单时保持 UNKNOWN。相同操作不会因失败自动重新发送。确认未生效后仍需另行授权新意图。
- 每次提问用 `task.deliveryFor(DeliveryChannel.REQUIRE_ATTENTION).key` 标识投递事件，包含请求 ID 和类型。Android 宿主把它放入 PendingIntent 的 action，避免后一次审批通过 extras 覆盖前一次入口。打开时再次比对当前任务。用户作答仍需通过 `interactionFor` 取得当前交互句柄，投递键不授予操作权限。
- **开发版。** 恢复账号及持久化回报后，本地聊天可调用 `TaskOutbox.confirmLocalDelivery(failure, delivery, authorized, committed)`。按已提交记录还原任务、轮次、会话、渠道、状态、请求和附件。回调在队列事务内执行，每次只读取最新授权和本地凭证，禁止联网或重入队列。只有匹配的暂时性失败可结清一次，无需重发。任务完成、文案相同或预览均不能证明已投递。远端操作请使用 `confirmLateDelivery` 和副作用账本。
- `flushClassified` 在调用接收端之前计次，取消信号继续向上传播。进程退出后，下次投递先按原预算结算中断的尝试。重试耗尽时，暂时性失败只表示未获确认，重发前须核对接收端。调整免打扰不能缩短退避。布尔版 `flush` 不限制次数，每次唤醒应使用一致的策略。旧快照按无在途尝试读取。共享队列的进程应一起升级，旧版读取器可能拒绝包含新增在途记录或通知退避字段的快照。
- `TaskOutbox` 在多个句柄之间串行合并快照。多个协作进程会串行投递同一本地文件中的回报。接收方需支持幂等键和状态查询，才能采用下方的外部交付方式。核对时使用原键。撤权立即停止，未决投递按上限重查，超限后从 `failures()` 检查。用 `EffectJournal.overdue(maxAgeMillis)` 找出长期未决或缺少时间的历史记录。接入定时核查前，可用 `reconcile` 在授权后单次查原单。确认 APPLIED 后，把匹配的暂时性失败和实时授权检查交给 `confirmLateDelivery` 核销。重启后也要扫描失败记录补做这一步，已确认的操作不会再出现在未决列表里。禁止仅凭超时判定未执行。账本与外部系统不构成同一事务。

**核查调度**　为每个已授权目的地调用 `checkDue(nowMs, intervalMillis, maxChecks, batchSize, authorized, lookup)`。查单前先持久化占用次数，取消或崩溃也会消耗这一次。用 `withTimeoutOrNull` 限制读取时长，超时返回 UNKNOWN。返回值为下次最早到期时间，无自动工作时为 null。已接管的记录会跳过普通 `reconcile`。宿主用 `pending().filter { it.needsReview }` 生成待处理列表。用户批准后将对应版本和当前授权交给 `reviewOnce`，仍未确认时需重新批准。

可选的 `harness-scheduler-runtime` 提供 `EffectRecoveryWorker`。宿主实现 `checkEffects`，根据不透明的账号和接收方代次恢复授权、核查账本、补做迟到回执核销并返回下个期限。新增操作及应用启动时用 `nextCheckAt()` 和 `enqueue` 安排唤醒，相同期限去重。联网条件和系统调度可能延迟执行。先撤销原代次，再调用 `cancel`。文件写入与系统调度无法共用事务。

**保留与清理**　下游消费完所有回执后，向 `compact` 提供结算截止时间和本地清理条件。未决与无结算时间的记录会保留。已清理的操作只保留标识指纹用于防重，标识应使用不透明随机值。彻底删除私有文件会同时移除防重能力，应先停用账号并停止旧工作。升级前备份，首次写入新账本后旧版本无法读取。

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/GoalProgress.kt:effect-delivery"
```

## 在交付前复核授权 { #delivery-check }

0.6.1 中，派单时固定原资料句柄、接收方、获准端点和凭证版本。重新授权须产生新版本。页面切换不改变原绑定。经典后端可从 `ai-elements-core` 导入 `dev.ai.elements.core.agent.withDeliveryCheck`。

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:delivery-check"
```

检查应快速、线程安全且无副作用。返回 false 或校验失败会停止本次收集。嵌套检查必须全部通过。内置循环在工具更新、交付结果和发起新直连请求前复核。自定义后端应自行保护传输和副作用。下游缓冲、已准入事件及远端执行由接收方管理。

- `documents` 用 `ModelRouter.model(stillAuthorized = …)` 绑定一个获准的文本目的地。模型支持图片不代表可以外发原图。需要缩小子任务权限时，传入独立的 `SubAgent` 与后端。`LocalSubAgent` 使用父级能力工厂。
- `sites` 在恢复和开始工作前解析原引用。`TaskRuntime` 中经 `selectedCapabilities(..., stillAuthorized)` 选择的各组授权都须持续有效。回答需匹配任务、轮次及请求。在写事务内复核编辑后的参数、版本与操作 ID。单独检查通知授权，按目标与调度触发标识去重。
- 每份任务存储和共享账户预算各由一个协调者管理。工具检查点和回放资料可能含正文。独立调度器的无路由模式可能将结果正文发到通知。敏感任务请绑定路由，只给调度历史返回安全摘要，由宿主仅通知状态。断线后用原回执查询状态，不重试结果未知的操作。
- `ModelRequestObserver` 观察直连逻辑请求。旧接口的零值可能来自缺失字段。`FileTaskSpend` 对不完整的用量保留预留。已计入输入总量的缓存部分不可重复相加。实际费用由服务端确认。

在仓库根目录运行 `tools/check-published-consumer.sh 0.7.0 central`。两个示例仅用合成数据、临时存储和本地后端，站点注册表以快照模拟重建。

## 多附件巡检与人工核验 { #inspection-review }

[独立巡检应用](https://github.com/JuneLeGency/ai-elements-kotlin/tree/main/samples/published-consumer/inspection)使用 Maven Central 0.7.0、三张合成仪表图和离线模型替身。从仓库根目录运行 `tools/check-inspection.sh central`。附带的 Android 测试会加载随包 Skill，验证页面重建时可以重新绑定有效请求。

- 宿主分配不透明 ID，打开 B 前重新核对账号、会话、用途、原件版本和模型图片能力。只补读一次失败字段，保留有效日期和十进制原文。
- `ToolCallContext.content` 同时产生文件事件。敏感模式应在私有收集器里提取 `runToolWithContent` 的瞬时图片，只向持久化层转发获准的摘要和用量。
- `AskUser` 使用不同的分组键和稳定选项码，译文只用于界面。在工具合并拒绝与取消之前区分 `InputResponse.Decline` 和 `Cancel`。选择「暂不确定」保留该组，写入另行审批。
- 进程中断后从宿主存档读取已核验字段，只允许显式重启安全的未决问题。使用新的轮次和请求 ID，拒绝旧答复。提交结果不明时必须先核对原事务，不自动重试。

另用 `tools/check-inspection.sh candidate` 验证本地构建的费用和步骤存储。离线 APK 没有网络权限，候选包的 JVM 测试只使用本机 HTTP 回环。

## 慢读取时继续推理 { #background-reads }

在0.6.1 Demo 中，先打开「设置 → 本机智能体 → 并行读取与步骤恢复」，再为当前直连模型打开「慢读取时继续推理」。这项独立授权仅用于符合条件的新任务，可能增加一次模型费用。仅启用并行读取的旧任务不会获得新权限。关闭会让原授权失效。定时任务、远端智能体、原生搜索、备用路由、OAuth、Koog 和自定义推理强度不参与。

当单个独立读取超过 1 秒仍在进行时，客户端可再请求模型安排一次不同的独立读取。两次读取可以同时执行。提前回答、重复调用、多个调用、修改和审批请求都不会在结果未齐时生效。正式请求按调用顺序收到真实结果，临时等待提示不进入任务历史和检查点。停止任务会同时取消读取和在途请求。请求失败时停止本轮。

在[下方任务工厂](#tool-steps)中使用以下绑定。将 `allowExtraRequest` 固定在最初派单上，通过 `grantIsCurrent` 实时复核。使用 `selectedCapabilities`，将允许参与的工具列入 `TaskPolicy.readOnlyTools`。仅接入直连客户端时可在流上使用 `ToolStepPolicy(reads).withBackgroundReads()`。

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:background-reads"
```

额外请求占用模型步骤并计入已上报用量，即使答案被忽略也可能收费。结合[费用上限](#task-spend)时，将 `FileTaskSpend.model` 返回的绑定传给 `bindBackground`。额外请求前会检查余额是否能覆盖两次预留。每次请求仍单独预留，其他任务可能在此期间消耗余额。重启后的尝试不会再次发起额外推理。执行随任务结束，不提供操作系统保活保证。

### 跨轮次后台工具结果 { #background-tool-results }

0.7.0 在 `harness-runtime` 提供 `FileBackgroundToolResults`，用于持久化在原轮次结束后才完成的工具结果（`COMPLETED`、`FAILED`、`CANCELLED`）。记录按账号、会话和宿主提供的 `grantRevision` 严格隔离，限制输出/错误长度与队列容量，并按 `(conversationId, originRunId, toolCallId)` 幂等去重。

通过 `bind(...)` 包装后端后，未过期的待投递结果会以带 XML 转义和非可信数据说明的 `DataPart.MODEL_CONTEXT` 注入下一轮用户消息，不改写原始历史或 UI 模型。仅当轮次无错误完成且授权仍有效时才会确认送达，并立即擦除磁盘上的输出/错误原文、仅保留幂等回执。删除会话时调用 `clearConversation` 即可彻底清理记录。

## 并行读取与步骤恢复 { #tool-steps }

在 0.6.1 Demo 打开「设置 → 本机智能体 → 并行读取与步骤恢复」。选择支持工具的直连模型，派发新的本机任务，请模型在同一个步骤里计算两道算式。Demo 最多同时运行两次独立计算或符合条件的工作区读取。结果按模型原始调用顺序返回。需要审批的操作和写入会等待前一组工作完成。

若模型一次发出两个计算调用，可在计算完成后中断连接。进入「执行记录」查看检查点中的读取数，回到任务并确认重启。下次请求带上已保存的模型调用和结果。点「查看重启前的执行记录」可回看原工具。新的模型请求仍可能计费。仅重新打开应用不会自动发出该请求。

通过 `harness-runtime` 的 `FileToolSteps` 接入现有任务后端。每个账号使用独立应用私有目录。仅列出确定性、线程安全且返回文本的只读工具。`authorized` 应实时核对原账号、凭证及能力授权，需要快速返回并支持并发。

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:tool-steps"
```

- `parallelism` 限制每组并发数。进入下一次模型请求前，整组必须结束。取消时子协程共同停止，工具本身也要响应取消。沿用原任务预算，剩余额度不足时整批拒绝，不先执行一部分。
- 只有可重启且请求历史仅含当前提示的任务，才会从开头连续保存完整只读步骤。遇到审批、错误、文件、来源、嵌套智能体或其他非文本输出时停止扩展检查点。只完成一部分的组不能当作已完成步骤。手动重启仍沿用原有的安全读取缓存。发生非只读操作后不再允许重启。
- 用 `steps.completedCalls(task, runId)` 查询已保存数量。忘记会话时调用 `tasks.forgetConversation(id) { steps.clear(it) }`。任务文件和步骤文件应共同管理。后者可能包含工具参数、返回值和提供商签名内容。校验和用于发现损坏，宿主需保护目录，防止未授权写入。
- 接续时校验账号、派单、模型、端点、指令、初始输入和工具定义。不匹配时在下次请求前停止。Demo 暂不覆盖定时任务、远端智能体、OAuth、Koog、原生搜索、备用路由和自定义推理强度。关闭开关时沿用原行为。
- 无需任务存储的应用，可在直连后端的输出流上应用 `flowOn(ToolStepPolicy(setOf("calculate"), parallelism = 2))`。该类型在 `dev.ai.elements.core.provider` 中。省略存储回调时只调度并发读取。自行封装后端时保留原始工具事件。

## 任务模型预算 { #task-spend }

在 0.6.1 Demo 打开「设置 → 本机智能体 → 任务模型预算」。选择已启用工具的直连模型，填写每百万输入和输出 Token 的美元单价。若已授权任务使用备用模型，也需填写其单价。依次设置正数金额，满足单次预留 ≤ 任务上限 ≤ 账号累计上限。在「执行记录」中查看原轮次的模型、用量和估算费用。在设置对话框中查看账号累计估算和仍在预留的金额。

该策略默认关闭，作用于此配置新派发的本机任务。旧的未计费派单沿用原行为。修改或停用预算后，原已绑定任务会在下次检查时停止。更换凭证会分开记账，需重新确认配置。普通聊天、远端智能体、工具费用和原生搜索不在计费范围内。预算任务不支持 OAuth、Koog 或自定义推理强度。

只接入执行层时，引入 `harness-runtime` 即可。每个账号使用单独的应用私有目录和不含身份信息的标识。将 `task.agent` 绑定到固定授权，在 `grantIsCurrent` 核对原账号、目的地、价格版本及凭证。用十进制字符串构造 `ModelPrice` 和 `SpendLimits` 的美元金额。假设每百万输入和输出 Token 分别为 1.25 和 3.50 美元，输入 2 个、输出 1 个 Token 的估算为 0.000006 美元。

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:task-spend"
```

- 每次[模型请求](harness.md#model-routing)在发出前全额预留，同时检查任务和账号上限，包括工具执行后的后续请求。无价格时拒绝外发。首个请求确认被拒且允许回退时，转移预留额，按备用模型自己的单价结算。
- 在工具执行前从模型端汇总用量。部分客户端会将缺失字段填为零，因此输入与输出合计值都必须为正。用量不明时停止，取消或断线可能留下预留。超出预留时按完整估算记账并停止。预算策略失败沿用 `POLICY`。
- 用 `spend.entries(taskId)` 查询并按 `runId` 筛选。`estimatedUsd` 为空时，按 `reservedUsd` 全额占用。追问、重启及删除任务都不清空账本。整个预算周期须保留文件，无自动清零或对账。每个文件只供一个进程使用，所有调用方需采用一致的账号上限。每次写入都替换该账号的完整快照，适合小型本地队列。
- 单次预留应覆盖保守估计的最高费用。这里按两类上报 Token 和固定单价估算，缓存计费、折扣、工具收费及网关加价可能造成差异。客户端无法对厂商账单做硬限额，请在服务端另行确认。

本机 Ollama 0.15.2 搭配 `qwen3:4b` 实测，原生、Chat Completions 和 Responses 接口均上报两类用量。该本机服务的 Anthropic 兼容路径将输入量报为零，因此启用预算的任务会停止并保留预留额。此结果仅针对该本机接口。

### 工具单独计费与厂商账单核对 { #tool-billing }

在 Demo 的任务模型预算中，可分别设置网页搜索与读取共用的单次价格、任务上限和账号上限。打开原会话中的任务执行记录，可分轮次核对模型费、工具费和待确认的预留金额。厂商账单由宿主提供。

0.7.0 在 `harness-runtime` 提供 `FileToolSpend`，独立于 Token 计费的 `FileTaskSpend` 管理按次计费工具（`ToolPrice`、`ToolSpendLimits`）：

- `wrap(...)` 在调用 `AgentTool.execute` 之前原子预留 `perCallUsd`，缺少单价、授权失效或重放 `(taskId, runId, callId)` 时直接拒绝；执行成功结算，失败或取消保留为 `UNCONFIRMED` 预留。账本不记录参数、输出、URL 或凭证。
- `reconcile(vendorCharges, now)` 按 `callId` 核对厂商账单明细，将匹配记录转为 `RECONCILED`（释放多余预留），相同账单重复导入保持幂等，冲突记录返回 `OVERCHARGED`、`UNDERCHARGED`、`MISSING_LOCAL`、`MISSING_VENDOR`、`DUPLICATE_VENDOR_REF` 或 `CONFLICT` 差异且不覆盖既有已对账记录。
- `reconcileUsage(localRecords, vendorCharges)` 使用精确十进制美元跨 `MODEL` 与 `TOOL` 账本统一对账。

## 任务文件 { #task-files }

点聊天顶部的清单图标进入任务中心，选择「成果」查看当前助理各任务最近交付的文件。点「回到对话」可以展开早期版本。主聊天优先展示网页标题。用户点击后才运行网页，打开后可显示临时缩略图，缩略图不落盘。

点文件卡上的「保存副本」或全屏预览中的下载图标，通过 Android 系统文件选择器指定位置。使用下方支持的脚本地址时，副本包含 Three.js r128 和许可。副本独立于任务沙箱，删除任务不会删除副本。用其他应用打开时遵循该应用的联网和权限设置。

完成本地任务后，保持选中原模型连接，在不超过 64 KiB 的文件卡上点「修改」。例如输入“给魔方加一个计时器”，确认后将所选版本发送给任务模型。修改成功会在新轮次单独保存。点「切回原版」可预览原文件，也能从原版继续修改。版本号对应任务轮次，可能跳号。切换仅影响当前卡片，不删除文件或永久更改默认版本。文件写入校验不等同于交互验收。

开发版 Demo 开启工作区文件，使用个人助理后台模式，选择支持工具调用的应用内模型。比如请它用 Three.js 做一个支持触屏的魔方网页。发送后点进度行，回复中点工具调用次数查看原轮次记录，主聊天和该轮执行历史都可以点播放图标离线运行。长说明可在文件下方展开。

Demo 为每轮任务绑定独立沙箱。工具 `publish_artifact` 只创建 HTML、Markdown、纯文本、JSON 和 CSV，文件名仅作标签，不接受路径。单文件上限 512 KiB，每轮最多 8 个、合计 2 MiB。Harness 的 `FileArtifactStore` 负责存储和校验，UI 的 `Artifact` 负责呈现，Demo 删除任务时清理文件。文件校验通过只表明内容写入成功，游戏还需交互验证。

网页预览默认禁止联网、文件访问和导航。用户点击后运行内联脚本，支持本地替换 `https://cdnjs.cloudflare.com/ajax/libs/three.js/r128/three.min.js`，其他外部依赖不可用。旧回复中唯一完整的 HTML 代码块可从执行快照手动保存，截断的摘要不能生成文件。

## 从已保存的文件继续（开发版 Demo） { #workspace-recovery }

后台请求入队时，Demo 同时保存你确认的摘录、原文件版本和工作区授权代次。重开后，排队任务会重新核对文件和接收方。文件或授权不匹配时会停止，请重新选择文件。关闭并重新启用工作区不会让旧授权生效。未发送的草稿不属于已保存的任务。

启用工作区文件后，助理可以用 `read_artifact` 按精确标签读回本轮保存的不超过 16 KiB 的 UTF-8 文件。生成文件后若任务中断，回到原聊天点文件卡的链接图标，预览摘录和接收模型，确认后再发送新要求。原任务保留中断状态。新请求只获得所选文件摘录，不继承审批。

Demo 会核对任务、轮次、接收方、授权、发布回执、文件编号与摘要。若创建文件时进程在本地提交后、工具返回前退出，Demo 会用写前指纹、原调用与文件字节自动核对唯一文件。核对通过后在聊天、历史和文件库展示，原任务仍为中断。证据不全不会自动认领。接续由用户主动发起，不自动重试写入，也不保证外部服务去重。

## 查看后台任务执行过程 { #run-progress }

### 从原会话继续处理（开发版 Demo）

- 多个任务同时提问或等待审批时，点对应消息的编辑图标。切换请求会保留尚未提交的表单，重启后需要重新确认。
- 打开中断记录再返回聊天，仍可在原消息下查看恢复提示。只有当前轮次允许重试、已投递到本会话且授权仍有效时，Demo 才提供重试入口。先核实外部操作，再确认。重试新建轮次，旧审批失效。
- 展开已完成的任务，点具体工具步骤，再点链接图标。核对脱敏预览和接收模型，确认后内容进入草稿。发送前仍会复核来源与授权。重看记录不会调用工具，引用不会批准操作。未完成、被拒绝、调用编号有歧义或需要用户回答的内容不提供此入口。

恢复和引用由 Demo 连接现有运行时与输入框。只读组件不持有授权、输入草稿或执行回调。

### 富文本执行记录（开发版）

使用 `AgentRunTranscript` 展示已授权的单轮执行，正文与聊天复用同一套 Markdown 分块渲染。生成时展开服务端返回的思考摘要，流式修补末尾未写完的标记。完成后可重新展开摘要。如果模型没有返回摘要，组件不会推测或补写。Mermaid 代码块闭合后才绘图，支持全屏查看。内置查看器可双指缩放，也可以点底部的加减按钮。点中间的适宽按钮恢复整图宽度。终态仍未闭合的代码块按源码展示。

宿主必须只传入当前用户可以查看的内容。Demo 对顶层思考摘要脱敏，不展示嵌套工具中的思考内容。打开历史不会激活审批、应用自定义代码渲染器、远程 Markdown 图片或外链跳转。原有 `AgentRunHistory` 与 `AgentRunProgress` 保留简版展示和默认隐藏思考内容的行为。参考[纯 UI 接入示例](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/samples/published-consumer/ui-only/src/main/kotlin/MainActivity.kt)。


开发版主会话按当前轮次显示工具活动，审批和提问优先。点工具次数查看该轮历史。工具返回只代表一次调用有了结果，具体场景的验收条件由 Skill 定义。

在 **0.7.0**中打开「聊天模式与任务」。经典对话和个人助理共用执行方式。切换界面只改变操作入口，后台任务仍继续运行。

| 执行方式 | 行为 |
|---|---|
| 在对话中执行 | 正常发送给当前对话。个人助理还可用「交给后台」单独派发符合条件的文本。 |
| 在后台执行 | 后端支持时，发送文本会新建独立任务。带附件的消息留在对话中。 |
| 由助理决定 | 符合条件的消息交给前台路由。等待已委派的任务时，可点「转到后台」结束等待，不会重新派单。 |

启用聊天投递后，在原会话点进度行，也可以从任一模式打开「任务中心 → 对应任务 → 执行记录」。点开工具卡可查看已有参数、中间输出、结果或错误。需要审批或答复时，点任务清单图标。只读页在任务结束后显示同一轮的历史。追加指令产生新轮次，原页面仍指向之前的执行。

接入时，宿主先按账号授权筛选 `TaskRuntime.tasks`，点击时固定会话、任务与轮次三个标识。页面打开期间持续传入最新任务列表，保留选择的轮次。

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:run-progress"
```

- `harness-runtime` 提供 `AgentTask.runProgress`。排队中或仍可变的远端回执只显示状态，不展示归属未确认的回复。缺失或含糊的关联不能回退到最新回复。原有 `runSnapshot` 仍只接收终态。
- `ai-elements-ui` 的 `AgentRunProgress` 也可独立使用。自有执行器传入 `AgentTaskView`，活动轮次可包含零条或一条助手消息。宿主负责展示前脱敏。组件不提供审批控件，不展示隐藏推理、交互视图或加载远程附件。
- 页面反映已收到的最新状态。中间输出可能被后续结果替换，不保证永久保存每个事件。普通同步对话已经发出的请求不能事后无损迁入新任务。

## 回看某一轮执行 { #run-history }

在 0.6.1 Demo 中，点击对话中的任务报告或对应通知，查看那一轮执行的工具调用。也可从任务详情进入「执行记录」，选择「查看本轮详情」。展开工具卡片可查看已保存的参数、结果或错误。顶部显示耗时、用量和审批记录。需要追问时，点击「打开任务」进入当前任务。

例如，先把 `11 + 12 等于多少？` 交给离线智能体，等到报告出现，再追问 `6 * 7 等于多少？`。点击第一份报告仍能看到 **23**，不会将第二份结果标为已读，也不能替当前任务审批。

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:run-history"
```

- `harness-runtime` 提供 `AgentTask.runSnapshot(runId)`。宿主先限定账号和会话，再按任务及轮次读取唯一的助手消息。缺少回执或归属不明确时，显示记录不可用。失败、取消和中断的本地任务可查看能确认归属的部分结果。只有已完成的轮次可以作为成功报告或进入模型历史检索。
- `ai-elements-ui` 的 `AgentRunHistory` 可以独立使用。自有执行器传入仅包含一条助手消息的终态 `AgentTaskView` 即可。组件不接收审批回调，也不会加载交互式工具视图。可查看内嵌截图，远程文件仅显示说明，打开历史不会下载内容。
- 宿主在 `prepareForDisplay` 里应用权限和脱敏规则。Demo 只在这个页面遮盖常见凭证字段和浏览器表单输入。自由文本与截图仍可能含有敏感信息。原存档由宿主管理，已经截断的结果只能查看保留部分。回看本身不执行工具，也不会向模型发送记录。

## 运行离线示例 { #try-the-offline-sample }

连接一台 Android 设备或启动一个模拟器，在仓库根目录运行以下命令。

```bash
./gradlew :samples:personal-agent:installDebug
```

打开安装好的示例。脚本模型和笔记工具均可离线使用。

1. 点 **Save a note in the background**。如果屏幕较小，看不到快捷按钮，可以输入 `save_note {"text":"Review the report"}`，选择 **Run in background**。
2. 笔记等待审批时，在主输入框中输入 `What is 12 * 8?`，正常发送。计算器返回 **96**。
3. 打开 **Inbox**，选中笔记任务，在 **Instructions for the next turn** 输入 `What is 6 * 7?`，点 **Queue**。原来的写入请求仍在等待确认。
4. 核对写入内容并选择拒绝。笔记内容保持原样。任务进入 **Attempt 2**，计算结果为 **42**。返回主会话，仍可看到原来的 **96**。

[单文件示例](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/samples/personal-agent/src/main/kotlin/dev/ai/elements/samples/personalagent/MainActivity.kt)还演示了取消任务和处理存储故障。要体验主动交付和多会话，请安装[完整 Demo](../develop/demo-app.md)。

## 给聊天加上独立任务 { #add-independent-work-to-a-chat }

| 需求 | 需要接入的模块 |
| --- | --- |
| 已有执行器，只需展示任务 | 引入 `ai-elements-ui`，它会带入 `ai-elements-chat`。用自己的数据构造 `AgentTaskView`。 |
| 需要管理任务，界面独立实现 | 引入 `io.github.junelegency.harness:harness-runtime`。提供协程作用域、`TaskStore` 和为每次运行创建 `ChatBackend` 的工厂。 |
| 同时接入运行时和界面 | 调用 `AgentTask.asView()` 把运行记录转成界面需要的状态。完整依赖见[独立消费方的构建文件](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/samples/published-consumer/personal-agent/build.gradle.kts)。 |

普通聊天继续使用 `ChatController`。每个账号使用独立的存储和一个 `TaskRuntime` 实例。宿主启动时调用 `start()`，用户明确交办任务时调用 `assign`。下面的示例用同一个离线 Agent 处理所有任务。

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:task-runtime"
```

界面接入分三步。

1. 收集 `tasks.tasks`，按当前 `conversationId` 筛选，再对每条记录调用 `asView()`。把控制器、任务视图和提交任务、打开列表、打开详情的回调传给 `PersonalAgentChat`。运行时受理后，`onDelegate` 返回 `true`。
2. 自定义布局可以单独使用 `AgentTaskBar`、`AgentTaskCard`、`AgentTaskList`、`AgentTaskDetail`、`AgentAttentionCard`、`AgentReport` 或 `AgentInbox`。[纯 UI 示例](https://github.com/JuneLeGency/ai-elements-kotlin/tree/main/samples/published-consumer/ui-only)使用自有任务数据。
3. 从用户看到的任务上取 `id` 和 `runId`。调用 `decide` 或 `answer` 时还要传入具体请求 ID。若操作返回 `false`，先刷新界面，再决定是否重试。展示结果后，对当前这次运行调用 `markRead`。

示例使用 `viewModelScope`。旋转屏幕时 ViewModel 会保留，结束 Activity 时这一作用域随之结束。需要跨页面运行时，用应用或服务级的作用域，由宿主管理 Android 生命周期。完整 Demo 使用应用级作用域，并在执行期间启动前台服务。Android 仍可能回收进程。

<figure>
<img src="../../assets/screenshots/tasks-light-zh-CN.webp" width="355" loading="lazy" alt="任务列表里有待答复的问题、进行中的任务和未读结果">
<figcaption>小米 17 Pro Max 上的 AgentTaskList，使用旅行任务示例数据。</figcaption>
</figure>

## 在 Demo 中控制任务 { #control-a-task-from-the-demo }

从顶栏打开**聊天模式与任务**。开发版选择**个人助理**后，普通发送默认派发可委派的后台任务，选择**对话选项 → 由助理决定**可启用自动路由。详见[模式设置](harness.md#try-the-task-controls-in-the-demo)。

在任务所属的对话中发送纯文字指令。下例假设原任务描述恰好是 `Report` 或 `周报`。

| 输入 | 效果 |
| --- | --- |
| `/status Report` / `查看任务 周报` | 打开任务，查看进度和待处理请求。 |
| `/follow Report: Add prices` / `补充任务 周报：加上价格` | 核对目标，确认后把补充要求排入下一轮。 |
| `/stop Report` / `停止任务 周报` | 确认要停止的运行中任务。 |
| `/status` | 从当前会话中选择任务。 |

Demo 支持精确 ID 或完整任务描述。遇到同名任务时，会弹出列表供用户选择。追加要求在当前轮次成功后运行。如果当前轮次正等人处理，直接使用提问或审批卡片即可。

## 分派工作 { #route-work }

把每个执行目标键绑定到已授权的端点、模型和能力集合。排队任务开始执行时，重新核对这个键。如果原配置已经移除，向用户显示失败原因。密钥保存在宿主的凭据存储中。

普通 `SubAgents` 会等待受托方给出答案。要让用户在等待期间继续聊天，可以给前台模型提供 `TaskRouter` 的委派能力，沿用 `delegate_task` 的参数约定。以下示例给写作 Agent 两秒时间直接答复。运行时的后端工厂需要能识别 `writer` 这个键。

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:task-router"
```

保留路由实例。用户发来下一条消息时调用 `detach(conversationId)`。任务完成、需要用户参与或等待超时也会结束等待。后台执行沿用原任务 ID，每个新轮次会获得新的运行 ID。

用 `withTaskContext` 包装整个前台轮次。它在最新用户消息的副本上附带最多八条任务记录和一份最近完成的结果摘要。如果应用允许切换模型服务商，可以用 `include` 在附加上下文之前按服务商和交付偏好筛选。

### 摘要不够时补查原结果 { #read-task-result }

**开发版。** 在工具执行期间，可先调用 `router.hasReadResults(dependencies)`，再决定是否请用户裁决冲突。接口校验当前回复轮次、路由器、会话、指定任务轮次和实时读取授权。离开本轮、读取授权失效或漏读任一来源均返回 false。重复读取同一个来源不能满足双来源要求。宿主决定继续调查还是提问，读取到的内容可能仍是节选，不能据此断言事实已经核实。

**开发版工具审批前检查。** 在路由器包裹的本地后端上使用 `dev.ai.elements.core.agent.withToolPrerequisite`。返回公开原因可暂缓该调用，返回 null 则继续正常审批。Demo 在追加读取文件、知识库或网页前检查 `router.hasReadResults(plan)`，同时保留满足前置条件所需的原始报告读取工具。请求审批前检查一次，执行协程在调用工具前再次检查。无需审批的工具只在执行前检查。请固定来源版本，每次都和当前版本比较，确保检查可重复且无副作用。审批期间来源发生变化时，历史会保留同意记录和随后被拒的调用。拒绝可能占用一次调用额度，但不会执行工具或通知结果观察器。已经发出的操作仍需接收端核权。适用于 `runTool` 和 `runToolWithContent`，其他自定义循环需自行检查。

**开发版可选完整读取。** 对同一路由器的 `resultReader` 使用 `router.withRequiredResultPages(dependencies, backend, maxPagesPerResult = 2, permitted = mayRead)`。可指定一到两个轮次，每份允许 1–4 页。每次调用前进一页，最多 6000 个 UTF-16 代码单元，不拆分代理对。提示模型在 `hasNextPage` 为真时用原参数继续读取。多页结果从第 1 页开始，新一轮对话重新计数。每页复核权限。任一来源超过页数上限时，在启动后端之前停止。此模式下 `hasReadResults` 只在全部指定页面读完后才返回真。调用次数和上下文预算需要另行设置。范围仅限最后一条助理消息的正文，不含文件。Demo 后台调查使用 `maxPagesPerResult = 3, maxTotalPages = 4`，三页报告和一页报告也能一起核对。原重载仍逐份限制。可用 `ChatBackendException.resultPageBudgetExceeded` 或持久化的 `TaskAttempt.resultPageBudgetExceeded` 判断是否提示用户缩小范围。页数仅限制文本量，令牌和费用需要分别约束。

当业务明确要求核对原报告时，使用同一个 `TaskRouter` 的 `resultReader` 和 `withRequiredResults(dependencies, backend, permitted)`。前者注册为工具，后者只提供一到两份已固定轮次的索引，不预填结果。宿主负责判断收件人和交付权限。缺少任一轮次、授权变化或未读齐会阻止正常交付；取证前的正文和文件不向下游传递，工具及用量事件继续传递。这个机制能证明读取了哪些回执，不能证明模型的结论正确。

把 `router.resultReader(conversationId, mayRead)` 加入主 Agent 的工具集，在同一个路由器上用 `withCoordinatedContext` 包装整个回复。普通聊天和工作 Agent 无需注册。Demo 仅在个人助理自动路由且有可协调任务时启用。

模型用本轮任务列表中的 `taskId` 和 `runId` 调用 `read_task_result`。默认每轮最多读两个不同的已完成任务，每份只读最后一条助理回复的前 6000 个 UTF-16 代码单元。`resultTruncated` 为真时仍缺证据。读取不会重新派单、标记已读或回应审批。列表外或已被替换的轮次不可读。

宿主的列表过滤器和 `mayRead` 必须能同步、重复检查当前授权，包括账号、接收方与凭证版本。内置工具循环会在发送和交付时复核。模型会看到摘录并可能引用，主聊天的工具输出只保留查阅回执。撤权无法收回已发出的内容，自定义后端需要自行保护发送和日志。

要解释任务指令，把返回 `TaskIntent` 的分类器传给 `route`，由应用决定是否执行。收到 `CLARIFY` 时，展示当前会话内的 `choices`。用户确认时再次核对来源会话，使用会话、任务、运行三个 ID 调用 `TaskRouter.followUp` 或 `cancel`。审批交给用户处理。实现见[指令解析](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/demo/src/main/kotlin/dev/ai/elements/demo/TaskCommands.kt)和[宿主逻辑](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/demo/src/main/kotlin/dev/ai/elements/demo/ChatViewModel.kt)。

## 主动汇报 { #task-wakeups }

0.7.0 新增可选的 `TaskWakeups`。Demo 中选择无备用路由的直连模型，先配置[任务预算](#task-spend)，在自动化设置开启聊天投递和“允许当前模型主动汇报”。只覆盖授权后派给同一配置的新任务。人工请求还需开启人工提醒。关闭聊天投递会撤销授权。

每个私有文件只创建一个实例。恢复任务和投递回执后，以及任务或设置变化时，用 `nextAt()` 和静默结束时间中较晚的时间调度，空值表示无需调度。用 `reports()` 读取当前有效简报，删除任务时调用 `forget(taskId)`。宿主通过 `maySend` 复核会话、接收方、凭证、投递与预算版本。将 `meteredModel` 收到的校验函数交给 `FileTaskSpend.model` 的 `stillAuthorized`，仅绑定原主模型。

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:task-wakeups"
```

待人工处理优先，其次失败与中断，成功留出五秒合并。同会话最多八个状态合并成一条只读简报。模型只接收固定指令和状态计数，每批至多一次额外请求，计入首项的任务及账号预算。等待人工时还须留出至少一次续跑的预算余量。在调用前持久化去重记录。额度不足、调用失败或崩溃导致结果不明时不自动重发。原报告和审批入口始终独立。

## 开发版 · 独立验收与记忆 { #autonomous-review }

普通异步任务在原会话直接回复。只有用户从输入框发出的请求才会显示为用户气泡。结果替换进度行，点详情图标或工具次数回到原轮次。草稿、审批、故障、回执和工具调用留在任务中心。`AsyncReply` 属于 UI 模块，不负责派单，也不修改模型历史。

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:reviewed-run"
```

- **独立验收**　分阶段目标可勾选独立验收，包括草稿在内最多五次无工具推理。验收器用同一模型的独立请求核对目标、来源和答复，不直接接收生成端自评或主记忆。仅明确要求修正时再生成和核验一次。拒绝、无效证据、请求失败、取消或撤权时不交付候选，不重放写操作。
- **长期记忆**　先允许任务共享主笔记，再对单个目标勾选使用。授权代次、凭据和笔记版本绑定到原任务，每次调用前后复核。只有生成端获得最多 600 字符的脱敏偏好摘录。可将通过的结论送至记忆中心单独审核，不自动写入笔记。
- **资源调度**　宿主在启动和运行条件变化时提交容量表。未指定的资源仍互斥，容量设为零时暂停新任务准入，缩容不打断已有任务。Demo 在省电模式下将本地推理并发从两项调至一项。

## 开发版 · 分阶段验收 { #staged-goals }

勾选「分阶段验收」授权两次无工具推理。第一阶段根据选定资料生成草稿，第二阶段用原始资料对照检查草稿。Demo 发布前检查验收结论、出处数量、顺序和逐字摘录。这能检查引用是否存在，不能证明每条结论都真实。最终回报会提出下一步建议，采纳后只打开可编辑草稿，不自动发起第三次请求。

勾选次日复核后，最早执行时刻固定为确认时当地日历次日 09:00。WorkManager 只接收任务和轮次标识，要求联网，系统可能延迟调度。进程退出后队列仍保留，执行前重新检查授权和依赖。应用启动时会补登记未完成的唤醒。任务快照与系统调度分两步提交。已经开始后中断的请求需明确复核。

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:stage-admission"
```

`submitStagesOnce` 一次保存最多 16 个阶段。宿主提供稳定的触发标识、无副作用且不阻塞的构建函数，以及检查固定输入的队列准入条件。运行时负责原子提交和去重，验收、时间、预算和唤醒由宿主控制。重试期间应保留整组任务。使用 `repair` 筛选可复用的回执和待替换项，用户确认后传入 `repairOf`，在提交替代计划时一并把原失败项标为已读。不能静默改用来源的新轮次。

## 开发版 · 持续目标 { #dependent-goals }

在个人助理中输入「等这些任务都完成后，比较两种方案」，或从任务汇总打开「新建持续目标」。选择一到四个前置任务并确认。目标与指定轮次一起保存，等待期间不占执行名额。收到全部获准回报后，由同一直连模型读取限长摘要综合一次，全程不提供工具。勾选「结果齐备后等我确认」时，进程退出后仍保留排队状态，从汇总页确认后再执行。前置任务失败或换轮会阻止综合，需要重新选择。

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:prerequisites"
```

运行时只判断依赖状态，全部就绪后才返回任务引用。宿主将依赖与下游派单一起持久化，恢复前安装队列检查，在投递或授权变化时唤醒队列，使用前再次核对归属。每份任务文件只允许一个活动运行时。

**主聊天回报**　同一轮次的进度卡会更新为结果卡，包括状态、最多 600 个字符的脱敏摘要、可用的来源与查看原执行的入口。卡片不展示工具参数。普通回报不会启动额外推理，用户可以另外开启受预算约束的主动简报。经典模式默认前台执行，保留原有卡片与待办。切换模式不取消已接受的工作。个人助理的自动路由可由模型提出追问或改目标建议，只有用户可以在宿主中确认。服务端智能体仍沿用原协议。

## 开发版 · 主会话协调 { #coordination }

当上游任务在汇总前换轮，旧汇总会停止。在任务汇总里选择「重新规划」。带锁的来源沿用已送达的原轮次，数字是输入顺序。选择替代项，核对版本与摘要，再确认。新轮次不会自动入选。若已保留的来源再次变化，请重新打开规划。要改动有效来源或增加来源数量，请新建目标。

个人助理模式下输入「汇总任务」，查看本对话已送达的最新结果。未读失败或中断会在输入框上方主动提示，详情可回看原执行。打开本地汇总不调用模型。自动路由模式的下一轮可带上同一直连配置下最多三份获准结果，结果摘录总计不超过 1200 个字符。现有 `withTaskContext` 调用仍最多携带一份结果。

- 输入「追问酒店：周末多少钱？」追加要求。输入「追问：补充来源」且有多个候选时，先选择再确认。Demo 只识别有限的本地句式，不能用聊天文字审批。
- 输入「把酒店任务改成只查周末价格」，或从汇总选择「修改目标」。确认后保留历史和累计预算，终止被替换的活动轮次，新轮次仅以新目标开始。旧审批失效，已经执行的操作无法撤回。
- 宿主传入可快速返回且无副作用的实时授权检查。替换只支持允许安全重启的本地策略。过期目标、排队追问、远程委派和结果未确认的写操作需先处理。拒绝时刷新快照，替换写盘失败时保留原请求。

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:coordination"
```

### 同一轮次少打扰 { #run-consent }

排队追问会单独显示。执行时合并多条要求后，用 `splitCoalescedFollowUps` 还原显示文本。仅对已知的合并追问使用该投影。它不会改动模型历史或重新发起请求，也不能用于证明用户身份或授权。

使用 `TaskRuntime.submitFromMessage` 在任务首次持久化时记录宿主生成的消息 ID。它只用于关联界面，不授予权限，也不负责去重。

网页阅读设置支持最多 8 个免确认页面，默认留空。只填可公开分享的完整 HTTPS 地址，站点须已允许，不能带查询参数或片段。请求会把路径发给站点，把正文发给模型。清空保存可撤销。多个任务同时等待时，可在原会话核对 2–4 个页面，一次批准所列请求。新增请求不在其中。

主聊天默认不使用清单。在「网页阅读与知识库」中开启「主聊天也使用免确认清单」即可单独授权前台直接调用。主聊天与已开启的后台任务共用地址清单。远程智能体、子智能体和模型回退不获得这项前台授权。

`reviewedTaskPolicy` → `ReadReview.AUTOMATIC` / `GROUP` / `INDIVIDUAL`. `TaskRuntime.approveGroup` 只接收当前会话仍有效的请求。宿主必须核实工具来源、参数与实时授权。策略异常退回单独确认。

在个人助理主聊天批准已授权站点的网页读取时，点「允许」只处理当前页面。点「本轮允许」则允许本页及同一任务、同一轮次、同一 HTTPS 主机的另外两次读取。路径会发送到该站，正文仍会发送给当前模型。授权生效时可以撤销，撤销只影响尚未获准的调用。遇到其他需审批的工具或站点、带查询参数的链接、凭证或权限变化时，不能使用旧授权。文件、写入、付费搜索与用户选择不在此范围。包含扩展工具的双报告核验仍逐次审批。

宿主通过 `TaskRuntime.approveForRun` 提交用户看到的请求和授权范围。只为可信的本地只读工具提供范围判断，校验工具实现、接收方、授权版本和实际参数。类别本身不能证明工具安全。范围标签不能含有秘密。主聊天可订阅 `approvalScopes`、调用 `revokeApprovalScope`。生效范围只存在当前进程的运行实例中，追加一轮、任务重试或重启后不会恢复。`APPROVED_SCOPE` 记录首次授权，`AUTO_APPROVED` 记录复用。工具仍受预算、次数和当前权限限制。

目标的自动审核使用独立上下文检查报告内容。只有审核明确通过且运行完成，才显示通过标记。它不会批准任何工具，也不能证明所有陈述都正确。

## 人工处理与主 Agent 回传 { #human-feedback }

0.7.0 中，宿主可实时观察人工交互，按授权选择主模型能看到的内容。派单时即创建独立任务。Demo 在直连自动路由中最多等待两秒，遇到审批、提问或用户选择转后台时提前结束等待。只有原任务等待用户作答。

- 在原会话订阅 `TaskRouter.humanFeedback`。快照包含任务与轮次标识、当前状态、决定次数和最近一次决定。相同状态去重，慢订阅者可能看不到全部中间变化。权限变化时取消或重建订阅。
- 普通聊天用 `withHumanFeedback`，只在下一次用户消息的副本里加入交互状态。`withTaskContext` 已包含这些状态，另有目标和最近结果摘要。两种包装方式选一种，均先用宿主条件过滤，再取最多八项。
- Demo 的直连主会话按原会话、连接、凭证代次和聊天投递偏好过滤。开发版在输入框上方直接提供单次批准、拒绝与补充输入。可在多项待办之间切换，历史记录保持只读。
- 用 `interactionFor` 绑定实际显示的快照。临时引用会在内存中关联待审批工具或待答表单。请从原始任务获取引用，单独做界面翻译，内容变更后丢弃旧引用。参数、问题、表单结构、链接或来源改变时，同一 ID 不能沿用旧决定。单项本地审批还会比对实际提议的调用。对于不提供工具明细的自定义后端，宿主须自行核对参数。展示前和提交时都检查当前会话、接收方与授权。`allowed` 在运行时锁内执行，应快速返回且不产生副作用。禁止把交互引用交给模型。返回 false 时重新读取状态。进程退出后旧请求失效，仅安全可重启的任务允许明确确认后重新执行并重新申请授权。

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:human-feedback"
```

启用本地指南的 OpenAI Chat Completions 直连子任务，在同一任务紧接着的追问中可临时附上最近完成的本地知识结果，最多 1200 个字符。备用路由、显式重启和远程工具不适用。原始工具回执仍保留在子任务历史。

决定不能给其他操作授权。调用 `decide` 或 `answer` 时，必须核对任务、轮次和请求。只有原等待者收到答复或修改后的参数。过期答复不能唤醒任务。这些接口不会自行发起新的模型推理。需要额外推理时由宿主明确授权并计入预算。

## 每次运行只汇报一次 { #deliver-one-report-per-run }

`waitMillis` 为零时，调用方收到派单回执。正数表示主会话可以等待一段时间，直接使用及时返回的结果。`inlinePending` 为真时暂缓交付终态，`reportedInline` 为真时跳过重复汇报。使用 `withTaskContext` 后，如果主会话回复失败、取消或未输出有效内容，任务结果仍可通过后台渠道送达。

为消息时间线设置 `LocalConversationReports`，传入当前会话的 `ConversationReport(id, createdAt, content)` 列表。用运行 ID 作为稳定键，时间使用 Unix 毫秒时间戳，点击内容可打开对应的执行记录。同一 ID 只保留最新内容。汇报仅用于展示，与模型历史分开保存。查看结果会清除收件箱未读标记，原对话仍保留汇报。详见 [Demo 时间线](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/demo/src/main/kotlin/dev/ai/elements/demo/ui/TaskHistory.kt)。

## 隔离执行 { #isolate-execution }

用 `TaskPolicy.resources` 声明工作区、浏览器会话等独占资源。无资源冲突的任务可并发执行。在能力工厂中调用 `selectedCapabilities`，让本地工具执行前先检查权限和预算。修改用户数据的工具应声明 `requiresApproval`，每个后端都要接入运行时提供的审批器。

0.6.0 新增可撤销的授权检查。提交时保存不含密钥的配置版本 `assigned`，只给已获授权的任务组装下例。将 `currentGrant` 绑定到线程安全的最新授权，撤销时返回 null。运行时在创建能力、审批后调用、读取缓存前和执行检查点后复核。已发出的请求无法收回。原策略无法恢复时，`restart` 返回 false，保留未办指令。参见[联网搜索](harness.md#web-search)。

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:revocable-task-tools"
```

`timeoutMillis`、`maxToolCalls` 和 `maxTokens` 限制单次运行。`maxTaskMillis`、`maxTaskToolCalls` 和 `maxTaskTokens` 累计此前尝试和追加轮次的消耗。用量来自模型服务商的回报，最后一次请求可能超过阈值。`RunMetrics` 提供耗时、用量和失败类型，省略提示词正文。

使用 `Planning(TaskPlanStore(directory, taskId, runId))` 持久化计划。`LayeredMemory.files` 给用户、项目、会话和任务四层记忆设置上下文长度上限。工具只写入最具体的一层。任务全部停止后，通过 `forgetConversation` 的清理回调删除应用持有的数据，清理逻辑应允许重复调用。

## 在传统 Harness 与个人助理间切换 { #coexistence-switching }

0.7.0 在 `harness-runtime` 中提供 `ExecutionMode`（`INLINE`、`BACKGROUND`、`AUTO`）、`SendTarget`（`CHAT`、`TASK`、`ROUTER`）、`ExecutionMode.resolveSendTarget`、`ConversationRouting` 和 `TaskRouter.conversationBackend`，让同一个会话无需重建 `ChatController` 或复制 Demo 路由逻辑即可在传统应用内 Harness 与个人助理之间平滑切换。

- **按轮次生效。** 切换 `mode` 仅影响下一次发送，已在后台运行的任务继续保留原 `taskId`、`runId` 与授权边界。
- **附件、结构化数据与尾部消息保护。** 结尾不是用户消息，或包含任意非文本片段（`FilePart` 附件、`DataPart` 如 A2UI 动作或 `DataPart.MODEL_CONTEXT`）的轮次始终路由到 `SendTarget.CHAT`，防止丢失结构化数据或误将更早的用户消息重复派单。新轮次开始时会自动释放该会话此前残留的前台等待（`waitMillis > 0`），不会停止后台任务。若同时接入 `FileBackgroundToolResults`，请分别包裹 `inlineBackend` 与 `routerBackend`，不要包裹外层的 `conversationBackend`。
- **不可委派后端保护。** `canDelegate()` 返回 `false` 的连接始终路由到 `SendTarget.CHAT`。
- **默认失败关闭。** `includeInTaskContext` 默认返回 `{ false }`，防止切换模型或凭证后泄漏旧任务的看板或人工回执。`INLINE` 模式默认不注入 `delegate_task` 工具与任务看板，除非显式开启 `includeHumanFeedbackInInline`。

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:coexistence-switching"
```

## 恢复和交付 { #restore-and-deliver }

启动时调用 `restore()`。观察 `storageError`，存储恢复可用后再次调用 `restore()`。在**执行记录**中查看 `AgentTask.attempts` 的时间、用量和决定回执。回执省略用户回答的正文。

| 情况 | 处理方式 |
| --- | --- |
| 界面重建 | 重新订阅任务。仍存活的请求沿用原运行 ID 和请求 ID。 |
| 进程退出时仍在排队 | `restore()` 可重新派发尚未开跑的任务。 |
| 本地执行期间进程退出 | 打开中断记录，先核对外部操作是否已生效。旧审批已失效。`resumeFollowUps` 可单独处理未执行的追加要求。 |
| 本地步骤可安全重试 | 只有在工具执行受运行时管控时才启用 `allowLocalRestart`。仅将结果可安全复用的确定性读取加入 `readOnlyTools`。`restart` 会创建新的运行，必要时重新请求审批。 |
| 远端已有任务 | 核对原服务端点、任务 ID 和上下文 ID。保留了失败或中断记录时用 `reconnect`，另一台客户端可用 `attach` 打开已核实的回执。 |

`TaskMonitor`、WorkManager 和 `TaskOutbox` 的用法见[定时运行和交付](harness.md#scheduled-runs)。[A2A 接入指南](../protocols/a2a.md)介绍了 `verifiedReceipt`、`canReconnect`、空历史查询和取消确认。
