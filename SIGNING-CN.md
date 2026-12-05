# 正式签名配置说明

## GitHub Actions Secrets（唯一正式签名来源）

正式签名继续使用项目原有证书，以维持已安装红果 TV Next 的 Android TV 覆盖升级兼容性。仓库不再保存 JKS 或明文口令文件。

在 GitHub 仓库 Settings → Secrets and variables → Actions 中配置以下四项 Repository Secrets：

- `RELEASE_KEYSTORE_BASE64`：原正式签名 JKS 文件的 Base64 编码。
- `RELEASE_KEYSTORE_PASSWORD`：JKS keystore 密码。
- `RELEASE_KEY_ALIAS`：现有签名 key alias。
- `RELEASE_KEY_PASSWORD`：该 alias 的私钥密码。

不要把 Secret 值提交到仓库、日志、Artifact 或问题跟踪记录中。

## CI 注入与 Gradle 读取

Android CI 在 Gradle 编译步骤之前检查四项 Secret 均存在，然后仅在 GitHub Actions runner 中解码：

- 临时文件：`app/release.jks`
- 文件权限：仅 runner 用户可读写（`0600`）

执行 Release 打包的 Gradle 进程通过环境变量接收：

- `RELEASE_KEYSTORE_PATH=app/release.jks`
- `RELEASE_KEYSTORE_PASSWORD`
- `RELEASE_KEY_ALIAS`
- `RELEASE_KEY_PASSWORD`

`app/build.gradle.kts` 不读取根目录密钥文件或 properties 文件。CI 作业结束时通过 always cleanup 删除 `app/release.jks`。Pull Request 若没有 Secrets，仍可执行单测、Lint 与 Debug 构建，但不生成正式签名 APK；main 分支正式 Release 构建缺少任一 Secret 时必须失败。

## 固定证书校验

正式发布工作流会核对 APK 签名证书 SHA-256 指纹：

`ebf27c606826ad1ae5ac72a2ae31751b2769c2c0029b3ac4d1e748d3daa57a34`

该指纹用于确认仍是原签名身份。证书不匹配时拒绝发布，不能为了让构建通过而临时换成 Debug 签名或新密钥。

## 仓库文件策略与历史风险

- `*.jks`、`*.keystore`、`*.p12`、`*.pfx`、`signing-secrets.txt` 全部由 `.gitignore` 忽略。
- 根目录 `hongguoTV-next-release.jks` 与 `signing-secrets.txt` 已从当前分支删除。
- 从当前分支删除不等于从公开 Git commit 历史移除此前提交的 JKS 和口令。当前构建转为 Secrets 只避免今后继续提交密钥，不会让曾公开的副本自动失效。由于本项目需要沿用原证书支持老电视覆盖升级，密钥轮换不能未经迁移设计直接执行；应单独决定私有化仓库或重写历史等处置方式。
