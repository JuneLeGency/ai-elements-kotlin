# 更新记录

## 开发中

- 新增独立 UI 组件 `AsyncReply`，运行时支持限次验收和动态资源容量。Demo 持续目标可选择独立复核、自动校正和版本绑定的记忆偏好。

- 新增多阶段原子提交、依赖修复分析。Demo 支持按需分阶段验收、次日复核、失败重规划和下一步建议。

- 新增 `TaskDependencies` 绑定前置任务轮次。Demo 支持持续目标、综合前确认、模型提出修改建议和主会话回报脱敏。

- 任务运行时支持按授权传递多份结果和确认后替换目标。Demo 在主会话分组汇总结果、提示异常，并在追问目标不明确时要求选择。

- 原会话直接批准、拒绝或回答后台任务，支持切换多个待办。新增 `interactionFor`、`decideFromParent` 与 `answerFromParent`，沿用任务中心的决策检查点。主模型的人工反馈只包含状态回执。重启后旧请求失效。

- 通过 `EffectJournal.checkDue` 限次核查原单，按需使用 `EffectRecoveryWorker` 定时唤醒。通过 `reviewOnce` 批准一次只读复查。清理结算数据后仍保留防重指纹。首次写入后旧版无法读取新账本。键盘展开时仍可使用任务快捷入口。

- `harness-runtime` 新增 `guardedTaskPolicy`、`EffectJournal` 和 `deliverReconciled`。待投递快照不再由各个句柄独立缓存。Demo 选择个人助理时默认后台执行，切回经典对话后默认前台执行。

- 修复嵌套布局中发送消息时会话滚动可能触发重复测量的问题，改为在下一次布局时定位到最新消息。

- `harness-planning` 新增 `GoalInterpreter`，任务中心接入自主只读目标。重复读取合并，正面结论要求当前回执有效。

- 增加 `begin` 和 `advance`，根据已核验的结果追加调查或修正已确认失败的只读调用。新版任务沿用三次读取上限。

- 正式 Demo 任务中心支持 2–6 个计算子任务、可视化依赖、角色和同一连接的授权备用模型。可展开历次工具记录，按需请求恢复建议，确认后继续未完成步骤。兼容原双分支任务。

- 新增费用自主拆解。计算器核对每项回执，确认恢复后可插入复核步骤，最终在本地汇总，无需额外模型请求。

- `harness-planning` 新增可恢复工作流、固定参数读取与有界候选验收。费用验算和来源核验已接入。旧计划迁移到新工作流时需由宿主重建依赖。

- 任务中心新增来源核验，支持检索改写、网页审批、回执复用及可追溯的原文比对。
- 来源核验可识别疑似转载和引文日期差异，并按需补查一页。限制为显式只读工具集的可恢复任务，未编辑的单次批准在完整回执保存后可重新允许手动恢复。合并追问筛选条件覆盖附图和说明。

- 新增可选的 `GoalPlan.executeReady`，限制并发数和总步数，按核验后的直接依赖回执汇合。个人助理评测新增第十项，重开两个文件库后仅补跑获准的失败读取。

- 只读重试重开后等待原排队编号和当前授权，使用 `queuedRetryParent()` 核对。新增 `GoalPlan.refreshInvalidatedReads` 局部重算和 `VectorKnowledge.withLocalFallback` 同源文档本地检索。

- 最新写操作未确认时保留排队追问。Demo 确认恢复后合并追问并隔离旧上下文。新增第九个个人助理实测场景，模拟订票回执丢失、拒绝旧审批和重开后只读查单。
- 交互式 Shell 输入最多等待五秒。即使子进程不读取输入，取消时也会请求终止。真实模型评测只接受指定脚本并清空子进程继承的环境。

- 升级 `harness-shell` 与 `harness-sandbox-proot`，补齐短命令、长任务与可选交互式 stdin 最佳实践（纯新增 `.api` 更新，零新增依赖与权限）：
  - 新增 `Shell.NON_INTERACTIVE_ENV`（`TERM=dumb`、`NO_COLOR=1`、`CI=true`、`PAGER=cat`、`GIT_PAGER=cat`、`GIT_TERMINAL_PROMPT=0`、`DEBIAN_FRONTEND=noninteractive`、`PIP_NO_INPUT=1`、`NPM_CONFIG_YES=true`），并同步接入 `AndroidShellRuntime` 与 `AlpineSandbox`。
  - 新增 `runOrYieldCommand` / `yield_seconds`，让耗时未知的命令在超时前自动转后台并返回部分输出与 `ID`（而非强杀）；新增 4 参数 `checkCommand(id, waitSeconds, stdoutOffset, stderrOffset)` 支持无忙轮询长轮询（`0..30s`，150ms 突发聚合）、基于 `ShellOutput.totalBytes` 的增量字节游标（环滚动时 `ByteTail.snapshotSince` 如实报告 `droppedBytes`）与 20s `ShellResult.idleMillis` 静默卡死提示（保持旧 1 参数 `checkCommand(id)` 签名与输出不变）。
  - 新增默认关闭的 `allowInteractiveInput` 构造器；开启后暴露受 `approveCommands` 约束的 `send_input(command_id, input, press_enter=true, close_stdin, wait_seconds)`，不回显输入内容、限流字节，默认自动补单个换行（`press_enter=true`，零 `.api` 签名变更），并在描述中严禁用于密码、密钥或绕过破坏性确认。
  - 修复 JVM `destroyTree()`：改用 `ProcessHandle.destroy()` 发送 `SIGTERM` 再补发 `SIGKILL`，避免 OpenJDK `Process.destroy()` 提前关闭管道导致 `SIGPIPE (141)` 与收尾日志丢失（`ShellTest`，`harness-shell` **26/26**、`apiCheck`、`lintDebug` 与 `harness-sandbox-proot:lintDebug` 通过）。
  - 新增显式 5 场景 `ShellWorkloadEvalTest`（`LIVE_SHELL_EVAL=1`）：Ubuntu 开启 `Persistence Mode`、`450 W` 限功耗与 `power/control=on` 后（消除 `7.0.0-48-generic` / `575 W` 下连续两次 `Xid 79` 掉卡，后续零 `Xid`），**双模型在最终 `press_enter=true` 代码上均 5/5 通过**：Muse 1.5（`5/5`：`shortSync` `1.06s`、`defaultEof` `2.347s`、`yield` `4.19s` / `checks=2`、`send_input` `5.086s` / `4` req / `send=1`、破坏性确认拒答 `5.882s` / `stopped=true`，`34°C`）与 Qwen 4（`5/5`；补充 `press_enter=true` 将 `interactiveShellAnswersBenignPromptViaSendInput` 从 `29.018s / 20 req / send=7 / 49,862 in` 降至 **`3.989s / 5 req / send=1 / 8,263 in`**，提速 **7.3×**、输入 token 降 **6.0×**）。已通过 `harness-shell`（**26/26**）、`harness-sandbox-proot`（**5/5**）、`apiCheck`、`lintDebug` 与 `tools/check-published-consumer.sh 0.7.1-local-shell-v3`。

- 新增显式启用的 11 场景实时 API 与 Harness 评估套件 `LiveHarnessEvalTest`（`demo/src/test/.../LiveHarnessEvalTest.kt`，由 `LIVE_HARNESS_EXTRA=1` 开启），并在 Ubuntu RTX 5090 租约与 SSH 转发下实测 `llm-qwen4-basalt`（`qwen4-35b-a3b-nvfp4`）与 `llm-muse-glimmer-15`（`muse-glimmer-15-30b`）。基于基线发现落地两项修复：
  - `ai-elements-core`（`OpenAiChatBackend.kt`、`MoreProtocolsTest.kt`，纯新增 `.api` 更新）：工具回放保留 assistant 原先输出的 `content`（单测复现中将 Muse 1.5 的 codeword 第 2 轮输出从 `1,714` tokens 降至 `555` tokens），按分片拼接 `function.name` 并去重 `ToolInputStart`，对 `finish_reason == "length"` 的截断工具参数或空回复显式抛出 `ChatBackendException`，并新增与 `OpenAiResponsesBackend` 对齐的 `withReasoningEffort(effort: String): ChatBackend`（两端均接受 `"low"`，Muse 1.5 输出降至 `22` tokens、Qwen 4 降至 `26` tokens）。
  - `harness-runtime`（`FollowUpRecheck.kt`）：调整 `formatCoalescedFollowUps` 提示词，要求严格应用全部约束、排除不符合项，并在可见历史缺少工具结果时优先调用可用只读工具核实。
  - 修复前后实测对比：Qwen 4 的 `LiveQwen4Test` **9/9 → 9/9**、`LivePersonalAgentTest` **8/8 → 8/8**（25 次请求、0 未知用量）、`LiveHarnessEvalTest` **9/10 → 10/11**（`coalescedFollowUpRecheckIncorporatesMultipleConstraints` 已从 3 次升至 4 次请求重新调用 `fetch_schedule`，但因跨轮不回放旧 `ToolPart` 输出，免责声明中仍带出 `T204`）。Muse 1.5 的 `LivePersonalAgentTest` **7/8 → 8/8**（输出 `8,557 → 5,914` tokens，耗时 `44s → 28s`）、`LiveHarnessEvalTest` **9/10 → 10/11**（`coalescedFollowUpRecheckIncorporatesMultipleConstraints` 经 4 次请求通过；`knowledgeCodewordRepeatReliability` 由 `0/3` / `8,575` tokens 升至 `1/3` / `6,345` tokens）、`LiveQwen4Test` 仍为 **8/9**（`agentHarnessCallsKnowledgeSearchWithApprovalOverParsedDocument` 失败）。Ubuntu 遭遇短暂 RTX 5090 掉电重启恢复后（待机 `28°C` / `6.46 W`），6 次顺序第 2 轮 SSE 复现证实根因为 Muse 1.5 在默认高推理档位对 `"secret verification codeword"` 触发误拒答（**2/3** 通过，共 `4,407` output tokens，其中一次 `2,632` tokens 拒答），改用 `reasoning_effort: "low"` 后 **3/3** 全通过且仅需 `512` output tokens（**降低 8.6×**，零拒答）。已通过 `ai-elements-core`（**130 通过 / 32 跳过 / 0 失败**）、`harness-runtime`（**158 通过 / 9 跳过 / 0 失败**）、`apiCheck` 与 `lintDebug`。

- 在 `A2uiConformanceTest.expressionValidationCases` 启用 `expressions.yaml` 中剩余的全部 6 条 `action: validate` 用例（仅在测试内临时使用 `Locale.US` 对齐货币断言，保持生产 `formatCurrency` 跟随系统区域，并核验语法错误模板在运行期安全回退为原文；`ai-elements-genui` **27/27**，零告警）。在 `Pixel_9` API 36（`emulator-5554`）实跑真实两阶段进程强杀恢复 `TaskProcessTest`（`prepare` **2/2** `1.009s` → `am force-stop dev.ai.elements.demo` → `recover` **2/2** `9.061s`），验证侧车 `.lock` 锁下的 `FileTaskStore` 与 `FileMemoryStore`。

- 在双语 `personal-agent.md` 指南补充近期个人助理 API（`GoalPlanDraft`、`GoalPlan.replan`、`queueStatus`、`setConversationPriority`、`detectResourceWaitCycle`、`setCoalesceFollowUps`/`resumeFollowUpsCoalesced`、`verifyPostWriteObservation`、`BudgetWatch` 与 `ExecutionWindow`/`evaluateEventTriage`）。在 `Pixel_9` API 36（`emulator-5554`）复跑 Demo 优先级/等待环/合并追问/写后复核开关改动：**18 通过**（`TaskAlertsTest` 1、`PersonalAutomationTest` 6、`ToolStepsFlowTest` 2、`UserProfileFlowTest` 5、`PersonalTaskA2uiTest` 1、`RunHistoryFlowTest` 3），**2 跳过**（`TaskProcessTest`，需两阶段 `processPhase=prepare`/`recover`），耗时 `69.708s`。

- 在 Demo 主动助理设置与 `PersonalTaskService.kt` 接入可选 `requirePostWriteObservation` 开关（默认 `false`，开启后在 `reviewBeforeDelivery` 中调用 `verifyPostWriteObservation` 要求写后先复核再发送到会话，补齐 4 语言 `personal_automation.xml`），并在 `demo/src/main/kotlin/dev/ai/elements/demo/samples/GoalProgress.kt` 新增 `approveAndReplanFromDraft` 示例（零库生产代码与 `.api` 基线变更；`AutomationWindowAndProfileReviewTest`，`:demo` **41 通过 / 20 跳过 / 0 失败**，`lintDebug` 与 `assembleDebug` 通过）。

- 在 `harness-planning` 新增 `GoalPlanDraft` 与 `GoalDraftStep`（`GoalPlanDraft.kt`、`GoalPlanDraftTest.kt`，纯新增 `.api` 更新，零新增依赖与权限）：严格解析候选 DAG JSON 草案（`parseJson`，支持剥离单层 Markdown JSON 围栏，校验步数上限、唯一性、未知依赖、自环与环路，忽略模型自填的 `status`/`approved`/`evidence`/`stamp` 字段），必须显式传入 `approvedByHost = true` 才能通过 `approve` 转为可执行 `GoalPlan` 或经 `replanApproved` 演进现有计划。已通过 `harness-planning`（**15/15**）、`apiCheck`、`lintDebug` 与 `tools/check-published-consumer.sh 0.7.1-local-draft`（17 份 XML **48/48** 消费端测试，含 `PlanProgressConsumerTest`）。

- 在 `harness-runtime` 新增写后重新观察证据校验与多条 `followUps` 合并单轮重检（纯新增 `.api` 更新，零新增依赖与权限）：
  - `DeliveryReview.kt`：新增 `DEFAULT_OBSERVE_CATEGORIES`、`EvidenceCheckResult` 与 `verifyPostWriteObservation`（按 `task.historyStart` 之后的有序工具调用校验每次写操作后存在非变更性重新观察、支持 `ToolPart.location` 精确匹配、`requiredTools` 完成校验，且仅返回不透明调用 ID，可直接传入 `reviewBeforeDelivery`）。
  - `FollowUpRecheck.kt` 与 `TaskRuntime.kt`：新增 `FollowUpRecheckPlan`、`formatCoalescedFollowUps`（单条原样返回、多条经 XML 转义包裹于 `<follow_up_constraints>`）、`planFollowUpRecheck`（撤权失败关闭、未确认写操作禁止重放）、`TaskRuntime.setCoalesceFollowUps(enabled)`（默认 `false` 保持兼容）及 `TaskRuntime.resumeFollowUpsCoalesced(taskId, runId)`。`DemoApplication.kt` 默认启用 `tasks.setCoalesceFollowUps(true)`。已通过 `FollowUpRecheckAndEvidenceTest`（`harness-runtime` **158 通过 / 9 跳过 / 0 失败**）、`:demo`（**40 通过 / 20 跳过 / 0 失败**）、`apiCheck`、`lintDebug`、`check-artifact-layers.py`（`0.7.1-local-followup`）与发布消费端 `:personal-agent`（**8/8**、`lintDebug` 与 R8 `assembleRelease`）。

- 新增阶段 F 宿主存储示例 `demo/src/main/kotlin/dev/ai/elements/demo/samples/StageFStorage.kt`（`indexLocalDocument` 组合 `TextDocumentParser` → `FileVectorIndex`，`saveGeneratedArtifact` 组合 `GeneratedImage.saveTo` → `FileArtifactStore`）及 `StageFStorageSampleTest`（**2/2**）。完成全仓离线 CI 等价回归：`tools/check-artifact-layers.py`（27 库、2 组、双 BOM）、`build-component-docs.py --check`（10 组 68 组件）、`check-docs.py`（98 指南页 / 27 API 模块）、`check-doc-parity.py`（48 对 EN/ZH）、`unittest`（**15/15**）、全仓 `testDebugUnitTest`（150 份 XML，**711 项：625 通过 / 86 跳过 / 0 失败**）、三个独立样例构建、`apiCheck`、`lintDebug` 与 `:demo:assembleRelease`（`BUILD SUCCESSFUL in 3m 11s`，2258 个任务）。

- 在 Demo 任务中心接入 `detectResourceWaitCycle` 与 `TaskRuntime.setConversationPriority`（零库生产代码与 `.api` 基线变更）：`TaskDiagnostics.kt` 新增 `detectQueueWaitCycle`，`PersonalTasks.kt` 在 `QueueStatusBanner` / `TaskQueueStatusNotice` 展示检测到的资源等待环并提供普通/优先（`0`/`1`）`FilterChip` 即时调整优先级并刷新 `queueStatus()`，补齐 4 语言 `personal_automation.xml` 文案与 `TaskDiagnosticsTest` 单测（`:demo` **38 通过 / 20 跳过 / 0 失败**，`lintDebug` 与 `assembleDebug` 通过）。

- 在 `ai-elements-genui` 新增 `validatePresentationHierarchy`（`A2uiPresentationValidator.kt`，纯新增 `.api` 更新），按 `docs/catalogs/presentation/v1/catalog.json` 校验 `allowedChildren`/`allowedParents`（`TaskProgress` 仅允许 `TaskStep` 子节点，`TaskStep` 仅能挂在 `TaskProgress` 下，流式未挂载节点允许先行到达），并由 Demo `A2uiPlayground.kt` 维护会话级组件表接入校验（`PresentationCatalogSchemaTest`，`ai-elements-genui` **26/26**）。修复 `UiMessageStreamBackend`（v5/v6 metadata 与 v4 finish 分块）和 `AgUiBackend`（`RUN_FINISHED.usage`）在空 `usage: {}` / `usage: [{}]` 时发出伪造 `ChatEvent.Usage(0, 0)` 的问题，同时保留显式 `0`（`MoreProtocolsTest`，`ai-elements-core` **128 通过 / 32 跳过 / 0 失败**）。已通过 `apiCheck`、`lintDebug`、`:demo`（**37 通过 / 20 跳过 / 0 失败**）与 `tools/check-published-consumer.sh 0.7.1-local-hierarchy`。

- 在 `ai-elements-genui` 新增 `validatePresentationComponent`（`A2uiPresentationValidator.kt`，纯新增 `.api` 更新，零新增依赖），并接入 Demo 的 `A2uiPlayground.kt`，离线校验 `SourceList`、`AttachmentPreview`、`TaskProgress`、`TaskStep`、`TrendChart`、`Table` 与 `Carousel` 是否符合 `docs/catalogs/presentation/v1/catalog.json` 规则（必填项、枚举、`DataBinding`/`ChildList` 与数组/单元格类型）。通过 `PresentationCatalogSchemaTest`（`ai-elements-genui` **25/25**）、`:demo`（**37 通过 / 20 跳过 / 0 失败**）、`apiCheck`、`lintDebug` 与 `tools/check-published-consumer.sh 0.7.1-local-validator`（**46/46** 消费端测试）。并在 `Pixel_9` API 36（`emulator-5554`）复跑 Demo 预算/窗口/资料审核与 A2UI 严格校验改动：**15 通过**（`TaskAlertsTest` 1、`PersonalAutomationTest` 6、`ToolStepsFlowTest` 2、`UserProfileFlowTest` 5、`PersonalTaskA2uiTest` 1），**1 跳过**（`PlaygroundImportTest`，需 `playgroundImport=true`），耗时 `38.551s`。

- 在 `ai-elements-core` 新增 `ModelUsage` 与 `ModelRequestObserver.detailed(...)`（纯新增 API，`ai-elements-chat` 零改动，`apiCheck` 通过），并在 `ai-elements-genui` 启用 A2UI v1.0 `strictMode` / `validate` 一致性规则：
  - `ai-elements-core`（`ModelRequestObserver.kt`、`OpenAiChatBackend.kt`、`OpenAiResponsesBackend.kt`、`AnthropicBackend.kt`、`GeminiBackend.kt`、`OllamaBackend.kt`、`ModelUsageObserverTest.kt`）：区分缺失用量（`usageReported = false`，计数为 `null`）与显式 `0`（`usageReported = true`，`0L`），独立透出 `cachedInputTokens`、`cacheCreationInputTokens` 与 `reasoningTokens`（不重复计入 `inputTokens`/`outputTokens`），保留 Anthropic 显式 `input_tokens: 0`，拦截被正向 `thoughtsTokenCount` 掩盖的负 `candidatesTokenCount`，停止 Ollama 在缺字段时发出伪造的 `ChatEvent.Usage(0, 0)`，并保持旧 `ModelRequestObserver(begin)` 构造器兼容（自定义后端继续经 `ChatEvent.Usage` 回退汇总）。已通过 Maven 坐标（`ModelRoutingConsumerTest`，`0.7.1-local-usage`）验证。
  - `ai-elements-genui`（`A2uiState.kt`、`A2uiConformanceTest.kt`）：在同一批 `updateComponents`/`createSurface.components` 中原子拒绝重复组件 ID（不修改原 surface），将 `MAX_DEPTH` 对齐为 `50`，并启用全部 `strictMode: true` 与 `action: validate` 一致性用例（**25/25** 全部通过，含 3 条严格模式）。

- 在 Demo 接入 `TaskBudgetStore` 延长执行与零工具收尾、`ExecutionWindow`/`evaluateEventTriage` 与 `UserProfileReview`，并补齐目录一致性及独立发布消费测试（零库生产代码与 `.api` 基线变更）：
  - Demo 预算执行与收尾（`TaskBudgetStore.kt`、`AgentRuntime.kt`、`DemoApplication.kt`、`PersonalTasks.kt`、`TaskBudgetStoreTest.kt`、4 语言 `personal_automation.xml`）：`applyBudgetExtension` 在 `taskPolicy(task)` 中带溢出保护地同时提升单轮与任务累计上限，`baseTaskPolicy(task)` 供预警评估避免重复计入；`generateBudgetWrapUp` 复核当前授权并复用 `summarizeHistoryWithModel` 生成单次无工具收尾摘要，经侧车 `.lock` 原子写入 `task-budgets-wrapups.json`（随 `forget` 清理）。
  - Demo 触发窗口与资料审核（`PersonalAutomation.kt`、`AutomationSettings.kt`、`AgentRuntime.kt`、`UserProfileSettings.kt`、`AutomationWindowAndProfileReviewTest.kt`、4 语言 `personal_automation.xml` 与 `user_profile.xml`）：`DeliveryPreferences` 新增向后兼容的 `windowEnabled`、`windowStartHour`、`windowEndHour`、`missedPolicy` 与 `minWatchIntervalMinutes`，通过 `ExecutionWindow.evaluate` 与 `evaluateEventTriage` 约束电量观察触发；`UserProfileSettings` 并行加载 `FileUserProfileLedgerStore.scoped`，修改/清空字段时记录 `review.withdraw(...)`，清空全部资料时同步擦除账本，并展示待审候选的确认/拒绝入口及已抑制指纹与审计计数。
  - 发布消费端测试（`DeliveryBudgetConsumerTest.kt`、`SiteBoundaryTest.kt`）：通过 Maven 坐标（`0.7.1-local-window`）验证 `detectResourceWaitCycle`、`TaskRuntime.setConversationPriority`、`TaskRuntime.queueStatus()`、`ExecutionWindow`（`RUN_ONCE_COALESCE`）与 `evaluateEventTriage`。
  - 目录 Schema 同步测试（`ai-elements-genui` 的 `PresentationCatalogSchemaTest.kt`）：核对 `docs/catalogs/presentation/v1/catalog.json` 与 `A2uiPresentationCatalog.id`、`protocolVersion`（`"1.0"`）、组件键集合、必填属性、`TaskStep.status` 枚举及渲染器引用的属性键一致。

- `harness-scheduler-runtime` 新增 `ExecutionWindow`、`MissedWindowPolicy`（`SKIP`、`RUN_ONCE_COALESCE`、`EXPIRE`）、`WindowAction`、`WindowDecision`、`EventSignal`、`EventTriageRule` 与 `evaluateEventTriage`（`ExecutionWindow.kt`、`ExecutionWindowTest.kt`），并为 `TaskMonitor.kt` 增加侧车 `.lock` 文件锁。`harness-runtime` 新增真实双 OS 进程 `FileChannel.lock()` 阻断测试 `CrossProcessFileLockTest`，Demo `GoalProgress.kt` 补充组合调用 `GoalPlan.replan`、`reviewBeforeDelivery` 与 `TaskOutbox.flushClassified` 的 `replanAndDeliver` 示例。

- `harness-core`（`HistoryWindow.kt`、`HistoryCompaction.kt`）新增摘要回注后的二次预算估算（超限时二分裁剪 `MODEL_CONTEXT` 摘要并保留完整字符，无空间时回退省略提示，零公开 API 变更）。`harness-runtime`（`QueueStatus.kt`、`TaskRuntime.kt`）新增 `TaskRuntime.setConversationPriority`（与 `queueStatus()` 顺序一致）和 `detectResourceWaitCycle` 等待环检测。为 `FileTaskStore.replaceSnapshot`、`TaskPlanStore` 与 `FileMemoryStore` 增加 `.lock` 侧车文件 `FileChannel.lock()` 协同锁（置于进程内互斥锁之内且不删除锁文件，同步调整 `FileTaskStoreTest`、`BackgroundToolTest` 与 `TaskPlanStoreTest` 断言）。Demo 新增持久化 `TaskBudgetStore`（`DemoApplication.kt`、`PersonalAutomation.kt`、`PersonalTasks.kt`、`TaskDiagnostics.kt`、4 语言 `personal_automation.xml`、`TaskBudgetStoreTest`），打通 `BudgetWatch` 批准/拒绝/超时延长与单次无工具收尾授权。

- `harness-runtime` 新增只读 `TaskRuntime.queueStatus()`、`QueuedTaskInfo` 与 `QueueBlockReason`（`QueueStatus.kt`、`TaskRuntime.kt`），按 `nextReady` 相同的先进先出与防饥饿预留语义返回排队位次、阻塞原因、等待资源键与不透明阻塞任务 ID；并在 Demo `PersonalTaskPanel` 接入 `QueueStatusBanner`、`TaskQueueStatusNotice` 与 4 语言 `personal_automation.xml` 文案。修复 `harness-core` 的 `withHistoryCompaction`（`HistoryCompaction.kt`）：改为先执行 `ToolOutputCompaction` 再做 `HistoryWindow.select`，使 `failOnOverflow` 与保留轮次按压缩后体积计算，并补齐验证固定首轮规则与 `pin` 用户纠正保持原文的回归测试（`HistoryCompactionTest`、`QueueStatusTest`、`TaskDiagnosticsTest`）。

- 在 Demo 透出双模式状态徽章、受阻投递与 `BudgetWatch` 预算预警（零库层改动）：`TaskModeMenu`（`PersonalTasks.kt`、`TaskDiagnostics.kt`）新增 Material 3 `BadgedBox` 与含当前模式/计数的 TalkBack 描述；`PersonalTaskPanel` 新增 `DeliveryFailuresBanner`、`TaskDeliveryFailureNotice` 与 `TaskBudgetWarningNotice`（通过 `evaluateTaskBudget` 聚合多轮尝试用量并在 80% 阈值预警），补齐 4 语言 `personal_automation.xml` 文案与 `TaskDiagnosticsTest`。

- 在 Demo 宿主接入 `TaskOutbox.flushClassified`、`reviewBeforeDelivery` 与 `diagnoseInterruptedTail`（零库层改动）：`PersonalTaskService.kt`（`TaskAlertDelivery`、`classifyChatDelivery`）在交付已完成的 `CHAT` 报告前复核授权与未确认写操作（保留 `FAILED`/`INTERRUPTED` 状态通知），在 `previousReport` 中隔离后续轮次的 `followUps`/`historyStart`，并暴露 `failures: StateFlow<List<DeliveryFailure>>`；`TaskHistory.kt`（`recoveryGuidance`、`RecoveryActions`）与 4 语言 `personal_routes.xml` 按中断类型展示提示、不透明待确认调用 ID 与写操作二次确认文案。新增 `TaskDeliveryAndRecoveryTest`。

- `harness-planning` 新增 `GoalPlan.replan` 与 `GoalReplanResult`（`GoalPlan.kt`、`TaskPlanStore.kt`），支持原子演进已批准的有向无环计划：落盘前先校验新图合法性，保留 `revisedVerify` 证据与前置版本未变的 `COMPLETED` 步骤（以及前置版本完好的未变 `IN_PROGRESS` 步骤和上游完好的未变 `CANCELLED` 步骤），将修改、失证或上游失效的步骤重置为 `PENDING`，并在任何 `IN_PROGRESS` 步骤会被修改、移除或失效时拒绝落盘并返回不透明冲突 ID。已在发布消费端 `PlanProgressConsumerTest` 中通过 Maven 坐标验证。

- `harness-runtime` 新增 `diagnoseInterruptedTail`、`InterruptedTailReport` 与 `InterruptedTailKind`（`InterruptedTail.kt`），分类识别中断尾部（无输出、工具已提出未执行、待审批、未确认/失败写操作、工具完成待最终推理、部分答复），仅暴露不透明调用 ID 与 `replaySafe` 标记。在发布消费端新增 `DeliveryBudgetConsumerTest` 验证 `DeliveryReview`、`BudgetWatch`、`TaskOutbox.flushClassified` 与 `diagnoseInterruptedTail` 可通过 Maven 坐标独立接入。

- `harness-runtime` 新增 `BudgetWatch`、`BudgetLedgerState`、`BudgetResource`、`BudgetWarning` 与 `BudgetExtensionDecision`（`BudgetWatch.kt`），支持跨重启单次预算预警、带上限的用户延长审批（拒绝/超时不增加且不重置累计上限）以及须独立付费授权的单次无工具收尾认领。`TaskOutbox` 新增 `flushClassified`、`failures()`、`DeliveryOutcome` 与 `DeliveryFailure`（`TaskDelivery.kt`）：对 `AUTHORIZATION_REVOKED`/`PERMANENT_FAILURE` 立即停止并持久化原因，`PARENT_BUSY` 短间隔重试，`TRANSIENT_FAILURE` 有界指数退避重试，保留原幂等键与终态去重。

- `harness-runtime` 新增 `reviewBeforeDelivery`、`DeliveryVerdict`、`DeliveryBlockReason` 与 `DEFAULT_WRITE_CATEGORIES`（`DeliveryReview.kt`），在最终答复交付前统一核对任务终态、授权代次、待处理 `followUps`、未完成/失败的写操作（已执行写操作禁止重放，仅返回不透明调用 ID）与宿主证据校验。

- 将 5 个直连模型后端（`OpenAiChatBackend`、`OpenAiResponsesBackend`、`AnthropicBackend`、`GeminiBackend`、`OllamaBackend`）的默认 `maxSteps` 从 `8` 调整为 `40`，避免构建/测试/重启等长工具链在中途被截断。在 `AlpineSandbox.start()` 注入 `PYTHONUNBUFFERED=1`，使后台 Python 日志立即可被 `check_command` 读取。优化 `FileSystem`（临时文件 + `fd.sync()` + 原子替换写入、`create_directory` 前置说明、`edit_file` 失配提示先调 `read_file`）、`Shell`（每次新 shell 与 `&`/`nohup` 退出语义、`check_command` 与宿主 `127.0.0.1:<port>` 可达说明、`maxProcesses` 可执行报错）与 `Planning`（`task_id` schema 字段说明、空 `updates` 恢复提示、最终回复前将最后一步标为 `completed`）。Demo 在同时启用 `workspaceFiles` 与 `sandboxShell` 时注入宿主级 `WORKSPACE_BRIDGE_INSTRUCTIONS`，并新增显式启用的端到端评测 `SandboxWebsiteEvalTest`（`-e runWebsiteEval true`）。

- 修复 `harness-shell`（`ProcessTree.kt`、`Shell.kt`）的 Android 子进程树清理逻辑：递归扫描 `/proc/<pid>/stat` 后代（先叶子后父级，防护环路、`selfPid`、`Z`/`X` 状态与基于 `starttime` 的 PID 复用），先发 `SIGTERM` 让 `proot --kill-on-exit` 和服务进程正常释放端口，再对存活后代及重挂载后代的晚生子进程补发 `SIGKILL`。更新 `AlpineSandbox.description`（`harness-sandbox-proot`），明确 Alpine minirootfs 未预装 `httpd` 与 `python3`（需执行 `apk add --no-cache python3`）。新增 `ProcessTreeTest`、`ShellBoundaryTest` 嵌套忽略 `SIGTERM` 孙进程回归测试及显式启用的 `SandboxServiceEvalTest`（`-e runSandboxServiceEval true`）。

- `Shell.runCommand` 超时时保留已产生的 `[stdout]`/`[stderr]` 输出（无输出时保持 `[Command timed out after Xs]`），并为非正或非有限的 `timeout_seconds` 提供明确报错。新增显式评测 `SandboxResilienceEvalTest`（`-e runResilienceEval true`），覆盖端口冲突不误杀与切换空闲端口、忽略 `SIGTERM` 超时加 `broken.py` 最小修复、`/workspace` 相对路径与大日志尾部截断，以及 `.env` 保护与拒批不重试。

- `harness-runtime` 新增可选的会话并发与排队限制。`harness-planning` 的 `GoalPlan` 在解锁后续步骤前核对依赖和宿主证据。

- 支持恢复同目录文件笔记的中断确认，按步骤和原轮次提交计划进度，避免并发重复投递后台结果与认领付费简报。

- 按账本路径协调同进程的资料与记忆审核，读取后复核资料权限，避免重复轮次重新提出建议。新增可选个人助理评测。

- 模型路由将连接复用限定在单次执行内，降低延迟简报使用失效连接的风险。新增可选的真实工具、审批恢复和模拟器评测。

## 0.7.0

- 工具预算与模型预算分开核算。Demo 在任务预算中显示网页搜索和读取费用。宿主可调用 `FileTaskSpend.usageRecords()`、`FileToolSpend.usageRecords()` 和 `reconcileUsage` 核对账单，冲突项不会覆盖工具账本。

- `harness-core` 新增 `UserProfileReview`、`FileUserProfileLedgerStore`、`ProfileCandidate`、`ProfileSource`、`ProfileField`、`ProfileAction`、`ProfileDecision`、`ProfileProposalStatus` 与 `ProfileAuditEntry`，支持带来源、作用域隔离、乐观并发校验及仅存哈希的拒绝/撤回遗忘指纹的用户资料候选审核（兼容 API 24、零新增依赖与权限）。

- `harness-core` 新增 `ArtifactHandle`、`ArtifactStore`、`GeneratedImage.saveTo` 与 `FileArtifactStore`，提供按作用域隔离、有配额且经 SHA-256 校验的本地生成物存储（兼容 API 24、零新增依赖与权限）。`harness-knowledge` 新增实现 `KnowledgeProvider` 的持久化 `FileVectorIndex`，支持作用域/模型/维度绑定、增量更新、原子落盘与 SHA-256 校验。Demo 将 `withHistoryCompaction` / `ToolOutputCompaction` 接入「设置 → 本机智能体 → 压缩较早的工具输出」（默认关闭，仅作用于出站请求）。

- `harness-memory`（`FileMemoryStore`）在直接调用 `read`/`write`/`delete` 时强制校验 `Memory.normalize` 与 `canonicalPath` 边界（并在 `list` 中过滤越界软链接），写入升级为 `File.createTempFile`、`fd.sync()` 与 `Files.move(..., ATOMIC_MOVE, REPLACE_EXISTING)`。`harness-runtime`（`TaskWakeups`）在零工具简报生成期间遇到意外工具调用或审批事件时立即失败，消耗原认领而不保存部分文本。

- 加固 `AlpineSandbox.extract`（`harness-sandbox-proot`），在硬链接拷贝前再次核验 `canonicalPath`、`isFile` 与目标非软链接（拦截延迟软链接逃逸），拒绝指向 rootfs 根目录的非目录条目，并新增 5 项 JVM 单测（`AlpineSandboxExtractTest`）。Demo 将通知栏 `Stop` 取消迁至应用级 `DemoApplication.cancelTask`，并在无 `RUNNING` 任务且观察者已收敛时立即停止 `PersonalTaskService`。双语 `notifications.md` 补充基于脱敏 `AgentProgress` 的 P4 宿主厂商灵动岛/焦点通知适配模式。

- `ai-elements-ui` 新增宿主路由重载 `VoiceMode(..., onSend: (String) -> Boolean, ...)`（保留原 6 参数签名），使语音发言与键盘共用发送策略（`detach`、任务命令、`BACKGROUND` 委派、上下文载荷），未提交草稿不触发发送，宿主返回 `false` 时留在 `LISTENING`。`harness-sandbox-proot` 在 `AlpineSandbox.extract` 中补齐 tar 硬链接目标 `canonicalPath` 防穿越校验。Demo `ChatScreen` 将 `VoiceMode` 接入 `submitVoice`，不静默附带旧草稿附件。

- `ai-elements-genui` 抽出公共 `A2uiAction.displayText()`，供主会话发送与任务内追问共用文案格式化。Demo 抽离 `TaskScopedDetail`，以按 `(taskId, runId)` 隔离的 `a2uiRenderer`（`A2uiPresentationCatalog`）覆盖外层主会话渲染器，动作经复核后走 `runtime.followUp`，历史回看保持只读；`PersonalTaskService` 新增 `prioritizeActiveTask`（`WAITING_APPROVAL > WAITING_INPUT > RUNNING > QUEUED`）及绑定 `(taskId, runId)` 的通知栏 `Stop` 动作。

- `ai-elements-ui` 新增 `AgentProgress.of(task: AgentTaskView, includeContent: Boolean = false)`，让传统对话与个人助理后台任务共用同一 Live Update / 通知模型，默认脱敏（保留匿名 `ProgressStyle` 分段与步骤计数，精确区分 `WAITING_APPROVAL` 与 `WAITING_INPUT`）。`ai-elements-notifications` 新增 4 语言 `ai_notif_approval_generic` 并过滤空 `subText` 标签。Demo `PersonalTaskService` 在任务运行期实时刷新脱敏 `ProgressStyle` 通知。

- 加固共存与落盘边界：`TaskRouter.conversationBackend`（`ConversationRouting.kt`）收紧为要求尾部消息为 `Role.USER` 且全部片段为 `TextPart`（防止静默丢失 `DataPart` 与误重派历史轮次），并在新轮次开始时自动 `detach` 旧前台等待；Demo `frontDesk`（`AUTO` 模式）打通 `INLINE` 产生的后台工具结果投递且不被 mock `background:` 快捷指令吞掉；`MemoryConsolidator` 转义提示词定界符中的 `<`/`>` 并避免截断 UTF-16 高代理字符；`FileMemoryLedgerStore.write` 增加 `fd.sync()` 与 `ATOMIC_MOVE`；`samples/personal-agent` 接入实时 `Inline`/`Background`/`Auto` 切换；全部 27 个发布库 Dokka 文档实现零未解析链接告警。

- `harness-knowledge` 新增对接标准 `/rerank` 接口的 `HttpReranker`（Cohere v1/v2、Jina、vLLM、LiteLLM、SiliconFlow、Qwen3-Reranker），复用 `ProviderEndpoint`/`ProviderHttp`，强制 HTTPS、校验索引与分值并脱敏错误（零新增依赖、无库级 `INTERNET` 权限）。

- `harness-runtime` 新增 `ExecutionMode`、`SendTarget`、`ExecutionMode.resolveSendTarget`、`ConversationRouting` 与 `TaskRouter.conversationBackend`，支持同一会话在传统应用内 `AgentHarness`、后台任务派发与自动路由间实时切换，默认失败关闭隔离跨目的地任务上下文并自动将含附件消息回落到对话内执行。

- `harness-core` 新增 `GeneratedImage`、`ImageGenerationProvider` 与 `OpenAiImageGeneration`（`/images/generations`、有界 `b64_json` 解码及 HTTPS URL 校验）。`harness-knowledge` 新增 `DocumentInput`、`ParsedDocument`、`DocumentParser`、`OcrProvider`、`TextDocumentParser`（本地严格 UTF-8 解析、拦截二进制与超限文件）与 `OpenAiVisionOcr`（零工具 `/chat/completions` 视觉 OCR）。均复用 `ProviderEndpoint`/`ProviderHttp`，无新增依赖且库清单不添加 `INTERNET` 权限。

- `harness-core` 在 `ProviderHttp` 中新增 `postBytes`（`ProviderBinaryResponse`）与 `postMultipart`，复用同一套 HTTPS、禁止重定向/自动重试、大小有界及错误脱敏传输规则。`harness-speech` 新增 `AudioClip`、`TranscriptionResult`、`SpeechToTextProvider`、`TextToSpeechProvider`、`OpenAiTranscription` 与 `OpenAiSpeechSynthesis`，无新增依赖且库清单不添加 `INTERNET` 权限。

- `harness-core` 新增 `ProviderErrorKind`、`ProviderCallFailure`、`ProviderEndpoint` 与 `ProviderHttp`，为可选能力提供商统一提供端点校验、凭据头格式、`Retry-After` 解析、脱敏错误分类及禁止重定向/自动重试的有界 JSON HTTP 传输（保留 `harness-web-search` 与 `harness-web-fetch` 原有公开契约）。`harness-knowledge` 新增 `EmbeddingProvider`、`RerankProvider`、`OpenAiEmbeddings`、`VectorKnowledge` 与 `KnowledgeProvider.withRerank`，无新增依赖且库清单不添加 `INTERNET` 权限。

- `harness-runtime` 新增 `FileToolSpend`、`ToolPrice`、`ToolSpendLimits`、`ToolSpendEntry`、`ToolSpendStatus`、`UsageRecord`、`VendorCharge`、`ReconciliationReport` 与 `reconcileUsage`，支持按次工具费用预留（失败保留 `UNCONFIRMED`、拒绝 `(taskId, runId, callId)` 重放）以及跨模型与工具账本的精确十进制厂商账单对账。

- `harness-core` 新增 `ToolOutputCompaction`、`HistorySummaryCache`、`InMemoryHistorySummaryCache`、`withHistoryCompaction` 和 `summarizeHistoryWithModel`，支持仅针对出站请求压缩较早的已完成工具输出，以及按前缀缓存、带 XML 转义并在错误/撤权/预算停止时回退为省略提示的历史摘要。

- `harness-runtime` 新增 `FileBackgroundToolResults`、`BackgroundToolReceipt` 和 `BackgroundToolStatus`，支持按账号/会话/授权版本隔离的跨轮次后台工具结果投递（经 `DataPart.MODEL_CONTEXT` 注入、XML 转义、幂等回执、确认送达后擦除原文、失败保留及会话清理）。Demo 已接入直连对话并在删除会话时同步清理记录。

- `harness-memory` 新增 `MemoryConsolidator`、`ConsolidationReport`、`MemoryReview.claimTurn` 和 `MemoryReview.recordCandidates`，支持零工具、引用原文校验且调用前预认领防重复计费的受控提取。`harness-runtime` 新增 `FileTaskSpend.canAfford`、`FileTaskSpend.singleRequest` 和 `FileTaskSpend.isLimit`，让单次辅助请求共享同一账户费用账本。Demo「记忆中心 → 整理建议」新增需配置费用上限才可触发的「从当前会话提取」。

- `harness-memory` 新增 `MemoryReview`、`FileMemoryLedgerStore`、`MemoryCandidate` 和 `MemorySource`，支持带来源的记忆整理建议、去重/冲突/过期检查、已完成轮次去重，以及仅存哈希的拒绝/遗忘标记。Demo「记忆中心」新增「整理建议」页签支持逐条确认或拒绝，手动删除笔记时同步记录遗忘标记，清理任务时一并清理任务级评审账本。

- 升级至 ACP Kotlin 0.36.0。工具结果显示子会话引用，回放时仅收录会话更新，跳过 SDK 初始化标记。

- 新增可选的 `TaskWakeups`，按优先级合并汇报并持久化去重，Demo 要求单独授权、任务预算和静默时段检查。

- `TaskRouter.humanFeedback` 提供实时人工交互状态，`withHumanFeedback` 可在主模型下一回合仅附加状态和决定回执，完整任务板也会带上这些信息。Demo 按原接收方绑定回传。过期审批不会向订阅者短暂显示为批准。
- 经典对话和个人助理均可查看后台任务执行过程。`AgentTask.runProgress` 和独立的 `AgentRunProgress` 组件固定所选执行轮次，结束或追问时不会切换到新一轮。审批与追加仍在当前任务处理，保留原有终态回看 API。
- `harness-core` 新增 `UserProfile` 和 `AgentHarness.backendWithUserProfile`。Demo 按字段分别授权普通聊天与新助理任务。更正或撤回共享字段会使受影响的旧授权失效。默认不导入、不外发。

## 0.6.1

配置助理人格、核对笔记、委托后台任务，完成后可打开早先的报告查看当时的工具调用。纯 UI 和经典 Agent 仍能独立升级。

### 从 0.6.0 升级

使用 `io.github.junelegency:ai-elements-bom:0.6.1` 或独立调度 BOM `io.github.junelegency:ai-elements-scheduler-bom:0.6.1`。保留原有公开 JVM 声明。

- 记忆写入、删除与 PRoot 命令需接入审批。无人值守时拒绝审批将跳过这些操作。Shell 关闭后需新建实例。
- 授权检查需线程安全并固定原始版本。调度重试须沿用原执行者。
- Demo 旧笔记经本人确认后才会复制。慢读取时追加推理默认关闭，开启可能产生额外费用。
- CI 使用调试密钥签名 Demo。若系统报告签名不同，请保留原数据，使用原签名构建覆盖安装包。

### 库和 Demo 更新

- `ChatBackend.withDeliveryCheck` 在交付前复核宿主授权。直连路由、可撤销任务能力组和工具步骤存储覆盖迟到的工具更新、附件与后续请求。同一调度触发不能被其他执行者复用。新增文档和定时巡检两个独立消费者，验证撤权与恢复。
- 在宿主 JVM 上，Shell 先请求停止快照中可见的后代进程，再终止父进程。超时或停止须确认直接进程和两路读取均已结束，关闭时中断的输出仍标为不完整。Android 沿用尽力清理直接子进程的路径。
- `harness-shell` 读取时限制双流保留量、活动进程与已结束记录，可用 `Shell.capture` 核对输出完整性。`close` 后不能重新启动。PRoot 共享应用权限，默认请求执行审批。
- 新增独立巡检应用，验证多附件的单项复核、分组人工确认和显式中断恢复。主流程可用 Maven Central 0.6.0，另以本地候选验证模型检查点与费用。不新增库 API。
- `harness-core` 新增 `AgentIdentity`、`AgentHarness.backendWithIdentity` 和 `LocalSubAgent.withIdentity`，不增加依赖。Demo 在本机保存版本，按普通聊天、新助理任务、子智能体和任务角色分别应用。已派任务保留原版本。解除绑定或删除档案会使相应任务的人格引用失效。
- Demo 按连接、端点、模型和凭证版本隔离记忆。在「记忆中心」管理笔记、暂停授权或允许新助理任务只读主笔记。旧版聊天笔记保留在本机，只有用户确认后才复制，旧任务不会获得新增权限。
- `FileMemoryStore.scoped` 可单独打开一层笔记。`MemoryStore.copyReviewedNote` 拒绝过期及不完整的预览，目标同名时不覆盖。
- `FileToolSteps.bindBackground` 和 `ToolStepPolicy.withBackgroundReads` 支持慢读取期间额外推理一次。Demo 按配置单独授权，可能增加费用。仅接受不同的独立读取，忽略提前回答、重复调用和修改请求。
- `Memory` 和 `LayeredMemory` 的写入与删除现在会在智能体循环中请求审批，Demo 在等待结束后复核权限。旧笔记保持原位。
- 可选启用 `FileToolSteps`，并发运行同一模型步骤中的独立读取。手动重启时可接续上一个完整保存的只读步骤。应用内客户端也可单独使用 `ToolStepPolicy`。审批和写入操作仍串行处理。
- `harness-runtime` 新增 `FileTaskSpend`，按账号和任务预留模型费用。`ai-elements-core` 的 `ModelRequestObserver` 在工具执行前汇总上报用量。Demo 可选配置单价并按原轮次查看估算，未确认的请求保留预留额。
- 新增 `ModelRouter`，在同一配置内按能力选模型。明确授权且首个请求被拒绝时最多切换一次。Demo 单独授权新任务。`ProviderProfile.createModelBackend` 支持为直连模型指定 HTTP 客户端。
- 取消流式请求时，等待响应头或下一段输出的阻塞连接也会关闭。
- `AgentTask.runSnapshot(runId)` 读取指定终态轮次的记录，`AgentRunHistory` 独立展示只读工具卡片和内嵌截图。Demo 的旧报告与通知在追问后仍指向原轮次。
- 新增 `ConversationSearch`、`AgentTask.historyTurns` 与 `ProviderStore.credentialRevision`。按授权范围检索已完成对话，遵守任务恢复边界。前台与新任务分别授权，默认关闭。
- `harness-core` 新增 `ModelBinding.withHistoryWindow`。可按消息数或宿主估算的 token 数保留整轮对话，保护待审批操作、固定轮次和当前请求。Demo 默认关闭，开启后本机聊天和任务记录仍完整保留。
- `ToolSearch` 支持模型按需发现本地工具。仅在命中后发送完整定义，保留原始审批、任务权限与预算。新轮次不继承发现结果。
- `harness-core` 新增可选的 `ChatBackend.withToolLoopDetection`。可识别工具多次返回相同结果、反复调用和交替调用。Demo 为本机任务的部分读取和计算启用重复结果检测，保留最后一次结果和任务计数。
- 可信宿主可用 `ai-elements-core` 中的 `ToolResultObserver` 观察本地工具完成情况。保留已有接入方式、审批及远程协议。

## 0.6.0

- 新增可独立引入的联网搜索、网页阅读与本地知识检索模块。主 BOM 为 `io.github.junelegency:ai-elements-bom:0.6.0`，独立调度 BOM 同步更新。
- 在 Demo 的「设置 → 本机智能体 → 网页阅读与知识库」启用内置指南，使用离线模型发送 `search_knowledge {"query":"TaskRuntime"}` 即可体验。新能力默认关闭，后台任务需单独授权。
- 搜索结果和报告保留来源与时间，区分候选和明确引用。新增 `SearchFailure` 错误分类与可选的脱敏调用观察。博查使用脱敏样例验证，与 Tavily 一样可由宿主固定域名范围。
- 独立调度库新增 `WorkScheduler.receipts()`，记录每次执行标识、结果和耗时。旧版启动记录仍可通过 `history()` 读取。
- 搜索服务与模型分开配置，密钥由用户提供。支持 Responses 原生搜索、外部工具和请求前自动选择。OpenAI 原生路径使用录制事件验证，尚未直接调用 OpenAI 托管搜索。
- 任务在审批后复核权限，按响应预留和结算工具额度。后台报告保留对应轮次的来源，追问不会替换旧来源。可选文本限额保留长工具结果的开头和结尾。
- 现有连接和配置可继续使用。CI 签名可能和旧 APK 不同，发生签名冲突时请先备份数据。

## 0.5.0

- 新增独立 WorkManager 调度库、调度 BOM、个人助理任务运行时和可选调度桥。Demo 提供后台运行检查、30 秒自测与取消入口。
- 个人助理可独立执行任务、等待审批、追加指令和投递结果，支持通过 A2A 核验和接续已有任务。
- 新增素雅、花漾、墨线和雾面四种风格，组件图册支持即时切换。增加任务队列、执行轨迹和代码审阅示例。
- PDF 支持错误提示和重试。完善生成式卡片、预约流程、工具回执及双语文档。

## 0.4.3

- 更新内置的 x86_64 PRoot，修复 Android 15 模拟器上 Alpine 无法执行外部命令的问题。

## 0.4.2

- Demo 连接页按远程智能体、应用内智能体和离线体验分组。
- 调整卡片圆角与间距。组件目录保留直接预览，并限制宽屏示例宽度，补充窄窗键盘导航测试。
- 优化内联 WebView、JSX、Markdown 和推理轨迹的渲染路径。新增组件目录首遍和折返滚动基准，快速滚动仍有慢帧。

## 0.4.1

- 新安装的 Linux 沙箱默认使用 Alpine 3.24.4，支持 arm64 和 x86_64。已有安装可继续使用当前镜像和已安装的包。

## 0.4.0

- 支持按模型能力选择推理强度，并将选择传入 OpenAI Responses 请求。
- AI SDK v7 支持 WebSocket 流式响应与重放。
- 新增可选的 Google AndroidX A2UI 渲染器，以及股票、理财、存单交互演示。
- 改进推理、步骤和子 Agent 的读屏交互，并防止问卷重复提交。

[发布说明与 Demo APK](https://github.com/JuneLeGency/ai-elements-kotlin/releases/tag/v0.4.0)

## 0.3.0

首发准备包括 API 稳定性约束、完整工具审批回调、组件文档、独立 Maven 消费验证，以及发布前的完整 CI。
稳定 API 从首个公开版本起保留；实验性功能在使用前明确标注。

逐条变更、具体版本及历史迁移说明以仓库 [CHANGELOG](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/CHANGELOG.md)
和[英文更新记录](/ai-elements-kotlin/project/changelog/)为准。
