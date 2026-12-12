# 快速开始 · 应用内 Agent

用 `harness-core` 将模型、工具和指令组合成 `AgentHarness`。应用在 Android 上执行 Agent 循环，模型推理可以在另一台设备上完成。聊天页仍然使用 `ChatController` 和 `Chat`。这个路径可使用 Maven Central 0.5.0。

想直接运行完整示例，可在电脑上启动 Ollama，准备好 `qwen3:4b`，然后从仓库根目录运行 `./gradlew :samples:in-app-agent:installDebug`。打开[示例应用](https://github.com/JuneLeGency/ai-elements-kotlin/tree/main/samples/in-app-agent)后，请它列出工作区文件或制订计划。对话中应出现对应的工具步骤。需要无需模型服务的本地演示时，可运行[离线个人助理](../guides/personal-agent.md)。

## 最小应用

先按[安装说明](installation.md)添加 BOM 和 Compose 依赖。再把以下模块合并到应用模块的 `dependencies` 中，已声明的依赖保留一份即可。文件和计划两个功能要求应用的 `minSdk` 至少为 26。

```kotlin title="build.gradle.kts"
dependencies {
    // Keep the BOM and activity/lifecycle dependencies from Installation.
    implementation("io.github.junelegency:ai-elements-ui")
    implementation("io.github.junelegency.harness:harness-core")
    implementation("io.github.junelegency.harness:harness-filesystem")
    implementation("io.github.junelegency.harness:harness-planning")
}
```

本地 HTTP 调试需要[网络配置](pure-client.md#app-setup)。模拟器访问 `http://10.0.2.2:11434`，真机请换成手机能访问的模型端点。把以下导入放在 Kotlin 文件顶部。

```kotlin
import androidx.compose.runtime.Composable
import androidx.lifecycle.viewModelScope
import dev.ai.elements.core.chat.ChatController
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.harness.AgentHarness
import dev.ai.elements.harness.model
import dev.ai.elements.harness.filesystem.FileSystem
import dev.ai.elements.harness.planning.Planning
import dev.ai.elements.ui.chat.Chat
import dev.ai.elements.ui.theme.AiElementsTheme
import java.io.File
```

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:minimal-in-app-agent"
```

在 Activity 的 `setContent` 中调用 `AppAgentScreen()`。能力工厂每轮都会执行。最小示例每次创建新的 `Planning()`。若要跨轮次保留计划，请为每个会话保存一个 `Planning` 实例，或提供自己的 `PlanStore`。详见 [Harness 指南](../guides/harness.md)。

## 各项能力

- `FileSystem` 读写工作区和用户分享的文件夹。
- `Shell` 在挂载工作区到 `/workspace` 的 Alpine Linux / PRoot 沙箱中执行命令，可通过 `apk add` 安装包。
- `Memory` 跨会话保存笔记，每轮注入 `MEMORY.md`。
- `Planning` 保存计划并显示为 `Plan` 组件。
- `Skills` 提供 [Agent Skills](https://agentskills.io)（`SKILL.md` 文件夹），模型通过 `load_capability` 按需加载。
- `mcpServers.toolset()` 添加用户配置的 MCP 服务器工具。
- `localSubAgents` 提供可通过 `delegate_task` 委派的其他 Agent。

工具名称与行为对应 [Pydantic AI Harness](https://github.com/pydantic/pydantic-ai-harness)，因此设备端和服务端 Agent 呈现一致。完整能力见 [Harness](../guides/harness.md)。

## 默认安全策略

文件写入会请求审批。请把控制器提供的 approver 传给后端工厂，让决定到达正在等待的工具。MCP 的审批取决于服务器配置。使用 `McpApproval.ALWAYS` 时，即使服务器将工具标记为只读，也会请求审批。见[人工参与](../guides/human-in-the-loop.md)。

## Linux 沙箱

需要 Linux 沙箱时，添加 `io.github.junelegency.harness:harness-sandbox-proot`，它会引入 `harness-shell`。PRoot 从原生库目录执行，因此还要配置解压原生库。

```kotlin title="build.gradle.kts"
android { packaging { jniLibs.useLegacyPackaging = true } }
```

Alpine root filesystem 约 4 MB，版本固定并校验 checksum，在首次使用时下载；`AlpineSandbox.state` 报告进度。

## 凭证与生命周期

从应用的已认证配置获取 provider 凭证；由本地 Ollama 切换到云端模型时提供 `apiKey`。不要在 APK 中嵌入共享的生产 provider secret，应根据部署模式使用自己的后端或用户自有凭证。

像 `samples/in-app-agent` 一样在 ViewModel 中持有 harness 和 controller。浏览器、沙箱、语音引擎等能力资源需遵循其生命周期；配置 UI 组件不会授予 Android 权限。[Harness](../guides/harness.md) 分别说明每项能力。
