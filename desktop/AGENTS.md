# MuoniumPlayer Desktop 开发边界

适用本目录，核对日期 2027-01-01。入口、源码归属和命令见 [README](README.md)。所有路径和命令以本目录为基准。

## 归属

- 这是一个独立的 Windows x64 Gradle 工程。只使用本目录的源码、资源、原生输入和版本号。不能从其他产品的目录、构建缓存或已安装程序借文件，不建立跨产品的链接或定期复制任务。
- 保留单个 Java 工程。JDK 25 运行 Gradle，常规 Java 代码目标为 17，安装版采用 GraalVM JDK 25。不要引入 Kotlin、Minecraft、加载器、游戏 Agent 或 IRC。平台账号和官方一起听由音乐服务管理。
- 入口由 DesktopLauncher 建立独立资料目录，DesktopApplication 初始化应用并打开 PlayerScreen。桌面设置归 SettingsModel，界面和设置搜索共用同一个模型。配置格式、用户曲库、账号和安装位置要兼容已安装版。
- 只在 [desktop.version](src/main/resources/muonium/desktop.version) 更新产品版本。保留 Windows 安装器的升级标识。禁止把用户配置、凭据、日志和构建产物放入源码或交付包。

## 运行边界

- SDL 窗口线程独占 GL 上下文和 Skija 画布，重设尺寸后重建绘制目标。同一线程释放资源，先释放画布资源，再销毁 GL 和窗口，最后释放命中回调。窗口按帧缓冲像素绘制和命中，正常窗口裁圆角，最大化取消区域。SetWindowRgn 成功后区域由系统管理。
- 播放循环不做文件、网络、模型或 UI 工作。异步结果回到所属线程，切歌、关屏和退出后拒绝过期回调。不要在音乐线程运行字体、图像或界面初始化。
- Windows 系统媒体接口的现有 JNI 符号包含 SmtcNativeBridge 的包名。对应 C++ 在 [native/media](native/media)，只有 ExternalMediaService 的媒体工作线程调用该桥。更新需要同时重建 DLL 和验证导出符号。
- [FFmpeg 解码桥](gradle/ffmpeg-audio.gradle) 独立编译，保留散列、文件名和许可证检查。Native Image 使用 --no-fallback 和 LWJGL 的 JNI 版本，只有 AOT 输入使用该视图。新反射及原生回调要验证 reachability-metadata.json。

## 验证

- 日常在本目录运行 .\gradlew.bat check verifyWindow verifyPlayer。调整窗口时运行 .\gradlew.bat run --args=--verify-window。诊断使用临时资料目录，避免影响用户数据。
- 交付运行 .\package-native.ps1。对最终 EXE 复测 --verify 和 --verify-window。真实的安装和卸载验证只能使用没有现有安装的测试账号。发现已有安装时，保留原程序，解开新 MSI 核对全部文件并从解包目录运行。
- 独立目录中验证 Gradle 和安装包，说明静态检查、单元测试、原生运行、安装测试各自的结果。修改本产品无须构建另一个产品。未获授权不提交、推送或发布。
