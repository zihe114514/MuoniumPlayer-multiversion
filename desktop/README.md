# MuoniumPlayer 桌面版

MuoniumPlayer Desktop 是独立的 Windows x64 音乐播放器。安装版使用 GraalVM Native Image，无需安装 Java、Minecraft 或模组加载器。

## 使用

1. 双击 MSI 安装，选择位置。可从开始菜单或桌面启动。打开后直接进入播放器首页。
2. 在“资料库”拖入本地音乐或文件夹，确认导入。点击歌曲播放。空格暂停或恢复，点击底栏封面打开歌词，Ctrl+F 搜索。
3. 从右上角齿轮打开全局设置。桌面版提供常规、播放、歌词、外观、缓存管理、账号与音源、关于。音乐平台的登录及网络功能依赖相应服务。
4. 拖动窗口边缘调整大小，拖动顶栏空白处移动窗口。窗口变窄时，导航栏自动折叠为图标，已有的右侧播放队列会收起。点击左上角标志或按 Ctrl+B 可以手动切换，悬停图标查看名称。普通窗口为圆角，最大化时贴合工作区。
5. 最小化保留任务栏按钮。点击右上角的叉号或按 Alt+F4 默认收起到系统托盘，播放和音量保持不变。单击托盘图标或再次启动程序回到原窗口。右键图标可以切歌、暂停、调音量、拖动进度、切换顺序、查看队列、置顶窗口或打开设置。
6. 要完全退出，在托盘菜单选择“退出播放器”，或在主窗口按 Ctrl+Q。Esc 逐层返回。在全局设置的“常规设置”里可以更改关闭行为和窗口大小记忆。系统托盘不可用时，收起操作改为最小化。

## 在线播放

启动时在后台准备解码组件。可顺序解码的音源在缓冲充足后开始播放，播放条会显示已缓冲的部分。使用磁盘缓存时，只有完整且校验通过的文件才会保存。格式不支持、需要额外处理或索引在文件末尾的音频可能需要等待完整下载。切换窗口或收起到托盘不会触发自动降音量。

## 和游戏版共用音乐资料

同一台电脑、同一 Windows 用户下，两端默认使用 `%LOCALAPPDATA%\MuoniumPlayer`。两端均更新并启用共享模式后，在一端登录、切换音乐账号、退出或修改常用播放设置，另一端通常会在几秒内刷新。网易云用户资料和在线歌单还要等待平台响应。退出账号也会通知另一端。

本地歌单、曲库索引、听歌统计、搜索历史和歌词偏移使用同一份资料。音频文件保留在原位置。游戏 HUD、桌面窗口和运行组件各自管理。使用独立或便携模式的实例会保留自己的资料。此功能仅在本机生效。

首次升级会保留已有的共享资料，按需从旧桌面目录补入缺失的数据。账号凭据由 Windows 当前用户加密保护。窗口偏好保存在桌面工作目录的 config/window.properties。桌面工作目录和日志仍在 `%LOCALAPPDATA%\MuoniumPlayerDesktop`，卸载保留用户资料。程序目录中的 DLL 和 `lib\fontconfig.bfc` 需与 EXE 一起保留。

## 桌面窗口与托盘

[窗口按钮](src/main/java/com/muoniumplayer/desktop/WindowControls.java)负责绘制和命中，[窗口轮廓](src/main/java/com/muoniumplayer/desktop/WindowCorners.java)负责 Windows 圆角。[播放器页面](src/main/java/com/muoniumplayer/ui/player/PlayerScreen.java) 为三个按钮留位，向窗口提供可拖动的顶栏空白区域。桌面端的缩放作用在内容上，窗口边缘始终与播放器贴合。

[托盘图标](src/main/java/com/muoniumplayer/desktop/WindowsTray.java) 接收系统通知。[托盘面板](src/main/java/com/muoniumplayer/desktop/TrayPopup.java) 处理输入和窗口，[布局](src/main/java/com/muoniumplayer/desktop/TrayLayout.java) 与 [绘制](src/main/java/com/muoniumplayer/desktop/TrayPainter.java) 共用同一组操作。[导航栏](src/main/java/com/muoniumplayer/ui/player/panels/NavigateBar.java) 随窗口宽度切换图标和文字。

## 新功能改哪里

桌面版有自己的主界面、配置、音源、播放、音频和安装程序。保留一个 Gradle 工程。可以把本目录单独复制到空目录构建，首次解析构建依赖需要联网或已准备好的 Gradle 缓存。

| 功能 | 入口 |
| --- | --- |
| 首页、搜索、曲库入口、底栏和队列 | [页面](src/main/java/com/muoniumplayer/ui/player/panels) · [通用控件](src/main/java/com/muoniumplayer/ui/components) |
| 播放、切歌、队列、进度 | [播放器](src/main/java/com/muoniumplayer/player) · [时钟与监督](src/main/java/com/muoniumplayer/playback) |
| 平台接入和用户资料 | [音源](src/main/java/com/muoniumplayer/source) · [资料与偏好](src/main/java/com/muoniumplayer/settings) |
| 文件导入、下载和歌词 | [曲库](src/main/java/com/muoniumplayer/library) · [下载](src/main/java/com/muoniumplayer/download) · [歌词](src/main/java/com/muoniumplayer/lyrics) |
| 声音、混音和解码 | [音频](src/main/java/com/muoniumplayer/audio) · [AUTOMIX](src/main/java/com/muoniumplayer/automix) · [FFmpeg](src/ffmpegBridge/java/com/muoniumplayer/ffmpeg/bridge) |
| 应用启动与窗口 | [初始化](src/main/java/com/muoniumplayer/app) · [窗口与输入](src/main/java/com/muoniumplayer/desktop) · [Skija](src/main/java/com/muoniumplayer/render/skija) |
| 全局设置和外观 | [设置模型](src/main/java/com/muoniumplayer/ui/settings/SettingsModel.java) · [主题](src/main/java/com/muoniumplayer/ui/player/PlayerTheme.java) |
| 版本和安装包 | [版本号](src/main/resources/muonium/desktop.version) · [原生入口](src/native) · [打包](packaging/windows) |

只需在 desktop.version 写入三段数字版本。开发版、设置页、程序属性和安装包使用同一版本号。更新时保留安装程序的 UpgradeCode 和应用资料目录。更多约定见[维护说明](AGENTS.md)。

## 本地构建

日常开发使用 PowerShell 7.2 及以上、JDK 25。常规源码目标为 Java 17。在 desktop 目录执行，第一条启动开发版，第二条运行测试。

~~~powershell
.\gradlew.bat run
.\gradlew.bat check verifyWindow verifyPlayer
~~~

需要在真实可见窗口中检查按钮和圆角时，运行 .\gradlew.bat run --args=--verify-window。此命令使用独立的临时资料，在测试窗口中验证最小化、最大化、还原和关闭。

check 会运行单元测试和 verifyDesktopIsolation，检查独立源码目录、播放器入口、资源和运行类路径。verifyWindow 验证六种背景的 GPU 路径。verifyPlayer 启动真实窗口、音频和界面，使用临时资料目录、本地生成的静音 WAV 和同步文本，帧保存在 build/verified-player。背景预览仅用于绘图回归。

制作安装包需要 GraalVM Community for JDK 25、Visual Studio 2022 x64 C++ 工具链、Windows SDK 和 WiX Toolset 3.14.1。日常打包只需一条命令。Gradle 缓存齐全后可加 -Offline。

~~~powershell
.\package-native.ps1
~~~

换机器时，用 -GraalHome、-WixHome 和 -VcVars 指定本机目录及 x64 编译环境脚本。也可在 %LOCALAPPDATA%\MuoniumPlayerBuild\windows.json 中保存同名路径，或使用 GRAALVM_HOME、WIX 和已经启用的 x64 开发者环境。这些机器路径不进入仓库。

在 build/windows 的新目录中生成 MSI、SHA-256 文件、原生程序目录及读回结果。-Quick 选择更快的原生编译优化档，仍强制 --no-fallback。保留 Native Image 生成的 java.dll 和 jvm.dll 接口桥以及字体、图像和声音所用的本地库。

原生编译使用 LWJGL 3.4.3 的 Java 17 JNI 实现。Java 25 的多版本覆盖会在启动时生成隐藏类。输入选择只作用于 nativeInputs。FFmpeg 的 Windows x64 运行库和许可证随本目录维护，Native Image 直接编译解码提供者。内置 Rhino 支持解释执行。原生版不自动下载需要动态加载外部 JAR 的 Closure 编译器，依赖这类转译的第三方脚本不在本版验证范围内。反射或 JNI 的调用路径变化后，复核原生元数据并重跑相应页面，不能只运行普通 Java 测试。

验证 MSI 时，在没有既有安装的测试账号下执行以下命令。它会真实安装到新的临时位置，比对每个文件，运行无外部 Java 环境的界面测试，随后卸载并检查无关文件仍在。安装测试不创建真实用户快捷方式，另从 MSI 表验证两个入口。

~~~powershell
$build = Get-ChildItem .\build\windows -Directory | Sort-Object LastWriteTime -Descending | Select-Object -First 1
.\packaging\windows\smoke-install.ps1 -Build $build.FullName
~~~
