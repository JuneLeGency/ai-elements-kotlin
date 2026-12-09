# 2026-12-04 技术升级方案

基线为本地 main 的 7b30f2a。下表是候选版本，安装指南继续描述 Maven Central 已发布的 0.3.0。依赖坐标版本与线上消息协议版本分开管理。

## 依赖盘点

| 层 | 仓库固定版本 | 仓库源可取得的候选 | 迁移验收 |
|---|---|---|---|
| Android 界面 | Compose UI 1.13.0-alpha03 / Material 3 1.5.0-alpha29 | 1.13.1 / 1.5.0 稳定线 | 优先成组试升，验证 Expressive、输入框、长列表、字体缩放与平板布局 |
| 构建 | AGP 9.4.1 / 内置 Kotlin 2.4.20 | AGP 9.5.3 / Kotlin 插件 2.5.0 | 单独核对 AGP 内置 Kotlin、Gradle wrapper 和 JDK；两个版本号不能直接配对 |
| HTTP | OkHttp 5.5.0 / Ktor 3.6.0 | 5.5.1 / 3.6.2 | SSE 取消、断流、Android engine 依赖解析 |
| 协议客户端 | AG-UI Kotlin 0.4.1 / ACP 0.30.1 / A2A Java 1.3.2.Final | 0.5.0 / 0.35.0 / 1.5.1.Final | 逐个升级；录制 interrupts/resume、权限选项、DataPart/旧版本协商 fixture |
| 端侧运行时 | Koog 1.3.0 | 1.4.0 | 与 Ktor 协同验证，检查 BOM 消费工程和 R8 |
| 参考 Agent | Pydantic AI 2.51.0 / Harness 0.36.0 | 2.78.0 / 0.78.0 | 在独立锁文件变更中验证工具调用、审批、子 Agent 和卡片回传 |
| Python 协议 SDK | MCP 2.2.0 / A2A 1.1.5 / AG-UI 1.0.0 | 2.3.0 / 1.4.0 / 1.0.0 | 保留 MCP 会话回退与 A2A 0.3 对端测试 |
| A2UI 校验器 | Git ec12ba91，包版本 0.1.2.dev386 | PyPI 同名包 0.8.0 | 先核对项目归属和 v1.0 Basic Catalog 导入路径，再重录；包名相同不足以换源 |

版本来自 [Google Maven](https://maven.google.com/)、[Maven Central](https://central.sonatype.com/) 和 [PyPI](https://pypi.org/)，仅证明制品存在。并未将候选组合标记为经过消费测试的工具链。

## AI Elements 组件对照

旧官网列出 19 个聊天、15 个代码、6 个语音、7 个工作流及 2 个辅助入口。上游已迁至 shadcn/ui，新目录按交互模式和基础组件组织。项目的 65 个图册场景是使用示例，不能与上游入口数相减来计算缺失组件。[原目录](https://elements.ai-sdk.dev/components/attachments) · [官方逐项迁移表](https://ui.shadcn.com/docs/ai-elements)

| 上游变化 | Kotlin 对应能力 | 决策 |
|---|---|---|
| Agent → Subagent、Conversation → Chat | Subagent、Chat 和 Conversation 已有公开入口 | 保留已有参数和调用方式 |
| Question → Questionnaire | AskUser 和结构化输入 | 用多选、自由填写、取消及重复提交检查行为覆盖 |
| Message Scroller | Conversation 已处理流式滚动 | 先验证阅读历史时保持位置、恢复跟随与 TalkBack |
| Trace 统一 Reasoning、Tool、Plan 的步骤展示 | 已分别渲染推理、工具、计划及子任务 | 在 UI 模块内部提取共享步骤布局，保留专用审批交互和 renderer 扩展点 |
| Model Selector 包含推理强度选择 | 当前可选择模型；本次未找到独立的推理强度选择器 | 作为新增候选，仅向明确支持该参数的 provider 展示，切换模型时清理失效选择 |
| 上游未重建的 JSX、音频、工作流等 | 已有独立组件和示例 | 继续维护已发布 API，分别以 Android 用户场景决定优先级 |

## 协议与渲染分层

保留 chat 的消息与状态契约，core 和可选 backend 负责协议映射，ui 只依赖 chat。AI SDK 官方文档已进入 v7，包含 WebSocketChatTransport。先使用官方 SDK 录制 v7 HTTP 文本、工具审批和 data-a2ui 回合，对比现有 v5/v6 解析器，保留 v4 回退。WebSocket 涉及请求关联、取消与连接恢复，独立评估。[AI SDK UI](https://ai-sdk.dev/docs/reference/ai-sdk-ui)

A2UI 官网已列 v1.0。先对齐正式版 schema、Basic Catalog 及官方样例与当前实现的差异。Google 的 Compose 工件截至 12 月 2 日为 1.0.0-alpha03，新增预览工具。工件版本不能证明支持相同线协议。建议先在独立实验模块接入 Google renderer，共用一套股票、理财、存单和酒店表单输入，核对 create/update/delete、输入保持、按钮事件和 action 返回值。只有版本与 catalog 明确匹配才交给对应 renderer。生产默认继续走已发布的 genui，避免两个状态处理器同时消费一张卡片。[A2UI](https://a2ui.org/) · [AndroidX 发布记录](https://developer.android.com/jetpack/androidx/releases/a2ui-compose)

## 落地顺序

1. 先补金融卡片 Android 点击验收。三种卡片的 AG-UI、AI SDK 服务端往返已通过，设备端触摸仍待验收。
2. 单独升级 Compose 与 Material，运行 UI 单测、lint、API 基线、模拟器交互、独立 Maven 消费工程及 R8。对照原标签验证 0.3.0 消费代码。
3. 协议 SDK 按 backend 分批升级，每批附真实 fixture 与 live test。通过后再扩展支持矩阵和中英文文档。
4. Google renderer、Trace 和推理强度选择器分别验证。新增公共能力使用可选入口，任何已发布签名变化都需兼容性审查。若某一批不通过，仅回退该批依赖和适配变更。

## 实施记录

已在开发版本应用表中的 Android 与协议 SDK 候选，并重新解析 Python 锁文件。
官方 PyPI a2ui-core 0.8.0 对消息信封要求字符串 `1.0`。参考服务和 Android
action 生产端统一使用正式写法，接收端继续接受旧录制样本的 `v1.0`。
AI SDK 参考服务启用 v7 HTTP 模式，酒店表单和 action fixture 已用新版参考服务重录。
Google alpha03 官方模型源码列出的 SUPPORTED_VERSIONS 为 v0.9 和 v0.9.1，现有 v1.0
卡片继续使用原 renderer。[官方模型源码包](https://dl.google.com/dl/android/maven2/androidx/a2ui/a2ui-model/1.0.0-alpha03/a2ui-model-1.0.0-alpha03-sources.jar)

升级后在本机参考服务验证了酒店表单、三类金融卡片、文件读取、计划与技能调用。
API 29 模拟器上两组金融卡片 instrumentation 用例均通过，各覆盖三种概览和点击详情。
A2A live 4/4、ACP live 2/2（stdio 与 WebSocket）通过。API 37 模拟器出现启动 ANR，
未用该环境作为设备验收依据。

主工程 testDebugUnitTest、lintDebug、20 个发布模块 apiCheck、Demo 和测试 APK 构建通过。
独立 Maven 消费工程的 ui-only、pure-client、in-app-agent、integrations 均完成
assembleDebug、启用 R8 的 assembleRelease 和 lintDebug。双语文档 45 对通过一致性检查。

## 剩余工作与验收

| 顺序 | 工作 | 完成条件 | 状态 |
|---|---|---|---|
| 1 | 保存依赖升级基线 | 单测、ABI、lint 和四种独立消费构建通过，提交可单独回退 | 已验收 |
| 2 | Android 回归 | API 37 完整 Demo instrumentation 输出实际通过、跳过和失败数；实机运行金融交互测试 | 平板通过；0.4.0 候选在 API 37 完整 Demo 回归中 39 通过、9 跳过、0 失败 |
| 3 | Trace 与推理强度 | reasoning、plan、tool 共用步骤布局；仅支持的模型显示强度选择，切换模型后请求值正确；旧签名通过 ABI 检查 | 已实现并通过专项测试 |
| 4 | AI SDK v7 WebSocket | 按官方实现录制请求关联、流式回复、取消与断线 fixture，通过真实对端往返 | 已验证发送、显式回放、取消、乱序、断线 |
| 5 | Google Compose renderer | 独立可选工件按版本与 catalog 路由，0.9 系列卡片能编辑、点击并回传；v1.0 回归通过 | 已添加独立工件，表单编辑和回传在两台设备通过 |
| 6 | 发布 | 推送后 CI 成功，发布版本与文档、BOM 对齐；从 Central 拉取已签名工件完成消费测试 | 0.4.0 已发布并验证 |


### 12 月 5 日执行结果

- 小米平板 6S Pro（API 36）：AG-UI 和 AI SDK 金融卡片点击回归 2/2，每组覆盖股票、理财、存单。
- AndroidX alpha03 可选模块：v0.9 表单填写 Jane，点击 Confirm 后校验 surfaceId、操作名称与字段值。API 37 模拟器和小米平板各通过一例。
- Trace 共用步骤标题布局。推理强度通过模型作用域选择，Responses 工具循环的连续请求已断言保留 effort。
- AI SDK 7.1.0 WebSocket：官方客户端样本回放、真实对端发送、显式恢复、无活动会话、乱序与断线测试通过。客户端按回合连接，尚未实现持久连接复用。
- 基线 0424ba1 的 API 37 完整 Demo 回归：47 例，35 通过、9 跳过、3 失败。失败分别涉及 Compose 审批空闲等待、DocumentsUI 入口及依赖 CDN 的 MCP Apps 页面。发布仍待完整验证。

- 候选 860ea76 使用本地参考服务运行完整 API 37 Demo 套件，48 例中 39 通过、9 例按前置条件跳过、0 失败。批准与拒绝、系统文件夹选择、MCP Apps、金融卡片及流式滚动均已返回通过。
- 从隔离 Maven 仓库解析 0.4.0 后，四个独立消费工程的 Debug、Release（R8）和 lintDebug 构建全部通过。集成工程也解析了 BOM 中的 Google 渲染器。GitHub Release v0.4.0 已附 Demo APK。Maven Central 的 BOM 签名与 21 个模块共 105 个文件的签名通过验证。四个独立消费工程从 Central 解析正式工件后，Debug、Release（R8）及 lintDebug 均通过。

### AI Elements 增量验收账本

以下摘录自本地 API 37 Demo 套件的逐例结果。通过的用例只覆盖表中所述行为。

| 上游模式 | 已验证的 Android 行为 | 仍需验证 |
|---|---|---|
| Subagent | `agUi_subAgentDelegation_rendersAsSubagent` 通过，委派显示为嵌套运行。小米平板验证自动展开、标题状态、独立审批节点与内层调用 ID 回传。API 37 模拟器虚拟触屏右滑，TalkBack 依次聚焦任务、工具、拒绝、允许。小米平板手动右滑也记录到这一顺序，末项为独立的「允许」按钮 | 已用修正的匹配条件复核实机记录；模拟器通过相同断言 |
| Chat | `queue_branch_checkpoint_dataPlan_runGraph` 通过，覆盖排队、分支和检查点。API 37 上在 40 条历史消息之后遍历嵌套审批，追加新消息后焦点仍在可点击的允许按钮 | 小米平板独立用例在「允许」聚焦时追加消息，焦点保持通过 |
| Questionnaire | `agUi_agentAsksAQuestion_answeredInTheApp` 与 MCP elicitation 用例通过，填写后服务端继续。小米平板 6S Pro 上六项组件回归通过，覆盖多选加文字、自由填写、同步双击、改选、表单校验和拒绝；控制器单测验证停止后清除问题 | 本轮所列问卷路径已验收 |
| Message Scroller | `followsBottom_holdsStillWhenScrolledUp_resumesOnJump` 与 `accessibilityScrollDuringStream_isNotFoughtBack` 通过 | 真机 TalkBack 手势 |
| Trace | 计划状态、工具审批、拒绝理由及子 Agent 均有独立测试。小米平板已通过 Reasoning 标题展开、收起及正文可见性语义测试。小米平板已重新采集并核对 reasoning、plan、tool-calls、sub-agents 四张图，圆角和嵌套审批完整显示。平板组件测试验证计划和工具各自的初始状态及点击后的展开、收起语义 | TalkBack 实际遍历随长会话检查 |
| 推理强度 | 官方模型说明与宿主注册能力共同驱动主聊天选择器；小米平板选择 high 后实际 HTTP 请求携带 reasoning.effort，切换 basic 后请求省略该字段。连续工具回合亦已验证 | 所测 HTTP 对端为设备内测试服务，未调用付费模型 |

### 12 月 10 日正式工件复核

- GitHub v0.4.2 已发布，指向 `0919120`。
- `tools/check-published-consumer.sh 0.4.2 central` 在指定本机 Android SDK 后运行到依赖解析，因无法找到 0.4.2 BOM 而失败。同一 Central 端点直接请求 0.4.2 和 0.4.1 BOM 均返回 HTTP 404，0.4.0 BOM 返回 HTTP 200。0.4.2 的 Central 发布及独立消费验收仍待完成。
- [v0.4.2 发布运行](https://github.com/JuneLeGency/ai-elements-kotlin/actions/runs/47505736718) 已触发。`checks / ui-tests` 的端到端测试步骤以退出码 1 失败，依赖它的 `release` job 被跳过，未执行 Maven Central 上传。公开注释未列出具体失败用例。
- 本地使用 v0.4.2 标签快照在 API 36 模拟器复测。原生生成式 UI 4/4、Google A2UI 1/1 已通过。通知套件 3 例中 1 例失败，断言为 `hasPromotableCharacteristics()`，该分支只在 API 36 及以上执行，无法解释原 API 35 发布 CI 的失败。Compose UI 40 例中 37 通过、3 跳过。Gradle 因通知失败退出，Demo 套件未开始。随后建立了与 CI 同用 API 35、Google APIs 和 Pixel 6 配置的本地模拟器（本机 arm64，CI x86_64），从同一标签运行完整连接测试并保留各模块结果。
- API 35 本地复测结束，`connectedDebugAndroidTest` 和结果验证器均通过。102 例中 86 通过、16 按前置条件跳过、0 失败。Demo 54 例中 41 通过、13 跳过，两个流式滚动用例、子 Agent 委派和问卷往返通过。以脚本模型参考服务运行，未复现原 x86_64 CI 失败。
- v0.4.2 标签的隔离 Maven 仓库验证通过。`tools/check-published-consumer.sh 0.4.2 local` 用发布坐标解析 BOM 和 AAR，四个独立消费工程的 Debug、经 R8 的 Release 和 `lintDebug` 全部通过。正式工件仍需在 Maven Central 可用后单独复验。
- GitHub 登录恢复后下载了 0.4.1 和 0.4.2 的原始 CI 测试报告。两个标签的 x86_64 API 35 都在 `SandboxTest.alpineSandbox_runsCommands_andSharesTheWorkspace` 首次执行外部命令时报告 `/bin/sh: can't fork: Function not implemented`。0.4.2 的报告仅此一例失败，arm64 API 35 同一用例通过。0.4.2 的公开 API 基线检查通过。仍需解决发布门禁中的沙箱故障。
- v0.4.0 的绿色 x86_64 CI 未执行 Alpine 沙箱用例，当时设备筛选只允许 arm64。现有报告无法证明 3.24.2 的 x86_64 运行正常，也无法单独归因于 3.24.4。已准备 v0.4.2 的原始测试 APK，继续用 x86_64 API 35 实跑单个沙箱用例。
- Ubuntu KVM 的 x86_64 API 35 Pixel 6 已复现发布 CI 的单项失败。对照测试仅将测试注入的镜像从 3.24.4 改为 3.24.2，两次都在同一断言处返回 `can't fork: Function not implemented`。镜像降级不能修复该故障。
- 在相同 Ubuntu API 35 x86_64 模拟器和 Alpine 3.24.4 镜像上，用 Termux PRoot v5.1.107.104 重建 x86_64 可执行工件后，原沙箱测试由失败转为 1/1 通过，覆盖外部命令、管道和工作区双向访问。源码固定到对应提交，项目保留 arm64 已验收的二进制。
- v0.4.3（`e0bf60e`）已推送；[发布运行](https://github.com/JuneLeGency/ai-elements-kotlin/actions/runs/48351871256) 的标签校验已通过。隔离 Maven 仓库中的 0.4.3 候选四个独立消费工程均通过 Debug、Release（R8）与 `lintDebug`。正式 Central 消费验收安排在发布运行成功之后。
- API 37 模拟器已启用真实 TalkBack 服务，由虚拟触屏发送双指向下滑动。流式滚动测试确认离开底部后当前段落位置保持稳定，点击「滚动到最新」恢复跟随，1/1 通过。用 `talkbackScroll=true` 可复跑同一路径；物理平板手势仍待单独验收。
- v0.4.3 第一次发布运行的 x86_64 沙箱用例已通过。Demo 54 例中 39 通过、13 跳过、2 失败，两个失败分别是离线浏览结束和审批弹窗等待超时。其他四个库模块无失败。首次失败的 XML 已留存，发布流程按原门禁重跑。
- 主干的离线浏览测试改用参考服务提供的固定页面，继续覆盖真实 WebView 导航、链接点击和截图。剪贴板审批测试先等待控制器发出实际审批状态，再定位虚拟列表里的按钮，依旧分别点击允许和拒绝。API 35 定向复测 2/2 通过、0 跳过。本次测试变更在 v0.4.3 标签之后提交。
- v0.4.3 第二轮发布的 x86_64 API 35 报告共 102 例，86 通过、16 跳过、0 失败。原先失败的 Alpine 沙箱、离线浏览和审批用例均通过，推理强度 HTTP 请求及无障碍滚动行为也通过。全套发布门禁已通过，已进入发布 job。
- [GitHub v0.4.3](https://github.com/JuneLeGency/ai-elements-kotlin/releases/tag/v0.4.3) 已正式发布。下载公开 APK 后核对为 `dev.ai.elements.demo`、versionName 0.4.3、versionCode 7。Central Portal 接收自动发布部署并进入 publishing，初次检查公开 BOM 仍为 404，继续等待正式工件可用。
- v0.4.3 正式工件已在 Maven Central 可用。按 0.4.3 发布清单下载的 107 个文件全部通过既定公钥验签。四个独立工程从 Central 解析正式 BOM 和 AAR，Debug、Release（R8）和 `lintDebug` 全部通过。首次 Gradle 解析发生临时 TLS 握手失败，第二次以相同 Maven Central URL 通过。
- 主干 AGenUI 对标批次的远程原生生成式 UI 7/7 通过。Demo 套件仅在剪贴板拒绝后的通用会话 UI 标记等待中失败；等待时控制器已退出忙碌状态。测试改为直接断言剪贴板工具的实际成功或拒绝状态，并保留界面结果检查。
- 后续发布使用插件的 `mavenCentralDeploymentValidation=PUBLISHED`，让 GitHub Release 等待 Central 部署进入 PUBLISHED。新配置的 Gradle 发布任务图已通过 dry run，本次已发布的 v0.4.3 标签不变。
- 从 GitHub v0.4.3 下载的公开 APK 通过 Android 签名校验，并在 API 35 模拟器上成功安装和冷启动到 `MainActivity`。安装后的包版本为 0.4.3、versionCode 7。
- 主干 `b7cc247` 的远程 CI 和 Pages 均通过。仪器报告 111 例，94 通过、17 跳过、0 失败。随后含任务与预约流程的 `36a12cb` 在本地 API 35 全套测试中 116 例，99 通过、17 跳过、0 失败。新预约、任务两种协议的四个实际点击用例和剪贴板允许/拒绝均通过。生成式 UI 本地总数取模拟器 TestRunner 的原始记录，同机工作区的 XML 随后被小米 12 附件定向测试替换。
- 任务流程候选 `e6294ff` 的远程 x86_64 API 35 回归为 114 例，97 通过、17 跳过、0 失败。AG-UI 和 AI SDK 的任务重试及审阅点击均通过。
- 主干 `36a12cb` 的远程 API 35 设备报告为 116 例，98 通过、17 跳过、1 失败。唯一失败是 `agUi_appointment_selectReviewConfirm` 在点击确认后等待回执超时；同次 AI SDK 预约、两条任务流程、审批和生成式 UI 模块均通过。本地相同提交的 AG-UI 预约通过，尚需区分服务端回执缺失与客户端渲染等待问题。
- 预约远程超时后，设备回归先按会话状态断言收到选时、核对及回执界面，再按实际 surfaceId 定位相应界面与按钮，分别报告数据缺失或显示失败。API 35 本地将 AG-UI 与 AI SDK 两条路径连续跑三轮，6/6 通过；尚未在本地复现原 x86_64 CI 的超时。
- 主干 `2539c4e` 的最新 x86_64 API 35 设备报告为 117 例，100 通过、17 跳过、0 失败；构建和 Pages 部署也通过。带分阶段断言的 AG-UI、AI SDK 预约均通过，任务回传、推理强度 HTTP 请求、流式无障碍滚动和来源附件组件也通过。PDF 选择器专项回归在本地 API 35 的 AG-UI 和 AI SDK 各通过一例，后续提交另走候选 CI。
- GitHub Pages 上的 A2UI 展示 Catalog 已实查可下载，JSON 与仓库文件一致。线上中英文生成式 UI 指南均链接到同一公开 Schema。
- PDF 回传候选 `851d76a` 的远程构建通过，设备报告 119 例：98 通过、19 跳过、2 失败。失败分别是 AG-UI 任务测试在等待会话结束后找不到先前滚动到的失败步骤，以及已有 PDF 阅读器用例等待第一页超时。任务回归改为先等目标卡片进入会话状态，再按其 surfaceId 定位；PDF 文档句柄改为后台打开，并等正在渲染的页面结束后释放。API 35 本地 PDF 首屏、翻页和关闭专项通过。
- 调整后本地 API 35 的 PDF 阅读器专项 1/1、两种协议的任务和预约 4/4 通过，UI 单测及 API 基线也通过。远程 x86_64 仍需按新提交复验。
- 主干 `21ad601` 的远程设备报告为 119 例，99 通过、19 跳过、1 失败。此前失败的 PDF 首屏、任务与预约回执均通过；唯一失败为 AI SDK 带理由拒绝后等待通用会话结束标记。目标测试现在等待真实工具拒绝状态和原理由，并校验历史记录保存。API 35 本地拒绝与分页专项 2/2 通过。
- 本地 `153adb0` 的 API 35 全量回归启用了两个系统选择器开关，120 例中 104 通过、16 跳过、0 失败。两种协议的 PDF 选择与回传、Playground JSONL 导入、AI SDK 拒绝理由和搜索分页用例均实际执行并通过。
- 按用户请求将主干 `153adb0` 的 Demo 覆盖安装到小米 17，设备确认版本 0.4.3（versionCode 7），通过 Wi-Fi ADB 冷启动到 `MainActivity`。
- 主干 `153adb0` 的远程构建与 x86_64 设备测试通过：120 例中 101 通过、19 跳过、0 失败。PDF 翻页、任务与预约回执、AI SDK 拒绝理由及分页均通过。首次 Pages 部署读取工件时未找到它；重试上传后，两份 `github-pages` 同名工件又导致部署失败。改用每次运行尝试的独立名称，并等待 GitHub API 返回该工件后再部署。现网仍可访问。
