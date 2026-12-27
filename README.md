<div align="center">

<img src="assets/icon.png" width="108" alt="MuoniumPlayer">

# MuoniumPlayer

**把音乐装进 Minecraft。**

<sub>*A full-featured in-game music player for Minecraft — NetEase Cloud Music, QQ Music, Kugou, Qishui, YouTube Music, Bilibili, Spotify, Apple Music. Word-by-word lyrics, 3D world lyrics, radio & podcasts, ViPER audio effects, scene acoustics, gapless automix, listen-together rooms. Fabric / Forge / NeoForge, Windows / Linux / macOS / Android.*</sub>

一个 Minecraft 客户端 Mod：手机音乐 App 般的播放器、逐字歌词、灵动岛、一起听房间、无缝切歌 —— 全部画在游戏里，不弹浏览器、不切窗口。<br>
纯客户端，普通服务器**不用装任何东西**。

[![版本](https://img.shields.io/badge/%E7%89%88%E6%9C%AC-3.1.0-e44050?style=flat-square&labelColor=2b2b33)](https://melodifymc.cc.cd/download)
[![下载](https://img.shields.io/badge/%E4%B8%8B%E8%BD%BD-melodifymc.cc.cd-e44050?style=flat-square&labelColor=2b2b33)](https://melodifymc.cc.cd/download)
[![MC 百科](https://img.shields.io/badge/MC%E7%99%BE%E7%A7%91-class%2F30544-3d8528?style=flat-square&labelColor=2b2b33)](https://www.mcmod.cn/class/30544.html)
[![Minecraft](https://img.shields.io/badge/Minecraft-1.7.10%20%7C%201.20.1%20%7C%201.21.1%20%7C%201.21.10%20%7C%201.21.11%20%7C%2026.1.2%20%7C%2026.2%20%7C%2026.3%20%7C%2026.4-3d8528?style=flat-square&labelColor=2b2b33)](#支持的版本)
[![加载器](https://img.shields.io/badge/%E5%8A%A0%E8%BD%BD%E5%99%A8-Fabric%20%7C%20Forge%20%7C%20NeoForge-7a4fd0?style=flat-square&labelColor=2b2b33)](#支持的版本)
[![Java](https://img.shields.io/badge/Java-17%20%7C%2021%20%7C%2025-e08a1e?style=flat-square&labelColor=2b2b33)](#支持的版本)
[![平台](https://img.shields.io/badge/%E5%B9%B3%E5%8F%B0-Windows%20%7C%20Linux%20%7C%20macOS%20%7C%20Android-2f7fd0?style=flat-square&labelColor=2b2b33)](#全平台)

[![Stars](https://img.shields.io/github/stars/zihe114514/MuoniumPlayer-multiversion?style=flat-square&label=%E6%98%9F%E6%A0%87&labelColor=2b2b33&color=e44050)](https://github.com/zihe114514/MuoniumPlayer-multiversion/stargazers)
[![最后提交](https://img.shields.io/github/last-commit/zihe114514/MuoniumPlayer-multiversion?style=flat-square&label=%E6%9C%80%E5%90%8E%E6%8F%90%E4%BA%A4&labelColor=2b2b33&color=606a7a)](https://github.com/zihe114514/MuoniumPlayer-multiversion/commits/main)
[![许可](https://img.shields.io/badge/%E8%AE%B8%E5%8F%AF-Apache--2.0-4a9e5c?style=flat-square&labelColor=2b2b33)](LICENSE)

<a href="https://qm.qq.com/q/uNHkCoTusU"><img src="https://img.shields.io/badge/QQ%20%E7%BE%A4-27635246-%2312b7f5?style=for-the-badge&labelColor=%2312b7f5&color=%232b2b33" alt="QQ 群 27635246"></a>

<sub>技术问题、玩法交流、抢先看新版本 —— <a href="https://qm.qq.com/q/uNHkCoTusU">点此加群</a></sub>

[演示](#演示) &nbsp;·&nbsp; [音源](#10-个聚合音源一个播放器) &nbsp;·&nbsp; [LX 脚本](#lx-自定义脚本音源) &nbsp;·&nbsp; [音效](#音效系统蝰蛇音效--jamesdsp--场景声学) &nbsp;·&nbsp; [一起听](#一起听与-irc) &nbsp;·&nbsp; [汽水](#汽水音乐用你自己的会员听完整版) &nbsp;·&nbsp; [版本](#支持的版本) &nbsp;·&nbsp; [安装](#安装三步装好) &nbsp;·&nbsp; [赞助](#赞助)

</div>

---

## 演示

<table>
<tr>
<td width="50%" valign="top">
<a href="assets/videos/欢迎.mp4"><img src="assets/previews/欢迎.gif" width="100%" alt="首启欢迎"></a>
<div align="center"><sub><b>首启欢迎</b> —— 彩虹描字，一个字母一个字母写出来<br><a href="assets/videos/欢迎.mp4">完整视频 0:14</a></sub></div>
</td>
<td width="50%" valign="top">
<a href="assets/videos/全屏歌词展示.mp4"><img src="assets/previews/全屏歌词展示.gif" width="100%" alt="全屏歌词"></a>
<div align="center"><sub><b>全屏歌词</b> —— 十种排版样式，每种带独立参数<br><a href="assets/videos/全屏歌词展示.mp4">完整视频 0:47</a></sub></div>
</td>
</tr>
</table>

<a href="assets/videos/3D歌词展示.mp4"><img src="assets/previews/3D歌词展示.gif" width="100%" alt="3D 世界歌词"></a>

<div align="center"><sub><b>3D 世界歌词</b> —— 逐字字形画进游戏世界，不再被框在 GUI 里　·　<a href="assets/videos/3D歌词展示.mp4">完整视频 2:07</a></sub></div>

<br>

<table>
<tr>
<td width="50%" valign="top">
<a href="assets/videos/自动换源展示.mp4"><img src="assets/previews/自动换源展示.gif" width="100%" alt="自动换源"></a>
<div align="center"><sub><b>自动换源</b> —— 灰歌跨平台匹配替身流，毫秒级亮起<br><a href="assets/videos/自动换源展示.mp4">完整视频 0:58</a></sub></div>
</td>
<td width="50%" valign="top">
<a href="assets/videos/心象歌词展示.mp4"><img src="assets/previews/心象歌词展示.gif" width="100%" alt="心象词云"></a>
<div align="center"><sub><b>律动词云·心象</b> —— 逐字飞散、聚拢、有序落位<br><a href="assets/videos/心象歌词展示.mp4">完整视频 0:29</a></sub></div>
</td>
</tr>
<tr>
<td width="50%" valign="top">
<a href="assets/videos/绘光歌词效果展示.mp4"><img src="assets/previews/绘光歌词效果展示.gif" width="100%" alt="绘光歌词"></a>
<div align="center"><sub><b>绘光歌词</b> —— 逐字贝塞尔飞行与回溯径迹<br><a href="assets/videos/绘光歌词效果展示.mp4">完整视频 1:34</a></sub></div>
</td>
<td width="50%" valign="top">
<a href="assets/videos/手机版效果展示.mp4"><img src="assets/previews/手机版效果展示.gif" width="100%" alt="手机版"></a>
<div align="center"><sub><b>手机版</b> —— 安卓启动器上的完整体验<br><a href="assets/videos/手机版效果展示.mp4">完整视频 4:17</a></sub></div>
</td>
</tr>
</table>

> 上方为自动循环的动图预览，点任意一张可播放完整视频（H.264 MP4，单条均在 30 MB 内）。

---

## 功能

### 3.1.0 更新

这次更新的两大重点是 **3D 歌词性能大幅优化** 和 **本地资料库全面升级**。

**IRC 服务器已迁移。** 由于有人对我们实施勒索，我们更换了 IRC 服务器。使用 IRC 或好友房间的玩家，请和好友一起更新到 3.1.0。新版已内置 IRC，无需单独安装。

#### 3D 歌词性能大幅优化

- **换句更流畅。** 播放当前一句时，播放器会提前准备下一句的文字和特效，把原本集中在换句瞬间的工作分散到多帧，减少新歌词出现时的卡顿。
- **复杂特效更省资源。** 优化 OpenGL 和 Vulkan 下的辉光、拖尾和花瓣藤蔓绘制，合并重复的绘制操作，跳过画面外的特效。「绘光」还可以单独关闭拖尾，保留其他效果。
- **新增「花信」和「极光」场景。** Minecraft 26.3 还加入了极光天幕。修复 Vulkan 下「花信」换句时歌词错位、退场时位置跳动的问题。

#### 本地资料库全面升级

- **全新界面。** 资料库采用 SPlayer Next 界面，重新设计了浏览、搜索和编辑交互。长歌单不必等全部歌曲加载完就能开始浏览。
- **拖入即可导入。** 把音乐文件拖进资料库就能添加歌曲，还可以导入、导出歌单文件，在线补全本地歌曲信息。
- **智能歌单。** 可以直接听「很久没听」「从未播放」，也可以组合条件，建一张「近 7 天添加、还没听过」的歌单，或把缺少本地歌词、封面的歌曲集中起来整理。
- **文件管理。** 支持核对重复文件、筛选失效文件。修复重启后已删除的条目重新出现、撤销的标签修改又生效的问题。

#### 和好友一起听

- 在「一起听」里打开好友中心，就能查看好友分享的听歌状态。是否分享自己正在听的歌由你决定，授权只在本次登录期间有效。
- IRC 新增公共听歌房、邀请卡和私信收件箱。修复设备授权保存失败、重复弹出授权提示的问题。

#### 播放与歌单

- 首页和长歌单会先显示已经加载好的内容。大队列可以完整恢复，歌单继续加载时也会保留插播顺序。
- 优化弱网下的缓冲、断线续播和进度跳转。遇到无法播放的歌曲时，减少换源等待，避免反复切回失败的曲目。
- 修复 QQ 音乐「我喜欢」歌单与账号关联异常的问题，减少切换账号后显示上一个账号收藏的情况。
- 启动时遇到组件加载失败，可以在恢复界面重试。多个游戏实例共用的组件也能减少重复下载。

#### 界面与兼容性

- 优化灵动岛展开动画和 HUD 绘制。
- 修复部分设备上开启插帧后界面或歌词消失、FCL 出现花屏和拖影，以及隐藏 HUD 后电影黑边消失的问题。
- 1.7.10 lwjgl3ify 版修复中文输入法候选框偏移和切换界面时输入丢失的问题。

更新前请退出游戏，下载与 Minecraft 版本和加载器对应的 JAR，替换旧包，mods 文件夹里只保留一份 MuoniumPlayer。

### 3.0.0 更新

> **Forge / NeoForge 热修提醒**　如果你在修复前下载了 1.20.1 Forge 或任一 NeoForge 版 3.0.0，请从[夸克网盘](https://pan.quark.cn/s/8b69a95da26c)重新下载。修复包解决了启动时加载内嵌 IRC 失败的问题，版本号和文件名保持不变。退出游戏后替换旧 JAR，只保留一份。Fabric 和 1.7.10 用户无需重下。

- **新增 GTNH 支持**。Minecraft 1.7.10 请选用 lwjgl3ify 专用包，使用 Java 17–25 启动。
- **一起听和 IRC**。默认按右 Shift 打开播放器，右 Alt 打开 IRC。双方登录 IRC 后，可用 6 位邀请码加入好友房间。
- **首次引导**。进入世界后会显示当前快捷键。与播放器或 IRC 快捷键冲突的其他模组绑定会自动解除，可在控制设置里重新分配。
- **设置与存储**。同一系统用户下的游戏实例默认共享设置和加密账号库。导入旧设置会覆盖共享的同名设置。支持迁移用户数据和媒体缓存。
- **播放体验**。优化播放器响应、灵动岛动画与 3D 歌词，修复首次引导黑屏和 HUD 闪烁。

### 2.8.1 更新

引入 SPlayer 界面、随身分轨和多音响舞台，新增 Minecraft 26.4 支持，并提供 Direct3D 12 与 Vulkan 渲染适配。[查看完整更新日志](https://melodifymc.cc.cd/changelog.html)

### 2.7.5 更新

- **边下边播**：在线歌曲不再等整首下完，缓冲约 0.6 秒就能出声，剩下的边听边下（网易云、QQ、酷狗、GD 音乐台）
- **歌词匹配重做**：先分辨现场版、翻唱、Remix、变速、伴奏、重录等版本，再按标题、歌手、专辑、时长择优，并核对歌词正文与时间轴
- **更流畅**：商籁发光不再每帧重算（Ultra 档绘制耗时减半），3D 歌词新字出现时的卡顿明显减少
- **修复**：与自带 FFmpeg 的视频模组共存时放歌失败；安卓正文看不见；关闭无缝切换时曲尾被截断；一起听房间预热兼容老服务端
- 七个 Minecraft 版本同步到 2.7.5，共 14 个 Fabric / Forge / NeoForge 构建

### 2.7.4 更新

- **安装包更小**：图标字体合并、正文改用系统自带字体（Windows 微软雅黑 / macOS 苹方 / Linux Noto），单个 jar 减少约 4.3 MB
- **安卓开箱即用**：音频组件随模组一起打包，不用再单独下载
- **一起听误切歌**：进房间时鼠标正按着可能误触进度条跳到别处；现在必须重新按下才算拖动
- **首次引导更简单**：不再出现「环境选曲」卡，需要时可在音效工作台「选曲」页手动开启
- **光影下的歌词提示**：1.20.1 / 1.21.1 / 1.21.10 / 1.21.11 开光影时，聊天栏也会提示一次
- 七个 Minecraft 版本同步到 2.7.4，共 14 个 Fabric / Forge / NeoForge 构建

### 2.7.3 紧急修复

- **紧急修复**：装了 WaterMedia 等视频模组的整合包，可能出现放歌失败、没声音；2.7.3 已修复，播放恢复正常
- **同时包含 2.7.2 的更新**：全屏歌词点按跳转与未唱行失焦、封面律动；3D 歌词随机距离与出现位置；运镜黑边、顶栏菜单、封面取色、QQ 无损等修复

### 10 个聚合音源，一个播放器

<table>
<tr>
<td align="center" width="20%"><a href="https://music.163.com/"><img src="assets/brands/netease.png" width="56" alt="网易云音乐"></a><br><sub><b>网易云音乐</b></sub></td>
<td align="center" width="20%"><a href="https://apps.apple.com/cn/app/qq%E9%9F%B3%E4%B9%90-%E5%90%AC%E6%88%91%E6%83%B3%E5%90%AC/id414603431"><img src="assets/brands/qqmusic.jpg" width="56" alt="QQ 音乐"></a><br><sub><b>QQ 音乐</b></sub></td>
<td align="center" width="20%"><a href="https://apps.apple.com/cn/app/%E6%B3%A2%E7%82%B9%E9%9F%B3%E4%B9%90-qq%E9%9F%B3%E4%B9%90%E7%AE%80%E6%B4%81%E7%89%88/id1541981555"><img src="assets/brands/bodian.jpg" width="56" alt="波点音乐"></a><br><sub><b>波点音乐</b></sub></td>
<td align="center" width="20%"><a href="https://www.kugou.com/"><img src="assets/brands/kugou.png" width="56" alt="酷狗音乐"></a><br><sub><b>酷狗音乐</b></sub></td>
<td align="center" width="20%"><a href="https://music.youtube.com/"><img src="assets/brands/ytmusic.png" width="56" alt="YouTube Music"></a><br><sub><b>YouTube Music</b></sub></td>
</tr>
<tr>
<td align="center" width="20%"><a href="https://www.bilibili.com/"><img src="assets/brands/bilibili.png" width="56" alt="哔哩哔哩"></a><br><sub><b>哔哩哔哩</b></sub></td>
<td align="center" width="20%"><a href="https://qishui.douyin.com/"><img src="assets/brands/qishui.png" width="56" alt="汽水音乐"></a><br><sub><b>汽水音乐</b></sub></td>
<td align="center" width="20%"><a href="https://open.spotify.com/"><img src="assets/brands/spotify.png" width="56" alt="Spotify"></a><br><sub><b>Spotify</b></sub></td>
<td align="center" width="20%"><img src="assets/brands/apple.png" width="56" alt="Apple Music"><br><sub><b>Apple Music</b></sub></td>
<td align="center" width="20%"><img src="assets/brands/gd.png" width="56" alt="GD 音乐台"><br><sub><b>GD 音乐台</b></sub></td>
</tr>
<tr><td align="center" width="20%"><img src="assets/brands/lx.png" width="56" alt="LX 自定义脚本"><br><sub><b>LX 自定义脚本</b></sub></td></tr>
</table>

各家能走到哪一步不一样，下表是**实际可用范围**：

| 音源 | 登录 | 搜索 | 歌单 / 榜单 | 逐字歌词 | 最高音质 |
| --- | --- | --- | --- | --- | --- |
| **网易云音乐** | 扫码 / Cookie，多账号 | 歌曲、歌单、联想、热搜 | 我的歌单、收藏、排行榜、私人 FM、每日推荐 | ✅ | 无损 / Hi-Res / 沉浸 / 母带 |
| **QQ 音乐** | 扫码（QQ 或微信） | 歌曲、歌单 | 账号歌单、发现页 | ✅ | 无损 |
| **酷狗音乐** | 扫码（标准版 / 概念版） | 歌曲、歌单 | 账号歌单、榜单、公开歌单 | ✅ | 八档，最高臻品母带 |
| **YouTube Music** | 免登录，可选贴 Cookie | 歌曲、专辑、电台 | 公开歌单、私人歌单 | 仅逐行 | AAC |
| **哔哩哔哩** | 免登录 / 扫码 | 歌曲、视频、分 P | 收藏夹、公开歌单 | 仅逐行 | 原码率 |
| **汽水音乐** | 扫码 / 贴 Cookie | 歌曲、歌单 | 账号歌单、收藏、发现流、电台 | ✅ | 权益内最高档 |
| **Spotify** | 自备 Client ID | 歌曲、公开歌单 | 本人歌单、喜欢的歌 | — | 不出声，自动换源 |
| **Apple Music** | 账号管理里贴 cookies | 歌曲 | 排行榜（8 地区）、资料库歌曲与歌单 | ✅ 逐词 | AAC 256k 完整播放 / 自动换源 / 30 秒试听 |
| **GD 音乐台** | 免登录 | 聚合搜索 | 跨平台歌单 | 视平台而定 | 受额度限制 |
| **LX 自定义脚本** | - | 主流平台搜索| 你的账号歌单 |✅  | 128k / 320k / FLAC / 24bit |

三个提醒：

- **Spotify 只提供歌单和资料，放不出声。** 官方接口没有音频出口，所以点播时会自动换到别的平台找同一首 —— 就是下面「自动换源」那套。2.3.0 起还能**跨设备接管**：把游戏里这首歌转到你手机上的 Spotify 继续播，反过来也行（已适配 Spotify 接口新规，搜索与歌单照常）
- **Apple Music 的歌能完整播放。** 内置纯 Java 引擎（授权、解密、重封装全在 JVM 里完成），**不需要装任何外部程序**；放不了时自动换到能播的平台，实在不行也有 30 秒试听。账号在「账号管理」里贴 cookies 登录，排行榜与逐词歌词同步解锁。
- **YouTube Music 和哔哩哔哩的歌词是逐行级别的**，不是逐字。能跟着唱，但没有一个字一个字亮起来的效果。

### LX 自定义脚本音源

除了内置的 10 家，你还能把 [lx-music](https://github.com/lyswhut/lx-music-desktop) 社区的音源脚本直接导进游戏 —— 洛雪生态里那些自定义渠道，插上就能用。

导入很简单：从文件选，或者复制一段脚本（复制的是链接会自动下载，是正文就直接用）。**导入即生效**，不用重启。

- 自定义源排在**所有内置音源前面**：它能给出播放链接就用它的，给不出就安静退回内置渠道，**一份坏脚本不会让你没歌听**
- 支持网易云、QQ、酷狗、酷我、咪咕五家渠道。**酷我和咪咕**只有在脚本启用时才可用 —— 这两家本身不单独取流，全靠脚本
> ⚠️ 脚本跑在你本机，**它能发网络请求**。只导入你信得过的脚本来路。

### 自动换源：灰歌不再是灰的

无版权的曲目不再是一行灰字。开启后，官方拿不到音频时按**歌名 + 歌手**去别的平台找同一首歌，找到就直接播 —— 点下去就响，不用管它是从哪家来的。

不满意可以右键手动换源，从候选里自己挑。

**换来的歌还会再核对一遍歌词**：跨平台匹配偶尔会把同名的现场版、翻唱当成原曲放进来，2.2.0 起会比对歌词正文，发现不是同一首就换下一个候选 —— 尽量不让你听到「名字一样但不是那首歌」的版本。

### 电台·播客：电台也进了游戏

网易云的**电台和播客**可以直接浏览、订阅、播放 —— 脱口秀、广播剧、音乐电台都在播放器里。

- **DIFM 曲风频道**：电音、古典、爵士……选个口味直接开听
- **世界各地的广播电台**：按地区和曲风挑
- **电台节目保持原声**：节目不会被自动换源换成别的平台，听到什么就是什么


### 音效系统：蝰蛇音效 + JamesDSP + 场景声学

游戏里自带两套音效引擎，播放条右下角的调音图标进去就能调，**改完立刻听到**，不用重启也不用等下一首。

**ViPER 蝰蛇音效** —— 安卓上那套蝰蛇音效，在游戏里完整可用：

- 均衡器、低音增强、清晰度、声场环绕、动态系统、胆机染色、混响、限幅……二十多项效果，一项项都能调
- **能直接导入你手头现成的蝰蛇预设文件**（老的 XML 配置文件也认），导出的预设也能拿回手机 App 用
- **内置 8 套现成预设**，含酷狗同款、Dolby Pro Logic II 这类经典配置，装上就能听；你改过的预设不会被覆盖

**JamesDSP 混响** —— 另一套完全不同的混响，**19 个预设**，从「小房间」到「长混响」覆盖各种空间感。它和蝰蛇自带的混响听感差别很大：可以只开一个，也可以两个都开、叠出更厚的尾音。

> 想试的话，先开「大厅 1」或「板式（亮）」，这两个和默认差别最明显。

**场景声学（2.3.0 新增，2.3.1 精细化）** —— 游戏会实测你所在的空间，让音乐跟着环境走：

- **进洞、进屋、下水、下雨，听感实时变化**：洞窟里有真实的回声，回声带方向（能听出墙面在哪边），余音随洞的大小伸缩；贴着羊毛墙的房间更干更闷；水下只剩闷响；雨天整体让一让，雨声雷声自己浮上来
- 这套效果基于射线实测：墙面材质（石头亮、羊毛吸）、房间大小、反射能不能到你耳朵，都是现场算的，不是贴标签
- **2.3.1 精细化**：射线升到 256 条、混响房间指纹升级、一批实机听感打磨 —— 详见上面「场景声学 2.3.1」一节
- 和蝰蛇 / JamesDSP 互不打架：它修饰的是处理完的最终信号，三层效果可以同时开
- 音效调音台新增「场景声学」页，总开关、分项（水下 / 封闭 / 降水）、强度档都能调；HUD 设置里也有一份

### 一起听与 IRC

正式整合包已内嵌 IRC，无需单独安装。使用好友房间时，房主和好友先登录 IRC。房主创建房间后分享 6 位邀请码，好友在「一起听」里选择「加入好友房间」并输入邀请码。

| 开法 | 需要什么 | 房主退出服务器后 |
| --- | --- | --- |
| **好友房间** | 双方登录 IRC，使用 6 位邀请码 | 房主关闭游戏后房间解散 |
| **服务器房间** | 服主装 [mpsync](https://github.com/zihe114514/mpsync) | 房间结束 |
| **直连房间** | 什么都不用装 | **房间照常继续** |
| **局域网房间** | 什么都不用装，同一网络自动发现 | **房间照常继续** |

> **mpsync**（[GitHub](https://github.com/zihe114514/mpsync)）是本 mod 的官方服务端组件：装进服务器后全服可开房间，覆盖 1.20.1 到 26.3 的 Fabric / Forge / NeoForge / Paper 四种服务端。想让你的 Mod 也能加入房间？线协议开放，接入指南见 mpsync 仓库的 [docs/接入指南.md](https://github.com/zihe114514/mpsync/blob/main/docs/%E6%8E%A5%E5%85%A5%E6%8C%87%E5%8D%97.md)。

**直连房间**最好用：房主点开房，复制一条邀请串发给好友，对方粘贴就进来了。房主自己退出那个第三方服务器，房间照样开着 —— 因为房间引擎就在房主的游戏里跑。

**局域网 / 单人世界**里的「服务器频道」由世界主人管理：开世界的人就是频道管理员，可以直接拖进度、切歌。

房间里还有：

- **民主点歌**：一起排队点歌，投票切歌要过半，投票踢人要 80%
- **会员借流**：房间里有会员的人可以替全房解析，**谁的账号都不会离开自己电脑**。这个默认开着，不想贡献可以关掉
- **房内无缝切歌**：全房跟着同一段过渡，配置低的队友也能听到

### 汽水音乐：用你自己的会员听完整版

在 MC 里真正登录汽水账号，**用你自己账号的 VIP / SVIP 权益听完整版** —— 不是试听片段。这是目前 MC 音乐 Mod 里独一份的能力。

登录两条路，**都需要先下载取码工具**：[夸克网盘](https://pan.quark.cn/s/ffd31dc351f8)（下载后打开，按界面流程走）——

- **扫码（推荐）**：打开取码工具 → 用**抖音 / 汽水音乐 App 扫码** → 正常走官方登录流程 → 工具自动取得 Cookie，粘进游戏即可
- **粘贴 Cookie**：工具里也能直接复制 Cookie 文本，粘进游戏就行 —— 裸 `k=v`、带 `Cookie:` 前缀、devtools 里复制的一整串都能认

> 扫码走的是**官方登录流程**，账号安全不受影响；工具只负责出码和取 Cookie，不碰你的密码。

登录之后：

- **音质跟着你的账号走**，SVIP 能选到「高清环绕」这些高档位
- 播放条上的音质标签会写清「**你选的** → **实际听到的**」，比如 `无损 → 极高`。两者不一样是正常的 —— 版权、地区、会员权益都会让实得低于所选，至少你知道现在听到的是什么
- **能存 8 个账号随时切换**，换号前会先验一遍，验不过就留在原账号并告诉你原因，不会把你登出
- 音质选档、账号歌单、收藏、发现流、电台、逐字歌词都在

**什么时候只有试听？** 没登录、账号不是会员，或者汽水那套解析服务没起来 —— 这三种情况都会在列表里明确标出「试听」，不会让你听着 30 秒的片段还以为是自己网络有问题。免费曲目不受影响，不登录也能听全曲。

### Apple Music：用你的订阅听完整版

用自己的 Apple Music 订阅在 MC 里听完整歌曲——内置纯 Java 引擎，**不需要装任何外部程序**；放不了时自动换到能播的平台，实在不行也有 30 秒试听。

登录三步（都在游戏内「**账号管理 → Apple Music**」页面完成）：

1. **登录 Apple 账号**：页面里直接走 Apple 官方登录流程，拿到 cookies
2. **贴入 cookies**：按页面提示粘贴，验证通过即登录成功
3. **开听**：排行榜（8 个地区）、资料库歌曲与歌单、逐词歌词同步解锁

几点说明：

- **音质**：AAC 256k，与官方 App 相同码率
- **没订阅也能用**：非订阅账号走 30 秒试听；能完整播的歌自动完整播
- 放不了的歌会自动换到别的平台找同一首——不用手动操心

### 逐字歌词

一个字一个字跟着唱，上浮填涂、发光，不是整行整行地跳。

- **十种全屏排版样式**，每种都有独立参数可调
- **3D 世界歌词**：歌词直接画进游戏世界，好几种动效
- **装了光影包也能看 3D 歌词**：开光影时 3D 歌词不再消失 —— 进游戏会提示你一键开启（1.20.1 到 26.3 全支持）
- **译文与罗马音**都支持，中日英混着听也不怕
- **翻译副行也带动效**：外文歌的翻译在主句下方逐字点亮，扫光、光晕、微飞径迹随便配（2.3.0）
- **找错歌词可以直接换源**：列表里中键一点，几个候选逐字预览挑一个，选定后这首歌就一直用你挑的那份
- 歌词来源记在歌上，切歌、重启都不会丢

### 真 3D 空间音效 —— HRTF + 世界声源

耳机里能听出声音的**方位和距离**——声源在左边就从左边来，在远处就带距离衰减。声音来源有真实世界坐标，源→墙→耳的声学追踪全链路落地。

- **干湿声分离渲染**：混响与原声互不干扰，回声细节更丰富、底噪更干净
- **通透模式**：HUD 随音乐节拍压扁回弹的果冻弹性动效——歌一放就跟着律动；暂停即停弹、换歌自动重置节拍
- **采样 48kHz**：射线声学的计算基础更真实

### 失焦自动压音

切出去看攻略，音乐自动变小；回到游戏，音量平滑恢复——不爆音，不打断播放。

### 3D 歌词 HDR bloom

Ultra 档换 HDR bloom 烘焙管线，辉光更有质感，默认档直接就是 Ultra。

### 环境选曲（自动 DJ）

播放器会看你此刻在游戏里的处境，**自动帮你选歌**：规则树判定 14 种心情（水下 / 洞穴 / 夜晚 / 战斗…），心情稳定后按关键词自动搜歌起播 —— 挖矿有挖矿的调，探洞有探洞的味。

- 设置页一键开关，也可以按热键手动触发；切歌前灵动岛会告知
- 带防抖（稳定期 + 冷却），不会在环境边缘反复横跳乱切歌

### 播放记忆：重启接着听

- 重启游戏后，队列、当前歌、播放模式、进度**全部恢复** —— 点播放就从上次的位置继续
- 歌单页能定位当前正在播的歌；恢复过程中不会显示 00:00 或空封面

### 场景声学 2.3.1：更细腻、更精细

2.3.0 引入的场景声学这版全面精细化：

- **射线追踪升到 256 条**，房间实测（围合度、房间尺度、墙面材质、反射率）更细腻精准
- **混响「房间指纹」升级**：木头屋子有木头屋子的暖，石头洞有石头洞的冷——细节更丰富
- **实机听感打磨一轮**：808 底鼓不咚咚咚、DJ 轰头低切、人声保护、节拍侧链、雨压与水下短尾、羊毛房间吸音感

### 场景声学 2.5.2：声音绕过墙角、音响外放、更快收敛

- **绕射**：声音被墙挡住时沿「声源 → 墙角边缘 → 你」绕过来——隔墙不再突然变小，能听出声音从哪个缺口绕进来
- **音响（扬声器）外放也吃满声学**：方位感、距离感、混响全部到位，直射声用真实耳廓滤波——不再只有耳机玩家独享
- **换场景立刻生效**：进洞穴、下海底，感知延迟从约 2 秒压到约 0.6 秒；多次反射来路修正，混响更真实；跑动不掉帧

**2.6.0 精细化**：站定与移动双姿态差异化采样，多频带能量直方图更稳，混响拟合与双耳空间定位更准；持续闷音的硬伤根治。

### 卡点运镜（电影化自动运镜）

3D 世界歌词跟音乐节拍自动运镜——升格、拉远、环绕，鼓点卡在画面上，随手录视频都像拍好的大片。设置页一键开启，1.20.1 到 26.3 全支持。

**2.6.0**：镜头库扩展，新增**环境镜头比例**预设（人物 / 自然 / 昼夜 / 维度 / 洞穴一键切换）；拍点自动取整，节奏踩点不因帧率波动漂移。

### QQ 音乐音源升级

- 取流失败**原因说人话**：绿钻 / 无版权、可重试、设备数上限分级提示，不再是一串看不懂的报错
- 新增 OGG 音质阶梯；登录凭证静默续期，登录态更持久

### 3D 歌词发光与封面取色

- **发光质量三档**（标准 / 高 / 极高），发光扩散可拉到 0 —— 无晕纯墨字
- **封面取色渐变上歌词**：歌词颜色随专辑封面流动，也支持手动色板取色
- 原版渲染样式的行级光晕

### 灵动岛

切歌、音量、下载进度、报错，全从顶部胶囊显示。8 种形态、四级优先级调度，播放器收起时动画合入岛。游戏内 **Ctrl+F** 从岛上长出快捷搜索栏，不切出游戏就能找歌。位置也能调 —— 新增上下滑条，通知条摆在哪你说了算。

**2.6.0 精细化**：开合与换页改由物理弹簧动效驱动，起步跟随、落定即稳，展开与收起接缝更顺；切歌、切页全程丝滑，展示优先级重新裁决。

### 音乐胶囊（26.3 先行）

灵动岛第九款：收起是音符 + 当前歌词 + 频谱条 + 进度描边，悬停展开迷你卡——封面、歌词、切歌、拖进度。暂停满 10 秒自动退场。

**2.6.0**：歌词改为**跟唱揭示**——唱到哪显示到哪，取代旧的整句跑马灯；胶囊宽度可调（160~720 自适应），短句自然伸展、长句才滚动；音频工作台推理运行时，胶囊行实时展示推理状态。

### 陀螺模式（节拍角色动画）

角色跟着音乐节拍转起来：每个鼓点踩点步进、弹簧回弹——和通透果冻一种手感。头部动作三档（乱晃 / 低头 / 360° 转头），「谁能看到」独立可选：仅自己 / 他人可见视角不动 / 视角跟着转。

### Automix 无缝切歌

前一首还没结束，下一首已经铺进来了 —— 中间没有那一下停顿。

它自己找两首歌最合适接上的那一拍：找鼓点、找人声的位置，然后低音对低音、人声让路、节奏卡准、音高对上，听起来就像一首混音过的歌。不喜欢也可以关掉。

**2.6.0**：接入**智能动态均衡**——交叠窗口里按低/中/高频冲突动态压低进场曲，只在有完整证据时生效，结束后自动恢复（默认开启）；切曲判定按实际时长精确换算，长短曲切换都不再卡边界。

低配电脑会自动换成更省力的算法，效果稍差但不会卡。**手机上也能跑，不需要装任何额外东西。**

### 语音广播（Simple Voice Chat 联动）

播放页新增「语音广播」开关：把你在播放器里听的歌注入语音聊天——服务器里其他玩家直接听到你的音乐，当 DJ 开电台。进服自动接上。

### Windows 系统媒体集成（SMTC）

游戏内播放时，Windows 任务栏音量浮窗与锁屏显示当前歌曲（封面、歌名、进度）；键盘媒体键直接控歌；也支持镜像外部播放器到游戏内。

**2.6.0**：发布管道全链路防冻结——音乐发布到系统浮窗的链路重做，远程镜像时不再出现画面卡死、音乐照放的事故形态。

**2.6.0 后续修复**：

- **设置中心冲突防护**：检测到独立 OneConfig 时不再自动下载冲突的 MuoniumConfig，并自动切到内置 HUD 设置界面；没有选择 MuoniumConfig 时也不会后台反复检查或重试下载。
- **桌面歌词对齐**：设置页新增左靠、居中、右靠三档，经典歌词与 Blossom 卡片统一生效，配置独立保存，升级后默认保持居中。
- **输入法状态恢复**：关闭播放器、岛内搜索或音乐卡浮层返回游戏后，Windows 输入法状态会正确恢复，不再残留中文输入法拦住游戏操作。

### 设置中心：内置、自动更新、HUD 编辑器

- **按需安装设置中心**：选择 MuoniumConfig 时自动下载并检查更新；检测到 OneConfig 时避免下载冲突的 MuoniumConfig，并切换到内置界面
- **全版本树可用**：NeoForge 首次完整可用，打开 H 就是完整界面
- **HUD 编辑器**：歌词卡、信息卡拖动摆放、实时缩放显隐，位置按存档记忆
- 预设页重构：模板预设融入预设页本体；配置方案一键切换，外观与音效整套跟着换
- 首次打开就完整显示全部配置项

### 模板预设与分享码

- HUD、主题、场景声学、卡点运镜、字体、通透、陀螺、ViPER、Folia 背景——整套配置一键存成**模板预设**
- 每个分面单独生成**分享码**：一条编码发给朋友，导入即同款；按分面白名单导入，不覆盖其他设置

### 播放体验

- **频谱**：实时频谱跟着音乐跳，HUD 和全屏播放器里都有
- **系统联动**：键盘上的多媒体键、耳机线控都能控制游戏内播放；你在外面用别的播放器，游戏里也会跟着显示那一首
- **播放记忆**：重启游戏接着上次听——队列、进度、播放模式全恢复（详见上面「播放记忆」一节）
- **环境选曲**：挂机挖矿时播放器自动按环境换歌（详见上面「环境选曲」一节）
- **游戏内中文输入**：直接敲拼音搜歌，不用切出去
- **液态玻璃界面**：真的边缘折射毛玻璃，15 套主题，字体随便换，颜色跟着封面变；HUD 信息卡也有真玻璃质感，还有全透明档可选
- **桌面歌词**：游戏外也能挂着看词，还能按当前歌曲的封面颜色自动配色
- **3D 歌词效果**：GPU 拖尾全平台（含手机）；字形阴影与发光形态两档；LRCLIB 歌词兜底
- **设置更顺手**：第一页新增「常用」快捷组，高频设置不用翻页；滑条数值可以直接键入；设置面板右下角能拖拽缩放
- **弹层换装**：加歌单、确认、模型安装、歌单导入、更新提示等弹层统一采用新对话框样式——自适应缩放、成功勾线、弹性动效入场
- **运行时下载管理**：字体、FFmpeg、人声分离模型、Skija 伴生等组件集中成一份清单，状态一目了然、逐项可操作
- **字体选择**：字体选择工作台重构，选中即生效、不残留旧字体，设置中心与选择页共用同一份兜底字体
- **触屏手势**：列表惯性滑动、队列长按拖动排序
- 放歌时自动压掉原版游戏音乐 —— 只让路「音乐」，音效和环境音不受影响

### 全平台

Windows / Linux / macOS / Android，电脑和手机启动器都能跑。

---

## 支持的版本

共 9 个 Minecraft 版本、17 个构建（Fabric 8 个、NeoForge 7 个、Forge 2 个）。

| Minecraft | 加载器 | Java |
| --- | --- | --- |
| 1.7.10 | Forge 10.13.4.1614 + lwjgl3ify | 17–25 |
| 1.20.1 | Fabric / Forge | 17 |
| 1.21.1 | Fabric / NeoForge | 21 |
| 1.21.10 | Fabric / NeoForge | 21 |
| 1.21.11 | Fabric / NeoForge | 21 |
| 26.1.2 | Fabric / NeoForge | 25 |
| 26.2 | Fabric / NeoForge | 25 |
| 26.3 | Fabric / NeoForge | 25 |
| 26.4 | Fabric / NeoForge | 25 |

> 1.20.1 那一代配的是 Forge 而不是 NeoForge —— 当时整合包生态还在 Forge 上。

---

## 安装：三步装好

1. 在启动器中确认 Minecraft 版本和加载器，从[夸克网盘](https://pan.quark.cn/s/8b69a95da26c)下载匹配的正式包。需要 IRC 时请选择正式签名包，CI 产物不含 IRC。
2. Fabric 需要对应版本的 Fabric API。1.7.10 需要 lwjgl3ify，不能用 Java 8 启动。
3. **丢进 mods，开听** —— jar 放进 `.minecraft/mods/`，进游戏按 **右 Shift** 打开播放器

Windows 开箱即用；Linux 与安卓首次启动自动补齐组件，按提示重启即可。

产物命名 `MuoniumPlayer-<MC版本>-<加载器>-<mod版本>.jar`。**认准文件名里的 MC 版本号**，1.21.1、1.21.10、1.21.11 相互只差一两个字符，装错不会工作。

### 手机上游玩

推荐 [FCL](https://github.com/FCL-Team/FoldCraftLauncher)（[官网](https://fcl-team.github.io/)）、[Zalith Launcher](https://github.com/ZalithLauncher/ZalithLauncher) 等安卓启动器：

- **渲染器**：26.3 用 [MobileGL](https://github.com/MobileGL-Dev/MobileGL)（已实测适配）；其它版本建议 [MobileGlues](https://github.com/MobileGL-Dev/MobileGlues-release) 并关闭 ANGLE，Zink / VirGL 等 Mesa 渲染器也已适配
- **触屏手势**：列表惯性甩动、队列长按拖动排序，全手势支持
- **Automix**：安卓上纯本地推理，不需要装任何额外环境

| 组件 | 用途 | 地址 |
| --- | --- | --- |
| FCL | 安卓启动器 | [GitHub](https://github.com/FCL-Team/FoldCraftLauncher) · [官网](https://fcl-team.github.io/) |
| Zalith Launcher | 安卓启动器 | [GitHub](https://github.com/ZalithLauncher/ZalithLauncher) |
| MobileGL | 26.3 推荐渲染器 | [GitHub](https://github.com/MobileGL-Dev/MobileGL) |
| MobileGlues | 其它版本推荐渲染器 | [GitHub](https://github.com/MobileGL-Dev/MobileGlues-release) |

---

## 常见问题

**装上后界面一个像素都没有？**
屏幕上会有一块原版字体的提示，告诉你缺什么、下一步做什么，照着走即可；手机端先检查渲染器选择（见上）。

**歌词匹配错了 / 想换歌词来源？**
播放器里可以手动指定歌词来源，译文、罗马音都支持。

**服务器玩家怎么一起听？**
服主装 mpsync 开服务器房间；不想动服务器就用直连或局域网房间，完全不需要服务端。

---

## 社区与反馈

<div align="center">

### QQ 群 · 276352246

**「Melodify & MuoniumPlayer 的联动小屋喵」**

<a href="https://qm.qq.com/q/uNHkCoTusU"><img src="assets/qq-group-qr.jpg" width="230" alt="QQ 群 27635246"></a>

**<a href="https://qm.qq.com/q/uNHkCoTusU">点此加群 →</a>** 或扫码

<sub>四位作者都在群里 · 报问题、提建议、抢先看新版本</sub>

</div>

**遇到问题请带上版本号与日志** —— 版本号在播放器设置里能看到，日志是 `.minecraft/logs/latest.log` 或 `latest.log`。带上这两样，问题基本能当场定位。

其他渠道：

- **官网与下载：[melodifymc.cc.cd](https://melodifymc.cc.cd/)**
- **MC 百科：[mcmod.cn/class/30544](https://www.mcmod.cn/class/30544.html)** —— 也可在那边留言
- 本仓库 [Issue](../../issues)，同样附上日志与版本号

---

## 赞助

<div align="center">


**<a href="https://afdian.com/a/xinshibaobao">afdian.com/a/xinshibaobao</a>**

<a href="https://afdian.com/a/xinshibaobao">打开爱发电赞助页</a> · <a href="https://melodifymc.cc.cd/sponsor.html#wechat">微信赞赏说明</a>

<img src="assets/sponsor-qr.jpg" width="300" alt="微信赞赏码 · 心事抱抱">

<sub>爱发电页面或微信赞赏码 —— 由作者 <b>心事抱抱</b> 接收；赞助完全自愿</sub>

</div>

MuoniumPlayer 由**四位开发者**共同维护：心事抱抱、云杉、N0ne、eyz2021。项目长期开源，音频由各平台 CDN 直发，服务器与流量开销自理。

贡献者：[Chryui (Cherry7593)](https://github.com/Cherry7593) —— 游戏窗口失焦时自动压低音乐（PR #6）。

贡献者：[WJiangzhi](https://github.com/WJiangzhi) —— OneConfig 冲突防护与 HUD 设置选择（PR #31）、ImBlocker 输入法恢复（PR #35）。

贡献者：[LPFVG](https://github.com/LPFVG) —— 桌面歌词对齐与排版（PR #33）。

贡献者：[YousaHay](https://github.com/YousaHay) —— 修复 26.3 Fabric 与 Gnetum 共存时的进世界崩溃（PR #40）。

贡献者：[dishanhai](https://github.com/dishanhai) —— 全屏歌词点按跳转与失焦、封面律动（PR #39）。

**赞助完全自愿 —— 不赞助，功能一个都不少。** 所有核心功能、全部音源和免费下载渠道始终对所有人开放。

关于渠道，有三点要说明：

- **官方赞助入口是上面的爱发电页面与微信赞赏码。** 请核对收款方为心事抱抱；其他未经确认的收款链接不代表本项目
- **赞助不换取特权。** 不设付费版、不解锁功能、不进入更新优先队列 —— 赞助就是单纯的支持
- **高速下载与赞助是两件事。** 需要高速通道请走官网下载页的流程，请不要把上面的赞赏码当作解锁入口

也可以不花钱地帮忙：**提 Issue、在群里帮新玩家解答、把项目分享给朋友** —— 这些同样珍贵。

---

## 关于这个项目

MuoniumPlayer 是一个 **Minecraft 音乐播放器 Mod**，把完整的音乐客户端搬进游戏里。适合这些场景：

- 想边玩 MC 边听网易云或 QQ 音乐的歌单，但不想切窗口
- 服主想给服务器加个音乐系统，又不想让每个玩家额外装客户端
- 玩整合包 / 空岛 / 建筑服时想要游戏内电台和歌词
- 和好友远程一起听歌

**关键词**：Minecraft 音乐播放器、我的世界音乐 Mod、Minecraft 内置音乐、游戏内听歌、MC 听歌 Mod、网易云音乐 Minecraft、QQ 音乐 Mod、酷狗音乐 Mod、汽水音乐 Mod、Apple Music Mod、电台播客 Mod、逐字歌词 Mod、3D 歌词、游戏内歌词显示、一起听、同步听歌、无缝切歌、Fabric 音乐 Mod、Forge 音乐 Mod、NeoForge 音乐 Mod、Minecraft music player、in-game music mod、Minecraft Spotify。

支持 **1.7.10（lwjgl3ify） / 1.20.1 / 1.21.1 / 1.21.10 / 1.21.11 / 26.1.2 / 26.2 / 26.3 / 26.4**，加载器 **Fabric / Forge / NeoForge**，平台 **Windows / Linux / macOS / Android**。

---

## 第三方许可与致谢

界面能画得出来、歌词能对上拍子、脚本能跑起来，靠的是这些项目：

| 项目 | 在本项目中的角色 |
| --- | --- |
| [Skija](https://github.com/JetBrains/skija) / [Skia](https://skia.org/) | 界面渲染后端 —— 整套 GUI 走独立 Skia 渲染层，不依附原版 GUI |
| Liquid Glass | squircle 物理距离场透镜实现参考（MIT） |
| [lx-music-desktop](https://github.com/lyswhut/lx-music-desktop) | 自定义音源的脚本协议 |
| [Closure Compiler](https://github.com/google/closure-compiler) 与 [Rhino](https://github.com/mozilla/rhino) | 脚本转译与执行 |
| [ytmusicapi](https://github.com/sigma67/ytmusicapi) | YouTube Music 链路的协议实现参考 |
| [AMLL TTML](https://github.com/amll-dev/amll-ttml-db) | 歌词格式支持 |
| Melodify（modernMP） | 同源联动项目 —— 与本客户端共用一套房间协议的另一个客户端 |
| [MusicParty（mpsync）](https://github.com/zihe114514/mpsync) | 托管「服务器房间」的服务端组件 —— [接入指南](https://github.com/zihe114514/mpsync/blob/main/docs/%E6%8E%A5%E5%85%A5%E6%8C%87%E5%8D%97.md) |
| [folia-major](https://github.com/chthollyphile/folia-major) | 视觉灵感来源（绘光歌词样式） |

---

## 隐私

**账号凭据只存在你自己的电脑上**，位于 `.minecraft/config/muonium/`，界面不显示 Cookie 明文，也不会传给任何第三方。

- **贡献会员解析**默认开启，关掉不影响你自己听歌。开着时**只上传带签名、有时效的临时播放直链**，绝不上传账号凭据
- **网易云听歌历史同步**是可选的，首次开启前会先展示数据上报说明
- **更新检查**最多每 30 分钟拉一次清单、只在主菜单提示一次；可以「先不更新」跳过版本。客户端**永远不会自动下载或替换 jar**
- 自定义音源脚本有沙箱与预算封顶，但仍能发网络请求 —— 只导入可信来源

---

## 免责声明

本 Mod 只调用各音乐平台**客户端可见的公开接口**，不破解、不绕过付费内容，**也不提供任何音频文件** —— 所有音频由各平台 CDN 直发。

使用者需遵守各平台服务条款与所在地版权法规。本 Mod 与各音乐平台无隶属或合作关系；所有平台名称与商标归各自权利人所有。

---

## 许可

本项目以 Apache-2.0 开源 —— 允许自由使用、修改与再分发（含整合包内置、镜像与二次打包）。

- 完整许可文本见 [LICENSE](LICENSE)，第三方署名见 [NOTICE](NOTICE)
- 随包分发的第三方组件（Skia / Skija 等）许可全文见各版本目录下的 `licenses/`

分发时请随附本许可与 NOTICE；对修改过的文件标明改动；保留原有版权与署名声明。

Minecraft 是 Mojang AB 的商标，本项目与 Mojang AB 无关。
