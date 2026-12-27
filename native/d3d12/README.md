# MuoniumPlayer 的 Direct3D 12 界面渲染

面向 Windows 10 / 11 x64。请先确认下载的 JAR 与 Minecraft 版本、加载器一致。DirectComposition 独立呈现目前接入 26.3 Fabric。

## 开启与关闭

1. 把对应的一个 Windows DX12 版 JAR 放到 mods，避免同时保留旧版。原生库已随此版本打包。
2. 让 Minecraft 使用 OpenGL 窗口。26.2 和 26.3 使用 Vulkan 时需先将游戏切到 OpenGL 并重启。
3. 打开播放器顶栏的「全局设置」→「渲染方式」，将「渲染后端」从「跟随游戏」切到「Direct3D 12」。检查「运行详情」中的实际后端、分辨率、显卡和提交方式。选择「跟随游戏」可随时切回。
4. 「独立渲染帧率」可选 30、60、90、120、144、240 FPS，默认 60。它限制工作线程的新画面提交，HUD 仍有自己的刷新策略。实时采样跟随游戏帧循环。后端和上限只保存到本机，导入预设不会改变它们。

## 26.3 Fabric 的独立呈现

在 OpenGL 窗口选择 Direct3D 12 后，「当前后端」显示 DirectComposition 和交换链尺寸。DX12 工作线程把界面画到三缓冲透明交换链上并独立 Present，Windows 在游戏窗口内合成。游戏世界、原版 GUI 与 3D 歌词仍由游戏绘制。独立帧率是上限，实际显示受刷新率和负载影响。

- 播放器底栏、全屏页和歌曲信息卡的进度与等待动画、经典和 Blossom 桌面歌词及 QPlayer 扫光、运镜黑边和遮罩可以在游戏帧之间更新。布局、选行、点击、拖动和播放命令仍由游戏处理。没有新状态时，播放进度最多外推 500 毫秒。
- 实时玻璃等依赖游戏纹理的界面由窗口线程采样并用 DX12 绘制。两条 GPU 队列通过 Fence 交接透明图层，仍由独立线程 Present。背景和已画入这张纹理的动画按游戏帧更新。运镜遮罩仍可单独更新。
- 无法取得游戏纹理、需要写入其他帧缓冲或无法独立回放的顶层回调会使用游戏内合成。窗口重建、设备不可用时沿用宿主路径。游戏内截图可能不含独立图层。
- 需要旧路径时，添加 JVM 参数 `-Dmuonium.dx12.composition=false` 并重启。仅查看统计可用 `-Dmuonium.dx12.composition.stats=true`。日志中的 `gameSwaps`、`dxgiPresents`、`uiBetweenUpdates` 分别统计游戏交换、DXGI 提交、没有新 UI 输入时的播放动画提交。用 `-Dmuonium.dx12.composition.probe=true` 可另开移动标记，测量真实界面时请关闭。

## 共享纹理兼容路径

普通界面和可移植 HUD 由独立线程回放，再由游戏合成。玻璃、依赖游戏纹理的特效和顶层叠加可使用窗口线程的 DX12 上下文。26.x 的置顶世界歌词可在此路径使用 DX12。独立呈现不需要 GL 导入输出纹理。

## 运行要求与排障

- 需要 D3D12 feature level 11_0 或更高。普通独立界面无需 GL 导入共享纹理。实时游戏纹理采样与共享纹理兼容路径要求同一适配器、单节点和 OpenGL 扩展 GL_EXT_memory_object、GL_EXT_memory_object_win32、GL_EXT_semaphore、GL_EXT_semaphore_win32。仅凭系统的 DirectX 版本不能判断是否可用。
- 首次启用时从 JAR 解出 ABI 3 库，按 SHA-256 存在数据目录的 `runtime/dx12` 或实例的 `config/muonium/native/dx12`。不联网下载。独立呈现要求 ABI 3，共享纹理路径也接受 ABI 2。设备、驱动互通或库加载失败时检查设置页与游戏日志的 `Muonium/DComp` 和 `Muonium/DX12`。修复后切回「跟随游戏」，再重新选择 DX12。更换已加载的 DLL 需要重启。
- 日志 `Imported 3 RGBA8 textures and 2 fences` 表示共享资源导入成功。`UI composed layers=` 或 `Live layers=` 表示已合成，图层位分别是 HUD 1、播放器和设置 2、顶层 4、世界歌词 8。旧版即时合成入口没有全部图层日志。
- 三张 RGBA8 输出在 1920×1080 合计约 23.7 MiB，3840×2160 约 94.9 MiB。实时模式最多使用 16 个双向传输槽，原始像素上限 128 MiB。解码图像副本另有 64 MiB 预算。实际开销还包括驱动对齐、图层、临时快照、Skia 缓存和 GL 目标。

## 开发构建

准备 x64 JDK 的 JNI 头文件、CMake 3.20 或更新版、Ninja 和支持 Windows D3D12、DXGI 及 WRL 头文件的 x64 C++17 编译器。设置 JAVA_HOME 和当前终端 PATH。在仓库根构建原生库，再用相应版本的 wrapper 打包。以 26.3 为例。

```powershell
cmake -S native/d3d12 -B native/d3d12/build -G Ninja -DCMAKE_BUILD_TYPE=Release
cmake --build native/d3d12/build
Set-Location 26.3
.\gradlew.bat :fabric:build :neoforge:build
```

1.20.1 的第二个任务用 `:forge:build`。应用 `gradle/resources-hygiene.gradle` 的加载器默认嵌入 DLL，文件缺失或为空时打包失败。打包 DLL 与宿主登记独立呈现是两个步骤。仅在明确需要无 DX12 的开发包时使用 `-PmuoniumDx12=false`。开发时可用 `-Dmuonium.dx12.native=<可信 DLL 绝对路径>` 明确覆盖内置库。修改 JNI 接口后需同步 ABI 并重建两端。没有本机偏好时，`-Dmuonium.dx12.enabled=true` 与 `-Dmuonium.dx12.fps=60` 可提供启动默认值。

## 共享纹理诊断

在隔离的开发实例临时加以下参数，测试将调整窗口并退出客户端。

```text
-Dmuonium.dx12.enabled=true
-Dmuonium.dx12.probe=true
-Dmuonium.dx12.probe.resize=true
-Dmuonium.dx12.probe.exit=true
```

诊断用测试图替代 DX12 界面，在合成前后读取 48×1 像素，验证变色块、半透明红色和未覆盖区域。第 60 次合成后改变尺寸。预期日志为 `[Muonium/DX12Probe] PASS checked=120 mismatches=0 swaps=120 resized=true`。26.2、26.3 在 present 返回处计数，早期版本在窗口交换前的合成回调计数。正常模式不执行这些读取。诊断后去掉参数，再单独检查真实界面。
