# MuoniumPlayer 的 Direct3D 12 界面渲染

支持 Windows 10 / 11 x64。请先确认下载的 JAR 与 Minecraft 版本、加载器一致。支持的版本为 1.20.1 Fabric / Forge，以及 1.21.1、1.21.10、1.21.11、26.1.2、26.2、26.3 的 Fabric / NeoForge。

## 开启与关闭

1. 把对应的一个 Windows DX12 版 JAR 放到 mods，避免同时保留旧版。原生库已随此版本打包。
2. 让 Minecraft 使用 OpenGL 窗口。26.2 和 26.3 使用 Vulkan 时需先将游戏切到 OpenGL 并重启。
3. 打开播放器顶栏的「全局设置」→「渲染方式」，将「渲染后端」从「跟随游戏」切到「Direct3D 12」。检查「运行详情」中的实际后端、分辨率、显卡和提交方式。选择「跟随游戏」可随时切回。
4. 「独立渲染帧率」可选 30、60、90、120、144、240 FPS，默认 60。它限制工作线程的新画面提交，HUD 仍有自己的刷新策略。实时采样跟随游戏帧循环。后端和上限只保存到本机，导入预设不会改变它们。

该选项只改变模组的 Skija 渲染层。游戏世界、原版 GUI、深度相关的几何和最终窗口仍由游戏管理。普通界面和可移植 HUD 由独立线程回放。玻璃、依赖游戏纹理的特效和顶层叠加会切换到窗口线程持有的 DX12 上下文。26.x 的置顶世界歌词可在 DX12 合成，1.x 保留游戏原有的世界歌词投影与提交。各版本可以复用接入 Skija 画布的纹理页处理。兼容性回退、初始化和窗口重建期间可使用原有绘制路径。

## 运行要求与排障

- 需要 D3D12 feature level 11_0 或更高、同一个适配器和单节点。OpenGL 驱动还须提供 GL_EXT_memory_object、GL_EXT_memory_object_win32、GL_EXT_semaphore 和 GL_EXT_semaphore_win32。仅凭系统的 DirectX 版本不能判断是否可用。
- 首次启用时从 JAR 解出 ABI 2 库到实例内的 `config/muonium/native/dx12/<SHA-256>/`。不联网下载。设备、驱动互通或库加载失败时恢复原路径，详情可在设置页与游戏日志的 `Muonium/DX12` 中查看。修复后切回「跟随游戏」，再重新选择 DX12。更换已加载的 DLL 需要重启。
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

1.20.1 的第二个任务用 `:forge:build`。七树全部加载器默认嵌入 DLL，文件缺失或为空时打包失败。仅在明确需要无 DX12 的开发包时使用 `-PmuoniumDx12=false`。开发时可用 `-Dmuonium.dx12.native=<可信 DLL 绝对路径>` 明确覆盖内置库。修改 JNI 接口后需同步 ABI 并重建两端。没有本机偏好时，`-Dmuonium.dx12.enabled=true` 与 `-Dmuonium.dx12.fps=60` 可提供启动默认值。

## 诊断

在隔离的开发实例临时加以下参数，测试将调整窗口并退出客户端。

```text
-Dmuonium.dx12.enabled=true
-Dmuonium.dx12.probe=true
-Dmuonium.dx12.probe.resize=true
-Dmuonium.dx12.probe.exit=true
```

诊断用测试图替代 DX12 界面，在合成前后读取 48×1 像素，验证变色块、半透明红色和未覆盖区域。第 60 次合成后改变尺寸。预期日志为 `[Muonium/DX12Probe] PASS checked=120 mismatches=0 swaps=120 resized=true`。26.2、26.3 在 present 返回处计数，早期版本在窗口交换前的合成回调计数。正常模式不执行这些读取。诊断后去掉参数，再单独检查真实界面。
