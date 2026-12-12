# 贡献

先阅读 [开放协议](../concepts/open-protocols.md)，严格遵循公开规范，不创造 wire format。根目录 `AGENTS.md` 是对人类和 AI Agent 均生效的规则。

## 约定

- 提交前运行 `./gradlew apiCheck testDebugUnitTest lintDebug`。Android 测试会重置示例数据，请使用[专用的测试环境](testing.md)，通过 `ANDROID_SERIAL` 指定目标。
- 组件遵循 Material 3 Expressive，仅使用主题颜色和 shape、48 dp 点击区域（`Modifier.compactIconButton()`）、`AiSpacing` / `AiType` token、图标 content description、`@Immutable` 模型。只渲染聊天模型，见 [架构](../concepts/architecture.md#ui-elements-are-protocol-independent)。
- 图标使用 Material Symbols Rounded 的 `AiIcons.X`，通过 `python3 tools/generate-icons.py` 生成使用中的图标。
- 字符串位于 `ai-elements-ui`，使用 `ai_` 前缀，在 `values`、`values-zh-rCN`、`values-zh-rTW`、`values-ja` 翻译。
- 公开 API 变更记录到 CHANGELOG，尽可能保持默认参数源码兼容。
- 协议变更附真实录制 fixture，参考服务可验证时附 live test。
- 文档代码通过 `--8<--` 引用 `demo/src/main/kotlin/…/samples/DocsSamples.kt` 中的标记段，随 Demo 编译。
- Secret 不出现在日志、异常或测试输出。

## 提交文档和截图 { #documentation-and-screenshots }

同时更新 `docs/` 和 `docs/zh/` 中的对应页面。代码块和示例引用保持一致。组件页从目录数据生成，中文说明在 `tools/component-usage.zh.json` 中维护。运行 `python3 tools/check-doc-parity.py` 做快速检查。

首页图片使用[真实 Compose 截图流程](testing.md#bilingual-landing-screenshots)。聊天和任务中心各有两种语言与两种主题。提交前在[双语预览](testing.md#bilingual-documentation-and-preview)中检查图片、页面间的语言切换和 API 链接。
