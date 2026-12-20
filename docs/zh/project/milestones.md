# 版本里程碑与实测结果

[路线图](roadmap.md) · [逐版变更](changelog.md) · [安装](../getting-started/installation.md) · [GitHub 发布记录](https://github.com/JuneLeGency/ai-elements-kotlin/releases)

## 版本里程碑

| 版本 | 交付范围 | 体验路径 |
|---|---|---|
| **0.7.0** | 普通与个人模式共存，后台接续、人工回传、资料审核与工具计费 | [派单后切回普通聊天，再打开同一轮记录](../guides/personal-agent.md#coexistence-switching) |
| [0.6.1](https://github.com/JuneLeGency/ai-elements-kotlin/releases/tag/v0.6.1) | 独立人格、记忆中心、任务预算与恢复 | [核对助理身份和使用范围](../guides/harness.md#assistant-identity) |
| [0.6.0](https://github.com/JuneLeGency/ai-elements-kotlin/releases/tag/v0.6.0) | 搜索、网页阅读、知识检索与来源 | [从搜索到带来源的报告](../guides/harness.md#research-tools) |
| [0.5.0](https://github.com/JuneLeGency/ai-elements-kotlin/releases/tag/v0.5.0) | 独立后台任务与定时调度 | [选择接入方式](../getting-started/choose.md) |

## 开发版 · 个人助理场景

2026-12-20 在同一组虚构资料与知识库上使用真实模型。两个 Ubuntu 模型各跑三轮，百炼一轮。以下为六场景主评测，36/42 通过。样本量不同，不据此对模型排名。

| 场景 | Qwen4 | Muse Glimmer 1.5 | 百炼 Qwen3.6 Flash |
|---|---:|---:|---:|
| 跨会话称呼与人格 | 3/3 | 1/3 | 1/1 |
| 笔记更正、隔离与遗忘 | 3/3 | 3/3 | 1/1 |
| 等待审批时聊天、重开后追问 | 2/3 | 3/3 | 1/1 |
| 模型按偏好筛选简报 | 2/3 | 3/3 | 0/1 |
| 宿主前置筛选并校验编号 | 3/3 | 3/3 | 1/1 |
| 两个任务的独立审批 | 2/3 | 3/3 | 1/1 |

Muse 两次未满足称呼断言，进入模型的姓名字段检查通过。Qwen4 的研究和并行场景各一次未达预期，原始记录不足以断定原因。追加两轮这两项都通过，但仅靠模型筛选的简报两次都带出了不需要的航班信息。宿主先筛选的对照只发送符合范围的条目，展示前再核验授权。两组简报的输入和输出形式不同。追加轮不计入表格。

[复测命令与边界](../develop/testing.md#personal-eval) · 另有 21 项 Android 15 模拟器回归通过，使用本地测试数据。未覆盖真实跨天运行。

## 开发版 · 并行目标回归

扩展到八场景后，Qwen4 35B 通过 23/24，Muse Glimmer 1.5 通过 24/24，百炼 Qwen3.6 Flash 通过 8/8。唯一失败为仅靠模型筛选时带出航班信息。新增目标用例 7/7 通过。两项独立计算分别产生 48 和 35，宿主核对工具回执后恢复任务并汇总为 83。每次三个任务、六次模型请求。测试使用合成数据与本地回执，不代表多日无人值守运行。

## 开发版 · 真实工具与调度

在 0.7.0 之后的开发代码上验证。2026-12-20 最后一轮采用固定公开问题，从 Brave 搜索获取登月年份，再让模型调用计算器加 137。另测拒绝搜索和等待审批时中断恢复。两个本地模型还各自运行 Android 15 模拟器上的定时计算与主动简报。百炼只跑 JVM 场景。以下数字仅覆盖最后一轮。

| 模型 | 任务通过 | 工具顺序正确 | 模型请求 | 输入 / 输出 Token | 预约创建延迟 |
|---|---:|---:|---:|---:|---:|
| Qwen4 35B | 5/5 | 5/5 | 13 | 8374 / 759 | 44 ms |
| Muse Glimmer 1.5 | 5/5 | 5/5 | 13 | 14280 / 2584 | 35 ms |
| 百炼 Qwen3.6 Flash | 3/3 | 3/3 | 8 | 6129 / 626 | 未测 |

三个模型各发出一次获批搜索，拒绝和中断恢复路径均未请求搜索服务。预约任务只回传原会话，另一个获准的聊天任务才生成主动简报。早期 Muse 简报在首个事件前遇到网络错误，费用仍记为未确认。按次隔离连接池后，两轮回归和最终一轮通过。未核对厂商账单。[复测命令与计费说明](../develop/testing.md#live-journeys)

## 0.7.0 的模型评测

2026-12-20 在同一台 Ubuntu RTX 5090 上串行运行 Qwen4 35B A3B NVFP4 和 Muse Glimmer 1.5 30B。每个场景各跑三次。前八项为原始测试，公开展名是独立追加的对照。分数表示断言通过次数，不能外推为线上成功率。

| 场景 | Qwen4 | Muse Glimmer 1.5 | 核对内容 |
|---|---:|---:|---|
| 同会话切换执行方式 | 3/3 | 3/3 | 普通回答 → 后台检索与审批 → 自动委派 → 普通回答，共两个任务 |
| 计算 | 3/3 | 3/3 | `calculate` 调用、结果与答案相符 |
| 批准搜索 | 3/3 | 3/3 | `web_search` 调用一次，返回样例来源与事实 |
| 拒绝搜索 | 3/3 | 3/3 | 拒绝后搜索提供商收到零次调用 |
| 记忆整理 | 3/3 | 3/3 | 从证据生成待审建议，核对计费记录 |
| 历史摘要 | 3/3 | 3/3 | 摘要保留地点与日期 |
| 视觉 OCR | 3/3 | 3/3 | 读取合成票据并能检索 |
| 知识检索，合成验证码 | 3/3 | 0/3 | 检索获批且来源返回，要求回答精确匹配 |
| 知识检索，公开展名 | 3/3 | 3/3 | 相同工具与审批流程，改用公开事实 |

**如何看待失败**　Muse 三次均获得正确来源，但拒绝复述样例中标为秘密验证码的虚构字符串。应分别检查工具有没有执行、结果是否送达和答案是否符合要求。模型行为不能替代应用对权限和敏感信息的控制。随后用下方脚本单独复跑完整九项，两款模型均为 9/9。追加轮不计入表中，验证码回答存在波动。

**百炼云端对照**　使用 `qwen3.6-flash` 在同一套合成输入上单独运行一轮，9/9 通过，包括同会话切换、批准和拒绝工具。云模型通过[百炼 OpenAI 兼容接口](https://help.aliyun.com/zh/model-studio/compatibility-of-openai-with-dashscope)访问。搜索数据仍为固定样例。此轮没有测量真实厂商账单差额或手机端云模型表现。

## Android 与交付验证

- 两个模型在 Android 16 模拟器各完成一次界面操作。先普通对话，切到个人助理派单，再回普通对话，最后打开原会话的后台历史。界面模式和执行方式可以独立选择。
- 小米 12 Pro（Android 15）用 WorkManager 预约 15 秒后的任务，切回普通模式后，任务在目标时刻后约 63 毫秒创建，执行一次，报告回到原会话。另验收了无人值守写入被拒绝、强停后恢复和旧审批失效。短延时单次结果不能代表锁屏过夜、省电策略或强停状态下自动唤醒。
- 冷启动对照使用独立验收包。Android 16 模拟器确认进程退出后，系统在目标时刻后 851 毫秒创建任务，5.257 秒后完成。小米验收包处于 `RARE` 分组，系统报告后台受限，未观察到按时自动启动。重新打开应用后，在目标时刻后 130.822 秒创建任务，135.923 秒完成，只执行一次。没有更改设备省电设置。
- 独立消费验证覆盖 27 个库、两个 BOM、56 条解析类路径。纯 UI、普通 Agent、个人助理与独立调度可分别接入。费用验证使用本地回环和合成账单。搜索测试使用真实模型和固定搜索数据，未调用付费搜索服务。

## 复测

将 `LIVE_OPENAI_BASE_URL` 与 `LIVE_OPENAI_MODEL` 指向获准使用、支持工具和图片的兼容模型。在仓库根目录执行以下命令。它会产生真实推理请求，跳过或失败时返回非零退出码。JSON 只包含用例、轮次、耗时和状态。

```bash
python3 tools/evaluate-live-harness.py --rounds 3 > evaluation.json
```

[模型用例](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/demo/src/test/kotlin/dev/ai/elements/demo/LiveQwen4Test.kt) · [界面切换](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/demo/src/androidTest/kotlin/dev/ai/elements/demo/PersonalTasksTest.kt) · [定时验收](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/demo/src/androidTest/kotlin/dev/ai/elements/demo/SpeechSchedulerTest.kt)
