# 0.6.1 正式发布 · 可配置、可追溯的个人助理

2026-12-15（上海时间）发布。[GitHub Release 与 APK](https://github.com/JuneLeGency/ai-elements-kotlin/releases/tag/v0.6.1) · [Central 主 BOM](https://repo.maven.apache.org/maven2/io/github/junelegency/ai-elements-bom/0.6.1/ai-elements-bom-0.6.1.pom) · [安装指南](https://junelegency.github.io/ai-elements-kotlin/zh/getting-started/installation/)

## 最终结果

- `main` 与 `v0.6.1` 指向 `c97c277d404bf38abda351bd3ec492ec0dcc3c1b`。首次未发布标签 `a14ff1b` 被验证拦截，经维护者授权且核对旧引用后才更新。相对 0.6.0 的 4,785 条 JVM 声明全部保留。正式清单共 4,986 条。
- [主分支 CI](https://github.com/JuneLeGency/ai-elements-kotlin/actions/runs/49344515020) 和标签的构建与设备检查均通过。两次 Android 15 x86_64 验收各覆盖 10 个模块，190 通过、26 跳过、0 失败。另在干净的 Android 15 arm64 模拟器运行全部 136 个 Demo 用例，115 通过、21 跳过。进程恢复和调度冷启动随后按独立阶段通过。Linux 进程和 Android 管道差异详见[边界验收](execution-boundaries.md)。
- 实际从 Central 取得 29 个 POM，两个 BOM 和依赖边检查通过。`tools/check-published-consumer.sh 0.6.1 central` 和 `tools/check-inspection.sh central 0.6.1` 通过，覆盖 15 个应用的 Debug、Release、lint、56 组依赖和 33 个不同的消费端用例。
- Pages 第一次部署时制品尚未可见，单独重试通过。线上核对中英文首页、两个 BOM 的安装坐标、API 入口、`withDeliveryCheck` 与 `Shell.capture`。
- [发布工作流](https://github.com/JuneLeGency/ai-elements-kotlin/actions/runs/49351756281) 自动提交后 Central 进入 `PUBLISHING`，等待 900 秒超时，工作流因此保留失败状态。原部署最终发布成功，未重复上传。若再次遇到这种情况，保留部署编号，先检查 Central 的部署状态和公开仓库，避免对不可覆盖的版本重跑上传步骤。仅补齐仍缺失的 GitHub Release 和附件。
- GitHub 附件使用同一标签、仓库 Release 配置与独立调试签名重新构建。核对内置提交号、版本号及版本码 10，除签名和版本控制元数据外的 405 个条目与验收包逐项一致。API 35 启动通过。重新下载公开附件后逐字节一致，SHA-256 为 `6249154e5afa2e105438351d5da307014b8d11b2de4a42b4aa1b6b03261d174d`。与 GitHub 0.6.0 签名不同，不能直接覆盖该安装。本地同签名覆盖试验通过。
- 下方候选记录保留各阶段当时的范围和验证数量。正式结果以上述记录为准。

## 用户能完成的流程

在直连模型上创建一份人格，把它分别应用到聊天和新任务。在记忆中心核对旧笔记，按需授权新助理任务读取主笔记。派发一次带工具的任务，在审批或断线后接续。追问后点开原报告，核对当时的人格版本、工具结果和模型费用估算。

| 发布内容 | 主要变化 | 引入方式 |
|---|---|---|
| 人格 | 创建、编辑、从旧版继续编辑，按连接和角色显式选择。旧任务固定原版，撤销后停止使用。 | `harness-core`，无需 UI、任务运行时或记忆模块 |
| 记忆 | 按配置和凭证隔离笔记，确认复制旧笔记，写入和删除经审批。 | `harness-memory`，管理界面由宿主提供 |
| 任务追溯与恢复 | 报告和通知按原轮次回看。独立读取可并行，已保存的只读步骤可在确认后恢复。慢读取期间可另行授权一次额外推理。 | `harness-runtime`。独立回看组件由 `ai-elements-ui` 提供 |
| 可用性和费用 | 仅在确认首个请求未被处理时尝试获准的备用模型。取消能结束阻塞读取。模型请求前检查账号和任务额度。 | `harness-core` 路由与可选 `harness-runtime` 账本 |
| 工具与上下文 | 重复调用检测、工具按需发现、整轮历史窗口和授权范围内的历史检索。 | 按需组合现有模块 |

发布物沿用两组 Maven 坐标、27 个库、主 BOM 和调度 BOM，另附 GitHub Demo APK 及双语文档。全部能力保持现有协议和可选依赖边界。按仓库的[兼容政策](../docs/develop/api-compatibility.md)检查公开接口。当前仍处于 0.x，按 [SemVer 第 4、7 条](https://semver.org/spec/v2.0.0.html)及项目约定沿用开发中的 0.6.1 目标。发布说明须明确列出新增功能与行为变化。

两个额外的[执行边界消费者](execution-boundaries.md)使用本地候选，分别验证经典前台文档助理和可恢复巡检。它们不要求新的 Maven 坐标。开发版较 `77efba9` 新增的公开声明限于可选授权扩展和 Shell 结果、限制及调用入口。

## 升级注意事项

- 已包含[执行边界修复](execution-boundaries.md)。PRoot 默认需要命令审批，Shell 有活动与保留数量上限，关闭后须新建实例。授权回调会被并发、多次调用，必须快速、无副作用且固定原版本。已交付内容、业务写事务以及远端取消仍由宿主负责。
- 旧配置没有人格选择。保存后还要选择接收方并应用。人格是本机保存的指令，可能随请求发送至已授权的备用模型。不要存入个人隐私或密钥。解除绑定或删除档案会使关联任务的版本引用失效。
- 旧版共享聊天笔记停止自动注入。用户在记忆中心逐条确认复制，源文件不动。旧任务的私有笔记不会自动导入。记忆写入和删除的调用方需提供审批器，尤其要复核无人值守的流程。
- 额外推理默认关闭，可能计费。客户端额度是按宿主提供的单价和上报用量估算。缺少完整用量可能停止任务并保留预留额。供应商发票和独立工具收费另算。
- 未包含独立用户画像、记忆自动归并与遗忘、跨轮次常驻工具、双实体设备长期保活、跨设备记忆同步或更多模型原生搜索。远端智能体自行管理人格。

## 本地候选验证 · 2026-12-14

- API 与 lint 通过。相对 `v0.6.0`，27 份基线的 4,785 条 JVM 声明全部保留，新增 162 条声明，包含类型、构造方法和成员。未改变已有公开签名。
- 437 项离线 JVM 测试和 1 项 Ollama 本机人格联调通过，65 项按环境跳过。36 项 API 36 模拟器测试通过。人格用例覆盖版本应用、跨模型复用、子智能体和派单角色、撤销、拒绝写入、重启后沿用旧版。
- 隔离本地 Maven 仓库验证 27 个库、两个 BOM 和 44 组类路径。12 个独立应用通过 Debug、Release 和 lint，含 6 个 R8 构建。独立人格应用只声明 `harness-core`，最低 API 24。
- Demo 的 R8 压缩包构建通过。在临时只读模拟器上从同签名的本地 0.6.0 覆盖到 `0.6.1-local-identity`，首次安装时间不变，两个版本均可启动。该测试不证明用户数据全部完成迁移。本地签名与已下载的 GitHub 0.6.0 包不同，不能据此断言线上安装能覆盖升级。
- 仅在临时副本中模拟切换稳定版本号、变更日志标题与安装坐标，版本校验通过。开发分支保留快照标记。未创建发布标签、推送或上传。未验证双真机长期运行。

## 补充接入验证 · 巡检示例

新增[独立巡检应用](../samples/published-consumer/inspection/README.md)，随源码交付。主流程已在 Central 0.6.0 验证，用户不必等新版才能接入。候选包另测计费与非敏感步骤的恢复边界，不增加库 API。以上 12 个应用的证据对应人格里程碑，此后新增的第 13 个巡检应用单独验证。正式发布时按完整消费工程重新检查。

## 历史候选检查清单

1. 本地证据见[路线图](../docs/zh/project/roadmap.md)。本地候选 `0.6.1-local-identity` 用于试装与隔离依赖解析，不能当作 Central 正式版。检查发布签名与已安装版本是否一致，不卸载覆盖用户数据。
2. 维护者决定对外发布后，将 `VERSION_NAME` 从 `0.6.1-SNAPSHOT` 改为 `0.6.1`，Demo `versionCode` 从 9 递增至 10。整理正式 CHANGELOG 章节，同步中英文 README、安装指南、两个 BOM 的示例、下载链接和源码版提示。
3. 在正式候选提交上运行 `python3 tools/validate_release.py v0.6.1`、API 与分层回归、`tools/check-published-consumer.sh 0.6.1`、`tools/build-docs.sh` 和 Release APK 构建。确认相同签名的升级路径及旧笔记导入。CI 的调试签名可能不同。
4. 按[发布流程](../docs/develop/releasing.md)核对主分支包含候选提交，再推送标签。标签会触发不可覆盖的 Maven Central 发布及 GitHub Release。完成后用 `tools/check-published-consumer.sh 0.6.1 central` 复核真实远程依赖，并验证 APK、文档链接及签名。
