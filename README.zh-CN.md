<div align="center">

<img src="docs/assets/logo.svg" width="64" height="64" alt="AI Elements 标志">

# AI Elements for Kotlin

**用 Jetpack Compose 构建 Android 聊天界面、应用内 Agent 和个人助理。**

[English](README.md) · [简体中文](README.zh-CN.md)

[![CI](https://github.com/JuneLeGency/ai-elements-kotlin/actions/workflows/ci.yml/badge.svg)](https://github.com/JuneLeGency/ai-elements-kotlin/actions/workflows/ci.yml)
[![Maven Central](https://img.shields.io/maven-central/v/io.github.junelegency/ai-elements-bom)](https://central.sonatype.com/artifact/io.github.junelegency/ai-elements-bom)
[![许可证](https://img.shields.io/badge/license-Apache%202.0-blue.svg)](LICENSE)
![Android](https://img.shields.io/badge/Android-minSdk%2024%20%2F%2026-3DDC84)
![UI](https://img.shields.io/badge/UI-Material%203%20Expressive-6750A4)

[中文文档](https://junelegency.github.io/ai-elements-kotlin/zh/) ·
[组件图册](https://junelegency.github.io/ai-elements-kotlin/zh/components/) ·
[风格对比](https://junelegency.github.io/ai-elements-kotlin/zh/guides/element-styles/) ·
[快速开始](https://junelegency.github.io/ai-elements-kotlin/zh/getting-started/choose/) ·
[API 参考](https://junelegency.github.io/ai-elements-kotlin/api/)

<img src="docs/assets/screenshots/landing-light-zh-CN.webp" width="219" alt="聊天、计划、代码和工具审批">
<img src="docs/assets/screenshots/tasks-dark-zh-CN.webp" width="340" alt="任务中心的提问、进行中的任务和未读结果">

</div>

从一个聊天界面开始，或者挑选单个组件接到现有后端。在本仓库中，UI 层只依赖 `ai-elements-chat`。模型客户端、工具和后台执行都可以按需添加。项目使用公开协议，是 [Vercel AI Elements](https://elements.ai-sdk.dev) 的 Compose 实现。

[组件图册](https://junelegency.github.io/ai-elements-kotlin/zh/components/)提供 **68 个带实图的场景**、可编译代码和 API 链接。上图由 Android 原生组件渲染，聊天界面来自模拟器，任务中心来自小米 17 Pro Max，均使用示例数据。

## 选择接入方式

| 应用需求 | 从哪些模块开始 | 指南 |
|---|---|---|
| 只展示界面或连接已有后端 | `ai-elements-ui`，按需添加协议适配器 | [聊天界面](https://junelegency.github.io/ai-elements-kotlin/zh/getting-started/pure-client/) |
| 在 Android 上运行 Agent 循环 | `harness-core` 和所需的工具 | [应用内 Agent](https://junelegency.github.io/ai-elements-kotlin/zh/getting-started/in-app-agent/) |
| 把工作交给后台，主对话继续聊天 | `harness-runtime` | [个人助理](docs/zh/guides/personal-agent.md) |

[三附件巡检示例](samples/published-consumer/inspection/README.md)可直接使用 Maven Central 0.7.0。执行 `tools/check-inspection.sh central` 验证单项补读、分组问答、独立写入审批与中断恢复。

0.7.0 新增[用户资料](docs/zh/guides/harness.md#user-profile)。称呼、语言、习惯和偏好可逐项授权给普通聊天和新助理任务。[独立示例](samples/published-consumer/identity/src/main/kotlin/UserPreferences.kt)只依赖 `harness-core`。

0.6.1 新增[助理人格](docs/zh/guides/harness.md#assistant-identity)。同一份档案可按直连模型与角色分别应用。已派任务保留原版本，切换人格不会复制笔记、注册工具或跳过审批。

Demo 的[记忆中心](docs/zh/guides/harness.md#memory-center)按连接、模型和凭证版本隔离笔记。旧笔记预览后由用户确认复制，新助理任务读取主笔记需要单独授权。独立示例 `memory` 仅引入 `harness-memory` 及其传递依赖。

可以单独授权[慢读取期间继续推理](docs/zh/guides/personal-agent.md#background-reads)。[角色与记忆指南](docs/zh/guides/harness.md#role-and-memory)说明系统提示词、子智能体指令、持久笔记与写入审批的边界。

0.6.1 提供[并行读取与步骤恢复](docs/zh/guides/personal-agent.md#tool-steps)。同一模型步骤中，获准的独立读取可以并发执行。断线后手动重启任务，满足条件时从上一个完整保存的步骤接续。

开发版 Demo 可从一句目标[自主拆解整数费用](docs/zh/guides/personal-agent.md#parallel-goal)。确认恢复后可在汇总前增加独立验算，回执工具只汇总已核验的费用项。

开发版任务中心加入[来源核验](docs/zh/guides/personal-agent.md#evidence-task)。搜索定位候选链接，经确认读取网页，与内置指南比对，进程重开后复用已完成的检索。 核验时标出疑似转载和引文日期差异。证据不足时可申请再读一页。

开发版 [`TaskRuntime.submitFromMessage`](docs/zh/guides/personal-agent.md#run-consent) 将原始消息 ID 与任务一起保存。后台任务完成或重新打开会话后，Demo 仍保留用户气泡。排队追问会单独显示。

增加可选最终文本检查，工具结束但没有答复时不再误报聊天任务完成。

开发版允许宿主为每次委派选择等待方式，也可[独立使用等待组件](docs/zh/guides/personal-agent.md#conversational-handoff)。

可选的直连流结束检查在派发工具前阻断缺失结束信号的请求。

直连模型明确报告输出达到上限时，保留片段和用量，不执行该步待处理的本地工具。

可选的回执 ID 关联原始任务轮次，回执换语言或乱序不影响对应关系。

开发版 `harness-planning` 提供[可恢复工作流](docs/zh/guides/personal-agent.md#goal-workflow)，不依赖 UI 或任务运行时。

[自主只读目标](docs/zh/guides/personal-agent.md#interpreted-goal)使用宿主批准的工具目录、已核对的回执和单独的模型验收。

开发版成果卡适配窄屏和大字号。[WebPreview](docs/zh/components/generative-ui.md) 在尺寸变化时保留页面，更换内容时重置历史。模型生成的任务文件由 Demo 单独离线预览。

开发版个人助理可以[在任务中心找回成果、对比版本、离线运行网页和保存副本](docs/zh/guides/personal-agent.md#task-files)。

开发版 Demo 选择个人助理后，普通发送会把支持委派的文字交给后台。在[原会话直接审批或补充输入](docs/zh/guides/personal-agent.md#human-feedback)，点开进度或结果可查看工具历史。可选择[对话式回报、独立验收与记忆联动](docs/zh/guides/personal-agent.md#autonomous-review)。可开启[分阶段验收](docs/zh/guides/personal-agent.md#staged-goals)，次日复核并提出下一步建议。可从所选执行轮次[新建持续目标](docs/zh/guides/personal-agent.md#dependent-goals)。输入「汇总任务」可[查看异常、选择任务及修改目标](docs/zh/guides/personal-agent.md#coordination)。`harness-runtime` 提供限次查单、人工批准单次复查及结算数据清理，WorkManager 调度按需接入。详见[撤权、对账与可靠投递](docs/zh/guides/personal-agent.md#effect-delivery)。

开发版只读目标可在证据不足时追加一步，并在宿主允许时修正失败的只读参数。

`harness-runtime` 可选启用[任务模型预算](docs/zh/guides/personal-agent.md#task-spend)。宿主配置单价，发出请求前预留额度，执行后按原轮次查看估算。

0.6.1 支持[模型路由与受控回退](docs/zh/guides/harness.md#model-routing)。可按请求能力选择模型，在明确授权且首个请求被拒绝时最多切换一次。

**共存与切换 · 0.7.0**　通过 [`ExecutionMode`、`ConversationRouting` 与 `TaskRouter.conversationBackend`](docs/zh/guides/personal-agent.md#coexistence-switching) 让同一会话在传统应用内 Harness（`INLINE`）、后台任务（`BACKGROUND`）和自动路由（`AUTO`）之间平滑切换（已在 [`samples/personal-agent`](samples/personal-agent) 演示）。`AgentProgress.of(taskView)` 为后台任务接入默认脱敏的 Android 16 Live Updates，`A2uiAction.displayText()` 支持任务内隔离的 A2UI 卡片动作，新增宿主路由重载 `VoiceMode(..., onSend)` 统一语音与键盘派单。阶段 F 已补齐公共 HTTP 原语（`ProviderSupport`）、图像生成（`OpenAiImageGeneration`）、向量检索/重排（`OpenAiEmbeddings`/`VectorKnowledge`/`HttpReranker`/`withRerank`）、文档解析/视觉 OCR（`TextDocumentParser`/`OpenAiVisionOcr`）以及语音识别/合成（`OpenAiTranscription`/`OpenAiSpeechSynthesis`），均零新增依赖且无库级 `INTERNET` 权限。

**[主动汇报](docs/zh/guides/personal-agent.md#task-wakeups) · 0.7.0**　单独授权后按会话合并任务状态，遵守静默时段与费用预算。

通过[五项本地修复评测](docs/zh/develop/testing.md#adaptive-eval)对比工具协作、恢复和模型用量。

[只读补查](docs/zh/guides/personal-agent.md)可在宿主明确允许的范围内替换失败的读取，保留原验收条件。

[首次使用 Demo](docs/zh/develop/demo-app.md#first-chat) 时可体验离线示例，或直接从聊天连接模型。

[修复依赖](docs/zh/guides/personal-agent.md#coordination)时只需替换失效项，已确认的结果保留原顺序。

开发版支持[中断后继续使用已保存的文件](docs/zh/guides/personal-agent.md#workspace-recovery)。若文件已提交但回执尚未保存，Demo 自动核对写前指纹、原工具调用和文件内容，再由用户选择引用。新入队的后台文件请求会保留原版本，派发前复核授权和文件。

开发版[执行详情](docs/zh/guides/personal-agent.md#run-progress)支持流式 Markdown、离线 Mermaid 图表、全屏缩放控件和模型返回的思考摘要。在 Demo 中点链接图标引用工具结果，长按图标查看操作说明。会话与执行设置收在「对话选项」。

开发版支持[引用消息、工具结果、任务和文件版本](docs/zh/guides/elements.md#prompt-references)，工具卡可按语义展示摘要。

开发版支持通过 `deduplicateBackgroundMessages` [按原消息去重显式后台委托](docs/zh/guides/personal-agent.md)。模型主动委派可用 `TaskRouter.backgroundCapability` 防止重复接单。

开发版可在向用户提问前使用 [`TaskRouter.hasReadResults`](docs/zh/guides/personal-agent.md) 检查本轮是否已获授权并读过指定任务的结果。长报告可用 `withRequiredResultPages` 同时限制单份和总页数。可用 `withToolPrerequisite` 在申请审批和实际调用工具前检查前置条件。

开发版支持用 `TaskOutbox.confirmLocalDelivery` [核对已写入的本地回报](docs/zh/guides/personal-agent.md)，避免确认中断后重复投递。

开发版可用 `LocalConversationAlignment` [设置短对话顶部、居中或底部对齐](docs/zh/guides/customizing.md)。
开发版支持[按回执 ID 定位](docs/zh/guides/customizing.md)，宿主无需计算列表行号。
可信本地编辑工具可使用 `LocalApprovalTextArgument` [在审批卡显示待写入原文](docs/zh/guides/customizing.md)。

开发版可用 `decideFromSnapshot` 与 `answerFromSnapshot` [绑定当前展示的审批与表单](docs/zh/guides/human-in-the-loop.md)。

开发版支持[统一时间线、工具定位和结果操作](docs/zh/guides/elements.md#agent-timeline)。纯 UI 应用可单独接入。

开发版 UI 组件 `InputDraftCard` 支持[在多个待办间切换时保留未提交的回答](docs/zh/guides/human-in-the-loop.md)。

**人工回传 · 0.7.0**　主会话可[实时观察待处理事项和决定](docs/zh/guides/personal-agent.md#human-feedback)。原任务接收用户回答，主模型下一回合可只接收状态回执。

**0.7.0**　经典对话和个人助理都能[点开后台执行过程](docs/zh/guides/personal-agent.md#run-progress)。可展开工具卡查看进度，结束后仍停留在同一轮的只读记录。

**任务历史**　追问后仍可点开[原轮次报告](docs/zh/guides/personal-agent.md#run-history)，回看当时的工具调用、结果和内嵌截图。

**工具与上下文** 支持[精简模型历史](docs/zh/guides/harness.md#history-window)、[按授权检索历史](docs/zh/guides/harness.md#conversation-search)、[按需工具发现](docs/zh/guides/harness.md#tool-search)和[工具调用循环检测](docs/zh/guides/harness.md#tool-loop-detection)。

**0.7.0** 支持在聊天中检索资料、审批网页阅读，并在后台任务报告中核对来源。[下载 Demo](https://github.com/JuneLeGency/ai-elements-kotlin/releases/tag/v0.7.0)，选择离线模型，在「设置 → 本机智能体 → 网页阅读与知识库」打开「检索内置指南」，发送 `search_knowledge {"query":"TaskRuntime"}`。无需 API Key。

[搜索时间与失败处理](docs/zh/guides/harness.md#search-provenance)涵盖博查、可选调用观察和域名限制。[独立调度](docs/zh/getting-started/installation.md#background-work)支持逐次执行回执。

## 离线体验个人助理

连接一台 Android API 26 或更高版本的设备或模拟器，在仓库根目录运行以下命令。

```bash
./gradlew :samples:personal-agent:installDebug
```

打开[独立示例](samples/personal-agent)，点 **Save a note in the background**。回到主对话问 `What is 12 * 8?`，应收到 **96**。此时 **Inbox** 里的笔记写入仍在等待你确认。整个过程无需服务端或模型密钥。

## 选择研究能力

按需安装[联网搜索](docs/zh/guides/harness.md#web-search)、[网页阅读与知识检索](docs/zh/guides/harness.md#research-tools)，也可选择 [Responses 原生搜索](docs/zh/guides/harness.md#hosted-search)。用户自行配置密钥，后台使用单独授权。现有远程和应用内连接无需迁移。

已有任务引擎时，把状态映射为 `AgentTaskView` 即可展示任务列表。在 Demo 的「设置 → 后台运行检查」查看本机引导并执行离线自测。普通 Android 后台检查可以直接引入 [`ai-elements-scheduler-bom` 和 `ai-elements-scheduler`](docs/zh/getting-started/installation.md#background-work)。定时运行 Agent 使用 `harness-scheduler`，需要任务中心时再添加 `harness-scheduler-runtime`。详见[模块分层](docs/zh/concepts/architecture.md)。

## 安装

```kotlin
dependencies {
    implementation(platform("io.github.junelegency:ai-elements-bom:0.7.0"))
    implementation("io.github.junelegency:ai-elements-ui")
    implementation("io.github.junelegency:ai-elements-core") // AG-UI, AI SDK, model APIs
}
```

只用界面时可以省去 `ai-elements-core`。依赖仓库中添加 `google()` 和 `mavenCentral()`。
[安装指南](https://junelegency.github.io/ai-elements-kotlin/zh/getting-started/installation/)列出所有模块、minSdk、desugaring 和实际验证的工具链。
界面使用 Compose 1.13.1 和 Material 3 1.5.0。可选的 Google A2UI 渲染器依赖 AndroidX A2UI 1.0.0-alpha03。
从首个公开版本起保留稳定 public API，0.x 同样适用，详见[兼容性承诺](https://junelegency.github.io/ai-elements-kotlin/zh/develop/api-compatibility/)。

## 从一个界面开始

```kotlin
AiElementsTheme {
    Chat(rememberChat { approver ->
        AgUiBackend("https://agents.example.com/api/agui", approver = approver)
    })
}
```

[快速开始](https://junelegency.github.io/ai-elements-kotlin/zh/getting-started/pure-client/)包含 imports、Android 权限、可运行的参考服务和 ViewModel 接法。
参考服务的脚本模型不需要 API key。

## 完整交互流程

输入 → 计划与推理 → 工具审批 → 设备端执行 → 流式回复。来自 Android 模拟器的真实录屏，使用确定性的离线演示 Agent；不需要模型密钥。

<p align="center">
<img src="docs/assets/workflows/agent-flow-zh-CN.gif" width="320" alt="完整交互流程">
</p>

## 组件效果

在 Demo 的**设置 → 外观 → 组件样式**或**组件**页的调色板里，可以切换[素雅、花漾、墨线、雾面](https://junelegency.github.io/ai-elements-kotlin/zh/guides/element-styles/)。库默认延用原有外观。

| 工具与审批 | 原生生成式界面 | 开发者工具 |
|:---:|:---:|:---:|
| ![工具调用](docs/assets/components/tool-calls.webp) | ![A2UI 表单](docs/assets/components/a2ui.webp) | ![终端输出](docs/assets/components/terminal.webp) |
| [工具组件](https://junelegency.github.io/ai-elements-kotlin/zh/components/tools/) | [生成式界面](https://junelegency.github.io/ai-elements-kotlin/zh/components/generative-ui/) | [开发者工具](https://junelegency.github.io/ai-elements-kotlin/zh/components/developer-tools/) |

还包含[对话控件](https://junelegency.github.io/ai-elements-kotlin/zh/components/conversation/)、[Markdown 与图表](https://junelegency.github.io/ai-elements-kotlin/zh/components/content/)、
[附件媒体](https://junelegency.github.io/ai-elements-kotlin/zh/components/attachments-and-media/)、[语音](https://junelegency.github.io/ai-elements-kotlin/zh/components/voice/)和[工作流画布](https://junelegency.github.io/ai-elements-kotlin/zh/components/workflow/)。

支持 AI SDK、AG-UI、MCP/MCP Apps、A2A、ACP、A2UI 和 Agent Skills。
可选端侧能力包括文件、计划、记忆、命令/沙箱、浏览器、设备、语音和后台计划任务。
[比较接入方式](https://junelegency.github.io/ai-elements-kotlin/zh/getting-started/choose/)。

在 Demo 的**组件**里打开**零钱管家**，可以切换区间、查看资产小计和模拟处理存单到期。**预约**演示了筛选、选时和确认。两者都使用 [A2UI 交互卡片](docs/zh/guides/generative-ui.md#从模型输出到可交互卡片)，还可以添加[原生轮播](docs/zh/guides/generative-ui.md#轮播-catalog)。

0.6.1 支持[交付前复核授权](docs/zh/guides/personal-agent.md#delivery-check)。可用本地 Maven 制品验证[文档助理](samples/published-consumer/documents)和[巡检站点](samples/published-consumer/sites)。

[Shell](docs/zh/guides/harness.md) 在读取时限制双流保留量。PRoot 命令默认需要审批。

## 运行与验证

```bash
./gradlew :demo:installDebug
./gradlew apiCheck testDebugUnitTest lintDebug
tools/check-published-consumer.sh
tools/build-docs.sh
```

库源码、Demo、samples 与中英文 GitHub Pages 站点都在同一个仓库。
进一步阅读[测试](https://junelegency.github.io/ai-elements-kotlin/zh/develop/testing/)、[贡献指南](https://junelegency.github.io/ai-elements-kotlin/zh/develop/contributing/)、
[发布流程](https://junelegency.github.io/ai-elements-kotlin/zh/develop/releasing/)、[更新记录](CHANGELOG.md)和[项目进度](https://junelegency.github.io/ai-elements-kotlin/zh/project/roadmap/)。

## 许可证与安全

主库使用 Apache-2.0，见 [LICENSE](LICENSE) 和 [NOTICE](NOTICE)。
可选 harness-sandbox-proot 把 PRoot（GPL-2.0）作为独立可执行文件打包，附带[独立 NOTICE](harness/harness-sandbox-proot/NOTICE)。
漏洞报告请遵循 [SECURITY.md](SECURITY.md)。
