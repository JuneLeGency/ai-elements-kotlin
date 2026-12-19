# Agent Harness 与 Personal Agent 架构

适用于 [GOAL 第四轮](../GOAL.md)。基线为 0.5.0。下文是目标设计，各阶段落地范围和验证记录分别见 [PLAN](harness-plan.md) 和[路线图](../docs/project/roadmap.md)。延续[既有任务模型](personal-agent-plan.md)。

## 输入与执行的边界

宿主区分草稿与提交，按授权提供上下文。执行层按会话和轮次处理已提交请求，独立维护任务、回执与审批。关闭输入或断开连接不会隐式取消已派任务，恢复任务不得重新开启采集。[PhoneUse](realtime-interaction.md)按需组合上述能力。

## 主 Agent 与人工交互

[主动汇报](human-feedback.md#主动汇报)由可选运行时合并状态并持久化去重，宿主单独授权和调度，主模型使用原账户与任务预算。保持原任务处理权、普通通知和对话历史独立。

[异步委派与人工回传](human-feedback.md)记录了参考源码、派单与等待时点、主会话的即时状态及下一回合可见范围。执行器持有唯一等待者，主 Agent 没有决定权，UI 只负责导航与展示。

## 执行归属与动态授权

[执行边界验收](execution-boundaries.md)按调用顺序列出授权检查、原子性范围与已验证故障。宿主在派单时固定来源、授权版本、目的地和回报目标。以独立的后端和存储实例承载归属。运行时只能收窄授权，不能从人格、账号、模型或会话推导业务空间。任务检查点和授权留在执行层。共享用量由另一份协调对象管理。

## 一个能力，三种使用方式

业务代码能直接查资料，传统 Agent 能回答带来源的问题，Personal Agent 能把同一工作交给独立任务。模型、查询服务和执行宿主由应用分别选择。更换搜索厂商只影响搜索实现与应用配置。取消、审批和恢复由运行该次操作的宿主负责。

```mermaid
flowchart TD
    Host[应用配置与授权] --> Classic[普通对话]
    Host --> Desk[个人助理与任务分派]
    Desk --> Run[TaskRuntime 与 TaskStore]
    Run --> Filter[TaskPolicy 与 selectedCapabilities]
    Classic --> Harness[AgentHarness]
    Filter --> Harness
    Harness --> Model[ModelBinding]
    Harness --> Ability[WebSearch 等 Capability]
    Ability --> Search[WebSearchProvider]
    Host -->|直接调用| Search
    Search --> Remote[外部公开 API 或应用实现]
    Harness --> Events[ChatEvent 与 Message]
    Events --> Views[Compose 与任务视图]
```

| 职责 | 归属 | 约束 |
|---|---|---|
| 任务与消息展示 | chat、ui | 只读模型字段。来源沿用 SourceUrl、SourcePart，工具标为 SEARCH。无执行策略、密钥或厂商名判断。 |
| 调用和输出 | core | AgentTool、ToolCallContext 和协议映射。公开 sealed 类型保持穷尽匹配兼容。 |
| 普通 Agent | harness-core | 每次运行组装模型、工具和指令。无需数据库或 WorkManager。 |
| 功能 | 独立 harness-* | 按功能定义最小接口。供应商请求、响应和错误映射留在具体实现。 |
| 独立任务 | harness-runtime | 任务身份、尝试、资格、预算、审批、检查点和交付。使用现有 TaskRuntime。 |
| 定时和事件 | scheduler 及可选桥 | 宿主选择目标和无人值守策略。普通调度独立可用。 |
| 授权 | 宿主应用 | 分离模型与能力配置。密钥存在 SecretStore 或应用密钥系统，仅在调用时读取。 |

## 首个决策：联网搜索

- 直接接入用 WebSearchProvider。接入模型用 WebSearch，模型只指定 query。每次组装工具限定次数和结果数，摘要有上限。把结果当作外部资料，不能从内容中提升工具权限。来源列表表示检索结果，精确到句子的引用需要可核实的文本位置。
- 使用 [Brave LLM Context v1](https://api-dashboard.search.brave.com/documentation/services/llm-context) 和 [Tavily Search OpenAPI 1.0.0](https://docs.tavily.com/documentation/api-reference/endpoint/search)。[Firecrawl v2](https://docs.firecrawl.dev/api-reference/endpoint/search) 仅使用网页搜索。[Keenable v1](https://docs.keenable.ai/api-reference/search) 的有密钥与公共地址分开选，鉴权失败不切换地址。带密钥的实现固定 HTTPS 端点，密钥放在各自规定的请求头。超时、限流或失败时禁止切换厂商。自定义搜索由 Kotlin 接口注入，通用远程插件继续走 MCP。
- DuckDuckGo 即时答案只查询主题、定义与相关项。完整网页结果由 SearchApi.io v1（八种引擎共用一份凭证）或用户指定的 SearXNG 实例提供。维基百科按语言站点检索。Exa 和 You.com 独立保存各自密钥。自建实例只接受无凭证和查询参数的 HTTPS 根地址，且从不复用其他提供商密钥。引擎、语言、实例地址与限额均纳入配置版本，变更后重新派单。每轮次数限制不等于全账户月额度。
- 参考 [Pydantic AI WebSearch](https://pydantic.dev/docs/ai/capabilities/web-search/) 的能力与实现分离。第一阶段只支持显式选择的外部实现。模型原生工具需要独立的请求、事件、引用和计费处理。未来 AUTO 只能在用户许可且满足全部限制的实现中择一。每次调用前确定执行方。
- 服务端 Agent 由服务端自行组装能力。手机不向其发布本地搜索工具。工具结果会随对话发给当前模型。模型和查询服务可能属于两家公司，设置页须说明数据流向。关闭搜索只控制此能力，MCP、浏览器等入口独立授权。

## 异步执行与撤销

1. 用户发起委托，保留会话和任务归属。个人助理的分派模型只负责路由。普通任务和 researcher 可按宿主设置获得联网资格，writer、定时任务和事件监听默认无资格。
2. 创建时把允许使用的非敏感配置版本绑定到本地任务目标。旧任务无绑定则始终无搜索权限。新开关不能追授。按实际配置与授权重新构造工厂，缺失、撤销或替换时禁止向新目的地发送旧请求。
3. TaskPolicy 的允许列表与当前工厂交集决定可用工具。调用前再次核验配置版本，特别是等待审批期间发生设置变更的情况。审批先于外发。撤销只能阻止后续外发，不能收回已送达的查询。
4. 调用先经过运行时预算和副作用检查点。网络搜索可能收费且结果随时变化，禁止进入 readOnlyTools 自动复用或中断后自动重放。取消传播至网络调用。人工重试可能再次收费。任务累计预算继续跨尝试生效。
5. 来源、工具和回复随任务消息保存。按原有交付策略向所属会话报告。进程重建从持久化任务恢复，保留原执行端，不能只凭当前选中的模型重新派发。

## E2 · 只裁剪模型收到的历史

参考 [Pydantic AI 的滑动窗口](https://pydantic.dev/docs/ai/harness/compaction/)，在 `harness-core` 用 `ModelBinding.withHistoryWindow` 组合应用内模型。宿主可按消息条数或模型专用估算值设限。窗口先为首轮、当前输入、未完成的工具操作和固定轮次预留空间，再从最近的完整轮次向前选择。保留的消息直接复用原对象，附件、来源和上下文随整轮保留。实际省略时只在模型指令里加入数量提示。

- `TaskRuntime` 先按 `historyStart` 隔离失败和重启前的历史。窗口只读取本次收到的消息，不能从仓库重新补回旧目标或已失效的授权。任务累计预算仍按原始执行记录计算。
- `ChatController` 和任务存储不改写消息。窗口不跨请求保存状态，也不产生摘要调用。默认保留超过目标的受保护内容，宿主可以选择在发出请求前失败。
- Demo 默认关闭，开启后只对应用内模型生效。AI SDK、AG-UI、A2A 和 ACP 的远程续接由原协议处理。窗口不干预单次执行内部的工具循环。

## E2 · 授权范围内的会话检索

[ConversationSearch](https://pydantic.dev/docs/ai/harness/conversation-search/) 使用本地工具 `search_conversation_history`。窗口控制本轮发送的消息，检索从授权范围内的原始已完成轮次按需提取文字。两者独立启用。检索不会改变普通后端收到的聊天历史，也不会补写原始记录。

- `harness-core` 的 `HistoryScope` 由宿主指定账号、会话和可选任务。模型只能提交查询。宿主先按权限读取数据，工具再验证每个 `HistoryTurn` 的归属，在范围内计算排序统计量。读取前、读取后、返回匹配片段前复核授权。默认请求审批。
- `harness-runtime` 通过 `AgentTask.historyTurns` 提取 `historyStart` 以后的成功问答对。跳过缺少回执、标识重复和未完成的轮次。工具经过 `selectedCapabilities`，受已有调用预算及撤销机制约束。账号标识来自原始派单，由宿主保证与任务绑定。
- Demo 只给明确开启后的普通本机会话记录轮次归属，按模型配置、凭证版本、授权版本、会话及请求与回复标识匹配。归属数据和消息共同保存在应用本地，避免写入可能转发给后端的消息元数据。无法确认归属的旧记录仍可查看。切换模型不会将此前记录重新归给当前账号。
- 任务权限单独开启。授权版本在派单时固定，撤销后再开启也不能激活旧授权。助手与研究员可查自己的任务，写作角色、计划任务和远端智能体不会继承。关闭检索并不删除历史。权限失效后已发出的内容无法收回。

## Personal Agent · 逐轮查看执行记录

- 用户查看记录、模型检索和继续执行分别处理。`TaskRuntime` 在终态提交中将本轮助手消息与 `TaskAttempt.reportMessageId` 关联。沿用单次原子快照，不向报告副本或模型上下文复制工具记录。对于可能被重新连接覆盖的远程检查点，不给中断轮次建立可变映射。
- 宿主按账号选择存储，在会话中确认任务及 `runId`。`runSnapshot` 只读唯一的终态记录，缺失或重复时返回空。`historyStart` 服务于模型隔离，本机用户仍能回看旧轮次。部分执行结果不能作为成功报告，也不能借此扩大历史检索范围。
- 报告和通知按原轮次路由。新轮次的未读、审批和输入请求独立，只有进入实时任务后才能响应。只读组件只使用展示模型，不执行自定义工具视图、不下载远程文件。宿主在展示前处理敏感字段，单独负责存档保留、清理和附件权限。
- 本阶段复用已保存的工具卡片及截图。完整原始输出、独立大文件存储、逐工具耗时与费用仍需单独设计和验收。

## E2 · 同一轮的实时过程与历史

1. 宿主的 `ChatRouting` 区分界面入口和执行选择，发送时按后端能力与附件判断是否可委派。预览使用现有 `ConversationReport` 扩展点，只绑定本会话且允许聊天投递的独立执行。仍在前台等待的任务不生成重复卡片。查看操作不写入模型消息。
2. `TaskRuntime.tasks` 是执行状态来源。`runProgress` 只投影选定的本地轮次或可归属的历史回复。活动状态无正文时显示状态。未确认的远端回执不作为本地回复展示。终态复用已有的 `runSnapshot`，不新增持久化字段、传输事件或另一本日志。
3. `AgentRunProgress` 仅依赖中立视图。活动轮次可提供中间输出，完成后展示保存下来的结果。原始参数、输出和内嵌文件的查看授权由宿主控制。Demo 复用历史脱敏策略，隐藏敏感字段和推理，不渲染审批表单。完整的审批与追问仍由实时任务页持有。
4. 使用任务、会话和轮次三项标识固定导航。查看旧轮次不会把新轮次标记为已读。跨轮次后台工具回传和持久事件审计另行设计。

## E2 · 先筛选模型，再判断是否能切换

参考 [Pydantic AI Model Fallback](https://pydantic.dev/docs/ai/capabilities/model-fallback/)、[Vercel AI Gateway 的提供商限制与排序](https://vercel.com/docs/ai-gateway/models-and-providers/provider-options)、[AWS 对重试层次和次数的建议](https://docs.aws.amazon.com/wellarchitected/latest/reliability-pillar/rel_mitigate_interaction_failure_limit_retries.html) 和 [RFC 9110 section 9.2.2](https://www.rfc-editor.org/rfc/rfc9110.html#section-9.2.2)。分开处理宿主授权、模型兼容性和故障证据。首版限定同一配置的直接模型客户端。宿主确认候选名单，模型不能指定备用地址或凭证。

1. `harness-core` 在每次收集时读取实际工具及窗口内图片需求。按顺序选择符合条件的模型。候选名、能力和可回退状态码都在创建时固定。未授权切换时仅尝试一次。读取密钥前后都校验原授权。
2. `ai-elements-core` 复用提供商请求映射，允许为直连模型传入专用 HTTP 客户端。路由只在这一层识别真实 HTTP 拒绝，禁用连接重试和重定向。遇到 503 时，在 OkHttp 自动跟进前截断。网络层按模型统计请求次数，避免缓冲流尚未送出事件时误判工具已执行的情况。
3. 只在明确授权、首次 HTTP 响应直接拒绝且没有等待要求时尝试一次备用。遵守 [Retry-After](https://www.rfc-editor.org/rfc/rfc9110.html#section-10.2.3)。状态码本身无法证明是否计费，宿主必须核实服务行为。拒答、超时、断网、凭证错误、已接受的响应和后续工具步骤均停止。取消通过子 Job 及时关闭阻塞中的 HTTP 调用。
4. Demo 用原配置、凭证版本和独立授权版本约束路由。派单时固定任务的备用资格，回退不重建任务或能力。任务原有预算和审批继续生效。前台授权不会延伸到存量任务、定时任务或其他账号。自定义推理强度、历史检索及托管搜索暂不参与回退。
5. 诊断只含候选位置、结果和可用的 HTTP 状态码。宿主负责核算价格和网关上游行为。没有新增线协议，也没有把授权信息放进消息或 UI 模型。

## E2 · 长任务的模型费用

沿用 [Pydantic AI Spend](https://pydantic.dev/docs/ai/harness/spend/) 的按范围计量、十进制价格和未知价格策略。宿主传入经核实的费率，不从模型名猜测公开定价。独立任务可能并发争用一个余额，故在请求开始前同时检查账号与任务的可用额度。扣减依据为已确认估算与未决预留之和。

1. `ai-elements-core` 的 `ModelRequestObserver` 环绕五种直连客户端的单次请求。复用原有 `ChatEvent.Usage` 映射，合并分段上报，工具开始前回传输入和输出。模型循环与下游收集器可在不同协程中运行。把额度检查放在生产端，能阻止缓冲区中的下一次调用提前外发。协议、网络请求字段和展示模型保持原样。
2. `harness-runtime` 在 `TaskRuntime` 当前任务及轮次内组装 `FileTaskSpend.model`，复用 `ModelRouter` 的单次请求和授权边界。请求前用同一把进程内锁读取、检查、原子替换账号快照。一个账号每次请求使用同一个文件，宿主需为不同账号隔离文件。账本独立于任务记录。任务被删除、排队、恢复或继续执行均不会返还已占用的额度。
3. 只有在路由确认拒绝并开始授权切换后才转移原预留。备用缺价时释放已拒绝的预留并停止。每次工具后续请求都重新申请。按模型的输入、输出单价乘以实际上报量再除以一百万。输入或输出合计非正时无法区分缺失和零，保留预留并停止。取消、连接中断或进程丢失也可能留下预留。超出预留时按完整估算结算并停止。策略拒绝沿用 `POLICY`，不修改公开的 `TaskAttempt` 或 `TaskPolicy`。
4. Demo 按配置和凭证版本隔离账号，以独立修订号绑定新派单，旧的无预算派单继续沿用原策略。变更或移除预算后，已有绑定在下次核对时失效。原轮次详情只读取对应任务的收据。单价不会进入模型提示、工具参数、通知或第三方协议。
5. 范围限于单进程小型队列和两档 Token 估价。宿主负责保守估算单次上界，服务端负责真实账单限额。缓存价、分层价、工具收费、多进程同步、账期轮换与未决金额对账单独设计。账本与任务文件各自原子写入。中断时优先保留预留，不承诺两个文件的一致事务。

## E2 · 同一步骤内并发读取与手动恢复

参考 [Pydantic AI Background Tools](https://pydantic.dev/docs/ai/harness/background-tools/) 的显式工具选择、运行期归属和取消语义，以及 [Step Persistence](https://pydantic.dev/docs/ai/harness/step-persistence/) 的已完成快照与外部执行边界。首版选用同一个模型步骤内的结构化并发。只有模型在同一响应中给出多个调用，符合条件的相邻读取才会重叠。下一次推理前收齐结果。跨模型请求的后台执行在下节单独授权。

1. `ai-elements-core` 的 `ToolStepPolicy` 是可选协程上下文。五个直连客户端沿用各自的工具调用及返回格式。按宿主声明选出可并发的只读工具，审批、写入及未选中工具均构成串行边界。每个子协程继续通过原有 `runToolWithContent` 执行。事件经通道汇总，模型收到的结果顺序始终对应原调用。默认串行。未改变协议解析、`ChatEvent`、展示模型或 Maven 依赖。
2. `harness-runtime` 的 `FileToolSteps.bind` 要求匹配的任务和轮次。授权工具必须同时进入 `TaskPolicy.readOnlyTools`。通过 `selectedCapabilities` 在单次执行前复核权限、保存副作用边界，整批调用另行预检剩余额度。禁止空标识和重复调用标识。任务取消时子协程共同退出。保留每次工具在原轮次中的真实状态，历史只读。
3. 每次保存前，生产端等待任务存储确认终态输出，宿主丢弃事件时最多等 30 秒。侧文件在同一目录中写临时文件、同步后替换。两个存储按顺序提交。若在两次写入之间中断，只有前一个完整检查点可用于恢复。侧文件保存本次直连请求中追加的提供商原生条目，含工具参数、结果和可能的签名内容。应用必须将其置于账号独立的私有目录，随任务清理。校验和可识别意外损坏，不能防止恶意改写。
4. 只为允许本地重启且初始历史仅包含一条任务提示的执行保存连续的纯文本读取前缀。遇到错误、拒绝、审批、附件、来源等复杂结果便停止扩展。恢复需用户显式确认，沿用新轮次 ID 和剩余总预算。校验原任务、账号、会话、派单、协议、模型、地址、指令、初始输入、工具定义和授权。模型请求按已完成步数接续，旧的工具调用不会再次计数。新请求仍需单独预留费用，未知费用继续占用。
5. Demo 默认关闭。开启后新建的直连助手、研究员和写作者任务可并行执行最多两次计算或独立工作区读取。授权绑定配置与凭证版本，撤销后不可复活。定时任务、远端智能体、OAuth、Koog、自定义推理强度、备用路由和原生搜索暂不参与。用户可从重启后的详情跳转到原轮次。锁屏保活与多设备恢复由宿主另行验证。

## E2 · 慢读取期间的模型请求

在 [Pydantic AI Background Tools](https://pydantic.dev/docs/ai/harness/background-tools/) 中，正在执行的工具可以先返回启动提示，结果稍后送达。端侧沿用其显式选择、提前结束保护和共同取消语义。五个直连客户端在工具步骤中复用自己的原生请求构造逻辑，避免伪造用户发言或引入额外协议。

1. `ToolStepPolicy.withBackgroundReads` 和 `FileToolSteps.bindBackground` 需主动启用。只在当前执行仍是完整只读前缀、单个独立读取超过阈值且有足够步骤时尝试一次。默认阈值一秒。已恢复执行不再追加推理。Demo 中对原有的并行读取开关和当前配置新增的额外模型请求授权分别校验，旧任务不升级，撤销后旧授权不可复用。
2. 额外请求只使用临时输入副本，工具结果位置注明读取中。只允许模型安排一个获准且不需审批的其他读取。重复调用标识、同工具同参数、提前回答、混合调用和写入均不在该路径执行。最终输入按顺序回填已完成结果，使用原生工具输出位置。临时提示和提前回答不会进入聊天、通知或持久检查点。保留额外推理的真实用量。
3. 可选请求也经过原授权、HTTP 客户端、费用预留及模型步骤上限。工具额度计入已排队调用。费用账本前置检查两份预留的空间，实际发出前仍逐笔原子预留。并发任务可能改变余额，服务端仍需单独设置账单上限。取消会停止工作协程和在途模型读取。外部已发生的请求无法撤回。
4. 首批只覆盖独立文本读取，最多一次额外模型请求，生命周期跟随当前轮次。跨进程持续运行的工具、轮次结束后补交结果、复杂附件与多轮结果队列继续独立评估。

## 人格与记忆现状

| 能力 | 已接入 | 当前边界 |
|---|---|---|
| 回复风格与角色 | `ProviderProfile.systemPrompt`、`StaticCapability.instructions`、`LocalSubAgent.instructions` 与独立任务的角色指令 | 直连模型和子智能体可单独配置。远端智能体自主管理。`Persona` 仅负责语音状态展示。`AgentIdentity` 已支持独立、版本化的人格档案。 |
| 持久记忆 | `harness-memory` 支持主笔记、主题文件、限定长度的上下文、查找、版本冲突检查 | 写入和删除在工具循环中请求审批。特定调用方始终批准或直接调用工具会跳过交互审批。 |
| 分层记忆 | `LayeredMemory.files` 以用户、项目、会话、任务为独立目录层级，最具体的一层可写 | 普通聊天按连接、模型和凭证隔离。独立任务有单独笔记，只有显式授权的新助理任务可只读普通聊天的主笔记片段。 |
| 历史检索和执行记录 | 授权检索已完成轮次，报告与通知可回看原轮次 | 不会自动晋升为长期偏好，也不自动合并旧笔记。 |

<a id="user-profile"></a>
## 用户资料与接收方授权

用户资料回答用户希望被怎样称呼、使用什么语言和偏好。人格描述助理如何工作。记忆提供有来源的笔记。三者可独立关闭，均不授予执行权限。首版不推断资料，不自动导入笔记或对话。

| 层 | 职责 |
|---|---|
| `harness-core` | `UserProfile` 仅携带当前接收方获准的字段。字段采用单行长度约束，以带引号的数据加入根调用现有指令。来源、时间、持久化与授权编号留在宿主。 |
| `AgentHarness.backendWithUserProfile` | 独立接受可选人格和原有审批器。组装前、能力读取后交给模型前、内置直连下一请求及事件交付前复核。失效停止本轮。未将资料注册为能力组、工具或消息元数据，子智能体不自动继承。 |
| Demo 本地存储 | 以配置 ID、协议、端点、模型和凭证代次区分接收方。应用私有偏好文件单独保存，未另加密。字段来源固定为本人填写，保存更新时间。以编辑时版本拒绝过期提交。清空字段删除原值，支持清除包括旧连接在内的所有资料。 |
| Demo 运行时 | 聊天和任务分别筛选获准的字段，各自维护随机授权版本。派单只记录任务版本，旧派单无引用就不读取。更正或撤回后只保留最新值，旧任务需重新派单。排除自动路由提示、任务角色、子智能体、定时任务、远端后端、OAuth、Koog 和配置了备用模型的路径。 |

权限复核只约束新增使用。模型回答、工具参数、旧历史和已经发出的请求可能包含复述内容。宿主必须另行控制外发、工具事务、回放和清理。自定义绑定需核对每一个目的地。后续整理候选必须另行确认，不能直接调用本地表单写入路径。

## 独立人格与角色绑定

参考 [Pydantic AI 的指令组合](https://pydantic.dev/docs/ai/core-concepts/agent/)、[OpenAI 的身份与指令组织](https://developers.openai.com/api/docs/guides/prompt-engineering)、[Agents SDK 的本地上下文](https://openai.github.io/openai-agents-python/context/) 和 [Langfuse 的版本与部署选择](https://langfuse.com/docs/prompt-management/features/prompt-version-control)。采用现有原生指令位置和宿主本地版本选择。没有增加云端提示服务、运行依赖或私有传输格式。

| 层 | 责任 | 约束 |
|---|---|---|
| `harness-core` | `AgentIdentity` 从名称、职责、性格、表达风格、价值偏好和回答边界生成静态指令 | 不引用模型、记忆、角色权限或存储。ID 和版本仅供宿主查找。 |
| `AgentHarness` | `backendWithIdentity` 对根调用设置专属指令，`LocalSubAgent.withIdentity` 从子智能体原始定义构造新快照 | 不把人格放入主子共用的能力工厂。现有系统提示、角色任务、工具、审批器和消息保持原状。 |
| Demo 本地档案库 | 独立于 `ProviderProfile` 和 `CapabilitySettings` 存储，保存只追加版本，应用才改变接收方选择 | 编辑器按已有快照提交，拒绝过期更新。使用本机应用私有存储，禁止把凭证或用户隐私写进人格。 |
| 绑定与派单 | 按连接、协议、端点、主模型、认证方式、凭证代次、用途和角色定位。四类用途独立选择 | 保存或复用人格不修改原模型、记忆目录和执行策略。已授权的同一连接备用路由可收到同一指令，远端和定时任务不继承。 |

普通聊天和对话子智能体取当前选择。独立任务的派单键仅追加不透明引用，旧任务、追问和重启解析原版本。任务重新选择新版时保留旧任务的引用。解除角色绑定会撤销该接收方的历史引用。删除档案会移除其全部版本和关联。已发送内容无法撤回。重建时找不到原版、原身份或原绑定就停止，不能替换为另一个角色。

直连模型复用同一个请求观察器核对数据使用资格，分别调用独立的记忆与人格检查，避免多个协程上下文互相覆盖。带费用限制的任务保留原费用观察器，在路由层同时复核资格。人格文字只是行为指引，权限依旧由工具声明、宿主审批、执行预算和授权策略决定。对第三方自定义循环，宿主需自行在每次请求前检查。

## 记忆所有权与授权

参考 [Pydantic AI Memory](https://pydantic.dev/docs/ai/harness/memory/) 的宿主命名空间和 [LangGraph 长期记忆](https://docs.langchain.com/oss/python/langgraph/add-memory) 的分层键。所有者由宿主决定，模型不能在工具参数中选择账号。沿用可选 `harness-memory`，普通应用不必引入任务运行时或 UI。

1. `FileMemoryStore.scoped` 复用 `LayeredMemory.files` 的路径规则，允许宿主单独管理某层。管理器和工具使用同一套版本检查及原子替换逻辑。`MemoryStore.copyReviewedNote` 只接受原名合法、内容完整且重新读取的版本和原文一致的预览。目标按不存在才创建的规则写入，原件不变。两份文件没有分布式事务，复制的是确认过的内容。
2. Demo 用连接 ID、协议、地址、模型、认证方式与凭证代次构造不透明目录标识。显示名、系统提示词和工具开关不修改归属。配置口令更换后新建隔离空间，不把旧目录自动挂到新账号。该标识只表示本机配置范围，不能替代服务商认证身份。普通聊天笔记放在应用私有区，不在智能体工作区。
3. 在实际模型绑定时为普通聊天单独组装记忆。防止能力工厂把父级笔记注入使用其他模型的子智能体。普通聊天开启备用路由、定时工作、委托子智能体和远端智能体不自动加载普通聊天笔记。宿主可暂停全局或单一配置的授权。管理页面仍可在本机检查笔记。
4. 新本机任务固定账号、全局及配置授权版本。默认仅挂载任务自己的笔记。显式开启共享后，新助理任务可读取普通聊天主笔记片段，工具仍只操作任务本层。关闭再开启会生成新的共享授权，既有私有任务不会被升级。旧版无绑定任务不挂载新笔记。记忆变更无法撤回已发出的请求或擦除既有消息。
5. 派单、上下文组装、工具审批后、原生直连请求边界都检查原始授权。已有费用观察器的任务在路由层复核授权。旧版共享的普通聊天笔记留在原位，仅允许用户逐条预览并确认复制，不自动处理旧任务笔记。记忆中心目前支持主笔记与主题的搜索、创建、修改、删除、暂停和共享。后续补齐任务级管理、来源和过期规则。人格档案、用户资料和整理候选分别验收。

## 未来扩展的判断标准

网页正文读取与操作 WebView 分开。知识库先定义检索结果，再按需引入向量化和排序。附件、语音或图片由各自提供商处理。先通过两种实际实现验证共性，再决定哪些配置或生命周期可以共享。模型原生能力采用兼容的可选扩展，现有 ModelBinding 调用保持有效。跨模块策略放入宿主或独立桥接。禁止自定义网络封装和动态加载不受信任的代码。

## Pydantic AI 与 Harness 对照

[上游能力目录](https://pydantic.dev/docs/ai/capabilities/overview/)是 A–F 共同的架构参考。服务端优先用官方包，Android 侧对应行为和工具语义。表中的未来工作只在经过独立验收后标为已支持。两端传输仍遵守各自公开协议。

| 阶段 | 参考设计 | Kotlin 落点与验收 |
|---|---|---|
| A | [WebSearch](https://pydantic.dev/docs/ai/capabilities/web-search/) 与可组合能力 | 已有 Capability、WebSearch 和可替换提供商。同一模型只绑定用户所选的一条搜索路径，错误不换服务。 |
| B | [Subagents](https://pydantic.dev/docs/ai/harness/subagents/)、[Permissions](https://pydantic.dev/docs/ai/harness/permissions/) | 已有 delegate_task、任务策略与审批。普通委托持续返回子任务结果，独立委托按 taskId 和 runId 接续。撤销期间不能继续执行。 |
| C | [WebFetch](https://pydantic.dev/docs/ai/capabilities/web-fetch/)、[Citations](https://pydantic.dev/docs/ai/core-concepts/citations/) | 分开完成资料定位、原文阅读和本地证据检索。工具只接收查询词或 URL。中立来源可用于任何后端，不能把候选来源声称为已定位的句子引用。 |
| D | [原生能力协商](https://pydantic.dev/docs/ai/capabilities/overview/#provider-adaptive-tools)、[Model Fallback](https://pydantic.dev/docs/ai/capabilities/model-fallback/) | 首版为 OpenAI Responses。开发分支支持同一配置内的模型筛选与受控回退。模型绑定保持兼容，协商按实际模型与限制执行。禁止丢弃域名约束、重复计费或将敏感内容自动送至新端点。 |
| E | [Tool Search](https://pydantic.dev/docs/ai/capabilities/tool-search/)、[Tool Output Limits](https://pydantic.dev/docs/ai/harness/tool-output-limits/)、[Background Tools](https://pydantic.dev/docs/ai/harness/background-tools/)、[Step Persistence](https://pydantic.dev/docs/ai/harness/step-persistence/)、[Spend](https://pydantic.dev/docs/ai/harness/spend/)、[Detect Loops](https://pydantic.dev/docs/ai/harness/detect-loops/) | 已有独立任务、总调用量、重启检查点和可选的纯文本输出限额。开发分支已有按需工具发现、整轮历史窗口、授权检索和循环检测。开发分支提供按账号与任务累计的直连模型预算。支持同一步骤并发和显式恢复，可另行授权一次跨请求读取。 |
| F | [ImageGeneration](https://pydantic.dev/docs/ai/capabilities/image-generation/)、[File Understanding](https://pydantic.dev/docs/ai/capabilities/file-understanding/) | 本地与兼容协议适配已完成（`ProviderSupport`、`OpenAiImageGeneration`、`OpenAiEmbeddings`/`VectorKnowledge`/`HttpReranker`/`withRerank`、`TextDocumentParser`/`OpenAiVisionOcr`、`OpenAiTranscription`/`OpenAiSpeechSynthesis`），零新增依赖、零库级权限；生成物存储由宿主负责，云端真实凭证联调单列。 |

### 连接页兼容约束

保留「连接已有智能体」和「在应用内运行智能体」。前者的 AI SDK、AG-UI、A2A、ACP 继续走既有后端。AI SDK 和 AG-UI 仍可调用原有的客户端工具。新增本机阅读、资料检索和搜索不会自动注册到服务端。后者使用现有 ModelBinding 组合 Ollama、OpenAI 兼容代理、Responses、Anthropic、Gemini 等。应用管理授权，不更改 ProviderProfile、预设 ID、密钥存储键或连接页面导航。远端后端保留自己的工具及能力协商。

仅用 UI 的消费者从中立消息展示来源。独立知识模块不引入网页读取、浏览器、WorkManager 或向量数据库。网页模块通过独立依赖引入 jsoup。主会话报告限于已交付的本轮来源，不能从较新的追问拼接旧报告，也不把来源或报告自动追加进模型历史。

### 可用性与原子性

- 一次保存包含阅读开关、知识范围、授权主机、后台许可和新版本。按旧版本比较后提交，过时编辑器不得覆盖后续撤销。创建任务时捕获两组授权，调度、角色筛选、审批返回、缓存与执行前复核同一轮的资格。
- 任务就绪、执行、等待、终态沿用 TaskRuntime 的持久化边界。HTTP 和文件存储无法组成跨系统原子事务。每次外发前先记录副作用边界，失去进程后禁止重放不确定工作。临时服务不可用时只报告当前工具失败，其他能力和已配置连接保留。
- 报告按 runId 和 reportMessageId 定位原回答，同一次存储写入摘要与来源。旧记录没有来源仍可读取。每轮最多保留六个网页入口，其他内容留在原任务详情。独立报告不会变成主会话的用户或助手消息。
- Maven 验收核对直接边、作用域、两个 BOM 和所有独立消费者的 Debug/Release 编译与运行类路径。宿主依赖可选桥，基础模块不能通过反向依赖绑定到某个 App。

## D、E 首版 · 每次执行只选择一个搜索方

1. `harness-web-search` 的 `SearchMode.resolve` 只接收宿主确认的能力和许可。关闭、指定外部、仅原生和自动四种策略在发出请求前得出唯一结果。限制必须由所选提供商真正执行。外部工具不能满足域名或只读索引约束时，不得将它标为可用。开启逐次审批排除原生搜索。
2. Demo 默认仍用指定的外部服务。应用内主模型和子模型分别选择。只对已列入名单的官方 API Key Responses 配置开放原生路径。兼容网关、登录订阅、Koog 与远程智能体均不从模型名推断原生能力。新的自动模式任务保存配置版本和实际路径。后台审批、恢复及工具续跑期间不重新选择另一个服务。
3. [Responses API](https://developers.openai.com/api/docs/guides/tools-web-search) 的内置调用由提供商执行。只把 `web_search_call` 作为回执映射到现有工具事件。继续对话时回传原输出项，只有 `function_call` 运行本机工具。[max_tool_calls](https://developers.openai.com/api/reference/resources/responses/methods/create) 的作用域是一次响应。跨步骤扣减本轮余额，耗尽后移除内置工具。HTTP 请求体只允许一次发送，关闭重定向和连接重试。流不完整时禁止自动续跑。
4. `harness-runtime` 负责可选的 `reserveProviderToolCalls`。每次允许原生工具的请求前收紧到任务余额，先写不可重放检查点和预留数。预留与本机工具共同占用本轮额度。收到完整响应后用 `settleProviderToolCalls` 按去重回执结算，剩余名额可立即用于本地工具。没有确认结果的失败或中断保守保留。调用数和提供商账单是两个不同指标。
5. [流式引用](https://developers.openai.com/api/reference/resources/responses/streaming-events) 转为中立 SourcePart 与本地 CitationSpan，按文本片段保存 UTF-16 位置。渲染时保留已有 Markdown 链接，仅为纯文本补充引用。原文不改写。本地跨度不作为 AI SDK 消息元数据发送给其他后端。
