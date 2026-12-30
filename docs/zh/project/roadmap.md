# 路线图

Demo 高亮当前审批。点审批标题或切换到下一项即可定位。只接入 UI 也可[按回执 ID 定位](../guides/customizing.md)。

开发版按同一轮中的具体问题区分审批通知。[查看投递标识和授权边界](../guides/personal-agent.md#effect-delivery)。

Demo 时间线区分审批中断和工具执行失败。重试在主聊天重新申请授权。[配置单个文本参数的审批展示](../guides/customizing.md)。

静默委托在原会话保留任务中心入口。重新打开汇报开关不会补发原轮次的进度和结果。恢复时缺少原始渠道或渠道记录无效的轮次仅保留在任务中心，排队中的通知也会复核原始渠道。


Demo 的能力介绍按聊天模式和当前可用工具选择示例。保留库的默认配置及用户自定义系统提示。
个人助理重试时复用匹配的模型委派，不同目标可继续并行执行。

显式后台委托可在重试时复用首次回执。Demo 在结果到达后收起单独的接单提示。

传统模式按轮次隔离审批与表单。[将回调绑定到渲染时的请求](../guides/human-in-the-loop.md)。

主会话决定绑定到展示时的工具或表单。参数或问题变化后，旧卡片不能继续批准或提交答案。

后台调查的两份报告共用四页额度，单份最多三页，超出时主聊天提示如何缩小范围。[读取配置](../guides/personal-agent.md#read-task-result)。

固定双来源的后台调查会在展示选择表单前核对两份原始结果的读取记录和当前权限。

追加调查在原报告所有页面读完后才发起审批，执行前再次检查前置条件。符合条件的选择请求直接传回主会话一次。

Demo 在核实迟到的本地回报后继续等待中的依赖任务。永久失败和授权失效仍阻止后续执行。

Demo 短对话从顶部开始，开发者可[独立配置对齐方式](../guides/customizing.md)，不改变流式跟随。

分类投递在进程退出后保留尝试次数。Demo 的聊天重试可以在通知免打扰时段独立唤醒。见[恢复测试](../develop/testing.md)。

主聊天在投递耗尽后可打开原轮次，迟到的正式回复替换本地提示。Android 恢复评测已覆盖撤权和对账凭证落盘后的二次中断。

可选的直连流结束检查在派发工具前阻断缺失结束信号的请求。

直连模型明确报告输出达到上限时，保留片段和用量，不执行该步待处理的本地工具。

可选的回执 ID 关联原始任务轮次，回执换语言或乱序不影响对应关系。

增加可选最终文本检查，工具结束但没有答复时不再误报聊天任务完成。

开发版允许宿主为每次委派选择等待方式，也可[独立使用等待组件](../guides/personal-agent.md#conversational-handoff)。

单条消息等待回复时先显示输入动效，超过四秒后显示简短提示。点按即可查看执行详情，提示不会进入模型历史。

排队追问在等待、合并执行和重开会话后分别显示。折叠的工具调用展示最新一行进度。

主聊天为同任务追问保留独立气泡，工具异常在折叠时间线可见。增加提问失败、修复、追问和重开的真机流程。

从主聊天发送的后台任务会保留原始用户气泡，独立于父级授权与结果投递。提问工具直接声明问题和选项字段，避免只支持部分 JSON Schema 的适配器得到空对象。

新增可选的只读审核策略，支持指定页面免确认和同会话多任务合并确认。

✅ **[同轮授权](../guides/personal-agent.md#run-consent)**　小米 9 和两版千问四各读取两份同站公开源码。每轮一次点击，第二次读取按授权自动通过，任务结束后清空。聊天中可查看放行次数与目标审核结论。

✅ **聊天与设置**　主聊天显示具体工具动作和同类调用次数，网页审批保留完整目标。表单整行可选，设置与连接按组排列。小米 9 检查网页批准、表单提交、深色大字号滚动和返回连接页。

✅ **目标与任务选择**　主聊天使用底部面板创建目标。汇总、核对和分阶段互斥，预选任务展示摘要和来源。高级选项默认收起，任务汇总可展开查看依赖。小米 9 检查切换模式、取消与重选、启动条件和回传。

✅ **[主聊天双来源核对](../develop/testing.md#chat-loop-eval)**　小米 9 与 5090 两版千问四在真实界面完成知识库查询、批准读取 AndroidX 公开源码、核对指定报告和独立复核。聊天保留来源并提供下一步草稿，用户可直接选择和提交澄清选项。跨年测试只推进应用时钟。源码通过测试专用 HTTPS 透传读取。

✅ **[后台自主核验](../guides/personal-agent.md#background-investigation)**　小米 9 模拟跨日，RTX 5090 两版千问四各通过 5/5 轮。无需追问即可补查两份原文，直接给出结论、向原会话澄清或申请读取工作区文件。使用合成报告与程序回传，未验证实际隔夜或线上搜索。

✅ **[无人值守恢复与澄清](../develop/testing.md#task-read-eval)**　小米 9 隔离包获准后台运行，千问四原版、SC117 各跑两条路径。四次进程退出后均在重新打开前完成汇总投递，17.34–17.42 秒后发起恢复请求。随后追问时，主模型补查两份合成报告，有结论直接回答，缺证据则提问并接收模拟选择。

✅ **[冲突核对与进程恢复](../develop/testing.md#task-read-eval)**　小米 9 强停隔离包后显式恢复后台汇总，千问四原版与 SC117 各通过 3/3 轮。两份合成报告的原任务均只执行一次，主 Agent 补查两份原文并按来源顺序指出分歧。

✅ **[主 Agent 只读补查](../guides/personal-agent.md#read-task-result)**　小米 9 连接 RTX 5090，千问四原版和 SC117 在格式修正后各通过 3/3 轮[长报告评测](../develop/testing.md#task-read-eval)。工作报告为合成数据，真实主模型每轮补查一次，准确返回摘要外的随机编号，原任务没有重跑。

**[个人助理协作](../guides/personal-agent.md)**　主会话可获知授权范围内省略的任务数、待回应数和字段截断情况。Demo [首次对话](../develop/demo-app.md#first-chat)提供模型连接引导。

✅ **[本地双模型评测](../develop/testing.md#adaptive-eval)**　同一张 RTX 5090 上，千问四原版与 SC117 各完成三轮 18 题。修复后各 54/54，覆盖个人助理、只读补查和工具选择。

✅ **[只读检索补查](../guides/personal-agent.md)**　小米 9（API 30）与 API 37 模拟器使用百炼 Qwen4-Max，验证内置指南首次无匹配、同库片段补查、计算和复核。原检索记录只证明已尝试，不充当事实。

✅ **[上游变更后重新规划](../guides/personal-agent.md#coordination)**　小米 12 Pro 和 API 37 模拟器使用百炼 Qwen4-Max 验证。上游换轮后旧汇总在推理前停止，用户确认替代项后放行新汇总。有效来源只执行一次，顺序不变。

✅ **[跨任务文件接续](../guides/personal-agent.md#workspace-recovery)**　小米 12 Pro 和 API 37 模拟器使用百炼 Qwen4-Max 实测两次进程强停。原文件引用在派发前重验，授权有效时接续，关闭并重开工作区权限后旧任务在本地停止。聊天记录损坏时禁止覆盖。

✅ **[工作区回执缺口](../guides/personal-agent.md#workspace-recovery)**　小米 12 Pro 与 API 37 模拟器在文件写入后、工具返回前强停。重开后自动比对写前指纹、完整调用和文件内容，确认唯一成果供用户引用。保留原轮次中断状态，不自动重放写入。

✅ **[工作区恢复 W1](../guides/personal-agent.md#workspace-recovery)**　小米 12 Pro 两轮和 API 37 模拟器一轮使用百炼 Qwen4-Max 实测，差旅 CSV 发布并读回后强停，原聊天显式引用接续，未重复发布。双进程竞争同一文件标签只提交一份。

✅ **[Demo 对话操作](../guides/harness.md#try-the-task-controls-in-the-demo)**　常用模式留在首层，执行方式和设备移到对话选项。回复按需显示工具次数、引用和展开图标。API 37 与百炼 Qwen4-Max、离线样例搜索验证审批、强停重试、引用和模式切换，另通过 14 项界面回归。

✅ **[主会话继续处理](../guides/personal-agent.md#run-progress)**　小米 12 Pro（API 35）、百炼 Qwen4-Max 和样例搜索实测。并行切换提问和审批保留草稿。强停后查看中断记录，回到聊天仍可重试，旧审批失效。切换到经典模式后，工具引用只随选定轮次发送，下一轮未携带。

✅ **[手机执行详情](../guides/personal-agent.md#run-progress)**　小米 12 Pro（API 35）实测百炼 Qwen4-Max，从主聊天回看原结果无需再次请求模型。内置离线图表支持点按缩放与恢复适宽。另用本地工具验证从聊天和任务历史查看上一轮计算结果，下一轮的待审批请求保持不变。

✅ **[富文本执行详情](../guides/personal-agent.md#run-progress)**　API 37 与百炼 Qwen4-Max 实测模型摘要实时显示、Markdown 排版和 Mermaid 全屏查看。可控流验证分段追加、闭合后绘图、历史重开及只读隔离。

✅ **[上下文引用](../guides/elements.md#prompt-references)**　API 37 与百炼 Qwen4-Max 验证四类来源、生成 v2 后引用 v1、任务回执带回经典对话、下一次请求不再附加引用。第二次计算结果的精确引用和七项设备回归通过。

✅ **[Agent 交互时间线](../guides/elements.md#agent-timeline)**　API 37 与百炼 Qwen4-Max 验证并行提问、样例搜索批准和拒绝、进程重开后重新审批、第二次计算精确定位、追加草稿不发送。四种明暗样式、160% 字号窄屏、重复 ID、成果回放及独立 Maven 构建通过。

✅ **预览稳定性**　API 37 复现并修复文档切换残留与 272 dp、165% 字号下的标题挤压。验证尺寸变化保留页面、模拟渲染进程退出后重试、只读历史、魔方双版本预览和模拟选择器后的实际导出。

✅ **移动端交付**　API 37 验证早期版本、临时缩略图、预览中修改、成果列表与返回原会话。模拟系统选择结果并通过 Android 存储实际回读导出文件。调整测试的输入同步后，百炼 Qwen4-Max 配合样例搜索连续两轮通过提问、批准、拒绝和中断恢复。

✅ **并行任务草稿**　API 37 与百炼 Qwen4-Max 验证回答与样例搜索审批切换、拒绝、强停后旧审批失效与重新批准。独立 UI Maven 消费方及 API 检查通过。

✅ **对话中的工具活动**　状态映射和会话隔离已通过单测。API 37 离线重放验证合并后的历史入口和两版文件预览。

✅ **[文件修订](../guides/personal-agent.md#task-files)**　百炼 Qwen4-Max 两轮完成魔方网页和计时器改动。API 37 验证原版和新版切换、计时更新、逆转复原和重置，强停后重开未新增推理。

✅ **成果使用**　API 37 离线重开百炼任务，验证聊天首屏文件入口、说明展开收起、历史页直接预览、魔方反转与重置。UI 公共 API 检查通过。

✅ **[任务成果交付](../guides/personal-agent.md#task-files)**　API 37 模拟器与百炼 Qwen4-Max 实测一次发布工具调用。主聊天可查进度、调用与 10,928 字节的网页文件。离线 WebGL 转动、逆转复原和重置通过。强停重开后文件摘要一致，无新增模型请求。

✅ **长期执行与对话呈现**　Qwen4 与模拟器已验证独立验收后限次修正、记忆隔离与撤权。隔离时钟跨年推进，不登记定时任务。资源容量与聊天展示隔离已通过单测。

✅ **分阶段目标**　API 37 与 Qwen4 验证两阶段计划、界面重开前自动复核、行动建议和模拟 HTTP 400 后的输入替换。设备测试用 35 秒压缩期限，真实隔夜和厂商省电策略仍待验证。

✅ **持续目标**　API 37 与 Qwen4 已验证无工具综合、进程退出后人工确认、前置任务换轮阻断、经典对话隔离和自由表达追问建议。跨日后台限制和其他后端仍需验证。

✅ **主会话协调**　API 37 与 Ubuntu Qwen4 已验证主模型获得两份授权结果、歧义追问只推进选中任务、替换目标后重新审批以及主动提示模拟异常且未额外请求模型。

✅ **主会话协作**　API 37 模拟器、Qwen4 与样例搜索已验证两项并行待办、原会话批准与拒绝、表单输入、杀进程后明确重启与重新审批。自动委派、隐私、计费和导航离线回归通过。

✅ **定时回执核查**　API 37 模拟器、Qwen4 与模拟接收方验收通过。进程退出后 WorkManager 核查两次并停止，模拟人工批准后只读复查一次，清理后仍能防重。两个独立 Maven 宿主验证通过。

✅ **本地恢复验收**　同一份本地投递队列支持跨进程接管。重试耗尽后，迟到的成功回执可以核销暂时性失败，无需重发。Demo 任务中心优先显示待处理请求与未读结果，对话中可直接查看进度。已用独立 JVM 验证进程退出接管，并在 API 37 模拟器上用 Qwen4 和模拟接收方验证迟到回执。

✅ **公共库与宿主分工**　规划模块负责执行归属、依赖和证据检查。Demo 决定检索改写与计算验收规则。已验证无关工具目录、API 兼容性和 Qwen4 七个场景三轮回归。下一步优先核对中断后的外部副作用、授权失效和结果投递去重。

[版本里程碑与实测结果](milestones.md) · [更新记录](changelog.md) · [选择接入方式](../getting-started/choose.md)

| 阶段 | 用户能做什么 | 验收重点 |
|---|---|---|
| 0.7.0 | 同一会话切换普通回答、后台任务和自动委派，回看工具与费用 | 审批只生效一次，原任务可追溯，关闭共享后不再外发 |
| 接下来 | 核对记忆建议的来源与冲突，清理任务数据 | 删除和撤回不被旧会话恢复，失败后不重复写入 |
| 持续验证 | 长时间调度、跨设备接续、不同模型的工具表现 | 记录厂商省电策略、调度延迟、跨端审批和真实账单差异 |
| 暂缓 | PhoneUse 实时看屏和设备操作、更多托管搜索 | 保留可选接入，纯界面与普通聊天无需设备权限 |

开发版在写入结果未确认时暂停排队追问。[恢复说明](../guides/personal-agent.md)介绍了人工确认与继续执行。跨后端工具分类仍需验证。[九项个人助理评测](../develop/testing.md#personal-eval)已在 Qwen4、Muse Glimmer 1.5 和百炼 Qwen3.6 Flash 各通过一轮，包含模拟订票回执丢失后的只读查单。

新增可选的[只读恢复执行器](../guides/personal-agent.md#read-recovery)。百炼行程评测已用它处理进程中断和断连，并验证了限流等待。生产环境的唤醒、授权和暂时故障确认仍由宿主负责。

正式 Demo 支持[联网后执行纯文本任务](../guides/personal-agent.md#connected-text)。默认关闭。等待期间不占执行名额，发出请求前复核原模型、凭据、预算和 24 小时有效期。

Demo 的[备用搜索设置](../guides/harness.md#search-fallback)支持独立密钥、逐次审批和后台授权撤销。默认关闭。现阶段按服务限制请求次数，按一次逻辑搜索预留费用。

[行程预算恢复](../develop/testing.md#goal-recovery)已在 API 36 验证两次进程终止、一次测试连接中断和一次系统重启，最后核对回执没有增加模型调用。隔离验收包在开机后复核登记，WorkManager 在前台测试继续前完成住宿费用核验。长期离线和厂商后台限制仍待验证。

[交接中断测试](../develop/testing.md#goal-recovery)在重试入队前额外终止一次进程。WorkManager 识别已有交接，核对原失败轮次后继续执行。

[并行执行与汇合](../guides/personal-agent.md#parallel-goal)已通过百炼分支故障场景。重开任务库后复用已验证结果，仅补跑获准的失败分支。个人助理套件已扩展到十项。

正式 Demo 任务中心支持 2–6 个子任务、依赖图、角色分工与同一连接的授权备用模型。[模拟器验收](../develop/testing.md#parallel-eval)覆盖进程终止、可选恢复建议、工具历史、确认补跑与撤权。

开发版新增费用自主拆解。主模型提出 2–5 项整数明细，确认续跑后可原子增加复核，宿主验算工具输入输出并汇总原始回执。已在 API 37 使用百炼验证杀进程与恢复。

[来源核验](../guides/personal-agent.md#evidence-task)已接入指南检索、一次搜索改写、网页确认和段落比对。API 37 模拟器验证审批时中断。独立主机测试使用真实 Brave 和百炼。 Qwen4 连续三轮通过八个固定材料场景，含第二页审批时重建任务库。

[可恢复工作流](../guides/personal-agent.md#goal-workflow)已将两条 Demo 流程中的规划、只读执行、回执检查与有界恢复下沉至规划模块。

开发版 Demo 已接入[目标理解](../guides/personal-agent.md#interpreted-goal)，支持选择工具、固定只读参数和依据回执验收。

开发版个人助理默认后台发送，主聊天保留可点击的任务进度和结果。运行时新增[授权复核、外部操作对账与结果投递](../guides/personal-agent.md#effect-delivery)。

已支持有界补查与单次读取修正。新步骤带有证据依赖，修订前再次核对执行编号与回执。

[排队重试](../guides/personal-agent.md#queued-retry)已验证旧唤醒无法派发后继任务。宿主还可选择按白名单刷新失效的只读步骤，并授权在相同文档集内切换到本地检索。

以下记录按工作项保留当时的版本和验证环境。


## 开发版 · 核心 Harness 对照

升级 `harness-shell` 与 `harness-sandbox-proot`（纯新增 `.api`，零新依赖与权限）：为 `AndroidShellRuntime` 与 `AlpineSandbox` 接入 `Shell.NON_INTERACTIVE_ENV`，新增 `runOrYieldCommand`（`yield_seconds` 自动转后台）、4 参数 `checkCommand`（`0..30s` 长轮询、`totalBytes` 增量游标与滚动 `droppedBytes`、20s `idleMillis` 静默提示）、默认关闭的 `allowInteractiveInput` 与受审批约束的 `send_input`（`press_enter=true`、不回显、禁用于密码与破坏性确认），并将 JVM `destroyTree()` 改为通过 `ProcessHandle.destroy()` 发送 `SIGTERM` 避免 OpenJDK 提前关管触发 `SIGPIPE (141)`（`harness-shell` **26/26**、`apiCheck`、`lintDebug` 与 `harness-sandbox-proot:lintDebug` 通过）。新增显式 5 场景 `ShellWorkloadEvalTest`（`LIVE_SHELL_EVAL=1`）：Ubuntu 开启 `Persistence Mode`、`450 W` 与 `power/control=on` 后零 `Xid 79`，**双模型在最终 `press_enter=true` 上均 5/5 通过**：Muse 1.5（`send_input` `5.086s` / `4` req / `send=1`，`34°C`）、Qwen 4（`press_enter=true` 将 `send_input` 从 `29.018s / 20 req / send=7` 降至 **`3.989s / 5 req / send=1`**）。已通过 `harness-sandbox-proot`（**5/5**）与 `tools/check-published-consumer.sh 0.7.1-local-shell-v3`。

新增显式 11 场景实时评估套件 `LiveHarnessEvalTest`（`demo/src/test/.../LiveHarnessEvalTest.kt`，`LIVE_HARNESS_EXTRA=1`），覆盖 `ModelRequestObserver.detailed`、`OpenAiResponsesBackend`、`GoalPlanDraft`、`verifyPostWriteObservation`、合并 `followUps`、`BudgetWatch` 无工具收尾、报错自恢复与拒绝不重试、`ToolStepPolicy`、重复取词、多模态 JSON 提取及 `OpenAiChatBackend.withReasoningEffort`。在 Ubuntu RTX 5090 `GpuSession` 租约下实测 `llm-qwen4-basalt`（`qwen4-35b-a3b-nvfp4`）与 `llm-muse-glimmer-15`（`muse-glimmer-15-30b`），并修复 `OpenAiChatBackend`（保留工具回放 `content`、分片拼接 `function.name`、拦截 `finish_reason == "length"` 截断、新增 `withReasoningEffort`）与 `FollowUpRecheck.kt` 提示词。Qwen 4：`LiveQwen4Test` **9/9**、`LivePersonalAgentTest` **8/8**（25 次请求、0 未知用量）、`LiveHarnessEvalTest` **9/10 → 10/11**（`coalescedFollowUpRecheck...` 升至 4 次请求重新调用 `fetch_schedule`，但仍在缺少历史工具结果的说明中提及 `T204`）。Muse 1.5：`LivePersonalAgentTest` **7/8 → 8/8**（输出 `8,557 → 5,914` tokens，`44s → 28s`）、`LiveHarnessEvalTest` **9/10 → 10/11**（`knowledgeCodewordRepeatReliability` `0/3 → 1/3`）、`LiveQwen4Test` **8/9**（重启后 6 次 SSE 复现证实默认高推理对 `"secret verification codeword"` 触发 `2,632` tokens 误拒答，**2/3** / `4,407` tokens；`reasoning_effort: "low"` 则 **3/3** / `512` tokens）。已通过 `ai-elements-core`（**130 通过 / 32 跳过 / 0 失败**）、`harness-runtime`（**158 通过 / 9 跳过 / 0 失败**）、`apiCheck` 与 `lintDebug`。

在 `A2uiConformanceTest.expressionValidationCases` 启用 `expressions.yaml` 全部 6 条 `action: validate` 用例（仅在测试内临时设为 `Locale.US` 对齐货币断言，保持生产格式化跟随系统区域，并核验错误模板运行期安全回退为原文；`ai-elements-genui` 4 份 XML **27/27**，零告警）。在 `Pixel_9` API 36（`emulator-5554`，结束后已安全关闭）实跑两阶段进程强杀恢复：`TaskProcessTest`（`prepare` **2/2** `1.009s` → `am force-stop dev.ai.elements.demo` → `recover` **2/2** `9.061s`），验证侧车 `.lock` 锁下的 `FileTaskStore` 与 `FileMemoryStore`。

已在双语 `personal-agent.md` 指南补充 `GoalPlanDraft`、`GoalPlan.replan`、`queueStatus`、`setConversationPriority`、`detectResourceWaitCycle`、`setCoalesceFollowUps`/`resumeFollowUpsCoalesced`、`verifyPostWriteObservation`、`BudgetWatch` 与 `ExecutionWindow`/`evaluateEventTriage`。在 `Pixel_9` API 36（`emulator-5554`）复跑 Demo 优先级/等待环/合并追问/写后复核开关改动：**18 通过**（`TaskAlertsTest` 1、`PersonalAutomationTest` 6、`ToolStepsFlowTest` 2、`UserProfileFlowTest` 5、`PersonalTaskA2uiTest` 1、`RunHistoryFlowTest` 3），**2 跳过**（`TaskProcessTest`，需两阶段 `processPhase=prepare`/`recover`），耗时 `69.708s`（结束后已安全关闭模拟器）。

Demo 主动助理设置新增可选 `requirePostWriteObservation` 开关（默认 `false`），在 `PersonalTaskService.kt` 的 `reviewBeforeDelivery` 中按需调用 `verifyPostWriteObservation`（`PersonalAutomation.kt`、`AutomationSettings.kt`、4 语言 `personal_automation.xml`），并在 `GoalProgress.kt` 补充 `approveAndReplanFromDraft` 示例（`AutomationWindowAndProfileReviewTest`，`:demo` 22 份 XML **41 通过 / 20 跳过 / 0 失败**，`lintDebug` 与 `assembleDebug` 通过）。

在 `harness-planning` 新增 `GoalPlanDraft` 与 `GoalDraftStep`（`GoalPlanDraft.kt`、`GoalPlanDraftTest.kt`，纯新增 `.api` 更新）：严格解析有界 JSON DAG 草案（`parseJson`），忽略模型自填的 `status`/`approved`/`evidence`/`stamp`，构造期立即校验无环，并要求显式 `approvedByHost = true` 才能通过 `approve` 与 `replanApproved` 生效。已通过 `harness-planning`（4 份 XML **15/15**）、`apiCheck`、`lintDebug` 与 `tools/check-published-consumer.sh 0.7.1-local-draft`（27 库、2 组、双 BOM、15 应用及 17 份 XML **48/48** 消费端测试，含 `PlanProgressConsumerTest`）。

在 `harness-runtime` 新增有序写后重新观察校验（`DeliveryReview.kt`：`DEFAULT_OBSERVE_CATEGORIES`、`EvidenceCheckResult`、`verifyPostWriteObservation`）与多条 `followUps` 合并单轮重检（`FollowUpRecheck.kt`：`FollowUpRecheckPlan`、`formatCoalescedFollowUps`、`planFollowUpRecheck` 以及 `TaskRuntime.setCoalesceFollowUps`、`resumeFollowUpsCoalesced`；纯新增 `.api` 更新，已在 `DemoApplication.kt` 开启）。通过 `FollowUpRecheckAndEvidenceTest`（`harness-runtime` 26 份 XML **158 通过 / 9 跳过 / 0 失败**）、`:demo`（22 份 XML **40 通过 / 20 跳过 / 0 失败**）、`apiCheck`、`lintDebug`、`:demo:assembleDebug`、`check-artifact-layers.py`（`0.7.1-local-followup`）与发布消费端 `:personal-agent`（5 份 XML **8/8**、`lintDebug` 与 R8 `assembleRelease`）。

新增阶段 F 宿主存储示例 `demo/src/main/kotlin/dev/ai/elements/demo/samples/StageFStorage.kt`（`StageFStorageSampleTest` **2/2**），并完成全仓离线 CI 等价验收：`tools/check-artifact-layers.py`（27 库、2 组、双 BOM）、`build-component-docs.py --check`（10 组 68 组件）、`check-docs.py`（98 指南页 / 27 API 模块）、`check-doc-parity.py`（48 对 EN/ZH）、`unittest`（**15/15**）、全仓 `testDebugUnitTest`（150 份 XML，**711 项：625 通过 / 86 跳过 / 0 失败**）、三个独立样例 APK、`apiCheck`、`lintDebug` 与 `:demo:assembleRelease`（`BUILD SUCCESSFUL in 3m 11s`，2258 个任务）。

Demo 任务中心进一步接入 `detectQueueWaitCycle`（`detectResourceWaitCycle`）等待环高亮与 `TaskRuntime.setConversationPriority` 普通/优先（`0`/`1`）切换（`TaskDiagnostics.kt`、`PersonalTasks.kt`、4 语言 `personal_automation.xml`、`TaskDiagnosticsTest`；`:demo` 21 份 XML **38 通过 / 20 跳过 / 0 失败**，`lintDebug` 与 `assembleDebug` 通过）。

在 `ai-elements-genui` 新增 `validatePresentationHierarchy`（`A2uiPresentationValidator.kt`，纯新增 `.api` 更新），按 `docs/catalogs/presentation/v1/catalog.json` 校验 `TaskProgress`/`TaskStep` 父子规则并接入 Demo `A2uiPlayground.kt`（`PresentationCatalogSchemaTest`，`ai-elements-genui` 4 份 XML **26/26**）。同时修复 `UiMessageStreamBackend`（v5/v6 metadata 与 v4 finish 分块）及 `AgUiBackend`（`RUN_FINISHED.usage`）在空 `usage: {}` / `usage: [{}]` 时发出伪造 `ChatEvent.Usage(0, 0)` 的问题并保留显式 `0`（`MoreProtocolsTest`，`ai-elements-core` 32 份 XML **128 通过 / 32 跳过 / 0 失败**）。已通过 `apiCheck`、`lintDebug`、`:demo`（21 份 XML **37 通过 / 20 跳过 / 0 失败**）、`:demo:assembleDebug` 与 `tools/check-published-consumer.sh 0.7.1-local-hierarchy`。

在 `ai-elements-genui` 新增 `validatePresentationComponent`（`A2uiPresentationValidator.kt`，纯新增 `.api` 更新）并接入 Demo 的 `A2uiPlayground.kt`（`PresentationCatalogSchemaTest`，`ai-elements-genui` 4 份 XML **25/25**，`:demo` 21 份 XML **37 通过 / 20 跳过 / 0 失败**，`apiCheck`、`lintDebug` 与 `:demo:assembleDebug` 通过），并通过 `tools/check-published-consumer.sh 0.7.1-local-validator`（27 个发布库、2 个 Maven 组、2 个 BOM、15 个应用 Debug/R8 Release/lint/`checkLayers` 及 **46/46** 消费端单测）。已在 `Pixel_9` API 36（`emulator-5554`）复跑 Demo 预算/窗口/资料审核与 A2UI 严格校验改动：**15 通过**（`TaskAlertsTest` 1、`PersonalAutomationTest` 6、`ToolStepsFlowTest` 2、`UserProfileFlowTest` 5、`PersonalTaskA2uiTest` 1），**1 跳过**（`PlaygroundImportTest`，需 `playgroundImport=true`），耗时 `38.551s`（结束后已安全关闭模拟器）。

在 `ai-elements-core` 新增 `ModelUsage` 与 `ModelRequestObserver.detailed(...)`（纯新增 `.api` 更新，`ai-elements-chat` 零改动，保留旧 `ModelRequestObserver(begin)` 构造器），覆盖全部 5 个直连模型后端（`OpenAiChatBackend`、`OpenAiResponsesBackend`、`AnthropicBackend`、`GeminiBackend`、`OllamaBackend`），区分缺失用量与显式 `0`、独立透出缓存/推理分项（不重复计入）、拦截被思考 token 掩盖的负 `candidatesTokenCount`、停止 Ollama 在缺字段时发出伪造的 `ChatEvent.Usage(0, 0)`（`ModelUsageObserverTest` 6/6；`ai-elements-core` 32 份 XML **127 通过 / 32 跳过 / 0 失败**，`apiCheck` 与 `lintDebug` 通过）。收紧 `ai-elements-genui` 的 `A2uiState`：同一批消息内原子拒绝重复组件 ID，将 `MAX_DEPTH` 对齐为 `50`，启用 `A2uiConformanceTest` 全部 `strictMode: true` 与 `action: validate` 用例（**25/25** 全部通过，含 3 条严格模式；`ai-elements-genui` 4 份 XML **24/24**，`apiCheck` 与 `lintDebug` 通过）。全量独立发布消费验证通过（`tools/check-published-consumer.sh 0.7.1-local-usage`，27 个发布库、2 个 Maven 组、2 个 BOM、15 个应用 Debug/R8 Release/lint/`checkLayers` 及 17 份 XML **46/46** 单测通过，含新增 `ModelRoutingConsumerTest`）。

对照 Mika 的目标证据与 OpenMinis 的父会话调度，加入[依赖检查与会话限额](../guides/personal-agent.md#verified-goal)。已在 `harness-runtime` 新增 `reviewBeforeDelivery`（`DeliveryReview.kt`）、`BudgetWatch`（`BudgetWatch.kt`：跨重启单次预警、上限受控延长与独立授权的单次收尾）、`TaskOutbox.flushClassified`（`TaskDelivery.kt`：分类有界补投与可查的 `failures()` 原因）、`diagnoseInterruptedTail`（`InterruptedTail.kt`）、只读 `TaskRuntime.queueStatus()`（`QueueStatus.kt`、`QueueBlockReason`、`QueuedTaskInfo`）、`TaskRuntime.setConversationPriority` 与 `detectResourceWaitCycle`，并在 `harness-planning` 新增 `GoalPlan.replan` 与 `GoalReplanResult`（`GoalPlan.kt`：原子演进有向无环计划，保留已验证/完好工作并拒绝 `IN_PROGRESS` 冲突）。加固 `harness-core` 的 `withHistoryCompaction`（`HistoryCompaction.kt`、`HistoryWindow.kt`：先压缩旧工具输出再选轮次，并在摘要回注后通过 `fitSummaryToWindow` 二次估算预算），为 `FileTaskStore.replaceSnapshot`、`TaskPlanStore` 与 `FileMemoryStore` 增加 `.lock` 侧车文件 `FileChannel.lock()` 协同锁（`harness-core` 81 通过 / 2 跳过 / 0 失败；`harness-runtime` 154 通过 / 9 跳过 / 0 失败；`harness-planning` 13 通过 / 0 失败；`harness-memory` 34 通过 / 1 跳过 / 0 失败；`apiCheck` 与 `lintDebug` 通过）。已在 `harness-scheduler-runtime` 新增 `ExecutionWindow`、`MissedWindowPolicy`（`SKIP`、`RUN_ONCE_COALESCE`、`EXPIRE`）、`EventSignal`、`EventTriageRule` 与 `evaluateEventTriage`（`ExecutionWindow.kt`、`ExecutionWindowTest.kt`，**10/10** 通过），并为 `TaskMonitor.kt` 补齐侧车 `.lock` 协同锁；在 `harness-runtime` 新增真实双 OS 进程 `CrossProcessFileLockTest`（**1/1** 通过，`0.573s`），并在 `GoalProgress.kt` 补充 `replanAndDeliver` 宿主组合示例。已通过独立发布消费校验（`tools/check-published-consumer.sh 0.7.1-local-window`，17 份 XML 报告 **43/43** 项通过；后续新增 `DeliveryBudgetConsumerTest` 与 `SiteBoundaryTest` 用例对缓存的 `0.7.1-local-window` 离线复跑通过：`:personal-agent` 5 份 XML **7/7**，`:sites` 2 份 XML **7/7**）。`ai-elements-genui` 新增 `PresentationCatalogSchemaTest` 核对 `docs/catalogs/presentation/v1/catalog.json` 与 `A2uiPresentationCatalog` 一致（4 份 XML **24/24**，`lintDebug` 通过）。Demo 宿主接入 `TaskOutbox.flushClassified`、`reviewBeforeDelivery`、`diagnoseInterruptedTail`、通过 `AgentRuntime.taskPolicy` 实际生效的可持久化交互式 `BudgetWatch` 延长及落盘于 `task-budgets-wrapups.json` 的零工具 `generateBudgetWrapUp` 收尾摘要（`TaskBudgetStore.kt`、`TaskBudgetStoreTest`）、基于 `ExecutionWindow`/`evaluateEventTriage` 的电量观察触发门控（`PersonalAutomation.kt`、`AutomationSettings.kt`）、与 `UserProfileStore` 并行的 `UserProfileReview` 候选审核与撤回指纹账本（`UserProfileSettings.kt`、`AutomationWindowAndProfileReviewTest.kt`）以及 `TaskRuntime.queueStatus()`（`PersonalTaskService.kt`、`TaskHistory.kt`、`TaskDiagnostics.kt`、`PersonalTasks.kt` 含双模式 `BadgedBox` / TalkBack 计数、受阻投递横幅与队列位次/阻塞卡片；`:demo:testDebugUnitTest` 21 份 XML **37 通过 / 20 跳过 / 0 失败**，`:demo:lintDebug` 与 `:demo:assembleDebug` 通过）。在最新 Demo 预算/窗口/资料审核接线之前，`Pixel_9` API 36（`emulator-5554`）已通过 `TaskAlertsTest`（1/1）、`PersonalAutomationTest`（6/6）与 `ToolStepsFlowTest`（2/2）（**9/9**，`23.498s`；新改动模拟器复跑待按需执行）。当前剩余项均为外部硬件、云端密钥或维护者决策范围：各厂商 ROM 多日省电/保活真机长跑、双实体手机漫游、云端真实凭证联调（D2 Gemini/Anthropic 原生搜索、OpenAI 托管搜索及阶段 F 付费媒体/OCR/向量服务）、暂缓的 PhoneUse 及正式发版/打标。

## 开发版 · Android 沙箱服务生命周期修复

复现并修复了在 `AlpineSandbox` 内停止或超时复合服务命令（如 `cd /workspace && python3 app.py`）导致会话 `Shell` 永久失效的问题：Android 原路径 `pkill -KILL -P $pid` 仅结束 `proot` 直接子进程（`/bin/sh`），孙进程（`python3`、`node`）继续占用管道与 TCP 端口，使 `RunningCommand` 将 `Shell` 置为 `UNCONFIRMED`。改为基于 `/proc/<pid>/stat` 的递归终止（`ProcessTree.kt`：先按叶子优先发 `SIGTERM`，以 `starttime` 与 `Z`/`X` 状态防护误杀与等待，再对存活后代及重挂载后代的晚生子进程补发 `SIGKILL`），并更新 `AlpineSandbox.description` 提示 Alpine minirootfs 未预装 `httpd` 和 `python3`。

2026-12-25 · 公开 API 与依赖零变更（`apiCheck` 通过）。`harness-shell` 与 `harness-sandbox-proot` 通过 JVM 单测与 `lintDebug`。在 `Pixel_9` API 36 模拟器（`arm64-v8a`，隔离包名 `dev.ai.elements.demo.eval`）上，`ShellBoundaryTest`（2/2，含嵌套 `trap '' TERM` 孙进程停止与超时）、`SandboxTest`（1/1）及显式启用的 `SandboxServiceEvalTest`（`-e runSandboxServiceEval true`，覆盖 `apk add python3`、18811 端口重启、`apk add nodejs` 与 18812 HTTP 服务、忽略 `SIGTERM` 的 18813 Python 服务与 18814 `run_command` 超时）全部通过（`4/4`，`20.289s`，无 `UNCONFIRMED`，端口全部 `CLOSED`，`Shell` 保持可用）；未传开关时 `SandboxServiceEvalTest` 默认跳过（`0.017s`）。`AlpineSandbox.isolated` 仍保持 `false`。

## 开发版 · 端到端沙箱建站评测

在 `Pixel_9` API 36 模拟器上通过宿主机回环内存代理（密钥不进入模拟器）接入百炼 `qwen3.8-flash`，运行显式评测 `SandboxWebsiteEvalTest`（串联 `Planning` + `FileSystem` + `Shell(AlpineSandbox)`）。基线在 `write_file` 父目录缺失重试后停在 `Agent stopped after 8 steps`；将 5 个直连后端默认 `maxSteps` 调至 `24` 后虽可提供 `18880` `HTTP 200`，但因猜数字计划 ID 与在 `run_command` 中尝试 `nohup ... &` 仍停在第 24 步（`269,326` 输入 / `14,843` 输出 token，2 次工具错误）。补齐 `FileSystem.write_file`、`Planning.instructions` 与 `Shell.instructions`（保留 `write_plan` fixture 格式）后，整条端到端链路 **通过**（`91.254s`，`14` 轮模型调用、`18` 次工具调用、`0` 工具错误、`0` 流错误、`111,545` 输入 / `7,731` 输出 token，生成 `serve.py`、`demo-site/index.html`、`demo-site/style.css` 并返回 `HTTP 200`，`shell.close()` 后端口 `CLOSED`）。

随后继续补齐 `AlpineSandbox` 的 `PYTHONUNBUFFERED=1`、`FileSystem` 原子 `fd.sync()` 写入与 `read_file` 恢复提示、`Shell` 工具与上限可执行说明、Demo 宿主级 `WORKSPACE_BRIDGE_INSTRUCTIONS`、`Planning` 的 `task_id` schema 说明与空 `updates` 提示，并将 5 个直连后端默认 `maxSteps` 调至 `40`。两轮更高难度 `qwen3.8-flash` 实测均实现 **0 工具错误 / 0 流错误** 且计划全部 `completed`：Python + SQLite `/api/todos` 增删查 + `edit_file` + `stop_command` + 同端口 `18881` 重启（`126.652s`，`23` 轮 / `27` 次调用，`252,743` 入 / `11,749` 出，退出后 `CLOSED`）；叠加 Android `WebBrowser` 的 31 工具交互计数器（`57.649s`，`24` 轮 / `23` 次调用，`166,267` 入 / `3,518` 出，`navigate` → `snapshot` → 两次 `click` → `get_text` = `2` 与 `screenshot`，退出后 `CLOSED`）。

接着修复 `Shell.runCommand` 超时丢失部分 `[stdout]`/`[stderr]` 的问题（并明确 `timeout_seconds` 参数校验报错），新增显式评测 `SandboxResilienceEvalTest`（`-e runResilienceEval true`）。在 `Pixel_9` API 36 与 `qwen3.8-flash` 上 4 项全部通过：端口冲突保留无关 `18891` 服务并切换 `18892`（`41.2s`，`10` 轮 / `9` 次调用，`0` 错误）、`/workspace` 相对路径与 2,501 行大日志尾部保留（`10.0s`，`3` 轮 / `3` 次调用，`0` 错误）、忽略 `SIGTERM` 的 `hang.py` 超时返回 `HANG_BEFORE_LOOP` + 最小修复 `broken.py`（`12.5s`，`7` 轮 / `8` 次调用，`0` 错误，`NO_HANG`）、`.env` 保护与人工拒批 `echo DELETE_SENTINEL` 且零重试（修复测试审批器与 `flowOn` 同步后 `10.1s`，`3` 轮 / `3` 次调用，`denied=1`）。`ShellBoundaryTest`（2/2）与 `SandboxTest`（1/1）`3.005s` 通过。

## 开发版 · 两阶段目标恢复

[阶段恢复](../guides/personal-agent.md#goal-progress)在三个模型上通过 7/7 次，每次两个阶段、两次模型请求。七场景整组 47/49，另两次失败均为仅靠模型筛选的简报带出了航班信息。宿主预筛选 7/7。文件审核已覆盖进程退出时的恢复，跨进程存储、多日自主运行和真实通知送达仍需独立验证。

## 开发中 · 个人助理场景

[个人助理评测](../develop/testing.md#personal-eval)覆盖跨会话资料更正与遗忘、研究中继续聊天与追问、偏好简报、宿主筛选和双任务审批隔离。增加同进程多实例确认和拒绝的并发回归。保留跨天实际使用、跨进程存储协调和长期多目标执行作为后续验收项。

## 开发中 · 真实工具与恢复评测

[评测入口](../develop/testing.md#live-journeys)覆盖搜索与计算、审批中断恢复、模拟器定时交付和主动简报。对照测试发现延迟简报可能遇到空闲连接失效。模型路由按单次执行隔离连接池，保留同次执行内复用，禁止自动重放可能已计费的请求。该调整未包含在 0.7.0 正式版。

## 0.7.0 发布候选复核

对账按两侧的类型与键分组，歧义不入账。费用预留后再次复核授权。撤回资料和遗忘笔记会清除引用旧值的待审修改。向量索引在外发和清空前核对归属。语音派单独立于键盘附件。

## Harness 优先与 PhoneUse 边界

2026-12-19 [Dive 调研](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/design/realtime-interaction.md)仅保留输入、授权及任务接续的分层约束。实时看屏和手机操作暂缓。

## ✅ Demo 接入工具计费（`FileToolSpend`）、跨账本对账与 `RunLimit` 原因保留

在 `harness-runtime` 保留具体 `RunLimit` 拒绝原因，并在 Demo 接入按次工具计费和内部只读对账函数：

- **`harness-runtime`（`ToolBilling.kt`、`ToolBillingTest.kt`）**：在 `FileToolSpend.reserve` 中显式放行 `RunLimit`，避免具体限额/重复调用/撤权原因被笼统改写为 `"Tool spend ledger unavailable."`；在 `ToolBillingTest` 中补齐 `"Duplicate"` 与 `"limit reached"` 精确断言。
- **Demo（`TaskSpendSettings.kt`、`AgentRuntime.kt`、`TaskSpendRow.kt`、4 语言 `task_spend.xml`、`ToolSpendSettingsTest.kt`）**：为 `TaskSpendSettings` 新增向后兼容的可选 `toolPerCall`、`toolTask`、`toolAccount` 字段（与 `toolLimits()` / `toolPrices()`，覆盖 `web_search` 与 `web_fetch`），独立保存至 `tool-spending/<account>.json`，在任务能力组装中通过 `FileToolSpend.wrap` 计量联网搜索与网页抓取，新增合并模型与工具记录的 `reconcileAccountUsage`，并在「任务模型预算」弹窗补充可选工具费用输入与 `ToolSpendSummary`。

2026-12-20 · 公开 API 签名与依赖零变更（`apiCheck` 通过）。`harness-runtime` 通过 136 项单测（127 通过、9 跳过、0 失败）与 `lintDebug`；`:demo` 通过 29 项单测（25 通过、4 跳过、0 失败，含 `ToolSpendSettingsTest`）、`lintDebug` 与 `assembleDebug`。双语文档通过 `check-docs.py` 与 `check-doc-parity.py`。

## ✅ 用户资料候选审核与哈希遗忘账本（`UserProfileReview`）

按 [personal-agent-plan.md](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/design/personal-agent-plan.md#personal-context) 的用户资料下一阶段规划，在 `harness-core` 落地候选审核与遗忘账本（零新增依赖、零库级权限、未引入序列化编译器插件）：

- **`harness-core`（`UserProfileReview.kt`、`UserProfileReviewTest.kt`）**：新增 `ProfileField`（复用 `UserProfile` 的单行与长度约束并提供 `valueOf`）、`ProfileAction`（`SET`/`UPDATE`/`REMOVE`）、`ProfileDecision`、`ProfileProposalStatus`、`ProfileSource`（`toString` 脱敏）、`ProfileCandidate`（展示来源、原值、拟议值、作用域与有效期，`toString` 脱敏）、`ProfileAuditEntry`、`UserProfileLedger`、`UserProfileLedgerStore`、`FileUserProfileLedgerStore`（兼容 API 24 的 `fd.sync()` + 原子重命名、`revision` 乐观并发、损坏文件失败关闭）及 `UserProfileReview`（`propose`、`confirm`、`reject`、`withdraw`、`pruneExpired`、`ledger`、`clear`）。已拒绝与已撤回值仅存按 `(scope, field)` 隔离的 SHA-256 指纹，防止旧对话自动重建资料。
- **独立发布消费（`UserProfileConsumerTest.kt`）**：新增 `profileReviewBlocksResurrectionThroughPublishedCoordinates`。
- 另核实 `MemoryReview.pruneExpired` 已实现且已接入 Demo 的 `PersonalMemory.reviewState`。

2026-12-20 · 本地 `0.6.2-local-profile-review`。`harness-core` 纯新增 API（零公开删除、零 Dokka 链接告警）。`harness-core` 通过 75 项单测（73 通过、2 跳过、0 失败）、`lintDebug` 与 `apiCheck`。隔离发布消费校验（`tools/check-published-consumer.sh 0.6.2-local-profile-review`）通过 27 个发布库、2 个 Maven 组、2 个 BOM 与全部 15 个消费应用（`checkLayers`、Debug、R8 Release、lint 及 **39/39** 消费端单测，0 失败 / 0 跳过）。双语文档通过 `check-docs.py` 与 `check-doc-parity.py`。

## ✅ 阶段 F 持久化向量索引、隔离生成物存储与 Demo 工具输出压缩接入

基于 `GOAL.md`、`design/harness-plan.md` 与 Demo 端到端接线审计，在不新增 Maven 构件、依赖及库级权限的前提下补齐三项能力：

- **`harness-core`（`ArtifactStore.kt`、`FileArtifactStoreTest.kt`）**：新增 `ArtifactHandle`、`ArtifactStore`、`GeneratedImage.saveTo` 与 `FileArtifactStore`，按 `scope-<sha256>` 隔离作用域、限制单文件与总配额、读写校验 SHA-256 并通过兼容 API 24 的 `fd.sync()` + 原子重命名落盘；每次操作均复核 `stillAuthorized`，未向 `harness-core` 引入序列化编译器插件。
- **`harness-knowledge`（`FileVectorIndex.kt`、`FileVectorIndexTest.kt`）**：新增实现 `KnowledgeProvider` 的 `FileVectorIndex`，以带版本头（`AIEV`）与尾部 SHA-256 校验的紧凑二进制格式绑定 `scopeId`、`embeddingModel` 与向量维度，支持原子持久化增量 `upsert`/`index`/`remove`/`clear`，在跨作用域、换模型、维度不符或文件篡改时失败关闭，可直接接入 `KnowledgeSearch` 与 `withRerank`。
- **Demo（`AgentsStore.kt`、`AgentRuntime.kt`、`CapabilitySettings.kt`、4 语言 `strings.xml`、`HistoryPolicyTest.kt`）**：将 `withHistoryCompaction` / `ToolOutputCompaction` 接入 Demo「设置 → 本机智能体 → 压缩较早的工具输出」（默认关闭，仅在出站请求中缩短较早的已完成工具结果并保留最近 2 次完整输出，覆盖经典对话、`AUTO` 前台及后台任务，不影响服务端 Agent 与本地历史）。
- **独立发布消费（`KnowledgeConsumerTest.kt`）**：新增 `fileVectorIndexAndArtifactStorePersistThroughPublishedCoordinates`，通过 Maven 坐标端到端验证两套存储。

2026-12-20 · 本地 `0.6.2-local-storage`。`harness-core` 与 `harness-knowledge` 均为纯新增 API（零公开删除、零新增依赖、零 Dokka 链接告警）。`harness-core` 单测 72 项通过（70 通过、2 跳过、0 失败）且 `lintDebug` 通过；`harness-knowledge` 单测 11/11 通过且 `lintDebug` 通过；`:demo` 单测 26 项通过（22 通过、4 跳过、0 失败）、`lintDebug` 与 `assembleDebug` 通过；`apiCheck` 通过。隔离发布消费校验（`tools/check-published-consumer.sh 0.6.2-local-storage`）通过 27 个发布库、2 个 Maven 组、2 个 BOM 与全部 15 个消费应用（`checkLayers`、Debug、R8 Release、lint 及 **38/38** 消费端单测，0 失败 / 0 跳过）。双语文档通过 `check-docs.py` 与 `check-doc-parity.py`。

## ✅ `FileMemoryStore` 落盘与路径边界加固及 `TaskWakeups` 零工具拦截

在不改动任何公开 API 签名与依赖的前提下，修复 `harness-memory` 与 `harness-runtime` 的两处存储与零工具安全边界：

- **`harness-memory`（`Memory.kt`、`MemoryTest.kt`）**：为 `FileMemoryStore` 新增 `resolveNote`，在直接调用 `read`/`write`/`delete` 时强制校验 `name == Memory.normalize(name)` 与 `canonicalPath` 边界（并在 `list` 中过滤越界软链接）；将 `FileMemoryStore.write` 升级为 `File.createTempFile` + `fd.sync()` + `Files.move(..., ATOMIC_MOVE, REPLACE_EXISTING)`（与 `FileMemoryLedgerStore` 对齐）；新增 `store_rejectsTraversalNonNormalizedNamesAndEscapingSymlinks`。
- **`harness-runtime`（`TaskWakeups.kt`、`TaskWakeupsTest.kt`）**：在零工具简报流中遇到 `ToolInputStart`、`ToolInputDelta`、`ToolInputAvailable` 或 `ToolApprovalRequest` 时立即失败并消耗原认领而不落盘任何简报（与 `MemoryConsolidator` 和 `HistoryCompaction` 一致）；新增 `unexpectedToolEventProducesNoBriefAndConsumesClaim`。

2026-12-20 · 本地 `0.6.2-local-durability`。公开 API 与依赖零变更（`apiCheck` 通过）。`harness-memory` 通过 27 项单测（26 通过、1 跳过、0 失败）与 `lintDebug`；`harness-runtime` 通过 136 项单测（127 通过、9 跳过、0 失败）与 `lintDebug`。隔离发布消费校验（`tools/check-published-consumer.sh 0.6.2-local-durability`）通过全部 27 个发布库、2 个 Maven 组、2 个 BOM 与 15 个消费应用（`checkLayers`、Debug、R8 Release、lint 及 37 项消费端单测，0 失败 / 0 跳过；`:memory:testDebugUnitTest` 与 `:personal-agent:testDebugUnitTest` 均对新 AAR 实跑通过）。双语文档通过 `check-docs.py`（96 个指南页、27 个 API 模块）与 `check-doc-parity.py`（47 对页面）。

## ✅ 沙箱硬链接拷贝期复核、通知停止生命周期加固与 P4 厂商界面指南

在不改动任何公开 API 签名与库依赖的前提下，完成三处聚焦加固：

- **`harness-sandbox-proot`（`AlpineSandbox.kt`、`AlpineSandboxExtractTest.kt`）**：在 `hardLinks.forEach` 拷贝前再次核验 `canonicalPath`、`isFile` 及目标非软链接，防止压缩包后续软链接条目把已入队硬链接重定向到 rootfs 之外；拒绝以 rootfs 根目录本身为目标的硬链接/文件/软链接；新增 5 项 JVM 单测覆盖正常硬链接与可执行位、相对/绝对路径逃逸、延迟软链接源/目标重定向与根目录硬链接。
- **Demo（`DemoApplication.kt`、`PersonalTaskService.kt`、`PersonalTaskPriorityTest.kt`、`PersonalTasks.kt`、`BackgroundToolDeliveryTest.kt`）**：将通知栏 `Stop` 取消改派至应用级 `taskScope`（`DemoApplication.cancelTask`），避免 `stopSelf()`/`onDestroy()` 中断进行中的取消；当 `observer != null && first == null` 时立即停止已收敛的前台服务；新增 `parseStopAction` / `shouldStopImmediately` 单测；消除 `PersonalTasks.kt` 冗余空判断告警；将 `BackgroundToolDeliveryTest` 从 `runCatching` 收紧为显式断言 `ChatBackendException`（HTTP 500）或 `ChatEvent.Error`。
- **P4 宿主厂商界面适配（`docs/guides/notifications.md`、`docs/zh/guides/notifications.md`、`design/background-interaction-and-ecosystem.md`）**：补充宿主复用脱敏 `AgentProgress.of(taskView, includeContent = false)` 接入可选厂商灵动岛/焦点通知的映射模式与安全边界（`ai-elements-notifications` 零私有 API）。

2026-12-20 · 公开 API 与依赖零变更。`harness-sandbox-proot` 通过 `AlpineSandboxExtractTest` 5/5（`0.111s`）、`lintDebug` 与 `apiCheck`；参考服务端 Python 单测通过 5/5（`0.001s`）；`:demo` 单测 25 项通过（21 通过、4 跳过、0 失败）、`lintDebug`、`assembleDebug` 与 `assembleDebugAndroidTest` 通过且编辑文件零告警。小米 12 Pro（`2201122C`，Android 15）上 `BackgroundToolDeliveryTest` 复测通过 2/2（`0.484s`；首跑暴露了此前被 `runCatching` 掩盖的 `ChatBackendException: HTTP 500: boom`）。双语文档通过 `check-docs.py`（96 个指南页、27 个 API 模块）与 `check-doc-parity.py`（47 对页面）。

## ✅ `VoiceMode` 宿主统一派单与沙箱硬链接路径校验

收口 [realtime-interaction.md](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/design/realtime-interaction.md) 登记的 `VoiceMode` 与 `ChatScreen` 派单差异，并加固 `harness-sandbox-proot` tar 硬链接解压检查：

- **`ai-elements-ui`（`VoiceMode.kt`）**：保留原 6 参数 `VoiceMode` 签名，新增 `VoiceMode(..., onSend: (String) -> Boolean, ...)` 重载与纯函数 `commitVoiceUtterance`；未提交草稿、空文本与非监听阶段不会触发提交，宿主返回 `false` 时留在 `LISTENING` 而非卡死在 `THINKING`。
- **Demo（`ChatScreen.kt`）**：将 `VoiceMode` 接入 `submitVoice`，与键盘共享任务命令、`BACKGROUND` 委派、`runtime.detach` 与 MCP App 上下文且不静默带上旧草稿附件。
- **`harness-sandbox-proot`（`AlpineSandbox.kt`）**：在 `extract(...)` 中为 tar 硬链接来源（`entry.isLink`）补齐 `canonicalPath` 防穿越校验。

2026-12-20 · 本地 `0.6.2-local-voice-route`。`ai-elements-ui` 纯新增 `VoiceMode` 重载（零公开删除、零新增依赖）。`ai-elements-ui` 单测 31/31 通过（含 `VoiceModeTest` 与 `LayeringTest`）且 `lintDebug` 通过；`harness-sandbox-proot` `lintDebug` 通过；`:demo` 单测 19 项通过（4 项在线跳过，0 失败）、`lintDebug` 与 `assembleDebug` 通过；`:apiCheck` 通过。隔离发布消费校验（`0.6.2-local-voice-route`）通过 27 个库、2 个 Maven 组、2 个 BOM 与全部 15 个消费应用。双语文档 47 对页面校验通过。

## ✅ `acf18e0` 全量等价 CI 验收

在 `acf18e0` 上完整复跑了对应 `.github/workflows/verify.yml`（`build` 任务）的离线验收门禁：

- **Python 与文档检查**：`python3 -m unittest discover -s tools -p "test_*.py"` 通过 7/7（`0.016s`），`python3 tools/build-component-docs.py --check` 通过（10 组 68 个组件），`python3 tools/check-docs.py` 通过（96 个指南页、27 个 API 模块），`python3 tools/check-doc-parity.py` 通过（47 对中英文页面）。27 个发布库的 `dokkaGeneratePublicationHtml` 均零未解析 KDoc 链接告警。
- **全仓单测与独立示例**：`./gradlew testDebugUnitTest :samples:pure-client:assembleDebug :samples:in-app-agent:assembleDebug :samples:personal-agent:assembleDebug --offline` 通过（`43s`，750 个任务；根工程 JVM 单测 590 项：519 通过、71 跳过、0 失败）。
- **API 基线、Lint 与 R8 Release**：`./gradlew apiCheck lintDebug :demo:assembleRelease --offline` 通过（`6m 2s`，2258 个任务：执行 535、缓存命中 89、最新 1634）。

离线 CI 范围外的待办项包括：外部云端提供商真实凭证联调（含 D2 Gemini/Anthropic 原生搜索）、厂商长期保活压测、Zensical 静态站打包（本机未安装 `zensical`）以及可选的 P4 宿主侧厂商灵动岛适配器。

## ✅ 任务内 A2UI 作用域交互与多任务优先级/停止通知（P2 & P3）

按[后台交互、生态联动与 Dive 基建蓝图](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/design/background-interaction-and-ecosystem.md)完成 P2 与 P3，保持 `ai-elements-genui` 零耦合 `harness-runtime`：

- **`ai-elements-genui`（`A2uiChat.kt`）**：抽出公共 `A2uiAction.displayText()`，让主会话发送与任务内追问共用同一文案格式化逻辑（优先非空 `userMessage`，否则格式化 camelCase/snake_case `name`）。
- **Demo P2（`PersonalTasks.kt`）**：抽离 `TaskScopedDetail`，使用按 `(taskId, runId)` 隔离的 `a2uiRenderer`（`A2uiPresentationCatalog`）覆盖外层主会话 A2UI 渲染器、隔离表单会话，将卡片动作严格限定为经复核的 `runtime.followUp(taskId, runId, action.displayText())`（绝不触碰主 `ChatController` 或绕过审批），并保持 `RunDetails` 历史回看只读。
- **Demo P3（`PersonalTaskService.kt`）**：新增 `prioritizeActiveTask`（仅在存在 `RUNNING` 任务时维持 `dataSync` 前台服务，按 `WAITING_APPROVAL > WAITING_INPUT > RUNNING > QUEUED` 挑选胶囊内容）、绑定精确 `(taskId, runId)` 的通知栏 `Stop` 动作，以及单收集器防重与 `latestStartId` 停止控制。

2026-12-20 · 本地 `0.6.2-local-p2-p3`。`ai-elements-genui` 纯新增 API（`ai-elements-genui.api` +1 行，零删除、零新增依赖）。`ai-elements-genui` 单测 22/22 通过且 `lintDebug` 通过；`:demo` 单测 19 项通过（4 项在线跳过，0 失败，含 `PersonalTaskPriorityTest`）、`lintDebug` 与 APK 构建通过；`:apiCheck` 通过。在只读 `Pixel_9`（API 36）模拟器上，`PersonalTaskA2uiTest` 1/1 通过（`3.235s`），验证覆盖主会话渲染器、精确 `(taskId, runId)` 追问及只读 `AgentRunProgress` 无交互按钮。隔离发布消费校验（`0.6.2-local-p2-p3`）通过 27 个库、2 个 Maven 组、2 个 BOM 与全部 15 个消费应用。双语文档 47 对页面校验通过。

## ✅ 个人助理后台任务的脱敏 Live Updates 投影

新增[后台交互、生态联动与 Dive 基建蓝图](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/design/background-interaction-and-ecosystem.md)，系统梳理任务内 A2UI 作用域绑定、Pydantic AI Harness 分层、Mika / OpenMinis / nanoMuse 吸收、沙箱审批与停止闭环、Android 16 Live Updates / 灵动岛宿主适配及 Dive 前置不变量（不提前引入 PhoneUse 模块）。已落地 P1：

- **`ai-elements-ui`（`AgentProgress.kt`）**：新增 `AgentProgress.of(task: AgentTaskView, includeContent: Boolean = false)`，默认 `includeContent = false`（省略工具名/参数、计划标题、错误正文与回复文本，保留准确阶段、步骤计数及匿名 `ProgressStyle` 分段；区分 `WAITING_APPROVAL` 与 `WAITING_INPUT`）。
- **`ai-elements-notifications`（`AgentRunNotifications.kt`）**：补充 4 语言 `ai_notif_approval_generic`，避免脱敏审批时出现尾随 `· `，并过滤空 `subText` 标签。同步更新双语 `docs/guides/notifications.md`。
- **Demo（`PersonalTaskService.kt`）**：用 `AgentProgress.of(task.asView(), includeContent = false)` 替换原手工映射，并在任务运行期间实时刷新脱敏 `ProgressStyle` 通知。

2026-12-20 · 本地 `0.6.2-local-live-updates`。`ai-elements-ui` 纯新增 API（`ai-elements-ui.api` +2 行，零删除、零新增依赖）。`ai-elements-ui` 单测 30/30 通过（0 失败，0 跳过）且 `lintDebug` 通过；`ai-elements-notifications` `lintDebug` 通过；`:demo` 单测 17 项通过（4 项在线跳过，0 失败）、`lintDebug` 与 `assembleDebug` 通过。在小米平板 6S Pro（`24018RPACC`，Android 16 / API 36）真机上，`AgentRunNotificationsTest` 4/4 通过（`0.059s`，含 Android 16 `ProgressStyle`、`shortCriticalText` 与脱敏匿名分段校验）。隔离发布消费校验（`0.6.2-local-live-updates`）通过 27 个库、2 个 Maven 组、2 个 BOM 与全部 15 个消费应用（含 R8 Release 构建）。双语文档 47 对页面校验通过。

## ✅ 记忆整理提示转义、账本落盘加固与 Dokka 清理

加固 `MemoryConsolidator.buildPrompt`，对 `<current_memory>` 与 `<turn>` 中的 `<` / `>` 按仓库统一规范转义为 `\u003c` / `\u003e` 并避免截断 UTF-16 高代理字符（与 `HistoryCompaction`、`TaskFeedback` 和 `FileBackgroundToolResults` 一致）；将 `FileMemoryLedgerStore.write` 升级为 `fd.sync()` 加 `Files.move(..., ATOMIC_MOVE, REPLACE_EXISTING)`（与 `TaskMonitor` 一致），确保遗忘指纹和轮次认领断电安全；修复 `TaskSpend.kt` 与 `MemoryConsolidator.kt` 剩余两处 Dokka 链接告警。同步复核 `ScheduledRoute` 与 `TaskMonitor` 的锁、幂等游标与取消回收，未发现缺陷。

2026-12-19 · 公开 API 签名零变化（`apiCheck` 通过）。`harness-memory` 单测 25 项通过（1 项在线跳过，0 失败）、`lintDebug` 与零告警 Dokka 生成通过（含新增 `escapesAngleBracketsInUntrustedMemoryAndTurnDelimiters`）；`harness-runtime` Dokka 生成同样零告警。分支 `feat/tool-billing-and-reconciliation` 已推送至 `origin`。

## ✅ 共存路由加固与 `AUTO` 模式后台工具投递

复核模块依赖图（`tools/check-artifact-layers.py`：27 个库、2 个 Maven 组、2 个 BOM）、`AgentHarness`、`TaskRouter.conversationBackend`、Demo 的 `ChatViewModel` / `AgentRuntime` 与 `FileBackgroundToolResults`。整体分层保持健康，纯 UI、传统应用内 Agent、无界面调度和个人助理均可独立接入。本次修复了审计发现的两处真实共存切换缺陷：

- **`harness-runtime`（`ConversationRouting.kt`）**：将 `textOnly` 收紧为要求尾部消息为 `Role.USER` 且全部片段均为 `TextPart`（防止 `BACKGROUND` 模式静默丢弃 A2UI / MCP 的 `DataPart`，或尾部为非用户消息时误重派旧请求），并在新轮次开始时自动 `detach(conversationId)` 释放残留的 `waitMillis > 0` 前台等待（不影响后台任务）；同步在 KDoc 和双语指南中说明搭配 `FileBackgroundToolResults` 时应分别包裹 `inlineBackend` 与 `routerBackend`。
- **Demo（`AgentRuntime.kt`）**：在 `frontDesk`（`AUTO` 模式的 mock 与非 mock 路径，且不让 mock `background:` 快捷指令吞掉未读结果）中接入 `withBackgroundToolResults`，确保 `INLINE` 产生的后台工具结果切到 `AUTO` 后可正常送达。

2026-12-19 · 公开 API 签名零变化（`apiCheck` 通过）。`harness-runtime` 单测 126 项通过（9 项环境跳过，0 失败）且 `lintDebug` 通过，新增 `DataPart`、尾部非用户消息及旧等待自动释放回归；`:demo` 单测 17 项通过（4 项在线跳过，0 失败）且 `lintDebug` 通过。在小米 12 Pro（`2201122C`，Android 15）真机上，`BackgroundToolDeliveryTest` 2/2 通过（`0.665s`，含新增 `frontDeskAutoModeDeliversPendingInlineBackgroundToolResults` 回环测试）。全新隔离发布消费校验（`0.6.2-local-coexistence-v2`）通过 27 个库、2 个 Maven 组、2 个 BOM 与全部 15 个独立消费应用（`checkLayers`、Debug、Release、lint 及 37 项消费端单测，0 失败 / 0 跳过）。双语文档 47 对页面校验通过。

## ✅ 个人助理示例实时模式切换

更新 [`samples/personal-agent`](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/samples/personal-agent)，在单个 `ChatController` 上接入 `TaskRouter`、`frontDesk` `AgentHarness`、**Inline** / **Background** / **Auto** `FilterChip` 切换及 `router.conversationBackend(...)`，默认保持 `INLINE` 以兼容原有流程，并在 `PersonalAgentSampleTest` 中新增 `switchingModeToBackgroundQueuesTaskImmediatelyAndKeepsInlineChatClean`。

2026-12-19 · `:samples:personal-agent` 的 Debug、androidTest 与 `lintDebug` 通过。在只读 `Pixel_9`（API 36）模拟器上，`PersonalAgentSampleTest` 通过 2/2（`BACKGROUND` → `INLINE` 为 `32.698s`，补充 `AUTO` 模式离线 `delegate_task` 委派后为 `39.336s`）。同步更新双语 `choose.md` 引导文档突出单会话共存切换入口。在小米 12 Pro（`2201122C`，Android 15）上已完成安装与启动，确认 **Inline** / **Background** / **Auto** 芯片无重叠；`am instrument` 后台拉起界面被 HyperOS 默认 `MIUIOP(10021): ignore` 拦截（未改动手机安全设置）。

## ✅ 标准 HTTP 重排客户端（`HttpReranker`）

在 `harness-knowledge` 中新增 `HttpReranker`，基于 `ProviderEndpoint` 与 `ProviderHttp` 对接标准 `/rerank` 接口（Cohere v1/v2、Jina、vLLM、LiteLLM、SiliconFlow、Qwen3-Reranker）。强制 HTTPS（仅回环地址可选明文 HTTP）、校验路径语法、拦截越界/重复索引与非有限 `relevance_score`，并剥离服务端错误正文；零新增依赖、无库级 `INTERNET` 权限。同步更新 `design/harness-architecture.md` 中阶段 F 的现状条目。

2026-12-19 · 本地 `0.6.2-local-rerank`。`harness-knowledge` 纯新增 API（零删除）。`harness-knowledge` 单测 8 项通过（0 跳过，0 失败）、`lintDebug` 与 Dokka 生成通过（已修复 `RerankProvider` KDoc 链接告警）。`apiCheck`、UI `LayeringTest` 及 `tools/check-published-consumer.sh 0.6.2-local-rerank` 已覆盖 27 个发布库、两个 Maven 组、双 BOM 与全部 15 个消费应用（`checkLayers`、Debug、含 R8 `:personal-agent` 的 Release、lint 及 36 项消费端单测通过；随后重发布 `:harness:harness-knowledge` 并通过含 `HttpReranker` 回环测试的 `KnowledgeConsumerTest` 2/2）。双语文档 47 对页面校验通过。

## ✅ 传统 Harness 与个人助理共存切换

复核模块分层、依赖导入与切换体验后，在 `harness-runtime` 新增 [`ExecutionMode`、`SendTarget`、`ExecutionMode.resolveSendTarget`、`ConversationRouting` 与 `TaskRouter.conversationBackend`](../guides/personal-agent.md#coexistence-switching)，让宿主无需复制 Demo 的 `ChatRouting.kt` 即可让同一会话在传统应用内 `AgentHarness`（`INLINE`）、后台任务派发（`BACKGROUND`）和自动路由（`AUTO`）之间实时切换。模式、`canDelegate` 与 `stillAuthorized` 按轮次求值；含 `FilePart` 附件或不可委派后端始终回落到 `CHAT`；`includeInTaskContext` 默认 `{ false }`（失败关闭）；`INLINE` 默认不注入路由工具与任务看板，除非显式开启 `includeHumanFeedbackInInline`。同步更新 `GOAL.md`、`README.md`、`README.zh-CN.md` 及双语安装表。

2026-12-19 · 本地 `0.6.2-local-coexistence`。`harness-runtime` 为纯新增 API（零删除、零新增依赖）。`harness-runtime` 单测 125 项通过（9 项环境跳过，0 失败）且 `lintDebug` 通过；`ModelRouterTest` 连续 5 次 `--rerun-tasks` 全部通过（此前两次单次偶发失败均未复现）。`:demo:compileDebugKotlin`（含 `DocsSamples.kt:coexistence-switching`）、`apiCheck`、UI `LayeringTest` 及隔离发布消费校验（`0.6.2-local-coexistence`）已覆盖 27 个发布库、两个 Maven 组、双 BOM 与全部 15 个消费应用（`checkLayers`、Debug、Release、lint 及含 `ConversationRoutingConsumerTest` 1/1 的单测全部通过；首跑中无关的 `ReviewSessionTest.assertPrivate` 遇到临时文件重命名竞态，复跑通过）。厂商保活长跑与外部云端商业 API 实测仍待后续验证。

## ✅ Ubuntu Qwen4 35B 真实多模态联调

通过 `:9079` 标准租约启动 Ubuntu RTX 5090 上的 `llm-qwen4-basalt`（`qwen4-35b-a3b-nvfp4`），经 SSH 端口转发（`127.0.0.1:18189` → `8189`）运行按需启用的 [`LiveQwen4Test`](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/demo/src/test/kotlin/dev/ai/elements/demo/LiveQwen4Test.kt)（仅在设置 `LIVE_OPENAI_BASE_URL` 与 `LIVE_OPENAI_MODEL` 时执行，离线构建自动跳过）。测试结束后已正常释放租约并保留模型热驻留。

2026-12-19 · 全部 4 项真实模型用例通过（总计 `1.902s`，0 失败）：`agentHarnessCallsKnowledgeSearchWithApprovalOverParsedDocument`（`0.258s`，`approved=1`，`sources=[https://example.com/harbor]`，准确返回 `CedarFalcon-482`）、`memoryConsolidatorExtractsGroundedSuggestionAndChargesSpendLedger`（`0.353s`，`queued=1`，`droppedUngrounded=0`，`spendEntries=1`，提取出 `"Prefers oolong tea in the morning."`）、`historySummarizerProducesCompactSummaryWithoutTools`（`0.541s`，准确概括 Kyoto / October 14 / Maya）、`openAiVisionOcrTranscribesRenderedReceiptPng`（`0.748s`，准确识别 `"ORDER 7429 | TOTAL 58 USD"` 并入库 `LocalKnowledge`）。厂商保活长跑与云端商业 API 实测仍待后续验证。

## ✅ 双实体设备 A2A 交接验收

使用隔离的 `dev.ai.elements.a2a.test` 测试包（`tools/check-a2a-handoff.py`）连接本地参考 A2A 服务（`AGENT_MODEL=demo`，`127.0.0.1:8788`），在两台实体设备间双向验证了 A2A 任务交接、离线回执保留、取消及交接后核验。未重置任何 Demo 数据，结束后已确认双端均无残留 `adb reverse` 规则。

2026-12-19 · 小米 12 Pro（`96752a7f`，`2201122C`，Android 15）↔ 小米平板 6S Pro（`c2c41d5a`，`24018RPACC`，Android 16）。双向均通过全部 7 个阶段（`begin` ×2、`offline`、`answer`、`cancel`、`verify`、`verifyCancel`）：手机 → 平板 `17s`，平板 → 手机 `12s`。厂商保活长跑以及真实模型联调（含 Ubuntu `llm-qwen4-basalt`，需提供控制面令牌或先启动该模型服务）仍待后续验证。

## ✅ 阶段 F 图像生成、文档解析与 OCR

为保持零新增 Maven 构件、零新增依赖及零库级清单权限，阶段 F 将图像生成放入 `harness-core`（`GeneratedImage`、`ImageGenerationProvider`、`OpenAiImageGeneration`，对接 `/images/generations`），将文档解析与 OCR 放入 `harness-knowledge`（`DocumentInput`、`ParsedDocument`、`DocumentParser`、`OcrProvider`、`TextDocumentParser`、`OpenAiVisionOcr`，对接零工具 `/chat/completions`）。两者均复用 `ProviderEndpoint` 和 `ProviderHttp`，保留 HTTPS 约束（仅回环地址可选明文 HTTP）、有界响应、严格 UTF-8/空字节校验与错误脱敏。`ParsedDocument.toKnowledgeDocument(url)` 可直接写入 `LocalKnowledge`、`VectorKnowledge` 或 `KnowledgeSearch`，生成物存储由宿主应用负责。

2026-12-19 · 本地 `0.6.2-local-stage-f-media`。`harness-core` 与 `harness-knowledge` 均为纯新增 API（零删除、零新增依赖、零库级权限）。`harness-core` 单测 67 项通过（2 项在线跳过，0 失败）且 `lintDebug` 通过；`harness-knowledge` 单测 7 项通过且 `lintDebug` 通过。在小米 12 Pro（`2201122C`）真机上，回环 `MediaAndDocumentFlowTest` 通过（`0.131s`），验证了 `b64_json` 解码、不安全 URL 拦截、401/500 脱敏、本地 Markdown 解析、零工具视觉 OCR 以及 OCR 结果入库检索。已更新 `KnowledgeConsumerTest` 覆盖 `TextDocumentParser`。`apiCheck`、UI `LayeringTest` 及隔离发布消费校验（`0.6.2-local-stage-f-media`）已覆盖 27 个发布库、两个 Maven 组、双 BOM 与全部 15 个消费应用（`checkLayers`、Debug、Release、lint 及含 `KnowledgeConsumerTest` 1/1 的单测全部通过）。双实体设备 A2A 交接、厂商保活及云端真实凭证联调仍待推进。

## ✅ 阶段 F 语音识别与语音合成提供商

`harness-core` 的 `ProviderHttp` 新增 `postBytes`（`ProviderBinaryResponse`）和 `postMultipart`，与 `postJson` 共用 HTTPS、禁止重定向/自动重试、协程取消、响应大小上限及错误脱敏链路。`harness-speech` 新增 `AudioClip`、`TranscriptionResult`、`SpeechToTextProvider`、`TextToSpeechProvider`、`OpenAiTranscription`（`/audio/transcriptions`）和 `OpenAiSpeechSynthesis`（`/audio/speech`），零新增依赖且库清单不声明 `INTERNET` 权限。`OpenAiTranscription` 校验音频体积、安全文件名、语言标签与提示词，要求响应含字符串 `text`；`OpenAiSpeechSynthesis` 校验格式、语速与非空音频 MIME，拒绝 HTTP 200 下误返回的 HTML/JSON。

2026-12-19 · 本地 `0.6.2-local-stage-f-speech`。`harness-core` 与 `harness-speech` 均为纯新增 API（无删除、无新增依赖）。`harness-core` 单测 66 项通过（2 项在线跳过；`ModelRouterTest.accountingFailureNeverReplaysAnAcceptedRequest` 偶发一次失败，复跑未复现）且 `lintDebug` 通过；`harness-speech` 单测 2 项通过且 `lintDebug` 通过，合并后的 Release 清单不含任何权限。在小米 12 Pro（`2201122C`）真机上，回环 `SpeechProvidersFlowTest` 通过（`0.174s`），验证了合成与转写往返、Bearer 鉴权头、multipart 上传、HTTP 200 伪造 HTML 拦截、HTTP 500 脱敏及远端明文 HTTP 拦截。`apiCheck`、UI `LayeringTest` 及 `tools/check-published-consumer.sh 0.6.2-local-stage-f-speech` 已覆盖 27 个发布库、两个 Maven 组、双 BOM 与全部 15 个独立消费应用（`checkLayers`、Debug、Release、lint 及单测全部通过）。其余阶段 F 提供商（图像生成、OCR、文档解析）及双实体设备/厂商保活验证仍待推进。

## ✅ 阶段 F 公共提供商原语与向量检索

复核阶段 C、D（`SearchHttp.kt`、`PageReader.kt`、`ModelRouter.kt`）的重复实现后，将 HTTPS 端点校验、凭据头格式、兼容 API 24 的 `Retry-After` 解析、无负载错误分类及禁止重定向/自动重试的有界 JSON HTTP 传输提取至 `harness-core`（[`ProviderSupport`](../guides/harness.md#retrieval)：`ProviderErrorKind`、`ProviderCallFailure`、`ProviderEndpoint`、`ProviderHttp`）。既有的 `harness-web-search` 与 `harness-web-fetch` 保持原有公开契约（含 `Duration?` 的 `SearchFailure` 及博查/Tavily 专属错误码）以避免不必要回归。`harness-knowledge` 新增 `EmbeddingProvider`、`RerankProvider`、`OpenAiEmbeddings`（默认 4 MiB 上限、按 `index` 排序、脱敏错误、仅回环地址可选明文 HTTP）、`VectorKnowledge`（纯 Kotlin 精确余弦相似度与作用域隔离）以及 `KnowledgeProvider.withRerank`（去重并丢弃不在原授权候选池中的片段），零新增依赖且库清单不声明 `INTERNET` 权限。

2026-12-19 · 本地 `0.6.2-local-stage-f-retrieval`。`harness-core` 与 `harness-knowledge` 均为纯新增 API（无删除、无新增依赖）。`harness-core` 单测 65 项通过（2 项在线跳过；`ModelRouterTest.noSwitchAfterPartialOutputOrDownstreamFailure` 偶发一次失败，单独重跑及全量复跑均未复现）且 `lintDebug` 通过；`harness-knowledge` 单测 5 项通过且 `lintDebug` 通过。在小米 12 Pro（`2201122C`）真机上，回环 `KnowledgeRetrievalFlowTest` 通过（`0.257s`），验证了 Bearer 鉴权头、乱序嵌入按 `index` 还原、重排改序与拦截注入文档、审批触发、`ToolCategory.SEARCH`、`SourcePart` 来源链接、401/500 脱敏错误及远端明文 HTTP 拦截。`samples/published-consumer/knowledge` 新增 `KnowledgeConsumerTest` 并接入 `tools/check-published-consumer.sh`。`apiCheck`、UI `LayeringTest` 及 `tools/check-published-consumer.sh 0.6.2-local-stage-f-retrieval` 已覆盖 27 个发布库、双 BOM 及全部 15 个消费应用（`checkLayers`、Debug、Release、lint 及含 `KnowledgeConsumerTest` 1/1 的单测全部通过）。其余阶段 F 媒体能力（图像生成、语音识别/合成、OCR、文档解析）及双实体设备/厂商保活验证仍待推进。

## ✅ 记忆整理建议与遗忘账本

`harness-memory` 新增 [`MemoryReview`](../guides/harness.md#memory-review) 与 `FileMemoryLedgerStore.scoped`，将带 `MemorySource` 来源的新增、更新、移除建议单独入队，不直接修改笔记。每条建议必须按当前账本版本显式 `confirm` 或 `reject`，并复核实时授权。已拒绝建议、已确认移除和手动删除的内容仅保存 SHA-256 `(file, 归一化文本)` 指纹，防止旧轮次自动复活且不保留已删原文。`MemoryReview.scan` 仅处理精确 `HistoryScope` 下已完成的轮次，并按轮次原子提交已处理标记与候选。

2026-12-19 · 本地 `0.6.2-local-memory-review`。仅在 `harness-memory` 纯新增 API（+202 行、无删除、无新增依赖）。`harness-memory` 单测 20 项通过（1 项在线跳过），`demo` 单测 17 项和 lint 通过，`apiCheck` 与 UI `LayeringTest` 通过。27 个发布库、双 BOM 和 15 个独立消费应用的 `checkLayers`、Debug、Release、lint 及单测全部通过。在小米 12 Pro（`2201122C`）真机上，`MemoryCenterFlowTest` 5 项全部通过（新增评审用例 7.45s，其余 4 项 12.22s）。中英双语文档 47 对页面校验通过。

## ✅ 受控预算的记忆整理提取

`harness-memory` 新增 [`MemoryConsolidator`](../guides/harness.md#memory-review)，在零工具与拒绝审批模式下提取有来源的候选。认领前检查 `canAfford`，调用模型**之前**提交 `MemoryReview.claimTurn`（崩溃或远端结果未知时不会重复计费），丢弃摘录未出现在原轮次中的幻觉候选，同时快照 `baseVersion` 与 `expiresAt`。`harness-runtime` 新增 `FileTaskSpend.canAfford`、`singleRequest` 与 `isLimit`，使单次辅助请求共享同一账户费用账本且不耦合两个模块。Demo「记忆中心 → 整理建议」提供需配置费用上限才可触发的「从当前会话提取」。

2026-12-19 · 本地 `0.6.2-local-consolidation`。`harness-memory` 与 `harness-runtime` API 基线均为纯新增、零新增依赖。`harness-memory` 单测 24 项通过（1 项在线跳过），`harness-runtime` 117 项通过（9 项环境跳过），`demo` 17 项通过，`apiCheck` 与 `lintDebug` 通过（修复 `MemoryCenter.kt` 两处 `LocalContextGetResourceValueCall` 并将账本加载与搜索防抖 `LaunchedEffect` 拆分）。27 个发布库、双 BOM 和 15 个独立消费应用的 `checkLayers`、Debug、Release、lint 及单测全部通过。在小米 12 Pro（`2201122C`）真机上，`MemoryCenterFlowTest` 6 项全部通过（含新增回环用例 `budgetedExtractionChargesSpendLedgerDropsHallucinationsAndSkipsClaimedTurns` `0.365s`），lint 修复后最终 APK 复测 2/2 通过（`12.86s`）。

## ✅ 跨轮次后台工具投递

`harness-runtime` 新增 [`FileBackgroundToolResults`](../guides/personal-agent.md#background-tool-results)，用于持久化在原轮次结束后才完成的工具结果（`COMPLETED`、`FAILED`、`CANCELLED`）。记录按账号、会话和 `grantRevision` 隔离，限制输出/错误长度与队列容量，并按 `(conversationId, originRunId, toolCallId)` 幂等去重。`bind(...)` 将未过期的待投递结果以带 XML 转义的 `DataPart.MODEL_CONTEXT` 附加到下一轮用户消息，仅在轮次无错完成且授权有效时确认送达，并擦除磁盘原文、仅保留幂等回执。Demo 已接入直连对话并在删除会话时同步清理记录。

2026-12-19 · 本地 `0.6.2-local-bg-tools`。`harness-runtime` API 纯新增、零新增依赖。`harness-runtime` 单测 120 项通过（9 项环境跳过），`demo` 17 项通过，`apiCheck`、`lintDebug` 与 UI `LayeringTest` 通过。27 个发布库、双 BOM 和 15 个独立消费应用的 `checkLayers`、Debug、Release、lint 及单测全部通过。在小米 12 Pro（`2201122C`）真机上，`BackgroundToolDeliveryTest` 回环测试通过（`0.49s`），验证了会话/配置/凭证隔离、XML 转义、HTTP 500 保留、仅投递一次及清理。

## ✅ 历史工具输出压缩与省略轮次摘要

`harness-core` 新增 [`withHistoryCompaction`](../guides/harness.md#history-compaction)，提供仅作用于出站请求的 `ToolOutputCompaction`（保护最近、进行中、临时及待审批调用，面向 AI SDK / AG-UI 等转发完整 `ToolPart` 的后端）和 `summarizeHistoryWithModel`（零工具、仅纯文本、尖括号转义、SHA-256 `HistorySummaryCache` 复用，以及在错误、撤权、工具尝试或预算停止含 `CancellationException` 子类时自动回退为普通省略提示）。

2026-12-19 · 本地 `0.6.2-local-compaction`。`harness-core` API 纯新增、零新增依赖。`harness-core` 单测 63 项通过（2 项在线跳过）且 `lintDebug` 通过。在小米 12 Pro（`2201122C`）真机上，`HistoryCompactionFlowTest` 结合 `FileTaskSpend.singleRequest` 回环验证通过（`0.29s`），覆盖零工具调用、XML 转义、缓存命中（仅记 1 笔费用）以及不改写原历史的出站压缩。

## ✅ 工具单独计费与厂商账单核对

`harness-runtime` 新增 [`FileToolSpend`](../guides/personal-agent.md#tool-billing)，独立于 Token 计费的 `FileTaskSpend` 管理按次计费工具。`wrap(...)` 在执行前原子预留 `perCallUsd`，拒绝缺少单价、撤权及 `(taskId, runId, callId)` 重放，成功结算、失败/取消保留 `UNCONFIRMED`，且不保存参数、输出、URL 或凭证。`reconcile` 与 `reconcileUsage` 以精确十进制美元跨模型与工具账本核对厂商账单并报告差异，不覆盖冲突的已对账记录。

2026-12-19 · 本地 `0.6.2-local-tool-billing`。`harness-runtime` API 纯新增、零新增依赖。`harness-runtime` 单测 123 项通过（9 项环境跳过）且 `lintDebug` 通过，`apiCheck` 与 UI `LayeringTest` 通过。27 个发布库、双 BOM 和 15 个独立消费应用的 `checkLayers`、Debug、Release、lint 及单测全部通过。在小米 12 Pro（`2201122C`）真机上，`ToolBillingFlowTest` 回环验证通过（`0.52s`），在 `TaskRuntime` 内分别计量模型与工具调用并完成双账本联合对账。阶段 F 提供商及双实体设备/厂商保活验证留作后续工作项。

## ✅ 主干整合

2026-12-18 个人助理开发分支与五组依赖更新合入主干。ACP 0.36 仅将会话更新交给历史回放，子会话引用只作展示。API 检查、单元测试、lint 和 Demo 调试包构建通过，另用本地参考服务验证了 stdio 和 WebSocket 下的审批与多轮会话。

## ✅ 按授权主动汇报

[TaskWakeups](../guides/personal-agent.md#task-wakeups) 按原会话合并状态计数，复核授权和预算后由首项任务承担一次请求。Demo 通过 WorkManager 调度并遵守静默时段。系统通知和人工决定保持独立。

2026-12-17 根工程 JVM 通过 474 项、跳过 67 项。Android 15 验证了 23 个任务场景，另以两次独立启动验证强停与恢复。回环服务确认无需用户再次发送消息即可生成简报，重启后读回简报不重复推理。

## ✅ 人工交互回传主 Agent

[交互回执](../guides/personal-agent.md#human-feedback)将异步派单、前台等待、人工作答分开。主会话实时观察，下一次模型回合可只接收状态摘要，审批和输入由原任务持有。

2026-12-17 在 Android 15 模拟器上用本地回环服务核对手动派单、自动委派、拒绝、更换凭证和关闭聊天投递时的实际请求。Demo 通过 121 项、跳过 23 项，根工程 JVM 通过 470 项、跳过 67 项。API 和分层检查通过，覆盖 27 个发布构件和 56 条消费方解析后的类路径。

## ✅ 多模式后台执行与实时回看

[执行过程页](../guides/personal-agent.md#run-progress)从执行中到结束固定同一轮。经典对话和个人助理共用发送规则，会话入口只展示状态和脱敏摘要。查看过程不会批准工具或重新发出模型请求。终态回看、任务控制与后端适配保持独立。

2026-12-17 · 本地 `0.6.2-local-progress`。主工程 JVM 466 项通过、67 项按条件跳过。API 35 模拟器完整 Demo 121 项通过、21 项跳过，纯 UI 54 项通过、3 项跳过，独立个人助理样例端到端通过。旧历史接口仍拒绝活动轮次。15 个消费应用的 Debug、Release 和 lint 全通过，32 个消费端用例通过，56 组依赖图符合预期。两个新增公开函数无新增依赖。

## ✅ 用户资料首版

[开发版用户资料](../guides/harness.md#user-profile)在本机管理称呼、语言、习惯和偏好。本人核对后分别授权普通聊天和新助理任务。任务只保存授权引用，更正和撤回后旧任务不能换用新资料。后续处理记忆整理候选与来源。

2026-12-17 · 本地 0.6.2-SNAPSHOT。保留 0.6.1 全部 4,986 项声明，用户资料里程碑仅在 `harness-core` 新增 API。验证 27 个库、两个 BOM、56 组类路径，15 个独立应用的 Debug、Release 和 lint 通过。31 个消费端用例全部通过，包含无需人格、任务或界面的用户资料接入。Android 专项 24 项通过。Android 15 完整 Demo 测试共 141 项，120 通过、21 项按条件跳过、零失败。新增的 5 项用户资料测试全部执行，回环服务器核对字段投递与撤回。本机 Qwen3 4B 验证合成称呼与独立人格，未使用云端凭证。

## ✅ 0.6.1 · 产品接入

2026-12-15 [正式发布](https://github.com/JuneLeGency/ai-elements-kotlin/releases/tag/v0.6.1)。已从 Maven Central 取得全部 29 个 POM，15 个独立消费应用通过 Debug、Release 和 lint，核对 56 组类路径，33 个独立消费用例通过。云端 Android 15 的 10 个模块共 190 项通过、26 项跳过。发布工作流在等待 Central 同步时超时，原部署随后成功，GitHub 附件由同一标签独立构建并回下载校验。APK 签名与 GitHub 0.6.0 不同，不能直接覆盖。

[0.6.1 安装指南](../getting-started/installation.md)列出两个 BOM 和可选依赖。各产品可独立升级，请先核对[审批、记忆及 Shell 的变化](changelog.md)。后续继续推进用户资料和受控记忆整理。

0.6.1 发布检查发现 Linux 父进程退出后子进程仍持有管道，新增父进程等待子进程的回归用例。补测还复现了请求停止后管道读取被中断的问题。修复后的 16 个 Shell 用例在 10 个全新 Ubuntu 与 Temurin 21 容器中全部通过，原有 5 项另连续通过 35 轮。API 36 模拟器的 6 项专项测试通过，包括使用原校验值的真实 Alpine 安装。整组进程回收仍未验证。

## ✅ 执行归属与动态授权

两个独立消费者复现了撤权后事件仍交付、工具结果仍写入任务的问题。另复现同一调度窗口更换执行者后可取到原回报。开发版在交付和后续直连请求前复核原授权，调度重试必须匹配原执行者。见[接入说明](../guides/personal-agent.md#delivery-check)和[责任矩阵](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/design/execution-boundaries.md)。

[Shell](../guides/harness.md#bounded-shell-output) 在前后台每流 32 MiB 压测中，每流保留高水位为 64 KiB。PRoot 默认请求审批。独立 UID、禁网、只读文件系统和进程组回收仍未验证。用量不完整时保留支出预留。

2026-12-14 本地候选 `0.6.1-local-boundaries` 通过 27 个库、两个 BOM、15 个消费应用的 Debug、Release 与 lint、56 组实际依赖和 30 个消费端测试，其中新宿主 10 个。主工程通过 `apiCheck`、`LayeringTest`、单测与 lint。API 36 arm64 模拟器通过所选 48 个测试，另通过真实 Alpine 冒烟。实体设备、厂商账单和操作系统级进程隔离单列。

## ✅ 多附件核验与分组人工确认

[巡检示例](../guides/personal-agent.md#inspection-review)只使用公开 API 和合成数据。Central 0.6.0 主流程通过 13 个 JVM 用例。`0.6.1-local-identity` 另通过 3 个本地回环测试，核对模型实际收到的单张 PNG、非敏感检查点、支出预留与撤权。两个版本都通过 Debug、Release、lint、实际依赖与 API 36 模拟器交互验证。

页面重建保留原请求。另在临时模拟器中停止并重启 Central 版示例进程。已核验的 B、已确认的设备组及补读次数保持不变，手动恢复后只询问日期。随后拒绝独立的写入审批，没有提交。示例应用没有网络权限。真实 OCR、业务提示词、下游数据和生产加密事务均未接入。无需新增库接口。

## ✅ Personal Agent · 人格档案与 0.6.1 评估

[助理人格](../guides/harness.md#assistant-identity)将档案编辑、应用版本和接收方绑定分开。主助理与每个子智能体独立选择指令。已派任务固定原版本。升级提示与发布前检查见 [0.6.1 候选说明](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/design/release-0.6.1.md)。

- 437 项离线 JVM 测试和一项本地模型联调通过。65 项按环境跳过。Ollama 0.15.2 上同一 `qwen3:4b` 根据两份独立人格分别回答指定名称，未使用付费服务。
- API 36 模拟器通过全部 36 项回归。覆盖档案保存与应用、两个模型绑定、记忆隔离、主子角色、任务重建后固定原版、拒绝写入审批以及撤销后阻止下一次请求。
- API、lint 和三项分层检查通过，保留 0.6.0 全部 4,785 条 JVM 声明。隔离版本 `0.6.1-local-identity` 核对 27 个库、两个 BOM 和 44 组真实类路径。12 个应用通过 Debug、Release 和 lint，含 6 个 R8 构建。独立人格应用仅需 `harness-core` 和其传递依赖。

- 本地 R8 Release APK 已从同签名的本地 0.6.0 覆盖安装并成功启动。GitHub 0.6.0 的签名不同。正式版本号、发布标签与 Central 发布仍待维护者确认。

下一项是有来源、可更正、可撤销的用户资料。自动记忆整理仍在计划内。

## ✅ Personal Agent · 记忆归属与导入

人格、用户资料、分层记忆、记忆中心和自动整理已纳入[总目标](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/GOAL.md)。首版[记忆中心](../guides/harness.md#memory-center)按连接、端点、模型和凭证代次隔离。旧版共享聊天笔记由用户逐条预览、确认复制。不覆盖目标，不移动原件。新助理任务可单独授权只读主笔记。

- 431 项离线 JVM 测试和 1 项本机模型联调通过，64 项按环境跳过。同一个本机 Ollama 0.15.2 上的 `qwen3:4b` 为两个模拟账号返回了各自的测试偏好。没有调用付费服务。
- API 36 模拟器通过 31 项回归，覆盖子智能体隔离、切换凭证、任务重建、审批撤销及本地导入、查找、编辑、删除。专项测试曾发现暂停后继续发送旧提示的问题，已在原生直连请求边界加入复核并验证不会发出第二次请求。
- API、lint 和三项分层检查通过，保留 0.6.0 的 4,785 条 JVM 声明。`0.6.1-local-notebooks` 验证了 27 个库、两个 BOM 和 40 组类路径。11 个应用通过 Debug、Release 和 lint，包含 6 个 R8 构建。新增的独立记忆应用无需 Compose、任务运行时或调度器。

## ✅ E2 · 跨请求后台读取

[慢读取时继续推理](../guides/personal-agent.md#background-reads)按配置单独授权。最多额外请求模型一次，允许启动另一个独立读取。提前回答、写入和重复调用均忽略。真实结果按调用顺序回传并保存。取消会同时停止工具和在途请求。

- 428 项离线 JVM 测试通过，覆盖五种提供商格式、提前回答的费用、余额不足、取消和无重复执行的恢复。API、lint 通过，保留 0.6.0 全部 4,785 条 JVM 声明。
- Ollama 0.15.2 与 `qwen3:4b` 通过 9 项本机联调，包含实际计算尚未返回时启动下一次推理。Chat Completions 初次超过 120 秒，在相同提示和限时下单独复测通过。另有 55 项按环境跳过。Gemini 使用回放，未调用付费服务。
- 隔离版本 `0.6.1-local-background` 核对 27 个库的 POM、两个 BOM 和 36 组实际类路径。10 个应用均通过 Debug、Release 和 lint，包含 6 个 R8 构建。独立应用让第一个读取等待模型安排第二个读取，验证最终请求包含两条真实结果且没有临时提示。
- API 36 模拟器通过全部 27 项 Android 测试。首次运行因模拟器图形进程退出而中断，重建软件渲染模拟器后整组通过。
- [角色与记忆盘点](../guides/harness.md#role-and-memory)核实系统提示词、子智能体指令范围、批准后的任务笔记持久化、同会话不同任务隔离及等待审批时撤销授权。工具循环中的记忆写入和删除已要求审批。盘点时发现的共享笔记问题由后续记忆归属阶段处理。

## ✅ E2 · 并行读取与工具步骤检查点

[并行读取与步骤恢复](../guides/personal-agent.md#tool-steps)默认关闭。启用后，同一模型步骤中相邻的独立读取可同时执行。手动重启时，可从连续完成的只读步骤恢复提供商原生请求。历史工具事件仍归属原轮次。

- 420 项离线 JVM 测试和 8 项 Ollama 0.15.2 本机 `qwen3:4b` 联调通过，另有 55 项按环境跳过。四项工具联调覆盖原生、Chat Completions、Responses 和 Anthropic 兼容接口。Chat Completions 首次在 120 秒超时，缩短测试提示后约 107 秒通过。五种直连接口均用回放核对恢复前后请求，包含 Gemini。
- 11 项故障及生命周期测试覆盖并发结果顺序、断线、写入失败、账号与摘要校验、取消、授权撤销、审批、重复标识、预算不足及原费用预留。通过重新加载请求在途时的任务存档，验证手动重启前不会外发。
- API 36 模拟器通过 23 项。两次计算后遇到模拟 503，手动重启后新轮次工具调用数为零，能直接跳回原轮次查看工具记录。最终 APK 再次通过该专项。
- API、lint 和三项分层检查通过，保留 0.6.0 的全部 4,785 条 JVM 声明。隔离版本 `0.6.1-local-steps` 核对 27 个库的 POM、两个 BOM 及 36 组类路径。10 个应用均通过 Debug、Release 和 lint，含 6 个 R8 构建。独立消费者在只有一次工具额度的情况下完成断线接续。

## ✅ E2 · 任务模型费用

[任务模型预算](../guides/personal-agent.md#task-spend)默认关闭。宿主按模型提供十进制美元单价和单次预留金额。`FileTaskSpend` 在请求前检查账号和任务上限，按实际选中的模型、任务及执行轮次归属用量。缺少完整用量时保留预留额。首版支持单进程下的固定单价估算，工具费用和服务端账单上限单列。

- JVM 通过 412 项，包含 4 项本地模型联调，另有 55 项按环境跳过。Ollama 0.15.2 搭配 `qwen3:4b` 通过原生、Chat Completions 和 Responses 接口返回完整用量。其 Anthropic 兼容接口将输入量报为零，验证了停止并保留预留。Gemini 使用本地模拟响应。未调用付费服务。
- API 36 模拟器通过 22 项，覆盖编辑费率、拦截超预算追问、回看首轮估算和更换密钥。JVM 单测另覆盖审批前后分次结算、并发争用、取消、损坏账本、缺价和授权回退。
- API、lint 和三项分层检查通过，保留 0.6.0 的全部 4,785 条 JVM 声明。隔离版本 `0.6.1-local-spend` 覆盖 27 个库、两个 BOM 和 36 组解析类路径。10 个应用通过 Debug、Release 和 lint，包含 6 个 R8 构建。独立消费者在首个请求结算后，能拦截共享账号额度的另一会话。

## ✅ E2 · 模型路由与受控回退

[ModelRouter](../guides/harness.md#model-routing) 在同一授权配置内选择能力匹配的模型。仅在首个请求被明确拒绝时，按授权最多切换一次。Demo 为新任务单独绑定授权。取消阻塞的 HTTP 读取后，执行名额可继续供排队任务使用。

- JVM 通过 400 项，55 项按环境跳过。五种模型 API 格式均通过本机模拟端点验证，覆盖重定向、断线、等待提示、审批、下游错误、部分输出、预算与实际执行次数。
- API 36 模拟器通过 21 项，包含排队期间更改授权、更换密钥，以及客户端在模拟 503 后切到已批准的备用模型。未调用付费模型。
- API、lint 通过，保留 0.6.0 的全部 4,785 条 JVM 声明。隔离版本 `0.6.1-local-routing` 覆盖 27 个库、两个 BOM、36 组类路径和 10 个应用。独立消费测试验证了撤销授权后不会读取凭证。

## ✅ E2 · 逐轮只读执行历史

从原任务报告、通知或执行记录[回看指定轮次](../guides/personal-agent.md#run-history)。Demo 核对会话、任务和轮次。回执缺失或归属不明时不替换成新结果。未成功的本地轮次可以查看已保存且能确认归属的部分结果，不能作为成功报告或历史检索结果。

- JVM 通过 385 项，按环境跳过 55 项。API、lint 和 3 项分层检查通过，保留 0.6.0 的 4,785 条公开声明。
- 只读 API 36 模拟器通过 11 项 Demo 和 9 项 UI 测试。追问后仍能展开第一轮计算工具并查看原结果，新轮次未读和待审批状态不变。能在本地查看内嵌截图，远程文件加载器未被调用。
- 隔离版本 `0.6.1-local-runs` 验证 27 个库、两个 BOM、36 组类路径及 10 个消费应用，包含 UI 和任务运行时的独立接入。

## ✅ E2 · 授权范围内的历史检索

[历史检索](../guides/harness.md#conversation-search)支持在窗口裁剪后找回已完成的对话片段，先按账号、会话和任务隔离，再排序。Demo 的前台归属标记只保存在本地，新任务的授权在派单时固定。关闭再开启不会恢复旧授权。

- JVM 通过 379 项，按环境跳过 55 项。API、lint 和 3 项 UI 分层检查通过，保留 0.6.0 全部 4,785 条公开声明。
- 只读 API 36 模拟器通过 16 项测试。扩充模型配置切换场景后，3 项历史专项测试再次通过，覆盖凭证替换、退出账号、会话隔离和审批期间撤销。隔离版本 `0.6.1-local-recall` 验证 27 个库、两个 BOM、36 组类路径与 10 个应用。额外的独立客户端直接运行包内工具，验证混合账号和任务记录不会串用。

## ✅ E2 · 模型历史窗口

[模型历史窗口](../guides/harness.md#history-window)支持按消息条数或宿主估算的 token 数选择完整轮次，Demo 默认关闭。保留首轮、当前输入、待审批操作与固定轮次。恢复追问时不会带回已隔离的失败指令，也不会重置累计用量。

- JVM 通过 369 项，包含 3 项 UI 分层测试，55 项按环境跳过。五种应用内模型格式使用本机模拟端点验证。API 和 lint 通过，保留 0.6.0 的全部 4,785 条 JVM 声明。
- 只读 API 36 模拟器通过 13 项测试，覆盖设置持久化、工具发现、循环检测及任务授权。隔离版本 `0.6.1-local-history` 验证了 27 个库、两个 BOM、36 组类路径和 10 个消费应用。使用打包后 AAR 的独立客户端从 20,001 条消息中选出 25 条，原始记录保持完整。

单轮内部压缩与自动摘要另行评估。

## ✅ E2 · 按需工具发现

开发分支支持[本地工具发现](../guides/harness.md#tool-search)。首次请求省去延迟加载的工具定义，后续请求携带匹配项，新轮次恢复初始工具列表。本机模拟端点覆盖 OpenAI Chat Completions、OpenAI Responses、Anthropic Messages、Gemini 和 Ollama。验证了不可见工具、审批、任务预算和发现后撤销授权。

JVM 通过 356 项，55 项按环境跳过。API、lint 和 API 36 模拟器 5 项测试通过。隔离版本 `0.6.1-local-discovery` 验证了 27 个库、两个 BOM、36 组类路径及 10 个应用。

## ✅ E2 · 重复工具调用

开发分支增加可选的[调用循环检测](../guides/harness.md#tool-loop-detection)。只统计通过审批并实际执行的本地工具，保留最后一次工具事件。命中时任务记为 `TOOL_LIMIT`。本机 Ollama 模拟服务实收三次请求，循环失败后队列中的下一条任务正常执行。

JVM 通过 351 项，包含 8 项循环检测和 3 项 UI 分层测试，55 项按环境跳过。API、lint 通过。API 36 模拟器 4 项测试覆盖结果落盘、追问及授权撤销。隔离版本 `0.6.1-local-loops` 验证了 27 个库、两个 BOM、36 组类路径与 10 个消费工程。

## ✅ 0.6.0 搜索与调度公共能力补充

0.5.0 已公开 `SecretStore`、工具审批、协程取消与独立调度启动历史。0.6.0 初版候选已有外部搜索、审批与次数限制、请求前 AUTO 选路和任务来源链接。设置页、密钥选择和后台单独授权由宿主实现，Demo 提供范例。

本轮新增来源时间、明确引用证据、公开失败类型、可选调用观察、宿主域名限制、博查适配和独立调度回执。语言、地区、时间窗口、安全搜索及深度的语义和支持度仍需逐项核实，后续再统一。费用、资料时效和可信站点清单由应用决定。

本轮验收结果

- API 和 lint 通过。上一候选的 4,682 条 JVM 声明全部保留，使用旧 AAR 编译的 Java 消费者直接换用新 AAR 运行通过。离线测试通过 342 项，含 3 项 UI 分层测试，另有 55 项按环境跳过。
- 单独实测无需密钥的 Wikipedia 和 DuckDuckGo，均通过。博查及付费服务使用脱敏样例和模拟响应。本机模拟服务返回 HTTP 503 并提示立即重试，实测仍只收到一次请求。
- 只读 API 36 模拟器通过 10 项 Demo、6 项任务 UI、2 项执行历史与 4 项独立 WorkManager 消费测试。隔离 Maven 验收覆盖 27 个库、两个 BOM、36 组类路径和 10 个应用，含外部搜索单测。

2026 年 12 月 14 日（上海时间），[v0.6.0](https://github.com/JuneLeGency/ai-elements-kotlin/releases/tag/v0.6.0) 从 `c9c2357` 发布。下载依赖遇到 HTTP 429 后重试，[发布流程](https://github.com/JuneLeGency/ai-elements-kotlin/actions/runs/49133750335)通过，[文档站](https://github.com/JuneLeGency/ai-elements-kotlin/actions/runs/49133750291)部署成功。正式 APK 的 SHA-256 与发布记录一致，Android 签名校验通过，版本码为 9。

直接从 [Maven Central](https://repo.maven.apache.org/maven2/io/github/junelegency/ai-elements-bom/0.6.0/) 核验 27 个 AAR 和包含两个 BOM 的 29 份 POM。56 个文件均与校验值匹配且有独立签名文件。禁用 Gradle 构建缓存后，原标签消费工程通过 36 组类路径验证、搜索单测、独立调度与个人助理构建和组合工程编译。

## ✅ 0.6.0 本地验收 (`c3bdaf1`)

以一次可复核的研究任务为交付范围。修复离线模型给实际检索结果添加示例链接的问题，提供可选工具文本限额。验收要求包括无密钥入口、来源准确性、升级与授权隔离、实机或模拟器回归、Maven 消费、APK 与文档校验。下一阶段优先 E2 循环检测、工具发现和上下文治理。D2 与 F 保留。模型内置搜索暂缓，已有 Responses 适配保持可选，托管服务线上实测不作为本次发布的前置条件。

本地版本 `0.6.0` 已验证，发布状态以 [GitHub Releases](https://github.com/JuneLeGency/ai-elements-kotlin/releases) 和 [Maven Central](https://central.sonatype.com/artifact/io.github.junelegency/ai-elements-bom) 为准。

- API、lint、R8 及版本检查通过。334 项 JVM 测试通过，54 项按环境跳过。对照 0.5.0 的 24 份 API 基线，未发现已移除的 JVM 签名。
- 只读 API 36 模拟器从同签名的 0.5.0 覆盖升级到 0.6.0，版本码 8 → 9，首次安装时间一致，冷启动成功。CI 的签名可能不同。另用测试包通过 15 项 Demo 与 6 项 UI 测试以及进程恢复两阶段。AI SDK、AG-UI、A2A、ACP 均通过设置页连接本机脚本服务。
- 隔离 Maven 仓库包含 27 个库、两个 BOM。九个最小消费工程和一个组合工程通过 Debug、Release 和 lint，36 组类路径验证通过。对比本地七个测试密钥原值，源码、候选 APK 和 139 个 Maven 文件均无匹配。

## 开发中 · 可配置能力与异步执行

[第四轮设计](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/design/harness-architecture.md)与[实施计划](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/design/harness-plan.md)延续 Personal Agent 的审批、恢复和交付。先用[联网搜索](../guides/harness.md#web-search)验证独立接入和可撤销的任务授权，网页读取、知识检索、模型原生工具和长期任务治理分阶段推进。研究模块按 0.6.0 验收。

**第四轮 A–F 总范围持续有效。** A 外部搜索、B 授权与异步已落地。C [网页原文与本地知识](../guides/harness.md#research-tools)已完成本轮本地验收。D 模型原生协商和 E 长任务治理已开始首批实施，F 多媒体与检索提供商仍在总范围内。前三轮 Personal Agent 的六条工作流作为跨阶段回归要求保留。阶段验收不代表完成总目标。

- 新增两个独立 AAR。隔离版本 `0.6.0-local-research` 核对 27 个库、两个组、两个 BOM 的直接依赖及作用域。9 个最小消费工程的 Debug、Release 各自检查编译和运行依赖，共 36 组。jsoup 只出现在网页读取工程的运行依赖中。
- 新能力默认关闭。修改阅读权限要重新授权独立任务。已保存的连接、模型配置和原有订阅不迁移。旧报告仍可读取，新的报告按运行编号保留来源。

- 本轮 API、lint 和 JVM 回归共 333 项通过、30 项环境跳过、0 失败。脚本模型的独立任务经审批读取已发布的指南，检索本地资料，重读落盘来源并验证跨轮总预算。Gemini 通过官方接口实测。另行用本地 Qwen3 4B 通过 Ollama 原生、OpenAI Chat 和 Responses 兼容接口、Anthropic Messages 兼容接口。Chat 首次与构建并行时超时，保持原有断言和时间限制，单独重跑通过。
- 只读 API 36 模拟器上，14 项 Demo 和 6 项 UI 测试通过。AI SDK、AG-UI、A2A、ACP 均从设置页连接本机 Pydantic AI 离线参考服务。验证连接预设和已选模型保持不变、设置冲突、撤销授权、来源归属与报告入口。进程恢复第一次准备阶段发生启动 ANR，独立复测准备、恢复两步均通过。未据此推断特定 CLIProxyAPI 部署、OpenAI 或 Anthropic 云端可用性。

**2026-12-13 D、E 首批实现**。[Responses 原生搜索](../guides/harness.md#hosted-search)保留原有外部搜索默认值，自动选择只发生在请求前。任务运行时先落盘预留额度，成功后按实际回执结算。内置工具回执和 URL 引用沿用中立工具及来源展示。

- Pydantic AI 和 Vercel SDK 录制事件通过回放。另测引用位置、503、断流、撤销、一次性请求和混合工具续跑预算。暂未直接调用 OpenAI 托管搜索。Gemini、Anthropic 原生搜索、单轮内部压缩和托管工具费用跟踪仍在后续计划。
- 独立实测 Exa、You.com、SearchApi.io 的 DuckDuckGo 网页搜索、Firecrawl v2 和 Keenable v1，均通过。Keenable 公共接口首次提示缺少应用名称，补上官方规定的标识后也通过了。测试密钥不打包进应用。

- 最终全仓 JVM 回归 331 项通过、54 项按环境跳过、0 失败，另行运行上面的真实搜索。API、lint、27 个库与两个 BOM 的发布描述、36 组消费类路径通过。混合预算测试在两次总额度中先消耗一次原生搜索，再执行本地计算，最后的请求不再提供搜索。完整回执即时释放未使用的预留。
- API 36 只读模拟器首次并行构建时启动超时。修复配置页生命周期订阅后重新运行，15 项 Demo 和 6 项独立 UI 测试通过。AI SDK、AG-UI、A2A、ACP 均从设置页连通本机 Pydantic AI 参考服务。进程恢复准备与核对两步通过。

**2026-12-13 搜索扩展**。新增 DuckDuckGo 即时答案、维基百科、Exa、You.com、SearchApi.io 和自建 SearXNG。Demo 支持每轮次数和单次结果上限。SearchApi.io 的八个网页引擎共用一份密钥。首次模拟器在构建期间启动超时，重新启动测试后五项配置及授权流程通过。

- 直接访问 DuckDuckGo 即时答案和维基百科时，Kotlin 客户端的两项实测通过。即时答案仅提供主题和定义。
- 临时 SearXNG 官方容器的 GitHub 引擎返回 30 条网页结果。独立的 DuckDuckGo 网页请求被上游拒绝。两次响应均为 HTTP 200，客户端用录制样本区分上游错误和空结果。未部署长期实例，也未连接用户的 HTTPS 实例。
- 首轮 Exa、You.com 和 SearchApi.io 使用离线映射，后续已单独实测，见上文。独立 Maven 消费工程通过公开接口编译。详见[模块说明](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/harness/harness-web-search/README.md)。

**2026-12-13 首轮验证**。Demo 支持离线索引、Brave LLM Context 和 Tavily，每家服务可保存一份密钥。搜索默认关闭，助手与研究员的独立任务需另行授权。运行时可在审批返回后阻止已撤销的工具调用。

- API、lint 和 299 项 JVM 测试通过，含 64 项运行时、3 项 UI 分层检查。全仓运行时有 42 项按环境跳过。随后分别实测 Brave LLM Context 和 Tavily Search，两项均通过。使用 “Kotlin” 查询时，两家服务均返回 1 至 2 条结果，且至少一条包含非空标题和摘要。
- 隔离候选版本 `0.6.0-local-search` 的 25 个库和两个 BOM 通过发布描述检查。7 组最小消费依赖图与组合工程通过，搜索只引入 chat、core、harness-core 和 harness-web-search。双语站点和 25 个 API 模块已在本地构建。

在专用 API 36 只读模拟器复测 23 项 Demo 用例和跨进程恢复的准备、核对两阶段，全部通过。覆盖密钥管理、服务切换、审批撤销、任务路由、交付和本地 Pydantic AI 离线参考服务的 A2A 接续。首轮发现设置更新先于存储可见的问题，修复后重新执行整组。双实体设备与厂商长期保活仍待单独验证。

## 已发布与历史验证

0.5.0 包含[后台自测和定时任务引导](../develop/demo-app.md#try-background-work)。发布流程将独立调度消费工程纳入设备测试。

[后台运行检查](../getting-started/installation.md#background-guide)支持按机型引导、从设置返回刷新和本机自测。小米 17 Pro Max（HyperOS 4）、小米 12 Pro、平板 6S Pro（HyperOS 3）已核对自启动、应用用电及系统设置入口的解析结果。不同厂商的实际通知和进程恢复仍需逐机验证。

[定时任务独立 BOM](../getting-started/installation.md#background-work) 覆盖普通调度库及两个可选 Agent 调度库。独立示例只解析到本项目的 `ai-elements-scheduler`。API 35 模拟器通过单次、加急、周期去重和取消测试。原进程退出后，系统约 53 秒后在新进程中启动三个延时 30 秒的任务。不同设备的省电策略和实际延迟需分别验证。

组件样式沿用按需接入的分层约定。应用可以[切换整页风格或单独调整某个组件](../guides/element-styles.md)。[前端交互对照表](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/design/ai-elements-frontend-parity.md)逐项核对 21 种模式。0.5.0 新增[任务队列和执行轨迹](../components/agent-structure.md#agent-work-queue)以及[代码审阅示例](../components/content.md#code-review)。

在专用 API 35 模拟器上，68 个场景分别切换四种风格与明暗主题，共检查 544 组布局。另行验证草稿、审批、筛选、重建、大字号和 TalkBack 焦点。布局检查不替代逐项交互测试。[设计参考与验收范围](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/design/material-element-styles.md)

[接入指南](../getting-started/choose.md)区分聊天界面、应用内 Agent 和个人助理。0.5.0 已覆盖这三种接入方式和独立调度。中英文站点构建时检查语言菜单、站点地图、搜索索引和页面资源。

小米 17 Pro Max（API 37）上使用隔离包验证了独立离线示例、18 项任务与自动化用例、两项 A2A 用例，以及 PDF 翻页和失败重试。A2A 使用本地参考服务和脚本模型，在一部手机上核对任务上下文、审批、完成状态和重复接续。API 35 模拟器上还复现了 PDF 加载后的跨线程重组异常。组件测试改用 v2 测试调度器，验证两页图片实际显示，并校验损坏缓存后的重新加载。详见[测试方法](../develop/testing.md)和[站点部署记录](https://github.com/JuneLeGency/ai-elements-kotlin/actions/workflows/ci.yml)。

第三轮把按需组合写入项目首要定义。独立示例支持审批、收件箱、定向追问与恢复。实体平板发起的任务已通过模拟器中的 Demo 界面接续，原端重连后核对了完成和撤销状态。[跨端接续](../protocols/a2a.md)

第二轮本地验收覆盖 23 个库和 BOM 的分组与依赖。6 个独立消费工程通过 Debug、Release 和 Lint。模拟器与实体平板通过同一参考服务核对双端任务接续和撤销，双实体设备漫游仍待验证。

0.5.0 包含[个人助理接入指南](../guides/personal-agent.md)和离线示例。完整目标与阶段验收见[实施计划](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/design/personal-agent-plan.md)。

聊天模型、协议实现、Compose UI、生成式界面和 harness 能力按模块分层。

首发准备已加入官方 API 基线、独立 Maven 消费工程、组件示例编译、站点检查和模拟器发布门禁。
已有本地验收记录不等同于 Maven Central 或网站已经发布；远程状态以实际 Release 和 Pages 结果为准。

仓库已经公开，中英文网站与真实组件截图已部署到 GitHub Pages。远程 CI 已通过 API、单元测试、lint、R8、独立 Maven 消费工程和模拟器 E2E。
0.4.0 已发布到 Maven Central 和 GitHub Release，包含 21 个库、BOM 及 Demo APK。正式工件已验签，四个独立消费工程均已从 Maven Central 构建通过。[查看发布](https://github.com/JuneLeGency/ai-elements-kotlin/releases/tag/v0.4.0)
Tag 门禁报告 75 项通过、10 项按设计退出；系统文件选择器用例首次偶发失败，同一提交的主线、本地单用例和完整重跑通过。
中文源码页面的截图路径已兼容 GitHub Markdown，README 的文档入口统一指向线上站点。
完整历史与逐工作流验证证据见[维护路线图（英文）](/ai-elements-kotlin/project/roadmap/)。
