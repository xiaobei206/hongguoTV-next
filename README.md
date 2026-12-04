## v0.1.43 · openhongguo v1.0.7

- 固定升级到自有 `openhongguo v1.0.7`（commit `d4080728a1ee077ac776314e3a33b9d9b39b1146`），Android AAR 从该 commit 构建。
- 接入独立 MiniReel 播放身份与两小时缓存；TV Next 专用补丁继续禁止空 HTTP 200 刷新 MiniReel 身份，保留播放业务码 110001 刷新。
- 共享片库身份仍由 `deviceResets=0` 保护，不因普通播放错误自动 ResetDevice；保留本地收藏、历史、进度、设置及手动换身份失败回滚。
- 保留 Android 6 / API 23、Universal APK、Media3/CENC、遥控器、局域网接力和现有播放器管道回归测试。

# 红果 TV Next

> 当前开发版本：**v0.1.43**。设置页新增手动检查 GitHub 正式更新、SHA-256 校验下载与系统安装器确认；无后台自动更新。修复诊断页遥控器焦点导航和高亮；分类卡片、筛选、操作按钮使用统一的 TV 焦点样式，日志区域支持方向键滚动。新增按需 DEBUG 诊断中心：应用/SDK/数据、播放、更新/安装三类独立开关，分类独立限额存储、统一时间线查看、复制和手机推送；全部关闭时不进行额外日志采集或播放采样。主页导航适配紧凑逻辑高度，菜单不再挤压或丢失。

独立的新一代 Android TV 客户端。所有新版开发仅写入本仓库；旧版 [hongguoTV](https://github.com/xiaobei206/hongguoTV) 保持只读，手机/平板项目 [kaixinguo-android](https://github.com/xiaobei206/kaixinguo-android) 是核心架构参考。

## v0.1.43 设置页手动更新

- 设置页增加“检查应用更新”，手动查询 GitHub 最新正式 Release；当前版本已是最新时明确提示。
- 发现新版本后可下载 Universal 正式签名 APK，并按同一 Release 的 SHA-256 清单校验；校验不匹配会删除临时文件并拒绝安装。
- 下载完成后使用 FileProvider 交给 Android 系统安装器，用户确认后才会安装；未知来源授权不足时引导打开本应用的系统授权设置。
- 不执行后台定时检查、自动下载或静默安装；更新检查、下载和安装均由用户从设置页发起。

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

当前开发版本为 v0.1.43；正式构建与发布状态以最新 GitHub Actions 和 Release 为准。系统启动页使用从原始 tv_icon_launcher.webp 生成的 tv_splash_icon.png：保留原图完整画布与果子位置，只将边缘连通的近黑色背景变透明，不缩放、不裁边、不重画。原始应用启动器图标和主页 LOGO 不变。Gradle 会在 preBuild 前生成该资源；需要 Python 3 和 Pillow（安装命令：python3 -m pip install Pillow）。启动效果仍需在目标模拟器/电视确认。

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

若在 GitHub Actions Secrets 配齐四项正式签名 Secret，CI 还会从仓库根目录安全还原独立发布 JKS，构建并验证正式签名 Release APK，输出证书指纹与 SHA-256，并在结束后删除临时密钥文件。四项全部未配置时只生成测试签名版本；只配置其中一部分会明确失败。

## 播放 SDK 来源

- 固定源码：`xiaobei206/openhongguo@c38e6e063173845b3f65f8f294981a38d41321ba`。
- `scripts/patch-openhongguo.py` 用于暴露不含敏感参数的 HTTP 状态、响应长度与接口路径，并保留当前 SDK 的播放回退逻辑。
- CI 先运行 SDK 与 mobile core 的 Go 测试，再编译本地 AAR；不会把官方 Maven AAR 用作正式打包输入。

## ABI

Gradle 配置了 ABI 拆分与 Universal APK。当前 CI 实际输出为一个 Universal Debug APK，而不是三个独立 ABI 子目录 APK；因此 CI 会直接检查 Universal APK 内容，要求 `x86_64`、`arm64-v8a`、`armeabi-v7a` 均含本地库，并逐一确认 `openhongguo` 的 `libgojni.so` 存在。最终兼容性仍以 APK 内容和模拟器/真机安装结果为准。

## 根目录签名

正式发布时把独立密钥放在**仓库根目录**：

- `hongguoTV-next-release.jks`
- `signing-secrets.txt`

属性文件内容格式：

```properties
ANDROID_KEYSTORE_PASSWORD=
ANDROID_KEY_ALIAS=
ANDROID_KEY_PASSWORD=
```

本自用项目已按要求将 `hongguoTV-next-release.jks` 与 `signing-secrets.txt` 实际放在仓库根目录，CI 直接读取这两份文件生成正式签名 APK。其他本地密钥文件仍由 `.gitignore` 忽略；构建 Artifact 只包含 APK、SHA-256 与证书信息，不包含密钥文件本身。

根目录签名文件已实际存在，日常 CI 无需额外配置 Actions Secrets。若以后想改用 Secrets 签名，Workflow 仍保留 `ANDROID_KEYSTORE_BASE64`、`ANDROID_KEYSTORE_PASSWORD`、`ANDROID_KEY_ALIAS`、`ANDROID_KEY_PASSWORD` 的备用读取逻辑。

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
