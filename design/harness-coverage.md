# Mika 与 OpenMinis 核心 Harness 对照

2026-12-20 · 基于 [Mika 5e59d28](https://github.com/wangzan101/Mika/blob/5e59d28732914bfdd0b0ceb4e105c9a541022af1/README.md) 和 [OpenMinis 91901db](https://github.com/OpenMinis/OpenMinis/blob/91901db77349579890c2449d607a19e93caf5274/README.md) 的本机源码快照。仅核对选定机制和本项目的行为证据，未运行两款应用。PhoneUse、无障碍、悬浮窗、厂商通知样式和私有通信协议不计入此对照。

<a id="baseline-20261230"></a>

## 2026-12-30 更新 · 主线快照与首项缺口

历史表保留原提交便于复查。本次对照官方主线，未运行对手产品，不能从代码量推算覆盖百分比或宣布整体超越。

| 参考基线 | 观察 | 本项目取舍 |
|---|---|---|
| [Mika 530dbc8b](https://github.com/wangzan101/Mika/tree/530dbc8b28dcad41811c4969579f4498bd8fe04b) | 相比历史基线新增 402 个提交。[DeskTaskPort](https://github.com/wangzan101/Mika/blob/530dbc8b28dcad41811c4969579f4498bd8fe04b/core/src/main/kotlin/com/wangzan101/mika/core/frontdesk/DeskTaskPort.kt) 区分启动、排队、失败与追加输入。[收尾轮](https://github.com/wangzan101/Mika/blob/530dbc8b28dcad41811c4969579f4498bd8fe04b/core/src/main/kotlin/com/wangzan101/mika/core/agent/AgentLoopFinish.kt#L152) 拒绝空文本、继续调用和长度截断 | 独立保留用户发言与任务回执。先处理没有最终文本的误报，已补直连模型的显式截断，缺失结束信号可由宿主开启逐步检查 |
| [OpenMinis 91901db](https://github.com/OpenMinis/OpenMinis/tree/91901db77349579890c2449d607a19e93caf5274) | 主线与历史快照一致。[父子关联](https://github.com/OpenMinis/OpenMinis/blob/91901db77349579890c2449d607a19e93caf5274/src/android/app/src/main/java/com/openminis/app/agent/jobs/AgentJobRegistry.kt#L72) 保留父会话和调用 ID。[终止分类](https://github.com/OpenMinis/OpenMinis/blob/91901db77349579890c2449d607a19e93caf5274/src/android/app/src/main/java/com/openminis/app/agent/jobs/SubAgentTermination.kt#L313) 在完成之前检查截断 | 当前以原会话、任务和轮次约束投递。开发版新增按任务与初始轮次关联的回执索引，跨设备迟到回执仍待实测 |
| Pydantic AI [输出验证](https://pydantic.dev/docs/ai/output/) 与 [步骤持久化](https://pydantic.dev/docs/ai/harness/step-persistence/) | 验证输出和持久化副作用各有职责，恢复快照不等于可以重放未知操作 | 任务运行时只验证终态结构。宿主决定何时接受文件或其他输出。没有自动重试、额外模型请求或写权限 |

复现：后端先返回一句前言，随后工具失败，流正常结束。原实现将该轮判为完成。启用 `finalTextTaskPolicy` 后，按事件顺序检查最后一次工具事件之后的非空文本与未完工具；未通过的轮次归为 `EMPTY_REPLY`，保留执行记录并阻止自动追加。对复用文本 ID 的后端，同一文本块的新片段仍可形成最终回答。该规则无法判定事实正确、回答是否被截断或工具副作用是否真实完成。

### 首轮复核记录

- `TaskRuntimeTest.toolErrorWithOnlyAPreambleCannotFinishAnAnswerTask` 先失败，启用策略后通过。测试也覆盖同 ID 后续文本、无结果、文件和旧策略兼容。
- 小米 9 隔离包使用本机 Ollama 协议回放。工具计算得到 20，后端没有给最终文本。断言工具成功保留、任务失败、摘要不含前言、无重复告警。含经典模式、人工决策、追问、撤权与个人助理委派的十项用例通过。未进行同模型竞品测试，没有成本或速度领先结论。
- 本地 Maven 消费方、API 基线、Lint 通过。云端基线 058b74a4 在模型筛选后点击时未选中 Gamma。增加坐标稳定检查后小米 9 连续三次通过，云端待复跑。

### 委派回执关联 · 2026-12-30

旧版依赖英文回执前缀，也会把普通文本块的任务 ID 当作接单凭据。先用中文回执与同名文本块复现。开发版由运行时分配稳定的不透明文本块 ID，宿主用 `taskReceiptIndex` 把允许展示的记录映射到 `TaskDependency`。显式后台和模型委派共用该关联，不再读取英文状态文案。仅折叠已成功、主回复有正文、回执和对应记录都可见的重复委派。未知、重复记录或跨会话关联不自动折叠。旧记录不回填，可能继续显示原始委派卡片。关联不具备授权、投递去重或身份认证能力。

回归证据：`ConversationRoutingTest` 检查自定义中文文案、旧构造、重建存储和冲突标识，`ReferenceCatalogTest` 覆盖同文案双任务、乱序、重复、跨会话和未匹配卡片。小米 9 隔离回放首轮发生并发 accept 超时，串行接收连接并保持并行响应后，整组 10 项通过。真实 Qwen4 NVFP4 委派和 SC117 明确后台指令各一次，均创建 1 个任务，计算 12 + 8 并在原会话交付 20。测试人为延后后台请求，不比较时延；未计量模型成本，未做跨设备或竞品同题运行。

### 显式输出截断 · 2026-12-30

[Chat Completions](https://developers.openai.com/api/reference/resources/chat/subresources/completions/streaming-events) 的 `length`、[Responses](https://developers.openai.com/api/reference/resources/responses/streaming-events) 的 `response.incomplete` 与输出上限原因、[Claude](https://platform.claude.com/docs/en/build-with-claude/handling-stop-reasons) 的 `max_tokens` 和上下文上限、[Gemini](https://ai.google.dev/api/generate-content#FinishReason) 的 `MAX_TOKENS`、[Ollama](https://docs.ollama.com/api/chat) 的 `done_reason=length` 均在适配器内识别。Responses 的其他未完成原因不会被误记为长度限制。只有模型明确报告才归类，不推断异常断流。

- `MoreProtocolsTest` 用五种格式构造工具参数已闭合但回复截断的回放。修复前计数工具执行 4 次，修复后为 0。慢接收者用例从 16 个片段全部丢失改为全部保留，不重复记费。保留一份千问四实际终止帧和用量的脱敏回放，其他协议使用合成数据。
- `TaskRuntimeTest` 核对重开、待处理追问、执行记录与投递判定。独立应用验证文件存储。已开始的写入、托管工具仍须另行对账。任务指标保留 BACKEND 大类，轮次记录使用 OUTPUT_TRUNCATED 细分原因。

小米 9 隔离包以 16 个输出 token 限制运行千问四 NVFP4 和 SC117，每版在传统和后台模式各触发一次。主聊天保留传统回复片段和错误标识，后台摘要为空，原任务详情保留片段。首次真机断言只判断最后一条消息非空，未排除用户消息；强化后检查角色与可见片段。NVFP4 复核最终文案与界面文本匹配，SC117 复核角色和详情。首次一 token 请求只留脱敏终止帧及用量。未对其他商业接口发起付费测试。

### 缺失完成信号 · 直连模型

`withStreamCompletionCheck` 在每一步派发工具之前检查完成信号。Chat Completions 接受有效结束原因或 [DONE]，Responses 检查 [response.completed](https://developers.openai.com/api/reference/resources/responses/streaming-events)，Claude 检查 [message_stop](https://platform.claude.com/docs/en/build-with-claude/streaming)，Gemini 检查 [finishReason](https://ai.google.dev/api/generate-content) 为 STOP，Ollama 检查 [done](https://docs.ollama.com/api/chat) 为 true。对明确报告输出限制的情况，保留此前独立的截断分类。检查不证明内容正确，也不能撤销已提交的工具操作。

千问四 NVFP4 实际数字样本仅保留内容和终止标记。移除最后两个标记时，旧逻辑仍发布完成事件。另有五种模拟协议在工具参数齐全时提前结束，修复前计数工具触发 5 次，开启检查后 0 次。两步用例验证后一次断流不复用上一个完成信号。传统网关默认兼容，显式启用前应验证服务端结束标记。

真机复核：小米 9 隔离包使用受管千问四 NVFP4 与 SC117 的 OpenAI 兼容流。中继每次转发十个正文增量后关闭流，不改写模型文字。每个模型各有一次个人任务和一次传统聊天请求。断流与长度上限分开记录，传统模式保留片段并显示警告，任务摘要不发布残缺正文。十项回归通过。存储重开用例中，已提交一次的模拟写入没有再次执行。尚未在真实外部系统模拟确认丢失，未将这些结果外推至其他网关。

### 发送后失联 · 2026-12-30

基线 `e16e25d7` 在接收端写入后杀掉独立 JVM，原队列在第 109 毫秒就发出查单，早于第 110 毫秒的重试时间。另有协程取消不计次数、旧回执清掉重新入队项、调整免打扰覆盖退避三个反例。开发版由持有文件锁的发送者在调用前登记尝试，下一位持锁者恢复未结算的尝试。受控 HTTP 接收端实测一次 POST、到期前零次 GET、两次并发唤醒合计一次 GET。未使用真实交易接口。

Demo 单独复现 21:59:59 聊天暂时写入失败，22:00 进入免打扰，旧版把聊天重试延至 08:00。修复后用模拟时钟重建服务，22:00:29 重试聊天，08:00 发通知。未覆盖手机外部接收端断进程，也未对其他产品运行同题。

复测提交 `54481c41`、`4be7ae87`。Runtime、Demo、UI 单测合计通过 418 项，跳过 65 项。独立 Maven 消费者的 `DeliveryBudgetConsumerTest` 13 项通过，含末次发送取消、迟到回执与撤权。小米 9 隔离包受控后端 10 项交互回归通过（79.437 秒），覆盖直接回答、委派、审批回流、重开和撤权。本轮未调用付费模型，未对界面作截图评分。

### 小米 9 断进程与聊天回执 · 2026-12-30

隔离调试包运行 `tools/evaluate-effect-recovery.py`，三组各启动三个不同 PID，接收端在本机写盘后扣住响应。正常组 1 POST / 1 GET，撤权组 1 POST / 0 GET，迟到组 1 POST / 1 GET。迟到组在凭证写入后、队列结清前再次退出，新进程先拒绝失效授权，再用有效授权确认一次，未向接收端重发。测试使用合成操作、显式唤醒和模拟的到期时间，尚未覆盖跨设备同步、真实交易或系统自动唤醒。

主聊首次复现：要求正式报告存在才能显示投递异常，导致报告缺失时无入口。改用匹配当前接收者的状态提示，不改变模型读取结果的授权。测试最初在任务仍运行时预置终态回执，合并运行发生竞态，改为投递结束后重建未决状态。小米 9 本机回放 11 项通过（85.168 秒）。检查 `audit-undelivered.png`、原提问、原轮次详情和正式回报替换提示。界面故障注入与进程测试分开执行。

### 对话布局与交付 · 2026-12-30

在 `b9aaf0a1` 的小米 9 主会话截图中，短对话紧贴输入框。开发版改用 UI 层的 `LocalConversationAlignment`，保留原函数签名。Demo 顶部对齐，输入框固定。开发者可为不同会话分别设置，不涉及模型、任务状态或投递策略。

`ConversationAlignmentTest` 在同一页面测量默认、顶部、居中和底部位置，检查消息与回执顺序。`TaskAuditFlowTest` 验证真实聊天布局首个提问位于可视区顶部 48 dp 以内，迟到回执不重复。`StreamingScrollTest` 覆盖流式跟随、触摸和程序滚动暂停、点击恢复。小米 9 隔离包 4 项通过，未开启设备 TalkBack。通过 `audit-undelivered.png` 对比同一会话调整前后的位置。

### 本地提交后丢失确认 · 2026-12-30

在 `a2b1f0a7` 基线上，回报已写入后抛出取消，重建服务仍残留失败记录。此前主聊天能替换提示，任务中心和后续依赖仍把这一轮判作失败。开发版将本地确认和外部查单分开。Harness 校验完整投递键、当前失败记录及授权，Demo 从持久化回报重建主消息身份。确认不会再调用发送函数，也不能确认附件、系统通知或已撤权项。

- `TaskDeliveryAndRecoveryTest` 覆盖写入后取消、重建、换会话、换轮次、撤权和依赖状态。缺少回报时保持排队，不暴露部分输入。只有未启动的后续任务可继续，已失败的轮次不会被自动重放。
- `TaskAuditFlowTest.unconfirmedChatDeliveryLinksToOriginalRunWithoutExposingAnswer` 在小米 9 隔离包中重建投递耗尽状态，排入下游任务，补入原回报，验证失败记录清除、聊天提示替换、依赖放行一次及接收端拿到对应结果。使用本机 Ollama 协议回放，不包含真实模型推理、外部交易或跨设备同步。
- 若本地没有可靠凭证，继续保留失败和查看记录入口，不把任务完成本身视为投递成功。永久失败和撤权继续阻止后续执行。当前不提供多端合并或为未确认的外部写入自动补发。

### 冲突调查与澄清 · 2026-12-30

`f051d312` 基线在读取工具返回“不可用”后仍进入决策检查，继续追问可能提前弹出表单。开发版由 Harness 的 `TaskRouter.hasReadResults` 检查当前会话和本轮已读的指定来源，并重新检查授权。Demo 决定何时重读、应用判断规则和展示表单。普通对话可直接澄清，不要求先查报告。

- 单测用实际路由器和工具调用流程模拟重复读取第一份、第二份暂时无权读取、随后获得读取许可。证据不足时表单调用为零，核对后仍有分歧时只请求一次，拒绝后不重复打扰。更换路由器、会话轮次、撤销授权均不能复用旧检查。
- 小米 9 隔离包，模拟次日并显式调用恢复，真实推理使用受管 Ubuntu RTX 5090。两份合成报告含不同登记金额，首轮上下文没有末尾的结论和核验码。三组分别要求按共同签章结论作答、交由用户选择、批准后读取指定工作区文件。测试程序代答和审批，断言最终金额精确匹配、无重复任务或审批。
- `qwen4-35b-a3b-nvfp4` 三组均通过，真实模型请求数依次为 2、4、3。每组两次原始读取。共同结论无需人工介入，未决组一次选择，文件组一次批准。真实模型没有触发提前追问拦截，该分支由故障注入单测验证。
- SC117 两次申请共享 GPU 租约均在 300 秒后超时，实际请求为 0。保留为待测项，不计入模型失败或成功。独立 Maven 消费者、公开 API、UI 分层及 Lint 通过。
- 读取记录不能证明报告无误。单次读取仍可能被截断，长报告末尾证据缺失时的继续读取和来源覆盖验证仍待推进。本轮不涉及真实交易或修改系统时间。

### 长报告的末尾证据 · 2026-12-30

基线 `e9f612f6` 的默认节选模式首次读取后即满足已读条件，尾页不可读取。开发版新增可选的 `withRequiredResultPages`，保留原接口。每个来源限制 1–4 页，按 UTF-16 代码单元切分，不拆代理对。超出页数预算在调用模型前停止。部分读取不给出结论或请求用户裁决。每页沿用固定轮次并重新核对权限，工具历史只保留查阅回执。Demo 选择每份两页，人工选择和文件授权都由宿主处理。

小米 9 隔离包按模拟时钟推进到次日。两份合成报告各约 7600 字，核验码及签章结论均在第二页。使用 `tools/evaluate-task-read.py --long-reports`，首轮只有任务索引，端上对工具状态和历史脱敏做断言，中继按来源与页码逐字匹配。纯本机回放通过。首次百炼连接因本机 Python 缺少默认证书链在 TLS 校验时失败，使用本机 certifi 根证书复测，保留证书验证。以下均使用百炼 `qwen3.6-flash` 真实推理，选择和文件审批由测试程序完成。未取得账单金额。

| 场景 | 实际模型请求 | 读取页数 | 用户交互 | 结果 |
|---|---:|---:|---|---|
| 双方签章一致 | 3 | 4 | 无 | 金额精确匹配 |
| 需要选择 | 5 | 4 | 一次表单 | 选择结果精确匹配 |
| 需核对文件 | 4 | 4 | 一次授权 | 获准后读取，金额精确匹配 |

SC117 申请共享 GPU 租约 120 秒后超时，未发出模型请求。未覆盖真实业务报告、附件或跨设备续读。分页覆盖仅证明模型收到正文，不能证明其判断正确。

### 不等长报告与超限停止 · 2026-12-30

在 `cd6ab7d9` 上复现：第一份需三页、另一份只需一页，四页内可完成的核对被单份上限拦下。开发版 `df1f7c8f` 为 `withRequiredResultPages` 增加总页数重载，旧调用继续使用逐份上限。Demo 单份最多三页、两份合计最多四页。超限在启动核对后端前停止，不接受半份结论。调用方与恢复后的执行轮次均可读取 `resultPageBudgetExceeded`，不会将它归类为网络故障。

小米 9 用本机回放验证三页加两页超限。主聊天提示改用双方关键段落，详情显示停止原因。初次截图发现输入框上方重复建议重新规划。调整后顶部保留汇总图标，底部提示消失。测试曾因两个入口共用标签而误报，最终分别检查图标的无障碍描述和重复文案。超限时没有自动扩大授权或重新执行。

### 主会话追问与额外读取 · 2026-12-30

小米 9 隔离包，模拟次日显式恢复，百炼 `qwen3.6-flash`，两份合成报告分别需要三页和一页。对照发现三个问题。首次模型已发起澄清，宿主返回决策复核提示后模型自行结束，未等待选择。移除复核提示后收到选择，但正文夹带工具调用前的分析。额外文件场景出现原文尚未读完就询问文件权限。以上均按失败记录。

开发版由本地工具循环在审批或执行之前调用 `withToolPrerequisite`。前置条件未满足时保留拒绝记录，不把它当成用户拒绝；仍由宿主决定哪些调用有依赖。Demo 在报告读完后直接转发有效问题，交付时只取最后一次工具调用后的答复，执行详情保留过程。独立回放 `tools/replay-early-read.py` 主动触发一次过早文件请求，七轮本机响应通过。

| 真实模型复测 | 请求 | 实际读取 | 前置检查拦截 | 人工操作（测试程序代答） |
|---|---:|---|---:|---|
| 共同签章结论 | 4 | 四页 | 0 | 无 |
| 需用户裁决 | 5 | 四页 | 0 | 一次选择 |
| 需签章文件 | 6 | 四页及一个文件 | 1 | 一次文件审批 |

三组返回的金额均精确匹配，未向模型发送未获准的文件内容。未取得账单金额。每组仅代表该合成场景的一次最终复测，不推算通用成功率。Ubuntu 共享模型本轮未测。

### 审批等待期间来源被替换 · 2026-12-30

基线 `2553ef77` 上，`suspendedApprovalCannotOutliveTheOriginalPrerequisite` 在挂起审批后更换合成来源版本，工具仍返回了测试正文。修复后本地工具循环在实际执行协程中复核前置条件，覆盖人工审批和自动审批。显式拒绝不再请求第二次检查。无审批工具只在执行前检查。审批事件和最终的执行状态分别保留。检查失败时没有工具结果、文件或执行观察回调。原始授权仍需由宿主及接收端检查，不能撤回已经发出的操作。

小米 9 隔离包的 `ToolBillingFlowTest` 覆盖了错误会话、重复决定、审批期间替换来源和正常批准。重开任务文件及工具账本，替换组零次执行、零条费用，正常组执行一次并记录一条结算。使用合成工具和本地价格，无实际交易。额外读取回放先拦截一次提前调用，读完四页后只有一次获准读取。未改变公开 API 或模块依赖。

### 主聊天卡片的内容绑定 · 2026-12-30

基线 `b51e970e` 上用同一会话、任务、轮次、请求 ID 和决策序号构造内容不同的卡片。旧工具参数和旧表单均被接受。当前 `interactionFor` 在内存中绑定原始请求，处理时比对任务快照。来自本地工具循环的单项批准还要比对真实调用。展示层可翻译标题，决策引用应由原始任务创建。对于只发请求 ID 的自定义后端，库无法核对未提供的内容。

`RunApprovalTest` 覆盖单项、同范围授权、批量中的一个过期项和适配器改写入参。`HumanFeedbackTest` 覆盖问题、结构、来源和 URL 改变。保留普通后端、并发等待和错误会话回归。未把卡片参数复制到模型反馈或持久化决定记录。

小米 9 隔离包 15 项回归通过（85.894 秒），包含旧卡片、切错会话、重复提交、审批后来源改变、计费、异步回传与搜索撤权。新的旧卡片用例从同一任务复制并改写展示参数，走真实父会话决策接口，未使用真实付费服务。

### 传统会话与后台审批隔离 · 2026-12-30

`6a88a197` 基线上，传统 `ChatController.respondToApproval` 在空闲时也会注册一个未来的决定。两个并发同 ID 表单还会共用答案。修复初版又发现，审批卡片出现后立即点击“始终允许”，若后端在取走决定前替换了参数，旧决定和后续同名调用都会获准。以上问题均有先失败再通过的测试。

开发版为每轮创建独立的交互等待项。审批前后分别核对原卡片，重复审批 ID 不会共享同意，父工具的会话许可也不传给子任务。开发者可用 `decideFromSnapshot` 和 `answerFromSnapshot` 提交展示时的原始状态。旧的 ID 接口只能指向当前等待项，跨轮次的延迟事件仍需使用快照。任务详情的审批与表单也复用 `interactionFor`，卡片关闭或轮次失效后不再处理旧点击。

小米 9 隔离包在同一组内执行 17 项测试（92.535 秒）。两张同 ID 表单连续输入不同城市，切换会话时拒绝旧审批回调并继续操作新卡片。另用仓库 `server/main.py` 的 Pydantic AI 离线脚本模型通过本机临时反向映射复跑 5 项（40.723 秒），覆盖 AG-UI 同意和编辑参数、AI SDK 附理由拒绝、MCP 工具确认后填写表单，以及 AG-UI 问题回传。未用付费模型，也未在这一组重新验证所有协议的网络中断场景。

### 显式委托与回执丢失 · 2026-12-30

在 `3529efbb` 上用格式化回执时抛错模拟接单已提交但界面未获确认。并发重试同一消息返回不同任务。开发版允许宿主启用 `TaskRouter(..., deduplicateBackgroundMessages = true)`，对显式后台路径的同会话同消息重放返回首次任务和轮次。按新 ID 主动发送相同正文仍派新单，替换正文或执行者则拒绝。验收覆盖存储挂起时取消、重新打开存储、追问后重放、恢复期间撤权、并发收集以及旧调用兼容。仅对同一运行时及保留的任务生效，不为模型主动委派或外部写入提供幂等保证。

小米 9 本机 Ollama 协议回放，AUTO 下输入显式后台指令，先保持执行中，再在结果送达后分别调用一次重新生成。断言任务数、执行轮数、投递数均为一。首轮整页检索命中两个相同文本节点，限定到聊天列表并核对截图后确认只有一个用户气泡。截图同时暴露回执时间晚于结果的问题。Demo 只在对应结果可见且所有回答版本都是同一纯回执时收起该消息，保留原始控制器历史、模型回答和其他分支。没有调用付费模型或执行真实交易。

### 模型主动委派的重复调用 · 2026-12-30

`650f65e3` 上同一轮并发提交 A、A、B，原实现创建三项任务。开发版 `TaskRouter.backgroundCapability` 在父回复内按会话、原消息、执行者键和首尾去空白的目标匹配。首个接单的回复可继续拆分不同工作，其他订阅者及恢复后的重放只能取回已有任务的首轮标识，不能追加新任务或接管追问轮次。单测覆盖并发、错路由、撤权、配额、新消息和换执行者。独立 Maven 工程使用文件存储重建运行时，确认工作执行一次。不同措辞的同义请求在首轮仍可能视为不同任务，跨设备并发与外部写入需宿主另行协调。

小米 9 隔离包运行 14 项回归（91.499 秒），其中 Ollama 格式回放在同一轮发起两次委派，重新生成又发起一次，三个调用 ID 仅对应一个工作轮次和一份结果。保留工具记录，检查主聊天结果可见性。

百炼 `qwen3.6-flash` 真实推理使用合成费用。首轮发现测试标题固定显示 Qwen4，已修正，代理转发时用 `--model-label` 标记实际模型。复测包含一句能力问答，主动委派组共四次请求（主会话三次、后台一次），明确后台指令组两次（主会话一次、后台一次）。两组都正确列出车费 12 元、餐费 8 元、合计 20 元，单次接单和单次回报。未取得账单金额，模型未自然触发重复委派，重复路径由受控回放验证。能力介绍偏重 Markdown 和 Mermaid，后续需检查对用户可用能力的描述。

### 能力介绍与路由边界 · 2026-12-30

`f397d445` 在“你可以做什么啊？请用一句中文介绍。”中主要介绍 Markdown 和 Mermaid。只补充能力指引后第一次真机复测仍偏向渲染；去掉开头的渲染介绍后，重复运行又漏掉后台能力。Demo 现在只在默认配置绑定前台模型时说明角色，按当前路由、已启用工具和投递偏好提供有限示例。工具关闭时不提供委派说明。不会改写持久化配置、身份绑定、自定义系统提示或已连接的远端 Agent。说明可能受到模型表达影响，能力介绍本身不能授权执行。

小米 9 隔离包，百炼 `qwen3.6-flash`。两组分别走主动委派和显式后台指令，每组都先询问能力，完成合成费用任务后切回传统模式并分别开启和关闭工具。最终两组均通过。前者 7 次请求（主会话 3、后台 2、传统 2），后者 5 次（主会话 1、后台 2、传统 2）。每组只有一次派单、一轮任务、一份回报。两组共六次自我介绍均未调用工具或创建任务。后台多轮请求属于同一工作任务。金额为 12、8、20，未取得实际账单金额。关闭聊天投递的说明、关闭搜索或只给前台搜索权限、自定义系统提示和远端配置由单测覆盖。未测试每种模型对所有语言的回答。

### 并行审批定位与阅读位置 · 2026-12-30

在 `b4595dcc` 的双审批截图中，用户只能从底部 2/2 判断在处理哪条请求。现在主聊天与审批卡使用同一轮次选择，时间线用描边和 selected 语义标记。只有点击标题或切换请求才主动定位。开发者可单独使用 `ConversationReportNavigator`，无需把 Harness 交给 UI。导航器不持有审批句柄。详情、授权和表单仍由宿主按原请求复核。

- 小米 9 上的 `ConversationAlignmentTest` 使用 80 条固定消息，开启检查点，覆盖消息之前、消息之间与末尾的回执。同一 ID 的回执替换后只定位新位置。跳到中间后追加回执不应改变可见首项和偏移。缺失 ID 和卸载后的调用返回 false。
- `HumanFeedbackFlowTest` 使用手机本地 Ollama 协议固定响应。两个独立任务使用相同调用 ID，中间插入 40 条本地构造的历史消息。点击审批标题后检查原提问与当前卡片在视口内，点下一项后检查另一张卡片。拒绝两项后分别核对工具轨迹。短会话复核两张卡的选中语义及详情返回后的选择。
- `StreamingScrollTest` 复核上滑阅读、程序滚动和返回最新。未启动设备 TalkBack。截图发现第一条普通消息前已有回执时缺少轮次间距，已按主题间距排列。
- 37 项小米 9 组合回归通过。标题圆角调整后另跑 5 项关联用例通过。最终版 API、Lint 和 4 模块单测通过（470 项通过，65 项跳过）。最终间距版本的独立 UI 消费者 Debug 与 Release 均通过，项目依赖仅含 chat 和 ui。

### 同轮多个请求与跨任务同名调用 · 2026-12-30

旧 Demo 的通知只把任务与轮次写入 PendingIntent 的 action。同一轮里的后一次审批会复用前一次的入口。现在使用 `AgentTask.deliveryFor(REQUIRE_ATTENTION).key`，打开时检查当前问题。当前活动问题与旧链接不匹配时不展示新的操作，已结束的历史轮次仍可只读回看。通知打开的审批页在该问题结束后关闭。主聊天提交决定仍由原交互句柄复核。

手工构造同一轮两次复用审批 ID 的快照会触发投递去重。实际运行时会拒绝重复 ID，表单也有独立去重。保留原行为和 TaskDelivery 存储格式。运行时回归依次发出 shared、shared、next，验证只出现两次用户决定，旧句柄不能回答 next。主动汇报测试验证旧摘要失效且新请求只唤醒一次。

小米 9、API 30、隔离包，Ollama 协议回环固定响应。以下用例显式发送系统活动通知的 PendingIntent，未操作系统通知栏。每次点击拒绝都要验证工具轨迹和归属。

- `HumanFeedbackFlowTest.lateNotificationCannotOpenTheNextApprovalInTheSameRun` 同一轮出现两次剪贴板审批。第二项出现后再用第一条通知，不打开第二项。新通知定位正确，两个决定均为拒绝。
- `HumanFeedbackFlowTest.parallelTasksWithTheSameCallIdKeepDistinctCardsAndAlerts` 两个任务都使用 shared。切到第二项，打开第一项的通知再返回，仍选中第二项。先拒绝第二项，再拒绝第一项。各自只有一条拒绝，模型请求只含对应草稿。
- `tools/evaluate-approval-recovery.py` 定向强停复验，PID 24205 → 24355。旧授权失效，新审批独立。未覆盖低内存系统回收或后台冷启动的通知栏手势。
- MIUI 返回桌面后同一用例连续启动两次 Activity 曾停在第二次启动。拆成独立的历史轮次与错误会话用例后均通过，保留原有未读检查。测试机在桌面时由主机显式拉起隔离包，未更改系统权限。

### 真实通知与审批中断 · 2026-12-30

在已安装隔离版 Demo 与测试 APK、解锁并开启通知的小米 9 上运行 `python3 tools/evaluate-approval-recovery.py --serial SERIAL --package dev.ai.elements.demo.recovery.start9trial`。仅用于一次性测试环境。准备阶段会重置该测试包的聊天记录、模型及工具配置。脚本核对就绪信号和 PID 后强停隔离包，保存两段日志和四张截图。第一段预期出现进程退出，只有前后 PID 对应且第二段断言全部通过才算成功。

- 设备 API 30。内置 MOCK 不授予主聊天处理权限，改用回环地址的 Ollama 协议固定响应，跨进程复用原配置。未接入付费推理。两次审批均从 Android 的活动通知取出真实 PendingIntent 并发送，核对任务、原会话与轮次。未在系统通知栏手动点击。
- PID 22674 在等待审批时强停，22832 从历史记录重新进入原会话。旧决定在重试前后都被拒绝。用户明确确认重试后才创建第二轮，主会话拒绝剪贴板调用，检查模型收到拒绝结果、新轮次回执仅一条。
- 首次核对工具轨迹发现额外的 OUTPUT_ERROR。消息流关闭时保留 Interrupted 标记。只有原轮次有审批中断记录且仅有一个匹配标记时，时间线才显示未完成。真实错误和歧义记录保持原状。审批文本的展示不改参数和决定。
- 截图复核发现重试期间旧卡暂时退化为通用工具计数。现在按原会话、任务、轮次和终态读取历史步骤摘要，不把旧轮次的参数、结果或审批句柄传入聊天。复测确认新审批显示时旧卡仍标注未完成，拒绝后新卡标注被拒绝。

### 旧轮次恢复与积压通知 · 2026-12-30

在 `708a6038` 上新增 `restoreCannotBorrowCurrentPreferencesForMissingAttempts` 首次失败。旧快照中缺失渠道的历史尝试没有被限制，投递观察器还能用当前配置创建绑定。现在接单负责写入渠道，恢复时为缺失的当前轮次和历史尝试补空集合，观察器仅查询。渠道类型错误或混入未知值时保留原记录、停止该轮新投递。投递前仍要逐项核对当前设置、原渠道与原会话授权。已经送达的历史内容保留。

小米 9 隔离包的 `staleOutboxCannotDeliverMissingMalformedOrNarrowedRoutes` 预存五组聊天与通知，重建队列与投递服务。渠道缺失、错误类型、未知枚举、空集合、仅聊天同时存在，只有最后一组回报一次，通知回调零次。回归 26 项通过。测试记录回调，未实际弹出系统通知，服务重建也未模拟系统杀进程。单测共 466 项通过、65 项跳过。API、分层、Demo lint 与本地 Maven 独立消费者通过。

### 静默委托的渠道与入口 · 2026-12-30

`921b3b69` 上创建未授权聊天回报的任务，重新打开开关后，`permitsChat` 为假但 `backgroundRuns` 仍暴露进度。小米 9 复现后，Demo 用 `DeliveryBoundStore` 在发布新任务前先保存允许的渠道，同批任务使用同一份偏好。渠道写入失败阻止任务保存。若随后任务保存失败，可能留下没有对应任务的渠道记录。旧版本从未记录渠道的历史任务无法推断其原始偏好。

重建投递服务、开关变化、离开和重开会话后，原轮次都不补发聊天正文和进度。原始提问与本地“任务详情”入口保留。点击时复查会话、授权与轮次，过期入口不跳转。只影响 Demo 的投递和展示，已有聊天历史保留，不自动撤销任务执行权限。

首轮合并回归中，隔离包的投递设置仍为全关，25 项中有 8 项失败。独立测试初始化时显式设置渠道并等待临时偏好恢复写盘，最终小米 9 上 25 项通过（101.867 秒）。百炼 `qwen3.6-flash` 在同一隔离包运行两组 `--task-center-only` 合成费用测试。模型委派共 4 次请求，显式后台指令共 2 次，两组均只启动一个工作轮次，结果含 20，回报列表无该轮次，入口打开对应详情。退出后核对磁盘渠道为默认值。没有真实交易，未取得账单金额。

## 用户路径和覆盖边界

“可用”表示表内限定流程有实现和测试。“部分”列出差异。“待做”保留明确的验收入口。各项不能相加推断整个产品的覆盖率。0.7.0 之后的更新均为开发版。

| 能力 | 参考实现 | AI Elements 当前路径与差距 |
|---|---|---|
| 前台交谈与委派 | Mika [DeskTaskPort](https://github.com/wangzan101/Mika/blob/5e59d28732914bfdd0b0ceb4e105c9a541022af1/core/src/main/kotlin/com/wangzan101/mika/core/frontdesk/DeskTaskPort.kt)，OpenMinis [AgentJobRegistry](https://github.com/OpenMinis/OpenMinis/blob/91901db77349579890c2449d607a19e93caf5274/src/android/app/src/main/java/com/openminis/app/agent/jobs/AgentJobRegistry.kt#L18-L37) | 可用。普通对话、显式后台、自动委派，区分同步子代理与持久任务。用 `TaskRouter` 解除等待，原任务继续。已有连接独立接入。 |
| 任务队列和资源 | Mika [TaskQueueOps](https://github.com/wangzan101/Mika/blob/5e59d28732914bfdd0b0ceb4e105c9a541022af1/app/src/main/java/com/wangzan101/mika/task/TaskQueueOps.kt) 与 [ResourceScheduler](https://github.com/wangzan101/Mika/blob/5e59d28732914bfdd0b0ceb4e105c9a541022af1/app/src/main/java/com/wangzan101/mika/task/ResourceScheduler.kt)，OpenMinis [单父会话名额](https://github.com/OpenMinis/OpenMinis/blob/91901db77349579890c2449d607a19e93caf5274/src/android/app/src/main/java/com/openminis/app/agent/jobs/AgentJobRegistry.kt#L176-L209) | 可用。全局并发、原子资源预留、单会话并发与排队上限均已就绪；开发版新增只读 `TaskRuntime.queueStatus()`（`QueueBlockReason`/`QueuedTaskInfo`）、`TaskRuntime.setConversationPriority`（与 `queueStatus()` 顺序一致）及 `detectResourceWaitCycle` 等待环检测；Demo 任务中心已接入 `QueueStatusBanner`、`TaskQueueStatusNotice`、等待环提示（`detectQueueWaitCycle`）及普通/优先切换。 |
| 阶段与完成证据 | Mika [TaskStages](https://github.com/wangzan101/Mika/blob/5e59d28732914bfdd0b0ceb4e105c9a541022af1/core/src/main/kotlin/com/wangzan101/mika/core/agent/TaskStages.kt#L21-L54)、[TaskProgress](https://github.com/wangzan101/Mika/blob/5e59d28732914bfdd0b0ceb4e105c9a541022af1/core/src/main/kotlin/com/wangzan101/mika/core/agent/TaskProgress.kt#L80-L100) 与[维护记录](https://github.com/wangzan101/Mika/blob/5e59d28732914bfdd0b0ceb4e105c9a541022af1/docs/experience/patterns/task-goal-progress.md) | 部分。开发版 `GoalPlan` 接受宿主核定的依赖图，检查原始工具回执并区分可领取、待核对和已验证；`GoalPlan.replan` 支持原子演进有向无环计划并拒绝 `IN_PROGRESS` 冲突；新增 `GoalPlanDraft`（`parseJson` 严格解析候选 JSON 草案、忽略伪造状态/批准字段，须显式 `approvedByHost = true` 才能经 `approve`/`replanApproved` 生效）。开放域验收标准自动推断仍留由宿主审定。 |
| 最终答案核验 | Mika [AnswerReview](https://github.com/wangzan101/Mika/blob/5e59d28732914bfdd0b0ceb4e105c9a541022af1/core/src/main/kotlin/com/wangzan101/mika/core/agent/AnswerReview.kt#L20-L41)，OpenMinis [SubAgentTermination](https://github.com/OpenMinis/OpenMinis/blob/91901db77349579890c2449d607a19e93caf5274/src/android/app/src/main/java/com/openminis/app/agent/jobs/SubAgentTermination.kt) | 部分。开发版新增 `reviewBeforeDelivery`（`DeliveryReview.kt`）与有序写后重新观察校验 `verifyPostWriteObservation`（支持按 `location` 精确匹配、`requiredTools` 校验、仅返回不透明调用 ID），Demo `PersonalTaskService.kt` 已接入 `CHAT` 完成报告门控及可选 `requirePostWriteObservation` 开关。开放域通用事实核验仍待做。 |
| 中途追加和人工处理 | Mika [BeforeAccept](https://github.com/wangzan101/Mika/blob/5e59d28732914bfdd0b0ceb4e105c9a541022af1/core/src/main/kotlin/com/wangzan101/mika/core/agent/BeforeAccept.kt)，OpenMinis [回调](https://github.com/OpenMinis/OpenMinis/blob/91901db77349579890c2449d607a19e93caf5274/src/android/app/src/main/java/com/openminis/app/agent/jobs/AgentCallback.kt) | 可用。精确轮次审批、提问、追加、停止与状态回传可用；`reviewBeforeDelivery` 在交付前拦住尚未纳入的新增 `followUps`（`FOLLOW_UP_PENDING`）；开发版新增 `FollowUpRecheck.kt`（`formatCoalescedFollowUps`、`planFollowUpRecheck`，XML 转义并禁止重放未确认写操作）及 `TaskRuntime.setCoalesceFollowUps` / `resumeFollowUpsCoalesced` 将多条待处理约束合并为单轮重检，Demo 已默认开启。 |
| 预算与超时 | OpenMinis [SubAgentBudgetClock](https://github.com/OpenMinis/OpenMinis/blob/91901db77349579890c2449d607a19e93caf5274/src/android/app/src/main/java/com/openminis/app/agent/jobs/SubAgentBudgetClock.kt#L3-L23) 与 [SubAgentResume](https://github.com/OpenMinis/OpenMinis/blob/91901db77349579890c2449d607a19e93caf5274/src/android/app/src/main/java/com/openminis/app/agent/jobs/SubAgentResume.kt) | 可用。运行与任务累计时间、工具、Token、金额上限及断线恢复已有。开发版 `BudgetWatch`/`BudgetLedgerState` 支持跨重启单次预警、上限受控延长审批（拒绝/超时不增额且不重置累计上限）以及须独立授权的单次无工具收尾认领；Demo 已通过 `TaskBudgetStore` 与 `AgentRuntime.taskPolicy`（`applyBudgetExtension`）让已批准延长同时作用于单轮与累计上限，并经 `generateBudgetWrapUp` 将零工具收尾摘要持久化至 `task-budgets-wrapups.json`（真实账单仍由服务商核算）。 |
| 结果补投和主动汇报 | Mika [ReportPolicy](https://github.com/wangzan101/Mika/blob/5e59d28732914bfdd0b0ceb4e105c9a541022af1/core/src/main/kotlin/com/wangzan101/mika/core/frontdesk/ReportPolicy.kt)，OpenMinis [FollowUpRetry](https://github.com/OpenMinis/OpenMinis/blob/91901db77349579890c2449d607a19e93caf5274/src/android/app/src/main/java/com/openminis/app/agent/jobs/FollowUpRetry.kt#L3-L26) | 部分。结果队列、授权重检、合并与静默时间、重开后去重已有。开发版 `TaskOutbox.flushClassified` 区分 `PARENT_BUSY`、`TRANSIENT_FAILURE`、`AUTHORIZATION_REVOKED` 与 `PERMANENT_FAILURE`，支持有界退避重试、可查的 `failures()` 原因记录与终态去重；Demo `TaskAlertDelivery` 已切换为 `flushClassified` 并暴露 `failures`，任务中心与 `TaskModeMenu` 徽章已透出受阻投递。未知计费结果仍不自动重发。 |
| 中断识别 | OpenMinis [InterruptedTailDetector](https://github.com/OpenMinis/OpenMinis/blob/91901db77349579890c2449d607a19e93caf5274/src/android/app/src/main/java/com/openminis/app/agent/InterruptedTailDetector.kt) | 部分。执行记录、已批准请求失效、安全只读步骤恢复可用；开发版新增 `diagnoseInterruptedTail`（`InterruptedTail.kt`），区分无输出、工具未执行、待审批、未确认/失败写操作、工具已返回待最终推理与部分答复，并给出 `replaySafe` 判断（仅含不透明调用 ID）。Demo `RecoveryActions` 已接入 `recoveryGuidance` 展示诊断提示、待确认调用 ID 与写操作二次确认文案。 |
| 上下文与重复调用 | Mika [ContextRecovery](https://github.com/wangzan101/Mika/blob/5e59d28732914bfdd0b0ceb4e105c9a541022af1/core/src/main/kotlin/com/wangzan101/mika/core/agent/ContextRecovery.kt)，OpenMinis [ContextTrimPlanner](https://github.com/OpenMinis/OpenMinis/blob/91901db77349579890c2449d607a19e93caf5274/src/android/app/src/main/java/com/openminis/app/ui/chat/ContextTrimPlanner.kt) 与 [ToolLoopDetector](https://github.com/OpenMinis/OpenMinis/blob/91901db77349579890c2449d607a19e93caf5274/src/android/app/src/main/java/com/openminis/app/agent/ToolLoopDetector.kt) | 可用。按轮裁剪、工具结果压缩、摘要缓存与重复调用限制已有。开发版 `withHistoryCompaction` 先执行 `ToolOutputCompaction` 再做 `HistoryWindow.select`，并在摘要回注后通过 `fitSummaryToWindow` 二次估算预算（超限时二分裁剪或回退省略提示），验证首轮固定规则与 `pin` 用户纠正在多级缩减和摘要后保持原文。 |
| 人格、偏好和记忆 | Mika [TaskMemoryRecorder](https://github.com/wangzan101/Mika/blob/5e59d28732914bfdd0b0ceb4e105c9a541022af1/core/src/main/kotlin/com/wangzan101/mika/core/learn/memory/TaskMemoryRecorder.kt)，OpenMinis [SoulUserProfile](https://github.com/OpenMinis/OpenMinis/blob/91901db77349579890c2449d607a19e93caf5274/src/android/app/src/main/java/com/openminis/app/agent/SoulUserProfile.kt) 与 [MemoryTools](https://github.com/OpenMinis/OpenMinis/blob/91901db77349579890c2449d607a19e93caf5274/src/android/app/src/main/java/com/openminis/app/tools/MemoryTools.kt) | 可用。限定在身份与资料分别授权、候选核对、纠正、遗忘与隔离。开发版已为 `FileTaskStore.replaceSnapshot`、`TaskPlanStore`、`FileMemoryStore` 与 `TaskMonitor` 补齐 `.lock` 侧车文件 `FileChannel.lock()` 协同锁（`CrossProcessFileLockTest` 已验证双 OS 进程真实阻塞）；Demo `UserProfileSettings` 已并行接入 `UserProfileReview`（候选确认/拒绝、修改撤回指纹与全量清理）。跨日质量与双实体设备另测。 |
| 定时和条件触发 | Mika [ExecutionWindow](https://github.com/wangzan101/Mika/blob/5e59d28732914bfdd0b0ceb4e105c9a541022af1/core/src/main/kotlin/com/wangzan101/mika/core/trigger/ExecutionWindow.kt) 与 [TriagePlanner](https://github.com/wangzan101/Mika/blob/5e59d28732914bfdd0b0ceb4e105c9a541022af1/core/src/main/kotlin/com/wangzan101/mika/core/proactive/TriagePlanner.kt)，OpenMinis [ScheduledTargetDelivery](https://github.com/OpenMinis/OpenMinis/blob/91901db77349579890c2449d607a19e93caf5274/src/android/app/src/main/java/com/openminis/app/scheduled/ScheduledTargetDelivery.kt) | 部分。WorkManager、原会话目标、单次触发去重、电量条件及开发版 `ExecutionWindow`（日间/跨夜窗口、时钟回拨防护、`SKIP`/`RUN_ONCE_COALESCE`/`EXPIRE` 错过窗口策略）与 `evaluateEventTriage`（来源/分类过滤、冷却与滚动窗口限频）均已就绪，Demo 自动化设置已接入窗口时段、错过策略与冷却配置并门控电量观察触发。各厂商 ROM 长期限制下的自主唤醒仍需真机验收。 |

## 本轮实现与接入

- `harness-planning` 保存步骤、执行者、前置步骤的完成版本和本地回执引用。宿主持有经批准的步骤和依赖定义，重启时按原定义重建。模型工具仍只能读写普通计划。删除、改写或重新计算前置结果时，下游不得继续使用旧证据。使用新执行编号，先核对已有工作再重试，执行中断不能仅凭步骤状态重新派单。
- `harness-runtime` 在宿主选择的会话安装并发上限与新派单排队上限。人工等待占用执行槽位。已饱和的会话不预占其他会话需要的资源。降低限额不打断已运行任务。已有触发重试可找回原任务，追加到原任务的文字和远端既有回执不属于新派单。宿主应在每次恢复前设置策略。
- [端到端测试](../demo/src/test/kotlin/dev/ai/elements/demo/LivePersonalAgentTest.kt)通过两个独立计算任务和一次汇总检验依赖关系。每一步需要来自正确会话、指定执行者、精确轮次的成功工具输出。只验证合成算式的预期值，未测试任意自然语言目标的自动分解。示例和测试在宿主组合两层，两个库没有增加相互依赖。
- [目标测试](../harness/harness-planning/src/test/kotlin/dev/ai/elements/harness/planning/GoalPlanTest.kt)覆盖争抢、重启、撤销、循环依赖与过时结果。[调度测试](../harness/harness-runtime/src/test/kotlin/dev/ai/elements/harness/runtime/TaskPolicyTest.kt)覆盖跨会话名额、资源和恢复。[独立接入](../samples/published-consumer/in-app-agent/src/test/kotlin/PlanProgressConsumerTest.kt)只依赖发布坐标。

## 追问回归 · 2026-12-26 开发版

复核上述源码快照的 Mika `BeforeAccept` 和 OpenMinis `AgentCallback`、`SubAgentTermination`。本项目由运行时在轮次结束时做决定，宿主负责确认和回报。模型正常结束也可能伴随工具超时。旧版在模拟写入超时后自动发起第二次请求。现在若有排队追问且最新回复存在默认写类别的未确认调用，运行时保留追问，禁止重启原指令并等待明确恢复。成功写入、拒绝写入和普通读取失败仍可继续。未分类的远端工具需要宿主补充语义，提示词不能保证外部操作只发生一次。

百炼 `qwen3.6-flash`，合成数据，JVM 实测。运行 `LiveHarnessEvalTest.coalescedFollowUpRecheckIncorporatesMultipleConstraints`，要求只保留上午十点前的火车，排除航班与晚班车。过滤优先复用上一答复中的充分信息，不额外回传原始工具输出。

| 轮次 | 请求 | 读取 | 输入 / 输出 token | 用例耗时 |
|---|---:|---:|---:|---:|
| 修改前 | 5 | 未计数 | 2669 / 2728 | 26.910 s |
| 修改后 1 | 3 | 1 | 1246 / 4264 | 40.376 s |
| 修改后 2 | 3 | 1 | 1243 / 3231 | 28.604 s |
| 修改后 3 | 3 | 1 | 1259 / 1318 | 12.185 s |

四轮均答对。输入和请求次数下降，输出和耗时波动，单次基线无法证明降费或加速。另跑 `LivePersonalAgentTest` 的 `researchWhileChattingThenFollowUp`、`resumeGoalAndDeliverWithoutReplayingWork`，2/2 通过，共 6 次请求。未做本轮设备、跨模型或跨日验证。

## 个人助理跨模型回归 · 2026-12-26

用 `tools/evaluate-live-harness.py --personal` 对每个模型运行一轮九场景基线及一轮调整后评测。模型接收合成输入。下表请求量和 Token 为调整后整轮统计，均收到了用量。早期八场景试跑中 GPU 掉线，Muse 仅通过 1 项，7 项失败。该轮没有并入九场景对照。

| 模型 | 调整前 | 调整后 | 请求 | 输入 / 输出 Token |
|---|---:|---:|---:|---:|
| Qwen4 35B | 8/9 | 9/9 | 29 | 6727 / 1516 |
| Muse Glimmer 1.5 30B | 9/9 | 9/9 | 29 | 16307 / 6456 |
| 百炼 Qwen3.6 Flash | 8/9 | 9/9 | 29 | 8052 / 5079 |

- 两次失败均为简报提到应排除的航班。仅在有已授权的偏好字段时，补充选择任务中省略不匹配详情的提示。单轮成功不能保证严格隔离，需限制可见范围时用宿主过滤并按原始条目渲染。
- 新增 `recoverBookingAfterLostReceipt`。模拟供应方写入后丢失回执，排队两条追问，重建运行时后拒绝旧审批和原任务重启，确认后只开放查单。核对旧轮次的错误回执，断言一次写入、一次查询，返回车次和座位并省略价格。Demo 恢复入口也改用合并追问。
- JVM 实测通过同一种 OpenAI 兼容接口。仍需覆盖设备进程被杀、真实外部服务幂等键、异构协议工具分类与跨日交付。未进行实际交易。

## 复杂目标与故障恢复 · 2026-12-26

在 Pixel 9 API 36、arm64、4 KiB 页的独立测试包上，使用百炼 `qwen3.6-flash` 与真实计算器工具。模型提出依赖，宿主仅接受独立的交通和住宿输入与依赖二者的汇总，按已批准 ID 绑定算式。测试没有付款、订票或开放任意工具。

| 故障点 | 恢复断言 | 累计百炼请求 |
|---|---|---:|
| 首次规划和交通费核验完成，住宿请求到达回环中继 | 终止目标进程。再次加载时交通费 258 已验证、住宿待核对、汇总受阻 | 3 |
| 仅中断测试连接 | 住宿重试失败并落盘，未转发到模型 | 3 |
| 模拟器系统重启，启动 ID 变化 | 重新核对原输入，完成住宿费 350。模型提出净额步骤，保留两份回执，扣除 40 得 568 | 8 |
| 净额工具回执已落盘，计划尚未完成 | 再次终止进程。原执行者凭回执幂等完成，两次确认后所有步骤均为已核验 | 8 |

`GoalPlan.claimNext` 原子领取一个就绪步骤。`retryInterrupted` 校验预期执行者与上游版本，不提供外部事务保证。测试驱动在重启后主动拉起应用，未覆盖开机自启、改变全机网络、请求已到供应方但计费结果未知、真实写交易或不同厂商系统。见[运行方法](../docs/zh/develop/testing.md#goal-recovery)及 [Android 测试](../demo/src/androidTest/kotlin/dev/ai/elements/demo/GoalRecoveryEvaluationTest.kt)。

## G / I 只读恢复与故障注入 · 2026-12-26

`harness-runtime` 新增可选 `ReadOnlyTaskRunner`。宿主负责唤醒、授权和判定暂时性故障，执行器负责判断本轮能否重试、退避、总次数和过期轮次。保留普通 `TaskRuntime` 原行为。计划存储与执行存储仍各自提交，不能假定两者构成一个事务。

- [离线故障测试](../harness/harness-runtime/src/test/kotlin/dev/ai/elements/harness/runtime/ReadOnlyTaskRunnerTest.kt)覆盖双唤醒单派发、1s/2s 退避、重开后次数限制、审批与输入等待、不确定写、取消、权限变化、预算耗尽及未知后端错误。独立消费者核验原失败与新成功的历史关联。
- 上述行程场景已改用 `recover` 替代两处直接重启。断连后返回 `WAIT_FOR_NETWORK`，应用重开并收到测试宿主确认后恢复，四阶段累计请求 3 / 3 / 8 / 8。没有依据字符串猜测错误类型，也没有启动生产后台常驻服务。
- 追加一次本地 HTTP 429 拒绝，携带 `Retry-After: 5`。Pixel 9 模拟器实测间隔 5.256 秒。拒绝不转发到百炼，重试保留同一个计划执行者。住宿共四轮，分别为进程中断、测试连接断开、限流和成功。整条链路仍是 8 次上游请求。ProviderErrorKind 与等待时间从结构化错误获取，鉴权失败、配额耗尽、无效请求及不明 HTTP 错误即使宿主误判为暂时故障也不会自动重试。
- 下一步加入长期离线调度、计划接管后尚未创建新任务就退出的故障点，分别测试恢复成功与拒绝路径。

## G / I 搜索服务替代 · 2026-12-26

`harness-web-search` 中的 `withApprovedFallback` 限制为两个不同的内置服务。主备共享请求数上限，分别检查授权、预留费用和限流冷却。搜索服务未返回有效结果不等于拒绝请求，不据此换服务。跨引擎共享 SearchApi 额度、同一 Keenable 的两种入口、嵌套路由和单边域名限制均在创建时被拒绝。

[故障用例](../harness/harness-web-search/src/test/kotlin/dev/ai/elements/harness/search/SearchFallbackTest.kt)覆盖并发、撤权、未知费用、取消、域名与来源核对。百炼 Qwen3.6 Flash 使用一次已批准的工具调用，Tavily 本地样例拒绝后调用博查本地样例，回答包含正确日期和原始链接。未使用真实搜索密钥，未验证供应商账单。Demo 未默认开启跨服务发送。

## Demo 搜索授权 · 2026-12-26

指定外部服务模式增加可选备用服务。两端沿用各自的 SecretStore 引用，密钥轮换或路由变化使旧任务授权失效。显式确认主服务对 429 不计费后才可启用。主备均受同一设置版本保护，审批覆盖两个接收方。服务级次数独立计数，任务账本仍按一次逻辑调用预留，未拆分服务商实际价格。

[页面验收](../demo/src/androidTest/kotlin/dev/ai/elements/demo/WebSearchFlowTest.kt)使用合成密钥在独立测试包中完成。覆盖保存、替换、删除、后台授权和过期设置拒绝。实际查询切换由搜索 SDK 的本地 HTTP 样例验证。未向供应商发送用户密钥。

## H / I 系统重启后的后台恢复 · 2026-12-26

在 [ReadRecoveryWorker](../harness/harness-scheduler-runtime/src/main/kotlin/dev/ai/elements/harness/scheduler/ReadRecoveryWorker.kt) 中，任务与轮次共同构成唯一工作名。只有 `WAIT_FOR_NETWORK` 进入 WorkManager 退避，三次唤醒上限独立于模型执行预算。任务所有者负责每次重新核对授权、费用和原始轮次。工作队列与计划文件没有跨库事务。参见[独立消费工程](../samples/published-consumer/sites/src/main/kotlin/ReadWake.kt)。

- 仅靠最初登记的任务，两轮重启后未在等待期内收到凭证。另两轮在车票核验时停止，其中一次记录到模型正常结束但计算工具调用为零。保留严格核验。最终中继对已批准的计算步骤指定唯一计算器，结果返回后禁用工具。计划和重规划仍由模型提出。
- 最终验收使用 Pixel 9 API 36、百炼 Qwen3.6 Flash。初次规划并验证车票后，终止进程并在本机中继注入断连。两次登记只留下一个待执行工作。系统重启后，独立包开机接收器复核同一轮次，Worker 验证上游并查算住宿费 350。中继注入的 429 要求等待 5 秒，实测 5.029 秒。此时累计 5 次上游请求，测试尚未重新启动 Activity 或 instrumentation。
- 后续由测试继续驱动重规划与净额核验。扣除 40 得到 568，再次终止应用，重开补记完成未额外请求模型。四段累计为 3、3、5、8，最终核对仍为 8。
- 开机接收器仅注册在隔离验收包。中继通过 adb reverse 复连，没有修改全机网络。未验证普通 Demo 自动执行、用户强行停止后的唤醒、长期离线或厂商后台存活率。一次通过不能作为可靠性统计。

## 正式 Demo 的联网任务 · 2026-12-26

- `gatedTaskPolicy` 在运行时选取下一份工作前检查外部资源。等待任务仍为 QUEUED，不占执行名额或提前锁定同组资源。门控须在读取存储前安装。已有构造器不变。
- `ConnectedTextQueue` 在应用启动和队列变化时登记 WorkManager 工作。任务与轮次同时匹配、原始模型及凭据代次不变、预算与授权有效时才放行。关闭后重新开启会产生新版本。无网络时也登记到期检查，系统可推迟调度。请求发出后不自动重放。
- Pixel 9 API 36，百炼 Qwen3.6 Flash。通过正式设置页启用，手动委派合成问题，工作队列独立登记。中继只接受一条用户消息且拒绝工具与重复提交。一次请求返回 180，一条费用记录。关闭授权后模拟提交旧任务，未开始执行。再次开启、过期和凭据轮换均拒绝旧绑定。
- [独立 Maven 用例](../samples/published-consumer/personal-agent/src/test/kotlin/RunProgressConsumerTest.kt)覆盖关闭并重建任务库后条件恢复，JVM 另测重复唤醒、取消和过期边界。未在设备上实际等待 24 小时、切换整机网络或验证普通 Demo 开机自启。带工具任务仍需原审批和恢复路径。

## 交接完成但尚未入队 · 2026-12-26

`GoalPlan.transferInterrupted` 将前任执行编号与本次不透明操作编号随步骤一起原子落盘。八个并发调用中一个取得归属，其余七个读到同一次交接。旧编号不能重新接管当前步骤。权限、上游证据、步骤状态或交接身份不匹配时拒绝。旧计划文件没有交接字段，不能据此推断已接管。

Pixel 9 API 36、百炼 Qwen3.6 Flash，独立验收包运行 `--handoff`。三次 SIGKILL 分别发生在住宿请求进行中、交接落盘但还未登记重试、净额回执落盘但计划未完成。系统重启后 Worker 读到 `ALREADY_ACQUIRED`，核对原失败轮次与授权，确认没有活动任务，再按原运行编号恢复。回环中继模拟断连和 429，要求等待 5 秒，实测 5.040 秒。后台核验住宿费 350 时累计 5 次上游请求，净额 568，完成复核后仍为 8 次。计算器调用由宿主指定。

该结果覆盖一轮合成只读场景。计划存储与任务存储没有组成单一事务。若队列已经推进到其他轮次，旧唤醒不会盲目重发，仍需独立对账。真实支付等写入不得通过此接口绕过核验。

## 重试入队后与首次派发之间 · 2026-12-26

`ReadOnlyTaskRunner` 重开后先保留排队重试，核对 `queuedRetryParent()` 和计划交接，再按已有队列编号恢复。保留外部资源门控。排队记录不能包含执行痕迹、修改过的提示、追问或不确定写入。模拟跨日撤权、预算收紧、重复唤醒和取消均有 JVM 覆盖。独立消费者从文件重开后验证旧唤醒无调用、恢复后执行编号相同。

Pixel 9 API 36 与百炼 Qwen3.6 Flash 的 `--queued-retry` 实验中，首轮应用在准备阶段异常退出，第二轮未在等待期内得到后台回执。补充脱敏诊断后第三轮通过。重启后持久记录依次为中断、网络失败、排队。Worker 首先拒绝旧唤醒，复用原排队编号，遇到中继模拟 429 后等待 5.039 秒。三次进程终止、系统重启、重规划及最终回执复核共计 8 次上游请求，净额 568。未证明首次两轮的具体原因，单轮通过不能推算长期可用性。

## 已批准的局部修复与本地检索

- `GoalPlan.refreshInvalidatedReads` 只重置宿主明确允许重算、已完成且证据失效的步骤及其失效依赖链。受影响步骤中有未授权、无可信完成标记或仍在执行的工作时，整次拒绝。原有执行编号不可再次领取该步骤。该方法仅改计划，不调用模型或工具。
- `VectorKnowledge.withLocalFallback` 使用相同文档快照。在具名向量服务明确返回匹配的 402、429 或 503，且宿主批准后，在本次作用域内转为本地关键词检索。不会再向第二家服务发送文档。此前已完成的向量请求可能产生费用。此处为 JVM 与独立 Maven 验证。

## 并行派发、局部恢复与汇合 · 2026-12-26

`harness-planning` 的 `GoalPlan.executeReady` 在持久化领取步骤时取得直接依赖的执行编号和回执引用，锁外执行宿主回调。每次调用限制并发与总步数，每步最多领取一次。普通异常和分支自身超时不会终止其他独立分支。外层取消会向下传播。不能核验时保留原执行者，不自动重新派单。重新调用前核对已有任务与回执，仅将确认已停止且可安全重复的读取按步骤和旧执行编号列入 `approvedReadRetries`。

- [离线用例](../harness/harness-planning/src/test/kotlin/dev/ai/elements/harness/planning/GoalPlanTest.kt)覆盖并发竞争、预算步数上限、错误执行编号、过期证据、撤权、局部超时和取消。独立 Maven 消费工程验证两个分支及其汇合。
- 百炼 Qwen3.6 Flash 在 JVM 上运行十个个人助理场景，10/10 通过，35 次模型请求，输入 10477、输出 5269 Token。新增的行程任务在住宿分支首次模型请求前注入本地失败。交通费 258 已验证。重开任务与计划库后未经批准时不派单。批准住宿分支后核验 350，再由汇总步骤扣减 40，得到 568。共 6 次模型请求、7.745 秒。未使用真实交易，未实际杀死 Android 进程。
- 限额按协调调用计算。应用仍需对不同协调者执行全局限额，在任务投递前检查当前授权，处理不确定交易和孤立执行记录。

## 正式 Demo 任务中心与并行恢复 · 2026-12-26

从个人助理任务中心创建一个父任务。A、B 两个子任务使用同一已绑定模型的独立上下文，第三步依赖两份完成回执。仅开放计算器。子任务历史和计划文件随父任务归属清理。进度页可展开每步的执行次数、参数、输出和中断记录。重开只读历史不启动推理，用户确认后继续缺失的步骤。模型、凭据或已配置预算变化后原授权失效。

[界面测试](../demo/src/androidTest/kotlin/dev/ai/elements/demo/ParallelGoalEvaluationTest.kt)使用独立包和百炼 Qwen3.6 Flash。从 UI 输入行程并启动，在 A 已有交通费 258、B 首个请求仅到达中继、汇总仍受阻时终止应用进程。重新从任务列表打开同一任务，核对 A 的工具回执，再确认补跑。B 记录为一次中断、一次完成，住宿费 350。汇总扣减 40 得到 568。百炼收到六次请求，父任务预算账本另有一笔中断预留，未擅自确认为已收费。

该测试仅在中继指定计算器，普通 Demo 由模型决定是否调用。首轮通过。加入截图时有一次界面确认后的测试等待超时，改为等待新轮次创建后再检查最终状态，英文和中文验收均通过。该双分支场景使用同一模型。

扩展场景 `--parallel-dag` 在同一百炼连接上显式选择 qwen-plus 作为复核员 C，A、B 和汇总使用 qwen3.6-flash。A 完成且 B 在中继等待时杀进程。重开后可请求主模型给出建议，只发送步骤编号、状态和依赖。首轮未得到可展示的建议，界面提示人工核对。明确空依赖规则后复测选中 B，确认前执行记录未变。确认后 A 原执行编号不变，B 补跑，C 读取 258 与 350 得到 608，汇总为 568。中继记录 9 次上游请求，账本 10 笔，包含 1 笔未确认预留。撤销备用模型授权后原任务授权校验失败。默认最大并发为 2，图由用户指定，未验证自由规划、写交易或整机重启。

## 中文费用目标的拆解、重规划与验算

共享 Pixel 9 API 37、arm64、4 KiB，独立包，百炼 qwen3.6-flash。使用 `--cost`，未指定 tool_choice。测试输入为车票 3 张每张 86 元，住宿 2 晚每晚 175 元。第一版遇到模型直答而没有调用工具。现由宿主在缺少工具调用时执行一次实际计算，并校验表达式、输出和模型答案，不为失败的调用补造回执。模型汇总也出现过失败，改由本地 sum_receipts 对已核验明细求和。

通过轮次的上游请求依次为规划、车票、住宿、复核。车票完成后，首个住宿请求在中继挂起，验收包进程被 SIGKILL。重开任务复用原计划与车票执行编号，确认继续后新增一个复核节点。三次计算器调用和一次回执汇总均由本地执行，复核值 608 没有再次计入合计。账本含一笔未确认预留。离线用例另覆盖错答阻断、二次恢复不重复插入复核、缺失或篡改输入。数字顺序和算术一致性不能证明自然语言理解无误，用户仍可检查拆解明细。

## 来源核验与恢复

API 37 共享 Pixel 9 独立包使用样例搜索、真实官网、内置指南和百炼 qwen3.6-flash。首次空结果后缩短查询。在网页待确认时终止进程，重开后使用新的审批编号，复用知识库及两次搜索回执。消息层按网址去重，恢复时按原工具输出顺序与已保存来源交集还原。百炼发出两次请求，分别处理改写与比对。工具预算记录两次搜索和一次网页读取。相同项目的在线与内置材料只能作为同站比对。

主机用 Brave 搜索 Kotlin coroutines，允许读取 kotlinlang.org，与合成知识条目比对。离线测试覆盖网页失败后换目标并重新批准、拒绝、撤权、未知段落、额外链接和数字冲突。模型判断仍可能出错，跨站不等于独立来源。

## Ubuntu Qwen4 来源补查和审批恢复

2026-12-26，RTX 5090，Qwen4 Basalt 35B A3B NVFP4，单模型、单槽、共享调度租约。JVM 的 LiveEvidencePlanTest 使用合成文档和实际推理，搜索与网页由受控 provider 返回。原实现六项中两项通过，修正疑似转载、日期误判和证据不足时的补查后，同六项全部通过。扩展为八项时发现首次网页批准永久关闭了重启资格。修复后第二页等待审批时从任务库快照恢复，旧批准被拒绝，首轮比对没有再次请求模型。

只在原本允许本地恢复、显式 allowedTools 等于 readOnlyTools、单次批准未编辑且匹配完整输出时恢复手动重启资格。不会继承审批。混合工具、缺少确认事件、编辑、重叠授予、错误或部分回执均有反向测试。跨站文案重复用归一化子串和五字符片段重合度提示，无法证明转载关系。日期仅提取引文中明确的年月日，不推定发布或生效时间。

一次回归中，追加筛选的正文正确但附图仍出现不合要求的车次。增强筛选提示，原断言未变。最终三轮来源核验 24/24，追加筛选专项 3/3，深度 Harness 7/7，个人助理 10/10，合计 25 个不同场景、44 次执行。调度服务日志和客户端统计均为 108 次模型请求。GPU 采样峰值 54°C、357.23 W、22889 MiB，当次开机未见 Xid。短测不代表硬件问题已消除，也没有验证 Android 系统实际杀进程后的第二次审批。

## 通用工作流验收 · 2026-12-26

`harness-planning` 的 `prepareGoal`、`GoalWorkflow`、`reviewCandidates`、`executePlannedRead` 和 `propose` 已被两个 Demo 场景复用。新增公共 API 没有增加 Maven 依赖。隔离仓库核对 27 个库、两个 Maven 组与两份 BOM。独立 in-app-agent 消费工程用发布坐标重开任务、补记回执和验收候选，不引入任务运行时。离线用例覆盖并发建图、仅依赖变更使旧图失效、冲突修订不落盘、旧格式授权迁移、失败回执、撤权、取消、编辑参数和候选上限。

Ubuntu Qwen4 Basalt 本地推理，费用失败恢复三轮均复用车票执行编号，补跑住宿、复核并得到 608。来源八场景三轮全部通过。首轮全套回归中，旧并行审批场景没有同时得到两项待批请求。将测试输入明确为必须先查、只有工具明确拒绝才能答拒绝，保留原断言。最终运行费用 3 次、来源 24 次、合并追问与并行审批专项各 3 次、深度 Harness 7 次、个人助理 10 次。共 26 个不同场景、50 次执行通过。JVM 费用测试在第二项发往模型前注入失败。来源测试使用固定材料，主机端服务记录该轮 142 次生成完成，包含工具返回后的续答。

共享 API 37 Pixel 9 两次独立包验收均使用回环转发到同一 Qwen4。费用场景初次启动在到达预期检查点前退出，未计为通过。错开消费工程构建复测，车票完成后 SIGKILL，重开只补住宿和复核，共 7 次请求，最终 608。来源场景使用样例搜索、真实项目指南和内置知识库，网页待批时 SIGKILL，恢复后由测试经任务接口重新确认，改写和段落比对各一次。两份同站材料不构成独立证据。未测试真实交易或整机重启。

## 自主只读目标 · 2026-12-27

开发版 GoalInterpreter 对当前授权的工具生成候选计划。工作流负责领取和保存回执引用，宿主审核参数、检验输出并控制分享范围。模型复核目标、实际参数和证据摘录。缺少可用回执、宿主拒绝或证据发生变化时不得给出支持结论。同一快照下相同工具与参数只调用一次，合并后重新校验依赖。

Ubuntu Qwen4 Basalt 测试使用四个固定的场地工具和真实推理。首次三轮有一例重复提议相同的容量读取。合并后复测三轮九次均通过，分别选择班车，容量与库存，或公告与容量。两个座位数不同，模型判定冲突。共享 API 37 独立包通过任务中心输入中文目标，工具为获准的指南与计算器，模型请求两次，结果包含 333，撤权后旧目标不可继续。此测试未覆盖动态输出替换或任意外部工具。

## 只读补查与失败修复 · 2026-12-27

Ubuntu Qwen4 真实推理与固定资料。最初出现模型自行增加引用要求，导致拿到容量和乘积仍判断不足。另一次改写没有生成可用查询。更新判定与改写提示后，四个场景连续三轮通过。覆盖从资料中的 37 计算 333、空结果改写、连续失败停止及缺右括号的预置计划。模拟器 API 37 从内置指南得到并行上限 6，乘以 9 得 54。独立任务运行时执行合成错误算式后，保留失败和成功的调用记录，成功输出为 333。未对外部写入或未知结果进行重试。

规划层只提交经宿主批准的固定参数。对比完整存储快照和直接输入回执后一次性写入依赖或替换失败读取。修正保留旧执行编号，迟到结果不能覆盖新步骤。模型返回的参数仍不可信，宿主需验证来源、类型和业务含义。

## 运行授权、未决副作用与投递 · 2026-12-27

`guardedTaskPolicy` 由应用提供身份与代次检查，运行时在准入、事件、审批落盘前后、工具执行边界和结束处执行。Demo 绑定原父连接，轮换凭据后旧任务不能继续向该渠道投递。剪贴板标为编辑类，不能按普通读取处理。未绑定父连接的旧任务不会凭空增加授权。

`EffectJournal` 用账号与接收方隔离的文件，在调用前登记未知状态。相同意图复用原键，竞争者只能查看状态。接收方支持幂等键与查单时，`deliverReconciled` 可在确认丢失后只查询不重发。队列文件用进程内锁与文件锁串行读改写。跨进程投递仍由单一宿主负责，普通通知或聊天报告不会自动获得外部幂等保证。持久化文件不应在有未决记录时删除。

共享 API 37 Pixel 9 使用独立包和 Ubuntu Qwen4。选择个人助理后直接用发送按钮，验收中继挂起首次后台模型请求，前台先返回 READY。后台工具调用仅存在任务历史。切回经典模式打开结果卡片，核对原轮次。随后用独立接收方文件模拟提交成功，在本地确认前 SIGKILL，恢复后仅查一次原键，模型请求数不增加。轮换测试密钥后拒绝新投递。真实订票和真实通知服务不参与试验。

最初的自动路由 UI 回归在流式更新中出现卡片点击及等待空闲超时。改用精确的语义动作与手动测试时钟后，导航、前后台切换、自动路由、审批回传与 A2A 六项通过。

## 后续验收顺序

1. 在汇报最终答案之前，对照最新用户追加、执行证据和授权代次。已执行的写操作不得重放，无法核对时给出待确认项。
2. 按剩余预算发出一次预警，验证用户批准延长、拒绝、超时及重启不重置累计上限。无工具收尾需要独立付费授权。
3. 区分父会话繁忙、暂时拒绝、授权撤销和永久失败，验证有界补投、可查的失败原因和去重。复核 Demo 已接入的 `BudgetWatch` 与示例中的 `GoalPlan.replan`，在模拟器复核已接线的 `TaskAlertsTest`/`PersonalAutomationTest`/`ToolStepsFlowTest`，并验证跨日目标变更与跨进程存储协调。

## RTX 5090 双版本同题评测 · 2026-12-29

在同一台 Ubuntu RTX 5090 上串行加载两个 Basalt 服务，以 `/v1/models` 返回的推理 ID 标识版本。使用 JVM、OpenAI 兼容接口、真实模型和合成数据。基线为提交 5d31afff 加入中文指南场景后的本地运行。原版 15/15，SC117 14/15。SC117 的五项只读复现分别为 3/5、5/5、4/5，暴露出复合短语被过度缩短、后续计算回填已有父步骤编号的问题。一次计量测试编译失败在推理前中止，补齐导入后重跑。

本轮保留完整短语供片段检索，普通关键词重试仍可缩短。规划器把追加提案限定为单个读取，允许模型重复列出已验证的父步骤编号，但由宿主按原快照绑定所有依赖。未知编号、自引用、多步提案仍被拒绝。测试没有放宽判定标准。

| 模型 ID | 个人助理 | 自主修复 | 选工具与冲突 | 请求 | 三轮用例时间和 |
|---|---:|---:|---:|---:|---:|
| `qwen4-35b-a3b-nvfp4` | 30/30 | 15/15 | 9/9 | 171 | 44.70 s |
| `qwen4-35b-a3b-sc117-ud-q4-k-m` | 30/30 | 15/15 | 9/9 | 171 | 46.12 s |

每版依次运行 `LiveAdaptiveGoalTest`、`LivePersonalAgentTest`、`LiveGoalInterpreterTest` 三套用例，合计 18 题，重复三轮。仅前两套有完整 token 计量，共 153 请求/版。原版个人助理及自主修复合计输入 48494、输出 12790；SC117 输入 48633、输出 14144。三项场馆规划题每次 2 请求，未计 token。时间为 JUnit 各用例耗时之和，包含本地工具、网络和调度，不含构建和模型切换。未固定模型采样种子。该小样本无法推出普遍速度或质量排名。

复测使用 `tools/evaluate-live-harness.py --personal --rounds 3` 和 `--adaptive --rounds 3`，第三组启用 `LIVE_GOAL_INTERPRETER=1` 并运行 `LiveGoalInterpreterTest`。所有本地模型调用持有共享 GPU 调度租约。此次没有调用云模型、真实搜索或外部写入。
