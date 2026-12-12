# 更新记录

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
