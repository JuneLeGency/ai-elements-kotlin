# PhoneUse 与 Harness 的边界

2026-12-19 · [GOAL](../GOAL.md) 分层参考。暂缓实时交互专项，不设新模块、公共接口或发布门槛。

## 从 Dive 保留的设计依据

- [Freedive LiveFeed](https://github.com/LarryWg/freedive/blob/d1e666ce5cb746664aa96237515988d796b8e671/src/control/kotlin/dev/freedive/LiveFeed.kt#L8-L176) 在用户说话时观察窗口并准备候选操作。观察可能过期，推测可能被用户改口推翻。两者都不能替代用户提交或操作授权。
- [MuseDive VoiceTurn](https://github.com/notef-neighbor/musedive-android/blob/a70be9f77a2882d65197cf0b5537d06f2075cc16/core/src/main/kotlin/gg/neighbor/musedive/core/link/VoiceTurn.kt#L73-L113) 将语音轮次与订阅关联，允许重新订阅。恢复接收与重发请求必须分开。

## 责任归属

| 层 | 职责 |
|---|---|
| UI 与宿主 | 展示草稿、收集明确提交、控制设备权限和生命周期。语音与键盘可共用宿主发送决策。 |
| 可选媒体和模型适配 | 按需处理语音识别、播放、双向音频及公开协议连接。普通聊天和独立 UI 无需实时连接。 |
| 可选 PhoneUse 场景 | 组合看屏、窗口校验、指引、手机操作和操作后核验。可以只用文字。设备观察作为有来源、范围和有效期的不可信上下文。 |
| Harness 与可选任务运行时 | 复用现有授权、预算、路由、人工介入和任务回执。仅处理已提交的请求。持久任务按需启用，经典 Agent 可独立运行。 |

## 无设备也能验证的约束

1. 连续草稿不触发工具。同一提交重复到达只派单一次。相同文本的两次独立提交不能被误合并。
2. 上下文过期或授权撤回后停止使用。临时观察不自动进入长期记忆，工具执行前仍需独立复核权限。
3. 停止展示、关闭连接与取消任务分别处理。恢复后按原任务与轮次查询结果，不重放结果不明的写入，不恢复设备采集。
4. 只有匹配原任务、轮次和请求的本人决定可以恢复等待。迟到输出不能替新轮次作答。

已通过新增 `VoiceMode(..., onSend = ...)` 重载并在 [ChatScreen](../demo/src/main/kotlin/dev/ai/elements/demo/ui/ChatScreen.kt) 复用 `submitVoice` 统一处理 [VoiceMode](../ai-elements-ui/src/main/kotlin/dev/ai/elements/ui/voice/VoiceMode.kt) 与键盘的宿主派单路径（任务命令、`BACKGROUND` 委派、`detach` 与 MCP App 上下文）；未提交草稿或宿主返回 `false` 时不会进入 `THINKING`。通用运行时仍无需理解麦克风、窗口或音频播放状态。
