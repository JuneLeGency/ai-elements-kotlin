# 项目进度

0.5.0 包含[后台自测和定时任务引导](../develop/demo-app.md#try-background-work)。发布流程将独立调度消费工程纳入设备测试。

[后台运行检查](../getting-started/installation.md#background-guide)支持按机型引导、从设置返回刷新和本机自测。小米 17 Pro Max（HyperOS 4）、小米 12 Pro、平板 6S Pro（HyperOS 3）已核对自启动、应用用电及系统设置入口的解析结果。不同厂商的实际通知和进程恢复仍需逐机验证。

[定时任务独立 BOM](../getting-started/installation.md#background-work) 覆盖普通调度库及两个可选 Agent 调度库。独立示例只解析到本项目的 `ai-elements-scheduler`。API 35 模拟器通过单次、加急、周期去重和取消测试。原进程退出后，系统约 53 秒后在新进程中启动三个延时 30 秒的任务。不同设备的省电策略和实际延迟需分别验证。

组件样式沿用按需接入的分层约定。应用可以[切换整页风格或单独调整某个组件](../guides/element-styles.md)。[前端交互对照表](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/design/ai-elements-frontend-parity.md)逐项核对 21 种模式。0.5.0 新增[任务队列和执行轨迹](../components/agent-structure.md#agent-work-queue)以及[代码审阅示例](../components/content.md#code-review)。

在专用 API 35 模拟器上，68 个场景分别切换四种风格与明暗主题，共检查 544 组布局。另行验证草稿、审批、筛选、重建、大字号和 TalkBack 焦点。布局检查不替代逐项交互测试。[设计参考与验收范围](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/design/material-element-styles.md)

[接入指南](../getting-started/choose.md)区分聊天界面、应用内 Agent 和个人助理。0.5.0 已覆盖这三种接入方式和独立调度。中英文站点构建时检查语言菜单、站点地图、搜索索引和页面资源。

小米 17 Pro Max（API 37）上使用隔离包验证了独立离线示例、18 项任务与自动化用例、两项 A2A 用例，以及 PDF 翻页和失败重试。A2A 使用本地参考服务和脚本模型，在一部手机上核对任务上下文、审批、完成状态和重复接续。API 35 模拟器上还复现了 PDF 加载后的跨线程重组异常。组件测试改用 v2 测试调度器，验证两页图片实际显示，并校验损坏缓存后的重新加载。详见[测试方法](../develop/testing.md)和[站点部署记录](https://github.com/JuneLeGency/ai-elements-kotlin/actions/workflows/ci.yml)。

第三轮把按需组合写入项目首要定义。独立示例支持审批、收件箱、定向追问与恢复。实体平板发起的任务已通过模拟器中的 Demo 界面接续，原端重连后核对了完成和撤销状态。[跨端接续](../protocols/a2a.md)

第二轮本地验收覆盖 23 个库和 BOM 的分组与依赖。6 个独立消费工程通过 Debug、Release 和 Lint。模拟器与实体平板通过同一参考服务核对双端任务接续和撤销，双实体设备漫游仍待验证。

0.5.0 包含[个人助理接入指南](../guides/personal-agent.md)和离线示例。完整目标与阶段验收见[实施计划](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/design/personal-agent-plan.md)。

聊天模型、协议实现、Compose UI、生成式界面和 harness 能力按模块分层。

首发准备已加入官方 API 基线、独立 Maven 消费工程、组件示例编译、站点检查和模拟器发布门禁。
已有本地验收记录不等同于 Maven Central 或网站已经发布；远程状态以实际 Release 和 Pages 结果为准。

仓库已经公开，中英文网站与真实组件截图已部署到 GitHub Pages。远程 CI 已通过 API、单元测试、lint、R8、独立 Maven 消费工程和模拟器 E2E。
0.4.0 已发布到 Maven Central 和 GitHub Release，包含 21 个库、BOM 及 Demo APK。正式工件已验签，四个独立消费工程均已从 Maven Central 构建通过。[查看发布](https://github.com/JuneLeGency/ai-elements-kotlin/releases/tag/v0.4.0)
Tag 门禁报告 75 项通过、10 项按设计退出；系统文件选择器用例首次偶发失败，同一提交的主线、本地单用例和完整重跑通过。
中文源码页面的截图路径已兼容 GitHub Markdown，README 的文档入口统一指向线上站点。
完整历史与逐工作流验证证据见[维护路线图（英文）](/ai-elements-kotlin/project/roadmap/)。
