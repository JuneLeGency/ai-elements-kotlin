---
description: 用 Kotlin 和 Jetpack Compose 构建 Android 聊天界面、应用内 Agent 和可在后台处理任务的个人助理。
hide:
  - navigation
  - toc
---

<div class="aie-hero" markdown>
<div class="aie-intro" markdown>

<p class="aie-eyebrow">Android · Kotlin · Material 3</p>

# 用 Compose 构建<span>你的 AI 助手</span>

<p class="aie-lead">从一个聊天界面开始，接入已有服务，或让 Agent 在手机上调用工具。把耗时的事交给个人助理，主对话随时可以继续。</p>

[开始接入](getting-started/choose.md){ .md-button .md-button--primary }
[浏览 68 个示例](components/index.md){ .md-button }

<div class="aie-release" markdown>

[下载演示 APK](https://github.com/JuneLeGency/ai-elements-kotlin/releases/download/v0.7.0/ai-elements-demo-0.7.0.apk) · [v0.7.0](https://github.com/JuneLeGency/ai-elements-kotlin/releases/tag/v0.7.0) · Apache 2.0

[路线图](project/roadmap.md) · [版本里程碑与实测结果](project/milestones.md)

</div>
</div>
<div class="aie-shots">
<img class="aie-chat-shot" src="../assets/screenshots/landing-light-zh-CN.webp" alt="包含计划、代码和工具审批的 Compose 对话" width="1080" height="2226" fetchpriority="high">
<img class="aie-task-shot" src="../assets/screenshots/tasks-dark-zh-CN.webp" alt="任务中心里有待答复的问题、正在执行的任务和未读结果" width="1176" height="1368">
</div>
</div>

<div class="aie-cards" markdown>
<div class="aie-card" markdown>

## 聊天界面

展示流式回复和工具审批。既可以用自己的消息模型做映射，也可以接入 AI SDK、AG-UI、A2A 或 ACP。

[接入已有后端 →](getting-started/pure-client.md)

</div>
<div class="aie-card" markdown>

## 应用内 Agent

在 Android 上用 Kotlin 运行 Agent 循环。自行选择模型，按需添加文件、记忆或规划能力。

[组合模型与工具 →](getting-started/in-app-agent.md)

</div>
<div class="aie-card" markdown>

## 个人助理

后台任务独立运行，遇到问题或完成工作时再通知你。0.5.0 起可用。

[运行离线示例 →](guides/personal-agent.md)

</div>
</div>

<div class="aie-workflow" markdown>
<video controls muted playsinline preload="none" poster="../assets/workflows/agent-flow-zh-CN.webp" aria-label="离线 Agent 请求审批、执行工具并流式返回结果">
<source src="../assets/workflows/agent-flow-zh-CN.mp4" type="video/mp4">
</video>
<div markdown>

## 从一句话到一次工具调用

离线 Demo 先列出计划，等待用户确认，再执行工具，逐步返回结果。[查看 GIF 录屏](../assets/workflows/agent-flow-zh-CN.gif)。

要把同一套界面接到 AG-UI 服务端，只需把后端传给 `rememberChat`。

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:minimal"
```

[安装 UI](getting-started/installation.md) · [运行参考服务](getting-started/pure-client.md) · [对比四种风格](guides/element-styles.md)

</div>
</div>

<div class="aie-sample" markdown>
<div markdown>

## 任务等你审批，对话照常继续

在源码根目录安装个人助理示例。它可在 Android API 26 及以上设备离线运行，无需模型密钥。

```bash
./gradlew :samples:personal-agent:installDebug
```

让助理在后台保存笔记。等它请求写入权限时，在主对话里问 `12 * 8`。你会收到 **96**，而笔记仍在等你决定。

[完整操作步骤](guides/personal-agent.md) · [查看分层设计](concepts/architecture.md) · [示例源码](https://github.com/JuneLeGency/ai-elements-kotlin/tree/main/samples/personal-agent)

</div>
<figure>
<img src="../assets/screenshots/tasks-light-zh-CN.webp" loading="lazy" alt="规划旅行、查找咖啡馆和保存地点的任务列表" width="1176" height="1368">
<figcaption>小米 17 Pro Max 上的任务中心示例数据</figcaption>
</figure>
</div>

## 看看组件的实际效果

<div class="aie-gallery" markdown>
<figure markdown>

[![工具调用的进度与结果](../assets/components/tool-calls.webp){ loading=lazy }](components/tools.md#tool-calls)
<figcaption>工具调用与审批</figcaption>
</figure>
<figure markdown>

[![任务计划与步骤状态](../assets/components/plan.webp){ loading=lazy }](components/agent-structure.md#plan)
<figcaption>计划与任务进度</figcaption>
</figure>
<figure markdown>

[![原生生成式表单](../assets/components/a2ui.webp){ loading=lazy }](components/generative-ui.md#a2ui-surface)
<figcaption>生成式界面</figcaption>
</figure>
<figure markdown>

[![带颜色的终端输出](../assets/components/terminal.webp){ loading=lazy }](components/developer-tools.md#terminal)
<figcaption>开发者工具</figcaption>
</figure>
<figure markdown>

[![Agent 工作面板和时间线](../assets/components/agent-computer.webp){ loading=lazy }](components/tools.md#agents-computer)
<figcaption>Agent 工作面板</figcaption>
</figure>
<figure markdown>

[![对话中的图片附件](../assets/components/image.webp){ loading=lazy }](components/attachments-and-media.md#image)
<figcaption>附件与媒体</figcaption>
</figure>
</div>

每项都提供真实截图、imports、经过编译的示例与 API 链接。[浏览全部 68 个场景 →](components/index.md)

[自定义后端](guides/custom-backend.md) · [API 参考（英文）](/ai-elements-kotlin/api/index.html) · [兼容性承诺](develop/api-compatibility.md) · [常见问题](getting-started/faq.md) · [English](/ai-elements-kotlin/)
