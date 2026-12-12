# 常见问题

## 可以只用一个 Compose 组件吗？

可以。在[安装](installation.md)中引入 `ai-elements-ui`，即可获得渲染所需的聊天模型。复制[组件示例](../guides/elements.md)及其导入，在 `AiElementsTheme` 里传入应用自己的状态和回调。对于已有任务引擎，源码版的 `AgentTaskView` 可直接供任务组件使用。

## 为什么 Gradle 找不到任务运行时？

Maven Central 0.4.3 覆盖传统聊天和应用内 Agent。独立任务模块 `harness-runtime`、调度桥接模块 `harness-scheduler-runtime`，以及 `PersonalAgentChat` 等界面 API 由开发版提供。按[源码构建说明](installation.md#use-the-source-build)安装示例，或让应用从同一个本地仓库解析开发版 BOM 和全部所需模块。请同时检查两个 group，即 `io.github.junelegency` 和 `io.github.junelegency.harness`。

## 必须部署参考服务或使用 Pydantic AI 吗？

已有兼容的服务时可以直接连接。纯客户端示例连接 AG-UI 参考服务，应用内 Agent 示例连接 Ollama。[个人助理示例](../guides/personal-agent.md)内置离线模型，首次体验可以直接在手机上完成。

## 为什么本地端点连接失败？

先在电脑上检查参考服务的 `/health` 或 Ollama 的 `/api/tags`。模拟器通过 `10.0.2.2` 访问电脑，真机需要另一个可达地址。检查 `INTERNET` 权限、监听地址和防火墙。调试本地 HTTP 时，在 debug manifest 中配置明文访问。参见[应用配置](pure-client.md#app-setup)。

## 为什么工具一直等待审批？

普通会话使用 `Chat(controller)`，也可以把 `Conversation.onToolDecision` 接到 `controller.respondToApproval`，并把 `onInputResponse` 接到 `controller.respondToInput`。独立任务请通过 `TaskRuntime.decide` 或 `answer` 回应，携带任务、运行和当前请求的 ID。操作返回 false 时，刷新任务卡并重新核对待处理事项。

## 为什么重开应用后对话或任务中断了？

ViewModel 可跨配置变化保留状态。进程重建后，需要从应用存储读取消息并传给新控制器的 `initialMessages`。独立任务使用持久化的 `TaskStore`，在宿主启动时调用 `TaskRuntime.restore()`。对中断的操作先核对执行结果，再决定是否重试。详见[恢复和交付](../guides/personal-agent.md#restore-and-deliver)。

## 为什么有些模块要求 API 26？

应用的最低 Android 版本取决于所选模块中的最高要求。UI、基础 Harness 和任务运行时的最低版本为 API 24，工作区文件和 WorkManager 调度模块要求 API 26。见[逐模块安装表](installation.md)。

## 怎样确定依赖版本和兼容性？

本仓库使用 Compose UI 1.13.1 和 Material 3 1.5.0。可选的 Google A2UI 渲染器依赖 AndroidX A2UI 1.0.0-alpha03。AI Elements BOM 对齐本库的版本，AndroidX 版本由应用管理。见[兼容性策略](../develop/api-compatibility.md)。
