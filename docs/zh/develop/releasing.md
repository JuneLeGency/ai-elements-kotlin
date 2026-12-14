# 发布

在 `main` 上推送 tag 触发 `.github/workflows/release.yml` 的 Release workflow：

1. 校验稳定版 `vX.Y.Z` tag、CHANGELOG 的准确最终版本标题、匹配的 `VERSION_NAME`、README 和安装页中一致且无未发布提示的 BOM 坐标，以及该提交属于 `main`。
2. 在同一提交上运行可复用 CI：API 检查、单元测试、lint、release/R8、独立 Maven 消费工程、完整文档网站，以及带参考服务的模拟器 E2E。
3. 使用 `publishAndReleaseToMavenCentral` 发布全部签名模块和 BOM，基于 [vanniktech/gradle-maven-publish-plugin](https://github.com/vanniktech/gradle-maven-publish-plugin)。
4. 以该版本 CHANGELOG 为说明创建 GitHub release，并附上 Demo APK。

## 每个仓库配置一次

- 在 [Central Portal](https://central.sonatype.com) 验证 `io.github.junelegency` namespace，创建 user token。
- 创建 GPG 签名密钥，将公钥发布到 key server。
- 添加仓库 secrets：`MAVEN_CENTRAL_USERNAME`、`MAVEN_CENTRAL_PASSWORD`（token）、`SIGNING_KEY`（ASCII-armoured 私钥）、`SIGNING_KEY_PASSWORD`。
- 文档网站：GitHub Pages 的 source 设为 GitHub Actions，仓库变量 `PAGES_ENABLED=true`；CI 在每次 push 到 main 后部署 `site/`。

## 每次发布

在创建公开标签前，先验证同一提交的主分支 CI。定向测试只能说明所选路径可用，必须单列跳过项、重跑及其原因。对涉及进程、授权和后台任务的版本，核对以下三项。

1. 在 Linux 和本地开发系统运行 Shell 测试。覆盖父进程等待子进程、超时、停止、读取中断、未排空管道与临时工作区。并发或进程竞态应在全新的进程或容器内重复验证。
2. 提前构建 APK，再启动干净的模拟器。用脚本模型启动仓库参考服务。由 CI 运行器预取固定的 Alpine 镜像，Android 端仍校验原 SHA-256。运行完整 Android 测试，必须包括独立调度与巡检应用，执行 `tools/check-android-test-results.py` 检查报告。确认授权开关开启、关闭和撤销时的行为。
3. 用正式版本号运行独立 Maven 消费工程和 R8，核对两个 BOM、实际解析的依赖和签名。同一提交的两项 CI 检查都通过后再推送标签。发布后从 Central 再跑消费工程，并对照 GitHub 附件和文档站。

```bash
# Set VERSION_NAME, the final changelog heading and the installation coordinates.
python3 tools/validate_release.py vX.Y.Z
git commit -am "Release X.Y.Z"
git push origin main
# Wait for CI on this exact commit. Only tag after both checks pass.
git tag vX.Y.Z
git push origin vX.Y.Z
# After publication, verify Central and start the next development snapshot.
tools/check-published-consumer.sh X.Y.Z central
```

从首个公开版本起保留稳定公开 API，包括 0.x。修改声明或接受 API diff 前阅读 [兼容性策略](api-compatibility.md)。

打 tag 前运行 `tools/check-published-consumer.sh`、`tools/build-docs.sh`、`./gradlew apiCheck` 及受影响的设备/live test。同步更新安装页 BOM 版本和 snapshot 提示、README、CHANGELOG、roadmap。确认已部署网站及 API symbol 页面可访问。Central namespace 验证、签名凭证、Pages 配置是维护者先决条件，发布到本地不能验证这些配置。

所有必需 job 成功前不进行远程发布。Demo APK 在 Central 发布之前构建，避免打包失败留下半完成的 release。Release 附件 APK 使用 CI 调试密钥签名。若出现签名冲突，请先备份应用数据。需要保留本地安装时，可用原签名密钥构建对应标签并覆盖升级。
