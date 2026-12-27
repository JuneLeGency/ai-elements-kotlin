# 组件风格

打开 [Demo](../develop/demo-app.md) 的**设置 → 外观 → 组件样式**。也可以在**组件**页点筛选栏旁的调色板。两处共用同一个设置。试着在有草稿或待审批请求时切换，回到原对话继续操作。

**0.5.0 起可用**　按[安装说明](../getting-started/installation.md)引入 UI 即可，无需额外的样式依赖。

开发版新增 `AiElementSlot.Timeline`。通过 `withSurface` 单独设置时间线的外观，未配置时活动轮次沿用 Task，终态沿用 Report。切换主题时，同一轮次保留展开状态。

## 对比同一段对话

以下图片由原生 Compose 组件渲染。对话内容、色板、字体缩放和屏幕宽度相同，可以切换明暗主题，点开任意一张图查看原图。

=== "浅色"

    <div class="aie-looks" markdown>
    <figure markdown>

    [![素雅风格浅色主题下的用户消息、任务、审批卡和输入框](../../assets/screenshots/styles/plain-light-zh-CN.webp){ loading=lazy width="300" }](../../assets/screenshots/styles/plain-light-zh-CN.webp)
    <figcaption>素雅</figcaption>
    </figure>
    <figure markdown>

    [![花漾风格浅色主题下的用户消息、任务、审批卡和输入框](../../assets/screenshots/styles/bloom-light-zh-CN.webp){ loading=lazy width="300" }](../../assets/screenshots/styles/bloom-light-zh-CN.webp)
    <figcaption>花漾</figcaption>
    </figure>
    <figure markdown>

    [![墨线风格浅色主题下的用户消息、任务、审批卡和输入框](../../assets/screenshots/styles/ink-light-zh-CN.webp){ loading=lazy width="300" }](../../assets/screenshots/styles/ink-light-zh-CN.webp)
    <figcaption>墨线</figcaption>
    </figure>
    <figure markdown>

    [![雾面风格浅色主题下的用户消息、任务、审批卡和输入框](../../assets/screenshots/styles/mist-light-zh-CN.webp){ loading=lazy width="300" }](../../assets/screenshots/styles/mist-light-zh-CN.webp)
    <figcaption>雾面</figcaption>
    </figure>
    </div>

=== "深色"

    <div class="aie-looks" markdown>
    <figure markdown>

    [![素雅风格深色主题下的用户消息、任务、审批卡和输入框](../../assets/screenshots/styles/plain-dark-zh-CN.webp){ loading=lazy width="300" }](../../assets/screenshots/styles/plain-dark-zh-CN.webp)
    <figcaption>素雅</figcaption>
    </figure>
    <figure markdown>

    [![花漾风格深色主题下的用户消息、任务、审批卡和输入框](../../assets/screenshots/styles/bloom-dark-zh-CN.webp){ loading=lazy width="300" }](../../assets/screenshots/styles/bloom-dark-zh-CN.webp)
    <figcaption>花漾</figcaption>
    </figure>
    <figure markdown>

    [![墨线风格深色主题下的用户消息、任务、审批卡和输入框](../../assets/screenshots/styles/ink-dark-zh-CN.webp){ loading=lazy width="300" }](../../assets/screenshots/styles/ink-dark-zh-CN.webp)
    <figcaption>墨线</figcaption>
    </figure>
    <figure markdown>

    [![雾面风格深色主题下的用户消息、任务、审批卡和输入框](../../assets/screenshots/styles/mist-dark-zh-CN.webp){ loading=lazy width="300" }](../../assets/screenshots/styles/mist-dark-zh-CN.webp)
    <figcaption>雾面</figcaption>
    </figure>
    </div>

| 风格 | 适合场景 | 视觉变化 |
| --- | --- | --- |
| 素雅 · `AiElementStyles.Plain` | 保留已有产品外观 | 延用组件原来的默认样式，不需要添加样式容器。 |
| 花漾 · `AiElementStyles.bloom()` | 个人助理 | 提高用户消息的对比度，任务状态图标带底色，输入框轻微浮起，消息间距更宽。 |
| 墨线 · `AiElementStyles.ink()` | 长执行轨迹和开发工具 | 细描边、紧凑间距和反色气泡。 |
| 雾面 · `AiElementStyles.mist()` | 层叠卡片 | 连续圆角、细亮边和浅阴影。正文与审批保留实色背景。 |

全新安装的 Demo 默认使用花漾，旧版升级且没有偏好记录时使用素雅。库接入方默认保留原来的外观。风格独立于明暗主题、动态取色、对比度、字体和字号。

## 给整个页面切换风格

样式位于 `dev.ai.elements.ui.theme`，组件位于 `dev.ai.elements.ui.chat`，控制器和任务展示模型位于 `dev.ai.elements.core.chat`。UI 库已间接引入聊天模型。

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:style-chat"
```

在当前 Material 主题**内部**解析预设，切换时复用同一个控制器和组合树。常规按钮、菜单和表单控件继承当前作用域的排版与形状。内嵌网页、图片、视频、终端 ANSI 输出和显式指定颜色的生成式内容保留原有颜色。

## 只改一个组件

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:style-card"
```

从 `LocalAiElementStyle.current` 继承外层风格。向 `withSurface` 传入 null 即可让该组件回到自身的 Material 默认值。给自定义组件定义顶层的 `val ProjectCard = AiElementSlot()`，设置 `withSurface` 和读取 `LocalAiElementStyle.current[ProjectCard]` 时使用同一个键。[纯 UI 示例](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/samples/published-consumer/ui-only/src/main/kotlin/MainActivity.kt)演示了如何单独设置任务卡样式，应用无需任务引擎。

## 按需求选择扩展方式

| 需求 | API |
| --- | --- |
| 品牌色、系统取色、字体和对比度 | `AiElementsTheme` |
| 局部形状与排版 | `withMaterial` |
| 消息字号与间距 | `withConversation` |
| 气泡、输入框、建议和空页面 | `UserBubble`, `Composer`, `Suggestion`, `Hero` |
| 任务、汇报、工具、审批与计划 | `Task`, `Report`, `Tool`, `Approval`, `Plan` |
| 卡片和预览 | `Form`, `Code`, `Developer`, `Diagram`, `Generated`, `Media` |
| 快捷指令图标 | `LocalSuggestionIcon` |
| 替换工具或数据的渲染组件 | `LocalAiElementsRenderers` |

如果输入栏下方是已知的简单背景，可以使用 `AiElementStyles.mist(translucentComposer = true)`。它只改变输入栏的底色透明度，不捕获或模糊屏幕内容。复杂图片背景和高对比度模式下建议保留默认实色。任务状态同时保留文字和图标。定制后请检查浅色、深色、大字号、窄屏和读屏焦点。

[自定义渲染与链接](customizing.md) · [任务队列与轨迹](../components/agent-structure.md#agent-work-queue) · [代码审阅](../components/content.md#code-review) · [视觉设计与验收约定](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/design/material-element-styles.md)
