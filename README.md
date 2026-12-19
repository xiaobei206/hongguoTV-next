## 当前候选版本：v0.1.73 · OpenHongGuo SDK v1.1.3

- 老电视画幅/解码：默认 100% 画幅优先 SurfaceView，可切换强制 TextureView；播放中可锁定自动、9:16 或 16:9，单清晰度资源会提示而不是假装已切换。
- 降低缓存热路径成本：封面和首页推荐纯 RAM，视频缓存优先使用连续 Range 区间并按需启用稀疏 BitSet；CENC 复用线程本地 8 KiB scratch。
- 历史心跳延后写盘，暂停、切集和生命周期退出时落盘；保留收藏、会话及设置文件的同步写入保护。播放实验室增加后台预热总开关，默认开启。

- 修复片尾位置入站后在首个 Playing 状态前直接进入 STATE_ENDED：当前集先安全回退一次；末集异常结束不再停留在 Buffering，手动重播恢复当前剧集身份。
- 服务端把接力开关、前后台、监听器和在途回执收口到同一同步边界；关闭开关/离开前台立即取消等待中的接力，并保留已清洗的 transferId 与准确失败原因。
- 电视出站接力在进度为 NaN/零时回退同集历史，在片尾夹紧位置，并对发送中遥控器同帧连按做同步防重。
- 更新检查改为可中断 IO，自检关闭后不再开始新排队解析。实机仍需验证错误弹窗接力、片尾最后一秒以及遥控器快速连按。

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
