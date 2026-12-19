### 2026-12-19 · v0.1.76 播放期间防屏保候选

- 版本目标：`0.1.76` / `versionCode 78`，基于正式发布的 v0.1.75；保留 `minSdk 23`、Universal 三 ABI、正式签名身份和既有接力协议。
- 播放器存在播放意图（解析/缓冲/播放）且应用未离开前台时设置窗口级 `FLAG_KEEP_SCREEN_ON`，并同步设置 `PlayerView.keepScreenOn`。状态短暂变为非播放意图时延迟 2 秒释放，覆盖自动切集和缓冲的短暂空隙。
- 手动暂停、失败、离开播放器或视图销毁后释放常亮标记；新增前台/后台播放策略的单元测试。
- 门禁：必须确认 Android CI 与正式签名/SHA-256 门禁全绿、正式 Release 页面确实发布。实机验收：小米电视自动连续播放超过 10 分钟不触发屏保时钟；手动暂停超过 5 分钟系统仍允许屏保；Android 6 安装器也应做回归。

---

### 2026-12-19 · v0.1.75 Android 6 安装器与常驻手动导出已正式发布

- 版本：`0.1.75` / `versionCode 77`；保留 `minSdk 23`、三 ABI、正式签名身份与 GitHub 更新 HTTPS/SHA-256 校验。
- API 23 由 `installSchemeOrderForSdk()` 统一优先 `file → content → session`；API 24+ 为 `content → session`。旧的 `shouldUseLegacyFileUriFallback()` 方法签名不变；不按品牌硬编码。
- 手动导出按钮只依赖 `localApk != null`，因此已校验新版 APK 留在本机时，即使小米安装器对 `content://` 静默接收，也仍可从设置导出。API 23–28 文案明确优先公共 Download，再退到系统文件选择器。
- 更新后清理已安装/过期 APK 对应的 external-cache 更新副本；每次复制新的 file-URI 安装包或备用导出包后，移除目录中其余旧 `.apk` / `.copying` 文件。
- 新增安装 URI 顺序单测。完成发布后，应在 Xiaomi E55A Android 6.0.1 验证 file URI 是否拉起安装确认，以及 SHA-256 校验通过的安装包能否持续从设置导出；TCL Android 6 做回归，API 24+ 检查仍走 content URI。
- 发版门禁：必须以提交信息 `release: prepare v0.1.75 final` 对应的 Android CI 全绿、正式签名 APK/证书指纹/SHA-256 验证与 Publish formal release 成功为准。

---

### 2026-12-19 · v0.1.74 P1 RAM 预算恢复与诊断修复候选

- 版本目标：`0.1.74` / `versionCode 76`，基于已正式发布的 v0.1.73；不得改写或覆盖 v0.1.73 tag/Release/APK。
- P1：移除 `PlaybackMediaCache.cachedEffectiveBudgetBytes` 跨调用缓存。预算在需要新建 chunk 或累计写入达到 1 MiB 时计算，避免瞬时内存压力让 RAM cache 永久停在 0；`ramTargetLimitMiB <= 0` 直接返回。
- 推荐页副标题改为“每次启动在线获取 · 仅存内存”。
- `MainActivity.onCreate()` 在读取渲染偏好与视频校准后立即同步 `tvApp.video.surfaceKind`；校准和 SurfaceView/TextureView 模式修改时也同步，避免接力冷启动的首条格式/解码日志报告错误表面类型。
- 发版只在本版 Android CI、正式签名 APK、固定证书指纹、SHA-256 校验均通过后进行；以 `release: prepare v0.1.74 final` marker 触发正式发布工作流。小米 E55A Android 6.0.1 仍需实机验证内存压力恢复、首帧/画幅和持续切集。

---

### 2026-12-19 · v0.1.73 已正式发布：Xiaomi E55A 画幅、RAM 与 CENC 热路径

- 正式发布版本：`0.1.73` / `versionCode 75`，Release 已生成，保留 `minSdk 23`、Universal 三 ABI、默认 1080P、单 ExoPlayer 方案 A 与现有接力协议。
- 默认 100% 视频画幅自动使用 SurfaceView；可持久化切换 TextureView，以及自动/9:16/16:9 比例。视频校准不为默认值时普通设备自动退回 TextureView；目标 Huawei NYHS-360A 保留定向例外。
- 封面和首页缓存改为纯 RAM，启动时后台清理旧 `covers/` 与 `home.json*`；播放历史的三秒心跳只标脏，暂停/切集/退出时持久化。收藏、会话和设置仍保留同步文件写入。
- CENC 使用每线程 8 KiB scratch 按块原地解密；RAM chunk 以连续区间 O(1) 表示常规读取，出现空洞才升级 BitSet；StreamRegistry 限制最近 5 个流并对旧布局释放增加代次检查。
- 播放实验室露出 `prewarmEnabled` 总开关且默认开启；关闭后刷新调度会取消后台资源解析和正文预取。
- 验收需在 Xiaomi MiTV4-ANSM0 / xmen Android 6.0.1 实机查看竖屏画幅、掉帧、RAM hit/prefetched 与 2 小时历史写盘；Huawei NYHS-360A/TCL 机型的硬解、TextureView 兼容及切集需另行实测。

---

### 2026-12-19 · v0.1.72 诊断中心与双向接力修复候选

- 版本目标：0.1.72 / versionCode 74，最终 marker 为 release: prepare v0.1.72 final。
- 诊断中心拆分为 APP_DATA / PLAYBACK / HANDOFF / UPDATE_INSTALL 四类，增加精简/详尽模式和遥控器预设；报告统一使用 BEIXIAOGUO_DIAG_V1 标识并按每类限制日志条数。
- 播放取证覆盖 Media3 Format、色彩空间/位深、解码器初始化与复用、首帧、音频欠载和 CodecException；高频分片传输只在详尽模式记录。
- 接力回执加固协议版本、类型、transferId、设备身份及 playing 状态校验；mDNS TXT 键名兼容大小写差异；保留 Android 6 / API 23 和现有正式签名身份。
- 本次发布是否完成以当前提交的 Android CI、正式签名 APK / SHA-256 证据和 Publish formal release workflow 为准。华为 NYHS-360A 硬解表现、TCL Android 6 接力和真实手机↔电视双向接力仍需要对应实机验证。

---

### 2026-12-08 · v0.1.46 / openhongguo v1.0.8 正式发布 marker 已提交

- 版本：`0.1.46` / `versionCode 47`；SDK 精确固定到 `openhongguo v1.0.8` peeled commit `1868fed07a6cbeb72fbef76d0730d89d7476ecde`；Gradle IDE fallback 也更新到 1.0.8，但安装包构建仍强制使用自维护 AAR。
- 保留签名系统：四项 GitHub Actions Secrets 临时解码签名；要求正式 APK 与项目固定证书 SHA-256 一致。Secrets 不完整/无法解锁必须阻止 Release，不可 Debug 签名伪装正式包。
- Android CI：检出 SDK 固定 commit、运行 Go/mobile-core tests、构建 AAR、Kotlin 单测、Lint、Debug APK、三 ABI/JNI 检查与签名预检；正式签名 APK/Artifact 仅在固定签名密钥有效时生成。
- 发布 workflow `.github/workflows/publish-v0.1.46.yml` 只在最终 marker 提交对应的 Android CI 成功且仍为 main 最新提交时，下载同一次 artifact、校验证书/SHA-256 并创建正式 Release。
- SDK 修复要点为 HEVC VPS DPB-aware level normalizer；TV Next 维持 `deviceResets=0` 和空 HTTP 200 不自动更换 MiniReel 身份的边界。
- 目标电视 HEVC 播放、硬件解码、首播/切集、OTA/安装和持续运行仍待实机验收。

---

# 红果 TV Next 当前交接状态

### 2026-12-05 · v0.1.45 候选（Actions Secrets 签名与 OTA TLS 兼容）

- 版本：0.1.45 / versionCode 46；沿用正式发布证书指纹 `ebf27c606826ad1ae5ac72a2ae31751b2769c2c0029b3ac4d1e748d3daa57a34`，不改变既有安装签名身份。
- 正式签名不再读取仓库根目录 JKS/properties；GitHub Actions 从 RELEASE_KEYSTORE_BASE64、RELEASE_KEYSTORE_PASSWORD、RELEASE_KEY_ALIAS、RELEASE_KEY_PASSWORD 四项 Secrets 解码到 runner 临时路径 `app/release.jks`。Gradle 从 RELEASE_KEYSTORE_PATH 等环境变量读取，作业 always cleanup 删除临时 JKS。
- 删除根目录 `hongguoTV-next-release.jks` 与 `signing-secrets.txt`；`.gitignore` 忽略所有 `*.jks` 和 `signing-secrets.txt`。历史提交此前公开的文件不会因当前分支删除而消失，安全事件仍需单独评估。
- 更新器由 HttpURLConnection 自动重定向改为手工 HTTPS 重定向，限制 GitHub API、github.com、release-assets.githubusercontent.com、objects.githubusercontent.com，限制 443 和无 URL userinfo；下载仍执行 official Release SHA-256。
- TLS 信任先走 Android 系统 CA，失败时才尝试经过运行时 SHA-256 指纹校验的 ISRG Root X1；client certificate trust 不扩展、hostname verification 保留、不忽略 SSL 错误。
- 更新 DEBUG 开启时记录 API/checksum/APK 等阶段、最终主机、Android API、异常类型链与 TLS/DNS/timeout 分类，不记录 query/signature URL。
- 新增 UpdateTls trust manager 与 GitHub redirect policy tests；CI 同时核验 PEM 的公开根证书 SHA-256 指纹。
- 发布门禁：当前 main 对应 CI 全绿、正式 APK 签名证书指纹一致、APK SHA-256 通过，publisher 将 tag 固定到实际 CI 源 commit 后再创建 Release。实机下载与安装仍需目标电视验收。
- 本版不升级 openhongguo SDK，不更改 Android minSdk 23、applicationId、用户本地数据或播放状态机。


### 2026-12-05 · v0.1.44（接力手机优先与网络 DEBUG 增强；本版已从旧候选推进）

- 版本目标：0.1.44 / versionCode 45；SDK 仍固定自有 openhongguo v1.0.7 commit d4080728a1ee077ac776314e3a33b9d9b39b1146。
- TV 成功接受手机接力后，保存远端手机 IP/时间；DEBUG 发送继续扫描全体开心果接收端，历史 IP 匹配者优先，其余发现结果作为回退。
- 手动扫描使用有界 6.5 秒 NSD 浏览与地址解析等待，临时持有并释放多播锁；发送首个有效回执后停止，避免一份诊断报告被广播式发送给多个接收端。
- 诊断增加 NSD/TCP 各阶段、扫描结果、当前网络/DNS 及最近接力目标；SDK 传输错误记录 host/path（不含 query）、尝试和耗时、错误类型链、DNS/timeout/op，禁止记录原始 URL 查询参数与凭据。
- TvApplication.kt 已将共享 SDK 客户端 deviceResets 设为 0，与 TV Next 的身份隔离规则一致；独立 MiniReel 播放身份仍由 SDK 专用路由逻辑处理，手动身份更换功能不变。
- 开心果接收诊断维持默认关闭，必须用户开启且手机 App 前台才提供服务。没有更改默认值，不做后台扫描。
- 更新检查增加官方页面备用路径：API 请求发生 IOException（包括域名解析失败）时，跟随 github.com 官方 releases/latest 重定向；严格校验 HTTPS、github.com、项目仓库路径和正式版本 tag。下载仍使用已验证的官方 Release asset URL 与 SHA-256，不使用未知站点。AppUpdateManagerTest 覆盖有效/非法重定向路径。
- 新增 PhoneDiagnosticClientTest 与 SDK transport diagnostics 测试；本候选还必须通过当前 main 对应 Android CI、正式签名证书/SHA-256 发布门禁，并在 TV+手机实测。当前尚未宣称 CI、Release 或实机验收成功。

### 2026-12-04 · v0.1.43 / openhongguo v1.0.7（正式 Release 已发布）

- 正式版本目标 `0.1.43` / `versionCode 44`；SDK 固定自有 Core `v1.0.7` commit `d4080728a1ee077ac776314e3a33b9d9b39b1146`。
- TV Next 专用 MiniReel 策略：空 HTTP 200 不刷新独立播放身份；明确播放业务码 110001 仍刷新独立 MiniReel 身份。共享片库身份保持 `deviceResets=0`；不自动 ResetDevice，不触碰 IndexedDB 收藏/历史/播放进度。
- 保留 TV Next VLC pipe 竞态压力测试；修正 Python patch 生成 Go 测试字符串时的反引号转义。
- Android CI Run [#47369638253](https://github.com/xiaobei206/hongguoTV-next/actions/runs/47369638253) 全部通过：Go Core/AAR、Kotlin 单测、Android Lint、测试 APK、x86_64/arm64-v8a/armeabi-v7a 与 libgojni、minSdk API 23、正式签名 APK、证书 SHA-256 指纹及 APK SHA-256。
- 正式签名证书仍为项目固定指纹 `ebf27c606826ad1ae5ac72a2ae31751b2769c2c0029b3ac4d1e748d3daa57a34`；正式 APK 与 SHA 清单已上传到该成功 CI 的 `hongguoTV-next-v0.1.43-formal-release` Artifact。
- Android CI Run [#47372433603](https://github.com/xiaobei206/hongguoTV-next/actions/runs/47372433603) 全绿；正式发布 workflow Run [#47373113195](https://github.com/xiaobei206/hongguoTV-next/actions/runs/47373113195) 成功，已正式发布 [红果 TV Next v0.1.43](https://github.com/xiaobei206/hongguoTV-next/releases/tag/v0.1.43)。
- APK：[Universal 正式签名包](https://github.com/xiaobei206/hongguoTV-next/releases/download/v0.1.43/hongguoTV-next-v0.1.43-universal-release-signed.apk)；[SHA-256](https://github.com/xiaobei206/hongguoTV-next/releases/download/v0.1.43/hongguoTV-next-v0.1.43-RELEASE-SHA256SUMS.txt)；[证书信息](https://github.com/xiaobei206/hongguoTV-next/releases/download/v0.1.43/hongguoTV-next-v0.1.43-release-certificate.txt)。正式证书指纹与项目固定证书一致。
- 目标电视实机首播、切集、硬解码与长时间运行仍需验收。
- 真机电视首播、切集、硬件解码、长时间运行及 OTA 安装仍需目标设备验收；CI 通过不等同于实机播放验收。

# 红果 TV Next 当前交接状态

### 2026-12-04 · v0.1.43 / openhongguo v1.0.7（升级候选）

- Android AAR 固定从自有 Core commit `d4080728a1ee077ac776314e3a33b9d9b39b1146` 构建；诊断补丁以已通过开心果 CI 的 v1.0.7 版本为基线，并保留 TV Next 的 VLC pipe 压力回归测试。
- 新增 TV Next 专用 MiniReel 策略：空 HTTP 200 不刷新独立播放身份；播放业务码 110001 仍刷新 MiniReel 身份。共享目录身份仍保持 deviceResets=0，不调用 ResetDevice 自动重置。
- 版本目标为 0.1.43 / versionCode 44；保留 applicationId、正式证书、Android 6 / API 23、Universal APK 和所有本地用户数据。
- 发布门禁：Android CI 必须通过 Go SDK/mobile-core、App 单测、Lint、ABI/JNI、APK 构建、正式签名证书与 SHA-256；随后由 v0.1.43 专用 workflow 检查同一次 CI Artifact 并发布。真机播放仍需在目标电视验收。

## 2026-12-04：v0.1.42 设置页手动更新（当前待发布）

- 版本：0.1.42 / versionCode 43；最终发布标记：`release: prepare v0.1.42 final`。
- v0.1.41 没有更新器：只有前后台/版本变化诊断和安装环境检测，没有 GitHub 版本检查、APK 下载或安装流程。
- v0.1.42 在设置页提供用户触发的 GitHub 最新正式 Release 检查；发现版本高于当前版本后，下载 Universal 正式签名 APK并按 Release SHA-256 校验。
- 安装使用 FileProvider 与 Android 系统安装器；未知来源授权不足时引导至本应用授权设置，授权后用户返回并再次点击安装。
- 明确不包含后台周期检查、自动下载和静默安装；安装确认与最终是否成功由 Android 系统负责。
- 发布条件：当前 main 对应 Android CI 全绿，并确认正式签名 APK、证书和 SHA-256 资产存在。自动检查以外的系统安装器行为还需目标电视实测。


## 2026-12-04：v0.1.41 诊断页遥控器交互修复（当前待发布）

- 版本：0.1.41 / versionCode 42；最终发布标记：`release: prepare v0.1.41 final`。
- 根因：诊断页对 Material 3 Button/OutlinedButton/Switch 叠加额外 `.focusable()`，导致焦点节点与控件自身的可操作焦点不一致；同时缺少其他 TV 页面采用的焦点状态外观。
- 修复：分类卡片使用单一可切换焦点目标；筛选/操作控件采用项目现有 `onFocusChanged + clickable + focusable` 模式；金色高对比焦点背景/边框、阴影、轻微放大；进入页面聚焦首个 DEBUG 类别。
- 日志面板是明确可聚焦的滚动区域，使用遥控器上下键滚动并显示焦点边框。诊断采集和业务逻辑未更改。
- 发布条件：最新 main 提交对应 Android CI 全绿；确认 v0.1.41 正式签名 APK、证书与 SHA-256 资产存在后才算发布完成。电视实机遥控器仍需验收。


## 2026-12-04：v0.1.40 诊断中心与侧栏适配

- 版本：0.1.40 / versionCode 41；release marker：release: prepare v0.1.40 final。
- 三类独立 DEBUG：应用/SDK/数据、播放、更新/安装。全关时不做额外 DEBUG 采集/采样/磁盘写入；分类日志分别有界持久化，诊断页面统一按时间合并，复制/发送仅包括当前开启分类。
- 更新/安装证据包含 Activity 前后台、离开前/返回后版本比较、系统 MY_PACKAGE_REPLACED 事件，以及手动未知来源安装授权/安装器可见性检查。厂商文件管理器内部拒绝原因不一定可读取，报告必须保留此边界。
- 播放采样受播放 DEBUG 或手动打开实时播放统计面板控制；关闭两者时清理内存采样。
- 播放器流读取、CDN 路由与解码事件归入播放分类；普通 SDK/API、Feed、封面和页面/数据事件归入应用分类。
- 左侧导航改为 LazyColumn，按钮高度固定，遥控器焦点自动滚动，修复菜单底部不可见/挤压。
- 保留匿名身份手动更换与失败回滚、开心果手机诊断推送协议、收藏/历史/进度、播放实验室和 openhongguo v1.0.6 适配。
- 需以最新 Android CI 确认 Go/mobile-core、App 单测、Lint、ABI/JNI、正式 APK、证书和 SHA-256；华为/TCL/小米/东芝设备实测仍须用户验收。

## 2026-12-04：v0.1.39 / openhongguo v1.0.6 升级（前一版）（前一版）

- 正式构建固定自有 `openhongguo v1.0.6`，源码提交 `f64f149b4a8dbd46f74a6879d52d14c3ebf207ba`；CI 从该 commit 编译 Android AAR。
- SDK 现在优先尝试 V5 签名的 VideoTab 路由，再有限回退 single / multi / legacy。TV 补丁已删除旧的“multi 失败后再调用 VideoTab”插桩，避免与 SDK 新顺序冲突。
- 保留 TV 的空 HTTP 2xx 不自动轮换匿名身份规则；播放 110001 与明确 DEVICE_REJECTED 继续按 SDK 上限/既有策略处理。
- 本轮尚待 GitHub Actions 的 SDK/mobile-core、App 单测、Lint、ABI/JNI、APK、正式签名与 SHA-256 全链路验证；CI 成功后还需在东芝、小米和华为电视实测首播、切集及长期播放。

- **仓库：** https://github.com/xiaobei206/hongguoTV-next
- **主分支：** `main`
- **前一版本：** `0.1.39` / versionCode 40（openhongguo v1.0.6；VideoTab 优先播放与有界路由回退；待本轮 CI/Release 和电视实机复验）
- **兼容策略：** 一个代码库、一个 Universal APK；当前目标 minSdk API 23，不预先拆分 Legacy / Standard。
- **应用 ID：** `com.xiaobei206.hongguotvnext`
- **参考项目：** [开心果 Android](https://github.com/xiaobei206/kaixinguo-android)；旧 TV 只读参考：[hongguoTV](https://github.com/xiaobei206/hongguoTV)

## 2026-12-03：播放接口 110001 身份轮换适配

- 用户反馈 TV Next 与 Android/iOS/Web 等客户端同步出现 `openhongguo: 位置异常/未知异常 (code 110001, unknown)`；Android SDK trace 确认请求 `/novel/player/video_detail/v1/` 得到 HTTP 200、125-byte JSON，`stage=server_business_error`，错误发生在媒体 URL/CDN/Range/解码之前。
- 共享 SDK `xiaobei206/openhongguo` 的 v1.0.4 改为仅在播放接口遇到业务码 110001 时按 `deviceResets` 上限重置匿名 Profile 并重试；非播放接口同码不轮换。核心全量 CI Run #61 已通过；正式 SDK v1.0.4 Release 资产与 tag SHA 仍以实际发布状态为准。
- TV 原有补丁特意关闭 HTTP 200 空响应触发的身份轮换，因为空响应可能是路由兼容回退场景；本轮将补丁适配到 v1.0.4：仍禁止空响应轮换，但保留播放 110001 轮换与明确 DEVICE_REJECTED 处理。
- 本次 TV 目标版本 0.1.37 / versionCode 38。发布工作流的 workflow_run listener 已加入 default main；为确保它取得正式签名 APK，Android CI artifact name 也同步为 hongguoTV-next-v0.1.37-formal-release（原 0.1.36 名称会导致下载 artifact 失败）。源码提交、Android CI、正式签名 Release 和电视实机播放是四个独立状态；未完成前不声称用户电视已经恢复。
- 首次验证优先：在原来失败的电视安装 0.1.37，重试同一集；若仍失败，立刻复制 TV 播放诊断，检查是否出现 profile reset/register、换后匿名身份短摘要、110001 重试结果及最终业务码。
- SDK 错误 110001 是否在红果所有端点上都等价于身份风控仍属经验假设；目前只按“播放接口”限制处理，未泛化到搜索/列表/详情 API。

## 当前维护状态

## 2026-11-29 接手复核：v0.1.9 之后的播放卡顿与上游提交评估

- 历史复核基线：v0.1.33 / versionCode 34；对应正式发布工作流：[Actions](https://github.com/xiaobei206/hongguoTV-next/actions/runs/45802934298)。本次主分支已推进至 v0.1.34 / versionCode 35，播放实验室 CI 与实机验收状态以最新 Actions 为准。
- 与 v0.1.9 对比共前进 68 个提交。以下文件 blob 完全相同：`model/Player.kt`、`playback/ExoVideo.kt`、`playback/Streams.kt`、`TvApplication.kt`、`gradle/libs.versions.toml`、`scripts/patch-openhongguo.py`。Media3 仍为 1.11.1；SDK 工作流固定版本也保持不变。因此，暂时没有证据把卡顿归咎于播放器状态机、ExoVideo、CENC 读取代码或依赖升级。
- 最高优先级的本地 A/B 候选是提交 [5664983](https://github.com/xiaobei206/hongguoTV-next/commit/5664983cdca46a2d17582029a776b2443282fd4f)：为支持四边独立画面校准，把原来直接变换 `PlayerView.videoSurfaceView`（TextureView）的路径，改成对完整 AndroidView 使用 Compose `graphicsLayer`。这是 v0.1.9 以后确认发生的、直接涉及视频视图合成路径的重要变化；它是可验证的性能回归嫌疑，但尚未经过电视实测，不能宣称已经证实是卡顿根因。
- 后续播放器焦点/控制栏改动主要在 `TvPlayerScreen.kt`；主页焦点溢出视口改动主要在 `MainActivity.kt`。不要把 UI 改动与媒体解码/网络吞吐混为一谈。
- 上游迁移状态：旧仓库 [Amor5207/lvguo-tv](https://github.com/Amor5207/lvguo-tv) 已于 2026-11-27 标记停止维护并指向新仓库 [Amor5207/lvguo-core](https://github.com/Amor5207/lvguo-core)。新仓库 3.0.x 改为共享 Rust/C-ABI 核心和 Android TV 宿主，不能当作同架构直接同步源。
- 值得借鉴的上游提交：
  - [v2.0.4 播放稳定性](https://github.com/Amor5207/lvguo-tv/commit/cb6ca82d6380456c7472406f3c91655610493486)：持续掉帧时从 1080P 降到 720P 并续播；Android 9 取消整集 1080P 后台预取，只保留流式预热。移植思路前要先用本项目 Diagnostics 判断是解码还是网络瓶颈。
  - [v2.0.3 编码兼容](https://github.com/Amor5207/lvguo-tv/commit/7fe68a191aa9e9da0554fb5fd4701c7c1d2c2f12)：过滤不兼容编码、处理仅剩一个清晰度档位、不要缓存空片源。只移植经过本项目 SDK/Media3/CENC 场景验证的策略。
  - [v2.0.10 稳定性审计](https://github.com/Amor5207/lvguo-tv/commit/05b267c6bd1cbde2b1101e2d4327806a1ba4cc27)：播放重试/清晰度切换时保留倍速和进度、避免重复事件监听、保护异步请求代次。大量改动跨 Web 与另一套 Java TV 客户端，不宜 cherry-pick。
  - [v2.1.0 桌面客户端](https://github.com/Amor5207/lvguo-tv/commit/7f309b65fefeb299a0c9d74adfcb1e6a801467fc)：Flutter/Rust/libmpv 多端桌面方案，当前 Android TV Compose 客户端不适合直接移植。
  - [紧凑电视屏适配](https://github.com/Amor5207/lvguo-tv/commit/21ae57d3bbe5f3343b033c741965067223cf5577)：主要是布局、访客浏览和方向控制，播放性能优先级较低。
- 推荐下一步：先做最小化 A/B——当视频校准参数处于默认 100% 且四边扩展均为 0 时，避免给 AndroidView 添加无作用的 `graphicsLayer`；非默认校准时仍保留原有四边校准功能。跑 Android CI 后，在小米 E55A、E55S、东芝 75U6900C 或性能较弱的目标电视比较播放首帧、切集耗时、掉帧与缓冲。若仍卡，再根据诊断数据决定是否引入自动降档；不要直接照搬另一套播放器的策略。
- 本轮仅完成源码/上游审查和文档更新；没有移植上游代码，也没有声称电视实机播放问题已修复。

## 重要文件
- `.github/workflows/publish-v0.1.33.yml`：v0.1.33 正式发布流程；仅在最终发布标记提交对应 CI 成功且仍为 main 最新提交时发布。
- `scripts/create-transparent-splash-icon.py`：从原 256×256 图标生成同画布、透明背景启动资源，不缩放、不裁边。
- `app/build.gradle.kts`：在 preBuild 前生成透明启动资源，并统一版本号。
- `app/src/main/res/values-v31/styles.xml`：Android 12+ 启动画面仅引用生成的透明图标；系统背景不强制指定。
- `.github/workflows/publish-v0.1.29.yml`：v0.1.29 历史正式发布流程；仅在最终发布标记提交对应 CI 成功且仍为 main 最新提交时发布。
- `.github/workflows/publish-v0.1.28.yml`：v0.1.28 正式发布流程；只在最终 release 标记提交对应的 Android CI 成功且仍为 main 最新提交时发布。
- `.github/workflows/publish-v0.1.27.yml`：v0.1.27 正式发布流程；只在最终 release 标记提交对应的 Android CI 成功且仍为 main 最新提交时发布。
- `.github/workflows/publish-v0.1.26.yml`：v0.1.26 正式发布流程；只在 release 标记提交的 Android CI 成功且仍为 main 最新提交时发布。
- `.github/workflows/publish-v0.1.25.yml`：v0.1.25 历史正式发布流程。
- `.github/workflows/publish-v0.1.24.yml`：v0.1.24 历史正式发布流程。
- `.github/workflows/publish-v0.1.23.yml`：v0.1.23 历史正式发布流程。
- `.github/workflows/publish-v0.1.22.yml`：v0.1.22 历史正式发布流程。
- `.github/workflows/publish-v0.1.21.yml`：v0.1.21 历史正式发布流程。
- `.github/workflows/publish-v0.1.20.yml`：v0.1.20 历史正式发布流程。
- `.github/workflows/publish-v0.1.19.yml`：v0.1.19 历史正式发布流程。
- `.github/workflows/publish-v0.1.18.yml`：v0.1.18 历史正式发布流程。
- `app/src/main/kotlin/com/xiaobei206/hongguotvnext/MainActivity.kt`：TV 主流程、主页透明底 LOGO、圆角交互反馈及搜索/设备接力回调。
- `app/src/main/kotlin/com/xiaobei206/hongguotvnext/TvPlayerScreen.kt`：播放器控制项圆角交互反馈、遥控状态机、自动隐藏控制栏与诊断悬浮层。
- `app/src/main/kotlin/com/xiaobei206/hongguotvnext/DisplayCalibration.kt`：校准参数、四边独立扩展范围以及测试框几何计算。
- `app/src/main/kotlin/com/xiaobei206/hongguotvnext/DisplayCalibrationScreen.kt`：界面/视频的全屏高对比测试图和遥控器校准按钮。
- `.github/workflows/publish-v0.1.12.yml`：v0.1.12 历史正式发布流程。
- `.github/workflows/publish-v0.1.13.yml`：v0.1.13 历史正式发布流程。
- `.github/workflows/publish-v0.1.14.yml`：v0.1.14 历史正式发布流程。
- `.github/workflows/publish-v0.1.15.yml`：v0.1.15 历史正式发布流程。
- `.github/workflows/publish-v0.1.16.yml`：v0.1.16 首轮 CI 编译失败，未创建正式 Release。
- `.github/workflows/publish-v0.1.17.yml`：仅在 v0.1.17 最终标记提交对应的 Android CI 成功后，校验正式签名 APK、证书与 SHA-256 并创建正式 Release。
- `app/src/main/kotlin/com/xiaobei206/hongguotvnext/TvApplication.kt`：SDK、AppModel、CoverStore、Media3 和接力服务生命周期。
- `model/`：开心果的模型、Feed、分页、收藏/历史、搜索和播放状态机。
- `covers/CoverStore.kt`：封面内存/磁盘缓存与 URL 请求去重。
- `cenc/Cenc.kt` 与 `playback/Streams.kt`：CENC 读取与媒体字节流。
- `playback/ExoVideo.kt`、`PlaybackDiagnostics.kt`、`PlaybackService.kt`：媒体播放、诊断与 MediaSessionService。
- `TvHandoffServer.kt`：旧 TV 的 TCP/NSD 接力兼容实现；`TvHandoffProtocolTest.kt` 测试协议编解码。
- `PhoneDiagnosticClient.kt`：向发现到的开心果手机发送电视诊断报告。
- `app/src/main/res/drawable-nodpi/tv_icon_launcher.webp`：源 PNG 直接缩放后合成的黑底圆角桌面图标，保留高光立体果形。
- `app/src/main/res/drawable-nodpi/tv_brand_mark.webp`：由用户提供原图缩放的透明底主页果形 LOGO，不做矢量重绘。
- `app/build.gradle.kts`：版本、依赖、ABI split 和根目录签名读取。
- `gradle/libs.versions.toml`：版本目录；Maven 0.4.1 只作非打包配置回退，TV APK 必须使用固定自维护 SDK `1e9334185a46033bcc4e3e30fc41f649958b1389`.
- `scripts/patch-openhongguo.py`：对固定 SDK 应用结构化诊断扩展。
- `.github/workflows/android.yml`：固定检出 SDK 源码、运行 Go 回归测试、编译 AAR，并将同一 AAR 注入 NEXT 所有 APK 构建。
- `.github/workflows/android.yml`：单测、Lint、Debug 构建、ABI 观察及 APK/SHA Artifact。
- `.github/workflows/publish-v0.1.11.yml`：仅当 v0.1.11 最终标记提交的 Android CI 全部成功后，下载同一次 CI 的正式签名 APK，校验证书和 SHA-256，再创建 `v0.1.11` GitHub Release。
- `DEVELOPMENT-LOG-CN.md`、`CHANGELOG.md`、`SIGNING-CN.md`：日志、版本记录和签名说明。

## 播放 SDK 固定版本

- `xiaobei206/openhongguo@1e9334185a46033bcc4e3e30fc41f649958b1389` 是当前 TV APK 必须使用的 SDK 源码。
- 官方 Maven `0.4.1` 只保留给 IDE 同步/非打包配置；APK 打包没有 `-PpatchedOpenhongguoAar=<path>` 时会被 Gradle 显式拒绝。
- 构建顺序：SDK Go tests → diagnostics patch → mobile core Go tests → gomobile AAR → NEXT unit tests/Lint/ABI/Debug/Release。
- 核心回退为 V5 空响应 → 同一身份 signed bodyless `video_tab` GET → 旧接口兼容回退，并严格匹配当前分集。

## 构建与测试现状

- Android 6.0 兼容改动：minSdk=23，启用 Core Library Desugaring 2.1.5；API 23-27 封面解码、JSON 原子替换、NSD resolving 集合均有旧系统实现；CI 检查最终 APK 的 sdkVersion 必须为 23。CI 成功仍不等于 E55A / 75U6900C 真机播放已通过。
- 当前工程版本为 `0.1.33`，versionCode=34；使用独立 applicationId，可与旧版并行安装；minSdk 目标为 API 23。
- [v0.1.2 正式构建](https://github.com/xiaobei206/hongguoTV-next/actions/runs/45389071879) 全部成功：单测、Lint、Debug APK、ABI 检查、正式 Release APK、签名证书验证及 SHA-256。早期基线 [Actions #20](https://github.com/xiaobei206/hongguoTV-next/actions/runs/45346930533) 作为 v0.1.0 历史记录保留。
- Actions 已将测试与 Lint 分成独立步骤并加入 Gradle 缓存；完整配置可选的四个签名 Secrets 后可走正式签名 Artifact 路径。
- 开心果的数据模型、Feed、存储、播放/CENC、封面缓存及核心测试已迁移；实际构建结果以 [Actions](https://github.com/xiaobei206/hongguoTV-next/actions) 为准。
- v0.1.2 的遥控器映射已实现但尚未真机验收：菜单隐藏时左右快退/快进、上下切集；OK 首次唤出菜单，下一次暂停并聚焦播放按钮；控制栏可导航；菜单超时后不再组合任何控制按钮。
- 接力协议已经保留关键字段并增加纯协议测试，尚不能据此宣称与实际手机通信通过。
- 当前 Gradle 实际产出 Universal APK。CI 会检查该 APK 内 x86_64、arm64-v8a、armeabi-v7a 的 native libraries 以及每种 ABI 的 openhongguo libgojni.so；模拟器/真机安装仍是后续验收项。
- v0.1.0 正式签名 APK：`hongguoTV-next-v0.1.0-universal-release-signed.apk`；SHA-256：`11145b0b612765dfaef40b57e191d54a63423071058c8a393c6b43e22b3c9dbb`。
- v0.1.2 已正式发布：[下载正式签名 APK](https://github.com/xiaobei206/hongguoTV-next/releases/tag/v0.1.2)。CI 已通过单测、Lint、ABI、正式签名与 SHA-256；新播放器尚未在目标电视上实测。
- 正式证书 SHA-256：`ebf27c606826ad1ae5ac72a2ae31751b2769c2c0029b3ac4d1e748d3daa57a34`。
- Actions Run #20 已完成：[查看构建记录与 Artifact](https://github.com/xiaobei206/hongguoTV-next/actions/runs/45346930533)。v0.1.0 正式 Release：[打开发布页](https://github.com/xiaobei206/hongguoTV-next/releases/tag/v0.1.0)。

## 签名状态
- 新版独立签名密钥已实际创建并提交于仓库根目录：`hongguoTV-next-release.jks`；对应配置在根目录 `signing-secrets.txt`。CI 已改为优先读取这两份文件，且已通过正式签名构建。
- 本项目按自用约定将 `hongguoTV-next-release.jks`、`signing-secrets.txt` 实际保留在仓库根目录并提交；CI 使用它们签名，Artifact 不包含密钥文件。
- 正式签名当前直接使用仓库根目录文件，不需配置 GitHub Actions Secrets；备用 Secrets 名称仍保留在 Workflow 中。
- CI 输出 Debug 测试签名 APK 与正式签名 Release APK。两者证书不同；测试版不能直接覆盖安装正式签名版。

## 下一阶段
1. 确认 openhongguo 0.4.1 后的真实播放结果，并在设备上回归测试。
2. 在 x86_64 模拟器安装正式签名 APK，验证首次启动、Feed、返回、焦点及页面状态恢复。
3. 在 ARM 电视安装测试，实际验证 CENC 视频播放、清晰度切换、解码器与播放期间后台任务影响。
4. 用实际手机测试 `_hongguotv._tcp.` 服务发现、接力请求与成功/失败确认。
5. 处理 `libgojni.so` 的 16 KB 页面对齐警告；当前仅记录，尚未解决。
6. 在目标电视上验收 v0.1.2 播放/遥控器，并用真实手机回归设备接力。


## v0.1.11 影院石墨主题与播放器焦点改进
- 全局配色统一为深石墨、墨蓝灰、古铜金、琥珀金、暖白和雾灰；导航、筛选、季数、选集、设置、设备接力和校准控件使用一致的琥珀焦点样式。
- 播放菜单出现时直接聚焦“播放/暂停”；左右键直接浏览按钮，上下键在菜单聚焦期间不会把焦点带离控制区；OK 打开菜单时不再顺带暂停视频。
- 播放器操作按钮统一为大尺寸高对比控件，当前焦点使用琥珀底、暖白粗描边、深色文字和轻微放大；菜单无操作 12 秒后收起，焦点移动会重新计时。
- 版本为 versionCode 12 / versionName 0.1.11；CI 自动构建与电视实机遥控验收完成前，不宣称已通过最终验收。

## v0.1.10 四边独立画面校准
- 先按 5 个百分点等比例缩放（70%–100%），再每次 0.5% 只向外扩展上/下/左/右指定边缘；没有整体平移动作。
- 界面和视频分两张全屏高对比测试图校准，独立自动保存，支持本项恢复和一键全部恢复。焦点以亮红色、白色粗边框与放大显示。
- 视频通过全屏 PlayerView 视口的 graphicsLayer 与测试框使用相同的边界公式；默认 100% 保留 PlayerView 的 fit 比例，独立扩边后允许非等比例拉伸。旧电视实际边缘、字幕/缓冲层和遥控器焦点仍需实机验收。

## v0.1.9 老电视画面校准（初版，后由 v0.1.10 重做）
- 初版提供等比例缩放和位置调整；实际电视操作反馈显示控件密集、焦点对比不足、方向逻辑错误，v0.1.10 改为四边独立扩展并使用高对比测试画面。

## v0.1.8 开心果三图诊断面板
- 诊断面板按开心果原实现显示 Connection Speed、Network Activity、Buffer Health 三条图，统一字号、颜色、底板和扫描游标。
- 连接速度为蓝色平滑曲线，网络活动为分档柱形，缓冲健康度为填充曲线；采样窗口固定为 20 秒 / 40 个 500ms 槽位。

## v0.1.6 同系列多季选择
- 在详情页选集上方增加同系列季数栏；任意一季的详情都共享排序后的季列表。
- 当前季高亮，其他已上线季可用遥控器直接切换；无分集季保留显示但不可点击。
- 季列表加载状态改为可观察状态，等待同系列信息时可显示加载提示。

## v0.1.5 封面修复
- 对照旧 TV 的 `TvArtworkLoader.candidateUrls`，发现 NEXT 迁移时漏掉了 ByteDance CDN 的 JPEG 回退；本版恢复该逻辑，并增加原始 signed URL 后备。
- 诊断页现在会显示封面成功/失败数量及最近失败原因。
- 需在小米 E55A、E55S 和东芝 75U6900C 实机检查首页、排行榜、新剧、热搜和详情页封面。


## 2026-11-30：电视版播放实验室与 RAM-only 预热

- 新增设置入口「播放实验室」，采用电视遥控器友好的大卡片、明显焦点、方向键和 OK 操作；支持三档预设、自动 RAM 上限、手动 RAM 上限、关闭正文预取、预热深度 1–3 集、立即或结束前预取。
- 新增持久化 playback-lab.json 配置；设置实际更新 Player 预热调度器与媒体缓存。
- 电视端流注册会预先准备下一集的 HTTP Range 文件信息与 CENC 布局，并把可复用的原始字节保留在 RAM；切集复用预热的 stream URI。
- 新增限额 RAM-only raw-media cache：按原始文件偏移存储、优先级淘汰、系统内存压力回收、真实 RAM 命中/分配/预取/网络读取计数。
- 三档均不使用视频正文磁盘缓存。自动模式只在应用堆余量和方案上限内分配，手动上限不会预分配；下一集优先于更远的集。
- 「结束前预取」按实际时间换算：默认提前 10 秒墙上时间，2× 时为媒体时间剩余 20 秒，3× 时为剩余 30 秒。
- 新增单元测试覆盖三档默认值、倍速触发阈值和手动 RAM 上限边界。CI 构建不等价于目标电视实机验证；仍需在 Android 6 老电视、常规 Android 9+ 电视和高配电视验证长时间切集与内存回收。


## 2026-11-30：v0.1.34 发布标记
- 本提交使用固定消息 `release: prepare v0.1.34 final` 触发正式发布流程；只有主分支 Android CI 成功、正式签名 APK/证书/SHA-256 校验通过且最新主分支与构建提交一致时才创建 Release。
- CI 的单测、Lint、测试 APK、ABI 检查、正式签名 APK 构建与签名校验步骤已完成成功；最后的 runner 缓存清理与整体结束状态仍需 Actions 完成确认。
- Android 6 老电视、常规 Android 9+ 电视与高配设备的遥控器、真实 CENC 播放、连续切集、长时间内存回收仍需实机验收。
