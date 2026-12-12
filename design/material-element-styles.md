# 组件风格与宿主边界

目标是让同一个聊天、工具审批或任务队列可以适配不同产品，保留原有行为。风格属于 Compose 展示树。[分层约定](../GOAL.md)与[可运行的接入方式](../docs/zh/guides/element-styles.md)适用于纯 UI、传统 Agent 和个人助理。

## 参考与取舍

- [Faruk Hossain 的 TaskPilot](https://dribbble.com/shots/27749616-TaskPilot-AI-Productivity-Assistant-App-UI-UX) 把快捷操作和任务安排分组。花漾用四个原生快捷入口，任务状态有图标和文字，审批动作与描述分层。
- [Shahaduzzaman Sarker 的 Smart assistant](https://dribbble.com/shots/26526361-Smart-assistant-mobile-app) 用简洁图标与留白区分建议。宿主通过 `LocalSuggestionIcon` 提供语义，窄屏和大字模式转为单列。
- [Nova AI](https://dribbble.com/shots/26830857-Nova-AI-Smart-Assistant-Mobile-App) 把重心留给语音和输入。花漾把装饰放在空页面和输入边缘，长文本区域保持单色。
- [Apple 的材料层级](https://developer.apple.com/design/human-interface-guidelines/materials) 可作为分层参考。雾面用自绘连续圆角、亮边和阴影表现层次，默认保持不透明。只对已知背景开放输入框的轻微透色。Compose 的 [Modifier.blur](https://developer.android.com/develop/ui/compose/graphics/blur/overview) 会模糊当前层内容，直接加在文本和按钮上会影响阅读。

以上作品只用于观察交互与层级。预设、图形和示例由仓库原生代码绘制，未引入第三方作品或依赖外部图片服务。

## 接入原则

1. [Material 3 主题](https://developer.android.com/develop/ui/compose/designsystems/material3)负责配色、字体、形状和动效。预设在当前主题内部解析。保留现有的动态取色、字体和系统字号。用 [CompositionLocal 扩展主题](https://developer.android.com/develop/ui/compose/designsystems/custom)，页面和局部区域都可单独设定外观。
2. 每次切换复用同一棵组合树，不用风格名作为对话、输入框或审批的状态键。业务状态、持久化偏好和运行控制器留在宿主。旧应用不提供样式时保留原有默认值。Demo 的设置页和组件页共用偏好。
3. 新组件先检查是否可复用现有视觉角色。一个新角色只加一个键，调用方以对象身份区分键。选择角色后，读取背景和文字配对、形状、边框和阴影。保留错误、审批和禁用语义。外部网页、原始图片、ANSI 语义色和显式图形不强制换色。
4. 可选装饰不承担唯一信息。交互保持 [48 dp 触控目标](https://developer.android.com/develop/ui/compose/accessibility/api-defaults)。普通文字按 [4.5:1 对比度](https://developer.android.com/guide/topics/ui/accessibility/apps)检查。自定义前景、任意壁纸和半透明叠加需要在真实使用环境中另测。

## 回归策略

- `ElementStylesTest` 遍历内置色板、明暗主题、对比度和预设的角色配色。检查局部覆盖、独立键、移除覆盖与无效尺寸。此项只验证预设颜色对，无法代替最终画面审核。
- `ElementLookTest` 在 Demo 实际输入、筛选图册、切换外观、重建页面并处理同一条审批。窄屏测试以 290 dp 宽度和 1.6 倍字体核对选择语义。
- `GalleryStylesTest` 以组件清单为准，逐项在同一组合中切换风格与明暗主题。验证实际布局尺寸和组合完成，交互由各领域的设备测试负责。测试方法见[开发指南](../docs/zh/develop/testing.md)。
- 用 `tools/capture-element-styles.sh` 在专用模拟器生成同一段对话的双语对照图。复核标记不可遮挡文字、审批按钮可见、主题间状态一致。用独立 Maven 消费工程核对公开 API 和依赖边界。
