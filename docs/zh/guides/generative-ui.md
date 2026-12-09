# 生成式 UI

Agent 的回复可以包含交互界面。本库支持两种开放格式：

- **[A2UI](https://a2ui.org) v1.0** surface，由 Compose 原生渲染（`ai-elements-genui`）。
- **[MCP Apps](../protocols/mcp-apps.md)** 工具视图，在沙箱 WebView 中渲染（`ai-elements-mcp-apps`）。

## A2UI

不同协议的 surface 均映射为 `DataPart.A2UI`：AG-UI `a2ui-surface` activity、A2A `application/a2ui+json` part、AI SDK `data-a2ui` part。用户操作通过同一 binding 返回（`forwardedProps.a2uiAction`、A2UI A2A part 或 `data-a2ui` part）。

注册渲染器：

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:genui"
```

`controller.send(action)` 是 `dev.ai.elements.genui.a2ui` 中的扩展，发送 action 的用户消息及数据 part。

- **Catalog**：内置 Basic Catalog。通过 `A2uiCatalog.Basic.extend(id = "https://example.com/catalog", components = …)` 加入自己的设计系统。
- **状态**：消息继续流入或表单滚出屏幕时，用户输入仍保留。Session 在渲染器而非 lazy list 中维护。
- **聊天之外**：`A2uiSurfaceView` 和 `A2uiState` 可在任意位置显示 surface。
- **生命周期**：携带 `{"status": "building" | "retrying" | "failed"}` 的 part（AG-UI middleware 的 pre-paint lifecycle）显示占位状态。

[参考服务](../develop/reference-server.md) 的酒店 concierge（`hotel`）通过 AG-UI、AI SDK 和 A2A 返回 A2UI 预订表单。

## JSX

`JsxPreview` 原生渲染 JSX（对应 AI Elements 的 `JSXPreview`）：编译为 A2UI 组件，与 surface 共用 catalog，与应用整体外观一致。只处理数据，不执行代码，并支持流式渲染。

```kotlin
JsxPreview(
    jsx = source,                                            // what the model wrote
    bindings = buildJsonObject { put("email", "") },         // the data model {name} reads
    onAction = { action -> controller.send(action) },        // onClick={subscribe} → "subscribe"
)
```

聊天中 `jsxCodeBlocks` 将回复中的 ```` ```jsx ```` 和 ```` ```tsx ```` fence 渲染为可切换源码的实时预览。使用 `AiElementsRenderers(codeBlocks = mapOf("jsx" to jsxCodeBlocks(), "tsx" to jsxCodeBlocks()))` 注册。

### 支持的 JSX

| JSX | 渲染结果 |
|---|---|
| `h1`–`h6`、`p`、`span`、`b` / `strong`、`i` / `em`、`code`、`small` | Text；标题与内联样式按 Markdown 处理 |
| `div`、`section`、`main` 等；`className="flex …"` 或 `flex-row` | Column / Row |
| `ul` / `ol` 与 `li` | 项目符号或编号 Column |
| `hr` | Divider |
| `img src alt` | Image |
| `a href` | 打开 URL 的链接按钮 |
| `button` / `<Button variant>` | Button，`onClick` 为其 action |
| `input`（`type` 为 text、`email`、`password`、`number`）、`textarea` | TextField，`name="x"` 绑定到 `/x` |
| `input type="checkbox" checked={x}` | CheckBox |
| `select name` 与 `option value` | ChoicePicker；`multiple` 支持多选 |
| `<Tabs>` 与 `<Tab title>` | Tabs |
| 按名称使用 Basic Catalog 组件：`Card`、`Row`、`Column`、`List`、`Text`、`Image`、`Icon`、`Video`、`AudioPlayer`、`Slider`、`CheckBox`、`ChoicePicker`、`DateTimeInput`、`TextField`、`Modal` 等 | 对应组件及其属性 |
| 未知标签（`<Fragment>`、`<section>` 等） | 显示子节点 |

### 值与操作

- **绑定**：`{name}`、`{a.b}` 读取 `bindings` 数据模型。绑定路径的输入在本地写回模型，action 携带当前模型。
- **字面量**：字符串、数字、`true` / `false`、JSON 数组与对象，如 `options={[{"label": "S", "value": "s"}]}`。
- **不执行其他代码**：丢弃 `{alert(1)}`、箭头函数等内容，不执行模型输出。
- **操作**：`onClick={save}` 或 `onClick="save"` 向 `onAction` 发送 `save`。

### 流式输出

未写完的标签等待闭合，流结束时关闭未闭合标签。整个流保持同一个 surface，因此更多 JSX 到达时用户输入仍保留。

全部 JSX 示例及源码见 [生成式 UI 组件](../components/generative-ui.md)。Demo 中点击 **Generative UI (JSX form)**，离线 Agent 会返回 JSX 预订表单。

## 从模型输出到可交互卡片

普通回复继续使用 Markdown。需要交互时，让模型调用带类型的工具，例如
`show_booking_form(city)`。在 Agent 端把工具参数转换成 A2UI v1.0 消息，经已有的
AG-UI、AI SDK 或 A2A 绑定发给客户端。客户端渲染卡片，用户点击后，以标准 A2UI
action 回传当前表单值。示例中的 `confirm_booking` 读取并校验这次结构化提交，再返回模拟确认；
仅发送一条要求订房的聊天消息不能提交表单。

正式业务在写入前应通过可信会话状态查找已下发的 surface，核验当前用户权限，在服务端校验字段，
并对重复提交去重。客户端传入的 surface ID 和组件 ID 只用于路由，不能作为授权依据。

参考服务使用 demo 模型时，分别发送「股票卡片」「理财卡片」或「银行存单卡」。点「查看详情」后，Agent 根据卡片 action 返回对应的行情区间、持仓价值或到期本息。所有数值均为固定的虚构数据，点击只查询详情。

## 选择渲染器

v1.0 消息使用已有 genui 渲染器。协商为 v0.9 或 v0.9.1 的会话可使用独立源码模块
`ai-elements-genui-google` 承载 AndroidX alpha03 Material catalog。在会话持有者中创建
`GoogleCardSession(catalog)`，在其协程作用域中收集消息和出站操作，将收到的信封传给
`receive`，通过 `GoogleCardSurfaces(session)` 显示。客户端事件通过已协商的传输回传。
媒体加载和打开链接的策略由宿主提供。

连接 AI SDK v7 WebSocket 服务时，把 ws/wss 地址传给 `UiMessageStreamBackend`。
每轮工具交互建立一个连接，取消时发送 abort，断线会结束当前请求。服务端保留响应时，
可调用 `resume(chatId)` 将回放数据归并到一条新的消息中。

Demo 的 **组件 → 零钱管家** 包含本地 A2UI v1.0 示例 Catalog。在 Basic Catalog 上扩展趋势图和可查看详情的持仓卡，并用通用展示 Catalog 的表格对比存款。示例可切换 7 日和 30 日模拟趋势，查看分类资产小计，并在选择存单到期处理方式后核对、确认。模拟操作通过 `updateDataModel` 和 `updateComponents` 更新原界面。参考服务继续使用 Basic Catalog，便于其他客户端接入。

要体验服务端回传，在 Demo 中通过 AG-UI 或 AI SDK 连接参考 Agent，发送「银行存单卡」。打开详情后选择到期处理方式，在核对卡片上确认。Agent 会在聊天中返回新的回执卡片。参考 Agent 的脚本模式使用虚构数据，整个流程为模拟操作。

### 预约流程

打开 **组件 → 预约**，可以搜索、筛选、翻页、比较地点和可用时段，再选时、核对并确认。翻页会保留选择；搜索条件排除已选预约时，会清除该选择。示例用 Basic Catalog 组件组合卡片，并用 `A2uiCatalog.Basic.extend` 增加 `ListDetail` 布局。内容可用宽度达到 640 dp 时，列表和详情并排，否则上下排列。模拟流程在本地处理动作并更新同一个 A2UI 界面。

### 轮播 Catalog

将 `catalogs = listOf(A2uiPresentationCatalog)` 传给 `A2uiState` 和 `A2uiSurfaceView`，或传给聊天中的 `a2uiRenderer`，即可与 Basic Catalog 一起使用。在 Basic 界面中，把轮播组件的 `@catalogId` 设为展示 Catalog 的 ID。`children` 接受组件 ID 数组或数据绑定的子组件模板。可左右滑动，也可使用「上一张」「下一张」。只有一页时隐藏翻页控件。预约 Demo 用轮播预览候选。[展示 Catalog JSON](../../catalogs/presentation/v1/catalog.json) · [A2UI Catalog 指南](https://a2ui.org/guides/defining-a-catalog/)

同一个可选 Catalog 还提供适合简短对比的 `Table`。用 `columns` 指定有序列名，用 `rows` 提供对应的单元格数组，两者都支持内联数据或 A2UI `@path` 绑定。用 `title` 标记数据主题，用 `emptyText` 说明空结果。空间足够时按列对齐，窗口变窄或字号增大时按记录排列，并在每条记录中重复字段名称。零钱管家的存款对比使用这个组件。

`TrendChart` 用于展示一组有顺序的观测值。在 `values` 中提供数字或表示缺失的 `null`，也可提供顺序一致的标签和显示单位。数据可通过 `@path` 绑定，供 Agent 用 `updateDataModel` 更新。图表向读屏提供最新值、最低值和最高值，点「查看数据」可以逐条阅读。零钱管家的 7 日和 30 日走势都使用这个组件。

v1.0 渲染器支持规范中的 `@path`、`@call`、`@checks`、`@catalogId` 和 `@accessibility` 属性，同时兼容既有消息的旧写法。

### 在 Android 上预览消息

在 Demo 打开 **组件 → A2UI**。可以粘贴消息，也可以导入本地 JSON 或 JSONL 文件。「下一条消息」逐条应用更新，「预览」从第一条开始重放。试验台会展示输入格式错误、不可用的 Catalog、未支持的组件及渲染器返回的错误。点击卡片中的操作，可在本地查看渲染器生成的 A2UI 动作。

用 `TaskProgress` 搭配 `TaskStep` 展示已完成和待处理的工作。每个步骤的 `status` 支持数据绑定，可取 `pending`、`running`、`waiting`、`failed` 或 `complete`。给待补信息或失败的步骤配置标准 A2UI `action`，并在动作上下文中携带步骤 ID。宿主负责处理动作、只重试对应步骤，并在收到结果后更新状态。

要体验参考服务的真实回传，在 Demo 中通过 AG-UI 或 AI SDK 连接参考 Agent，发送 `Report task demo`。在失败的导出步骤点「重试此步骤」，随后在审阅步骤点「继续」。参考 Agent 会在内存中重新生成包含两条记录的示例导出，每个阶段返回一张新的任务卡片。状态推进前会检查消息所属的会话、界面和预期步骤，旧卡片上的动作无法再次执行导出。

要体验预约的真实回传，通过 AG-UI 或 AI SDK 连接参考 Agent，发送 `Appointment demo`。选择时段后可以先核对、返回改选，也可以确认并查看回执。服务端使用先前已核对的选择，拒绝来自旧卡片的、已过期或重复的动作。演示使用虚构时段，整个流程为模拟预约。

`SourceList` 用于展示 HTTPS 来源链接，每条包含 URL 和可选标题。`AttachmentPreview` 支持远程 PDF 和常见图片。用户点「预览文件」后才通过宿主的 `LocalFileLoader` 读取；读取失败或宿主未返回文件时会显示重试。需要用户补充附件时，可用标准 `Button` 动作请宿主打开文件选择器。

要体验卡片请求附件，通过 AG-UI 或 AI SDK 向参考 Agent 发送 `Supporting PDF demo`。「Choose and send PDF」会打开 Android 文件选择器。取消可留在当前卡片，也可以选择不超过 4 MB 的测试 PDF 来查看回执。文件使用标准附件格式，与 A2UI 动作一起发送。参考服务验证 PDF 文件头和大小，且不保存文件内容。
