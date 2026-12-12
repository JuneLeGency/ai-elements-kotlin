# A2A

`ai-elements-a2a` 使用官方 `a2a-java-sdk` 连接 [Agent2Agent](https://a2a-protocol.org) Agent，支持 A2A 1.0 JSON-RPC binding，并兼容 0.3 Agent。远程 Agent 可以作为聊天 provider，也可以作为自己 Agent 的子 Agent。

```kotlin
val agent = A2aAgent("https://agents.example.com")   // card at /.well-known/agent-card.json
ChatController(backend = { _ -> A2aBackend(agent) }, scope = viewModelScope)
```

SDK 使用 Java 17 库 API，因此需要 [core library desugaring](https://developer.android.com/studio/write/java8-support#library-desugaring)。

## 作为 provider

每轮发送最后一条用户消息及会话的 A2A `contextId`。如果上一轮任务处于 `input-required` 或 `auth-required`，回答会继续同一个任务。两个 ID 保存在回复的 `Message.metadata` 的 `a2a` 字段中。

- Artifact 和 Agent 的最终消息映射为文本、文件和数据 part。
- `working` 状态下的进度消息显示为 `data-task` 清单。
- `failed`、`rejected`、`canceled` 以错误结束本轮。
- A2UI part（`application/a2ui+json`）通过 [生成式 UI](../guides/generative-ui.md) 渲染；用户操作以 A2UI A2A part 返回。

## 作为子 Agent { #as-a-sub-agent }

`A2aAgent.asSubAgent(card)` 将远程 Agent 转换为 `SubAgent`。应用内 Agent 可通过 `delegate_task` 委派任务，运行过程显示为 `Subagent` 卡片：

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:a2a-subagent"
```

`cardOrNull()` 在后台获取 Agent card，有超时并短期缓存失败，避免不可达的 Agent 阻塞一轮对话。

## Agent card

`Agent` 组件显示 A2A Agent card 的描述和技能。

## 独立任务与重连

选用 `A2aTaskBackend` 后，运行时记录服务端返回的任务 ID，随后通过 Get Task 读取执行结果。已有可信回执时向同一端点传入 `resumeTaskId`。远端提出文本问题时，由宿主收集回答并带上原任务和上下文 ID。认证请求需要先在服务端完成登录。取消会向对端发出撤销请求，确认最终状态可使用 `A2aAgent.getTask`。详见[个人助理](../guides/personal-agent.md)。

## 选择设备并核实撤销

在 Demo 聊天菜单选择任务执行端。列表只查询应用已配置的 A2A 端点。输入名片里的技能 ID、名称或标签可以筛选。指定端点后新任务固定使用该端点。手机会展示本轮实际发送的文字，等待用户确认。任务已在服务端创建时，使用原始端点、任务 ID 和上下文 ID 查询状态。应用重新启动后，已创建任务继续绑定原端点。

`discoverAgents` 为每个可达端点返回 `AgentTarget`。用 `supports` 检查技能，多个匹配时把选择交给用户。`cancelAndConfirm` 根据上下文核实归属，发出取消后再查询最终状态。遇到超时、断网、任务已完成或上下文不一致时，请保留结果供用户核对。使用 `TaskRuntime` 时可设置 `cancelOnDisconnect = false`，并将主动取消交给宿主的 `cancelRemote` 回调。

[双客户端验证脚本](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/tools/check-a2a-handoff.py)在两个 Android 客户端之间传递同一个参考服务的任务回执。测试只断开自己的 USB 转发。它验证远程提问、接续、上下文拒绝和取消终态。

## 在另一台设备接续任务

在任务详情打开**任务编号**，长按复制任务 ID 和上下文 ID。另一台设备打开聊天模式菜单，进入**任务执行端**，在同一服务下点**接续已有任务**，填入两个编号并核对。该操作只读取已存在的任务。用户接下来可以在本机查看结果、回答问题或请求撤销。服务端仍按当前设备的授权检查访问权限。

应用用受信配置将 `endpointKey` 绑定到具体客户端。在运行时的 `canReconnect` 中核实该执行端和回执，在后端工厂把远端 ID 和上下文 ID 交给 `A2aTaskBackend`。接续路径收到空历史，不能把标签作为新提示词发送。重复导入同一任务会返回已有记录，已有归属的任务不能重新绑定到另一会话。

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:attach-existing-task"
```

如果在等待回答期间另一台设备已办完或更换了问题，当前客户端会重新读取任务状态并丢弃旧回答。已配置端点在批准前被移除时，后台任务会中止发送。

使用 `tools/check-a2a-handoff.py` 的 `--through-demo` 选项，可从测试客户端发起，再由隔离模拟器操作 Demo 界面接续。两端安装 A2A 测试包，接收端额外安装 Demo 与仪器测试包。接收端测试会重置 Demo 的偏好和对话记录。
