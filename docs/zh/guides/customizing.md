# 自定义

组件与协议无关：它们渲染聊天模型（`ToolPart.kind` / `source`、数据 part 和消息），不论模型由哪个 backend 生成。可在整个应用中定制渲染，不必 fork `Conversation`。

## 单个文本参数的审批

开发版可在聊天组件外提供 `dev.ai.elements.ui.chat.LocalApprovalTextArgument`，按工具选择一个参数名。只为标题能明确说明操作和目标的可信本地编辑工具启用。审批卡用引号显示原文，保留首尾空白。原始参数和审批回调保持不变。远程工具、额外字段、重复键及非规范输入沿用默认展示。示例见 `samples/published-consumer/ui-only`。

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:approval-text"
```

## 定位到回执

开发版 `ai-elements-ui` 支持按 `ConversationReport.id` 定位。为每条会话分别记住一个 `ConversationReportNavigator`，用 `LocalConversationReportNavigator` 包裹 `Chat`、`PersonalAgentChat` 或 `Conversation`。在用户操作后从 UI 协程调用 `reveal`。目标完全可见时保持位置。找不到 ID、列表已卸载或多个列表共用一个导航器时返回 false。后续回执更新不会重复跳转。定位操作不授予任务读取或审批权限。

下面的例子假设宿主已提供 ID 为 `review` 的回执。

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:report-navigation"
```

## 短对话从哪里开始

开发版 `ai-elements-ui` 新增 `dev.ai.elements.ui.chat.LocalConversationAlignment`。库默认保留 `Alignment.Bottom`。用 `Alignment.Top` 可以像 Demo 一样从顶部开始，也可选 `Alignment.CenterVertically` 居中。把配置包在 `Chat`、`PersonalAgentChat` 或 `Conversation` 外层。只有列表未占满可用高度时，消息和任务回报才一起移动。长对话打开时仍定位到最新消息，上滑阅读会暂停跟随流式输出。输入框位置不变。

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:chat-alignment"
```

## 渲染器

`LocalAiElementsRenderers` 可替换 part 的渲染方式：

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:renderers"
```

| 键 | 替换对象 |
|---|---|
| `tools` | 按工具名称选择工具调用 |
| `tool` | 任意匹配的工具调用；返回 `null` 保留内置渲染 |
| `data` | 按名称选择数据 part（`data-chart` → `"chart"`），包括 Agent 共享状态的键 |
| `codeBlocks` | 按语言选择 fenced code block |

工具渲染器收到完整的 `ToolDecision` 回调，包括理由、修改后的参数和记住选择。回调为 null 表示只读渲染。内部使用 `ToolCall` 保留标准审批控件；不要调用 `ToolPartView`，否则会递归选择同一个渲染器。

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:custom-tool-decisions"
```

`LocalFileLoader` 可使用自己的 HTTP 栈、缓存或认证加载附件预览。

## 主题

参阅[组件风格](element-styles.md)，了解如何切换整页风格、保留控制器或单独修改卡片。

```kotlin
AiElementsTheme(colorScheme = brandColors, typography = brandType, shapes = brandShapes) {
    Chat(controller)
}
```

对话内的问卷、输入请求和审批卡片使用主题的 `medium` 圆角。Agent 输入表单在 `Conversation` 内居中，宽度同时受 600 dp 和 `maxContentWidth` 限制。单独使用卡片时，可以通过 `Modifier.widthIn` 设置宽度。

## 链接

引用、来源、Markdown、A2UI 和 MCP Apps 中的 Web 链接默认打开 [Custom Tab](https://developer.chrome.com/docs/android/custom-tabs)：在应用内显示用户的浏览器，使用主题颜色并支持返回聊天。`mailto:`、`tel:` 等 scheme 交给对应应用。所有组件通过 Compose 的 `LocalUriHandler` 打开链接，`AiElementsTheme` 将其设置为 `CustomTabsUriHandler`。

- `AiElementsTheme(openLinksInCustomTabs = false)` 保留平台 handler，即默认浏览器。
- `CustomTabsUriHandler(context, preferNativeApp = true)` 优先打开能处理链接的已安装应用（例如视频应用），再回退到 Custom Tab。
- 在主题内部提供自己的 `LocalUriHandler`，可将链接路由到应用页面。

## 工具声明自己的语义

工具含义来自模型字段，不从名称猜测：`ToolKind.Function`、`ToolKind.Delegation`（显示为 `Subagent`）、`ToolKind.Skill`（技能徽章），以及 `source`（例如以 chip 显示的 MCP 服务器名）。设备端工具通过 `AgentTool.kindFor`、`AgentTool.source` 声明；`ai-elements-core` 的协议映射为服务端工具设置这些字段。

如果组件需要更多信息，应扩展模型，而不是在 UI 中匹配工具名称。

## 原生 Mermaid

默认 Mermaid 渲染器内置且可离线使用。要使用可选的原生渲染器，添加 `ai-elements-mermaid-native` 并通过 `LocalMermaidRenderer` 提供 `NativeMermaidRenderer`。引用它的 composable 需要 `@OptIn(dev.ai.elements.mermaid.ExperimentalNativeMermaidApi::class)`。

原生布局及接口仍为实验性，因此需要 opt-in；稳定的默认渲染器不需要。

Demo 主聊天页的模型菜单支持为官方 OpenAI Responses 的 GPT-5.2 和 2025-12-11 快照选择推理强度，
可选值取自[官方模型说明](https://developers.openai.com/api/docs/models/gpt-5.2)。
再次点击当前档位即可恢复服务端默认值。在聊天页切换模型或服务后会清除选择。兼容代理可以有不同的能力范围。
