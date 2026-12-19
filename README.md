## 当前候选版本：v0.1.75 · OpenHongGuo SDK v1.1.3

- **版本目标**：`0.1.75` / `versionCode 77`；保留 Android 6 / API 23、Universal 三 ABI、默认 1080P、单 ExoPlayer 方案 A 和既有接力协议。
- **Android 6 安装器**：API 23 优先 `file:// → content:// → PackageInstaller session`；API 24+ 仍为 `content:// → session`。不按电视品牌硬编码。
- **手动导出常驻**：只要本地还留有 SHA-256 复核通过的更新 APK，“导出已校验安装包”就持续可见；API 23–28 优先公共 Download，失败时用系统文件选择器。
- **临时副本回收**：升级后清理过期 external-cache APK 副本；复制新安装/导出副本后，清理同目录其他旧 APK 与 `.copying` 文件。
- 本轮不改播放、RAM 缓存、CENC、接力协议、GitHub HTTPS/重定向白名单或正式签名配置。最终发布状态以 v0.1.75 Android CI、签名/证书与 SHA-256 校验及正式 Release 页面为准。

### v0.1.74 已正式发布

- 修复 RAM 缓存预算在瞬时内存压力下可能永久锁死为 0 的问题。
- 修正首页纯内存推荐文案，并在冷启动、校准和渲染模式修改时及时同步 surface 诊断。

### v0.1.73 已正式发布

- 默认画幅优先 SurfaceView，可设置强制 TextureView；支持自动、9:16、16:9 比例锁定和视频四边校准。
- 封面与首页推荐纯内存；视频缓存连续 Range 优先、稀疏 Range 才升级 BitSet；CENC 复用线程本地 8 KiB scratch。
- 播放历史心跳延迟写盘；播放实验室增加预热总开关；保留 API 23、三 ABI、默认 1080P 与单播放器方案 A。

### v0.1.71 历史修复摘要

- 修复接力/续播在首个 Playing 状态前直接进入 STATE_ENDED 时的片尾回退，并防止末集异常结束卡在 Buffering。
- 接力服务统一处理开关、前后台、监听器和在途回执；电视出站接力修正 NaN/零进度回退、片尾夹紧及遥控器快速连按防重。
- 更新检查支持可中断 IO，自检停止后不再启动新排队解析。
### v0.1.67 候选修复

- 兼容 Android 6.0 上可能出现的 mDNS TXT 属性缺失：不再将服务名当作设备 UUID；通过服务名过滤本机。
- 仅当手机 UUID 缺失时，先发不触发播放的身份探测，再提交真实播放任务；无型号时以服务名后缀和 IP 标识目标。

<p align="center">
  <img src="app/src/main/res/drawable-nodpi/tv_brand_banner.webp" alt="红果 TV Next" width="640">
</p>

<h1 align="center">红果 TV Next</h1>

<p align="center">
  <strong>为电视而生，让找片和观影更顺手。</strong>
</p>

<p align="center">
  <a href="https://github.com/xiaobei206/hongguoTV-next/releases/latest">下载最新正式版</a>
  ·
  <a href="https://github.com/xiaobei206/hongguoTV-next/releases">全部版本</a>
</p>

---

红果 TV Next 是一款面向 **Android TV** 的独立影视浏览与播放客户端。它围绕电视大屏和遥控器重新整理了从内容发现、选集到播放的日常流程，让你坐在沙发上，也能轻松找到想看的内容，并接着上次的进度继续观看。

## 看电视，操作就该简单

- **遥控器优先**：为方向键和确认键设计清晰的焦点移动与操作反馈，不依赖触屏。
- **找内容更直接**：推荐、排行榜、新剧、搜索、详情和选集，一套流程完成浏览与播放。
- **观看记录会保留**：收藏、历史、播放进度和个人设置在本机保存，打开应用即可继续。
- **播放体验可调整**：提供播放实验室，可按设备情况调整预热与内存策略。
- **电视手机可协作**：支持局域网设备接力，让手机与电视之间的观影操作更方便。

## 安装

**[前往下载最新正式版](https://github.com/xiaobei206/hongguoTV-next/releases/latest)**

下载 Universal APK 后安装到 Android TV 即可。项目兼容目标为 **Android 6.0（API 23）及以上**，一个安装包覆盖 `arm64-v8a`、`armeabi-v7a` 和 `x86_64`。

> 系统版本满足要求不代表每台电视都支持相同的视频编码、清晰度或 DRM。实际播放能力仍取决于电视硬件、系统组件和内容本身。

## 项目定位

红果 TV Next 是独立开发的新一代电视端客户端，与旧版 [hongguoTV](https://github.com/xiaobei206/hongguoTV) 分开维护。它使用独立应用标识，可与旧版并行安装。

---

<p align="center">
  <sub>红果 TV Next · Android TV</sub>
</p>
