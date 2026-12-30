# GOAL — 持续开发总纲（防跑偏）

本文件是这个项目的**唯一目标来源**。每次动手前先读它，每完成一步回来对照。
进度与状态记录在 [docs/project/roadmap.md](docs/project/roadmap.md)，硬性规约在 [AGENTS.md](AGENTS.md)。
三者冲突时，优先级依次为：AGENTS.md（规约）→ GOAL.md（目标）→ ROADMAP.md（进度）。

---

## 0. 首要产品定义 · 分层、按需组合、独立接入

优先推进[自主执行与工作区恢复计划](design/autonomy-workspace.md)。从真实用户任务验证四条主线：模型按观察自主选工具并有界纠错，Workspace 按授权保存可核对版本，故障后先核对再接续，按同题场景记录质量与成本。Harness 提供可独立接入的存储、授权与恢复机制。Demo 负责产品交互和能力开放，Skill 定义业务验收。先完成单任务文件落盘后的进程中断恢复，再推进项目共享、跨日执行与外部写入对账。保留独立 UI、经典 Agent、多后端和可选 PhoneUse。

**同一套开源 Kotlin / Compose 库支持三种平等的接入方式。** 开发者可以只拿一个 UI 组件接自己的后端，可以在应用内组合传统 Agent，也可以按需增加独立任务、主动服务和跨端接续。每种方式都应有简短、可编译、可运行的入口。应用拥有自己的导航、主题、授权、数据和生命周期。

每次新增功能，先确定最小消费方，再按[模块表](#31-maven-组与-artifact)决定代码和依赖归属。以下条件与公开协议和已发布 API 兼容要求共同构成合并门槛。

- 展示层只认识中立模型。仅渲染任务的应用可以直接构造 `AgentTaskView`；执行记录、策略和恢复游标由执行宿主管理。
- 传统 Agent、WorkManager 调度均可独立接入。高级能力通过可选库组合；多个能力的集成代码放到桥接模块或宿主。BOM 只约束版本。
- Demo 与独立示例使用公开库 API。通用能力要能在不复制 Demo、不引入无关依赖的情况下复用。跨进程通信遵循公开协议。
- 涉及分组、依赖或公共模型时，核对模块表、API 基线、发布描述及独立消费者实际解析图。用 `tools/check-published-consumer.sh` 验证，保留 UI 分层测试和每种接入方式的构建记录。

---

## 当前目标 · 可组合的端侧 Agent

### 持续目标 · 开放 Harness、传统 Agent 与个人助理

以同一套 Kotlin 能力支持只接 UI、前台 Agent、可恢复个人助理。对照 [Mika 和 OpenMinis 版本与实测边界](design/harness-coverage.md#baseline-20261230)，参考 Pydantic AI 的能力组合、输出验证和步骤持久化。沿用 [A–F 与后续实施计划](design/harness-plan.md#benchmark-loop)，不把其他产品的业务、设备控制或视觉风格带入底层。

验收按真实旅程逐项比较。优先消除误报完成、重复写入、越权和丢失用户消息，再比较完成质量、人工介入、首个有效反馈、成本和恢复时延。源码对照、故障回放和同题实测分别记录。任何领先判断须有同版本、同权限、同题证据；未运行的对手留空。每轮至少复核传统模式与独立消费者，持续记录首轮失败。

- 主聊天接单与分流。普通问答不创建占位任务，明确委托先持久化再确认。宿主决定哪些任务可以委派和前台等待多久，Harness 保留原会话、轮次与授权边界。等待组件可脱离 Harness 独立使用。验收需区分直接回答、模型委派和明确后台指令，并核对接单先于结果、结果只投递一次。

以主会话能否可靠推进用户委托为验收标准。Harness 负责有界上下文、审批和输入的轮次隔离、执行恢复与投递。Agent 在证据不足时补查或说明缺口，不能从摘要推断已授权。个人助理由宿主选择哪些任务可见、何时打扰用户和如何回报。设备控制和应用管理留给宿主，不纳入通用运行时。

- 主 Agent 需要在已有任务摘要不足时按轮次只读补查。宿主决定可见范围和授权代次，Harness 保护读取上限与交付边界。区分答案正确性、格式遵循和重复执行。
- 多来源核对应保留来源顺序、回执是否截断及依赖的原轮次。恢复后只重试可安全重建的环节。冲突未消解时列明分歧，不擅自判定哪个来源正确。
- 无人值守恢复仅覆盖宿主明示授权的只读汇总。按任务和轮次登记唤醒，核对原始依赖、时限和授权后最多重试一次。个人助理应先查证，决定仍缺依据时通过主会话提问，不能把用户偏好当成执行授权。
- 后台核验从用户选定的两份任务开始。持久化来源轮次和启动时机，独立验证跨日等待、冲突调查、主会话澄清、逐次审批与单次交付。工具白名单和业务策略留在 Demo；Harness 承担任务、依赖、预算和交互隔离。
- 主聊天主动提供同会话的双来源核对入口。用户确认后原子提交核验与有界复核，保留来源轮次、参考链接和下一步草稿。用真实网页、本地知识库、模型与真机点击验证，不以直接调用运行时替代界面验收。
- 先验证多任务汇总中的遗漏提示、旧审批失效、历史只读和切换模式后原轮次可查。再以同模型同工具评测超出上下文预算的追问、撤权恢复和结果去重，分别记录漏报、误报和重复执行。
- Demo 从首次成功委托验证上述链路。区分离线示例与真实模型，取消配置保留草稿。首用路径与配置策略留在 Demo。

- 执行详情：复用聊天的流式 Markdown 与本地 Mermaid 渲染，在宿主明确许可下展示模型返回的思考摘要；工具历史保持只读，不执行历史交互。
- 上下文输入：用户显式选取工具结果、历史消息、任务回执或具体文件版本。输入框可预览和移除，发送时核对归属与版本。UI 负责呈现，宿主负责内容策略，运行时保留请求与上下文的原子关系。多工具调用只呈现一份过程索引。
- 统一交互时间线：在主对话按执行轮次展示活动、等待、结果及工具步骤，支持从指定工具直达只读记录。UI 只依赖中立状态，统一主题与大字布局，批准和回答保留独立回传路径。用独立 Maven UI 应用、百炼并发提问和审批、模拟器强停重开验证。
- 组件稳定性：同一预览切换内容不串页，普通重组不丢进度，窄屏大字保留标题和操作。宿主绑定文件归属与授权，UI 只展示状态和转交意图。
- 手机交互：对话优先给出可操作成果，详情承载技术证据，预览保留继续修改和保存副本的入口。并行审批、异常恢复和任务中心减少重复内容，审批必须保留真实来源与参数。
- 减少重复打断：先按原始参数核对受信任的只读调用，明确选择后仅限单轮、同工具、同范围和有限次数复用。授权可撤销，不随回执恢复。区分人工作答、一次批准、范围批准和自动放行。验收要记录实际打断次数，不能以模型审核替代授权。
- 并行人工交互：在主聊天切换多项审批和提问，未提交的回答仅在对应请求存活期间留在内存。换轮、撤权或进程重启不复用草稿或审批。独立 UI 宿主可按请求持有表单状态。
- 建设主线是 Agent、工具和 UI 的协作。场景验收由 Skill 定义，Agent 负责选择能力、调度、沟通和接续，工具执行并返回证据，Harness 提供授权、资源约束、状态和恢复机制，UI 展示事实并回传用户操作。业务成功条件不写进通用执行器或组件。工程回归测试继续独立运行。
- 从 Demo 用户旅程反推库建设。每项改动写明用户在哪一步受阻、如何从原会话完成、失败或重启后如何继续。用首个可用成果所需操作、重复执行次数和恢复成功情况验收。与 Mika、OpenMinis 对照同题任务，记录版本和真实证据。公共能力需要独立消费方，产品策略保留在宿主。
- 成果迭代：选定原版后用自然语言修改，绑定会话、任务、原轮次和文件摘要。只在新轮次发布，允许从旧版重新开始，验证歧义修订失败不破坏旧版、重开后仍可使用。
- 任务成果交付（Artifact）：复用 Harness 的 ArtifactStore、不可变执行快照与校验，工具仅在已授权的任务沙箱发布文件，UI 只呈现进度、调用与成果。Demo 决定授权、留存和隔离预览。以百炼魔方网页验收真实调用、落盘、主会话回看与手机触屏运行。

优先交付其他产品可以独立接入的执行基础设施。个人助理是参考宿主和验收场景。具体决策先在 Demo 实现，包括何时委派或提醒、如何解释证据、是否生成经验与技能。只有跨产品需要的机制才进入对应的可选模块。见[责任矩阵与验收顺序](design/harness-architecture.md)。

让任何 Kotlin / Compose 开发者都能用同一组开源组件快速组装传统 Agent 和个人助理。应用可独立选择模型、工具、交互组件、任务存储和执行宿主。以无密钥可运行的样例、独立 Maven 消费者、真实 Android 交互与故障恢复测试衡量接入成本和可靠性。

交付范围包含计划 A–F 的全部功能。库层优先验证恢复与外部副作用、授权与回执失效、主会话交付去重和独立接入。任务中心、个人助理交互和业务体验由宿主验收。保留经典调用方式和已发布 API。独立消费者与故障演练全部过关后才能关闭总目标。详见[实施计划与验收场景](design/personal-agent-plan.md)。

第二轮已通过本地构建、分层检查、模拟器测试和模拟器与平板的双端验证。双实体设备漫游、厂商长期保活及正式发布独立跟踪。详见[验证记录](design/personal-agent-plan.md)。

### 核心 Harness 对照与验收

按 [Mika 与 OpenMinis 对照](design/harness-coverage.md)推进。开发版先覆盖单会话并发与排队限制、依赖图及宿主核验的完成证据。已验证队列追问遇到未确认写入时暂停，并在人工恢复时隔离旧对话。九场景真实模型复测在 Qwen4、Muse 1.5 和百炼各通过一轮，含模拟订票回执丢失后重开查单。百炼已在 API 36 共享模拟器跑通三步计划、两次进程终止、请求断连、系统重启、调整汇总和零请求回执核对。下一步验证跨后端写操作分类、交付前证据与授权复核，以及预算收尾和补投在进程重启时的去重。保持旧计划、纯界面、经典 Agent 和独立后台运行时可分别接入，PhoneUse 仍单独评估。

### G–J · 公共执行机制与宿主验收场景

保留 A–F 和独立接入边界。先推进 G 和 I，每个自动恢复决策都需要成功、拒绝和故障复现用例。

- G 自主执行与恢复。已接入只读恢复循环，按结构化错误区分限流、网络和不可重试故障。实测重启后按服务端最短等待时间重试。已验证交接落盘、重试未入队时进程退出，重开后匹配原交接并核对失败轮次。重试已入队时，重开后先核对直接前序与已有执行编号。已支持按白名单局部重算失效证据，以及向量服务明确拒绝后在同一授权文档集内切换本地检索。已在搜索模块验证单次备用路由，须预先授权接收方并确认主请求未计费。Demo 已支持双接收方授权和分服务请求上限，默认仍是单服务。现有预算按较高单价预留一次逻辑调用，分服务价格与账单核对仍待完成。
- H 深度任务。开发版 `GoalPlan.executeReady` 已支持有界并行、凭直接依赖回执汇合和按原执行者单独授权补跑。百炼十场景通过一轮，分支故障发生在模型请求前。正式 Demo 任务中心已接入 2–6 个只读子任务、显式依赖图、同连接授权模型分工与汇总，支持查看各次工具输入输出及中断状态。进程终止后可按需获取只含状态和依赖的恢复建议，由用户确认继续，复用已有回执。可选调度桥已接入联网约束和同轮去重。独立验收包在 API 36 重启后由开机接收器复核登记，WorkManager 在前台启动前完成住宿查算。正式 Demo 可选择联网后执行新手动纯文本任务。等待不占执行名额，绑定模型、凭据和预算，仅在创建后 24 小时内准入。真实设置页与工作队列已用百炼验证，未开放对已发出请求的自动重放。已在模拟器验证已入队但未启动时的中断。授权到期有模拟时钟边界测试，真实跨日、长期离线和厂商后台限制仍待验证。先核对任务和外部回执，再决定是否重试。费用未知或无法确认的写入需要人工或供应方对账。
- H 自主验算。开发版费用模式已接入模型拆解、明细计算、中断确认后原子增加复核、回执汇总和一致性验收。模型直答由本地计算器补验，错答阻断交付。写操作、跨供应商委托和无确认重放不在本轮范围。
- H 可恢复工作流。开发版 `harness-planning` 复用宿主审批的计划、原子依赖修订、按原执行者补记回执、只读工具执行及有界候选验收。费用和来源场景保留各自的业务规则。跨存储和外部写入仍由宿主对账。

- H 目标理解。开发版 GoalInterpreter 支持从宿主允许的只读目录提议步骤和验收条件，合并单快照重复调用，按实际回执判断支持、证据不足或冲突。已接入基于回执的参数传递、受控追加调查与确定失败后的单次修正。下一步验证跨日回执时效、复杂目标覆盖度和独立验收质量。未授权写入和自动重放不在范围内。
- H 来源核验。开发版任务中心已串联指南检索、搜索改写、经批准的网页读取和段落比对。进程丢失后复用已保存检索并重新请求网页许可。已验证疑似转载识别、引文日期差异、最多两页和第二页审批重开。下一步核对真实多站转载链、发布日期与事实生效时间，补充真机第二次审批中断验收。
- I 故障评测。保留离线故障测试和可选真模型实验，按故障类型统计恢复、重复副作用、越权、虚报完成和预算超限。首轮覆盖并发唤醒、退避、取消、重启和拒绝恢复。禁止把未执行的场景计为通过。

- P0 主 Agent 与后台任务双向协作。A 统一会话归属、请求引用与决策路由。B 主会话直接审批、拒绝及补充输入。C 前台实时显示待办，授权范围内向主模型提供只读反馈。D 多任务独立处理，去重并拒绝串单。E 进程恢复时旧请求失效，重试必须重新取得授权。F 按策略唤醒、汇总与协调异常。G 自然语言消歧，不能把模型文本当作授权。已在直连个人助理链路完成 A–E 首轮验收（API 37、Qwen4、样例搜索）；F/G 首轮已用 API 37 与 Qwen4 验证同会话多任务汇总、异常主动提醒、自然语言追问消歧与明确确认后的目标替换。旧审批和结果不得转移给新目标，不能取消已发生的外部操作。H 持续目标。固定同会话前置任务与轮次，保存目标、等待和阻塞状态；回报齐备后自动综合，失败、替换或撤权时不复用旧结果。I 扩展自然语言指代与显式确认，普通聊天不隐式派单。H/I 已用 API 37 和 Qwen4 验证两项前置任务、自动与人工综合、杀进程、经典模式隔离、自然语言提案及换轮失效。J 长期目标：按用户选择原子提交多阶段任务，验收通过才推进，支持次日唤醒、保留有效输入并确认重规划、主会话提出下一步建议。API 37 与 Qwen4 已验证压缩期限、杀进程后后台推进、建议确认、保留回执及失败输入替换。跨年与夏令时用本地时间测试验证，尚未真实隔夜运行。K 有界自主校正与独立验收、显式绑定长期记忆、按共享资源动态限流、对话式异步回报。跨日验收采用隔离测试时钟推进，覆盖跨年、到期前后及重复唤醒，不安排隔夜定时。Harness 维护状态与原子决策，Demo 决定呈现、提醒和共享边界。
- G / I 执行可靠性。公共运行时按宿主代次检查授权，在外部执行前持久化未决记录，按接收方回执核对，按键去重、退避及终止投递。Demo 选择个人助理后默认将可委派文字放到后台，主会话显示入口，工具调用留在原任务。运行时按年龄列出未决记录，跨进程串行投递，支持用迟到的成功回执核销已耗尽重试的暂时性失败。运行时持久化查单预算、下次到期时间与待人工处理状态。可选调度桥负责系统唤醒。宿主决定查单周期、人工授权、核销与保留时间。终态清理保留不透明操作标识的防重指纹。Demo 任务中心优先显示待处理请求与未读结果。
- J 经验学习（Demo）。宿主决定是否从任务生成候选、何时推荐以及是否转为技能。库层仅按需提供来源、版本、授权、审核、撤回与遗忘机制。任何候选不得自行改变权限或执行规则。

### Harness 优先 · PhoneUse 分层边界

通用层只接收已提交的意图和获准上下文，负责执行归属、授权复核、预算、人工介入、取消与恢复。实时看屏、指引和手机操作留给可选的 PhoneUse 场景。语音采集和实时传输由宿主按需接入。[Dive 调研](design/realtime-interaction.md)仅用于检查分层，不增加当前交付或发布条件。

### Personal Agent · 人格、用户资料与长期记忆

以下五项均为总目标的验收范围，贯穿既有两组 A–F。按所有权、用户控制、跨模型复用、自动化的依赖顺序实施。参见[分阶段计划](design/personal-agent-plan.md#personal-context)。

| 能力 | 完成条件 |
|---|---|
| Identity · 助理人格 | 维护可命名、可版本化的角色、风格、价值偏好和行为边界。用户可选择哪些模型或角色使用，换模型不改变工具权限。 |
| User Profile · 用户资料 | 由本人核对称呼、语言、习惯和长期偏好。标明来源、可见范围与更新时间，支持纠错、撤回和清除。 |
| Memory · 分层记忆 | 用户、项目、会话、任务分层存储。明确所有者与配置授权，复核派单、子智能体、恢复和换号边界。旧资料仅经用户选择归属。 |
| Memory Center · 记忆中心 | 本地查看和搜索，编辑、删除、暂停、限制用途、管理授权和导入旧笔记。验证并发修改不会覆盖新内容。 |
| Memory Consolidation · 记忆整理 | 在授权及预算内提取候选、去重、处理矛盾与过期，保留来源和确认记录。尊重拒绝、遗忘和撤销，禁止从旧历史自动恢复已删除资料。 |

人格是宿主选择的指令。个人资料与记忆是可撤回的上下文，不能授予工具权限。继续保障纯 UI、经典 Agent、独立任务和远程后端分开接入。每阶段同时验证权限撤销、进程重建、独立 Maven 消费及用户可见行为。

### 主动汇报 · 0.6.2 开发版

[主动汇报](design/human-feedback.md#主动汇报)只面向单独授权的新聊天任务。主模型可在没有新用户消息时生成合并简报。按优先级选择批次，限制费用，遵守静默时间。重建后不重复未知计费请求，原交付和审批独立可用。

### 人工交互回传 · 0.6.2 开发版

主 Agent 与执行任务之间[分别处理派单、等待和人工回传](design/human-feedback.md)。等待中需要用户时立即交还主会话。主会话实时获得状态，主模型在后续回合按授权获取回执。只有用户可以批准或回答原请求。执行权限、原文、计费和送达各自核对。保留传统 Agent、个人助理和纯 UI 独立接入。

### 执行归属、授权、隔离与用量 · 跨阶段验收

承接两组 A–F，作为 E2 和 Personal Agent 的共同验收要求，详见[边界与故障矩阵](design/execution-boundaries.md)。优先处理已经可以复现的输出积累和异步交付风险。用户资料、记忆治理、跨轮次交付及其他阶段继续保留。

1. 宿主固定每次执行的资料来源、原始授权版本、允许的目的地与交付目标。页面切换不改变归属。授权只能收紧，重新授权不得复活旧执行。任务、尝试、调用、审批和预算身份分别校验。共享额度不共享数据。
2. 以无任务运行时的文档助理、无 Shell 和界面的巡检站点验证公开能力。先复现再修复，禁止将业务空间、权限、回执或检查点写入通用消息、工具参数或私有网络协议。
3. Shell 按流限制读取、保留和输出，核对实例级容量、完整性和回收。独立评估结构化执行入口，按平台证据区分审批、访问范围和资源回收。缺失必须条件就拒绝，不隐式切换到系统 Shell。
4. 按请求、轮次和任务核对有用量、无回执、中断与取消。以最少字段观察，不记录正文。计价、对账和实际业务事务留在宿主。验证 A1–A9、S1–S2、M1，未验证的平台保证必须明示。

### 第四轮 · 可替换的能力与可恢复的异步执行

**总目标包含第四轮提案 A–F 的全部六个阶段**。A 外部搜索，B 授权与异步，C 研究流程，D 模型协商，E 长任务治理，F 其他提供商。阶段划分只决定交付顺序。单个执行 Goal 或里程碑验收完成不关闭总目标。旧版 Personal Agent A–F 作为贯穿每个阶段的工作流与回归要求继续保留。两组范围及各自退出条件见[第四轮 PLAN](design/harness-plan.md)与[个人助理验收表](design/personal-agent-plan.md)。

从 0.5.0 演进。应用独立选择模型和能力提供商，同一份能力可以直接调用、挂到传统 Agent 或在授权后交给 Personal Agent。首个验收场景是用户自配联网搜索。普通聊天可看到来源，委托后可离开会话并跟进，换提供商、撤销授权或中断均不得导致静默转发或自动重复计费。UI、普通 Agent、后台调度的既有接入保持独立。

Personal Agent 是本轮独立主线。沿用前三轮 A–F 的派单、等待转后台、任务中心、追加与撤销、审批恢复、定时订阅、回执投递及跨端接续。每个能力都要验证角色隔离、累计预算和进程重建，不能靠在 Demo 增加开关完成验收。

按[架构决策](design/harness-architecture.md)和[第四轮 PLAN](design/harness-plan.md)执行。优先验证外部搜索、异步授权、网页读取和知识检索，下一阶段先做长任务治理。模型内置搜索后移。发布版本由发布流程单独确定。执行证据见[路线图](docs/project/roadmap.md)。

#### 阶段 D、E · 首个原生适配与执行预算

沿用 [Pydantic AI 的原生与本地工具选择](https://pydantic.dev/docs/ai/capabilities/web-search/)。先验证 OpenAI Responses。一次模型循环只允许一个搜索执行方。旧配置保持外部搜索，关闭或切换服务不得隐式授权新的执行方。独立任务在外发前落盘预算和不可重放边界，收据保留真实来源与位置。保留 Gemini、Anthropic 原生适配和阶段 E、F 的其他工作。

#### 阶段 C · 有来源的研究和多后端兼容

让用户在普通会话或个人助理中独立开启搜索、原文阅读与本地资料检索。独立任务的每轮报告要保留该轮来源，换会话、追问或进程重建后仍可核对。前端只依赖中立模型，验证本地工具、AI SDK、AG-UI 与远程后端保留原有交互。新密钥接入单独验证，不影响无需密钥的工作流。

### 第三轮 · 从独立应用完成任务接续

开发者应能从最小示例学会委托、跟进、审批和中断恢复。用户可在另一台客户端选择已配置的 A2A 执行端，按原任务与上下文接续，查验身份后再回答或撤销。重试导入、进程重启和网络中断都须保持归属并避免重新派单。以真实应用入口、独立消费者和故障测试共同验证。

本地验收已通过独立样例、进程恢复和跨端接续。当前跨端证据来自实体平板、只读模拟器和独立 A2A 参考服务。见[第三轮记录](design/personal-agent-plan.md)。

### 第二轮完成条件

逐项关闭 0.5–0.9 的复核缺口。所有公开能力必须有可使用的接入点、故障路径和测试证据。明确区分库级单测、独立消费者、模拟器、真实设备和正式发布。任务要能保全未执行指令、展示多次尝试、核对副作用并重新审批；主聊天要能处理有歧义的控制指令、管理订阅并收到可追溯的汇报；跨设备任务要验证执行端选择、断线和最终状态。

新增分层验收。仅聊天或纯 UI 的消费者不引入模型或运行时。传统应用内 Agent 与单用 WorkManager 的宿主可各自独立接入。跨模块组合使用可选桥接库，Android 应用负责设备授权与导航。BOM 只约束版本。验收同时检查本地项目依赖与发布产物的实际解析结果。

## 1. 不可违背的原则（每次决策前逐条自检）

1. **不自造私有协议**。所有跨进程通信必须符合公开规范的当前版本，旧版本按规范做兼容回退。
   扩展只能走规范自带的扩展点（AI SDK 的 `data-*` / metadata / preliminary output / tool approval，
   AG-UI 的 state / activity / subagent / interrupt / CUSTOM，MCP 的 `_meta` / annotations，A2A 的 metadata / DataPart）。
2. **不自己造轮子**。写代码前先查生态：官方 SDK、规范仓库的参考实现、Maven Central、社区主流库。
   已有且满足需求的就直接用；缺功能的先用官方库并**向上游贡献**，本地只写最薄的兼容层（shim），
   并在 ROADMAP 里登记为待上游合并项。只有官方库确实不可用时才自研，而且要把理由写进 ROADMAP 的决策日志。
3. **对齐 Pydantic AI Harness**。服务端直接用 Pydantic AI 和 Harness 的最新版本。端侧的等价能力沿用同样的
   工具名、参数和语义，让两端表现一致、UI 渲染一致：`delegate_task`、`load_capability`、`write_plan`…、
   `read_file`…、`run_command`…、`write_memory`…。
4. **最佳实践优先**：安全默认值（改数据的工具默认需要审批，MCP annotations 视为不可信，PKCE S256 必需，
   密钥永不进日志）、可测试、可维护、API 小而清晰、依赖可选。
5. **许可证合规**：主库为 Apache-2.0。OpenMinis（GPL-3.0）只能参考能力和交互，**不得复制代码**。
   GPL 组件（如 proot）只能作为独立进程的二进制，放在单独的 artifact 里，并在 NOTICE 中提供源码获取方式。
6. **真实验证**：每个功能都必须有针对真实实现的测试（官方 SDK 或参考服务端），能跑真实模型的就跑。
   「编译通过」不等于完成。汇报时如实说明哪些验证了、哪些没有验证。

---

## 2. 产品形态

| 形态 | Agent 运行位置 | App 职责 | 参考 |
|---|---|---|---|
| **纯前端** | 远端：Pydantic AI + Harness 服务端，或任何 AI SDK / AG-UI / A2A Agent，或模型 API | 会话、流式渲染、审批、计划、子 Agent、产物展示 | Codex App、Claude App |
| **内置 Harness** | 设备上：Kotlin Harness（能力与 Pydantic AI Harness 同构），由内置循环或 Koog 驱动 | 同上，外加本地文件、Linux 沙箱、记忆、浏览器、设备能力 | OpenMinis 的能力集（重新实现） |

两种形态共用同一套 UI 组件与 `ChatController`，在 Demo 里可以按会话切换。

**开发者接入体验**同样是目标的一部分：
- `ai-elements-bom` 统一全部库的版本。`ai-elements-scheduler-bom` 仅约束定时相关的三个库，宿主按需选择。
- README 里每种形态都有 5 分钟上手示例（纯前端连 AI SDK / AG-UI / A2A；内置 Harness 连模型 API），代码可以直接复制运行。
- 一行接入的便捷 API：例如 `rememberChat(backend)`、`Capabilities(...)` 组合、`ProviderProfile` 预设；默认值安全且好看。
- 完整 KDoc 加 Dokka 站点；`samples/` 放最小示例工程；Demo 就是最佳实践参考。

---

## 3. 模块与包分层（目标形态）

### 3.1 Maven 组与 artifact

| 组 | Artifact | 职责 | 依赖 |
|---|---|---|---|
| `io.github.junelegency` | `ai-elements-chat` | 消息模型、`AgentTaskView` 展示投影、`ChatController`、`ChatBackend`/事件；无网络、无 Compose | kotlinx |
| | `ai-elements-core` | 协议客户端（AI SDK、AG-UI、MCP）、模型 API（OpenAI/Anthropic/Gemini/Ollama）、Agent 契约（`AgentTool`、`Capability`、`SubAgents`、`Skills`）、OAuth、配置存储 | chat、kotlinx、OkHttp、AG-UI `kotlin-core`、`kotlin-json-patch` |
| | `ai-elements-ui` | Compose 组件、主题、独立的任务过程与历史展示 | chat |
| | `ai-elements-a2a`（可选） | A2A 1.0：官方 `a2a-java-sdk`，provider 与子 Agent 两种用法 | core |
| | `ai-elements-koog`（可选） | Koog Agent → `ChatBackend`；`Capability` → Koog tools | core |
| | `ai-elements-mermaid-native`（可选） | Compose Canvas 渲染 Mermaid | ui |
| | `ai-elements-acp` | 编码 Agent 的 ACP 适配器 | core |
| | `ai-elements-genui` | 原生 A2UI 与 JSX 展示 | ui |
| | `ai-elements-genui-google` | 可选 Google A2UI 实现，独立于默认渲染器 | AndroidX A2UI |
| | `ai-elements-mcp-apps` | MCP 应用的交互界面与服务端通信 | ui、core |
| | `ai-elements-notifications` | Android 运行通知 | ui |
| | `ai-elements-scheduler` | 独立 Android 后台检查、执行记录和设置入口 | AndroidX WorkManager |
| | `ai-elements-scheduler-bom` | 对齐独立调度、Agent 调度和运行时桥接 | 仅版本约束 |
| | `ai-elements-bom` | 统一两组全部版本 | 仅版本约束 |
| `io.github.junelegency.harness` | `harness-core` | `AgentHarness`：模型 + 能力组合成 `ChatBackend`，本地/远端子 Agent，`maxDepth`；`ModelBinding` 适配任意 provider，`ModelRouter` 支持同一配置内受控回退，`AgentIdentity` 提供独立人格指令，`UserProfile` 提供用户确认的接收方专属资料，`HistoryWindow`/`HistoryCompaction` 上下文治理，`ProviderSupport` 公共 HTTP/错误原语及 `OpenAiImageGeneration` 图像生成 | ai-elements-core |
| | `harness-runtime` | 任务调度、路由（含 `ExecutionMode`/`ConversationRouting`/`conversationBackend` 共存切换）、执行预算（模型 + 工具独立计费与对账）、跨轮次后台工具投递、持久化、审批、逐轮进度投影和交付回执 | harness-core |
| | `harness-filesystem` | 工作区 + SAF 挂载目录；`read_file` `write_file` `edit_file` `list_directory` `search_files` `find_files` `create_directory` `file_info` | harness-core |
| | `harness-shell` | `run_command` `start_command` `check_command` `stop_command`；可插拔 `ShellRuntime` | harness-core |
| | `harness-sandbox-proot` | Alpine Linux：上游 proot 以独立进程运行，rootfs 首次使用时下载；GPL-2 二进制单独成包 | harness-shell |
| | `harness-memory` | 分层笔记、单层访问、确认复制、整理建议与遗忘账本（`MemoryReview`/`MemoryConsolidator`）及 `write_memory` `read_memory` `delete_memory` `search_memory` | harness-core |
| | `harness-planning` | `write_plan` `read_plan` `add_task` `update_task_status(es)` `remove_task` | harness-core |
| | `harness-web-fetch` | HTTPS 白名单网页读取、正文限额与来源 | harness-core、jsoup |
| | `harness-knowledge` | 本地文档检索、应用知识源、摘要、向量检索/重排（`OpenAiEmbeddings`/`VectorKnowledge`/`withRerank`）、本地文档解析（`TextDocumentParser`）及视觉 OCR（`OpenAiVisionOcr`） | harness-core |
| | `harness-web-search` | 托管、免密钥和自建搜索提供商、`web_search` 和来源输出 | harness-core |
| | `harness-browser` | WebView 浏览、页面读取和操作 | harness-core |
| | `harness-device` | 剪贴板、日历、联系人、通知、定位、闹钟（运行时权限） | harness-core |
| | `harness-speech` | 朗读（TextToSpeech）及兼容 OpenAI 的语音识别/合成提供商（`OpenAiTranscription`/`OpenAiSpeechSynthesis`）；语音输入 UI 由 `SpeechInput` 负责 | harness-core |
| | `harness-scheduler-runtime` | 定时执行和事件监听桥接到独立任务 | harness-scheduler、harness-runtime |
| | `harness-scheduler` | 定时和后台 Agent（WorkManager，`ScheduledAgentHost`，无人值守时拒绝需审批的工具） | harness-core |

依赖表中的 chat、core 和 ui 分别对应 ai-elements-chat、ai-elements-core 和 ai-elements-ui。实际发布的 Maven 坐标及直接依赖由 `tools/check-artifact-layers.py` 核对；独立消费者会进一步核对 Gradle 最终解析的依赖。

### 3.2 core 包分层（按关注点，禁止把协议都堆进 `backend`）

```
dev.ai.elements.core
├── model/            Message, Part, ToolPart…（与 AI SDK UIMessage 同形）
├── chat/             ChatController, ChatBackend, ChatEvent, reducer
├── protocol/aisdk/   UI Message Stream v5/v6 + v4 Data Stream
├── protocol/agui/    AG-UI 1.x（官方 kotlin-core 类型 + 1.0 垫片）
├── mcp/              MCP 客户端、OAuth 发现、McpToolset
├── provider/         openai/, anthropic/, gemini/, ollama/, mock/（端侧循环）
├── agent/            AgentTool, Capability, ToolCallContext, SubAgents, 工具循环
├── skills/           Agent Skills 解析、库、安装
├── auth/             OAuth 2.1、TokenSource、LoopbackReceiver
└── config/           ProviderProfile, ProviderStore, SecretStore
```

**规则**：上层可以依赖下层，下层不能反向依赖；协议解析不依赖 Android UI；public API 最小化，实现细节用 `internal`。

---

## 4. 工作流与验收标准

每一项都要满足「完成定义（DoD）」才能在 ROADMAP 里标 ✅。

### W1 协议客户端
- **AI SDK 6**：发送完整 `UIMessage` 历史（含 tool parts）；支持 `tool-approval-request` → `approval-responded`、
  客户端工具自动续跑、preliminary 输出、`UIMessage` 形式的子 Agent 输出、metadata 与 usage、v4 Data Stream。
  - DoD：fixture 测试覆盖每种 chunk；`LiveHarnessServerTest`（ai-sdk）全部通过。✅ 已通过：delegate / plan / skill / 审批通过与拒绝。
- **AG-UI 1.0**：官方 `kotlin-core` 类型解码；前端工具（`tools` → 待执行调用 → 后续 run）；中断与恢复
  （`RUN_FINISHED.outcome=interrupt` → `resume`）；`SUBAGENT_*` 与 `subagentRunId` 路由；STATE / ACTIVITY（JSON Patch 用 `kotlin-json-patch`）；
  steps；`RUN_FINISHED.usage`；`context`。
  - DoD：fixture 测试（含 subagent 嵌套、state delta、activity delta）；live 测试 5/5 ✅；向 ag-ui 上游提交 SUBAGENT 等缺口的 issue/PR（需用户确认后对外发布）。
- **MCP**：自研双栈（2026-07-28 无状态优先，识别旧服务后回退到 `initialize` 会话）；`Mcp-Method` / `Mcp-Name` / `x-mcp-header` 与 base64 哨兵编码；
  SSE 进度通知；分页；401 → OAuth 发现（RFC 9728 → 8414/OIDC → 7591 DCR，带 8707 resource）；工具映射为 `AgentTool`（`<server>__<tool>`，默认除 `readOnlyHint` 外都需审批）。
  - DoD：fixture 测试覆盖新旧两代、会话过期重建、进度、x-mcp-header、错误结果；live 测试对 `server/mcp_server.py`（官方 `mcp` 2.2）通过；官方 Kotlin SDK 支持 2026-07-28 后评估迁移。
- **A2A**：官方 `a2a-java-sdk` + 官方 Android HTTP 客户端，放在可选模块。
  - DoD：live 3/3 ✅（卡片、流式任务与上下文延续、作为子 Agent）；在 Demo 真机上跑通。

### W2 Agent 能力（core 内与 Harness 同构的部分）
- `SubAgents`（`delegate_task`，任意 `ChatBackend` 都可以做子 Agent，嵌套运行实时流到 UI，嵌套工具复用同一审批）。
- `Skills`（`SKILL.md` 解析规则同 harness；`load_capability`；zip 安装防 zip-slip）。
- `McpToolset`（多服务并行、超时、缓存、失败隔离、状态上报）。
- DoD：单元测试（解析、校验、路径穿越、审批传递、嵌套事件）；端侧真实模型跑通一次委派和一次技能加载。

### W2b 内置 Harness 组（见 3.1）

- 降低重复人工介入。Harness 提供可选只读审核、同会话批量确认与逐调用回执。宿主判定可信工具、目标和授权，Demo 负责页面清单和主聊天确认。越权、过期及未知操作不得自动放行。
- 每个 artifact：能力类实现 `Capability`；工具名和参数与 Pydantic AI Harness 一致；附带 README 和测试；需要权限时给出明确的 UI 请求流程。
- 覆盖 OpenMinis 的能力集：文件、Linux 沙箱、记忆、浏览器、设备集成、语音、定时任务，全部**重新实现**。
- 沙箱 DoD：在模拟器和平板上 `run_command("uname -a && apk --version")` 成功；超时、取消、输出截断（保留尾部）行为与 harness 一致。

### W3 参考服务端（`server/`）
- Pydantic AI + Harness 最新版；`Planning`、`SubAgents`、`Skills`、MCP toolset（写操作需审批）；
  AI SDK 6（`sdk_version=6`）与 AG-UI 1.0 两个端点；MCP 服务（官方 `mcp`）；A2A 服务（官方 `a2a-sdk`，开启 0.3 兼容）；
  离线脚本模型按关键词触发每种能力（delegate / plan / skill / note / device）。
- DoD：`/health` 正常；curl 验证四类端点；有模型密钥授权时再用真实模型各跑一次。

### W4 UI 组件
- `Subagent`：子 Agent 名称、实时活动摘要、可折叠的嵌套运行，内部工具可审批；三种来源统一渲染：`delegate_task`、AG-UI subagent、AI SDK `UIMessage` 输出。
- `ToolCall`：显示 `title`（MCP 工具显示「标题 · 服务器」）、preliminary 进度、技能和 MCP 标识。
- AG-UI state 渲染（`state.plan` 用 `Plan` 组件，其余用 JSON 卡片）；activity 数据部件；steps 用 `ChainOfThought`。
- A2A Agent 卡片（扩展 `Agent` 组件：技能、提供方、能力）。
- DoD：组件测试（Compose UI test）；Gallery 有示例；深色和浅色主题、四种语言、手机和平板截图都检查过。

通用 A2UI 组件的后续目标包括预约与操作确认的 Agent 回传、任务进度与重试、来源与附件、
结果列表和对比的边界状态，以及可复用 Catalog。按[通用 A2UI 卡片路线图](docs/project/roadmap.md#general-purpose-a2ui-cards)
验收参考服务往返、手机和平板布局、TalkBack 和已有消费者兼容性。
对照高德 AGenUI 的公开能力，优先补齐有 JSON Schema 的可选展示 Catalog（轮播、表格、图表），
逐步完善校验、预览和设备复验工作流。按 A2UI v1.0 的 Catalog 扩展规范实现。

### W5 Demo
- 后端选择：内置 Harness、AI SDK 服务、AG-UI 服务、A2A Agent、直连模型 API（含 ChatGPT / OpenRouter 登录）。
- 设置页：MCP 服务器（添加、测试连接、工具列表开关、审批策略、OAuth 登录）；Skills（内置加 zip 导入、详情）；
  Agents（子 Agent 定义、远端 A2A Agent 卡片）；Harness 能力开关与权限。
- 输入框「能力」面板：按会话开关 MCP、技能、Agent、Harness 能力。
- 内置技能与服务端共用仓库根目录的 `/skills`。
- DoD：模拟器和小米平板（横屏、竖屏）E2E 覆盖每种后端和每种能力；真实模型链路至少跑通 Codex（已授权凭据）和本地服务端。

### W6 结构与发布质量
- 按 3.2 重排包；API 审查（public 面最小化）；README、CHANGELOG、NOTICE（a2a-java-sdk、kotlin-json-patch、AG-UI kotlin-core、proot）；Dokka；CI。
- DoD：`./gradlew testDebugUnitTest lintDebug` 通过；所有模块 `publishToMavenLocal` 成功。

---

## 5. 执行顺序（一次只推进一个工作项，完成后再开下一个）

以[第四轮 PLAN](design/harness-plan.md)的阶段与[路线图](docs/project/roadmap.md)的验收证据定位当前工作。第 4 节 W1–W6 是持续有效的质量要求。阶段发布与总目标完成分开判断。

1. 已发布的 0.6.0 覆盖 A 外部搜索、B 异步授权、C 研究流程、D1 Responses、E1 预算与 E2 首项文本限额。以用户配置服务、检索、批准阅读、核对本地资料、后台回报和追问为验收路径。无凭证的云端联调与真实设备覆盖单列。
2. E2 开发分支已实现重复调用检测、按需工具发现、按整轮裁剪的模型历史窗口、授权范围内的历史检索和 Personal Agent 的逐轮只读执行历史。经典与个人模式均支持从原会话查看后台执行过程，前台继续对话，详情固定原轮次。同一配置内的模型路由与受控回退已通过本地验收。直连模型已支持按账号、任务和轮次估算费用，请求前预留并核查累计上限。首批后台工具支持同一步骤内并发读取和从完整只读步骤手动恢复。已可单独授权慢读取期间追加一次模型请求，复用原任务的费用与取消边界。已完成记忆归属隔离、用户确认导入旧版聊天笔记和记忆中心首版。已接入独立人格档案、显式角色绑定和派单版本固定。[执行边界首版](design/execution-boundaries.md)已实现 Shell 双流有界保留、动态授权复核和调度重试归属检查。用量缺失和平台隔离按证据单列。用户资料首版支持本人填写、按字段选择聊天和任务可见范围、更正、撤回及清除。已实现有来源、需核对的记忆整理候选与遗忘账本（`MemoryReview`、`FileMemoryLedgerStore`、`MemoryConsolidator`、Demo「整理建议」页签及任务级清理），并接入 `FileTaskSpend.singleRequest` / `canAfford` / `isLimit` 共享账户费用账本，拒绝、移除和手动删除仅保存哈希指纹且禁止自动恢复。已实现跨轮次后台工具结果投递（`FileBackgroundToolResults`、`MODEL_CONTEXT` 注入、送达擦除原文与会话清理）。跨轮次后台工具投递继续保留。已实现工具单独计费与厂商账单对账（`FileToolSpend`、`ToolSpendLimits`、`reconcileUsage`）。已实现历史工具输出压缩与省略轮次摘要（`ToolOutputCompaction`、`withHistoryCompaction`、`summarizeHistoryWithModel` 及前缀缓存）。按 [Personal Agent 验收表](design/personal-agent-plan.md)回归异步任务及恢复，补充双实体设备和厂商保活覆盖。
3. F 按实际场景逐个引入图像、语音、文档和检索基础设施，优先利用现有协议。每个可选模块都必须单独集成和验证。已完成 C/D 重复复核并抽出 `harness-core` 公共提供商原语（`ProviderErrorKind`、`ProviderCallFailure`、`ProviderEndpoint`、`ProviderHttp` 含 `postJson`/`postBytes`/`postMultipart`，保留 `harness-web-search`/`harness-web-fetch` 原有契约）及 `ImageGenerationProvider`/`GeneratedImage`/`OpenAiImageGeneration`；`harness-knowledge` 新增 `EmbeddingProvider`/`RerankProvider`/`OpenAiEmbeddings`/`VectorKnowledge`/`withRerank` 与 `DocumentInput`/`ParsedDocument`/`DocumentParser`/`OcrProvider`/`TextDocumentParser`/`OpenAiVisionOcr`；`harness-speech` 新增 `AudioClip`/`TranscriptionResult`/`SpeechToTextProvider`/`TextToSpeechProvider`/`OpenAiTranscription`/`OpenAiSpeechSynthesis`（均零新增依赖、无库级 `INTERNET` 权限）。生成物存储由宿主应用负责；云端真实凭证联调与双机/厂商保活按证据单列。
4. 模型原生搜索整体后移。保留 D1 已有的可选适配。暂缓 OpenAI 托管实测及 D2 的 Gemini、Anthropic 内置搜索扩展，不作为 0.6.0 或 E2 的发布前置条件。恢复时继续遵守多后端兼容、显式审批、目的地约束与调用预算。
5. 0.6.1 已发布到 Maven Central 和 GitHub，见[发布验证与升级边界](design/release-0.6.1.md)。每个里程碑都要复查第 0 节独立接入、公开 API、Maven 依赖、协议、故障路径、示例和文档。发布流程见[发布指南](docs/develop/releasing.md)。发版前核对版本、标签、发布记录与凭证边界。

---

## 6. 防跑偏规则

- 每开始一项：先在 ROADMAP 里把它标成 🟡，写清楚这一步的 DoD。
- 每完成一项：跑它的测试；ROADMAP 标 ✅ 并写上验证结果；有意义的节点提交一次 commit。
- 用户在中途提出的新要求：先写进本文件或 ROADMAP，再决定插队还是排队，不要悄悄改变方向。
- 发现需要自研或偏离原则时：停下来，把理由和选项写进 ROADMAP 的决策日志，需要时请用户选择。
- 不做本文件以外的「顺手重构」；需要的话先登记成工作项。
- 绝不把「编译通过」当成完成；构建输出必须看到 `BUILD SUCCESSFUL`（不能只 grep 错误行，缺 SDK 路径这类失败会被漏掉）。

---

## 7. 安全约束（长期有效）

- 不打印、不提交、不写日志任何密钥或 token；测试凭据只从环境变量读取，真机运行后清理。
- 不使用与本项目无关的服务或凭据。
- 测试不自动操作浏览器登录页，也不自动点击系统安全弹窗；需要的系统设置在测试后恢复。
- 对外发布（上游 PR、发版、发布文档站）前由维护者确认。
- 维护者本地的环境约定（设备、账号、代理）写在不入库的 `GOAL.local.md`。

---

## 8. 验证矩阵

| 维度 | 内容 |
|---|---|
| 设备 | 模拟器（API 36）、小米平板（横/竖）、手机（需要时） |
| 协议 | AI SDK 6、AG-UI 1.0、MCP（新/旧两代）、A2A 1.0（兼容 0.3） |
| 能力 | 子 Agent、Skills、MCP 工具与审批、Planning、前端工具、Harness 各能力 |
| 模型 | 离线脚本、本地服务端、Codex（已授权）、其他需授权后再跑 |
| UI | 深色/浅色、7 套配色、字号缩放、en / zh-CN / zh-TW / ja、TalkBack |

---

## 9. 可直接用于 `/goal` 的摘要

> 按 GOAL.md 第 0、5 节、design/harness-plan.md 和 docs/project/roadmap.md 推进全部 A–F，优先构建通用 Harness，暂缓 PhoneUse 专项，先核对上次验收证据与未解决事项。保留 design/personal-agent-plan.md 的六条工作流。前端兼容多后端，用户可独立使用 UI、传统 Agent 或 Personal Agent。坚持公开协议与官方 SDK，对照 Pydantic AI + Harness 架构。坚持按需依赖、可撤销授权、应用持有凭证、原子持久化和安全恢复。用真实 Maven 消费、协议夹具、可用的服务端、模拟器及真机验证。明确区分本地验收、线上实测、阶段发布与总目标完成。
