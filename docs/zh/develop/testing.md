# 测试

从仓库根目录运行命令。先做本地 API、单元测试、录制样本和 Lint 检查。工具链要求见[安装说明](../getting-started/installation.md)。

```bash
./gradlew apiCheck testDebugUnitTest lintDebug
```

## 写入后丢失确认

`EffectProcessTest` 启动本机 HTTP 接收端和一次性 JVM 发送进程。接收端记录写入后、确认返回前，测试结束发送进程。两次并发唤醒只能在退避到期后查单一次，不能再次写入。无需密钥或 Android 设备。

```bash
./gradlew :harness:harness-runtime:testDebugUnitTest --tests '*EffectProcessTest*' --tests '*TaskReliabilityTest*'
```

### Android 进程中断

使用 `-I tools/eval-demo.gradle -PrecoveryFixture=start9trial` 构建专用调试包及其测试包，先核对目标测试机、已安装的两个包和签名。脚本创建临时 ADB 反向映射，只让隔离测试进程自行退出，在打印的证据目录保留日志。脚本不负责安装，不得使用日常 Demo 包。

接收端持久化操作键后通知发送进程退出，不返回响应。正常恢复只查一次，撤权后不能查单。迟到场景在凭证落盘、队列尚未确认时再次中断，下一进程必须核对授权并复用凭证，不能重新请求。只有指定中断阶段预期出现进程退出提示。

```bash
python3 tools/evaluate-effect-recovery.py --serial "$SERIAL" --package dev.ai.elements.demo.recovery.start9trial
```

## 录制 fixture

协议行为使用真实实现录制的响应验证，见 [录制 fixture](reference-server.md#recording-fixtures)：Pydantic AI adapter 的 AI SDK / AG-UI 流、官方 `mcp` SDK 的 elicitation、经官方 `a2ui-core` processor 校验的 A2UI surface，以及重放给官方 ACP Kotlin SDK 的 session。

## 真实服务测试

在单独的终端启动[参考服务](reference-server.md)。默认使用脚本模型，无需模型密钥。若还要运行旧版 MCP 和 OAuth 测试，另开两个终端分别运行 `uv run --directory server python legacy_mcp_server.py` 和 `uv run --directory server python mcp_auth_server.py`。

```bash
uv run --directory server uvicorn main:app --host 127.0.0.1 --port 8788
```

在另一终端确认服务健康，再运行对应的测试。检查测试报告中的跳过数，缺少相应的 Gradle 参数时部分用例会跳过。

```bash
curl -fsS http://127.0.0.1:8788/health
./gradlew :ai-elements-core:testDebugUnitTest --tests '*LiveHarnessServerTest*' -PliveAgentServer=http://localhost:8788
./gradlew :ai-elements-core:testDebugUnitTest --tests '*LiveMcpTest*' -PliveMcp=http://localhost:8788/mcp -PliveMcpLegacy=http://localhost:8790/mcp
./gradlew :ai-elements-core:testDebugUnitTest --tests '*LiveMcpOAuthTest*' -PliveMcpOAuth=http://127.0.0.1:8791/mcp
./gradlew :ai-elements-a2a:testDebugUnitTest -PliveA2a=http://localhost:8788
./gradlew :ai-elements-acp:testDebugUnitTest --tests '*LiveAcpTest*' \
    -PliveAcpCommand="uv run --directory server python acp_agent.py" -PliveAcp=ws://localhost:8788/acp
```

## 真实工具与任务恢复评测 { #live-journeys }

选择以下一条命令。每轮使用合成提示，批准路径最多发起一次真实 Brave 搜索，模型调用也可能收费。通过环境变量提供 `BRAVE_API_KEY`、`LIVE_OPENAI_BASE_URL` 和 `LIVE_OPENAI_MODEL`。使用百炼时设置 `LIVE_BAILIAN=1` 和 `BAILIAN_API_KEY`，仅接受北京兼容端点。不要把密钥放入命令、应用配置或报告。

```bash
python3 tools/evaluate-live-harness.py --journeys --rounds 1 > journeys.json
python3 tools/evaluate-live-harness.py --journeys --emulator emulator-5578 > android.json
```

- 第一条执行 JVM 任务。批准检索后由模型选择计算器，校验来源、数值和工具顺序。拒绝路径断言零次外发搜索。中断路径保存等待审批时的任务快照，重建运行时，拒绝旧决定，显式重启并对新请求作答。该路径模拟进程丢失，未强停 Android 应用。
- 第二条另加两个模拟器用例，要求已启动的专用模拟器和本机无需密钥的 `http://127.0.0.1:PORT/v1` 模型。脚本安装独立包 `dev.ai.elements.demo.eval`，只重置这个测试包的配置。通过 `adb reverse` 连接，结束后移除本次转发。WorkManager 预约 12 秒后执行，切回普通模式并核对原会话报告。另一用例验证授权任务只产生一次主动简报。预约任务不继承聊天简报授权。
- `--usd INPUT_PER_M OUTPUT_PER_M SEARCH` 接受输入和输出每百万 Token 美元价及每次搜索美元价。缺单价或用量不完整时，`estimatedUsd` 为 `null`。内置虚拟测试预算只限制执行，不能代替厂商发票。用例耗时含等待与调度，成功用例按场景统计中位数。失败、跳过和缺失证据返回非零状态。报告不含原始提示、来源内容或模型回答。

## 主 Agent 补查评测 { #task-read-eval }

使用专用测试设备和无个人数据的隔离包。测试会重置这个包的会话和配置。用 `-I tools/eval-demo.gradle -PrecoveryFixture=startreader` 构建 `:demo:assembleDebug :demo:assembleDebugAndroidTest`，将两份 APK 安装在指定设备。保持本机无密钥、兼容 OpenAI 的服务可用，传入其回环端口和模型 ID。

```sh
python3 tools/evaluate-task-read.py --serial "$SERIAL" --port "$PORT" --model "$MODEL"
```

脚本先校验两份 APK 的摘要，再建立临时反向端口。工作任务收到固定长报告，签收编号每轮随机生成。主 Agent 两次请求使用真实模型。首次只能看到截断摘要，补查后才有编号。分别记录 `lookup` 和 `exact`，多余文字也会使整轮失败。覆盖 Demo 主 Agent 运行时，不经过聊天界面。

加 `--conflict` 可验证双报告冲突与跨进程恢复。脚本在后台汇总请求到达中继、尚未发给模型时，仅强停已核验的专用隔离包。重开后用原轮次 ID 显式请求两次恢复，只允许一次成功。先检查投递回执中的金额冲突，再让主 Agent 比对两份摘要外的签收编号。允许顺序或同批补查。该场景不覆盖系统自主唤醒或远程写入后丢失回执。

用 `--unattended resolve` 或 `--unattended ask` 替代 `--conflict` 可测试系统自主唤醒。两者要求专用测试包获准后台运行。测试程序在中继收到首个汇总请求时自行结束进程，脚本等待最多 100 秒，确认新进程主动请求模型并在重新打开应用前写入汇总回执。脚本不修改系统权限，不强制执行系统作业。普通强停会抑制调度，不能当作进程回收。

然后由验收程序提交追问。两份合成报告的开头金额不同，真实主模型需核查两份原文。前者有共同结论，不应询问。后者没有结论，需触发一次结构化表单并采用测试程序模拟的用户选择。`preflight` 只表示提问被退回查证，`clarified` 表示收到表单回传。评测覆盖运行时，未操作表单界面。

用同一个专用隔离包执行 `python3 tools/replay-early-read.py --serial "$SERIAL"`，可在无需模型服务的情况下提前请求一次文件。回放要求在发起审批前先拦截这次调用，按来源顺序读完四页，只批准一次文件读取，最终答复不得夹带任何中间分析。

使用 `--uneven-reports` 可测试三页加一页的非等长来源。在下列三种后台核验中加上 `--long-reports`，每份报告的核验码和结论都位于前 6000 字之后。中继逐页比对原文，核对来源轮次，检查提前作答或操作。设备检查工具状态以及主任务工具历史是否仅保留回执。

使用 `--background resolve`、`--background ask` 或 `--background file` 直接验证后台核验。测试时钟从 23:59 推进到次日 09:00，调用正式到期处理入口，不改系统时间。每轮仅提交一次核验目标。分别检查证据充分、需要补充信息和需要批准读取工作区合成文件三条路径。回传通过原会话接口模拟，不点击界面。本组不测试系统实际隔夜唤醒。

### 主聊天实机链路 { #chat-loop-eval }

在同样的隔离包上使用下列命令。会重置隔离包的会话和设置，需解锁并保持亮屏。输出目录必须尚不存在。测试点击聊天输入框、网页审批、双报告核对、独立复核、下一步建议和澄清表单。检查内置知识库和 AndroidX 源码的工具输出、原始链接、任务轮次及真实模型请求阶段。测试会读取公开网页，输出目录包含测试截图和日志。

当本地中继使用别名时，传入 `--model-label` 指定上游公开模型名，使截图和评测结果标注实际模型。

```sh
python3 tools/evaluate-task-read.py --serial "$SERIAL" --port "$PORT" --model "$MODEL" --chat-ui "$OUTPUT"
```

手机无法直连源码站时可加 `--source-relay`。只有测试进程通过本机透传一条到 `raw.githubusercontent.com:443` 的连接，HTTPS 证书仍由手机验证。

加 `--tomorrow` 可在界面勾选次日复核，使用应用测试时钟模拟跨年。验证提前一毫秒仍在排队、到期执行、重复唤醒失效。不会改动手机时钟，也不测试真实隔夜唤醒。

### 验收过程和最终画面

在隔离测试包中单独运行 `--chat-ui OUTPUT --disconnect`。中继转发真实模型的前十段正文后关闭响应，丢弃结束标记。传统聊天与后台任务各发一次，分别核对已显示的片段、错误类别、无重复请求和空交付摘要。

在隔离包运行 `--chat-ui OUTPUT --truncate`。评测中继对两次请求设置 16 个输出 token 上限，不改写回复。验证传统聊天显示错误、个人任务保存截断原因、详情可查且聊天没有发布部分摘要。测试只使用生成数字的合成请求。

运行 `TaskAuditFlowTest.queuedMessagesRemainSeparateWhenOneMergedTurnRuns`。首轮等待期间从任务输入框追加两条要求，确认主聊天分别显示它们。释放首轮后，核对模型只收到一次合并请求，重开会话和任务详情都没有内部模板。

在隔离包运行 `TaskAuditFlowTest.repairedQuestionAndFollowUpRetainTheOriginalTrace`。手机本机的 Ollama 协议回放依次注入空问题、合法选项、用户选择和同任务追问。断言只提交一次答案，第一步错误保留并可打开，重开会话仍有两个用户气泡。检查 `audit-question`、`audit-completed`、`audit-expanded`、`audit-error` 和 `audit-reopened` 五张截图。此回放不证明真实模型会自行修复。

`LiveChatLoopTest` 对正常流程递归检查工具状态。未预期的错误、拒绝或未完成调用会使测试失败。仅在明确注入故障的用例中声明预期状态。跨日验收最多生成两轮，格式或引文无效会占用一次修订机会。明确拒绝不重试，发布前仍须独立验收。失败时保留首轮记录，检查 `requests.json` 和截图，不用成功重跑覆盖原记录。

给 `--handoff` 增加 `--task-center-only`，验证关闭所有投递渠道后仍能查看原任务。加 `--explicit` 走显式派单，否则由模型委派。检查 `delivery.png` 的入口，设备会断言原轮次能打开且结果没有进入聊天。

给 `--handoff` 增加 `--overview`，分别在个人助理 AUTO、传统模式和关闭工具的传统模式中用同一句中文询问能力。检查 `hello.png`、`classic.png`、`plain.png`。用例检查介绍本身不调用工具、不创建任务，中继核对工具是否提供，并检查仅个人模式的介绍包含后台能力。措辞检查只适用于该合成题。

在隔离包运行 `--chat-ui OUTPUT --handoff`，另加 `--explicit` 单独验证明确后台指令。中继会等接单截图生成后再放行后台模型请求，验证先后关系和投递次数，不评估速度。手机本地回放用例 `PersonalHandoffTest` 使用预设回答验证相同顺序。

单独加 `--direct` 可验证前台聊天读取一个免确认页面，再手动批准同站另一页面。

加 `--scoped --automatic` 检查两次免确认读取。单独用 `--grouped` 检查两个后台任务各读取一页，在主聊天一次确认。

加 `--scoped` 可验证一次批准两份公开源码。测试会点击「本轮允许」，核对一次人工授权、一次自动通过、两份不同的网页结果以及结束后授权清空。与 `--source-relay` 合用时，同一源码站最多允许两条 TLS 连接。

## 本地只读修复评测 { #adaptive-eval }

在已授权的本地模型会话中设置 `LIVE_OPENAI_BASE_URL=http://127.0.0.1:PORT/v1` 和 `LIVE_OPENAI_MODEL`。使用实际回环端口和该服务的模型 ID。共享 GPU 需要由调用方持有租约，直到整个评测完成。不同模型按顺序运行，避免并发写入同一份 JUnit 报告。

```bash
python3 tools/evaluate-live-harness.py --adaptive --rounds 3 > adaptive.json
```

每轮五个场景：计算器语法修正、检索结果交给计算器、空结果改写、两次未命中后停止、内置指南片段补查与计算。使用固定的合成输入和真实推理。报告按场景统计成功次数、中位耗时、请求数、缺失用量的请求数和已报告的 token。失败与跳过不会算作成功。此模式不连接外部搜索服务。

## 个人助理评测 { #personal-eval }

沿用真实模型的环境配置。此模式仅使用合成偏好、行程和展览资料，调用真实模型，不需要搜索密钥或模拟器。每轮执行十个独立场景，可能产生模型费用。

```bash
python3 tools/evaluate-live-harness.py --personal --rounds 3 > personal.json
```

1. 确认称呼、更正、撤回，再次扫描旧轮次。核对进入模型的字段、旧授权失效和助理名称。
2. 保存一条经确认的偏好，重新打开笔记库、切换账号、修改并遗忘。确认旧候选不能恢复已删除的值。
3. 让研究任务等待审批，前台继续聊天。批准后核对来源，重新打开任务库并追问。旧轮次和其他会话不能追加消息。
4. 根据已授权的偏好，从两项行程中选择一项生成简报。此处只评估内容选择，定时触发由上一节单独验证。
5. 对照宿主先筛选的路径。模型只收到两条火车行程，返回一个编号。宿主重新验证授权并用原始数据展示，拒绝无效编号或额外正文。
6. 两个任务并发等待审批。测试宿主拒绝其中一个、批准另一个，核对工具执行次数、原始结果和模型答案。
7. 将两步目标的首阶段记为完成，再重开任务库和投递队列。模拟丢失送达确认，核对重投沿用原键，两个阶段总共只有两次模型请求。
8. 并行派发两个计算任务，拒绝提前汇总和用另一个任务的结果作证。重开任务库后，只有证据仍有效的步骤可以参与最终汇总。
9. 模拟订票写入成功后丢失回执。重新打开任务库，拒绝旧审批和原指令重启，合并两条追问，仅用只读工具核验车次和座位。断言只写一次、查一次。不会产生真实订单。
10. 并行派发交通费和住宿费计算，在住宿分支第一次请求模型前注入失败。重开两个文件库，验证无盲目重发，再仅授权补跑失败的读取。核对原交通费回执、最终金额与六次模型请求。

报告记录用例、轮次、耗时、模型请求数、用量与未确认计费条目数。部分断言附带固定失败标签。报告不保存原始回答，也不把模型计费估算当作真实发票。非零退出码表示失败、跳过或证据不完整。

如需运行扩展直连 API 与 Harness 契约检查（细分缓存与推理用量、`OpenAiResponsesBackend` 多步工具调用、`GoalPlanDraft`、`verifyPostWriteObservation`、合并 `followUps`、`BudgetWatch` 收尾、工具报错自恢复、`ToolStepPolicy`、多模态提取及 `OpenAiChatBackend.withReasoningEffort`），可沿用上述模型环境变量并开启 `LIVE_HARNESS_EXTRA=1`：

```bash
LIVE_HARNESS_EXTRA=1 ./gradlew :demo:testDebugUnitTest --rerun --tests '*LiveHarnessEvalTest*'
LIVE_SHELL_EVAL=1 ./gradlew :demo:testDebugUnitTest --rerun --tests '*ShellWorkloadEvalTest*'
```

### 备用搜索评测 { #search-fallback-eval }

主机需配置 `BAILIAN_API_KEY`。模型使用合成资料并可能产生费用。两个搜索端均使用本地 HTTP 样例。检查一次工具审批、两次搜索尝试，以及回答是否引用备用来源。

```bash
LIVE_BAILIAN=1 LIVE_SEARCH_FALLBACK=1 ./gradlew :harness:harness-web-search:testDebugUnitTest --rerun --tests '*SearchFallbackTest*'
```

### 任务中心并行任务 { #parallel-eval }

单独使用 `--cost` 运行中文费用目标。中继不指定工具选择。检查仅规划一次、首项不重放、确认恢复后新增复核、回执汇总为 608。共享模拟器可用 `api37`（API 37 Pixel 9）或 `phone`（API 36）。

使用独立包、`BAILIAN_API_KEY` 和单独的 `--evidence` 参数。样例搜索稳定触发首次空结果，网页批准前杀进程，重开后只批准项目指南。中继核对两个段落编号。主机执行 `LIVE_EVIDENCE=1 ./gradlew :demo:testDebugUnitTest --rerun --tests "*EvidenceRunTest.liveBravePageAndBailian"` 需要 `BRAVE_API_KEY` 和 `BAILIAN_API_KEY`，实际搜索并读取 Kotlin 官网，与合成知识条目比对。

使用本地 OpenAI 兼容模型运行 `LiveEvidencePlanTest`。持有 GPU 租约，设置 `LIVE_EVIDENCE_PLAN=1`、`LIVE_OPENAI_BASE_URL=http://127.0.0.1:端口/v1`（替换端口）和 `LIVE_OPENAI_MODEL`，运行 `./gradlew :demo:testDebugUnitTest --rerun --tests '*LiveEvidencePlanTest'`。八项使用固定文本、实际推理及文件任务库。第二次审批场景从已保存的快照重建运行时，不涉及系统重启。

同样的回环配置可配合 `LIVE_COST_WORKFLOW=1` 和 `*LiveCostWorkflowTest` 使用。测试在第二条明细发往模型前注入失败，由新宿主重开计划、核对回执、加入复核并检查只汇总一次。Android 验收时在共享设备命令末尾追加 `--local --cost` 或 `--local --evidence`，持有调度租约直至退出，每轮使用新的独立包名。本地模式只连接免密回环模型，拒绝跳转，不回退到云模型。来源场景仍会通过 HTTPS 阅读项目指南。

在相同的回环模型租约下设置 `LIVE_GOAL_INTERPRETER=1`，执行 `*LiveGoalInterpreterTest`。三个合成场地目标验证工具选择和冲突判断。使用全新独立验收包及 `--local --interpret` 验证任务中心的指南检索与计算。

相同模型环境下用 `*LiveAdaptiveGoalTest` 验证跨工具传值、空结果改写、连续两次未命中停止及计算器语法修复。独立模拟器包使用 `--local --adaptive`，从指南取得并行上限并计算，再以预置的错误计划验证真实计算器报错后重新执行。

限次验收用 `--local --loop`。生成端应收到合成偏好，独立验收端不应收到主笔记。中继要求第一次复核返回修正，第二次由真实模型判断。验证候选结论仅进入记忆审核队列，撤权后原授权失效。

`--local --loop` 仅在隔离包内使用固定的上海时区时钟。模拟从 12 月 31 日 23:59:58 经过午夜到元旦 08:59:59.999、09:00:00 和重复唤醒。断言截止前保持排队、到期执行一次、重复唤醒失效，且没有登记 WorkManager 定时任务。宿主与模拟器系统时间保持不变。

分阶段验证使用全新隔离包与 `--local --staged`。测试勾选次日复核，在同一提交入口把期限缩短为 35 秒，不修改设备时间。草稿生成后只杀验收包进程。在重新启动测试前核实指定轮次已在后台完成。打开建议后取消，批准样例搜索，在本地中继注入 HTTP 400。确认替代项后检查有效回执未重复执行且原失败任务已读。预期六次上游请求和一次注入失败。此用例不等同真实隔夜运行。

使用全新隔离包和 `--local --durable` 验证持续目标。同一组前置任务分别绑定自动综合和等待确认两个目标。仅自动目标完成后杀进程，恢复时原队列保持待确认，用户重新确认才可执行。切换经典模式验证直接请求不包含两项结果，在个人助理自动模式验证修改建议可以取消。再让前置任务换轮，核对失效目标未启动。搜索使用离线样例。

主会话协调使用另一个全新隔离包及 `--local --coord`。在等待样例搜索审批时修改目标，验证旧审批失效、重新授权、主模型汇总两份结果和模糊追问只推进所选任务。中继在本地返回一次模拟 HTTP 400。预期共六次上游请求，旧目标不进入新轮次，失败预览不显示服务端错误正文。

主会话协作使用新的独立验收包和同一共享设备脚本，参数为 `--local --parent`。真实模型在两个并行任务中分别请求选择颜色和使用样例搜索。在主会话切换卡片，批准第一次搜索、提交答案、拒绝第二次搜索。第三次等待审批时杀进程。重开原对话，拒绝旧请求，明确确认重启后批准新一轮。中断前应有 7 次请求，恢复后新增 2 次。另有四项离线用例覆盖模型反馈、自动委派、费用和导航。样例搜索不访问外部账号。

使用同一独立验收包流程和 `--local --background`，选择个人助理后用普通发送派单。中继等待前台先完成另一条消息，从任务中心打开新结果，核对计算器归属。模拟接收方提交后、确认前杀掉验收包，进程重开后由 WorkManager 自动核查两次。两次均返回未决，转人工。测试模拟人工批准一次原单查询，核实后用迟到回执核销失败。清理后拒绝同一操作再次发送，轮换凭据后阻止旧投递。

按下节说明构建独立包，在 Python 命令末尾加上 `--parallel`。通过正式任务中心创建合成行程，回环中继挂起住宿请求。交通费回执可查看后，仅终止验收包进程。再次从列表进入原任务，展开历史并确认续跑。预期六次请求发往百炼，中断调用另留一笔未确认预留。中继对每步指定计算器，只截取任务面板。

改用 `--parallel-dag` 可验证三分支任务。A、B 使用 qwen3.6-flash，C 选择同一连接的 qwen-plus 复核 A 与 B，汇总交回主模型。重开后先请求一次只含步骤状态与依赖的建议，再手动确认。检查九次上游请求的顺序、一次未确认预留、复核结果 608、最终结果 568 和撤销备用授权后的拒绝行为。

### 联网文本模式 { #connected-text-eval }

按下节步骤构建新的独立验收包，在运行脚本时加上 `--connected-text`。该场景使用正式设置页、预算账本和 WorkManager，向百炼发送一条固定的合成问题。中继拒绝附加工具、额外消息和第二次请求。检查开关撤销、过期及凭据变化。此模式不重启设备，不模拟整机断网。

### 百炼行程预算恢复 { #goal-recovery }

在下方 Python 命令末尾加上 `--handoff`，可在交接落盘后、重试入队前额外终止一次应用。重启后要求 Worker 核对原失败轮次，识别同一次交接并保持模型请求总数不变。每轮使用独立的新包名。

改用 `--queued-retry` 可在重试已持久化、还未启动时终止进程。要求旧轮次唤醒返回过期，重启后首次执行沿用排队编号，并继续验证限流退避和完成回执去重。

通过 `tools/eval-demo.gradle` 生成的独立包注册开机复核接收器。脚本在重启前首次打开应用，向 WorkManager 重复登记同一轮并断言只有一份待执行工作。系统重启后先恢复回环连接，等 Worker 核验住宿回执才运行后续测试。普通 Demo 未注册此接收器。计算步骤由中继要求百炼调用已批准的计算器，返回回执后禁用工具，规划和重规划仍由模型提出。

重启后中继会对首个住宿请求返回本地 429，要求等待 5 秒，并用单调时钟检查间隔。提前重试会使测试失败。被拒绝的请求不会发往百炼。

仅供已安装共享设备和 JDK 包装脚本的 macOS 主机。先用 `~/.local/bin/android-sim-share list` 核对 Pixel 9 API 36、arm64、4 KiB 页。主机需配置 `BAILIAN_API_KEY`，调用真实模型可能计费。每轮生成独立包名，拒绝覆盖，保留测试包和日志。脚本会重启本轮独占的模拟器，不能在已有实例上执行。

```bash
fixture="r$(python3 -c 'import secrets; print(secrets.token_hex(5))')"
~/.local/bin/gradle-share 21 -- ./gradlew --no-configuration-cache -I tools/eval-demo.gradle \
  -PrecoveryFixture="$fixture" :demo:assembleDebug :demo:assembleDebugAndroidTest
~/.local/bin/android-sim-share phone -- python3 tools/evaluate-goal-recovery.py
```

模型提议三步依赖图。宿主核验步骤和依赖，计算器只运行绑定的算式。酒店请求发出时终止应用进程，随后仅在回环中继切断该任务连接。系统重启后复用车票回执，再让模型调整汇总目标。最后在净额回执落盘后再次终止进程，检查补记完成状态时没有再次请求模型。

## Android 端到端测试

**仅使用可清空数据的专用测试环境。** Demo 测试会重置服务配置、已保存的对话和工具设置。文件选择器用例会在共享存储中读写测试文件。连接无个人数据的模拟器，保持解锁、亮屏和竖屏。将下方示例序列号换成 `adb devices -l` 列出的目标。命令默认沿用同一个终端中的 `ANDROID_SERIAL`。

```bash
adb devices -l
export ANDROID_SERIAL=emulator-5554
./gradlew connectedDebugAndroidTest --max-workers=2
python3 tools/check-android-test-results.py
```

完整检查与 `.github/workflows/verify.yml` 一致。CI 使用 API 35、Pixel 6、x86_64 模拟器，预先构建测试 APK，再通过 `10.0.2.2:8788` 访问宿主服务。部分 Demo 测试支持 `-e agentServer <url>`。只运行 `:demo:connectedDebugAndroidTest` 时，请单独查看 Demo 结果。全量校验器要求每个有 Android 测试源码的模块都产生非空报告，包括独立的个人助理示例，并检查测试进程崩溃标记。

### 通过 USB 端口转发验证 A2A { #test-a2a-through-adb-reverse }

在专用模拟器或可重置的测试机上，运行以下指令安装当前源码的调试版 Demo 和测试 APK。这里会覆盖同包名的测试应用。后面的单独截图步骤也使用这两个 APK。

```bash
./gradlew :demo:assembleDebug :demo:assembleDebugAndroidTest --max-workers=2
adb -s "$ANDROID_SERIAL" install -r -t demo/build/outputs/apk/debug/demo-debug.apk
adb -s "$ANDROID_SERIAL" install -r -t demo/build/outputs/apk/androidTest/debug/demo-debug-androidTest.apk
```

保持参考服务运行。`TaskDeviceTest` 的 `localA2a` 选项会访问设备上的 `127.0.0.1:18788`。以下 Bash 子进程将它转发到电脑上的 `8788`，端口已被占用时停止，结束时只移除本次建立的映射。

```bash
(
  set -e
  adb -s "$ANDROID_SERIAL" reverse --no-rebind tcp:18788 tcp:8788
  trap 'adb -s "$ANDROID_SERIAL" reverse --remove tcp:18788' EXIT
  adb -s "$ANDROID_SERIAL" shell am instrument -w \
    -e class dev.ai.elements.demo.TaskDeviceTest -e localA2a true \
    dev.ai.elements.demo.test/androidx.test.runner.AndroidJUnitRunner
)
```

当前整个测试类应报告 `OK (5 tests)`，同时检查有无跳过、失败或崩溃。用例覆盖按技能选择执行端、发送前确认、拒绝错误上下文，以及对同一远端任务重复接续时的去重。它检查一台客户端与本地参考服务之间的行为。双端验证见[跨客户端接续脚本](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/tools/check-a2a-handoff.py)。

## 性能

`:benchmark` 在 release build 上用 [Macrobenchmark](https://developer.android.com/topic/performance/benchmarking/macrobenchmark-overview) 测量聊天关键路径：

| Benchmark | 测量内容 |
|---|---|
| `startup` | 冷启动 `StartupTimingMetric` |
| `scrollLongConversation` | 快速上下滚动长回复 |
| `scrollComponentGalleryFirstPass` | 初次滚动组件目录 |
| `scrollComponentGalleryReturnPass` | 返回已浏览过的目录区段 |
| `streamLongAnswer` | 流式输出 24 节 Markdown |
| `openHistoryAndSwitchConversation` | 打开历史抽屉并切换到另一长会话 |

各运行两种模式：不使用 ahead-of-time compilation（全新安装），以及使用 Baseline Profile（用户实际配置）。查看 `frameDurationCpuMs` 的 P50 / P90 / P99 和 `frameOverrunMs`，后者大于 0 表示 missed frame。测性能时，请将 `ANDROID_SERIAL` 设为专用测试真机的序列号。

```bash
./gradlew :benchmark:connectedBenchmarkReleaseAndroidTest \
    -Pandroid.testInstrumentationRunnerArguments.class=dev.ai.elements.benchmark.ChatBenchmarks
```

Demo 附带 [Baseline Profile](https://developer.android.com/topic/performance/baselineprofiles/overview)，位于 `demo/src/release/generated/baselineProfiles/`，由 `BaselineProfileGenerator` 通过相同路径生成。重大 UI 变更后重新生成：

```bash
./gradlew :demo:generateReleaseBaselineProfile
```

消费应用应针对自己的页面生成 profile，路径经过的本库代码也会包含在内。

## API 参考

```bash
./gradlew :dokkaGenerate      # build/dokka/html
```

## 首次发布及升级检查

```bash
./gradlew apiCheck testDebugUnitTest lintDebug :demo:assembleRelease
tools/check-published-consumer.sh
tools/build-docs.sh
python3 -m unittest discover -s tools -p 'test_*.py'
```

消费工程使用独立 Gradle settings 和 exclusive file Maven 仓库。导出的组件示例使用与网站完全相同的 imports 编译。网站检查验证每个库都有 Dokka symbol 页面，而不仅是索引。主动调整 baseline 前参见 [API 兼容性](api-compatibility.md)。

## 双语首页截图 { #bilingual-landing-screenshots }

请安装 `adb` 和 `cwebp`，再将 `ANDROID_SERIAL` 指向专用的竖屏模拟器。脚本会安装调试版应用和测试 APK，直接运行 Android 仪器测试并检查 JUnit 结果。这样可在应用卸载前取回截图。

```bash
export ANDROID_SERIAL=emulator-5554
tools/capture-release-screenshots.sh "$ANDROID_SERIAL"
```

脚本运行 `ReleaseScreenshotsTest` 生成聊天截图，运行 `PersonalAgentScreenshotsTest#taskCenter` 生成任务中心截图。两组都使用真实 Compose 组件和固定示例数据，覆盖英文、简体中文以及浅色、深色主题。检查 `docs/assets/screenshots/` 下的八个 `landing-*.webp` 和 `tasks-*.webp`，确认内容完整、语言正确、圆角外侧透明。分辨率和字体缩放会影响布局。

只更新任务中心的原始 PNG 时，先按[调试 APK 安装步骤](#test-a2a-through-adb-reverse)装好两个 APK，然后执行以下命令。该截图无需启动服务。

```bash
adb -s "$ANDROID_SERIAL" shell am instrument -w \
  -e class 'dev.ai.elements.demo.PersonalAgentScreenshotsTest#taskCenter' \
  -e personalScreenshots true \
  dev.ai.elements.demo.test/androidx.test.runner.AndroidJUnitRunner
```

确认输出含 `OK (1 test)` 后，再从调试应用的私有目录取回图片。运行 `run-as` 时要使用应用包名。

```bash
mkdir -p build/task-screens
for lang in en zh-CN; do
  for theme in light dark; do
    name="tasks-$theme-$lang.png"
    adb -s "$ANDROID_SERIAL" exec-out run-as dev.ai.elements.demo \
      cat "files/task-screens/$name" > "build/task-screens/$name"
  done
done
```

组件目录截图由 `ComponentCatalogScreenshots` 在 `-e catalog true` 下生成。另一个可选测试 `ScreenshotMatrixTest` 接受 `-e screenshots true`，用于检查聊天在不同语言和设备尺寸下的效果。

## 风格与全图册回归 { #style-regression }

使用上面的专用模拟器。下列命令安装调试包并生成中英文、浅色和深色对照图。再逐个渲染组件图册，检查每项是否可以在不重建内容的情况下切换全部风格。最后验证偏好、筛选、草稿、审批和大字号。

```bash
tools/capture-element-styles.sh "$ANDROID_SERIAL"
adb -s "$ANDROID_SERIAL" shell am instrument -w -e styleMatrix true \
  -e class dev.ai.elements.demo.GalleryStylesTest \
  dev.ai.elements.demo.test/androidx.test.runner.AndroidJUnitRunner
adb -s "$ANDROID_SERIAL" shell am instrument -w \
  -e class dev.ai.elements.demo.ElementLookTest,dev.ai.elements.demo.ElementLookLayoutTest \
  dev.ai.elements.demo.test/androidx.test.runner.AndroidJUnitRunner
```

核对每条命令的 JUnit 结果。图册检查覆盖布局和重组。逐项操作、截图及 TalkBack 焦点分别验证。参阅[组件风格](../guides/element-styles.md)。

## 双语文档与预览 { #bilingual-documentation-and-preview }

英文源文件位于 `docs/`，中文位于 `docs/zh/`。示例代码来自 `DocsSamples.kt` 的标记段，Gradle 片段来自 `tools/doc-snippets/`。组件说明的中文源文件为 `tools/component-usage.zh.json`。修改源文件后运行 `python3 tools/check-doc-parity.py`，核对代码块、标题结构和表格中的 API 名称。

用 `uvx zensical serve` 快速检查英文页面。要复现 CI 预览，请在仓库根目录执行以下命令。完整构建会编译 Demo 中的文档片段、生成 Dokka API 参考并检查中英文链接、语言切换、锚点和图片。预览目录模拟 Pages 的路径前缀。

```bash
tools/build-docs.sh
mkdir -p build/docs-preview
ln -sfn ../../site build/docs-preview/ai-elements-kotlin
python3 -m http.server 8000 --bind 127.0.0.1 --directory build/docs-preview
```

在浏览器打开 `http://127.0.0.1:8000/ai-elements-kotlin/`，切换到中文并抽查同一页面的示例、截图和 API 链接。

## W1 · 差旅表中断接续

仅使用可重置的隔离验收包。构建参数为 `-I tools/eval-demo.gradle -PrecoveryFixture=workspacewone :demo:assembleDebug :demo:assembleDebugAndroidTest`，安装两个 debug 包到目标设备。新环境选用尚未占用的 workspace 前缀后缀。测试会重置隔离包的模型配置与会话，并仅强停该包。手机保持解锁和测试界面在前台。

主机配置 `BAILIAN_API_KEY` 后运行 `python3 tools/evaluate-workspace.py --serial SERIAL --output NEW_DIRECTORY`。小米可附加 `--xiaomi` 显式启动验收 Activity。脚本先比对两个已安装包的摘要，再通过本地中继发送固定模拟题给 Qwen4-Max，最多接收 12 次请求。文件读回后挂起最终推理，等设备证据就绪再强停。被挂起的请求未发给服务商。第二阶段必须引用所选文件、算出 280 且未再次发布。保留 requests.json、日志和截图，仅使用合成数据。

增加 `--receipt-gap` 可在文件提交后、工具返回前强停调试包。测试先确认工具没有输出，再确认重开后自动生成核查记录。本地核对不产生模型请求。

在 `--receipt-gap` 后加 `--handoff resume` 可暂停派发，在用户确认引用并入队后再次强停。重开后测试核对原请求编号、所选版本、接续结果和写入次数。使用 `--handoff revoke` 可在排队后关闭并重开工作区权限，再次强停后应在本地阻断旧请求。中继会拒绝意外的恢复请求或夹带本地文件绑定的请求。每次运行使用新的证据目录。

在同样的隔离包上单独传入 `--replan`，不与其他故障选项混用。P3 用两份模拟预约信息验证等待确认时上游换轮。检查旧汇总未开始、保留项未重跑、新版本需手动选择、最终回复顺序和中继的四次请求。

使用 `--guide-repair` 单独测试内置指南读取失败后的恢复。百炼收到固定中文目标和本地资料摘录。设备断言首次无匹配、第二次片段检索返回原文、计算器获得 1200，撤权后原任务不可重用。中继检查最终复核包含首次未命中记录。
