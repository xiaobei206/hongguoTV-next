## 当前正式版本：v0.1.67 · OpenHongGuo SDK v1.1.3

- 修复方案 A 在暂停/切后台超过一次轮询间隔后丢失队列等待器的问题；暂停、缓冲时等待器保留，恢复播放后按有效片尾提前量入队。
- 统一 near_end 队列提前量和状态文案，避免下一集同时被 RAM 正文预取与 Media3 队列读取；跨季切入时回收旧季预热 URI。
- 保留自有 OpenHongGuo v1.1.3、CENC/Range、Media3、API 23、NYHS-360A 定向 SurfaceView/同步队列策略及正式签名校验。真实电视连续播放仍需目标设备验收。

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
