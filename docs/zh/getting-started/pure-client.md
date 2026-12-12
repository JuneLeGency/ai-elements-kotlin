# 快速开始：纯客户端

若应用已有消息和工具状态，按[安装说明](installation.md)引入 `ai-elements-ui` 即可使用[单个组件](../guides/elements.md)。以下示例由服务端执行 Agent，应用通过 AG-UI 接收事件和回复审批。在同一 `dependencies` 块中添加 `implementation("io.github.junelegency:ai-elements-core")`。

第一次体验可以使用仓库里的 [pure-client 示例](https://github.com/JuneLeGency/ai-elements-kotlin/tree/main/samples/pure-client)。启动[参考服务](#try-it-against-the-reference-server)后，在另一个终端从仓库根目录运行 `./gradlew :samples:pure-client:installDebug`。打开应用，发送 `plan` 查看计划，发送 `note` 体验审批。

## App 配置 { #app-setup }

在 `src/main/AndroidManifest.xml` 声明网络访问：

```xml
<uses-permission android:name="android.permission.INTERNET" />
```

仅测试本地参考服务时，在 debug manifest（`src/debug/AndroidManifest.xml`）允许 HTTP：

```xml
<manifest xmlns:android="http://schemas.android.com/apk/res/android">
    <application android:usesCleartextTraffic="true" />
</manifest>
```

生产端点使用 HTTPS。模拟器用 `10.0.2.2` 访问电脑，`localhost` 指模拟器自己。连接失败时先检查服务 `/health`、bind address 和防火墙，再调整 backend。

## 一个 composable

在 Kotlin 文件顶部添加以下导入。

```kotlin
import dev.ai.elements.ui.theme.AiElementsTheme
import dev.ai.elements.ui.chat.Chat
import dev.ai.elements.ui.chat.rememberChat
import dev.ai.elements.core.protocol.agui.AgUiBackend
```

把下一段放进 `setContent { … }`，并将示例地址换成自己的 AG-UI 端点。用模拟器连接参考服务时，填入 `http://10.0.2.2:8788/api/agui`。

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:minimal"
```

`rememberChat` 向 backend 提供 `approver`，在对话中显示人工审批及表单。

## ViewModel { #in-a-viewmodel }

在 `ViewModel` 中持有控制器，配置变化时可保留会话。自定义布局时，把以下导入和声明放到 Kotlin 文件顶层，替换示例地址，再在 `setContent` 中调用 `ChatScreen(viewModel())`。

```kotlin
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.ai.elements.core.chat.ChatController
import dev.ai.elements.core.protocol.agui.AgUiBackend
import dev.ai.elements.ui.chat.Conversation
import dev.ai.elements.ui.chat.PromptInput
import dev.ai.elements.ui.theme.AiElementsTheme
```

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:viewmodel"
```

服务端的子 Agent、计划、共享状态和活动自动渲染。例如 `delegate_task` 或 AG-UI `SUBAGENT_*` 显示为带嵌套运行的 `Subagent` 卡片。

## 选择 backend

下面每一项都可以作为 `ChatController(backend = …)` 的工厂。只取所需的一项，去掉末尾的逗号，按[协议选择](choose.md)添加对应模块，并替换地址或凭证。

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:backends"
```

[协议](../protocols/index.md) 对比各协议及服务端接入方式。

## 连接参考服务 { #try-it-against-the-reference-server }

仓库的 [参考服务](../develop/reference-server.md) 使用 Pydantic AI，通过全部协议提供服务，scripted model 不需要 API key：

```bash
cd server
uv sync
uv run uvicorn main:app --host 0.0.0.0 --port 8788
```

模拟器使用 `http://10.0.2.2:8788/api/agui`，真机使用电脑局域网地址。

## 生命周期与错误

`rememberChat` 作用域为 composition，适合原型。ViewModel 保留配置变化中的状态，但不跨进程死亡：应用需保存消息，并在创建 controller 时通过 `initialMessages` 恢复。

在主线程调用 controller，使用 `viewModelScope`。Stop 取消本轮，传输错误写入 `ChatState.error`。Retry 发起新一轮，不从上一条流中途重连，见 [保存与回放](choose.md#4-storing-compacting-replaying-and-reconnecting)。
