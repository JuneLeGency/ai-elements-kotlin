# GOAL — 持续开发总纲（防跑偏）

本文件是这个项目的**唯一目标来源**。每次动手前先读它，每完成一步回来对照。
进度与状态记录在 [docs/project/roadmap.md](docs/project/roadmap.md)，硬性规约在 [AGENTS.md](AGENTS.md)。
三者冲突时，优先级依次为：AGENTS.md（规约）→ GOAL.md（目标）→ ROADMAP.md（进度）。

---

## 0. 首要产品定义 · 分层、按需组合、独立接入

**同一套开源 Kotlin / Compose 库支持三种平等的接入方式。** 开发者可以只拿一个 UI 组件接自己的后端，可以在应用内组合传统 Agent，也可以按需增加独立任务、主动服务和跨端接续。每种方式都应有简短、可编译、可运行的入口。应用拥有自己的导航、主题、授权、数据和生命周期。

每次新增功能，先确定最小消费方，再按[模块表](#31-maven-组与-artifact)决定代码和依赖归属。以下条件与公开协议和已发布 API 兼容要求共同构成合并门槛。

- 展示层只认识中立模型。仅渲染任务的应用可以直接构造 `AgentTaskView`；执行记录、策略和恢复游标由执行宿主管理。
- 传统 Agent、WorkManager 调度均可独立接入。高级能力通过可选库组合；多个能力的集成代码放到桥接模块或宿主。BOM 只约束版本。
- Demo 与独立示例使用公开库 API。通用能力要能在不复制 Demo、不引入无关依赖的情况下复用。跨进程通信遵循公开协议。
- 涉及分组、依赖或公共模型时，核对模块表、API 基线、发布描述及独立消费者实际解析图。用 `tools/check-published-consumer.sh` 验证，保留 UI 分层测试和每种接入方式的构建记录。

---

## 当前目标 · 可组合的端侧 Agent

让任何 Kotlin / Compose 开发者都能用同一组开源组件快速组装传统 Agent 和个人助理。应用可独立选择模型、工具、交互组件、任务存储和执行宿主。以无密钥可运行的样例、独立 Maven 消费者、真实 Android 交互与故障恢复测试衡量接入成本和可靠性。

交付范围包含计划 A–F 的全部功能。端侧异步委派、任务中心和个人助理交互先行，接着完成自动路由、分层记忆、预算与资源调度、事件触发、主动交付和跨设备接续。保留经典调用方式和已发布 API。独立消费者与故障演练全部过关后才能关闭总目标。详见[实施计划与验收场景](design/personal-agent-plan.md)。

第二轮已通过本地构建、分层检查、模拟器测试和模拟器与平板的双端验证。双实体设备漫游、厂商长期保活及正式发布独立跟踪。详见[验证记录](design/personal-agent-plan.md)。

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
| | `ai-elements-ui` | Compose 组件、主题 | chat |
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
| `io.github.junelegency.harness` | `harness-core` | `AgentHarness`：模型 + 能力组合成 `ChatBackend`，本地/远端子 Agent，`maxDepth`；`ModelBinding` 适配任意 provider | ai-elements-core |
| | `harness-runtime` | 任务调度、路由、执行预算、持久化、审批和交付回执 | harness-core |
| | `harness-filesystem` | 工作区 + SAF 挂载目录；`read_file` `write_file` `edit_file` `list_directory` `search_files` `find_files` `create_directory` `file_info` | harness-core |
| | `harness-shell` | `run_command` `start_command` `check_command` `stop_command`；可插拔 `ShellRuntime` | harness-core |
| | `harness-sandbox-proot` | Alpine Linux：上游 proot 以独立进程运行，rootfs 首次使用时下载；GPL-2 二进制单独成包 | harness-shell |
| | `harness-memory` | `write_memory` `read_memory` `delete_memory` `search_memory` | harness-core |
| | `harness-planning` | `write_plan` `read_plan` `add_task` `update_task_status(es)` `remove_task` | harness-core |
| | `harness-browser` | WebView 浏览、页面读取和操作 | harness-core |
| | `harness-device` | 剪贴板、日历、联系人、通知、定位、闹钟（运行时权限） | harness-core |
| | `harness-speech` | 朗读（TextToSpeech）；语音输入由 UI 的 `SpeechInput` 负责 | harness-core |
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

1. W1 收尾：AI SDK 和 AG-UI 的 fixture 测试，MCP 测试（fixture 加 live）。
2. W4 的 `Subagent` 组件，以及 `ToolCall` 的 title 和进度显示。
3. W5 第一阶段：后端选择加 MCP、Skills、Agents 设置页，内置技能；模拟器 E2E。
4. W6 包分层重排（在功能稳定后、Harness 组开工之前完成，避免二次迁移）。
5. W2b Harness 组：filesystem → memory → planning → shell → sandbox-proot → browser → device → speech → scheduler。
6. `ai-elements-koog` 适配。
7. W5 第二阶段：内置 Harness 模式全能力 E2E；真机（手机和平板）验证。
8. W6 发布质量收尾。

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

> 以本文件第 0 节为首要产品定义。纯 UI、传统 Agent 和个人助理都能独立接入，按需组合并用真实 Maven 消费工程验收。只用公开协议
> （AI SDK 6 / AG-UI 1.0 / MCP 2026-07-28 / A2A 1.0 / Agent Skills），先查生态、用官方 SDK、不造轮子；
> 服务端基于 Pydantic AI + Harness 最新版，端侧能力与 Harness 同构；支持「纯前端」（类 Codex/Claude App）和
> 「内置 Kotlin Harness」（独立 group，多个 artifact，覆盖 OpenMinis 能力，重新实现）两种形态；
> 合理的模块和包分层；Subagent 等组件补齐，UI 精致；每项都要在模拟器和平板上用真实链路验证，
> 并在 docs/project/roadmap.md 记录进度与决策。
