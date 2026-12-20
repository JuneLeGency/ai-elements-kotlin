# 0.7.0 发布候选与审查记录

2026-12-20 · 基于开发分支 `feat/tool-billing-and-reconciliation`（`40987b0`，开发版 `0.6.2-SNAPSHOT`）对照 [GOAL.md](../GOAL.md)、[发布指南](../docs/develop/releasing.md) 与 [0.6.1 发布记录](release-0.6.1.md)。

## 接手复核

维护者要求审查修复后合入主干并发布 0.7.0。审查范围为 `de73486...ea49975` 的 50 个提交。下方盘点为接手前的历史基线。

- 对账按类型和匹配键分组，重复记录保留差异，不写回含糊金额。模型对账使用持久化的计费记录 ID。预算面板显示费用，账单导入由宿主负责。
- 复核计费凭证、账本状态、撤回关联的旧值、向量索引归属与语音草稿隔离。以 0.7.0 为验证坐标。与 0.6.1 比对所有公开 API，单列 Compose 内部生成的方法。
- 主干 CI 通过后才推送标签。发布任务将等待 Central 的时间从默认 15 分钟延长至 40 分钟，保留 PUBLISHED 验证。超时先核对原部署，避免重复提交。

审查修复后的本地验证记录

- 对照 `v0.6.1` 的 27 份 API 清单，4,986 条变为 5,863 条，新增 879 条，移除 2 个 `ComposableSingletons$VoiceModeKt` 编译器生成的 lambda 方法。原有语音入口保留。
- 根工程 615 项，544 通过、71 条件跳过。发布脚本 8 项、参考服务 5 项通过。单独核对设备用例、隔离 Maven 消费者及线上结果。

- 下游个人助理样例从隔离 Maven 仓库同时读取两种账本，校验重启后的匹配、净差额和重复导入。Demo 执行记录展示所选轮次的工具费用。
- 小米 12 Pro API 35 使用独立应用 ID 验证 7 个运行时场景及两次独立启动的进程恢复。覆盖审批前后费用、重复答复、凭证轮换与跨轮交付。界面自动化由模拟器验证。费用测试使用本地回环和样例搜索，不代表真实厂商账单。

- [里程碑与实测矩阵](../docs/zh/project/milestones.md)记录双模型各三轮、Android 界面切换和小米 12 Pro 的 WorkManager 延迟运行结果。合成验证码用例单列模型拒答，未用额外一轮的成功覆盖历史结果。测试在发布候选 `3f1d633` 的产品代码上完成，后续仅补充测试与文档。

- 进程退出对照中，模拟器由系统唤醒，小米验收包系统状态为 `readyNotRestrictedInBg=false`。后者经手动启动后补跑一次，不作为无人值守冷启动通过。未修改厂商后台授权。精确定时、锁屏长期保活不在本次交付承诺之内。

## 1. 相对 `v0.6.1` 的已完成范围（可进入 `0.7.0`）

- **公开 API 兼容性**：对照 `v0.6.1` 全部 27 份 `api/*.api` 基线，**零公开 API 删除**，纯新增 792 行声明（`ai-elements-genui`、`ai-elements-ui`、`harness-core`、`harness-knowledge`、`harness-memory`、`harness-runtime`、`harness-speech`；`ai-elements-ui.api` 中两行 `-` 仅为 Compose 编译器内部 `ComposableSingletons$VoiceModeKt` lambda 哈希变化）。
- **个人上下文与长期记忆闭环**：
  - `harness-core`：`UserProfile`、`AgentHarness.backendWithUserProfile`（按接收方显式确认、撤回与隔离）。
  - `harness-memory`：`MemoryReview`、`FileMemoryLedgerStore`（`fd.sync()` + `ATOMIC_MOVE` 遗忘指纹账本）、`MemoryConsolidator`（零工具、引用原文校验、`<`/`>` 转义、预认领防重复计费）；`FileMemoryStore` 补齐 `Memory.normalize` / `canonicalPath` 边界校验与 `fd.sync()` + `ATOMIC_MOVE` 落盘。
- **个人助理与传统 Harness 共存**：
  - `harness-runtime`：`ExecutionMode`、`SendTarget`、`ConversationRouting`、`TaskRouter.conversationBackend`（单会话实时切换 `INLINE` / `BACKGROUND` / `AUTO`，`DataPart` 与尾部消息守卫、新轮次自动 `detach`）、`FileBackgroundToolResults`（跨轮次后台工具投递）、`FileToolSpend` & `reconcileUsage`（工具独立计费与厂商账单对账）、`TaskWakeups`（主动简报，已补齐零工具异常事件快速失败）、`humanFeedback` 与只读 `runProgress`。
  - `samples/personal-agent`：实时演示 `Inline` / `Background` / `Auto` 三模式切换。
- **阶段 E 上下文治理**：`ToolOutputCompaction`、`HistorySummaryCache`、`withHistoryCompaction`、`summarizeHistoryWithModel`。
- **阶段 F 多模态与检索提供商（零新增依赖、零库级 `INTERNET` 权限）**：
  - `harness-core`：`ProviderSupport`（`ProviderEndpoint`、`ProviderHttp` 支持 `postJson` / `postBytes` / `postMultipart`）、`OpenAiImageGeneration`。
  - `harness-knowledge`：`OpenAiEmbeddings`、`VectorKnowledge`、`HttpReranker`、`withRerank`、`TextDocumentParser`、`OpenAiVisionOcr`。
  - `harness-speech`：`OpenAiTranscription`、`OpenAiSpeechSynthesis`。
- **后台交互、生态与安全加固（P1–P4）**：
  - `ai-elements-ui` & `ai-elements-notifications`：`AgentProgress.of(AgentTaskView, includeContent = false)` 脱敏 Live Updates 投影、4 语言 `ai_notif_approval_generic`、Demo `PersonalTaskService` 多任务优先级与绑定 `(taskId, runId)` 的应用级 `Stop` 取消生命周期。
  - `ai-elements-genui` & Demo：`A2uiAction.displayText()`、任务内 `(taskId, runId)` 隔离的 `a2uiRenderer`。
  - `ai-elements-ui` & Demo：宿主路由重载 `VoiceMode(..., onSend)` 与 `ChatScreen.submitVoice` 统一派单。
  - `harness-sandbox-proot`：`AlpineSandbox.extract` 硬链接解析期 + 拷贝期双次 `canonicalPath` 防穿越与 5 项 JVM 单测（`AlpineSandboxExtractTest`）。
  - 文档与 `NOTICE`：全部 27 个发布库 Dokka 零未解析链接告警；47 对双语页面通过校验；P4 宿主厂商界面适配模式已写入双语 [notifications.md](../docs/zh/guides/notifications.md)；`NOTICE` 与 `gradle/libs.versions.toml` 核对一致（`jsoup 1.24.1`、`PRoot`、`talloc 2.4.3`、`cmp-mermaid` 等）。

## 2. 已有验证基线

| 维度 | 最近已验证结果 |
|---|---|
| 离线 CI 等价构建 | `acf18e0` 上 `testDebugUnitTest`（590 项：**519 通过、71 跳过、0 失败**）、3 个独立示例构建、`apiCheck`、`lintDebug`、`:demo:assembleRelease`（含 R8）全部通过。 |
| 增量加固复测 | `d05f633`–`40987b0` 上 `AlpineSandboxExtractTest` **5/5**、`harness-memory` **27 项（26 通过、1 跳过、0 失败）**、`harness-runtime` **136 项（127 通过、9 跳过、0 失败）**、`:demo` JVM **25 项（21 通过、4 跳过、0 失败）**、`server/` Python **5/5** 全部通过。 |
| 隔离 Maven 消费者 | `tools/check-published-consumer.sh 0.6.2-local-durability` 通过：27 个库、2 个 Maven 组、2 个 BOM、15 个独立消费应用（`checkLayers`、Debug、R8 Release、`lintDebug` 与 **37/37** 消费端单测）。 |
| 真机与模拟器实测 | 双实体设备 A2A 交接（小米 12 Pro ↔ 小米平板 6S Pro，双向 7/7 阶段）；小米平板 6S Pro Android 16 `AgentRunNotificationsTest` **4/4**；小米 12 Pro `BackgroundToolDeliveryTest` **2/2**（`0.484s`）及阶段 F 回环套件；`Pixel_9` API 36 `PersonalAgentSampleTest` **2/2** 与 `PersonalTaskA2uiTest` **1/1**；Ubuntu RTX 5090 `LiveQwen4Test` **4/4**。 |
| 文档与发布脚本 | `check-docs.py`（96 指南页、27 API 模块）、`check-doc-parity.py`（47 对页面）、`build-component-docs.py --check`（10 组 68 个组件）通过。`validate_release.py` 已补齐 `ai-elements-scheduler-bom`、`-SNAPSHOT` 残留与中英首页下载链接校验。 |

## 3. 正式发布 `v0.7.0` 前必须完成的阻塞项

1. **分支收敛与推送**：本地 `main` 当前领先 `origin/main` 2 个提交（`19e8d27`、`de73486`），需先与 `feat/tool-billing-and-reconciliation`（`40987b0`+）合并进 `main` 并推送（建议走 PR 并等待 `ci.yml` 通过）。
2. **版本号与文档切换**（`validate_release.py v0.7.0` 强校验）：
   - `gradle.properties`：`VERSION_NAME=0.6.2-SNAPSHOT` → `VERSION_NAME=0.7.0`。
   - `demo/build.gradle.kts`：`versionCode = 10` → `versionCode = 11`。
   - `CHANGELOG.md` & `docs/zh/project/changelog.md`：将 `## (unreleased)` / `## 开发中` 收口为唯一 `## 0.7.0` 正式标题。
   - `tools/doc-snippets/installation-dependencies.gradle.kts`、`README.md`、`README.zh-CN.md`、`docs/getting-started/installation.md`、`docs/zh/getting-started/installation.md`、`docs/getting-started/faq.md`、`docs/zh/getting-started/faq.md`、`docs/getting-started/in-app-agent.md`、`docs/zh/getting-started/in-app-agent.md`：统一 BOM 版本为 `0.7.0`，清除全部 `0.6.2-SNAPSHOT` 叙述。
   - `docs/index.md` & `docs/zh/index.md`：APK 下载与标签链接切至 `v0.7.0` / `ai-elements-demo-0.7.0.apk`。
   - `docs/guides/harness.md`、`docs/zh/guides/harness.md`、`docs/guides/personal-agent.md`、`docs/zh/guides/personal-agent.md`：将 `0.6.2-SNAPSHOT` 新增特性版本说明改为 `0.7.0`。
3. **正式候选提交上的门禁验收**（参考 [releasing.md](../docs/develop/releasing.md)）：
   - `python3 tools/validate_release.py v0.7.0`
   - `verify.yml` 全量：含 Linux 环境 Shell 测试、API 35 x86_64 干净模拟器完整 `connectedDebugAndroidTest` + `background-work` / `inspection` Android 测试 + `tools/check-android-test-results.py`、`tools/check-published-consumer.sh 0.7.0`、`tools/build-docs.sh`（需安装 `zensical` 或由 CI 运行）及 R8 Release APK。
4. **签名与发版注意事项**：
   - 打 `v0.7.0` 标签前确认 `git merge-base --is-ancestor HEAD origin/main` 且主分支 CI 全绿。
   - 参考 `0.6.1` 经验：若 `publishAndReleaseToMavenCentral` 在 Central `PUBLISHING` 状态超过 900 秒超时，保留部署 ID 并先查 Central 状态，**切勿重复上传同一版本号**。
   - 发布完成后执行 `tools/check-published-consumer.sh 0.7.0 central`，核验 GitHub Release APK 附件与 GitHub Pages 站点，再切回下一开发快照 `0.7.1-SNAPSHOT`。

## 4. 非阻塞 / 顺延至 `0.7.0` 之后的事项

以下事项在 [GOAL.md](../GOAL.md) 中已明确单列，不阻塞 `v0.7.0` 发布：

- 阶段 D2 原生搜索扩展（Gemini / Anthropic 内置搜索，依赖真实云端 API Key）。
- 商业云端模型与第三方搜索提供商全量实测（OpenAI / Anthropic / Gemini / Brave / Tavily / Firecrawl 等）。
- 厂商长期后台保活压测与可选厂商灵动岛真机适配（仓库不含私有 API；若授权测试设备 `e49d82e0` 可单独补测）。
- PhoneUse / 实时看屏 / 手机操控扩展模块评估（详见 [realtime-interaction.md](realtime-interaction.md)）。
- 操作系统级硬沙箱隔离证明（独立 UID、只读 rootfs、强制禁网与后代进程组全回收；PRoot 当前诚实保持 `isolated = false`）。
