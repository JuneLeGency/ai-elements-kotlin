# 三附件巡检与人工核验

## 能力对照

主流程最低支持 Maven Central 0.6.0。0.6.1 还可独立验证请求预算、按步骤恢复和动态授权。运行 `tools/check-inspection.sh central` 验证 0.6.1，或运行 `tools/check-inspection.sh central 0.6.0` 仅验证旧版主流程。

| 能力 | 模块和公开符号 | 最低版本 | 接入点与边界 |
|---|---|---|---|
| 稳定引用 | `ai-elements-chat` 的 `FilePart` | 0.3.0 | 宿主生成并持久化证据 ID。临时文件 ID 由工具生成，解析后重新关联，不能当作原件 ID |
| 按需提供图片 | `ai-elements-core` 的 `ToolCallContext.content`、`runToolWithContent` | 0.3.0 | 在私有收集器内取得 `ToolResult.content`，屏蔽文件事件与原文，仅向具备能力且获准的目标传 B |
| 分组问答 | `ai-elements-core` 的 `AskUser`、`askUserQuestions`、`askUserSchema` 和 `ai-elements-chat` 的 `ToolApprover.input`、`InputResponse`、`ChatController.respondToInput` | 0.3.0 | 用宿主分组键和选项码，展示文字另映射。拒绝和取消必须在工具文本转换前区分 |
| Skill | `ai-elements-core` 的 `SkillLibrary.assets`、`Skills`、`load_capability` | 0.3.0 | 安装包随附公开的巡检 Skill。记录实际加载内容的摘要，工具名单由宿主决定 |
| 任务、预算和人工恢复 | `harness-runtime` 的 `TaskPolicy`、双参数 `selectedCapabilities`、`FileTaskStore`、`TaskRuntime.answer / decide / restart` | 0.5.0 | 本示例默认使用 0.6.1。运行时负责执行和安全中断，宿主另外保存已核验字段、分组、版本以及补读和写入边界 |
| 可撤回能力授权 | `harness-runtime` 的三参数 `selectedCapabilities(..., stillAuthorized)` | 0.6.0 | 在组装、读取和审批后复核宿主授权。这里的完整示例最低使用 0.6.0 |
| 请求计费与安全步骤 | `ai-elements-core` 的 `ToolStepPolicy`、`harness-core` 的 `HistoryWindow`、`ModelRouter`、`harness-runtime` 的 `FileTaskSpend`、`FileToolSteps` | 0.6.1 | 在 0.6.1 及本地候选测试中启用。含图片的调用不作为可恢复的纯文本步骤 |
| 业务校验与提交 | 宿主解析器、授权、原件定位、候选合并、价格与事务 | 宿主负责 | 小数保留原始文本，逐字段验证。只允许一次局部补读，确认资料和批准提交分别处理 |

本次无新增库符号或私有协议。只需普通聊天时可直接复用 `AskUser` 及 `ChatController`，无需引入任务运行时。

## 最短接入路径

1. 使用 0.6.1 BOM。普通聊天使用 `ai-elements-chat` 与 `ai-elements-core`。如需独立任务，再加 `io.github.junelegency.harness:harness-runtime`。完整示例的 [Gradle 配置](build.gradle.kts) 只直接声明主 BOM、运行时和 Android 界面依赖。没有修改库或要求现有聊天接入方引入任务系统。
2. 把现有解析器接到 [Inspection.kt](src/main/kotlin/Inspection.kt) 的 `Validator`。以证据 ID、原件版本、字段路径、错误码、是否可重读记录问题。保留十进制原文。初读使用已有结果，A 保留，B 只修正 `/reading`，C 的归属和日期分别提问。原文件名、A/B/C 标记和显示位置都不作为查询键。
3. 在 [ReviewSession.kt](src/main/kotlin/ReviewSession.kt) 适配 `Access`、`Reader` 和提交事务。按当前身份、会话、用途、原件版本和目标图片能力解析。传给 `Reader` 的文件是瞬时单张 B，ID 已恢复为宿主 ID。示例固定一次补读、5 秒、预留 100 微美元，均为仿真参数。替换为宿主的计价与授权策略。
4. 保留原 `AskUser` 工具。同一请求的每个 `header` 都是证据 ID 加字段路径的短摘要，`label` 是稳定选项码。题目和翻译只用于显示。用 `askUserSchema` 校验结构，用 `QuestionAdapter` 保存 `ToolApprover.input` 的类型信息。示例只允许枚举值，拒绝缺项、额外键和自定义原文。普通聊天适配见 [ReviewSessionTest.kt](src/test/kotlin/ReviewSessionTest.kt) 的 `classicChatUsesStableGroupKeysEvenWithIdenticalLabelsAndReorderedQuestions`。
5. 独立任务保存宿主核验记录。调用 `TaskRuntime.answer` 时带上原任务、轮次和请求 ID。未回答时维持等待。暂不确定只保留相应组，拒绝与取消提问分别记录。确认资料后仍需单独申请保存，再调用 `TaskRuntime.decide`。审批前和写入前都重新校验授权及证据版本。

## 运行与验证

在 ai-elements-kotlin 仓库根目录使用 JDK 21、Android SDK 和已配置的 `ANDROID_HOME`。独立工程的库依赖仅从指定 Maven 仓库解析。Central 命令只构建巡检模块，其他开发示例可能使用更高版本。

```sh
tools/check-inspection.sh central
adb -s <测试模拟器> install -r -t samples/published-consumer/inspection/build/outputs/apk/debug/inspection-debug.apk
adb -s <测试模拟器> shell am start -n dev.ai.elements.samples.inspection/.MainActivity
```

打开「设备巡检」，选择「仅复核 B 的读数」。确认 C 与 A 是同一设备，日期先选「暂不确定」。点「仅确认未决项」，此时只显示日期题。选择日期后点「申请保存」，再单独批准或拒绝。任何等待页可取消任务。新建演示批次会使用新 ID。

自动化在专用测试模拟器上运行。每次切换 Maven 仓库重新构建和安装两个 APK。

```sh
adb -s <测试模拟器> install -r -t samples/published-consumer/inspection/build/outputs/apk/androidTest/debug/inspection-debug-androidTest.apk
adb -s <测试模拟器> shell am instrument -w dev.ai.elements.samples.inspection.test/androidx.test.runner.AndroidJUnitRunner
tools/check-inspection.sh candidate 0.6.1-local-inspection
```

候选命令使用工作区隔离仓库，缺包时才构建本地 Maven 产物。使用新的版本后缀验证新修改。0.6.1 与本地候选命令都会额外编译 [InspectionCandidateTest.kt](src/candidateTest/kotlin/InspectionCandidateTest.kt)，通过本机 HTTP 回环和 Ollama 客户端验证三次真实协议请求、只传 B 一次、余额不足和撤权零上传。`FileToolSteps.bind` 安装 `ToolStepPolicy`，只对可信非敏感步骤开放检查点。`FileTaskSpend.model` 对全部模型请求逐次预留和结算。未调用商用模型。

## 中断和隐私边界

- 页面重建继续观察同一个运行时。强制停止**本示例进程**并重新打开后，先显示已中断。只有已落盘 B 的有效修正且仍有待确认组时才提供「继续未决问题」。显式重启会创建新轮次和新问题，不复用旧协程、答案或审批句柄。已采纳的组由宿主保存，续问时只带未决组。
- 0.6.0 接受输入后会关闭该轮的可重启窗口。示例让部分回答正常结束，再由用户给同一任务追加下一轮。若恰在接受输入和业务落盘之间中断，请重新核对未持久化的组。补读发出前先落盘预留。补读结果不明时仅重新核验 B，不自动再发。写入前持久化 STARTED，处于 STARTED 或 UNKNOWN 时须核对原事务，禁止自动重放。
- `ToolCallContext.content` 会同时产生 `ChatEvent.File`。仅在私有收集器里使用 `runToolWithContent`，禁止把原始流直接连接含敏感历史的聊天、任务存储或步骤存储。示例没有挂载记忆能力。任务仅收到受控状态和用量，通知投影只含短任务 ID、状态和数量。候选测试额外检查文件、私有路径、原始响应和 Base64 不在两个快照中。真正敏感的步骤不应启用原生交换快照。
- [巡检 Skill](src/main/assets/skills/inspect-photos/SKILL.md) 通过 `SkillLibrary.assets` 扫描，并在每轮实际调用 `load_capability`。核对加载文本，记录 SHA-256 和阶段，切换内容会阻止沿用旧批次。入模内容不能修改 `toolsFor` 阶段白名单。统计只保留随机轮次标识、阶段、状态码、计数和耗时，界面显示摘要前缀。没有外部遥测、通知发送或网络权限。
- [MainActivity.kt](src/main/kotlin/MainActivity.kt) 使用公开合成仪表图、离线模型替身和本机模拟保存。数据保存在示例应用私有目录，未实现生产级加密、OCR 或外部事务。宿主需提供真实来源、能力探测、账号切换时取消旧工作、受保护的存储和幂等事务。这个示例不对用户资料做任何处理。
