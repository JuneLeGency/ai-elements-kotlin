# 应用内 Agent

`AgentHarness` 在 Android 应用里运行 Agent 循环。`ModelBinding` 连接模型，每个 `Capability` 提供工具、说明或上下文。组装得到的 `ChatBackend` 可以复用服务端聊天使用的 `ChatController` 和 Compose 组件。模型本身也可以运行在其他机器上。

## 用户资料 { #user-profile }

**0.7.0** 在 `harness-core` 提供 `UserProfile` 和 `AgentHarness.backendWithUserProfile`。从 `dev.ai.elements.harness` 导入，普通应用内 Agent 无需引入 Compose、任务运行时或记忆模块。只传入用户对当前接收方确认的字段。人格、工具、审批与预算独立配置。

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:user-profile"
```

Demo 选择直连模型后，打开「设置 → 本机智能体 → 用户资料」。称呼、回复语言各限 80 字符，日常习惯和长期偏好各限 512 字符。每项单行填写，默认仅本机保存。分别勾选「普通聊天」和「新助理任务」，确认并保存。每项显示来源和上次更新时间。

- 更正或撤回会使受影响范围的旧授权失效。任务只保存不透明引用，失效后需重新派单。未授权的历史任务不会补领资料。只调整聊天可见字段，任务授权保持有效。
- Demo 按连接、端点、模型和凭证代次隔离。自动路由提示、子智能体、任务角色、定时任务、远端 Agent、OAuth、Koog 及有备用模型的路径均不注入资料。独立获准的新助理任务仍可获得自己的字段。
- 取消勾选并保存即可撤回，清空字段并保存即可删除。清除所有资料也会移除旧连接下的内容。操作只影响后续使用。模型可能在回答或工具参数中复述资料，已有记录需要单独保护。Demo 使用应用私有的本地偏好存储，未另加密，请勿保存秘密。
- 授权回调要核对原始版本，失效时停止执行。宿主在写事务内再检查权限，使用自定义模型绑定时要逐一确认外发目的地。主助理的资料不会自动加入本地子智能体指令。

## 助理人格 { #assistant-identity }

在 0.6.1 Demo 中，选择直连模型后打开「设置 → 本机智能体 → 助理人格」。新建档案，填写名称和需要的角色、性格、表达风格、价值偏好及回答边界。名称最多 80 字，其他字段合计最多 4,096 个字符。不要写入密钥或隐私资料。

1. 保存 v1 后选择「普通聊天与前台派单」，点「应用」。新建对话，观察风格。选择「新建助理任务」后再次应用，派发一项任务。
2. 编辑并保存 v2。只有显式应用到的角色才会换版本。切换到第二个模型，再次选择同一档案即可复用。笔记、工具列表、预算和审批沿用各自的配置。编辑时可以从旧版文字开始，保存后形成新版本。
3. 在任务执行记录中核对派单时的名称和版本。追加、排队和重启仍用原版。解除角色绑定会撤销该角色的所有历史版本引用。删除档案会移除其所有版本和关联，依赖这些版本的任务不能继续。旧消息与已发出的请求不会被撤回。

普通聊天、独立助理任务、对话子智能体和自动派单的任务角色分别选择。连接、端点、主模型或凭证变更后需重新选择。已获准的同连接备用模型可能收到当前指令。离线展示和远程服务可以在本地管理档案，但不自动接收；定时工作不继承聊天人格。

只引入 `harness-core` 即可使用。宿主负责保存、选择并固定修订版。使用 `AgentIdentity` 创建不可变快照，传入 `backendWithIdentity`。子智能体需要单独调用 `withIdentity`。模型只收到指令文本，本机档案 ID 和版本号不会放入该指令。

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:assistant-identity"
```

人格是可信宿主提供的行为指引。不同模型的表达可能有差异。工具权限仍需由执行层检查，敏感操作仍需真实审批器。把用户偏好与可撤回的记忆放在各自的作用域，不将不可信检索文本拼入人格。

## 角色指令与记忆 { #role-and-memory }

在直连模型配置里编辑「系统提示词」，在本机子智能体编辑页填写「指令」。例如主模型要求简短回答，编辑助手额外要求保留专有名词，后一条仅在调用编辑助手时生效。远端智能体自行管理提示词。Compose 的 `Persona` 组件展示语音活动状态。

可选模块 `harness-memory` 支持 `MEMORY.md`、主题笔记与检索。将可信角色指令和读取到的笔记分开提供。生产应用应为每位使用者指定稳定账号标识和独立的私有目录。

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:role-and-memory"
```

`LayeredMemory` 从用户、项目、会话、任务四层提取有长度限制的主笔记片段。工具只操作最具体的一层。0.6.1 中 `write_memory` 和 `delete_memory` 请求审批，读取和搜索无需修改审批。宿主需要接入真实审批器。直接调用工具的执行方法或配置始终批准会跳过交互确认。

## 记忆中心 { #memory-center }

在 0.6.1 Demo 选择本机运行的模型，打开「设置 → 本机智能体 → 记忆中心」。页面顶部显示目标连接和模型。可按文件名或正文搜索、新建、编辑、删除笔记。`MEMORY.md` 是主笔记。主题文件用英文字母或数字开头，可包含短横线、下划线和点，最多 80 个字符，包含自动补全的 `.md` 后缀。超出 65,536 字符的笔记只提供部分预览。

- **隔离。** 普通聊天按连接 ID、协议、服务地址、模型、认证方式和凭证版本选择笔记。修改显示名称或系统提示词不会换笔记。更换密钥、登出或移除配置会改变归属。旧目录保留，不会自动绑定新凭证。Demo 不能从 API 密钥推断真实用户身份。生产应用应由自己的账号系统提供稳定标识。
- **授权。** 总开关与当前连接开关共同控制记忆。暂停后仍能在本机管理笔记。使用工具的直连普通聊天可以发送主笔记和主题名。选择了备用路由的普通对话不自动加载笔记。子智能体、定时任务和远端智能体不会自动获得父级笔记。已经发出的请求及历史消息不受删除影响。
- **新任务。** 默认只读写本任务的笔记。单独开启共享后，新建的、未绑定备用路由的本机助理任务可读取当前主笔记片段。其他主题不会自动进入任务上下文。任务工具仅写本任务。关闭授权会阻止绑定原授权的任务继续使用，重新开启不能复活旧授权。
- **升级。** 打开「旧笔记」，选择以前共用的普通聊天笔记并核对内容和目标，再点「复制到当前模型」。原件保留。同名时先换个目标名称。旧任务不能自动获得新权限，旧任务笔记不在此导入入口中，原执行历史仍可回看。

仅依赖 `harness-memory` 即可接入。宿主选择账号专用目录，在用户确认后再次核对所有者，再调用复制方法。

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:reviewed-memory"
```

`FileMemoryStore.scoped` 与 `LayeredMemory.files` 共用目录规则。复制只接受完整且版本、内容一致的预览，目标写入要求文件尚不存在。冲突时重新读取并让用户核对。不要把笔记目录挂到模型可访问的工作区。跨设备同步和独立人格档案另行接入。

### 记忆整理建议 { #memory-review }

0.7.0 在 `harness-memory` 中提供 `MemoryReview` 与 `FileMemoryLedgerStore.scoped`。新增、更新、移除建议都带有可追溯的 `MemorySource` 来源（会话、轮次、可选任务/运行、摘录与时间），入队不会修改笔记。每条建议必须由用户按当前账本版本显式 `confirm` 或 `reject`，执行前会再次核对授权。

- **防止自动复活。** 已拒绝的建议、已确认的移除以及手动删除的笔记，账本仅保存归一化后的 SHA-256 指纹，不保留已删原文，后续扫描不会再次提出同一内容。
- **去重、冲突与过期。** 归一化重复项、冲突的待处理修改、过期的 `baseVersion` 和已到期建议会在写入前被拦截。
- **仅扫描已完成轮次。** `MemoryReview.scan` 严格匹配 `HistoryScope`，跳过流式、临时结果和等待审批的轮次，并按轮次原子提交已处理标记与候选列表，避免重启后重复调用或重复计费。
- **受控预算提取。** `MemoryConsolidator` 在零工具模式下运行，认领前先检查 `canAfford`，并在调用模型**之前**提交 `MemoryReview.claimTurn`（崩溃或远端结果未知时不会重复计费），校验引用摘录确实出现在原轮次中，同时记录 `baseVersion` 与 `expiresAt`。搭配 `FileTaskSpend.singleRequest`、`canAfford` 和 `isLimit` 可共享账户级费用上限，无需让 `harness-memory` 依赖 `harness-runtime`。
- **Demo。** 打开「记忆中心 → 整理建议」查看每条建议的来源、原内容与拟改动，逐条确认或拒绝，并回看最近的处理记录。为当前连接配置模型费用上限后，可点击「从当前会话提取」对属于该连接的已完成轮次发起受控提取。删除笔记时会同步记录遗忘指纹；清理任务时会一并删除该任务作用域的评审账本。

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:memory-review"
```

## 从一个会话开始 { #start-with-one-conversation }

在仓库根目录执行 `./gradlew :samples:in-app-agent:installDebug` 安装[应用内示例](https://github.com/JuneLeGency/ai-elements-kotlin/tree/main/samples/in-app-agent)。示例默认从模拟器访问开发机 11434 端口的 Ollama，需要先准备好 `qwen3:4b` 模型。使用真机时，请改成设备能访问的模型地址。如果希望直接离线运行，可以试试[个人助理示例](personal-agent.md#try-the-offline-sample)。

按[安装指南](../getting-started/installation.md)引入 `ai-elements-ui`、`harness-core`、`harness-filesystem` 和 `harness-planning`。下例由 ViewModel 管理控制器。可以让模型先制定一个小改动的计划，在写入之前列出工作区文件。

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:minimal-in-app-agent"
```

只需要聊天时，上面的控制器就能工作。需要独立派单时，再加入[任务运行时](personal-agent.md)。

## 能力

| 能力 | 模块 | 工具 |
|---|---|---|
| `FileSystem` | `harness-filesystem` | `read_file`、`write_file`、`edit_file`、`list_directory`、`search_files`、`find_files`、`create_directory`、`file_info` |
| `Shell` + `AlpineSandbox` | `harness-shell`、`harness-sandbox-proot` | `run_command`、`start_command`、`check_command`、`stop_command` |
| `Memory` | `harness-memory` | `write_memory`、`read_memory`、`delete_memory`、`search_memory` |
| `Planning` | `harness-planning` | `write_plan`、`read_plan`、`add_task`、`update_task_status(es)`、`remove_task` |
| `WebFetch` | `harness-web-fetch` | `web_fetch` |
| `KnowledgeSearch` | `harness-knowledge` | `search_knowledge` |
| `WebSearch` | `harness-web-search` | `web_search` |
| `WebBrowser` | `harness-browser` | `navigate`、`snapshot`、`click`、`type_text`、`get_text`、`screenshot` 等 |
| `DeviceTools` | `harness-device` | 设备信息、剪贴板、日历、联系人、定位、闹钟、通知 |
| `Speech` | `harness-speech` | `speak`、`stop_speaking` |
| `Scheduler` | `harness-scheduler` | `schedule_task`、`list_scheduled_tasks`、`cancel_scheduled_task` |
| `Skills` | `ai-elements-core` | `load_capability` |
| `AskUser` | `ai-elements-core` | `ask_user_question` |
| `McpToolset` | `ai-elements-core` | 用户 MCP 服务器的工具 |

要增加一项业务操作，实现 `AgentTool`，再通过 `StaticCapability` 提供给模型。修改用户数据的操作应声明 `requiresApproval`。需要逐轮更新上下文时，可直接实现 `Capability`。内置工具沿用 [Pydantic AI Harness](https://github.com/pydantic/pydantic-ai-harness) 的约定。

下面的完整示例还使用了可选的沙箱、Shell、记忆、技能和 MCP 集成。调用方提供 Android 上下文、模型密钥、`McpServerStore` 和 ViewModel。能力工厂会在每轮调用。若计划需要跨轮次保留，请为每个会话复用同一个 `Planning` 实例，或注入持久化的 `PlanStore`。

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:in-app-agent"
```

## 限制文本结果 { #text-output-limits }

在 `harness-core` 中可为纯文本能力调用 `withTextOutputLimit(maxChars)`。它保留结果的开头和结尾，标明省略内容，按 UTF-16 代码单元计数且不截断代理对。审批、进度、附件和来源保持原样。要求完整 JSON 或可执行内容的工具请避免使用。Demo 的外部搜索采用 12,000 个字符上限。

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:limit-tool-text"
```

## 模型路由与受控回退 { #model-routing }

0.6.1 从 `dev.ai.elements.harness` 导入 `ModelCandidate` 和 `ModelRouter`。候选列表由宿主决定，取代配置中的默认模型选择。所有候选共用服务地址、提供商协议、凭证、指令和本地工具。接入前需核实服务商的路由和计费规则。

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:model-router"
```

路由器在读取密钥前检查工具和图片需求，选用第一个符合条件的模型。没有匹配项时在发送前停止。示例中，带图片的请求只会用第一个模型。若需按需发现工具，可将同一 `ToolSearch` 实例传给 `route.model` 的 `toolSearch` 参数和能力列表。支持应用内 OpenAI Chat Completions、OpenAI Responses、Anthropic Messages、Gemini 与 Ollama 客户端。

| 情况 | 行为 |
|---|---|
| 未配置 `fallbackOn` | 只使用一个符合条件的模型。 |
| 首次请求收到已允许的 429 或 503 | 需服务商确认请求尚未处理，最多尝试一个符合条件的备用模型。 |
| `Retry-After` 为正数、日期或无法识别的值 | 尊重等待要求，本轮停止，不自动等待或重发。 |
| 鉴权失败、请求超时、断线或响应已经开始 | 停止。处理状态不明、工具报错、模型拒答和审批结果都不会触发切换。 |
| 模型发起工具调用 | 后续请求固定在该模型，审批与任务累计预算继续生效。 |

`stillAuthorized` 应快速核对首次派单的授权和凭证版本，支持多线程调用。发送前及工具获批后都会复核。`onAttempt` 仅回报候选序号、状态和可用的 HTTP 状态码。切换可能改变价格。服务端网关仍可按其自身策略选择上游。

Demo 的「设置 → 本机智能体 → 备用模型」只保存一条配置。输入当前服务下的其他模型 ID，确认服务行为后保存。新建的助手与研究员任务需要单独勾选授权。已有任务不会自动获取新路由，更换配置会使原有路由授权失效。定时任务、远程智能体、本地子智能体、OAuth、Koog、自定义推理强度、托管搜索和历史检索保持原有路径。

## 检索历史对话 { #conversation-search }

0.6.1 的 `harness-core` 增加 `ConversationSearch`，沿用 [Pydantic AI 会话检索](https://pydantic.dev/docs/ai/harness/conversation-search/)工具名。模型只提供关键词，宿主指定账号、会话、可选任务和授权检查。默认需要审批，请传入实际的审批处理器。批准后，匹配片段可能发送给本轮模型。

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:conversation-search"
```

- 从裁剪前的原始记录按时间顺序读取已完成的 `HistoryTurn` 问答对，使用写入时记录的 `HistoryScope`。数据源先按授权过滤，工具再复核归属后排序。不要用当前账号给旧记录重新打标签。任务标识为空时只匹配前台会话。
- 分配时固定不含凭证的账号标识和授权版本，在 `grantIsCurrent` 中与当前授权比较。使用 `ProviderStore` 时，可同时检查 `credentialRevision(id)`、模型配置、账号和端点。直接写入 `SecretStore` 不会更新该版本。普通模型输入的访问范围仍由宿主管理。
- 任务使用 `harness-runtime` 的 `task.historyTurns(assignedAccount)`，只选恢复边界之后、回执能唯一确认的已完成轮次。显式允许 `ConversationSearch.TOOL_NAME`，通过 `selectedCapabilities` 加载，避免加入可自动重放的只读工具。参见[独立消费示例](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/samples/published-consumer/personal-agent/src/main/kotlin/Grants.kt)。
- 工具只接受 `query`，最多 1,000 个字符和 32 个不同词项。按字面匹配词频和文本长度进行 BM25 排序。最多扫描最近 1,000 个合格轮次，每条最多 32,768 个字符，总计最多 200 万个字符。达到扫描上限会提示。默认返回 5 个片段，每段正文最多 500 个字符。只检索用户和助手的可见文字，排除附件、推理、工具输入输出、元数据和其他回答分支。可见文字中引用的私人信息仍可能被命中。
- Demo 的「设置 → 本机智能体」有两个独立开关，默认都关闭。先启用「检索当前对话」，使用离线模型在普通本机会话发送 `虹膜项目编号 451`，再发送 `search_conversation_history {"query":"虹膜"}` 并批准。仅本次授权后记录的轮次可检索。「新任务检索自身历史」只允许新建的助手和研究员任务检索自身历史。关闭开关会使相应旧授权失效。定时任务和远程智能体不会继承权限。

## 精简模型历史 { #history-window }

0.6.1 的 `harness-core` 提供 `dev.ai.elements.harness.HistoryWindow` 和 `withHistoryWindow`。Demo 在「设置 → 本机智能体 → 精简发送给模型的历史」提供开关，默认关闭。开启后，本机对话和个人助理任务以 25 条消息为目标，固定所有包含工具操作的轮次。远程智能体的历史保持原样。

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:history-window"
```

连续用户消息及其全部回复构成一轮。先保留首轮、当前请求、待处理操作与应用指定的轮次，再用剩余空间容纳最近的完整轮次。例如，已经完成三轮一问一答，再发一个问题，窗口设为 5 条时，模型会看到第一轮、第三轮和新问题。只有发生省略时才在模型指令中提示省略的消息数。

- 用 `window.select(history)` 预览所选消息、`omittedMessages` 和 `exceedsLimit`。设置 `preserveFirstTurn = false` 可让早期首轮移出窗口。受保护内容允许超出目标。若设置 `failOnOverflow = true`，超限时会在发出模型请求前停止。
- `HistoryWindow.tokens` 使用宿主对每条消息的非负估算值。需为指令、工具定义、多媒体开销和模型回答另留空间。裁剪本身不产生额外模型调用。
- 只用于应用内模型绑定。先按当前账号和任务隔离历史，再应用窗口。完整记录、原始来源和任务累计预算保持不变。续接回执和空历史原样传递。单轮内容过长仍需配合工具输出限制等措施。

### 压缩历史工具输出与省略轮次摘要 { #history-compaction }

0.7.0 在 `harness-core` 提供 `withHistoryCompaction`，在 `HistoryWindow` 之上组合两项仅作用于出站请求、不修改已存消息、审批、来源或附件的可选能力：

- **`ToolOutputCompaction`。** 保留最近 `keepRecentOutputs` 条已完成输出以及所有进行中、临时或待审批调用，仅将更早且超出 `maxHistoricalOutputChars` 的已完成 `ToolPart.output` 压缩为保留首尾与省略标记的片段。该能力面向转发完整 `ToolPart` 历史的后端（如 AI SDK、AG-UI）；内置直连模型客户端在历史轮次中仅发送文本与图片。
- **`summarizeHistoryWithModel`。** 使用零工具的 `ModelBinding`（如配合 `isBudgetStop = FileTaskSpend::isLimit` 的 `FileTaskSpend.singleRequest`）总结被省略轮次的纯文本。剔除工具、推理、附件和元数据，转义尖括号，通过 `HistorySummaryCache`（`InMemoryHistorySummaryCache`）按前缀 SHA-256 缓存，并以带 XML 转义的 `DataPart.MODEL_CONTEXT` 附在当前请求上。遇到错误、撤权、工具调用尝试或预算停止时自动回退为普通省略提示。

## 按需工具发现 { #tool-search }

0.6.1 可用 `harness-core` 中同一个 `ToolSearch` 实例提供能力和模型绑定。参考 [Pydantic AI 的本地 search_tools](https://pydantic.dev/docs/ai/capabilities/tool-search/)，支持 OpenAI Chat Completions、OpenAI Responses、Anthropic Messages、Gemini 和 Ollama 的应用内循环。其他后端和 Koog 保留原接入方式。

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:discover-tools"
```

首次请求不发送指定工具的定义。模型调用 `search_tools`，传入 `queries` 字符串数组，每次 1–8 个关键词或工具名，每项最多 128 个字符。优先匹配完整名称，再按名称和描述中的完整词命中数排序，同分按注册顺序。无匹配时正常返回。每次默认最多加入 5 个匹配工具，后续请求携带它们的原始定义。新一轮重新开始。

只延迟工具定义的发送，能力工厂、指令和上下文仍照常处理。发现工具不会授予权限。个人助理应显式允许 `ToolSearch.TOOL_NAME` 和目标工具，并将两组能力都交给 `selectedCapabilities`。发现操作占用一次调用额度。执行命中工具时仍需通过原有审批与授权检查。

## 检测工具调用循环 { #tool-loop-detection }

0.6.1 支持此功能。从 `harness-core` 导入 `dev.ai.elements.harness.withToolLoopDetection`。普通会话可直接使用下列后端，个人助理也可从任务的后端工厂返回它。示例只在同一调用连续三次得到相同结果时停止，允许结果持续变化。

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:tool-loop-detection"
```

三种调用检查参考 [Pydantic AI Detect Loops](https://pydantic.dev/docs/ai/harness/detect-loops/)。默认检查最近十次完成的本地调用，依次判断同一调用的最近三次结果相同、两种不同调用交替三组、同一调用累计五次。各阈值设为 `null` 可关闭该项。应排除有意轮询、结果相同但仍在推进的工具。

每次收集都建立新窗口，仅保留摘要值。比较审批修改后的参数、模型可见的最终结果或错误，以及返回模型的附件。忽略 JSON 对象键顺序，保留数组顺序。临时进度、被拒绝的调用、服务商托管调用不计入。截断可能让不同结果看起来相同。触发停止的调用已经执行，仍需事前审批、预算和幂等控制。并行中已经发出的动作无法撤回。

最后一次工具事件发出后抛出 `ToolLoopException`，可通过 `pattern` 查询类别，不含参数或结果原文。任务运行时记为 `TOOL_LIMIT` 并释放执行名额。追问和重启使用新窗口，任务累计预算继续生效。无需添加工具、协议事件或 UI 依赖。

## 联网搜索 { #web-search }

0.6.0 起可用。API 26 以上的应用可单独引入 `io.github.junelegency.harness:harness-web-search`，联网时由应用声明 INTERNET 权限。使用支持工具调用的模型。将 `offlineSearch()`、`BraveSearchProvider(key)`（LLM Context 权限）或 `TavilySearchProvider(key)` 传给下面的函数。搜索密钥由宿主管理，与模型凭证分开。

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:web-search"
```

| 使用场景 | Kotlin 提供商 | 配置 |
|---|---|---|
| 主题和定义 | `DuckDuckGoInstantAnswerProvider()` | 无需密钥。即时答案可能为空，不包含完整网页排名。 |
| 百科 | `WikipediaSearchProvider("zh")` | 无需密钥，Demo 可选 7 个语言站点。 |
| 指定网页引擎 | `SearchApiProvider(key, "duckduckgo")` | SearchApi.io 接收查询并使用所选引擎。8 个引擎共用同一份 SearchApi.io 密钥和额度。 |
| 自建元搜索 | `SearXNGSearchProvider(url, listOf("duckduckgo"))` | 填 HTTPS 实例根地址并启用 JSON。可指定英文逗号分隔的引擎名称，留空采用实例默认值。 |
| 网页与摘要 | `BraveSearchProvider`、`TavilySearchProvider`、`ExaSearchProvider`、`YouSearchProvider`、`FirecrawlSearchProvider`、`KeenableSearchProvider` | 分别使用自己的 API Key。 |

SearchApi.io 支持 `duckduckgo`、`google`、`bing`、`baidu`、`sogou`、`yahoo`、`yandex` 和 `naver`。密钥由应用提供，模型不能改选引擎。需要节约额度时，可把每轮搜索上限设为 1。每次“测试连接”也会发送一次查询。每次结果数限制返回给模型的条目数，计费规则由提供商决定。

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:search-engines"
```

工具默认请求审批，调用方需要传入实际的审批处理器。每次收集工具最多调用三次，每次最多返回五条。模型只提供查询词，搜索服务收到查询词，模型看到摘要与链接。来源列表记录候选结果。直接使用 `provider.search(SearchRequest(query))` 时，审批和预算由调用方负责。

在 Demo 的「设置 → 本机智能体 → 联网搜索」选择离线示例并启用。在离线模型中输入 `web_search {"query":"Agent"}`。允许新任务使用后，可从个人助理委托相同请求。分派模式的主会话只负责路由。助手和研究员任务会绑定当前授权，定时、监听和远程任务不继承。修改搜索配置后需新建委托。搜索可能计费，不应加入可自动重放的 `readOnlyTools`。

### 来源时间与失败处理 { #search-provenance }

导入 `dev.ai.elements.harness.search.*`。示例假设应用已取得授权、确认可发送的关键词，并将示例域名换成宿主清单。成功但无结果时返回空列表，调用失败时返回 null，协程取消继续向上抛出。

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:search-provenance"
```

- 保留 `SearchItem(title, url, snippet)`。分别读取 `providerId`、`publishedAt`、`updatedAt` 和 `retrievedAt`。自定义适配器可用 `withMetadata` 补充信息。内置客户端为同一响应记录一次检索时间。缺失值保留 null，只有日期或没有时区时保留原精度，索引和抓取时间不能用于判断发布时间。
- Exa、Keenable、SearXNG 和[博查](https://docs.bocha.cn/api-reference/web-search)可提供发布日期。[Tavily](https://docs.tavily.com/documentation/api-reference/endpoint/search) 和 [Brave](https://api-dashboard.search.brave.com/documentation/services/llm-context) 的日期可能表示发布或修改，单独放在 `estimatedAt`。摘要和服务商日期都需要核实。
- 在 `dev.ai.elements.core.model` 导入 `Message.sourceDetails`。使用任务模块时，可在 `dev.ai.elements.harness.runtime` 导入 `AgentTask.reportSourceDetails()`，顺序与原来的报告链接一致。只有原回答中存在有效的显式引用标注，才会标为 `cited`。纯文本回答缺少标注时无法断定是否使用过该来源。数字序号不足以确认引用。本地元数据不会随 AI SDK 请求发送。
- `provider.capabilities` 给出密钥要求、库的结果上限（10 条）和强制域名过滤支持。博查与 Tavily 可选包含或排除一组域名，允许 1–100 个 DNS 名称，包含子域。宿主构造 `WebSearch` 前固定限制，适配器将条件发给上游并复查返回的域名。不支持的限制在发送前拒绝。语言、地区、时间范围、安全搜索和深度暂未统一，宿主有硬性要求时应拒绝不满足条件的来源。
- 直接调用时捕获 `SearchFailure`，按 `kind` 分支。业务失败时 `httpStatus` 可能为 200。`retryAfter` 是可选的 [HTTP 等待时长](https://www.rfc-editor.org/rfc/rfc9110.html#section-10.2.3)，`retryable` 是可能为空的建议。默认不重试或切换服务。`observed` 每次只回报请求标识、来源、耗时、结果数、状态和错误分类，省略查询正文、凭证、响应正文和费用估算。
- Demo 可选择「博查 · Bocha」自行填入密钥。默认使用[脱敏样例](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/harness/harness-web-search/src/test/resources/bocha.json)验证。真实测试要求同时设置 `LIVE_WEB_SEARCH=1` 和 `BOCHA_API_KEY`。如果只授权博查，单独运行 `SearchProvidersTest.liveBocha`。

### 显式启用备用搜索服务 { #search-fallback }

开发版支持每轮构造一条主备路由。审批前应展示两个接收方。仅当主服务明确拒绝请求，且宿主独立确认没有计费，才允许用同一查询访问一次备用服务。候选拒绝包括限流（429）、暂不可用（503）和已识别的额度拒绝（402、Tavily 432/433）。不能单凭状态码判断未计费。

在 Demo 的「设置 → 本机智能体 → 联网搜索」选择「指定搜索服务」，配置主服务后再选择备用服务。密钥分别保存在设备的密钥存储中。「测试连接」与「测试备用服务」只测试对应服务。未选择备用服务时保持单服务行为，原生和自动模式不使用备用路由。

Demo 仅在已确认主服务的 HTTP 429 拒绝不计费时允许启用切换。无法确认请保持关闭。每次审批覆盖显示的两个接收方，每轮两端各不超过所选次数。更换密钥要重新确认并单独开启后台访问。任务费用按一次逻辑搜索预留，请将工具单价设为两端单次费用的较高值。此估算无法替代供应商账单。

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:search-fallback"
```

- `stillAuthorized` 应核对原端点和密钥版本。用线程安全的 `reserve` 按服务分别预留费用。`maxUses` 统计工具调用，`maxRequests` 限制服务请求尝试，包含被拒绝的请求。预算预留失败也占用一次名额。跨轮费用仍需独立的持久化账本。
- 对整个路由施加域名限制，两端都必须支持。给每个适配器分别附加 `observed`，返回来源保留实际提供方。
- 超时、费用未知、权限不足、空结果及响应解析失败均不切换。主备在路由存活期间分别遵守有效的 Retry-After。冷却期内的本地拒绝不会再次触发切换。

## 模型原生搜索 { #hosted-search }

0.6.0 在原有「联网搜索」开关下提供三种启用方式。旧配置保持指定服务。Firecrawl 使用网页搜索权限。Keenable 的公共和密钥模式是两个明确选项。

| 选择 | 实际行为 |
|---|---|
| 关闭 | 不提供搜索工具。 |
| 指定搜索服务 | 只使用选择的提供商，支持逐次审批和限制结果数量。 |
| 仅模型原生 | 模型自行决定查询。需要关闭逐次审批。连接不支持时给出错误。 |
| 自动选择 | 仅在模型支持且允许免逐次审批时选择原生路径。其余情况在发出请求前选择已配置的外部服务。 |

Demo 的原生路径只开放给使用官方 OpenAI API Key、启用工具的 GPT-5.2 和 GPT-5.4 Responses 配置及其指定快照。登录订阅、普通兼容代理和 Koog 不自动启用。远端智能体仍由服务端决定工具。外部提供商的测试连接只测试该提供商。模型账户与外部服务可能独立计费。

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:hosted-search"
```

调用方要验证模型支持和权限。如果设置域名过滤或 `externalWebAccess = false`，只允许能执行相同限制的实现。原生搜索不接受外部工具的结果条数设置。单轮调用上限跨本地工具续跑共享。网络失败、拒绝或流中断均不改投另一服务。独立任务在 `ResponsesWebSearch` 的 `reserve` 中调用 `reserveProviderToolCalls("web_search", it)`，在 `settle` 中调用 `settleProviderToolCalls("web_search", it)`，在 `stillAuthorized` 中对照派单时版本。每次发出请求前写入检查点，收到完整响应后归还未使用的额度。响应不确定时保留预留额度。通过 `Message.citationSpans` 可读取原始文本的 UTF-16 引用位置。

## 研究工具 { #research-tools }

0.6.0 起可单独引入 `harness-web-fetch` 或 `harness-knowledge`，两者均属于 `io.github.junelegency.harness`，要求 API 26。下面的组合示例另用 `harness-web-search`。传入当前用户有权访问的资料，并把应用的审批处理器传给后端。

- `WebFetch` 只读明确授权的 HTTPS 主机。默认不执行脚本、不使用浏览器 Cookie、不跟随重定向，每个目标都需审批。应用需声明 INTERNET。正文有 1 MiB 下载上限，默认最多返回 6000 个字符。授权主机涵盖其全部路径与查询参数，不能从模型输出自动扩充名单。
- `LocalKnowledge` 按关键词和完整短语对段落排序。每份文档返回一个匹配段落。应用也可以注入独立的 `KnowledgeProvider`。本地检索无需联网，但匹配内容会发送给当前模型。没有公开链接的文档不产生来源链接。
- Demo 在「设置 → 本机智能体 → 网页阅读与知识库」分别启用。试用离线模型时发送 `search_knowledge {"query":"TaskRuntime"}`，或者用 `web_fetch {"url":"https://junelegency.github.io/ai-elements-kotlin/guides/personal-agent/"}` 申请读取原文。后台使用需另行打开。修改设置后，原有委托不能继承新增权限。

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:research-tools"
```

### 向量嵌入、检索与重排 { #retrieval }

阶段 F 将此前分散在搜索、网页抓取与模型路由中的端点校验、凭据头格式、`Retry-After` 解析、无负载错误分类及禁止重定向/自动重试的有界 JSON HTTP 传输抽离到 `harness-core`（`ProviderErrorKind`、`ProviderCallFailure` 含兼容 API 24 的 `retryAfterMs`、`ProviderEndpoint` 与 `ProviderHttp`）。既有的 `harness-web-search` 与 `harness-web-fetch` 保持原有公开契约不变，后续新增可选提供商统一复用这组原语。

`harness-knowledge` 直接复用 `ProviderEndpoint` 与 `ProviderHttp`，不新增依赖、不引入向量数据库，库清单也不声明 `INTERNET` 权限：

- `EmbeddingProvider` 与 `OpenAiEmbeddings` 对接任意兼容 OpenAI 的 `/embeddings` 端点（OpenAI、Ollama `/v1`、vLLM、LiteLLM）。远端地址强制 HTTPS，仅回环地址可通过 `allowInsecureLocalhost = true` 允许明文 HTTP。客户端按 `index` 还原顺序、校验维度一致与有限浮点数、默认限制单响应 `maxResponseBytes` 为 4 MiB，并在出错时剥离服务端响应正文。发起远端请求的宿主应用需自行在清单中声明 `INTERNET`。
- `VectorKnowledge` 在纯 Kotlin 中对不可变、按授权作用域隔离的文档集执行精确余弦相似度排序。宿主可传入持久化后的 `precomputed` 向量，或在首次查询时于互斥锁下懒嵌入一次。不同授权范围请使用独立实例。
- 开发版的 `withLocalFallback(stillAuthorized, allowLocal)` 在向量服务明确拒绝请求且宿主批准后，将同一文档快照切换为本地关键词检索，直到该实例结束。仅接受带有服务编号且类别匹配的 402 额度、429 限流或 503 不可用。宿主仍需检查服务身份、计费和授权。已完成的索引请求可能计费，外部重排和发送给模型需要另行授权。
- `KnowledgeProvider.withRerank` 从原始 `KnowledgeProvider` 拉取有界授权候选池（`min(limit * candidateMultiplier, 20)`），经 `RerankProvider` 排序后去重，并丢弃一切不在原候选池内的条目，防止重排器注入未授权或伪造片段。
- `HttpReranker` 对接标准 `/rerank` 接口（Cohere v1/v2、Jina、vLLM、LiteLLM、SiliconFlow、Qwen3-Reranker），强制 HTTPS（仅回环地址可选明文 HTTP），拦截越界索引、重复索引及非有限分值，并剥离服务端错误正文。

### 语音识别与语音合成提供商 { #speech-providers }

`harness-core` 的 `ProviderHttp` 新增 `postBytes`（通过 `ProviderBinaryResponse` 返回有界原始字节）和 `postMultipart`（用于 multipart 上传并返回有界 JSON 对象），复用同一套 HTTPS、禁止重定向/自动重试、协程取消和错误脱敏机制。

`harness-speech` 直接复用上述原语，无新增依赖，库清单也不声明 `INTERNET` 权限（发起远端请求的宿主应用需自行声明）：

- `SpeechToTextProvider` 与 `OpenAiTranscription` 对接兼容 OpenAI 的 `/audio/transcriptions` 端点（OpenAI Whisper / `gpt-4o-transcribe`、Groq、LiteLLM、vLLM）。校验音频大小上限（默认 25 MiB）、安全文件名（拒绝路径分隔符、引号和控制字符）、语言标签及提示词长度，要求响应包含字符串 `text` 并剥离服务端错误正文。
- `TextToSpeechProvider` 与 `OpenAiSpeechSynthesis` 对接兼容 OpenAI 的 `/audio/speech` 端点。校验支持格式（`mp3`、`opus`、`aac`、`flac`、`wav`、`pcm`）、语速（`0.25..4.0`）、文本长度与非空音频响应，拒绝 HTTP 200 下误返回的 HTML 或 JSON。仅回环地址可通过 `allowInsecureLocalhost = true` 允许明文 HTTP。

### 图像生成、文档解析与 OCR { #media-and-documents }

继续复用现有构件（`harness-core` 与 `harness-knowledge`），保持零新增 Maven 构件、零新增依赖且库清单不声明 `INTERNET` 权限：

- `harness-core` 新增 `ImageGenerationProvider`、`GeneratedImage` 与 `OpenAiImageGeneration`，经 `ProviderEndpoint` 和 `ProviderHttp` 调用兼容 OpenAI 的 `/images/generations` 端点。支持有界 `b64_json` 解码（默认 `maxImageBytes` 8 MiB，可通过 `sendResponseFormat = false` 适配 `gpt-image-1` 类端点）及受校验的 `url` 响应（强制 HTTPS 且禁嵌凭证，仅回环地址可显式开启 `allowInsecureLocalhost = true`）。生成物存储由宿主应用负责。
- `harness-knowledge` 新增 `DocumentInput`、`ParsedDocument`、`DocumentParser`、`OcrProvider`、`TextDocumentParser` 与 `OpenAiVisionOcr`，可通过 `toKnowledgeDocument(url)` 直接接入 `LocalKnowledge`、`VectorKnowledge` 或 `KnowledgeSearch`。`TextDocumentParser` 在纯 Kotlin 本地严格解码 UTF-8 纯文本、Markdown、CSV/TSV、JSON 与 XML，拦截空字节、非法编码与超限文件并返回 `truncated` 标记；`OpenAiVisionOcr` 以零工具、`temperature = 0` 调用 `/chat/completions` 并发送有界 base64 `data:` URI，错误响应完全脱敏。

## 子 Agent

- `localSubAgents` 有独立说明，可选不同模型。模型使用 `delegate_task(agent_name, task)` 委派，名单作为静态 instruction。
- `remoteSubAgents` 是现成的远程 Agent，例如 [A2A 子 Agent](../protocols/a2a.md#as-a-sub-agent)。

普通委派会在 `Subagent` 卡片中流式展示子任务，结束后把最终答案交回父 Agent。要让主会话在执行期间继续聊天，请使用[任务路由](personal-agent.md#route-work)。

## 技能

[Agent Skills](https://agentskills.io) 是含 `SKILL.md` 的文件夹（YAML frontmatter 与说明）。`Skills` 在 instruction 中列出技能，模型通过 `load_capability(id)` 加载，返回 `# Skill: <name>` 与正文。可从 assets、文件或 `.zip` 加载；Demo 打包仓库 `skills/`。

## 文件与文件夹

`FileSystem` 操作应用工作区及用户通过 Storage Access Framework 分享的 `SharedFolders`，挂载到 `/mnt/<name>`。写操作请求审批。

## 浏览器 { #the-browser }

`WebBrowser` 在离屏 `WebView` 中提供与 Pydantic AI Harness browser 相同的工具：`navigate`、`snapshot`（交互元素带 `aria-ref`）、`click`、`type_text`、`press_key`、`select_option`、`hover`、`wait_for`、`get_text`、`scroll`、`go_back`、`go_forward`、`screenshot`。只加载 `http(s)` 页面。

默认 `BrowserViewport.Desktop` 为 1280 × 720 CSS 像素，与 Playwright / Harness 默认 viewport 一致，以便 Agent 获取完整桌面布局。使用当前 WebView 版本的 Chrome 桌面 user agent，类似 Chrome 的 Desktop site。需要手机布局时传入 `BrowserViewport.Mobile`。

截图采用 CSS 像素，因此模型从图中读取的 `x,y` 对应 `click("x,y")`。步骤视图可在手机上全屏缩放截图。

模型和用户可以收到不同用途的截图。

- **模型**：`screenshot(full_page?)` 返回 viewport 或整页 PNG；`screenshotOnNavigate = true` 为每次 `navigate` 添加截图。遵循 Harness 契约：文本为 `Screenshot captured. URL: …`，图片通过 Pydantic AI `ToolReturn.content` 发送。设备端循环在工具结果后以用户消息发送图片，适用于各模型 API。超过 5 MB 的图片返回简短错误。
- **用户**：默认 `screenshots = true`，每次改变页面的调用附带较小的 viewport JPEG，供 Agent 电脑视图显示，并勾勒操作元素；这些图片不发给模型。

自定义工具通过 `ToolCallContext.current()?.content(mediaType, url)` 向模型返回图片。

在 Demo 选择浏览网页的示例，即可依次查看打开页面、读取快照、跟随链接和截屏的过程。离线 Agent 用脚本演示这些步骤，加载外部网页仍需要网络。

## Linux 沙箱

`AlpineSandbox` 用 PRoot 运行 Alpine Linux，工作区位于 `/workspace`，可用 `apk add` 安装包并运行代码。约 4 MB 的 root filesystem 固定版本、校验 checksum，首次使用时下载。应用需解压原生库（`jniLibs.useLegacyPackaging = true`）。

0.6.1 中 `AlpineSandbox.isolated` 改为 false。PRoot 共用应用 UID、权限、可写根目录、HOME 与临时文件，并挂载工作区以及 /dev、/proc、/sys。禁网和整组回收均未验证。请给运行和启动工具接入真实审批器。运行不可信代码前必须验证所需隔离，条件缺失时拒绝，禁止回退到系统 Shell。

### 有界命令输出 { #bounded-shell-output }

前后台命令均并发排空两个管道。旧构造方式默认每流按每个展示字符四字节保留，最多四条活动命令和八条已结束的后台记录。通过 `ShellLimits` 单独设置。展示保留原标签与尾部。宿主已批准的计算可取原始结果，遇到无效 UTF-8、管道未读完、截断或非零退出时拒绝使用。

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:bounded-shell"
```

直接调用不经过交互审批。每流可查 `retainedBytes`、`droppedBytes`、`highWaterBytes`。可按后台 ID 用 `inspectCommand` 查看或用 `awaitCommand` 等待，记录会被淘汰或移除。超时从启动后计算。`close` 请求停止并永久关闭实例。`UNCONFIRMED` 会禁止再次启动。正常退出也只涵盖直接进程和已观察的管道。宿主应丢弃受影响的工作区，并负责平台级进程治理与内存限制。

### 非交互默认值、自适应转后台与可选 stdin { #shell-workloads }

- **非交互默认环境**：`AndroidShellRuntime` 与 `AlpineSandbox` 自动注入 `Shell.NON_INTERACTIVE_ENV`（`TERM=dumb`、`NO_COLOR=1`、`CI=true`、`PAGER=cat`、`GIT_PAGER=cat`、`GIT_TERMINAL_PROMPT=0`、`DEBIAN_FRONTEND=noninteractive`、`PIP_NO_INPUT=1`、`NPM_CONFIG_YES=true`），默认构造会立即关闭子进程 `stdin`，使意外交互提示以 EOF 快速失败而非挂起。
- **自适应转后台与增量轮询**：`run_command` 支持可选 `yield_seconds`（`runOrYieldCommand`），耗时未知的命令未完成时会保留运行并转入后台返回部分输出与 `ID`，而非强杀；`check_command` 支持可选 `wait_seconds`（`0..30`）与 `stdout_offset`/`stderr_offset` 字节游标（`ShellOutput.totalBytes`），仅返回新增输出（环滚动时如实报告 `droppedBytes`），并在连续 20 秒无新输出时给出静默提示（`ShellResult.idleMillis`）。
- **可选交互输入**：通过 6 参数 `Shell` 构造器显式传入 `allowInteractiveInput = true` 后，才会保持子进程 `stdin` 打开并暴露受 `approveCommands` 约束的 `send_input(command_id, input, press_enter = true, close_stdin = false, wait_seconds = 1.5)`。默认 `press_enter = true` 在末尾缺少换行时自动补一个 `\n`，不回显输入内容，并在工具说明中严禁用于密码、密钥或绕过破坏性确认。JVM 侧 `destroyTree()` 通过 `ProcessHandle.destroy()` 先发 `SIGTERM` 再补 `SIGKILL`，避免 OpenJDK `Process.destroy()` 提前关闭管道导致 `SIGPIPE`（退出码 `141`）丢失收尾日志。

## 定时运行 { #scheduled-runs }

计划时间表示最早运行时间。普通进程退出、厂商后台限制和用户强停需要分别验证。Demo 的定时设置提供后台运行指引，用户自行选择是否调整系统设置。恢复后先核对原计划、轮次和投递回执，避免重复派单。[设备实测与边界](../project/milestones.md)

`harness-scheduler` 提供 WorkManager 调度和三个计划工具，Android 最低版本为 API 26。只接入定时能力的应用可在 `Application` 实现 `ScheduledAgentHost`，由 Worker 调用 `runHeadless` 并发送结果通知。这个模块只依赖核心 Harness 和 WorkManager。

0.5.0 已提供独立调度器。要让定时任务使用现有的任务中心，请添加可选模块 `io.github.junelegency.harness:harness-scheduler-runtime`。它引入调度器和 `harness-runtime`，并提供 `ScheduledRoute` 和 `TaskMonitor`。在 `Application` 实现 `ScheduledTaskRuntimeHost`，用 `scheduledRoute(task)` 返回 `ScheduledRoute(runtime, conversationId, agent)`。自有执行器可直接实现基础模块的 `ScheduledAgentRoute`。没有固定路由的计划可返回 `null`，继续使用无界面执行。

向前台助理提供 `scheduler.forConversation(conversationId, agent)`，由宿主绑定原对话和执行目标。创建或取消计划时需要用户批准。此工具集只能列出和取消相同绑定的计划。执行时通过 `scheduler.destination(task.id)` 恢复绑定。绑定缺失或不匹配时，已绑定的计划会拒绝派发。无人值守的执行器应拒绝需要审批的工具，并移除创建新计划的能力。

重复计划的最短间隔为 15 分钟，WorkManager 可能延迟执行。接入 `ScheduledRoute` 后，即使用户已经追加要求，重试仍按原触发窗口读取首次运行的结果。请保留任务记录直到重试结束。宿主负责交付，Worker 把最近结果记入计划。取消计划会停止后续调度，并请求停止该次定时执行。

### 变化时触发任务 { #react-to-a-change }

每个应用私有文件只创建一个 `TaskMonitor(file, runtime)`。用户同意后，通过 `add` 保存对话、执行目标、任务说明和宿主定义的 `condition` 标识。应用监听事件，在本地计算条件，把稳定递增序号、不含敏感信息的特征值和匹配结果传给 `observe(id, sequence, value, matches)`。首次匹配、匹配值变化或条件重新成立时才会派单。重复和乱序事件会跳过。

`watches()` 返回最近检查和触发时间。`edit` 可修改任务说明、条件、截止时间和首次匹配后停止的设置，并保留所属对话、执行目标和上次序号。`setEnabled(id, false)` 可暂停规则，`remove(id)` 可删除规则。`expiresAtMs` 为 Unix 毫秒时间戳。到期后新的检查不能派单，使用 `stopAfterMatch = true` 也可让规则触发一次后自动停用。已派出的任务可在任务中心单独停止。

### 结果投递和免打扰 { #delivery-and-quiet-hours }

`TaskOutbox` 将每次执行的渠道回执保存在单独的应用私有文件。每个账号单独用一份文件。协作进程在整轮投递期间独占旁路文件锁，退出后自动释放，投递期间仍可入队。宿主需要限制单次投递时长，避免嵌套投递，账号使用期间保留锁文件。把要投递的渠道交给 `enqueue`，调用 `flush` 尝试发送到期项目。确认发送成功后返回 `true`。失败项目保留到下次尝试，聊天附件逐个确认。宿主在交付前用 `TaskDelivery.matches` 核对当前任务，用 `key` 去重，并保留引用的文件，直到交付完成或主动清理。进程可能在接收方处理完毕、回执写入前退出。

Demo 的**本机智能体**设置和**任务中心**都提供**主动服务**入口。可选择收件箱、原对话汇报、完成通知或待处理通知。清空选择后，任务中心仍保留记录。免打扰按本地时间推迟系统通知，聊天和收件箱仍可更新。宿主使用 `rescheduleAlerts` 调整未送达的提醒，安排 WorkManager 在免打扰结束后唤醒。返回应用或重新授予通知权限也会触发核对。`重试投递` 只重试尚未完成的交付。Android 可能推迟后台工作。

用本机模型或离线演示在**主动服务 → 添加条件**中选择接通电源、使用电池或未接电源且电量不超过 20%。若条件已满足，保存后可立即派单。规则可选 24 小时、7 天或无截止时间。进程运行时接收电池状态广播，WorkManager 每隔至少 15 分钟补查当前状态。两次采样之间的短暂变化可能会错过。

## 在 Demo 中体验任务控制 { #try-the-task-controls-in-the-demo }

安装 [Demo 应用](../develop/demo-app.md)后，从顶栏打开**聊天模式与任务**，切换模式会设置发送默认值。打开**对话选项**可设置会话数量、执行方式和设备。长按操作图标查看说明。

- 默认**经典对话**。开发版选择**个人助理**后，按发送将可委派的纯文本交给后台。点击进度或结果卡片查看任务工具记录。需要临时前台聊天时，点输入框旁的聊天气泡图标。
- **单会话**会固定当前对话，重新打开应用时也沿用它。切回**多会话**可恢复访问历史记录。其他对话里的后台任务仍会继续执行。
- 输入框上方显示发送位置。切回**经典对话**后普通发送恢复前台执行，已有任务保持运行。**由助理决定**启用应用内 Agent 的自动路由。A2A 支持手动派单。附件、ACP、AG-UI 和 AI SDK 服务端对话沿用原来的聊天路径。

选用离线 Agent 和**由助理决定**，发送 `等待：写一份长报告`，接着点**转到后台**或直接追问。发送 `后台：复制到剪贴板` 可体验审批。打开任务即可查看工具、补充下一轮要求或停止任务。

## 模型绑定

模型为 `ModelBinding`。内置循环使用 `ProviderProfile.model(apiKey = …)`，或通过 `ai-elements-koog` 在 JetBrains Koog 上运行循环，见 [模型 API](../protocols/model-apis.md)。

## 开发版的并发审核边界

将 `FileMemoryStore` 与 `FileMemoryLedgerStore` 指向同一私有目录，或使用相同的 `scoped` 参数。确认候选期间若进程退出，下次访问账本时核对笔记版本。新内容已落盘则补记审核与遗忘记录，仍为旧版本则保留待审并刷新修订号。若出现第三种内容，抛出 `MemoryConflictException`，保留两份文件，先由用户核对。恢复过程不重新写入笔记。确认期间的临时账本使用版本 2，恢复完成后回到版本 1。降级前先完成恢复。自定义存储与分目录组合仍由宿主协调。

同一进程内，打开同一文件路径的资料审核实例共享审核锁，记忆审核实例也按各自的账本路径共享锁。宿主回调不要重入同一审核器。跨进程和自定义存储需自行协调。候选写入与审核账本分开持久化，宿主应按候选标识幂等应用，并核对崩溃后的实际值。

将同一轮的全部资料建议作为一批提交给 `UserProfileReview.propose`，传入稳定的 `processedTurnKey`。在已处理轮次的保留窗口内，重复提交不会重建旧建议。窗口之外仍须核对授权、来源和撤回记录。只有轮次标识、没有任务标识的来源现在保留空任务位置，若曾自行持久化这种旧键，迁移时应先核实来源。

## 本地文件重复提交保护（开发版） { #artifact-once }

需要重试时使用 `FileArtifactStore.putOnce(bytes, mediaType, label, stillAuthorized)`。给每轮任务独立的私有作用域，标签需为规范化后的精确值。同名记录唯一、类型相同且字节校验一致时返回原句柄，即使配额已满。内容冲突、重复标签、损坏或缺失均失败。已有的 `ArtifactStore.put` 保留追加语义，仍允许同名。

同版本写入者按作用域跨进程加锁，索引重命名是可见提交点。突然退出可能留下未索引的文件。删除或清空会释放标签，运行中不能删除作用域或旁边的锁文件。此操作不覆盖任务回执、计费或外部事务。

## 0.7.0 的本地存储与核对

- 用 `UserProfileReview` 和按账号隔离的 `FileUserProfileLedgerStore` 提交候选。显示来源和新旧值，在 `confirm` 时复核版本，撤回时调用 `withdraw` 并清除宿主持有的值。旧值关联的待审修改也会移除。
- 用 `FileArtifactStore(root, scopeId)` 保存受限大小的生成物。宿主控制目录与范围，使用返回的句柄读取，删除时清理对应引用。
- 为每个范围和嵌入模型指定独立的 `FileVectorIndex` 文件。先调用 `upsert`，再用 `search` 查询。切换范围或模型应新建索引，不能清空其他范围的文件。
- 使用 `FileTaskSpend.usageRecords()` 的稳定记录编号与工具调用编号分别关联厂商导出。宿主负责提供对应关系。先用 `reconcileUsage` 只读比较，只有一对一匹配才可由 `FileToolSpend.reconcile` 写回工具费用。Demo 不提供账单导入界面。
