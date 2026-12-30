# PLAN · 可组合能力与 Personal Agent

基线为 v0.5.0，方向见 [GOAL](../GOAL.md) 和[架构决策](harness-architecture.md)。以用户能独立完成的流程划分里程碑。版本号、正式发布与真机长期保活各自验收。

## 当前优先级

<a id="benchmark-loop"></a>

### 2026-12-30 起的对标循环

恢复验收增加旧版任务和积压通知。逐轮核对原渠道，覆盖缺失、类型异常、未知枚举与合法子集并存。小米 9 已用定向强停复验审批通知跳转、从历史会话重试和主聊天拒绝。已验证同轮连续审批和跨任务同名调用的通知隔离。已补充时间线选中状态、长会话按回执定位和阅读位置验证。待测系统回收进程后从通知栏冷启动，以及多终端切换时审批目标的变化。

维持现有里程碑和模块划分。每轮由一个失败场景驱动，复现、实现、对照、记录原始失败和复测，更新本表和证据。业务正确性由宿主或 Skill 定义，通用机制不认识银行、报销等业务词汇。

| 顺序 | 交付面 | 关键反例与过关条件 | 状态 |
|---|---|---|---|
| 1 | 运行时完成条件，Demo 投递 | 前言后工具失败、工具有值但无答复、复用文本 ID、文件交付。不得把前言当答案，不自动重发工具 | 开发版已实现，见对标记录 |
| 2 | 主会话与子任务关联 | 在普通话语、显式后台、模型委派间对照。回执换语言、重复或乱序也要按会话、任务、轮次关联，不能靠解析文案授权 | 开发版改用限定会话和首次轮次的回执 ID，旧记录不推断归属。显式后台委托按原消息去重，已覆盖模型主动委派的跨轮重试与重复派单，同轮语义重叠仍需宿主判断。已验证三种工具配置下的能力介绍不触发派单。传统会话按回复隔离等待项，任务详情绑定展示时的请求。静默任务按首次保存的渠道约束回报和进度 |
| 3 | 终止原因与恢复 | 验证提供商长度截断、控制流中断、人工输入过期和进程重启，已发起的外部操作必须先对账。恢复后结果最多交付一次 | 已覆盖直连截断、缺帧、取消、JVM 断进程后按键查单与聊天跨免打扰重试。小米 9 已验证写入中断、撤权、迟到确认与二次中断。本地迟到回报可结清失败并释放原轮次依赖，跨设备回执待验证 |
| 4 | 自主执行与工具协作 | 同题覆盖来源冲突、多工具交接、预算内追加调查、纠错失败后澄清。检查每步状态、授权代次与实际结果 | 已增加追问前的本轮读取与授权校验，回放和真模型分列。长报告完整分页已在小米 9 与百炼验证。支持四页内重新分配、超限引导与审批后派发前复核，待验证更长材料的授权选段和跨模型表现 |
| 5 | 开放接入与比较 | UI-only、经典、多后端与独立 Maven 个人助理接入均有样例。小米 9 留存输入、进行中、异常、恢复和结果画面 | 每轮回归，横向同题待跑 |

每次记录仓库 SHA、模型、场景、权限、任务数、工具错误和重试、确认次数、重复副作用、交付次数、时延、成本与截图路径。未知值写明原因。高风险场景只用隔离数据与可控模拟服务。仅将有可复现实测优势的具体场景标记为领先。

先验证[公共基础设施责任矩阵](harness-architecture.md)中的恢复与副作用、授权与回执失效、交付去重。每项先在独立宿主上复现缺口。产品交互、主动决策和经验归纳归[个人助理宿主计划](personal-agent-plan.md)。

[核心 Harness 对照](harness-coverage.md)按用户路径列出能力、差异及后续顺序。宿主负责目标拆分和验收标准，依赖检查归规划模块，执行容量归任务运行时。不能根据工具次数推断目标完成。

已完成可追溯、需本人确认的记忆整理候选、遗忘账本及受控预算提取（`MemoryReview`、`MemoryConsolidator`、`FileTaskSpend.singleRequest` / `canAfford` / `isLimit` 及 Demo「整理建议 / 从当前会话提取」），跨轮次后台工具结果投递（`FileBackgroundToolResults`），历史工具输出压缩与省略轮次摘要（`ToolOutputCompaction`、`withHistoryCompaction`、`summarizeHistoryWithModel`），工具单独计费与厂商账单核对（`FileToolSpend`、`reconcileUsage`），以及阶段 F 的公共提供商原语（`harness-core` 的 `ProviderSupport`）、图像生成（`OpenAiImageGeneration`）、向量检索/重排（`harness-knowledge` 的 `OpenAiEmbeddings`、`VectorKnowledge`、`withRerank`）、文档解析/OCR（`TextDocumentParser`、`OpenAiVisionOcr`）与语音识别/合成（`harness-speech` 的 `OpenAiTranscription`、`OpenAiSpeechSynthesis`），均已通过单测、独立消费应用校验及小米 12 Pro 真机回归；传统 Harness 与个人助理共存切换 API（`harness-runtime` 的 `ExecutionMode`、`ConversationRouting`、`TaskRouter.conversationBackend`）及对应文档/README/安装表亦已完成验证；双实体设备 A2A 交接验收（小米 12 Pro Android 15 ↔ 小米平板 6S Pro Android 16，隔离测试包双向 7/7 阶段）及 Ubuntu RTX 5090 真实 `llm-qwen4-basalt`（`qwen4-35b-a3b-nvfp4`）多模态联调（`LiveQwen4Test` 4/4，`1.902s`）亦已通过。后续剩余厂商保活长跑与外部云端凭证实测。[PhoneUse 分层参考](realtime-interaction.md)不占用 F 的实施顺序。通用能力用无设备的宿主验证，避免提前引入实时传输、设备依赖或新的 Maven 构件。

## 总范围与进度

总目标正式纳入 Identity、User Profile、Memory、Memory Center 与 Memory Consolidation 五项。按[个人上下文验收顺序](personal-agent-plan.md#personal-context)先做记忆归属、旧笔记选择和本地管理，再做人格及用户资料，最后接入有预算和撤回机制的自动整理。保持原有 A–F 全部范围。

[主动汇报](human-feedback.md#主动汇报)由可选运行时合并状态并持久化去重，宿主单独授权和调度，主模型使用原账户与任务预算。保持原任务处理权、普通通知和对话历史独立。

2026-12-17 [人工回传](human-feedback.md)对照 Mika 前台和 nanoMuse 等待、队列机制。优先验证人工挂起提前交接、拒绝与回答的回传、凭证轮换、过期和无重放。主 Agent 的接收方式与原任务的执行权限分离。

2026-12-20 [后台交互、生态联动与 Dive 基建蓝图](background-interaction-and-ecosystem.md)收口了 A2UI 任务内作用域、Pydantic AI Harness 风格单向分层、Android 16 Live Updates / 灵动岛默认脱敏投影、沙箱审批与停止闭环以及 Dive 前置不变量，并按 P1–P4 推进。

2026-12-17 经典与个人模式的[后台执行过程](personal-agent-plan.md#run-progress)。执行方式与界面入口独立选择，已委派的等待可转入后台。运行时提供指定轮次，UI 只读展示，宿主负责授权、脱敏、导航与审批。保持原有终态 API 和独立 Maven 接入。

2026-12-17 User Profile 首版。[用户资料边界](harness-architecture.md#user-profile)使用直连主助理独享的确认字段。普通聊天和新任务分别授权。撤销或更正使受影响的旧引用失效。验证首次保存、重启、重新授权、凭证轮换、审批、备用模型和独立使用。后续继续记忆整理候选、来源与遗忘策略。

2026-12-15 [0.6.1](release-0.6.1.md) 已发布。主分支与标签同为 `c97c277`。从 Maven Central 核对 27 个库、两个 BOM、15 个独立消费应用和 56 组类路径，另核验公开 APK 与双语站点。本次发布完成 E2 的阶段验收，继续用户资料、可撤销记忆及后续 A–F。

2026-12-14 将[执行边界验收](execution-boundaries.md)纳入 E2 和个人助理。第一步独立限制 Shell 双流保留量，修正 PRoot 默认审批。第二步用无任务层的文档助理与无 UI 的巡检站点复现撤权，补交付和生产端检查。第三步覆盖并发、审批、恢复、调度及用量。平台隔离和账单按证据单列，继续原有用户资料及记忆治理计划。

2026-12-14 Identity 首版。人格档案由宿主维护，本机保存、按接收方显式应用，已派任务固定原版，普通对话和子智能体默认不继承对方的人格。用真实模型、独立 Maven 消费者及 Android 交互验证。范围与未发布项见 [0.6.1 候选说明](release-0.6.1.md)。下一项为用户资料，继续保留记忆来源、任务级清理、自动整理和跨轮次工具投递。

2026-12-14 记忆与记忆中心首版。发布库新增独立笔记作用域和核对原文后的复制。Demo 按模型配置和凭证隔离，旧版聊天笔记不再自动发送，批准的主笔记片段只供新助理任务只读。用户资料、来源、任务级管理和自动整理仍开放。

2026-12-14 E2 为新任务提供单独的跨模型请求读取授权。验证原工具仍在执行时第二个读取可以启动，临时结果、提前回答和无权限操作均不进入最终历史。费用、授权和取消沿用同一轮次。核对人格与记忆接入，补齐记忆写入和删除审批。该轮盘点发现普通聊天共用笔记的风险，后续在记忆归属阶段解决。详见[架构现状表](harness-architecture.md)。

2026-12-14 E2 落地同一步骤内并发读取与手动恢复。用两个独立读取、断线、原轮次回看和显式重启验收。核对五种直连客户端恢复请求、审批顺序、并发取消、存储损坏与累计预算。跨请求结果投递、额外费用和未完成操作单独验收。完整异步执行与多设备验证仍在范围内。

2026-12-14 E2 直连模型费用按账号、任务和轮次入账。新建本地任务可配置单价与累计上限，跨审批、恢复、追问和回退核对原授权及余额。测试缺价、缺量、超额、并发、取消、损坏账本、独立 Maven 接入和原轮次详情。工具独立计费和厂商账单核对继续保留。

2026-12-14 完成 E2 同一配置内的模型路由和受控回退。候选先按能力筛选，默认关闭故障切换，授权后只允许首个请求明确被拒绝时换一次。验证审批、取消、工具不重放、任务预算与独立 Maven 接入。费用治理沿用当前路由授权，未知价格不得默认为零。

2026-12-14 在模型路由前补齐 Personal Agent 逐轮回看。按账号、会话、任务和执行轮次定位，验证旧报告和通知打开同一条只读记录。回看不会批准工具、重放请求或改动新轮次的未读状态。模型路由和受控回退继续保留。

2026-12-14 已从 `c9c2357` 发布 [v0.6.0](https://github.com/JuneLeGency/ai-elements-kotlin/releases/tag/v0.6.0) 并验证 Maven Central、APK 和文档站。在 0.6.0 标签之外推进 E2。先为本地工具提供按轮次隔离的循环检测，保留审批结果、已执行次数及终态，验证普通会话和 Personal Agent。按需工具发现也已通过隔离消费和模拟器验证。上下文治理先完成可选的整轮历史窗口。授权检索按账号、会话和任务隔离，由宿主提供已完成轮次。后续推进模型路由与受控回退，摘要生成和单轮内部压缩单独评估。

2026-12-13 优先级更新。模型内置搜索整体后移。保留默认关闭的 Responses 入口及离线回归。E2 依次推进重复调用检测、按需工具发现和上下文治理。D2 和 F 都在范围内，原生服务凭证不阻塞阶段发布。

第四轮 A–F 全部列入实施。C 已完成下述本地验证。D 的第一个落点是 Responses，E 从调用预留与不可重放入手。A、B 已有可运行实现，真实服务覆盖和设备长期验证仍在跟踪。D、E、F 继续保留，不能用已有模型接入、任务预算或系统 TTS 代替阶段验收。发布前按各阶段核对代码、消费者、测试、故障行为和限制。下方另列上一轮 Personal Agent A–F，字母相同但所指工作不同。

| 顺序 | 交付及依赖 | 可验证的完成条件 |
|---|---|---|
| A · 外部搜索 | 独立 harness-web-search、托管、免密钥、自建和应用实现、通用来源输出 | Maven 消费者只引入搜索模块便能调用和组装 Agent。协议样例、取消、超时、来源、预算、脱敏及有密钥实测分别记录。 |
| B · 授权与异步 | A 之后接入 Demo 设置、密钥、普通对话、独立任务及 researcher | 默认关闭。可保存、测试和切换厂商。独立授权后才可委托。撤销、切换、旧任务、人工审批、定时及远端路径有回归测试。 |
| C · 研究流程 | A、B 后增加独立 WebFetch、KnowledgeSearch | 先搜索、后读原文、用知识库交叉核实。限制正文大小与访问范围，保留真实出处。只接入检索不引入浏览器或向量库。 |
| D · 模型协商 | A 之后按关闭、指定外部、仅原生、自动四种模式先做 Responses，再逐个接 Gemini、Anthropic | 通过协议夹具和实测验证原生事件、来源位置、使用量及未支持的约束。单次只注册一种实现。兼容旧 ModelBinding。原生工具和模型回退需遵守宿主授权、查询目的地和域名约束。 |
| E · 长任务 | 在 B 的同一任务生命周期迭代 | 覆盖工具输出限额、工具搜索与动态能力、上下文压缩、会话检索、循环检测、模型路由与回退、后台工具、累计花费和可见失败。中断后保留未执行指令与审批归属。 |
| F · 其他提供商 | 复核 C、D 的重复设计后再提取公共配置 | 依次验证图片生成、语音识别与合成、OCR、文档解析以及按需引入的 embedding/rerank、向量存储和生成物存储。厂商业务系统优先走 MCP。 |

## A、B 验收脚本

1. 在无密钥环境通过假实现从 AgentHarness 运行到 SourcePart，另用真实 TaskRuntime 提交、离开对话、等待、跟进。核实任务消息和工具预算。使用者无需注册工作调度。
2. 配置服务并测试连接。设置页提示固定测试词和可能费用。模型只能提供搜索词。候选结果去重、限制长度并过滤无效链接。错误和日志不能带密钥、响应正文或鉴权头。
3. 关闭、切换、删除或改密钥后重放原目标。核查未授权请求为零。已有任务不能因新设置获得更多权限。模拟审批等待、取消、断网和进程重启，分别检查请求次数与不可自动重试的副作用。
4. 多端检查沿用上一轮的 A2A 验收。服务端能力、普通本地会话、委托、定时和监听分别核对。真实厂商、真实模型和多设备验证单列，不用模拟结果替代。
5. 更新双语指南、可编译示例、README、CHANGELOG、API 基线、BOM 和发布消费工程。运行 apiCheck、单测、LayeringTest、lint、独立发布解析、文档与模拟器验证。把通过、未运行和阻塞项写回[路线图](../docs/project/roadmap.md)。

后续产品细化包括同厂商多套配置、会话级覆盖、分角色授权和任务级费用统计。真实需求出现后才增加新的持久化字段，每次提供旧记录兼容测试。

## 阶段 C 验收

1. 分别以独立 Maven 工程调用原文阅读和知识检索。仅本地检索无需网络权限、网页解析器、向量库、Compose 或任务调度。搜索、阅读、检索可独立启用。
2. 单次研究使用已有的 `web_search`、`web_fetch` 和 `search_knowledge`。由应用批准目标、设置正文上限、选择资料范围和执行角色，模型不可扩展授权。
3. 普通会话、个人助理、无人值守任务与远程代理分别核验。报告只采用当前运行的来源，任务追加、重建和审批过期不能混用旧数据。核验无授权、撤销、超时和失败时的网络调用数。
4. 前端继续接受不同后端的中立消息。复测 AI SDK、AG-UI、模型直连、A2A、ACP 和 Koog 现有入口。不得在 UI 层按工具名判断，也不得把归属与恢复策略塞进消息。

## Personal Agent 是并行主线

沿用[前三轮 A–F 与 0.5–0.9 验收记录](personal-agent-plan.md)，以下约束适用于每个新增能力。既有双端测试是历史基线，新版本需独立记录。本表字母对应上一轮工作流，本轮先覆盖授权与恢复，调度、投递和跨端继续使用现有模块。

| 既有工作流 | 新能力必须守住的条件 | 首个回归入口 |
|---|---|---|
| A 任务内核、B 交互 | 主会话 A 可在任务等待时继续聊天。切到 B 不能回答 A 的审批。后续指令关联 taskId 和 runId。 | PersonalTasksTest、TaskCommandTest |
| C 第三方接入与能力隔离 | 普通会话、个人助理前台、独立 worker 分别组装工具。排队时冻结目标与资格，运行前取交集。重试和跟进不重置任务累计预算。 | TaskPolicyTest、TaskRecoveryTest、WebSearchFlowTest、独立 Maven 消费测试 |
| D 等待、分派与控制 | 只把等待转入后台。重名先选择，取消等待不取消任务，重复操作不能重复派单。 | TaskRouterTest、PersonalTasksTest |
| E 持续服务与交付 | 定时、订阅、手动任务分别授权。收件箱、会话与系统通知共享任务事实。投递失败只重试未完成的渠道。 | TaskDeliveryTest、PersonalAutomationTest |
| F 远端执行 | 连接端、taskId、contextId 共同确定归属。断线只查询原回执。拒绝跨会话接管、静默重发和手机凭证外传。 | TaskDeviceTest、LiveA2aTest、check-a2a-handoff.py |

### 费用与来源工作流共用的规划能力

开发版沿用 `harness-planning → harness-core → ai-elements-core`，不引入运行时、搜索、抓取、知识库或 UI 模块。Android 宿主管理生命周期和用户同意，业务策略留在 Demo。

| 边界 | 公共机制 | 宿主决定 |
| --- | --- | --- |
| 模型提议 | `ChatBackend.propose` 通过宿主已绑定的无工具模型取得候选，转发用量并复查授权 | 目标、模型、数据范围、费用、解码及校验 |
| 持久计划 | `prepareGoal` 比较完整快照并写入经批准的节点和依赖，`GoalWorkflow.revise` 原子修订 | 费用项规则、旧计划重建、何时增加复核 |
| 调度 | `GoalWorkflow.execute` 复用原有并发调度、前置回执和执行者归属 | 并发与步数上限、工作者绑定、模型及工具选择 |
| 只读执行 | `executePlannedRead` 保持原参数，转发审批、输入和结果事件，拒绝或撤权即停止 | 允许的工具、目的地址、事件持久化和独立预算 |
| 候选验收 | `reviewCandidates` 按序去重、限制次数，只有 NEXT 可以继续 | 来源关系、本地核对标准、补查优先级和证据不足时的展示 |
| 恢复 | `reconcile` 按原执行编号补记已核验引用，候选循环可复用上一次判定 | 同意补跑的确切旧执行者、复用范围、外部结果对账 |

每个目标一个协调者，模型和工具执行不占文件锁。计划首次写入、领取、完成或修订分别以单个计划文件为原子边界。首次生成并发竞争时可以重复推理，但旧快照不能覆盖已提交的版本。子任务回执和计划是两个持久化边界，先存回执，再提交引用。二者之间进程死亡时重开后按原执行者补记，不凭状态字符串宣告完成。未知写入不能靠自动重试解决。来源判定使用原任务的事件历史，不引入第二套回执文件。变更后的依赖与旧图不匹配时，旧协调者停止。

### 运行时验收次序

- **提交前**。检查原会话、用户选择的执行端、角色与能力授权。记录不含密钥的版本。无旧授权的历史任务保持无权。
- **已排队或等待审批**。撤销后，即使旧按钮得到批准，也不能触发工具。已有请求可能已计费，不能认定取消等于撤回。
- **执行与跟进**。同时核查每次收集工具的局部限额和跨尝试的任务总预算。累计工具次数不能等价为某家服务的账单。精确的按厂商费用预算属于 E。
- **应用进程丢失**。未开始的工作重新校验，等待者失效。无法解析原策略时拒绝重启并保留尚未执行的指令。已越过外部副作用检查点的工作禁止自动重试。
- **交付后**。查看原任务证据、来源和尝试历史。汇报去重不得触发新一次工具调用。对远程任务和跨设备交接另做断网与重连验证。

## 首次落地与复测

开发候选版本只用于隔离仓库。Gradle 工程的已发布版本号保持原值。使用 JDK 21 并设置 ANDROID_HOME 后，可在项目根目录运行以下检查。

```sh
./gradlew :demo:assembleDebug :demo:assembleDebugAndroidTest apiCheck testDebugUnitTest lintDebug
tools/check-published-consumer.sh 0.6.0-local-search
tools/build-docs.sh
```

模拟器验收使用独立的只读会话。安装本次构建的两个 Debug APK。参考服务使用 server 目录的离线模型和官方 A2A SDK。下面的回归会重置测试应用中的会话和设置，只适用于专用测试模拟器。跨进程恢复用例需在同一模拟器连续执行两个阶段。

```sh
# 在 server 目录的独立终端运行
AGENT_MODEL=demo PORT=28788 uv run uvicorn main:app --host 127.0.0.1 --port 28788
```

```sh
: "${EMULATOR:?Set the dedicated test emulator serial}"
pkg=dev.ai.elements.demo
runner=$pkg.test/androidx.test.runner.AndroidJUnitRunner
adb -s "$EMULATOR" reverse tcp:18788 tcp:28788
adb -s "$EMULATOR" shell am instrument -w -e localA2a true -e class "$pkg.WebSearchFlowTest,$pkg.TaskDeviceTest,$pkg.PersonalTasksTest,$pkg.TaskCommandTest,$pkg.PersonalAutomationTest" "$runner"
adb -s "$EMULATOR" shell am instrument -w -e processPhase prepare -e class "$pkg.TaskProcessTest" "$runner"
adb -s "$EMULATOR" shell am force-stop "$pkg"
adb -s "$EMULATOR" shell am instrument -w -e processPhase recover -e class "$pkg.TaskProcessTest" "$runner"
adb -s "$EMULATOR" reverse --remove tcp:18788
```

检查 instrumentation 输出的用例数和失败数。商业服务的联调另见[搜索模块说明](../harness/harness-web-search/README.md)。缺少服务密钥时只运行本地响应夹具、取消测试和离线索引流程。


## C 本地验收记录 · 2026-12-13

| 关注点 | 结果 | 验证入口 |
|---|---|---|
| 模块独立 | 27 库、2 BOM、9 组最小工程共 36 条类路径，另有全量集成工程，均通过 | `ANDROID_HOME=… tools/check-published-consumer.sh 0.6.0-local-research` |
| 检索与阅读 | 真实网页、静态 HTML、本地中英检索、取消、超时、受限目标、二进制与过大响应均覆盖 | `WebFetchTest`、`KnowledgeSearchTest` |
| 研究任务 | 一轮搜索、审批、真实读取与本地交叉核实。随后预算阻止重复调用且已交付来源不串轮次 | `LIVE_WEB_FETCH=1 ./gradlew :demo:testDebugUnitTest --tests '*ResearchPipelineTest' --rerun --no-build-cache` |
| 两组连接 | 现有连接列表、选择和四种远程协议通过模拟器。独立 UI 未新增协议依赖，原有渲染方式保留 | `SettingsTest`、`ResearchFlowTest`、`AgentTasksTest`、`LayeringTest` |
| 可用性 | 设置并发覆盖、取消授权、旧任务追授、进程重建、过期审批、未执行追问回归通过 | `ResearchFlowTest`、`TaskProcessTest`、`TaskRecoveryTest`、`TaskRouterTest` |

完整范围及未测环境见[路线图](../docs/zh/project/roadmap.md)。没有改变已发布版本，没有自动开启新能力。新增密钥、真实双机漫游、厂商后台策略和 D–F 的工作各自保留。

## D、E 第一批验收

- D1 先核对 Responses 官方录制的内置工具与 URL 引用事件。逐次审批只允许本地工具，原生专用模式在不兼容时停止。续跑不重复注册，测试重复事件、超限、截断、503 和拒绝转发。
- E1 在真实 TaskRuntime 中验证额度不足、失效策略、进程中断后保守记账、成功结算及追问前扣减。设置修改需要版本一致，旧编辑器保存不得覆盖更新的授权。
- D2 逐个核对 Gemini、Anthropic 的参数和同轮客户端工具兼容性。原生接口需要用户可用的模型凭证单独实测。E2 继续按需工具、上下文、循环与费用治理，F 保留。

### D1、E1 验收边界

- `ResponsesSearchTest` 使用 SDK 录制事件及本地 HTTP 参考响应。托管搜索的线上模型测试仍需 `OPENAI_API_KEY` 并主动设置 `LIVE_RESPONSES_SEARCH=1`。不把回放当作已运行的 OpenAI 账单请求。
- `HostedTaskBudgetTest` 在两次总额度下核对服务端收到的上限、第二步搜索移除、落盘预留与实际计数。`TaskPolicyTest` 覆盖拒绝、失败与返还余额，`HostedSearchTest` 验证切换模型、运行时和兼容网关时的选择。旧配置默认使用指定服务，保留原连接。
- `0.6.0-local-settlement` 只用于本地发布验收。外部服务、模拟器、公开 API、依赖和剩余工作见[路线图](../docs/zh/project/roadmap.md)。下一批优先继续 E2，保留 D2 和 F。

## 0.6.0 阶段发布范围

验收核心为一次可复核的研究任务。A、B、C、D1、E1 以及 E2 的纯文本输出限额均在本次范围内。遵循 [Pydantic AI Harness 的工具输出控制](https://pydantic.dev/docs/ai/harness/tool-output-limits/)，先支持显式选用的无存储截断。保留两端、标注省略，UI 与模型收到相同的最终工具文本，审批、附件与来源独立传递。暂不对要求完整结构的 JSON 工具套用截断。

本次不宣称已经完成 D2 的 Gemini 和 Anthropic 原生搜索、E2 的通用工具发现与上下文治理、F 的媒体能力、跨设备长期漫游或正式 OpenAI 托管调用验收。这些项目保留在总目标。对外发布以签名、CI 与 Maven Central 实际结果为准。
