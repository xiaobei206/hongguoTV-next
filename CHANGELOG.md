## v0.1.64 — 单播放器队列连播与 TV 端双核保护（待 CI / 实机验收）

- 播放实验室新增切集模式：默认经典切集、方案 A 单 ExoPlayer 原生队列、方案 B（TV 未开放）。方案 B 在选项模型与 JSON 反序列化层均强制回落经典模式；遥控器可聚焦入口但点击只提示，不会启用双解码器。
- 方案 A 在下一集播放资源预热完成后独立等待片尾窗口，再将它排入 Media3 队尾；季末若下一季目录及时就绪，也尝试预排下一季第 1 集。自动切换时晋升播放状态、更新集数/历史/编码器元数据，并继续预热后续集。
- 清晰度变化、手动切集、切换模式、离开播放器、匿名设备重置、播完本集睡眠及预排链接过期时清除队尾；排队 URI 受到 RAM 清理保护。片尾提前量按实际播放时间与倍速换算。
- Stats for nerds 的无缝切集路径只清零本集掉帧值，保留解码器/轨道信息；继续保留 NYHS-360A 定向 SurfaceView/MediaCodec 同步队列策略与 API 23 最低安装版本。
- 新增模式 JSON/双核禁用/倍速窗口/队列切入/睡眠清理/切回默认方案回归测试。CI 通过后仍需在目标电视验证连续三集、黑屏闪断、解码器显示和边界操作。
- 升级至 versionName 0.1.64 / versionCode 65。

## v0.1.63 — RAM 缓存 URI 复用与接力边界收口

- **预热缓存 URI 保护**：先解析前台即将使用的稳定 URI，再决定是否释放旧预热项；CDN 签名轮换导致解析结果对象变化时，只要缓存 URI 相同就保留现有 RAM 缓存。
- **接力后台退出提示**：区分应用退到后台/Activity 销毁导致的中止与被另一播放任务替代；清理已不再使用的 lifecycleScope 导入。
- **CENC 顶层 box 遍历上限**：已知文件长度的 MP4 与未知长度路径统一限制最多遍历 100,000 个顶层 box，并新增畸形文件回归测试。
- 升至 0.1.63 / versionCode 64。CI 通过后仍需在电视实机验证双向接力、连续切集、预热恢复和华为 NYHS-360A 的 1080P 播放。

## v0.1.62 — 接力竞态与预热切集收口

- **NSD 状态线程与服务丢失竞态**：设备列表和错误回调统一经主线程派发并校验发现代次；服务解析插入与 service-lost 删除在同一锁内串行，避免已经离线的设备被过期解析结果重新加回。
- **预热缓存切集保护**：切集前先登记前台目标集；取消后台 `prepare()` 时，如果 URI 正被同一集的前台播放接管，不再释放该 URI。匿名设备更换时取消未完成的播放解析 Future，并在播放器已离开时释放旧活动缓存。
- **接力结果收尾**：接力确认改用应用模型作用域；失败/超时退出播放器并返回原页面，回执保证最多发送一次。Activity 停止/销毁或待处理请求晚于页面销毁时快速失败，不再让 TCP 客户端等满 37 秒。
- **电视端接力选择器**：设备和关闭按钮使用高对比遥控焦点样式，设备列表可滚动，发送中禁用重复选择；弹窗打开期间自动切集不再把 HUD 控制栏弹到背后。
- **播放源和网络边界**：RAM 正文预取先快照备源列表再校验下标；接力 transferId 去重使用单调时钟；超长请求与空请求返回不同错误。
- **搜索网格清理**：删除普通内容网格内不可达的重复热搜分组判断，保留前面的分组热搜实现及榜单标题。
- 新增切集取消预热时不误释放前台 URI 的并发回归测试；保留 Android 6/API 23、单 ExoPlayer 与既有定向 SurfaceView 兼容策略。
- 升至 0.1.62 / `versionCode 63`。CI 通过后仍需在真实 Android TV 上验收接力发现、连续切集与遥控器焦点。
## v0.1.61 — 接力发现、预热生命周期与播放页审计修复

- **正常播放接力入口**：在播放控制栏恢复「接力到设备」；打开设备选择器时停止 HUD 自动隐藏与焦点抢占，失败弹窗也可打开接力选择器。
- **局域网发现兼容性**：电视和手机的 NSD 服务统一进入单槽串行解析队列，过滤本机设备 ID，并在发现期间持有、结束时释放 Wi-Fi MulticastLock。
- **播放源与缓存长度**：备源列表缩减后安全夹紧源下标；Content-Length 元数据统一按本地稳定媒体缓存 URI 记录和查找；注册新流时避免立即驱逐刚注册的 URI。
- **预热与匿名设备切换**：用布尔状态恢复暂停/缓冲后的预热；缓存命中刷新 LRU 顺序，并按剧集/集数/画质/编码精确验证；切剧和手动/自动更换匿名设备时清理旧预热项和解析缓存。
- **接力等待与 UI 生命周期**：用户退出或接力任务被替代时尽早结束旧等待；播放器视图释放时解绑共享 ExoPlayer；Stats for nerds 的采样状态隔离到面板本身，并按剧集和集数重置。
- **局域网与更新健壮性**：接力请求头读取限时 5 秒、重复 transferId 在有限窗口内去重；接力及诊断回执使用字节上限读取；校验新 OTA 包后清理旧 APK/临时包。
- **设置与诊断报告**：恢复播放实验室默认值时立即持久化；数值格式固定使用 Locale.US；诊断报告标题和设备环境标签改为红果 TV Next/电视端。
- 新增预热恢复、匿名设备重新解析、备源下标边界和限长回执单元测试。保留单 ExoPlayer、Android 6/API 23 兼容和华为 NYHS-360A 定向 SurfaceView 策略。
- 升至 0.1.61 / versionCode 62。CI 不替代真实 Android TV 上对接力搜索、连续切集、暂停调整播放实验室后 RAM 预热恢复的实机验收。
## v0.1.60 — CENC、RAM 缓存与接力生命周期修复

- **CENC 兼容性**：移植 hardened CENC/Range 解析和回归测试；已有完整 `senc` 时允许合规的多条 `saio` 偏移，不再误拒绝正常加密剧集；无 `senc` 时仍严格验证辅助信息，并保留 TV 端 32 MiB 元数据上限。
- **RAM 缓存**：熄屏 / UI hidden 不再触发无意义的 RAM 减半；按 URI 索引缓存块、按优先级桶驱逐，减少播放热路径的全表扫描。
- **流缓存身份**：缓存命名空间按系列/剧集/画质、规范化 CDN 资源地址和内容密钥指纹共同确定；签名 URL 轮换可复用同一内容缓存，而不同集数、画质、源或密钥不会串读。后台正文预取和 CENC 元数据读取不再混入前台实时吞吐诊断。
- **播放解析缓存**：对 episode futures 加入有界 LRU 裁剪，避免经典单播放器模式长期增长。
- **Feed 与首页缓存**：首次页面加载被取消后，空 Feed 可恢复自动加载；首页 JSON 快照通过单线程 JSONFile 写入，避免多个任务争抢同一临时文件。
- **局域网接力**：NSD 单次设备解析加入 4 秒超时及停止代次保护；电视发起的接力请求改用应用级协程和 Application Context，不再依赖播放器组合页的存活时间。
- TV Next 维持单 ExoPlayer 播放架构，因此不移植手机端专用的双核副播放器首帧预渲染开关；电视端既有的设备定向 SurfaceView 策略保持不变。
- 升至 `0.1.60` / `versionCode 61`。CI 通过后仍需在真实 Android TV 上验收不同 CENC 封装、连续切集、RAM 命中和手机↔电视接力。

## v0.1.59 — 接力设备名称改为真实机型

- 发现旧版 Android 手机接力端时，按可识别的 Redmi 型号代码显示市场名称；新版本优先保留对端广播的市场名称。
- 手机设备主名称已是机型时，详情行仅显示原有编号；电视名称、设备 ID、编号和 protocol v1 接力行为保持不变。
- 版本升至 `0.1.59` / `versionCode 60`。CI 通过不替代真实手机与电视间的实机接力验收。

## v0.1.58 — OpenHongGuo v1.1.3 明文视频 DRM 误判修复

- 固定自有 OpenHongGuo SDK 到正式 v1.1.3（commit `1709879da9a20c520e66fc12aeaacadd3419011f`），CI 验证确切源码 SHA 后再应用 TV Next 专用补丁并构建 AAR。
- 修复明文 video_tab 视频携带遗留 `gear_des_key` / `check_info` 字段而被误判为 DRM、最终因缺少内容密钥而无法起播的问题；保留真正加密媒体的 DRM/CENC 路径。
- 保留 Android 6 / API 23、Media3/CENC、SurfaceView 定向兼容、三 ABI Universal APK、正式签名证书与 SHA-256 校验。
- 版本升至 `0.1.58` / `versionCode 59`。CI 不代表所有目标电视的 HEVC 首播、切集和长时间播放已实机验收。

## v0.1.57 — 手机与电视双向接力（protocol v1）

- 电视播放器控制栏新增“接力到设备”，通过 mDNS 同时发现 `_hongguotv._tcp.` 电视和 `_kaixinguo-handoff._tcp.` 手机。
- 选中目标后发送原有 protocol v1 播放任务（剧集 ID、集数、毫秒进度），回执校验仍检查 transferId 与目标 deviceId；确认接收后暂停本机播放。
- 保留电视端既有 `_hongguotv._tcp.` 接收广播与手机→电视能力。视频地址和解密密钥不通过接力消息传输，接收端自行解析。
- 版本升至 0.1.57 / versionCode 58。

## v0.1.56 — openhongguo v1.1.0 SDK 升级（待目标电视实机验证）

- Android TV Next 正式候选固定使用自有 openhongguo v1.1.0（源码 commit `a2f0299e02a2a7a83d2a70de2ba3cff377d3c9a9`）构建 AAR，替换 v1.0.8 固定源码基线。
- 保留 TV Next 对 MiniReel 播放身份的独立策略、CENC/Range、Media3、SurfaceView 定向兼容、API 23 与 Universal 三 ABI。
- CI 重新执行 SDK/mobile-core、Android 单测、Lint、JNI/ABI、签名证书与 SHA-256 验证；华为 NYHS-360A 等目标电视的 HEVC 首播、连续播放和切集仍需实机验收。

## v0.1.55 — 华为 Novatek 电视 SurfaceView 定向实验（待实机验证）

- 针对已确认的 HUAWEI NYHS-360A / HWNYHS-360A、Novatek n82002、Android 12+ 设备，将视频输出从 TextureView 切换为 SurfaceView，验证是否能解决硬件 HEVC 解码失败。
- 设备匹配沿用严格白名单；其他厂商、其他华为型号以及 Android 12 以下设备继续使用 TextureView。
- 保留 v0.1.54 的同步 MediaCodec 队列设置；本版不改变 CENC 数据源、解码器优先级、清晰度选择及自动回退逻辑。
- 芯片解码能力扫描新增 player_surface 字段，可核实设备实际选择 surface_view 或 texture_view。
- 新增 SurfaceView 设备匹配单元测试；CI 与目标电视实播结果以实际验证为准。

## [0.1.54] - 2026-12-10 · 华为 Novatek Android 12 解码队列兼容试验

- 仅对设备标识同时匹配 `manufacturer=HUAWEI`、型号 `NYHS-360A`（或设备名 `HWNYHS-360A`）、`hardware=n82002)，且 Android API 31 及以上的设备，强制 Media3 MediaCodec 使用同步队列。
- 其他电视继续使用 Media3 平台默认异步/同步策略；不改变 TextureView、解码器优先级、CENC 数据链路、清晰度偏好或失败降级策略。
- 设备诊断报告增加实际队列策略标记，并为目标设备识别规则增加单元测试。
- 这是针对华为 NYHS-360A 的兼容性验证，不代表已证明根因或保证 1080P 修复；需要在目标电视实测首播、连续播放与切集。版本升至 `0.1.54` / `versionCode 55`。

## [0.1.53] - 2026-12-10 · 清晰度偏好与解码回退修复

- 修复设置页选择默认 1080P/720P 时错误重启当前播放器的问题；默认清晰度现在只保存偏好，不会启动后台播放或打断当前视频。
- 分离用户保存的清晰度偏好与当前分集的解码失败回退值。1080P HEVC 失败后可以临时回退到 720P，但不再把用户默认偏好永久改成 720P。
- 播放器控制栏手动切换清晰度仍立即应用，并更新后续分集偏好；新分集重新按用户偏好尝试。
- 增加回归测试，覆盖设置偏好不重启当前视频、自动降级不污染已保存偏好。版本升至 `0.1.53` / `versionCode 54`。

## [0.1.52] - 2026-12-10 · 芯片解码能力诊断与默认清晰度

- 在现有设备诊断中心增加「芯片解码能力扫描」入口，枚举 Android 注册的视频解码器，采集硬件/软件标识、编码类型、Profile/Level、最大尺寸、色彩格式及安全解码能力。
- 扫描结果自动附加到现有诊断报告，沿用既有「发送到开心果手机」通道，不新增传输协议。
- 设置增加 1080P 优先、720P 优先和自动最高三档；新安装默认 1080P 优先，已保存的用户清晰度选择继续生效。无对应清晰度资源时按播放器既有规则选择可用流。
- 保留 v0.1.51 同清晰度 AVC 备用逻辑。版本升至 `0.1.52` / `versionCode 53`。

## [0.1.51] - 2026-12-10 · 电视端 HEVC 解码回退改进

- 1080p HEVC 遇到解码器运行时错误时，先检查当前清晰度是否存在可用的 H.264/AVC 备用流，并在同一分辨率下重试；只有不存在备用流或重试仍失败时才自动降到较低清晰度。
- 播放诊断日志增加当前清晰度可用的编码列表，便于区分设备解码器限制与该集未提供 AVC 备用流的情况。
- 保留现有解码失败保护与低清晰度恢复逻辑；版本升至 `0.1.51` / `versionCode 52`。是否能在目标华为电视播放 1080p，仍取决于该集是否提供可用的同分辨率 AVC 资源及真机验证。

## [0.1.50] - 2026-12-09 · TV 稳定性、遥控焦点与正式发布链路

- 恢复六个浏览 Tab 各自独立的可保存网格状态；从详情页返回时继续停留在原滚动位置，不再回到首行。
- 修复播放失败弹窗重试后的遥控焦点交接：弹窗消失后将焦点交还播放器根区域，保证方向键和确认键可继续操作。
- 将已下载 APK 的本地 SHA-256 复核放入 IO 调度器，避免设置页检查更新时在主线程读取和哈希 APK；清理旧播放器迁移遗留的无用导入。
- NSD 扫描宽限期结束后封闭剩余解析队列；迟到的 resolve 回调只完成当前请求，不再启动扫描结束后的游离解析。
- 第二批稳定性修复：播放器默认画面校准绕过多余图层、失败弹窗焦点管理与遥控媒体键、诊断日志与列表性能、OTA 状态竞争、接力 NSD 串行发现与回退、CENC moov 大小上限、流准备临时错误恢复，以及首批四项遗留修正。
- 发布流水线统一为动态版本工作流：CI 产物名从 Gradle 读取，正式发布要求主分支精确标记、最新提交匹配、同次 CI 正式签名 APK、SHA-256 与既有正式签名证书指纹全部验证通过。
- 同时包含 v0.1.49 的播放诊断分类、电视端弹幕禁用、内存/线程/封面缓存稳定性、OTA 和回归测试修正；历史按版本拆分的 50 个发布 workflow 已由统一发布工作流取代。
- 版本为 `versionName = 0.1.50` / `versionCode = 51`。Android CI 通过不替代目标电视遥控器焦点、详情返回滚动位置、旧 Android NSD 和实际播放的真机验收。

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

## [0.1.45] - 2026-12-05（正式发布候选）

### GitHub Actions 正式签名迁移与旧 Android TV OTA TLS 兼容
- 正式签名改为从 RELEASE_KEYSTORE_BASE64、RELEASE_KEYSTORE_PASSWORD、RELEASE_KEY_ALIAS、RELEASE_KEY_PASSWORD 四项 GitHub Actions Secrets 注入。
- 仅在 runner 临时生成 app/release.jks；Gradle 通过 RELEASE_KEYSTORE_PATH 等环境变量签名；作业结束清理临时密钥库。
- 删除仓库根目录 JKS 与签名口令文件，更新 .gitignore；保留原正式签名证书 SHA-256 指纹，确保旧安装继续可覆盖升级。
- OTA 更新优先使用平台 CA，平台验证失败时才尝试经过 SHA-256 指纹锁定的 ISRG Root X1；不关闭证书链验证和 hostname verification。
- 对 API、Release 页面、SHA 清单和 APK 的 HTTPS 重定向进行显式白名单验证；记录失败阶段、最终主机、Android API、TLS/DNS/timeout 异常类型，不记录 URL query 或原始敏感 URL。
- 保留 APK SHA-256 校验、v0.1.44 手机接力地址记忆及诊断发送优先策略。
- Android CI、正式签名证书/SHA-256 检查与目标电视实机验收分别记录，不混为一项。

## [0.1.44] - 2026-12-05

### 手机接力优先与诊断链路增强
- TV 在成功接收手机接力后，记住对端局域网 IP 与时间；发送 DEBUG 时仍扫描 NSD 服务，但优先尝试上次成功接力的手机，地址过期或不可用时回退到其他发现结果。
- 手动诊断扫描窗口延长至 6.5 秒，并等待异步 NSD 解析；临时持有 Wi-Fi 多播锁并在扫描结束后释放，不运行后台扫描。
- 诊断发送在收到第一个有效回执后即停止，避免同一份诊断信息发送到多个无关接收端。
- 增强发现服务、解析地址、TCP 连接、发送报告、回执校验的阶段性日志，并在报告中附加当前网络传输、验证状态、接口、DNS、最近成功接力手机地址/时间。
- 自维护 openhongguo SDK 在各 API 传输失败时记录脱敏 host/path、尝试序号、耗时、错误类型、DNS/超时分类与网络操作阶段；不记录查询参数、签名、原始匿名身份、Cookie、Token 或底层错误文本。
- TV 共享片库客户端的 deviceResets 明确设为 0，避免播放自动恢复意外轮换共享匿名身份；独立 MiniReel 播放身份仍按现有专用策略处理，手动更换入口保留。
- 开心果的“接收诊断”仍默认关闭，只有用户开启且 App 位于前台时才广播服务；没有改为常开或后台扫描。
- 更新检查在 GitHub API 发生 DNS/网络 IO 失败时，回退到 GitHub 官方 releases/latest 页面，并严格验证 HTTPS、官方域名、仓库路径及版本标签；发布资产仍走既有正式 Release URL 和 SHA-256 校验。新增 URL 解析回归测试。
- 新增单测覆盖接力 IP 优先级、旧 IP 回退、IPv6 地址标准化及 SDK 网络异常诊断脱敏。发布与实机验证尚待完成。

## [0.1.43] - 2026-12-04

### openhongguo v1.0.7：MiniReel 独立播放身份（保留 TV 空响应策略）
- Android Release 固定使用自有 `openhongguo v1.0.7`（commit `d4080728a1ee077ac776314e3a33b9d9b39b1146`），从该精确 commit 构建并校验 AAR。
- 诊断补丁基于已通过开心果 Android CI 的结构化 v1.0.7 patch，并保留 TV Next 的 VLC pipe 竞态压力测试。
- TV Next 专用适配：MiniReel 播放身份只在播放业务码 110001 时刷新；空 HTTP 200 不刷新独立 MiniReel 身份。新增 Go 回归测试锁定该行为；shared profile 的 `deviceResets=0` 继续不变。
- 保留电视焦点导航、播放器、CENC/Media3、收藏、历史、播放进度、手机接力和独立 applicationId。
- Android CI 需通过 Go SDK/mobile-core、App 单测、Lint、ABI/JNI、Universal APK、正式签名证书与 SHA-256 校验；电视实机播放仍需验收。

## [0.1.42] - 2026-12-04

- 设置页新增手动检查 GitHub 最新正式 Release，区分“已是最新版本”和“发现新版本”。
- 新版本可下载 Universal 正式签名 APK，先读取同一 Release 的 SHA-256 清单并进行本地校验；校验失败拒绝启动安装。
- 使用 Android FileProvider 将 APK 交给系统安装器；Android 8.0+ 未知来源授权不足时，先跳转本应用授权设置，需用户返回后再次确认安装。
- 不增加后台定时检查、自动下载或静默安装，全部更新步骤由用户手动触发。

## [0.1.41] - 2026-12-04

- 修复诊断页遥控器焦点目标异常：去除 Material 3 控件外层重复的 `.focusable()`，避免焦点落在装饰节点而非实际操作上。
- 统一诊断页控件的 TV 焦点状态：高对比金色背景/边框、阴影及轻微放大；分类卡片整卡可切换，焦点初始定位到第一类 DEBUG。
- 日志面板获得焦点时显示醒目边框，并支持遥控器上下键滚动；分类筛选、底部操作和弹窗按钮统一焦点反馈。
- 诊断数据采集、日志保留策略、脱敏及报告协议保持不变。

## [0.1.40] - 2026-12-04

- 新增应用/SDK/数据、播放、更新/安装三类独立 DEBUG 开关，全部默认关闭；按需事件驱动采集，不运行额外 DEBUG 轮询。
- 三类日志独立文件、独立容量上限和轮转策略；诊断页提供统一时间线、分类筛选、刷新、清空、复制和开心果手机推送。
- 复制/发送只包含当前开启的分类，并附带设备、Android、当前应用窗口 px/dp、densityDpi、SDK 状态和手动安装环境快照；日志脱敏并限制报告大小。
- 更新/安装 DEBUG 记录应用后台/返回、离开前版本、返回后版本比较和系统 MY_PACKAGE_REPLACED 广播；无法读取的厂商安装器内部状态明确标为不可见。
- 新增手动安装环境检测：本应用 REQUEST_INSTALL_PACKAGES 声明、未知来源授权状态、设置页面处理程序、APK 安装请求处理程序及可见 UserManager 限制。
- 播放 DEBUG 关闭时停止额外网络采样和诊断状态更新；播放器实时统计只在用户主动打开统计面板时进行采样。
- 主页侧栏改为可滚动导航列表，保留原按钮高度和遥控器焦点反馈，焦点移动时自动滚动，修复菜单底部按钮被挤压/隐藏。
- 保留匿名身份手动更换、诊断手机推送协议、收藏、历史、播放进度、设置、播放实验室及现有 SDK 播放策略。
- Android CI 负责 SDK Go/mobile-core、App 单测、Lint、ABI/JNI、Universal APK、正式签名与 SHA-256 检查；华为/TCL/小米/东芝实机仍需人工确认。

## [0.1.39] - 2026-12-04

- Release candidate: versionCode 40; formal Universal APK must pass the existing release-certificate and SHA-256 checks before publication.
- Upgrade the pinned SDK to openhongguo v1.0.6 (commit `f64f149b4a8dbd46f74a6879d52d14c3ebf207ba`); build a fresh local Android AAR from that exact commit.
- Align series-detail, short-ranking and danmaku request signing/metadata with the mapped native V5 routes; keep V3 signing restricted to the verified suggest route.
- Prefer the V5-signed VideoTab playback route, with bounded fallback to single, multi and legacy routes for eligible transient/server failures; re-sign each host attempt and do not fail over for auth, rate-limit, invalid-parameter or cancelled requests.
- Adapt the TV diagnostics patch to the v1.0.6 error metadata and playback order. Preserve TV's special rule: an empty HTTP 2xx body alone does not rotate the anonymous identity; explicit DEVICE_REJECTED and playback 110001 remain eligible under their existing limits.
- Keep manual identity-reset rollback, Android 6 / API 23 support, Universal APK, Media3/CENC, TV handoff and all local user data unchanged.
- CI still does not replace real-TV validation: verify first playback, episode switching, decoding and long-running memory behavior on target Toshiba, Xiaomi and Huawei TVs.

## [0.1.38] - 2026-12-03

- Release candidate: versionCode 39; formal APK is verified against the project's release certificate and SHA-256 before publication.

### openhongguo v1.0.5 与 TV 手动身份更换
- 正式构建固定使用自有 openhongguo v1.0.5（commit d8b8fcf706bcf711c43d6b29d4556096ca8f6e28）；保留 TV 专用保护：空 HTTP 2xx 响应不触发自动换身份，只允许明确 DEVICE_REJECTED 与播放业务码 110001 按原策略处理。
- 独立诊断页新增“更换匿名设备”，手动更换当前电视的匿名 profile；失败时 SDK 尝试恢复旧身份。
- 诊断报告记录手动更换的成功/失败，不输出完整匿名身份 ID、Token、Cookie 或签名 URL。
- 不删除电视收藏、观看历史、播放进度、缓存或设置。
- 自动化通过不等于电视实机播放验收；Android 6 老电视的编解码兼容与长时间播放仍需设备验证。

## v0.1.37 — 修复播放业务码 110001 的匿名身份轮换

- 电视端 SDK 升级到自有 openhongguo v1.0.4。播放接口遇到 HTTP 200 + 业务码 110001（未知异常/位置异常）时，按现有 deviceResets 上限重置匿名档案并重试。
- 保留 TV 的专用保护：普通 HTTP 200 空响应仍不触发匿名身份轮换；明确 DEVICE_REJECTED 仍按 SDK 原逻辑处理。
- 更新 TV SDK 补丁脚本，确保构建期不会覆盖或屏蔽共享 SDK 对 110001 的新处理，并保留对空响应的 TV 特殊行为。
- 版本升至 `0.1.37` / `versionCode 38`；正式构建固定 v1.0.4 tag/commit，执行 SDK 与 mobile-core 测试、App 单测、Lint、ABI、16 KB 对齐、签名和 SHA-256 检查。
- Mock/CI 通过只验证受控测试，不代表目标电视已实机恢复；仍需在东芝、小米与华为电视上验证首次播放和切集。

## v0.1.36 — 同步 openhongguo v1.0.3 兼容编码回退

- 正式发布候选：Android CI 完成 AAR 构建、单元测试、Lint、ABI/16 KB 对齐、签名证书与 SHA-256 校验后，由独立发布工作流上传 Universal APK、证书指纹和校验文件。

- 固定电视端 CI 和正式构建使用自有 `openhongguo v1.0.3`（commit `c38e6e063173845b3f65f8f294981a38d41321ba`），不再使用 v1.0.2。
- 新 SDK 读取播放模型中的 `fallback_api`，按上游兼容编码参数尝试备用流，并优先选择 H.264；ByteVC2/VVC-only 模型会明确回退，不再误报为有效画面。
- 保留 TV 专用匿名设备诊断补丁、Android 6.0/API 23 兼容、Media3/CENC、电视接力、播放实验室和现有用户数据。
- 版本升至 `0.1.36` / `versionCode 37`；CI 继续检查 SDK/mobile core、App 单测、Lint、ABI、正式签名、16 KB ELF/ZIP 对齐和 SHA-256。
- CI 通过不代表东芝、小米或华为电视的异常分集、硬件解码与长时间连续播放已完成实机验收。

## v0.1.35 — 同步 openhongguo v1.0.2
- 将电视端 CI 固定 SDK 源码从旧 commit 升级到自有正式 Release `v1.0.2`（`68fd4d23afd8f2688bae874b37ea1604b518cb79`）。
- 保留电视专用匿名设备诊断扩展；SDK 源码先执行 Go 与 mobile core 测试，再构建本地 Android AAR，之后执行 App 单元测试、Lint、Universal APK ABI/签名/SHA-256 检查。
- 同步 V5 播放请求参数、分集内容类型和设备画像签名逻辑；不更改电视 UI、媒体缓存和设备接力协议。
- Android 版本升至 `0.1.35` / `versionCode 36`。CI 成功后发布正式签名 Universal APK；真实电视播放、解码及长时间运行仍须实机验证。

## v0.1.33 — 启动图标只去黑底，保持原始画布

## v0.1.34 — 电视播放实验室与 RAM-only 预热
- 新增遥控器友好的播放实验室，支持兼容省心、均衡流畅、旗舰内存加速三档。
- 新增自动/手动 RAM 缓存预算、1–3 集预热深度、立即预取/结束前预取和真实缓存统计。
- 新增下一集资源预热与 RAM-only 视频正文预取；不建立视频正文闪存缓存。
- 增加配置与倍速触发阈值单元测试；仍需真实电视设备验证。

- 修正 v0.1.32 使用 128×128 紧凑透明图导致启动页果子视觉尺寸偏大、清晰度下降的问题。
- 从原来的 256×256 `tv_icon_launcher.webp` 生成启动专用透明 PNG，只透明化与画布边缘连通的近黑色背景像素；不缩放、不裁边、不重画，保留原果子在完整画布中的位置与比例。
- 仅 Android 12+ 系统启动页中心图标改用新资源；桌面/启动器图标、主页 LOGO 和系统启动背景策略不变。
- versionCode 34 / versionName 0.1.33。CI 成功后仍需在目标模拟器/电视确认实际显示。

## v0.1.32 — 启动画面使用透明底果子图标
- Android 12 及以上系统启动画面中间图标改用现有透明底 `tv_brand_mark.webp`，避免黑底 `tv_icon_launcher.webp` 在浅色系统启动画面中形成突兀方块。
- 使用 API 31 专用主题资源设置 `windowSplashScreenAnimatedIcon`，不指定 `windowSplashScreenBackground`，不更改应用启动器图标或主页 LOGO。
- versionCode 33 / versionName 0.1.32。最终构建、签名和发布状态以 Android CI 为准；启动背景与裁切以模拟器/电视实测为准。

## v0.1.31 — 按可视窗口动态处理季卡焦点边缘
- 用户实机指出：一行约显示 3 张季卡，第 4 季刚进入滚动窗口时右侧就被裁切，之后一直存在；因此问题不是只出现在整个列表最后一季。
- v0.1.30 的首尾数据项判断改为 LazyRow 当前可见项判断：当前可见的最左项以左边缘为缩放锚点，最右项以右边缘为缩放锚点，中间项中心缩放。焦点移动、滚动后会根据可见窗口重新计算。
- 保持原 220dp × 72dp 卡片、1.0625× 焦点倍率、14dp 起始留白、28dp 末端留白、字体与交互不变；不改 Logo、播放逻辑及其它页面。
- versionCode 32 / versionName 0.1.31。CI 通过后仍需电视实机验收第 4 季及后续卡片的右侧边缘。

## v0.1.30 — 为最后一季增加右端安全滚动空间
- 用户实机反馈：v0.1.29 已能稳定保留第一季焦点背景左侧，但最后一季右侧仍被裁切。
- 保留首季左侧锚点，把季卡 LazyRow 的 end contentPadding 从 14dp 增加到 28dp，为焦点滚动到末端提供额外实际留白；start 仍为 14dp，不改变已验证正常的第一季位置。
- 改用 itemsIndexed 的实际列表索引识别第一季和最后一季，分别锚定左侧/右侧；中间季仍中心缩放。卡片基础尺寸 220dp × 72dp、焦点倍率 1.0625×、字体、点击/焦点行为、数据与播放逻辑保持不变。
- versionCode 升至 31 / versionName 升至 0.1.30。Android CI 与电视实机最后一季右侧显示需分别验收。

## v0.1.29 — 针对详情季卡首尾裁切修正焦点缩放锚点
- 用户确认 v0.1.28 后，同系列季卡在季数很多、横向移动到列表末端时仍会截断焦点背景右侧，反向移到第一季时又截断左侧。
- 不再依赖该 LazyRow 的视口外扩。恢复常规 fillMaxWidth 测量与左右各 14dp 的原始 contentPadding，避免改变 LazyRow 的滚动视口和焦点自动滚动参考边界。
- 第一季的焦点底板缩放锚点改为左侧中点（TransformOrigin 0, 0.5），最后一季改为右侧中点（1, 0.5）；放大区域分别朝列表内部扩展，不再向可能被裁切的外侧伸出。中间季卡继续中心缩放。
- 保留季卡 1.0625× 背景倍率、72dp 高度、220dp 宽度、zIndex、文字层级、点击/焦点逻辑与季数选择行为；不改 Logo、播放器、播放逻辑或其他区域。
- versionCode 升至 30 / versionName 升至 0.1.29。必须通过 Android CI，并在电视上反复验证第一季→最后一季→第一季。

## v0.1.28 — 修复滚动焦点项边缘裁切
- 对滚动容器的绘制视口外扩，并在滚动内容内加入等量安全留白；焦点背景在第一项/最后一项获得焦点时不再依赖仅在起始位置有效的普通 contentPadding。
- 排行榜及其他筛选 FilterRow：视口左右各外扩 10dp、上下各外扩 3dp；父布局仍报告原尺寸，筛选按钮位置和点击范围不变。
- 详情页同系列季卡 LazyRow：左右视口各外扩 12dp，start/end contentPadding 改为 26dp，抵消视口扩展并保持原季卡基准位置与可用宽度。
- 主页海报/热搜 Adaptive 网格：左右视口各外扩 16dp，start 16dp / end 24dp 抵消扩展并保留原有 end 8dp 的有效留白，Adaptive 轨道宽度与列数不变；详情选集网格改用同一视口扩展工具，保持既有 12dp 外扩行为。
- 播放器控制横向滚动区增加左右 12dp、上下 4dp 的安全绘制空间，保留行高、控件基础尺寸与焦点组布局。
- 不调整焦点缩放倍率、非焦点外观、Logo、遥控焦点次序、点击范围、数据回调、播放逻辑或屏幕最终裁切。
- versionCode 升至 29 / versionName 升至 0.1.28；Android CI 与目标电视边缘焦点实测分别验收。

## v0.1.27 — 焦点比例校准与详情列表边缘裁剪修复
- 按焦点字号增幅分别校准八类背景倍率：导航栏 1.0588×；筛选 Chip、通用操作按钮和播放器按钮 1.0667×；季数卡片 1.0625×；选集数字 1.0556×；设置大按钮 1.0476×；主页海报 1.125×。焦点文字继续独立绘制，保持清晰。
- 详情页同系列 LazyRow 增加左右 14dp、上下 10dp 的视口内安全空间；选集 LazyVerticalGrid 增加左右 12dp、顶部 10dp 内边距并保留底部 24dp。
- 同系列季卡和选集卡片在获得焦点时提升绘制层级，使放大背景可覆盖相邻卡片；修复列表边缘放大被视口裁切的问题。
- 选集网格将视口横向扩展 12dp/侧，并以同等 contentPadding 抵消，使 Adaptive 列数和原始单元格宽度按扩展前的可用宽度保持不变；列表视口可容纳焦点背景外扩。
- 保持非焦点外观、既定字号、卡片基础尺寸、遥控焦点/点击行为和播放逻辑不变；仍需在目标电视实测各边缘焦点状态。
- versionCode 升至 28 / versionName 升至 0.1.27；以 Android CI 和电视实机验收结果为准。

## v0.1.26 — 主页海报焦点放大试验
- 仅在主页剧集海报获得焦点时放大底板和海报图约 12%；焦点标题 16→18sp、副标题 13→14sp，文字独立绘制，保持清晰。
- 焦点卡片通过绘制层级显示在相邻卡片上方，允许视觉覆盖邻居；不改变网格列数、非焦点卡片尺寸、原始网格占位或数据/点击逻辑。
- 保留原始海报素材与 2:3 比例；本轮不扩展到详情季数/选集、导航、播放器、设置或系统开关。
- versionCode 升至 27 / versionName 升至 0.1.26；需通过 Android CI 并在目标电视实测放大比例、焦点文字清晰度、相邻行覆盖和屏幕边缘裁切。

## v0.1.25 — 统一可点击控件的焦点视觉
- 将主页筛选 Chip、通用操作按钮、设置大按钮、详情页季数/选集按钮和播放器控制按钮统一应用焦点底板独立放大 1.08 倍（约 +8%）；保持原布局尺寸及遥控焦点/点击范围。
- 焦点文字独立绘制，不继承底板缩放；焦点态采用 Medium（500）字重并小幅增加字号：筛选/常用操作/播放器 16sp，季数信息 17/12/13sp，选集数字 19sp，设置项标题/说明/箭头 22/16/36sp。
- 主页导航保持 v0.1.24 已确认的 18sp / Medium。非焦点字体和状态、各区域颜色、描边、阴影、点击回调保持原有规则。
- 海报内容卡、系统开关、搜索输入、Logo、播放器状态机、自动隐藏计时和全屏画面校准不改。
- versionCode 升至 26 / versionName 升至 0.1.25；待 CI 与电视实机验收。

## v0.1.24 — 回调主页导航焦点字号
- 根据 v0.1.23 电视实机反馈，保留已确认清晰的 Medium（500）字重和底板 1.08 倍（约 +8%）视觉放大，只将焦点文字从 20sp 调整为 18sp。
- 焦点文字仍独立于底板缩放绘制；失焦文字保持 17sp，焦点底色、描边、阴影、按钮布局和遥控焦点范围均不变。
- 只调整主页左侧导航，不改筛选、普通操作、设置、播放器、Logo 或播放逻辑。
- versionCode 升至 25 / versionName 升至 0.1.24；待 CI 和电视实机验收。

## v0.1.23 — 主页导航焦点按钮放大测试
- 本轮仅调整主页左侧导航；筛选、普通操作、设置与播放器按钮保持不变。
- 焦点底板（背景、描边、圆角和阴影）独立放大 1.08 倍，约增加 8%；保留 46dp 布局尺寸与原遥控焦点区域，不推动其他导航项。
- 焦点文字由 17sp 增至 20sp，使用 Medium（500）字重；文字独立绘制，不受底板 1.08 倍变换影响。失焦文字保持 17sp，选中但失焦时沿用原字重规则。
- 保留金色焦点底、深色反色文字、描边和阴影；不改 Logo、页面布局、播放逻辑或全屏校准。
- versionCode 升至 24 / versionName 升至 0.1.23；需通过 CI 并在目标电视实测焦点视觉效果。

## v0.1.22 — 移除按钮焦点整体缩放，优化文字锐度
- 首页导航、筛选按钮、普通操作按钮、设置大按钮和播放器控制按钮取消获得焦点时的 1.025/1.035 倍整体图层缩放，避免文字被一起进行非整数倍变换。
- 保留金色焦点底、深色反色文字、描边、阴影、原有字号/字重、控件尺寸、导航逻辑与自动隐藏计时；不修改字体、配色和布局。
- 仅移除按钮焦点缩放；全屏界面/视频画面校准使用的 graphicsLayer 变换保持不变。
- versionCode 升至 23 / versionName 升至 0.1.22；CI 与电视实机锐度效果待验收。

## v0.1.21 — 放大主页透明底 LOGO
- 主页左上角沿用原版透明底红果 LOGO，仅将显示尺寸从 58dp 调整为 68dp（约增加 17%）。
- 不重绘、不替换 Logo 图片；桌面应用图标、TV banner、右侧字标、侧栏宽度、焦点导航和播放逻辑均不变。
- versionCode 升至 22 / versionName 升至 0.1.21；CI 构建及目标电视显示待验收。

## v0.1.20 — 恢复高光立体红果位图 LOGO（待 CI / 实机验收）
- 按用户提供的原始 PNG 制作两份栅格素材：主页 LOGO 保留透明背景；桌面 APP 图标将同一果形置于黑色圆角底板上并保留克制的边缘暖光。
- 保留原图的红橙渐变、绿色叶片、中心播放三角、高光与厚度感，不再使用矢量路径重新描画；TV banner 不改。
- 不修改页面排版、控件焦点、播放逻辑或遥控自动隐藏规则；versionCode 升至 21 / versionName 升至 0.1.20。
- Android CI 与目标电视上的实际图标/主页显示仍需分别验收。

# 更新日志

## v0.1.19 — 圆角反馈修整与透明主页 LOGO（待 CI / 实机验收）
- 为导航、筛选、内容卡片、季卡、选集、设置操作及播放器控制项添加与其圆角形状一致的交互裁剪，避免矩形反馈从按钮轮廓后方露出。
- 桌面应用图标保留原设计，仅将图形整体等比例缩小约 10%；主页左上角改用透明底独立果形素材，显示尺寸为 58dp。
- 不修改 TV banner、播放器状态机、焦点导航及自动隐藏计时；版本提升至 versionCode 20 / versionName 0.1.19。
- Android CI 与目标电视实机焦点效果待验收。

## v0.1.18 — 纯黑底发光品牌图标（待 CI / 实机验收）
- Android 应用图标与主页左上角 LOGO 统一使用同一张新图：纯黑背景、发光渐变果形与叶片，保留中心播放三角；放大主体比例，减少无意义的外侧黑边/方框感。
- 仅更换既有 `tv_icon_launcher.webp` 资源；Manifest 引用和首页复用关系不改，TV banner 暂保持原素材，避免扩大本次修改范围。
- 沿用 v0.1.17 已完成的播放器确认键焦点、详情页续播/选集焦点定位和季卡排版，不改播放状态机及自动隐藏策略。
- 升级至 versionCode 19 / versionName 0.1.18；同步 Android CI 产物名、正式签名 Release、SHA-256、HANDOFF 与累计开发日志。CI 通过不等于电视桌面实际裁切效果已验收。

## v0.1.17 — 遥控焦点定位与季卡排版（待 CI / 实机验收）
- 修正 v0.1.16 首轮 CI 暴露的 Compose 按键 API 编译错误；以页面内一次性焦点进入锁抑制按键自动重复，不再依赖不受支持的 nativeKeyEvent。
- 播放器菜单隐藏时，按遥控器确认键召出菜单后将焦点置于首个播放/暂停按钮；菜单召出仍为 3 秒，切集 500ms、普通快退/快进 3 秒、控制栏操作 5 秒的计时规则保持不变。
- 详情页剧集加载后默认聚焦“继续播放”；从左侧操作区向右进入选集，滚动并聚焦观看历史中的续播集，当前季没有对应记录则落在第 1 集。
- 同系列季卡加宽到 220dp，第一行并排显示季标签与完整总集数，第二行显示省略处理的季标题。
- 图标与 TV 横幅保持 v0.1.15 素材；本版不修改图片资源，不重写播放状态机或自动隐藏策略。
- 升级至 versionCode 18 / versionName 0.1.17；同步 CI artifact、正式签名 APK、SHA-256 与 Release 工作流。CI 通过不等于电视实机验收。

## v0.1.16 — 长辈友好焦点定位与季卡排版（首轮 CI 编译失败，未正式发布）
- 播放器菜单隐藏时，按遥控器确认键召出菜单后将焦点直接置于首个播放/暂停按钮；菜单召出仍为 3 秒，切集 500ms、普通快退/快进 3 秒、控制栏操作 5 秒计时未改。
- 详情页剧集加载后默认聚焦“继续播放”；从左侧操作区向右进入选集，会滚动并聚焦到观看历史中的续播集，当前季没有对应记录则落在第 1 集。
- 同系列季卡加宽到 220dp，第一行并排显示季标签与完整总集数，第二行显示被省略处理的季标题，避免总集数因卡片高度/行数被裁掉。
- 图标与 TV 横幅保持 v0.1.15 已确认的素材，本版本不修改图片资源、不重写播放状态机或自动隐藏策略。
- 升级至 versionCode 17 / versionName 0.1.16；同步 CI artifact、正式签名 APK、SHA-256 与 Release 工作流。CI 通过不等于电视实机验收。

## v0.1.15 — 恢复第二款原始图标底稿（待 CI / 实机验收）
- 从之前保存的九款设计底稿中找回第二款 Glossy Fruit Play Icon，以原始图像作为应用图标素材，不再用矢量路径临摹。
- 首页 LOGO 直接加载同一原始图形；TV banner 使用同一版式与原始标志，保留深色圆角底、角边微光、果形环带的原始渐变与光泽。
- Manifest 改为直接引用 WebP 素材资源，避免矢量重绘出现图形变形、颜色偏差或丢失立体光影。
- 保留 v0.1.14 的详情页标题、“同系列”、“选集”暖白字与失焦后去除常驻金边修复。
- 升级至 versionCode 16 / versionName 0.1.15；同步 CI 产物、正式签名与 Release 工作流文件名。实际电视显示仍需验收。

## v0.1.14 — 恢复暗色品牌图标并修正焦点/文字颜色（待 CI / 实机验收）
- 应用图标与 TV banner 恢复黑色/深石墨底和边角低亮度霓虹效果，继续使用原生 VectorDrawable，不依赖位图资源。
- 恢复旧版红果主体，X/Y 使用同一缩放比例；不再沿用横向拉长的果形播放丝带。
- 根 Surface 显式提供暖白默认内容色；详情页标题、“同系列”和“选集”明确使用暖白，避免深色背景上显示黑字。
- 导航、筛选、选季、选集和常用按钮：金色描边只出现在真实焦点状态，已选中但失焦时回到深色抬升面板，不再整排显示金边。
- 升级至 versionCode 15 / versionName 0.1.14；同步 CI 产物名、正式发布工作流和交接文档。CI 成功仍不等于电视实机验收。

## v0.1.13 — 修复图标资源解析与启动闪退（CI/正式发布通过；实机启动仍需验收）
- 移除 v0.1.12 新加入的 WebP 图标依赖。系统应用图标、首页品牌图标、TV banner 全部改为 Android 原生 VectorDrawable，避免图标和首页启动时加载同一位图资源导致解析失败。
- 使用矢量路径绘制冰青底与红橙金果形播放标志：首页 LOGO 与 Manifest 应用图标统一引用 `tv_icon`；TV banner 也不再依赖位图。
- 版本升级至 versionCode 14 / versionName 0.1.13；需重新通过 CI 和正式签名发布后再安装验证。


## v0.1.12 — 渐变品牌与焦点/播放器行为统一（待 CI / 实机验收）
- 桌面图标和电视横幅统一采用高明度冰青渐变底、红橙金渐变果形播放标志；首页左上角复用同一图形并加“红果 TV”字标。
- 导航、排行榜筛选、详情季/选集、设置和常用操作按钮统一焦点行为：只有当前获得遥控焦点的控件使用琥珀金填充和深色文字，失焦后回到深色面板、浅色文字；移除刺眼的白色粗框和长期残留的金色底。
- 将详情、搜索、诊断、设备操作按钮统一为 TV 专用焦点组件，正常态不再默认使用金色实底；检查深色背景的标题、正文和说明文字，避免失焦/选中状态误用黑色。
- 播放器恢复 v0.1.10 分场景菜单隐藏策略：切集 500 毫秒，普通召出与快退/快进 3 秒，进入/操作控制栏 5 秒；焦点按钮不再延长为 12 秒。
- 诊断按钮纳入播放控制同一焦点组；上下/左右方向键不再被根层错误消费，修复焦点停在诊断项无法离开的情况；播放器按钮最小宽度改为 88dp、高度 46dp，减轻控制栏拥挤。
- 版本升级至 versionCode 13 / versionName 0.1.12，CI 产物/签名校验/正式 Release 文件名同步更新。构建与电视实机焦点效果待验收。


## v0.1.11 — 影院石墨主题与长辈友好播放器遥控（待 CI / 实机验收）
- 全局主题统一为深石墨、墨蓝灰、抬升面板、古铜金与琥珀金；普通文字改用暖白、辅助文字改用雾灰，取消首页/设置中混用荧光绿与亮黄的视觉冲突。
- 导航、筛选、季数、选集、设置和接力等控件统一使用琥珀色焦点底与暖白粗描边；画面校准页的遥控焦点也改用琥珀金，保留测试图上的红色边界标记。
- 播放菜单打开时自动聚焦“播放/暂停”，OK 不再意外先暂停；左右键直接在菜单按钮间移动，上下键在菜单聚焦时不再跳出控制区。
- 播放器菜单按钮改为大尺寸高对比控件：琥珀底、暖白粗描边、深色文字及轻微放大；每次移动焦点都会续期菜单。
- 菜单无操作自动收起时间由 5 秒调整为 12 秒，便于视力较弱或操作较慢的用户辨认与选择。
- 版本升级至 versionCode 12 / versionName 0.1.11；CI APK、校验文件和 Artifact 命名同步升级。仍需 CI 构建及目标电视遥控器实机验收。

## v0.1.10 — 四边独立校准与高对比测试图（待 CI / 实机验收）
- 设置页改为电视遥控器友好的分层菜单：设备接力直接开关；界面校准、视频画面校准分别进入独立页面。
- 两个校准页面使用全屏高饱和色彩测试图、粗白/黑双边框、红色角标、九宫格和圆形中心参考；遥控器选中按钮时使用亮红底、白色 5 dp 外框和轻微放大。
- 先以 5 个百分点为步进进行 70%–100% 等比例缩放，再将上、下、左、右边缘分别向外扩展；每次扩展 0.5% 的屏幕尺寸，只影响被选中的一条边，不再平移整个矩形。
- 界面和视频参数分别保存、即时生效；每项可以单独重置，主设置页另有全部重置。设置页与校准操作页保持固定大小，便于误操作后恢复。
- 新增独立边缘几何的单元测试。CI、正式签名、APK 与实际电视边缘效果仍需验收。

## v0.1.9 — 老电视画面校准（待 CI / 实机验收）
- 设置页增加“界面校准”：以 5 个百分点为步长缩放整个界面，以遥控器按钮每次移动 8 dp，范围限制为水平/垂直各 ±120 dp。
- 设置页增加“视频画面”：单独缩放视频画面（70%–160%）并水平/垂直平移，播放控制栏与诊断面板保持独立；所有参数即时保存，可分别恢复默认。
- 为视频画面使用可变换的 TextureView 渲染表面，维持视频宽高比例；缩小可能出现黑边，放大时可能裁切边缘。旧电视性能和具体视频渲染需实机验收。
- 新增 DisplayCalibration 边界与默认值单元测试；完整构建、签名和 Release 以 Android CI 结果为准。

## v0.1.8
- 按开心果 Android 的诊断面板完整补齐 Connection Speed、Network Activity、Buffer Health 三条图，统一字号、颜色、曲线/柱形样式与扫描游标。
- 保留 v0.1.7 的 SDK VLC 管道竞态修复。


## v0.1.7 — 播放诊断图形与 VLC 管道稳定性
- Stats for nerds 网络活动图参照开心果 Android 实现调整：固定 20 秒时间窗口、40 个 500ms 采样槽、固定参考刻度、平方根高度映射、分档颜色和动态扫描线。
- 保留现有分辨率、编码器、解码器、码率、网络状态、缓冲和掉帧诊断字段。
- 修复自维护 openhongguo SDK 的 VLC 管道播放完成信号竞态；播放器正常读完流时不再因 goroutine 调度时序被误判为提前停止。
- 增加 25 次连续 VLC 管道回归测试；Android CI 重新执行 SDK Go 测试、应用单元测试、Lint、ABI、APK、正式签名与 SHA-256 检查。
- 版本提升至 0.1.7 / versionCode 8。

## v0.1.6
- 新增系列剧的“同系列”季数栏：进入任意一季，详情页即可查看同系列其他季，当前季高亮，显示每季标题与集数。
- 支持遥控器在季数栏中选择已上线季，直接切换到对应季的详情和选集，不必返回搜索/首页再找。
- 即将上线或暂时没有分集的季仍显示在系列列表中，但禁用点击，避免进入空页面。
- 将季列表加载状态改为 Compose 可观察状态，详情页可正确呈现季数信息加载中的状态。
- 延续 v0.1.5 封面 URL 回退与诊断修复；版本提升至 0.1.6 / versionCode 7。

## v0.1.5
- 修复 TV 封面加载：恢复旧 TV 客户端验证过的 ByteDance CDN JPEG URL 回退（`~tplv-obj.image` → `~tplv-noop.jpeg`），覆盖 novel-pic / novel-static 地址，并保留原始签名 URL 作为后备。
- HTTP 封面请求增加明确的 User-Agent、图片格式协商与重定向跟随；单个候选下载/解码失败后继续尝试下一候选。
- 清理无法解码的磁盘缓存；检查 JPEG 压缩/缓存替换是否成功；限制异常大的封面响应。
- Android 诊断报告加入封面成功/失败计数和最近失败原因。
- 增加封面 URL 回退规则单元测试；版本提升到 0.1.5 / versionCode 6。


## v0.1.4 — Android 6.0 / API 23 统一兼容（最终发布候选；CI 与实机验收分开）

- 将唯一 Universal APK 的 minSdk 从 API 28 降至 API 23，目标覆盖 Android 6.0 及以上电视；不拆分 Legacy / Standard 两套代码。
- 启用 Core Library Desugaring（desugar_jdk_libs 2.1.5），使睡眠定时器与手机诊断使用的 java.time.Instant 可在 API 23 上运行。
- 为 API 23-27 增加 BitmapFactory 封面解码及常见图片格式协商回退；历史/收藏文件使用同目录 File.renameTo 原子替换；电视发现服务的 resolving 集合改用 API 23 可用的同步集合。
- Android CI 新增对实际生成 APK Manifest 最低 SDK 的断言，要求 sdkVersion 为 23；如传递依赖要求更高 API 或 Manifest 合并抬高门槛，构建将明确失败。
- 保持现有 Media3 1.11.1、自维护 openhongguo AAR、ABI 与播放逻辑，不为降低安装门槛而替换播放器。
- API 23 的安装兼容性不等同于 DRM、编码器或硬件解码能力；小米 E55A、东芝 75U6900C 仍需分别实机安装和播放验收。

## v0.1.3 — 播放空响应恢复与 SDK 构建一致性（待 CI / 实机验收）

- 修复只升级官方 Maven SDK、却漏掉开心果已完成的空响应恢复逻辑的问题。
- Android CI 固定检出 `xiaobei206/openhongguo@1e9334185a46033bcc4e3e30fc41f649958b1389`，运行 Go 与 mobile core 测试、应用诊断补丁并编译本地 AAR；应用 APK 明确使用该 AAR。
- V5 播放 POST 返回 HTTP 200 空响应时，优先使用同一匿名设备身份发起签名、无请求体的 `video_tab` GET；保留当前分集校验与旧接口兼容回退。
- 没有指定自维护 AAR 时，Gradle 拒绝执行 APK 打包任务，避免再次发布未包含修复的包。
- 增强 SDK 构建期诊断；只记录去 query 的接口路径、状态码、响应字节数和脱敏设备指纹，不记录原始设备标识、Cookie、Token、签名或完整响应体。
- 本版本的 CI 结果和目标电视实机播放均需分别验证。

## v0.1.2 — 电视搜索与播放遥控体验（已正式发布）
## v0.1.2 — 电视搜索与播放遥控体验（已正式发布）

- 搜索页在输入框为空时显示开心果原有的分组热搜榜，保留排名、封面、热度/搜索指数和集数信息；支持遥控器焦点选中后进入详情。
- 新剧上线日期按钮使用开心果的日期标签规则：今天、明天、昨天或“月日”，不再并排显示完整年月日数字；筛选仍使用原始日期值。
- 播放页按电视遥控器习惯处理：隐藏菜单时左右快退/快进 10 秒、上下切换剧集；OK 唤出菜单，菜单显示时再按 OK 执行播放/暂停；菜单超时后不保留控制按钮。
- 菜单首次唤出后无操作约 3 秒隐藏；操作控制按钮后约 5 秒隐藏；切集后约 0.5 秒隐藏；快进/快退提示短暂显示。
- 在播放菜单增加中文“播放诊断”开关；左上角英文 STATS FOR NERDS 悬浮面板显示视频/音频编码、解码器、分辨率、帧率、码率、网络状态、丢帧数和播放位置。诊断面板独立于菜单显示。
- 返回键采用两步退出保护；失败状态保留重试入口。真实遥控器焦点、按键重复和视频解码仍需电视实测。
- 正式发布：[v0.1.2 Release](https://github.com/xiaobei206/hongguoTV-next/releases/tag/v0.1.2)。Android CI 的单元测试、Lint、Debug APK、三种 ABI 检查、正式签名 APK 和证书/SHA-256 校验全部通过。

## v0.1.1 — 播放兼容性与接力设置（已正式发布）

- 升级 openhongguo 到 0.4.1，修复 0.4.0 在 2026-11-23 起因签名设备环境值不匹配导致的播放模型 HTTP 200 空响应。
- 增加可持久保存的“设备接力（手机投屏）”开关，新安装默认开启；关闭后不再广播 NSD 发现服务，也不接收接力任务。
- 在播放失败界面提供重试入口；检测到匿名设备受限时，可直接刷新匿名设备并重试。

## v0.1.0 — 初始化与核心迁移（已正式发布）

### 已提交的实现
- 创建独立 Android TV 工程与 `com.xiaobei206.hongguotvnext` applicationId。
- 加入 Compose TV 主导航与页面：推荐、排行榜、新剧、搜索、收藏、历史、详情/选集、播放、接力、诊断和设置。
- 迁移开心果的数据模型、Feed 分页、持久化存储、播放状态机、封面缓存、Media3、CENC、播放诊断及核心单测。
- 迁移旧 TV 的接力服务与手机诊断发送端，保留 `_hongguotv._tcp.`、协议版本 1 和请求/响应字段，并新增协议单元测试。
- 加入播放时取消待处理 Feed 请求与封面下载的基础资源隔离。
- 配置根目录发布签名读取、私密文件忽略规则和 GitHub Actions 构建工作流。
- 为 Media3 使用位置补充 AndroidX Lint 可识别的 opt-in 标注；修正不完整签名配置不阻断 Debug 开发，但拒绝无正式签名的 Release 打包。该修复仍待 CI 复验。
- CI 测试、Lint 拆成独立步骤并加入 Gradle 缓存。
- 按自用项目要求，在仓库根目录实际加入独立 `hongguoTV-next-release.jks` 与 `signing-secrets.txt`，并令 CI 优先使用根目录这两份文件产生正式签名 Release Artifact。
- CI 要求 Universal APK 实际包含 x86_64、arm64-v8a、armeabi-v7a 三种 ABI 的 native libraries，且每种 ABI 均包含 openhongguo 的 libgojni.so。

### 验证状态
- CI #20 已通过单元测试、Lint、Debug 构建、ABI 原生库检查、正式签名 Release 构建及证书/SHA 验证；产物见 [Actions #20](https://github.com/xiaobei206/hongguoTV-next/actions/runs/45346930533)。
- v0.1.0 已有正式 GitHub Release：[查看发布页](https://github.com/xiaobei206/hongguoTV-next/releases/tag/v0.1.0)。CI 成功不等于真机播放、遥控器和手机接力已验证。

## v0.1.35 release candidate verification

- openhongguo v1.0.2（commit `68fd4d23afd8f2688bae874b37ea1604b518cb79`）SDK Go tests、Android AAR build、App unit tests、Android Lint、test APK、ABI inspection、正式签名 APK build 和证书/SHA-256 检查均通过（Android CI run `46893653687`）。
- 通过后发布 Universal signed APK、证书信息和 SHA-256；Android 自动化成功不等于电视实机播放验收。
