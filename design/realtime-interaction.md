# 实时语音、屏幕与任务接续

2026-12-19 · 已纳入 [GOAL](../GOAL.md) · 待实施 · 代码基线 `64ebdac`

用户说“帮我查一下明早的车次”，助理可以把查询交给后台。用户打断朗读，改问“这个页面上的退票规则在哪”，可以只授权当前窗口。查询完成后仍在原会话出现，点开能看到工具历史。进入付款或身份验证页面就停止共享，原请求只能由本人处理。

## 两个参考项目分别做了什么

以下为本地固定版本的源码阅读结果，未运行两款应用。只复用设计思路。

| 参考代码 | 实际机制 | 对本项目的决定 |
|---|---|---|
| MuseDive Android `a70be9f` 的 [TalkController](https://github.com/notef-neighbor/musedive-android/blob/a70be9f77a2882d65197cf0b5537d06f2075cc16/app/src/main/kotlin/gg/neighbor/musedive/talk/TalkController.kt#L49-L110) 和 [AppPrefs](https://github.com/notef-neighbor/musedive-android/blob/a70be9f77a2882d65197cf0b5537d06f2075cc16/app/src/main/kotlin/gg/neighbor/musedive/AppPrefs.kt#L19-L30) | 按键开始、提前结束或切到下一轮。录完一段语音后发送，复用持久语音会话，回复用 TTS 播放。 | 默认沿用用户打开的会话。独立语音会话可由宿主明确选择。按键打断先停播放，旧轮次的回调不能恢复播报。 |
| [VoiceTurn](https://github.com/notef-neighbor/musedive-android/blob/a70be9f77a2882d65197cf0b5537d06f2075cc16/core/src/main/kotlin/gg/neighbor/musedive/core/link/VoiceTurn.kt#L73-L113) 和 [MuseVoice](https://github.com/notef-neighbor/musedive-android/blob/a70be9f77a2882d65197cf0b5537d06f2075cc16/core/src/main/kotlin/gg/neighbor/musedive/core/muse/MuseVoice.kt#L98-L158) | 先订阅再发送，暂存早于确认到达的事件。新会话只重建订阅。 | 对支持此语义的连接，关联会话、轮次和响应，限制缓存大小与等待时间。关联不明时暂停核对。禁止重发原命令或改投其他会话。不接入 Muse 私有协议。 |
| Freedive `d1e666c` 的 [LiveFeed](https://github.com/LarryWg/freedive/blob/d1e666ce5cb746664aa96237515988d796b8e671/src/control/kotlin/dev/freedive/LiveFeed.kt#L8-L176) | Android 识别产生变化中的文本，观察指定窗口，检查采集代次、模型和焦点。语音停顿时可预先规划打开应用或搜索，定稿再匹配。 | 分离草稿、观察、定稿和行动。允许先做本地匹配。远端预判另行授权，不发起真实搜索或工具调用。 |
| [RealtimeChannel](https://github.com/LarryWg/freedive/blob/d1e666ce5cb746664aa96237515988d796b8e671/src/control/kotlin/dev/freedive/RealtimeChannel.kt#L138-L168) 和 [请求构造](https://github.com/LarryWg/freedive/blob/d1e666ce5cb746664aa96237515988d796b8e671/src/control/kotlin/dev/freedive/RealtimeChannel.kt#L230-L255) | 用 WebSocket 更新文本和可选图片，只引用匹配当前请求的上下文，保留在途引用，模型输出为文本。 | 临时上下文只保留最新有效版本。请求发出时冻结引用，响应过期即丢弃。该机制与持续收发原生音频分开验收。 |
| [AgentRun](https://github.com/LarryWg/freedive/blob/d1e666ce5cb746664aa96237515988d796b8e671/src/control/kotlin/dev/freedive/AgentRun.kt) | 观察、预览、复核、执行、检查结果，并支持暂停和停止。 | 第一版只观察与指引。若将来接入操作，必须使用既有工具授权、人工审批和结果核验，模型只建议动作。 |

## 当前缺口与职责

[SpeechInput](../ai-elements-ui/src/main/kotlin/dev/ai/elements/ui/voice/SpeechInput.kt) 已区分中间结果和定稿。[VoiceMode](../ai-elements-ui/src/main/kotlin/dev/ai/elements/ui/voice/VoiceMode.kt) 支持按句朗读、手动打断、遇到审批暂停，定稿直接调用 `controller.send`。[ChatScreen](../demo/src/main/kotlin/dev/ai/elements/demo/ui/ChatScreen.kt) 的文字提交还会根据 [ChatRouting](../demo/src/main/kotlin/dev/ai/elements/demo/ChatRouting.kt) 选择派单、处理命令和调用宿主发送入口。语音会绕过这些界面层分支，后端已有的自动路由仍可能生效。

| 归属 | 责任与边界 |
|---|---|
| UI 与 chat | 保留现有 `VoiceMode(controller, …)` 的源码与二进制兼容。允许宿主接管定稿和展示受理、等待、失败。只消费中立状态，不依赖 Harness、具体模型或设备服务。 |
| 宿主 | 管理权限、前台可见性、音频焦点、识别引擎和系统采集指示。独立选择语音入口、执行方式与接收方。系统语音识别可能使用网络，要求离线时先确认设备支持。 |
| 可选实时适配 | 持有短期连接、能力协商、流量控制和播放进度。按能力区分临时转写、图片、音频输入、音频输出和中断。保留现有 `ChatBackend`，普通流式连接继续收定稿。无网络的会话逻辑独立测试，公开协议依赖放在可选适配层，跨模块接线归宿主或可选桥。暂不新增 Maven 坐标。 |
| 任务与工具 | [TaskRouter](../harness/harness-runtime/src/main/kotlin/dev/ai/elements/harness/runtime/TaskRouter.kt) 和原任务持有派单、跟进、审批、预算与历史。一次定稿只有一个执行者。已交给实时提供商处理的输入不能再次投给普通聊天。长任务只能通过已有委派入口创建。 |
| 交付 | 复用[人工回传和主动汇报](human-feedback.md)。用户说话时不插播，默认仅显示汇报。屏幕共享、朗读和主动唤醒互不授权。 |

## 实施次序和验收

1. **统一定稿发送。** 由宿主提取键盘和语音共用的发送决策，按会话及轮次去重。语音不消费键盘草稿或未确认附件。受理后台任务后结束等待并展示任务入口。用假识别器覆盖两种界面与三种执行方式，另测不可委派的远程后端。重复定稿只受理一次，过期转写零提交，拒收可见且不清空原草稿。用户说“同意”不能直接批准工具。
2. **限定窗口的只读观察。** 从应用内已授权内容开始，跨应用采集另行评审。麦克风、转写外发、可见文字、截图、原始音频分别授权，默认关闭新增共享。显示当前目的地、共享范围和停止按钮。切窗、锁屏、敏感输入、无法判定范围、切换模型或撤权立即暂停，发送前再次校验，恢复必须重新观察。模拟切窗发生在截图回调前，确认旧帧零外发。屏幕文字一律视为不可信数据。
3. **实时上下文。** 按公开 [Realtime 会话规范](https://developers.openai.com/api/docs/guides/realtime-conversations/) 先验证文本与可选图片。为草稿、帧和响应绑定会话、连接代次、轮次及授权版本。慢网只合并可替代的中间数据，定稿、审批与终止信号不能被覆盖。测试乱序、重复、断线、超限、图文不匹配和停止后迟到的完整响应。只在尚未发送时允许经用户确认改走普通定稿路径。
4. **受控预判。** 可独立关闭。先本地准备，远端推理仅在显式授权且可计费时尝试。定稿、目标、窗口版本、模型和授权全部一致才可复用计划，执行前再观察。用“打开邮箱……算了”和中途改目标验证零副作用。废弃预测也记入费用。
5. **原生双向语音。** 独立于屏幕和预判。优先评估 [WebRTC](https://developers.openai.com/api/docs/guides/realtime-webrtc/)，单独验证 WebSocket 客户端管理音频的路径。先按键打断再做语音活动检测。停止本地播放，按传输规范取消生成、清空或截断尚未播放的音频。以实际播放位置核对远端上下文。真机验证耳机切换、来电、回声、拒绝录音、连续打断和退后台。

## 故障与交付门槛

- **停止范围。** 停止播报只清空播放。打断回答取消当前生成并屏蔽迟到输出。结束实时会话关闭采集和连接。已派任务继续运行，取消必须明确指向原任务与轮次。需要人工介入时暂停并打开原请求，多个请求逐个选择。
- **恢复与隐私。** 只持久化获准的最终消息、稳定归属和必要回执。临时转写、原始音频和屏幕帧默认不进入会话历史、日志、长期记忆、后台任务或通知。进程恢复不自动开启采集。清理本地队列不能撤回已外发数据。人工接管后重新检查当前状态，动作结果不明时不自动重试。
- **成本。** 现有文本请求预算不能直接覆盖持续音频和图片。宿主按会话限制时长、帧数、字节、预判次数并预留费用。计量不足时禁用额外付费路径，普通聊天、审批和历史可继续使用。没有任务的实时会话独立核算，禁止借用其他任务额度。
- **证据。** 每步记录首个反馈延时、定稿到受理延时、打断到静音延时的中位数和 P95，以及发送帧数、费用、重复执行和越权外发次数。与相同设备和模型的普通语音基线比较。重复执行和越权外发必须为零。协议变更需要官方实现录制夹具与可用的实连测试，回环测试单独报告。公开能力还需 API、分层、POM、解析类路径及纯 UI、经典、个人助理独立消费验证。
