## [0.1.48] - 2026-12-09 · Android TV 多级 APK 安装兼容

## [0.1.48] - 2026-12-09 · Android TV 多级 APK 安装兼容

- 安装入口升级为多级降级：ACTION_VIEW + content://、ACTION_INSTALL_PACKAGE + content://；仅 API 23 及以下在两级 content 入口失败后，复制到 externalCacheDir 并尝试 ACTION_VIEW / ACTION_INSTALL_PACKAGE + file://。
- 隐式入口均失败后尝试 PackageInstaller.Session；通过显式 BroadcastReceiver 处理 STATUS_PENDING_USER_ACTION、STATUS_SUCCESS 与失败状态，Android 12+ 使用 FLAG_MUTABLE PendingIntent，60 秒无回调触发人工导出兜底。
- Android 10+ 使用 MediaStore 导出到公共 Download；Android 6–9 请求传统存储写入权限后写入 Download，未授权或失败时使用 SAF 文件选择器；选择器不可用时复制到 externalCacheDir。所有导出复制再次校验长度与 SHA-256。
- Manifest 增加 ACTION_VIEW / ACTION_INSTALL_PACKAGE 的 APK queries、API 28 以下 WRITE_EXTERNAL_STORAGE 权限和安装会话回调 Receiver。逐级记录设备环境、协议、异常、耗时、会话状态和导出结果；设置页显示失败摘要与导出位置。
- 不按厂商品牌硬编码，不写系统属性或厂商私有目录；保留 GitHub HTTPS/重定向白名单、APK SHA-256、原正式签名证书及本地用户数据。
- 版本升至 `0.1.48` / `versionCode 49`。CI 需完成 SDK、App 单测、Lint、ABI/JNI、签名与 SHA-256 验证；TCL/东芝真实固件仍需实机验收。

## [0.1.47] - 2026-12-09 · MiniReel 空响应自动身份恢复与开心果对齐

- 对齐开心果 Android 的播放身份恢复规则：播放接口返回空 HTTP 2xx 响应或业务码 `110001` 时，刷新独立 MiniReel 匿名播放身份，并在当前播放路线重试一次；若仍失败，继续按现有有限路线顺序回退。
- 恢复只影响独立 MiniReel 播放身份；共享片库匿名身份继续保持隔离，`deviceResets=0` 不变，不因普通播放失败而重置；收藏、历史、播放进度、缓存和设置不受影响。
- 删除 TV 专用的“空响应不刷新 MiniReel”覆盖与反向测试，重新启用固定 openhongguo v1.0.8 中的身份刷新回归测试。
- 版本升至 `0.1.47` / `versionCode 48`。CI 检查 SDK Go/mobile-core、App 单测、Lint、ABI/JNI、APK 构建、正式签名证书和 SHA-256。
- 自动化通过不等于真实电视播放验收；仍需在目标电视检查空响应分集、首播、切集和连续播放。

## [0.1.46] - 2026-12-08 · openhongguo v1.0.8 HEVC DPB 修复

- Android Go/WASM SDK AAR 精确固定升级到自有 `openhongguo v1.0.8` peeled commit `1868fed07a6cbeb72fbef76d0730d89d7476ecde`；CI 先核对固定源码 commit，再应用开心果诊断补丁，运行 SDK/mobile-core Go 测试并构建新的 Android AAR。
- SDK v1.0.8 同步 HEVC VPS/decoded-picture-buffer（DPB）感知 level 归一化：同时考虑分辨率、帧率和 VPS 声明的 DPB 容量，避免 1080p 高参考帧视频被设置为低于 DPB 要求的 HEVC level。
- 保留 TV Next 专用策略：空 HTTP 200 不触发 MiniReel/共享匿名身份刷新；明确播放业务码 110001 才可刷新独立 MiniReel 身份。共享目录身份维持 `deviceResets=0`。
- 保留 Android 6 / API 23、Universal 三 ABI APK、Media3/CENC、遥控器焦点、最近接力手机优先、HTTPS OTA 重定向白名单、原正式签名证书和 SHA-256 校验。
- 版本升至 `0.1.46` / `versionCode 47`。正式 Release 由专用 workflow 下载同一次成功 Android CI Artifact，复验正式签名证书和 SHA-256 后创建；缺少 GitHub Actions signing Secrets 时必须失败，不得退回 Debug 签名。
- 自动化通过不等于真实电视验收；HEVC 实机解码、首播、切集、遥控器、OTA 下载/安装和长时间播放仍需在目标电视测试。

## v0.1.45 · openhongguo v1.0.7

- 固定升级到自有 `openhongguo v1.0.7`（commit `d4080728a1ee077ac776314e3a33b9d9b39b1146`），Android AAR 从该 commit 构建。
- 接入独立 MiniReel 播放身份与两小时缓存；TV Next 专用补丁继续禁止空 HTTP 200 刷新 MiniReel 身份，保留播放业务码 110001 刷新。
- 共享片库身份仍由 `deviceResets=0` 保护，不因普通播放错误自动 ResetDevice；保留本地收藏、历史、进度、设置及手动换身份失败回滚。
- 保留 Android 6 / API 23、Universal APK、Media3/CENC、遥控器、局域网接力和现有播放器管道回归测试。

# 红果 TV Next

> 当前开发版本：**v0.1.48**。设置页新增 Android TV 多级 APK 安装兼容：标准 content:// 安装入口、Android 6 专用 file:// 兜底、PackageInstaller.Session、公共 Download / SAF 导出及逐级诊断；GitHub 下载与 SHA-256 校验流程保持不变。

独立的新一代 Android TV 客户端。更新器优先使用 Android 平台 CA；只有平台无法验证证书链时才尝试经过 SHA-256 指纹固定的 ISRG Root X1，并保留 HTTPS 主机名验证、重定向白名单及 APK SHA-256 校验。正式签名继续使用原证书，JKS 仅在 Actions runner 临时存在。所有新版开发仅写入本仓库；旧版 [hongguoTV](https://github.com/xiaobei206/hongguoTV) 保持只读，手机/平板项目 [kaixinguo-android](https://github.com/xiaobei206/kaixinguo-android) 是核心架构参考。

## v0.1.45 OTA TLS 兼容与安全签名构建

- 更新器优先使用 Android 系统 CA；仅当平台无法验证证书链时，才尝试经过 SHA-256 指纹固定的 ISRG Root X1。未关闭证书链或 HTTPS 主机名验证。
- API、Release 页面、校验文件和 APK 下载采用手工 HTTPS 重定向，限制官方 GitHub 主机、443 端口和 authority；拒绝 HTTP 降级与未知主机。
- “更新与安装” DEBUG 开启时记录失败阶段、最终主机、Android API、异常类型链及 TLS/DNS/timeout 分类，不记录 URL 查询参数、签名或原始 URL。
- 正式签名迁移至 GitHub Actions Secrets；runner 临时生成 app/release.jks，Gradle 仅读取环境变量，作业结束删除临时 JKS。
- 保留原正式签名证书指纹，确保 Android 6 / API 23 老电视已安装版本继续可覆盖升级。
- 保留 v0.1.44 的最近成功接力手机优先、NSD 回退和首个有效回执即停止行为。
- APK 继续执行 Release SHA-256 校验；CI 通过仍需东芝电视实机 OTA 验收。

## v0.1.41 诊断页遥控器交互修复

- 移除 Material 3 按钮/开关外部重复的 `.focusable()` 焦点节点，避免焦点落在装饰节点而非实际操作上。
- 诊断页操作按钮、日志筛选和 DEBUG 分类卡片统一采用单一 D-pad 焦点目标；焦点以高对比金色背景/描边、阴影和轻微放大显示。
- 进入页面自动聚焦第一类 DEBUG；方向键可在分类、筛选和操作区之间导航。
- 日志面板获得焦点时显示金色边框，可用遥控器上下键滚动；确认/取消弹窗操作也沿用可见焦点控件。
- 保留诊断采集、日志脱敏、复制/发送、安装专项检测及其他既有功能。

## v0.1.40 诊断中心与电视菜单适配

- 新增三类独立 DEBUG 开关，全部默认关闭；关闭时不进行额外采集、轮询或磁盘写入。
- 三类日志分别保存在有界文件中，最多保留当前文件和一个轮转文件；统一日志框按时间合并，支持分类筛选。
- 复制和手机推送只打包当前开启分类，并附带设备、窗口尺寸、密度及手动安装权限检测快照；敏感请求参数脱敏。
- 更新/安装日志记录进入后台、返回时版本变化和系统确认的包替换事件；不会声称能够读取厂商文件管理器内部日志。
- 播放 DEBUG 开启时采集播放/网络/解码事件；全部关闭时停止额外采样。播放器实时统计仅在用户主动打开时启用采样。
- 更新安装专项检测读取本应用未知来源安装授权、授权设置入口、安装请求处理程序和可见的用户限制。
- 主页左侧菜单改为可滚动导航列表，保持固定按钮高度并在遥控器焦点移动时自动滚动，避免紧凑逻辑高度下底部菜单被压缩。
- 保留 v0.1.39 及之前的身份手动更换、手机诊断推送、播放实验室、收藏/历史/进度和设置。

## v0.1.38 SDK 更新

- 正式构建固定使用自有 openhongguo v1.0.5（commit `d8b8fcf706bcf711c43d6b29d4556096ca8f6e28`），并保留 TV 空 HTTP 2xx 响应不自动轮换的专用策略。
- 诊断页新增“更换匿名设备”；只手动更换本电视 SDK 身份，失败时恢复旧档案，不清除收藏、历史、播放进度与设置。

## v0.1.37 SDK 更新

- 构建及正式发布固定使用自有 `openhongguo v1.0.5`，处理播放接口返回 HTTP 200 + 业务码 110001 时的匿名身份轮换。
- CI 保留 TV 的专用策略：空响应不自动轮换；只对 110001 的播放业务错误按现有上限换身份并重试。
- TV SDK 补丁在本地 AAR 构建前执行，并对 SDK/mobile core、App 单测、Lint、ABI、签名及 SHA-256 做验证。
- 自动化通过不等同于电视实机播放成功；旧电视的编解码器支持、切集响应和连续播放仍需验证。

## 系统兼容目标

- 使用一个 Universal APK，不拆分 Legacy / Standard 两套业务代码。
- 统一安装最低版本为 Android 6.0（API 23），当前版本将 minSdk 设为 23。
- 启用 Core Library Desugaring，让睡眠定时器和诊断时间戳使用的 java.time.Instant 可在 API 23 上运行。
- API 23-27 使用 BitmapFactory 有界解码；ByteDance CDN 封面优先请求 JPEG 派生地址并保留原始签名 URL 回退，使用同目录 File.renameTo 原子保存历史/收藏，NSD 发现集合不依赖 API 24 KeySetView。
- Android CI 检查最终 APK Manifest，硬性要求 sdkVersion 为 23；依赖或 Manifest 合并若抬高最低系统版本，构建将失败。
- API 23 代表安装与基础运行兼容，不代表老电视硬件一定支持所有 DRM、编码格式、清晰度或硬件解码能力；这些仍需实机验证。

## 当前实现

- Kotlin + Jetpack Compose 的电视端主流程：推荐、排行榜、新剧上线、搜索、收藏、历史、详情、选集、播放器、设备接力、诊断和设置入口。
- 迁移开心果的 AppModel、Catalog、Card、Feed、收藏/历史持久化、会话状态、播放状态机、CoverStore、Media3 ExoPlayer、流注册与 CENC 解密、播放诊断。
- 迁移旧 TV 的 TCP/NSD 投屏接力服务及发往开心果手机端的诊断客户端；接力协议保持版本 1，独立协议编解码器有单元测试。设备接力开关持久保存，默认开启，关闭后不广播 NSD 并拒收接力任务。
- 页面首批数据先呈现，Feed 独立分页；接近末尾续载，补载目标约两屏；播放开始时取消 Feed 请求与待处理封面下载。
- 播放实验室提供「兼容省心 / 均衡流畅 / 旗舰内存加速」三档、自动 RAM 预算 / 手动上限、预热 1–3 集、立即或结束前预取；媒体正文仅进入 RAM，不建立视频正文磁盘缓存。
- 独立 applicationId：`com.xiaobei206.hongguotvnext`，用于与旧版本并行安装。

## 当前验证状态

当前开发版本为 v0.1.48；正式构建与发布状态以最新 GitHub Actions 和 Release 为准。系统启动页使用从原始 tv_icon_launcher.webp 生成的 tv_splash_icon.png：保留原图完整画布与果子位置，只将边缘连通的近黑色背景变透明，不缩放、不裁边、不重画。原始应用启动器图标和主页 LOGO 不变。Gradle 会在 preBuild 前生成该资源；需要 Python 3 和 Pillow（安装命令：python3 -m pip install Pillow）。启动效果仍需在目标模拟器/电视确认。

v0.1.3 的播放空响应修复已通过 Android CI 并正式发布；SDK 空响应回退的目标电视实播仍需在设备上验证。不能把 CI 构建成功等同于特定电视的硬件解码或播放成功。

v0.1.3 已正式发布：[GitHub Release 下载页](https://github.com/xiaobei206/hongguoTV-next/releases/tag/v0.1.3)。该版本的单元测试、Android Lint、Debug 构建、Universal APK 三种 ABI 检查、正式签名 APK 构建和签名证书/SHA-256 校验均已通过。电视遥控器和实际播放仍需在目标电视上验收。

v0.1.4 最终发布标记提交：`release: prepare v0.1.4 final`。正式 Release 仅由该提交对应的成功 Android CI 自动发布；发布工作流还会校验标记提交和 main 最新提交一致。

v0.1.0 的正式签名 APK SHA-256：`11145b0b612765dfaef40b57e191d54a63423071058c8a393c6b43e22b3c9dbb`。签名证书指纹：`ebf27c606826ad1ae5ac72a2ae31751b2769c2c0029b3ac4d1e748d3daa57a34`。

尚未声称已完成 x86_64 模拟器安装、ARM 电视实机播放、遥控器长时间焦点验证、真实手机接力或特定电视硬件解码测试；这些仍需设备验证。

## 构建

需先编译固定版本的自维护 SDK。CI 按相同顺序执行；APK 打包不允许不带该 AAR。构建前需配置 Python 3 与 Pillow，Gradle 会自动生成启动页透明图标（不修改原始启动器图）。

```bash
mkdir -p .build
git clone https://github.com/xiaobei206/openhongguo .build/openhongguo
git -C .build/openhongguo checkout v1.0.4
python3 scripts/patch-openhongguo.py .build/openhongguo
(cd .build/openhongguo && go test ./...)
(cd .build/openhongguo/bindings/mobile/core && go test ./...)
go install golang.org/x/mobile/cmd/gomobile@v0.0.0-20261011034528-197770444867
export PATH="$(go env GOPATH)/bin:$PATH"
gomobile init
(cd .build/openhongguo/bindings/mobile && ./build.sh android)
./gradlew testDebugUnitTest lintDebug assembleDebug \
  -PpatchedOpenhongguoAar="$PWD/.build/openhongguo/bindings/mobile/android/build/outputs/aar/openhongguo-release.aar"
```

Windows 用户可在已配置相同 Go/NDK 环境的 WSL 中执行 SDK 构建；CI 使用相同脚本和 AAR 注入参数。

CI 将单元测试、Android Lint、Debug 构建分成独立步骤，并使用 Gradle 缓存；Debug APK 使用 Android Debug 测试证书，通过 Workflow Artifact 提供下载。测试签名 APK 不等于正式发布签名，也不保证能够覆盖安装未来正式签名版本。

正式 Release 从 GitHub Actions Secrets 读取 RELEASE_KEYSTORE_BASE64、RELEASE_KEYSTORE_PASSWORD、RELEASE_KEY_ALIAS、RELEASE_KEY_PASSWORD。CI 在 runner 中临时解码到 app/release.jks；Gradle 读取 RELEASE_KEYSTORE_PATH、RELEASE_KEYSTORE_PASSWORD、RELEASE_KEY_ALIAS、RELEASE_KEY_PASSWORD 环境变量。作业结束后清除临时 JKS。

## 播放 SDK 来源

- 固定源码：`xiaobei206/openhongguo@c38e6e063173845b3f65f8f294981a38d41321ba`。
- `scripts/patch-openhongguo.py` 用于暴露不含敏感参数的 HTTP 状态、响应长度与接口路径，并保留当前 SDK 的播放回退逻辑。
- CI 先运行 SDK 与 mobile core 的 Go 测试，再编译本地 AAR；不会把官方 Maven AAR 用作正式打包输入。

## ABI

Gradle 配置了 ABI 拆分与 Universal APK。当前 CI 实际输出为一个 Universal Debug APK，而不是三个独立 ABI 子目录 APK；因此 CI 会直接检查 Universal APK 内容，要求 `x86_64`、`arm64-v8a`、`armeabi-v7a` 均含本地库，并逐一确认 `openhongguo` 的 `libgojni.so` 存在。最终兼容性仍以 APK 内容和模拟器/真机安装结果为准。

## GitHub Actions Secrets 签名

正式签名不再把 JKS 或口令文件保存在仓库。GitHub Actions 必须配置以下四项 Repository Secrets：

- `RELEASE_KEYSTORE_BASE64`：原正式签名 JKS 的 Base64。
- `RELEASE_KEYSTORE_PASSWORD`：JKS 密码。
- `RELEASE_KEY_ALIAS`：原签名别名。
- `RELEASE_KEY_PASSWORD`：别名对应的私钥密码。

CI 在 runner 中将 JKS 临时解码到 `app/release.jks`，Gradle 仅从 `RELEASE_KEYSTORE_PATH`、`RELEASE_KEYSTORE_PASSWORD`、`RELEASE_KEY_ALIAS`、`RELEASE_KEY_PASSWORD` 环境变量配置签名；作业结束后通过 always cleanup 删除临时 JKS。根目录不再需要 `hongguoTV-next-release.jks` 或 `signing-secrets.txt`。

正式 Release 继续校验固定证书指纹 `ebf27c606826ad1ae5ac72a2ae31751b2769c2c0029b3ac4d1e748d3daa57a34`，以保持既有安装的覆盖升级身份。

`.gitignore` 忽略所有 `*.jks` 和 `signing-secrets.txt`。从当前分支删除文件不等同于清除 Git 历史中此前公开的副本；历史泄露风险需单独评估。

## 官方参考

- [Compose for TV](https://developer.android.com/training/tv/playback/compose)
- [TV 滚动列表与焦点行为](https://developer.android.com/training/tv/playback/compose/lists)
- [Media3 播放器与 MediaSessionService](https://developer.android.com/media/implement/playback-app)

## 项目文档

- [累计开发日志](DEVELOPMENT-LOG-CN.md)
- [版本变更](CHANGELOG.md)
- [交接索引](HANDOFF-CN.md)
- [签名说明](SIGNING-CN.md)


v0.1.5 重点修复封面：对照旧 TV 的实际封面加载代码，恢复 byteimg/fqnovelpic 的 JPEG URL 转换与原图后备、增加 User-Agent 和重定向处理，并把封面失败原因纳入应用诊断。新增 URL 回退单元测试。CI 和正式 Release 完成后再更新此处的实际结果。
