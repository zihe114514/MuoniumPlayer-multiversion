<div align="center">

<img src="assets/icon.png" width="108" alt="MuoniumPlayer">

# MuoniumPlayer

**把音乐装进 Minecraft。**

<sub>*A full-featured in-game music player for Minecraft — NetEase Cloud Music, QQ Music, Bodian Music, Kugou, Qishui, YouTube Music, Bilibili, Spotify, Apple Music, GD Music, plus LX custom script sources. Word-by-word lyrics, 3D world lyrics, radio & podcasts, ViPER audio effects, scene acoustics, gapless automix, listen-together rooms. Fabric / Forge / NeoForge, Windows / Linux / macOS / Android.*</sub>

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

<a href="https://qm.qq.com/q/uNHkCoTusU"><img src="https://img.shields.io/badge/QQ%20%E7%BE%A4-276352246-%2312b7f5?style=for-the-badge&labelColor=%2312b7f5&color=%232b2b33" alt="QQ 群 276352246"></a>

<sub>技术问题、玩法交流、抢先看新版本 —— <a href="https://qm.qq.com/q/uNHkCoTusU">点此加群</a></sub>

[演示](#演示) &nbsp;·&nbsp; [音源](#10-个聚合音源一个播放器) &nbsp;·&nbsp; [LX 脚本](#lx-自定义脚本音源) &nbsp;·&nbsp; [音效](#音效系统蝰蛇音效--jamesdsp--场景声学) &nbsp;·&nbsp; [一起听](#一起听与-irc) &nbsp;·&nbsp; [汽水](#汽水音乐用你自己的会员听完整版) &nbsp;·&nbsp; [版本](#支持的版本) &nbsp;·&nbsp; [安装](#安装三步装好) &nbsp;·&nbsp; [赞助](#赞助)

</div>

---

## 3.1.0 更新

这次更新的两大重点是 **3D 歌词性能大幅优化** 和 **本地资料库全面升级**。我们也重新设计了账号中心，扩展了 IRC 和一起听，并改进了从启动、点歌到下一首自动接续的播放体验。

**特别感谢 [YousaHay](https://github.com/YousaHay)** 在 [PR #65](https://github.com/zihe114514/MuoniumPlayer-multiversion/pull/65) 中移植「花信」和「极光」歌词场景，为 Minecraft 26.3 接入「极光天幕」，优化歌词换句、译文预加载和「商籁」动态文字绘制，并将账号中心重设计为九宫格，把账号管理与音源选择分开。

**IRC 服务器已迁移。** 由于有人对我们实施勒索，我们更换了 IRC 服务器。使用 IRC 或好友房间的玩家，请和好友一起更新到 3.1.0。新版已内置 IRC，无需单独安装。

### 3D 歌词性能大幅优化

- **新增「花信」和「极光」场景。** Minecraft 26.3 还加入了极光天幕。
- **换句更流畅。** 播放当前一句时，提前测量下一句的字宽、准备字形和译文，把文字与特效的准备工作分散到多帧。短句连续出现时也会提前准备。
- **「花信」** 优化花瓣、藤蔓和文字的运动与绘制，减少换句时临时扩充画布带来的卡顿。修复 Vulkan 下换句时文字错位、退场位置突然跳动的问题。
- **「绘光」** 优化拖尾和辉光绘制，减少 Vulkan 首次显示特效时的集中加载。新增独立的拖尾开关，关掉拖尾也能保留其他效果。
- **「商籁」** 分批准备字形，复用运动文字的描边，减少反复绘制。
- **OpenGL 和 Vulkan** 都减少了重复绘制、画布切换和纹理上传。看不到的特效会跳过绘制，多段歌词可以合并处理。

### 本地资料库全面升级

- **全新界面。** 资料库采用 SPlayer Next 界面，重新设计了页签、搜索、列表、多选和编辑操作。快速切页或修改关键词时，减少闪屏和误点旧结果。加载、按压、空列表和任务进度也有了更清晰的反馈。
- **拖放导入。** 现代版桌面端可以把音乐文件、文件夹或歌单拖进资料库，确认后在后台扫描。扫描可以暂停或取消，取消后保留上次完整结果。
- **歌单导入和导出。** 支持 M3U、M3U8 和 PLS，可一次导入多份歌单。导出优先使用相对路径，跳过失效文件和在线歌曲，不覆盖已有歌单。修复 Linux 等系统上含大写字母的文件名导致歌曲漏导的问题。
- **智能歌单。** 内置最近添加、最近播放、最常播放、从未播放、很久没听、FLAC 与 APE、缺少本地歌词、缺少本地封面等歌单。系统规则可以复制后修改。
- **自定义筛选。** 按歌名、歌手、专辑或路径搜索，组合收藏状态、播放次数、添加时间、时长、格式等条件。可以选择满足全部或任一条件，指定排序和歌曲数上限。例如建一张「近 7 天添加、还没听过」的歌单。收听次数和上次播放时间从新版开始记录，不追溯旧历史。
- **文件查重。** 「维护」页可以核对文件内容，把完全重复的文件和同名同歌手的疑似不同版本分开列出。查重支持暂停和取消，不会自动删除原文件。
- **找回移动过的歌曲。** 重新扫描时，能唯一匹配的文件会自动关联到新位置。无法确定的歌曲会保留为失效条目，可在维护页手动重新关联。
- **标签、封面和歌词。** 可以编辑或恢复歌曲信息，指定本地封面和歌词。补全信息时，右键歌曲，用当前音源搜索，预览并确认后再填入缺失信息。修改保存在资料库中，不改写原音频文件。
- **保存与撤销。** 修复重启后已删除条目重新出现、撤销的标签修改又生效的问题。优化本地歌单编辑、收藏更新和大列表滚动。

### 账号中心、音源和收藏

- **账号中心改为九宫格。** 「账号管理」与「音源选择」分开显示。各平台的登录状态、当前账号和过期提示集中展示，方便添加、切换和重新登录。
- **多音源收藏与在线歌单改为后台同步。** 查看红心状态时减少等待。歌单分页加载时保留已确认的收藏和移除操作，切换账号后避免显示上一个账号的数据。
- **QQ 音乐** 修正「我喜欢」与当前账号的关联，过滤异常系统歌单。遇到没有播放权限的歌曲时更快尝试其他音源，避免反复切回失败曲目。
- **网易云音乐** 收藏失败时会恢复原来的红心状态，旧账号发出的请求不会影响新账号的显示。

### 一起听与 IRC

好友、公共房间、私信和赞助权益等在线功能需要配套 IRC 服务器支持。

- **好友中心。** 在播放器「一起听」里查看好友申请、在线动态和好友正在听的歌。可以用用户名或账号 ID 添加好友，处理或撤回申请、删除好友、发起私聊和邀请在线好友。
- **听歌状态由你决定。** 打开「分享正在听」后，仅好友能看到歌名和艺人。本地歌曲与系统播放器的内容不会分享，授权仅对本次登录有效。修复设备授权保存失败和重复弹出提示的问题。
- **公共听歌房。** 从 IRC 输入栏的耳机入口浏览公共房间、创建房间或输入六位邀请码。房主可以决定是否公开房间，也可以向频道或私聊发送邀请卡。
- **私信收件箱。** 最近会话按消息时间排列并显示未读数。可选择只接收好友的私信与邀请，也可以单独静音某位好友。
- **频道通知。** 每个频道可选全部消息、仅 @ 和回复、免打扰。管理员与服主可以使用 @全体成员，仍尊重免打扰设置。
- **聊天与个人资料。** 修正消息顺序、在线状态、历史消息设置和壁纸保存。移除原有的聊天 HUD 和对应快捷功能，保留消息通知设置。完善头像和设备管理，个人档案可同步展示听歌时长、聊天延迟和游戏统计。
- **赞助与权益。** 精简 VIP 页面，完善爱发电历史订单补领、账号间共享赞助和权益状态刷新，修正退款后的权益处理。
- **联机兼容。** 修复房主安装播放器后，未安装播放器的好友可能因 IRC 界面音效而断开连接的问题。修复 26.3 内嵌 IRC 与新版 HUD 合成方式搭配时可能出现的启动崩溃。

### 播放、队列和弱网体验

- **点歌和切歌。** 优化多音源缓存起播、封面调度、歌词加载和界面刷新。连续切歌时及时取消过期请求，修复歌曲准备阶段可能一直等待的问题。
- **下一首与私人 FM。** 优化下一首预加载、自然切歌和私人 FM 推荐衔接。恢复播放时优先准备当前歌曲，减少过期推荐干扰。
- **大型队列。** 完整恢复待播歌曲、随机顺序和续播位置。长歌单先显示首批歌曲，后续补齐时保留手动插播顺序。批量加入待播队列时减少重复刷新。
- **弱网和换源。** 改进在线歌曲的缓冲、断流续传、进度跳转和续播。原音源失败时并行检查候选音源，减少逐个尝试的等待。
- **拖动进度条。** 减少反复计算歌词布局，降低拖动、暂停和恢复播放时的响应延迟。
- **长时间播放。** 减少音频调度开销和进度、收听历史的频繁写盘，及时释放已经停止的播放实例。

### 启动、首页与存储管理

- **更早恢复播放记忆。** 首页分批展示内容，重新打开时复用上次加载的内容，公开榜单可先显示缓存预览。封面上传会根据当前画面负载分批进行。
- **启动恢复界面。** 组件加载失败时可以重试，也可以取消自动重启。修复 Skija 伴生包解压时误判路径的问题。
- **三种存储模式。** 在「全局设置 → 模板与缓存 → 存储与组件管理」中可选「标准共享」「独立实例」或「便携模式」。独立实例单独保存账号与设置，仍可共用组件。便携模式使用游戏目录。切换后重启生效，不会复制账号，首次使用独立模式需要重新登录。
- **组件位置。** 可以为运行组件和模型选择存放位置。更改位置后保留原目录，新位置按需安装。
- **组件管理。** 集中查看运行组件、模型、下载队列和未完成任务。支持安装、校验、修复、取消下载和撤销待卸载操作。多个游戏实例可复用已下载组件，减少重复下载。
- **存储与备份。** 支持迁移原有数据、检查缓存目录权限和剩余空间。手动备份包含设置、歌单和历史，不包含账号或媒体文件。卸载受管理的模型时保留自定义目录和歌曲缓存。
- **性能信息。** 新增启动、播放器首次打开与再次打开、首页加载、播放和换源耗时统计，方便排查等待发生在哪一步。

### 其他模组、光影与启动器兼容

- **GGTU 超分辨率与插帧。** 修复开启插帧后，部分生成帧里看不到播放器界面、HUD 或歌词，导致画面时隐时现的问题。调整玻璃效果的取景时机，避免插帧时采到错误的画面。
- **Gnetum 4.7.0（Minecraft 26.3 Fabric / NeoForge）。** 播放器 HUD 现在独立刷新，适配 Gnetum 的分帧缓存。修复首次使用快速启动直接进入世界时的加载顺序问题。播放器不再修改 Gnetum 的配置，已有设置保持不变。
- **IMBlocker 与 IRC 中文输入。** 输入框移动或长消息横向滚动时，IRC 会按可见文字更新输入法光标位置，改善候选框偏移。
- **lwjgl3ify + SDL3（Minecraft 1.7.10 / GTNH）。** 修复播放器搜索框和 Ctrl+F 搜索时中文候选框停在窗口左上角、切换界面时输入丢失的问题。IRC 位于前台时，输入文字不会误触播放器快捷键。感谢社区贡献 [PR #64](https://github.com/zihe114514/MuoniumPlayer-multiversion/pull/64)。
- **旧版 MuoniumConfig。** 启动时检测到旧版独立设置模组会提示移除，避免快捷键冲突。播放器已内置全局设置，退出游戏后只需从 mods 文件夹移除旧的 MuoniumConfig JAR。
- **FCL + SimpleFPEWrapper（Android）。** 修复部分设备使用该图形后端时出现的花屏和拖影。

#### GGTU 适配范围

| 加载器 | 本次涉及的 Minecraft 版本 |
| --- | --- |
| Fabric | 1.20.1、1.21.1、1.21.11、26.1.2、26.2、26.3、26.4 |
| Forge | 1.20.1 |
| NeoForge | 1.21.1、26.3 |

以上七个 Fabric 版本在开发期间做过光影与 2 倍插帧实测。26.3 的测试组合包括 Iris 1.12.3、Sodium 0.9.4 和 MakeUp-UltraFast 9.6 光影包。Forge 与 NeoForge 尚未完成游戏内同装验证。26.3 NeoForge 用户请注意，本次核对的 GGTU 1.2.6 要求 NeoForge 26.3.0.51-beta 或更高的 26.3 版本，以及 Cloth Config 26.3.159 或更高的 26.x 版本。

### 社区反馈修复

- **[Issue #47 · 电影黑边](https://github.com/zihe114514/MuoniumPlayer-multiversion/issues/47)**　修复隐藏 HUD 后运镜和歌词正常、电影黑边却不显示的问题。原反馈环境为 1.20.1 Fabric。
- **[Issue #66 · DXGI 界面消失](https://github.com/zihe114514/MuoniumPlayer-multiversion/issues/66)**　修复 Minecraft 26.4 在 Vulkan 下开启「优先使用 DXGI 呈现画面」后，主菜单公告和进入世界后的播放器界面均无法显示的问题。
- **[Issue #67 · 琉璃效果下树叶过亮](https://github.com/zihe114514/MuoniumPlayer-multiversion/issues/67)**　修复关闭「可透视树叶」后，透过琉璃或液态玻璃效果看到的树叶异常发亮的问题。

### 灵动岛与 HUD

- 减少灵动岛音乐卡片展开时重复测量和绘制，优化连续切歌时的卡片刷新。
- Minecraft 26.3 在 OpenGL 和 Vulkan 下分层刷新 HUD，只合成可见区域。画面暂停并稳定后减少重复刷新。修复 NeoForge 退出时播放器清理过晚的问题。

### 使用说明

仓库新增了中文使用说明预览稿，方便查阅安装、登录和各项功能的使用方法。

### 更新方法

退出游戏，下载与 Minecraft 版本和加载器对应的 JAR，替换旧包。mods 文件夹里只保留一份 MuoniumPlayer。1.7.10 请选用 lwjgl3ify 专用包。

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
| **波点音乐** | 扫码，多账号（最多 8 个） | 歌曲、歌单 | 账号歌单、我喜欢、推荐歌单、猜你喜欢 | 仅逐行 | 无损（FLAC） |
| **酷狗音乐** | 扫码（标准版 / 概念版） | 歌曲、歌单 | 账号歌单、榜单、公开歌单 | ✅ | 八档，最高臻品母带 |
| **YouTube Music** | 免登录，可选贴 Cookie | 歌曲、专辑、电台 | 公开歌单、私人歌单 | 仅逐行 | AAC |
| **哔哩哔哩** | 免登录 / 扫码 | 歌曲、视频、分 P | 收藏夹、公开歌单 | 仅逐行 | 原码率 |
| **汽水音乐** | 扫码 / 贴 Cookie | 歌曲、歌单 | 账号歌单、收藏、发现流、电台 | ✅ | 权益内最高档 |
| **Spotify** | 自备 Client ID | 歌曲、公开歌单 | 本人歌单、喜欢的歌 | — | 不出声，自动换源 |
| **Apple Music** | 账号管理里贴 cookies | 歌曲 | 排行榜（8 地区）、资料库歌曲与歌单 | ✅ 逐词 | AAC 256k 完整播放 / 自动换源 / 30 秒试听 |
| **GD 音乐台** | 免登录 | 聚合搜索 | 跨平台歌单 | 视平台而定 | 受额度限制 |
| **LX 自定义脚本** | - | 主流平台搜索 | 你的账号歌单 | ✅ | 128k / 320k / FLAC / 24bit |

三个提醒：

- **Spotify 只提供歌单和资料，放不出声。** 官方接口没有音频出口，所以点播时会自动换到别的平台找同一首 —— 就是下面「自动换源」那套。还能**跨设备接管**：把游戏里这首歌转到你手机上的 Spotify 继续播，反过来也行（已适配 Spotify 接口新规，搜索与歌单照常）
- **Apple Music 的歌能完整播放。** 内置纯 Java 引擎，授权、解密到播放全在游戏内完成，**不需要装任何外部程序**；放不了时自动换到能播的平台，实在不行也有 30 秒试听。账号在「账号管理」里贴 cookies 登录，排行榜与逐词歌词同步解锁。
- **YouTube Music、哔哩哔哩和波点音乐的歌词是逐行级别的**，不是逐字。能跟着唱，但没有一个字一个字亮起来的效果。

### LX 自定义脚本音源

除了内置的 10 家，你还能把 [lx-music](https://github.com/lyswhut/lx-music-desktop) 社区的音源脚本直接导进游戏 —— 洛雪生态里那些自定义渠道，插上就能用。

导入很简单：从文件选，或者复制一段脚本（复制的是链接会自动下载，是正文就直接用）。**导入即生效**，不用重启。

- 自定义源排在**所有内置音源前面**：它能给出播放链接就用它的，给不出就安静退回内置渠道，**一份坏脚本不会让你没歌听**
- 支持网易云、QQ、酷狗、酷我、咪咕五家渠道。**酷我和咪咕**只有在脚本启用时才可用 —— 这两家本身不单独取流，全靠脚本
> ⚠️ 脚本跑在你本机，**它能发网络请求**。只导入你信得过的脚本来路。

### 自动换源：灰歌不再是灰的

无版权的曲目不再是一行灰字。开启后，官方拿不到音频时按**歌名 + 歌手**去别的平台找同一首歌，找到就直接播 —— 点下去就响，不用管它是从哪家来的。

不满意可以右键手动换源，从候选里自己挑。

**换来的歌还会再核对一遍歌词**：跨平台匹配偶尔会把同名的现场版、翻唱当成原曲放进来，会比对歌词正文，发现不是同一首就换下一个候选 —— 尽量不让你听到「名字一样但不是那首歌」的版本。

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

**场景声学** —— 游戏会实测你所在的空间，让音乐跟着环境走：

- **进洞、进屋、下水、下雨，听感实时变化**：洞窟里有带方向的回声，余音随洞的大小伸缩；贴着羊毛墙的房间更干更闷；水下只剩闷响；雨天整体让一让，雨声雷声自己浮上来
- **按实际房间计算**：大小、墙面材质、反射都现场实测，不是按群系贴标签 —— 木头屋子有木头的暖，石头洞有石头的冷
- **隔墙声音能绕过来**：被墙挡住时，声音会沿墙角绕进屋里，不会一下闷掉
- **外放也有效**：耳机和音响都能听出方位、距离和混响
- **换场景很快**：进洞穴、下海底约 0.6 秒生效，跑动不掉帧
- 和蝰蛇 / JamesDSP 互不打架：三层效果可以同时开
- 音效调音台有「场景声学」页：总开关、水下 / 封闭 / 降水分项、强度档都能调；HUD 设置里也有一份

### 一起听与 IRC

正式整合包已内嵌 IRC，无需单独安装。使用好友房间时，房主和好友先登录 IRC。房主创建房间后分享 6 位邀请码，好友在「一起听」里选择「加入好友房间」并输入邀请码。

| 开法 | 需要什么 | 房主退出服务器后 |
| --- | --- | --- |
| **好友房间** | 双方登录 IRC，使用 6 位邀请码 | 房主关闭游戏后房间解散 |
| **服务器房间** | 服主装 [mpsync](https://github.com/zihe114514/mpsync)（1.20.1–26.3） | 房间结束 |
| **直连房间** | 什么都不用装 | **房间照常继续** |
| **局域网房间** | 什么都不用装，同一网络自动发现 | **房间照常继续** |

> **mpsync**（[GitHub](https://github.com/zihe114514/mpsync)）是本 mod 的官方服务端组件：装进服务器后全服可开房间，覆盖 1.20.1 到 26.3 共 7 个 Minecraft 版本，提供 Fabric / Forge / NeoForge / Paper / 原版 Java Agent 五种服务端；1.7.10 与 26.4 暂不支持服务器房间，可用直连 / 局域网房间代替。想让你的 Mod 也能加入房间？线协议开放，接入指南见 mpsync 仓库的 [docs/接入指南.md](https://github.com/zihe114514/mpsync/blob/main/docs/%E6%8E%A5%E5%85%A5%E6%8C%87%E5%8D%97.md)。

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

登录三步：

1. **导出 cookies**：在浏览器登录 [music.apple.com](https://music.apple.com/)，用浏览器扩展导出 Netscape 格式的 `cookies.txt`，复制全部内容
2. **在游戏内导入**：打开「**账号管理 → Apple Music**」，点「从剪贴板导入 cookies」，校验通过即登录成功
3. **开听**：排行榜（8 个地区）、资料库歌曲与歌单、逐词歌词同步解锁

几点说明：

- **音质**：AAC 256k，与官方 App 相同码率
- **没订阅也能用**：非订阅账号走 30 秒试听；能完整播的歌自动完整播
- 放不了的歌会自动换到别的平台找同一首——不用手动操心

### 逐字歌词

一个字一个字跟着唱，上浮填涂、发光，不是整行整行地跳。

- **十种全屏排版样式**，每种都有独立参数可调
- **3D 世界歌词**：歌词直接画进游戏世界，好几种动效；**HDR bloom** 让辉光更有质感，默认档即 Ultra
- **装了光影包也能看 3D 歌词**：开光影时 3D 歌词不再消失 —— 进游戏会提示你一键开启（1.20.1 到 26.3 全支持）
- **发光与取色**：发光质量三档（标准 / 高 / 极高），扩散拉到 0 就是无晕纯墨字；歌词颜色可随专辑封面流动，也支持手动调色；原版样式带行级光晕
- **译文与罗马音**都支持，中日英混着听也不怕
- **翻译副行也带动效**：外文歌的翻译在主句下方逐字点亮，扫光、光晕、微飞径迹随便配
- **找错歌词可以直接换源**：列表里中键一点，几个候选逐字预览挑一个，选定后这首歌就一直用你挑的那份
- 歌词来源记在歌上，切歌、重启都不会丢

### 真 3D 空间音效 —— HRTF + 世界声源

耳机里能听出声音的**方位和距离**——声源在左边就从左边来，在远处会变远。声音来自游戏里的真实位置，会随墙体和空间产生反射。

- **混响与原声分开处理**：回声更清楚，底噪更干净
- **通透模式**：HUD 随音乐节拍压扁回弹的果冻弹性动效——歌一放就跟着律动；暂停即停弹、换歌自动重置节拍
- 空间计算使用 48kHz 采样，方位与距离感更准

### 环境选曲（自动 DJ）

播放器会看你此刻在游戏里的处境，**自动帮你选歌**：会判断 14 种心情（水下 / 洞穴 / 夜晚 / 战斗…），稳定后按关键词自动搜歌起播 —— 挖矿有挖矿的调，探洞有探洞的味。

- 设置页一键开关，也可以按热键手动触发；切歌前灵动岛会告知
- 有稳定期和冷却，不会在环境变化时反复横跳乱切歌

### 播放记忆：重启接着听

- 重启游戏后，队列、当前歌、播放模式、进度**全部恢复** —— 点播放就从上次的位置继续
- 歌单页能定位当前正在播的歌；恢复过程中不会显示 00:00 或空封面

### 卡点运镜（电影化自动运镜）

3D 世界歌词跟音乐节拍自动运镜——升格、拉远、环绕，鼓点卡在画面上，随手录视频都像拍好的大片。设置页一键开启，1.20.1 到 26.3 全支持。

镜头库内置**环境镜头比例**预设（人物 / 自然 / 昼夜 / 维度 / 洞穴一键切换）；鼓点会自动对齐，不受帧率波动影响。

### 灵动岛

切歌、音量、下载进度、报错，全从顶部胶囊显示。8 种形态、四级优先级调度，播放器收起时动画合入岛。游戏内 **Ctrl+F** 从岛上长出快捷搜索栏，不切出游戏就能找歌。位置可调 —— 上下滑条决定通知条摆在哪。

开合与换页都是弹簧动效，起步跟随、落定即稳，展开收起更顺；切歌、切页全程丝滑。

### 音乐胶囊

灵动岛第九款：收起是音符 + 当前歌词 + 频谱条 + 进度描边，悬停展开迷你卡——封面、歌词、切歌、拖进度。暂停满 10 秒自动退场。

歌词**跟唱揭示**——唱到哪显示到哪；胶囊宽度可调（160~720 自适应），短句自然伸展、长句才滚动；音频工作台推理运行时，胶囊行实时展示推理状态。

### 陀螺模式（节拍角色动画）

角色跟着音乐节拍转起来：每个鼓点踩点步进、弹簧回弹——和通透果冻一种手感。头部动作三档（乱晃 / 低头 / 360° 转头），「谁能看到」独立可选：仅自己 / 他人可见视角不动 / 视角跟着转。

### Automix 无缝切歌

前一首还没结束，下一首已经铺进来了 —— 中间没有那一下停顿。

它会自己找两首歌最合拍的位置接上：对齐鼓点和人声，让节奏与音高自然衔接，听起来像一首混音好的歌。不喜欢可以关掉。

内置**智能动态均衡**：过渡时自动压低互相冲突的频段，听感更顺，默认开启。低配电脑会自动换用更轻量的算法，效果稍差但不卡。**手机上也能跑，不需要装任何额外东西。**

### 语音广播（Simple Voice Chat 联动）

播放页新增「语音广播」开关：把你在播放器里听的歌注入语音聊天——服务器里其他玩家直接听到你的音乐，当 DJ 开电台。进服自动接上。

### Windows 系统媒体集成（SMTC）

游戏内播放时，Windows 任务栏音量浮窗与锁屏显示当前歌曲（封面、歌名、进度）；键盘媒体键直接控歌；也支持镜像外部播放器到游戏内。

### 设置中心：内置、自动更新、HUD 编辑器

- **按需安装设置中心**：选择 MuoniumConfig 时自动下载并检查更新；检测到 OneConfig 时自动改用内置界面，避免冲突
- **所有版本都能用**：NeoForge 也能按 H 打开完整设置界面
- **HUD 编辑器**：歌词卡、信息卡拖动摆放、实时缩放显隐，位置按存档记忆
- **预设页**：模板预设融入预设页本体，配置方案一键切换，外观与音效整套跟着换
- 首次打开就完整显示全部配置项

### 模板预设与分享码

- HUD、主题、场景声学、卡点运镜、字体、通透、陀螺、ViPER、Folia 背景——整套配置一键存成**模板预设**
- 每个分面单独生成**分享码**：一条编码发给朋友，导入即同款；按分面白名单导入，不覆盖其他设置

### 播放体验

- **频谱**：实时频谱跟着音乐跳，HUD 和全屏播放器里都有
- **系统联动**：键盘多媒体键、耳机线控都能控制游戏内播放；你在外面用别的播放器，游戏里也会跟着显示那一首
- **失焦自动压音**：切出去看攻略，音乐自动变小；回到游戏，音量平滑恢复——不爆音，不打断播放
- **游戏内中文输入**：直接敲拼音搜歌，不用切出去
- **液态玻璃界面**：真的边缘折射毛玻璃，15 套主题，字体随便换，颜色跟着封面变；HUD 信息卡也有真玻璃质感，还有全透明档可选
- **桌面歌词**：游戏外也能挂着看词，还能按当前歌曲的封面颜色自动配色；对齐支持左靠 / 居中 / 右靠，经典与 Blossom 统一生效
- **3D 歌词效果**：拖尾动效全平台（含手机）；字形阴影与发光形态两档；LRCLIB 歌词兜底
- **QQ 音乐音源**：播放失败时会说清是绿钻 / 无版权、可重试还是设备数上限；新增 OGG 音质档位，登录状态自动续期
- **设置更顺手**：第一页有「常用」快捷组，高频设置不用翻页；滑条数值可以直接键入；设置面板右下角能拖拽缩放
- **弹层与字体**：加歌单、确认、模型安装、歌单导入、更新提示等弹层统一采用新对话框样式（自适应缩放、成功勾线、弹性动效入场）；字体选择工作台选中即生效、不残留旧字体，设置中心与选择页共用一份兜底字体
- **运行时下载管理**：字体、FFmpeg、人声分离模型、Skija 伴生等组件集中成一份清单，状态一目了然、逐项可操作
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

> **下载提示**：若你在 3.0.0 热修前下载过 1.20.1 Forge 或任一 NeoForge 版，请从[夸克网盘](https://pan.quark.cn/s/8b69a95da26c)重新下载（修复启动时加载内嵌 IRC 失败，文件名与版本号不变）；Fabric 与 1.7.10 无需重下。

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

<a href="https://qm.qq.com/q/uNHkCoTusU"><img src="assets/qq-group-qr.jpg" width="230" alt="QQ 群 276352246"></a>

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

- **贡献会员解析**默认开启，关掉不影响你自己听歌。开着时只会分享**临时播放链接**，绝不上传账号凭据
- **网易云听歌历史同步**是可选的，首次开启前会先展示数据上报说明
- **更新检查**最多每 30 分钟拉一次清单、只在主菜单提示一次；可以「先不更新」跳过版本。客户端**永远不会自动下载或替换 jar**
- 自定义音源脚本限制在沙箱内运行，但仍能发网络请求 —— 只导入可信来源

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
