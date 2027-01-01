# 桌面开发边界

继承根规范和 [共享层规则](../muonium-common/AGENTS.md)。仅在本工程维护桌面窗口、系统集成、运行和打包。已有游戏宿主与运行期加载协议独立维护。

- [build.gradle](build.gradle) 直接挂载共享实现和测试。不得在此复制播放器页面、控件、解析器、DSP 或资源。不要引入 MC、加载器、游戏代理、版本兼容类或用于骗过编译的替身。
- 窗口线程持有 SDL 窗口和 GL 上下文。尺寸变化重建目标与画布。退出先释放依赖图形上下文的资源，最后销毁 GL 与 SDL。音频输出仍由共享输出工作线程负责。
- 日常音乐功能默认共用。游戏专属入口通过 PlayerControls.Game 提供，设置在 HudSettingsModel 的分类、分组或条目处声明。不要在桌面端复制分类、重写页面、按文案删除控件或接入 HUD 工作室、世界歌词和游戏房间。桌面版不加载游戏公告。
- 真实入口经 DesktopApplication 初始化共享扩展和 NCMScreen。保留独立进程的工作目录，测试使用临时资料目录。verifySharedPlayer 校验界面文件的物理归属。共享页面和控件不能在桌面源码或原生源码下再定义。
- 日常验证 check、verifyWindow 和 verifyPlayer。截图和输入回归放 src/diagnostics。交付通过 package-native.ps1 构建带图标、UTF-8 进程清单、字体配置和运行依赖的原生程序及 MSI。安装测试在无既有安装的环境单独运行 packaging/windows/smoke-install.ps1。背景预览、Java 启动、原生验证及安装验证分别记录。
- GraalVM 构建必须启用 --no-fallback。仅原生编译使用 LWJGL 的 JNI 版本视图。FFmpeg 提供者直接编译，保留公共生命周期、线程限制和本机库校验。不要在 AOT 路径动态定义 JVM 类，注册信息按实际版本和触点核对。
- 修改可移植共享源码时同时验证受影响的 Minecraft 目标。桌面工程的 Gradle wrapper、依赖与发布方式独立于 MC 版本目录。
- 桌面主窗口实现 PlayerWindow.Borderless。绘制和按键命中都在帧缓冲像素上，SDL 命中测试由窗口线程处理。普通窗口用 Windows 区域裁剪四角，最大化清除区域。成功交给系统的区域不能再释放。图形上下文和窗口销毁后释放命中回调。
- 窗口改动另运行 .\gradlew.bat run --args=--verify-window，原生程序在单独的验证目录运行 --verify-window。发现用户已有安装时不替换或卸载，改为解开 MSI 核验文件并从解出的目录运行。
