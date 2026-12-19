# 安装与环境

先[选择接入方式](choose.md)。**0.6.1** BOM 统一管理界面、协议客户端、应用内 Agent、任务运行时和调度模块的版本。按需添加对应的依赖。

## 从 Maven Central 接入

在项目的 `settings.gradle.kts` 中确认已声明 Google 和 Maven Central 仓库。已有 `dependencyResolutionManagement` 时，将缺少的仓库加到原有配置中。

```kotlin title="settings.gradle.kts"
--8<-- "tools/doc-snippets/installation-repositories.gradle.kts"
```

把下面的依赖加到应用模块的 `build.gradle.kts`。BOM 对齐 AI Elements 版本。只用 UI 时，`ai-elements-ui` 会传递引入聊天模型。

```kotlin title="build.gradle.kts"
--8<-- "tools/doc-snippets/installation-dependencies.gradle.kts"
```

再根据功能添加依赖，下面是常用的完整坐标。

| 要接入的能力 | 在应用模块中添加 |
| --- | --- |
| AI SDK、AG-UI 或模型 API | `io.github.junelegency:ai-elements-core` |
| 端侧模型与工具组合 | `io.github.junelegency.harness:harness-core` |
| A2A 客户端 | `io.github.junelegency:ai-elements-a2a`，还要配置下方的 desugaring |
| 独立定时任务 | `io.github.junelegency.harness:harness-scheduler` |

例如，连接 AG-UI 时在同一个 `dependencies` 块里添加 `implementation("io.github.junelegency:ai-elements-core")`。可参考[完整集成工程](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/samples/published-consumer/integrations/build.gradle.kts)的可选依赖和打包设置。

## 使用源码构建 { #use-the-source-build }

从当前源码根目录安装离线示例。设备或模拟器需支持 Android API 26 或更高版本。

```bash
./gradlew :samples:personal-agent:installDebug
```

打开应用后点 **Save a note in the background**，在 **Inbox** 审核写入请求。完整操作见[个人助理](../guides/personal-agent.md)。

如需验证本地改动，运行[验证脚本](#verify-the-packages)，从 `build/consumer-repository` 解析全部模块。使用 Maven Central 时直接引入上方的 0.6.1 BOM。

## 独立后台调度 { #background-work }

普通 Android 应用可以只用调度 BOM，统一管理独立调度库、`harness-scheduler` 和 `harness-scheduler-runtime` 的版本。全量 BOM 也包含三者。

```kotlin
dependencies {
    implementation(platform("io.github.junelegency:ai-elements-scheduler-bom:0.6.1"))
    implementation("io.github.junelegency:ai-elements-scheduler")
}
```

在清单中注册应用的 Application，用户启用服务后调用 `registerCheck`。即使进程已退出，系统也能创建 Application 并回调。宿主用不含隐私的任务键读取当前授权及业务数据，自行交付结果并返回 WorkManager 执行状态。

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:plain-background-work"
```

- `periodic` 保留同名周期任务，改周期前先取消。`once` 与 `expedited` 会替换同名未完成的单次任务。`cancelAll()` 只影响本调度器。
- 系统可能延迟执行，周期最短 15 分钟。API 26–30 或加急额度耗尽时按普通任务调度。用户强行停止后需重新打开应用。
- 0.6.0 新增 `receipts()`，为每次调用记录执行 ID、结果、结束时间和单调时钟测得的耗时（毫秒）。用 `run.workId` 关联重试和周期执行。只有当前进程中还在执行的调用显示 `RUNNING`。旧启动记录没有执行 ID，重启后缺少结束证据的记录显示 `UNKNOWN`。重试会结束本次尝试，启动前取消没有回执。仅在任务已排队且平台给出估计时读取 WorkManager 的 `WorkInfo.nextScheduleTimeMillis`。
- 用 `observe(name, recurring)` 观察 WorkInfo。默认进程中的 `history()` 记录最近 100 次 Worker 启动，包含任务名、请求 ID、请求模式、入队与执行时间、进程启动时间、PID 和尝试序号。业务是否完成、通知是否送达由宿主另行记录。`clearHistory()` 清除诊断历史。
- 返回前台后重新读取 `BackgroundAccess.read(context)`。在用户点击时调用 `launchSettings(context, page)`，返回系统接受的目标页、回退页 `APP_DETAILS` 或没有入口时的 null。原有 `openSettings` 仍返回布尔值。用 `guidance(context)` 显示本机操作路径。打开页面后，自启动是否允许仍需手动核对。

### 在 Demo 检查后台运行 { #background-guide }

进入**设置 → 后台运行检查**。本机智能体的定时任务和主动服务中也有入口。点击「30 秒后自测」再返回桌面。稍后回到此页，查看实际耗时、进程是否重建及通知是否提交系统。自测不调用模型或网络。未授予通知权限时仍可执行。一次成功只能说明这次任务得到调度，通知是否被用户看到还受系统策略影响。

| 检查项 | 核对内容 |
|---|---|
| 任务通知 | 检查应用通知和两类任务通知渠道。Android 13 及以上首次点击时可请求权限，已请求过则打开通知设置。 |
| 应用后台用电 | 查看本应用的后台限制。厂商省电策略可能另行生效。 |
| 自启动 | 小米、Redmi、POCO、华为、荣耀、OPPO、realme、一加、vivo、iQOO 和魅族依次尝试当前品牌的候选入口。三星与未知机型使用手动指引和应用详情。 |
| 电池优化 | 打开系统优化名单。取消优化可能增加耗电，按实际延迟决定是否调整。 |
| 省电模式 | 查看全局状态，按需打开系统省电设置。 |

应用进程被回收后，系统可以为符合条件的工作重建进程。划掉最近任务的效果因机型而异。强行停止后需用户重新打开应用。参见 [Android 停止状态](https://developer.android.com/about/versions/15/behavior-changes-all#package-stopped-state)和 [Doze 限制](https://developer.android.com/training/monitoring-device-state/doze-standby)。

参考[独立示例和模拟器冷启动检查](https://github.com/JuneLeGency/ai-elements-kotlin/tree/main/samples/published-consumer#cold-start-check)及 [Android 工作请求说明](https://developer.android.com/develop/background-work/background-tasks/persistent/getting-started/define-work)。

## 模块一览

以下模块的 group 为 `io.github.junelegency`。

| 模块 | 职责 | minSdk |
|---|---|---|
| `ai-elements-chat` | 与协议无关的聊天模型（类似 AI SDK `UIMessage`）、`ChatEvent`、`ChatBackend` 和 `ChatController`（类似 `useChat`）。无网络、无 Compose。 | 24 |
| `ai-elements-core` | AI SDK、AG-UI 协议客户端、模型 API、Agent 循环、`SubAgents`、`Skills`、MCP 和 OAuth。作为 `ChatBackend` 或能力构建在 `ai-elements-chat` 之上，无 Compose。 | 24 |
| `ai-elements-ui` | Compose 组件与 `AiElementsTheme`，只依赖 `ai-elements-chat`，因此也能渲染自定义 backend。 | 24 |
| `ai-elements-genui` | 原生 A2UI v1.0 surface（Basic Catalog，可扩展）和 `JsxPreview`。 | 26 |
| `ai-elements-genui-google` | 可选的 Google A2UI 渲染器，用于协商为 v0.9/v0.9.1 的会话，依赖 AndroidX A2UI 1.0.0-alpha03。 | 26 |
| `ai-elements-mcp-apps` | MCP Apps 宿主：在沙箱 WebView 中显示 MCP 工具的 `ui://` 视图，并通过桥接与服务器通信。 | 24 |
| `ai-elements-notifications` | Agent 运行时的 Android 16 Live Update 和运行结束时的回复通知。此模块会引入通知权限，因此为可选模块。 | 24 |
| `ai-elements-a2a` | 基于官方 Java SDK 的 A2A 1.0，将远程 Agent 作为 provider 或子 Agent；需要 core library desugaring。 | 26 |
| `ai-elements-acp` | 基于官方 Kotlin SDK 的 Agent Client Protocol，将编码 Agent 作为 provider。 | 24 |
| `ai-elements-koog` | 将 JetBrains Koog Agent 用作 `ChatBackend` 或 harness 模型绑定。 | 26 |
| `ai-elements-mermaid-native` | 使用 Compose Canvas 而非 WebView 绘制 Mermaid；实验性模块。 | 24 |
| `ai-elements-scheduler` | 普通后台任务、启动记录和设置入口。 | 26 |
| `ai-elements-scheduler-bom` | 对齐三个调度库。 | — |
| `ai-elements-bom` | 对齐这里所有模块的版本。 | — |

应用内 Agent 能力的 group 为 `io.github.junelegency.harness`：

| 模块 | 工具与职责 | minSdk |
|---|---|---|
| `harness-core` | `AgentHarness`、`ModelRouter`、`AgentIdentity`、`UserProfile`、历史窗口/压缩、公共提供商 HTTP 原语及 `OpenAiImageGeneration`。 | 24 |
| `harness-web-search` | 多服务联网搜索、原生路径选择，支持按需配置密钥。 | 26 |
| `harness-web-fetch` | 限定 HTTPS 主机读取网页，运行时引入 jsoup。 | 26 |
| `harness-knowledge` | 本地检索、`OpenAiEmbeddings`/`VectorKnowledge`/`withRerank`、`TextDocumentParser` 与 `OpenAiVisionOcr`。 | 26 |
| `harness-runtime` | 端侧任务调度、共存切换路由（`ExecutionMode`/`conversationBackend`）、持久化、模型与工具预算、跨轮次结果投递与主动汇报。 | 24 |
| `harness-filesystem` | `read_file`、`write_file`、`edit_file`、`list_directory`、`search_files`、`find_files`、`create_directory`、`file_info`，操作工作区及用户分享的文件夹。 | 26 |
| `harness-memory` | `write_memory`、`read_memory`、`delete_memory`、`search_memory`、`MEMORY.md`，以及 `MemoryReview`/`MemoryConsolidator`。 | 26 |
| `harness-planning` | `write_plan`、`read_plan`、`add_task`、`update_task_status(es)`、`remove_task`；驱动 `Plan` 组件。 | 26 |
| `harness-shell` | 通过可插拔运行时提供 `run_command`、`start_command`、`check_command`、`stop_command`。 | 26 |
| `harness-sandbox-proot` | 通过 PRoot 运行 Alpine Linux；附带可执行文件遵循 GPL-2.0，见其 NOTICE。 | 26 |
| `harness-browser` | 在离屏 WebView 中提供 `navigate`、`snapshot`、`click`、`type_text`、`get_text`、`screenshot` 等工具。 | 26 |
| `harness-device` | 设备信息、剪贴板、日历、联系人、定位、闹钟和通知；按需申请权限。 | 26 |
| `harness-speech` | 平台 TTS（`speak`、`stop_speaking`）及兼容 OpenAI 的 `OpenAiTranscription` 与 `OpenAiSpeechSynthesis`。 | 26 |
| `harness-scheduler` | `schedule_task`、`list_scheduled_tasks`、`cancel_scheduled_task`：使用 WorkManager 在后台运行。 | 26 |
| `harness-scheduler-runtime` | 把定时任务和事件条件接入个人助理运行时。 | 26 |

按需添加 `harness-scheduler-runtime` 可把 WorkManager 任务和事件订阅接到同一任务中心，它会传递引入调度模块和运行时。库随附 R8 consumer rules。

## 环境要求

- 经过消费工程验证的基线为 JDK 21、Gradle 9.9.4、AGP 9.5.3、Kotlin 2.5.0、`compileSdk` 37.2 和 Java 17 字节码。更旧的消费端工具链尚未认证。`ai-elements-a2a` 需要 [core library desugaring](https://developer.android.com/studio/write/java8-support#library-desugaring)。
- 使用 Compose 和 Material 3 1.5（Expressive）。本库使用 AGP 9.5.3、Kotlin 2.5.0 和 Compose 1.13.1 构建。
- `harness-sandbox-proot` 从原生库目录运行 PRoot，因此必须解压原生库：`android { packaging { jniLibs.useLegacyPackaging = true } }`。

Compose UI 1.13.1 和 Material 3 1.5.0 均为稳定版。可选的 Google 渲染器使用 AndroidX A2UI 1.0.0-alpha03。AI Elements BOM 对齐本库模块，应用自行管理 AndroidX 版本。参见 [API 稳定性](../develop/api-compatibility.md)。

新建 Compose 应用时，启用 Compose compiler 插件和 `buildFeatures.compose = true`，将 Java source/target compatibility 设为 17，并添加 `androidx.activity:activity-compose:1.13.0`。ViewModel 示例还使用 `androidx.lifecycle:lifecycle-viewmodel-compose:2.11.0` 与 `androidx.lifecycle:lifecycle-runtime-compose:2.11.0`。

### A2A 消费端配置

```kotlin
--8<-- "tools/doc-snippets/installation-a2a.gradle.kts"
```

处理重复元数据时，仍需在分发包中保留依赖的许可证声明，详见仓库 NOTICE。仅添加这些 packaging exclusions 不能代替许可证署名。

### 验证发布包 { #verify-the-packages }

在仓库根目录运行以下命令，本地验证使用单独的版本号。

```bash
tools/check-published-consumer.sh 0.6.1-local-check
```

[独立消费工程](https://github.com/JuneLeGency/ai-elements-kotlin/tree/main/samples/published-consumer)从生成的 Maven 仓库解析六个示例，检查依赖分层，并执行 Debug、Release（含 R8）和 Lint。仅使用 UI、纯客户端、传统 Agent、个人助理、独立调度以及完整集成各有一个消费模块。
