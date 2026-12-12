# 项目进度

第三轮把按需组合写入项目首要定义。独立示例支持审批、收件箱、定向追问与恢复。实体平板发起的任务已通过模拟器中的 Demo 界面接续，原端重连后核对了完成和撤销状态。[跨端接续](../protocols/a2a.md)

第二轮本地验收覆盖 23 个库和 BOM 的分组与依赖。6 个独立消费工程通过 Debug、Release 和 Lint。模拟器与实体平板通过同一参考服务核对双端任务接续和撤销，双实体设备漫游仍待验证。

开发分支已加入[个人助理接入指南](../guides/personal-agent.md)和离线示例。完整目标与阶段验收见[实施计划](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/design/personal-agent-plan.md)。

当前库支持纯客户端和端侧 Agent 两种方式。聊天模型、协议实现、Compose UI、生成式界面和 harness 能力按模块分层。

首发准备已加入官方 API 基线、独立 Maven 消费工程、组件示例编译、站点检查和模拟器发布门禁。
已有本地验收记录不等同于 Maven Central 或网站已经发布；远程状态以实际 Release 和 Pages 结果为准。

仓库已经公开，中英文网站与真实组件截图已部署到 GitHub Pages。远程 CI 已通过 API、单元测试、lint、R8、独立 Maven 消费工程和模拟器 E2E。
0.4.0 已发布到 Maven Central 和 GitHub Release，包含 21 个库、BOM 及 Demo APK。正式工件已验签，四个独立消费工程均已从 Maven Central 构建通过。[查看发布](https://github.com/JuneLeGency/ai-elements-kotlin/releases/tag/v0.4.0)
Tag 门禁报告 75 项通过、10 项按设计退出；系统文件选择器用例首次偶发失败，同一提交的主线、本地单用例和完整重跑通过。
中文源码页面的截图路径已兼容 GitHub Markdown，README 的文档入口统一指向线上站点。
完整历史与逐工作流验证证据见[维护路线图（英文）](/ai-elements-kotlin/project/roadmap/)。
