# MuoniumPlayer 的 Windows 独立界面渲染

面向 Windows 10 / 11 x64。使用与 Minecraft 版本、加载器匹配的安装包。1.7.10 需要 lwjgl3ify，不能使用传统 LWJGL 2 客户端。

## 开启与关闭

1. 将对应的 JAR 和配套签名一起放到 mods，避免同时保留旧版。独立输出所需的 JNI 库已随包提供。
2. 打开播放器顶栏的「全局设置」→「渲染方式」，在「跟随游戏」「Direct3D 12」「Vulkan」中选择。「跟随游戏」是默认值。
3. 本模组在帧边界切换界面设备。初始化期间继续使用游戏画面。查看「运行详情」确认实际后端、交换链尺寸、窗口显卡和提交方式。切换不需要重启，也不会修改 Minecraft 自身的图形设置。
4. 「独立渲染帧率」可选 30、60、90、120、144、240 FPS 或「无限制」，默认 60 FPS。两种独立后端共用这项设置，切换立即生效。「无限制」取消定时等待并用 DXGI 同步间隔 0 提交。实际显示受 GPU 和桌面合成限制，持续动画可能增加功耗。静止后工作线程仍会休眠。HUD 保留自己的刷新策略。实时采样跟随游戏帧循环。后端和上限只保存到本机，导入预设不会改变它们。

## 游戏与界面各自使用的设备

| 游戏窗口 | 跟随游戏 | Direct3D 12 | Vulkan |
| --- | --- | --- | --- |
| OpenGL，包括旧版本 | 游戏内 OpenGL 合成 | 独立 DX12 绘制 | 独立 Vulkan 绘制 |
| 26.2、26.3、26.4 原版 Vulkan | 游戏内 Vulkan 合成 | 独立 DX12 绘制 | 独立 Vulkan 绘制 |

两种独立模式共用绑定到游戏窗口的透明 DXGI 三缓冲交换链，Windows 通过 DirectComposition 合成。DX12 可直接绘制到交换链。Vulkan 使用自己的设备和图形队列，Skija 绘制到独立的共享纹理，再经 GPU 复制到交换链。游戏世界、原版 GUI 与 3D 歌词仍由游戏绘制。独立帧率是上限，实际显示受刷新率和负载影响。

- 播放器底栏、全屏页和歌曲信息卡的进度与等待动画、经典和 Blossom 桌面歌词及 QPlayer 扫光、运镜黑边和遮罩可以在游戏帧之间更新。布局、选行、点击、拖动和播放命令仍由游戏处理。没有新状态时，播放进度最多外推 500 毫秒。
- 在 OpenGL 游戏窗口使用 DX12 时，实时玻璃等依赖游戏纹理的界面由窗口线程采样并用 DX12 绘制。两条 GPU 队列通过 Fence 交接透明图层，仍由独立线程 Present。背景和已画入这张纹理的动画按游戏帧更新。运镜遮罩仍可单独更新。
- Vulkan 游戏窗口或独立 Vulkan 绘制中，需要游戏设备私有纹理的界面由游戏合成。使用不需要实时背景的普通主题可以保留独立输出。以设置中的实际状态为准。
- 无法取得游戏纹理、需要写入其他帧缓冲或无法独立回放的顶层回调会使用游戏内合成。窗口重建、设备不可用时沿用宿主路径。游戏内截图可能不含独立图层。
- 需要现代版本的旧 OpenGL 共享纹理路径时，添加 JVM 参数 `-Dmuonium.dx12.composition=false` 并重启。此时无法选择独立 Vulkan，lwjgl3ify 使用游戏内路径。仅查看统计可用 `-Dmuonium.dx12.composition.stats=true`。日志中 `renderer` 是独立绘制设备，`gameSwaps`、`dxgiPresents`、`uiBetweenUpdates` 分别统计游戏帧末回调、DXGI 提交和没有新 UI 输入时的播放动画提交。用 `-Dmuonium.dx12.composition.probe=true` 可另开移动标记，测量真实界面时请关闭。

## 共享纹理兼容路径

普通界面和可移植 HUD 由独立线程回放，再由游戏合成。玻璃、依赖游戏纹理的特效和顶层叠加可使用窗口线程的 DX12 上下文。26.x 的置顶世界歌词可在此路径使用 DX12。独立呈现不需要 GL 导入输出纹理。

## 运行要求与排障

- 需要 D3D12 feature level 11_0 或更高。普通独立界面无需 GL 导入共享纹理。实时游戏纹理采样与共享纹理兼容路径要求同一适配器、单节点和 OpenGL 扩展 GL_EXT_memory_object、GL_EXT_memory_object_win32、GL_EXT_semaphore、GL_EXT_semaphore_win32。仅凭系统的 DirectX 版本不能判断是否可用。
- 游戏使用核显且缺少共享扩展时，普通界面仍可独立呈现。设置页显示「本帧含游戏合成图层」表示玻璃、特效或顶层元素需要游戏合成。恢复普通界面后会自动恢复独立提交。
- 26.2 NeoForge 26.2.0.72 使用游戏原生 Vulkan 时，如果加载阶段出现 GLFW 65540 并要求 GLFW_NO_API，可在关闭游戏并备份实例的 `config/fml.toml` 后测试 `earlyWindowControl = false`。仅切换播放器到 Vulkan 无需调整。模组不会代改该文件。
- 独立 Vulkan 要求用于界面的显卡支持 D3D12、Vulkan 1.2、时间线信号量、`VK_KHR_external_memory_win32` 和 `VK_KHR_external_semaphore_win32`，并能导入 D3D12 资源及 Fence。仅在选择 Vulkan 时加载系统 Vulkan 运行库。双显卡电脑优先检查游戏提供的显卡标识，能力不足时查找可互通的另一块显卡。界面设备与 DXGI 使用相同的显卡，游戏保留原来的设备。「窗口与显卡」与启动日志会标明独立界面使用的显卡。
- 首次启用时从 JAR 解出 ABI 5 库，按 SHA-256 存在数据目录的 `runtime/dx12` 或实例的 `config/muonium/native/dx12`。使用旧库时，「无限制」只能取消模组定时等待，交换链仍按原同步间隔提交。独立 Vulkan 至少需要 ABI 4，独立 DX12 也可用 ABI 3，旧共享纹理兼容路径还可用 ABI 2。设备、驱动互通或库加载失败时检查设置页与游戏日志的 `Muonium/DComp` 和 `Muonium/DX12`。修复后切回「跟随游戏」，再重新选择独立后端。更换已加载的 DLL 需要重启。
- 日志 `Imported 3 RGBA8 textures and 2 fences` 表示共享资源导入成功。`UI composed layers=` 或 `Live layers=` 表示已合成，图层位分别是 HUD 1、播放器和设置 2、顶层 4、世界歌词 8。旧版即时合成入口没有全部图层日志。
- 三张 RGBA8 输出在 1920×1080 合计约 23.7 MiB，3840×2160 约 94.9 MiB。实时模式最多使用 16 个双向传输槽，原始像素上限 128 MiB。解码图像副本另有 64 MiB 预算。实际开销还包括驱动对齐、图层、临时快照、Skia 缓存和 GL 目标。

## 开发构建

准备 x64 JDK 的 JNI 头文件、CMake 3.20 或更新版、Ninja、Vulkan-Headers 及支持 Windows D3D12、DirectComposition、DXGI 和 WRL 的 x64 C++17 编译器。设置 JAVA_HOME 和当前终端 PATH。Vulkan 头文件可由系统工具链或 VULKAN_SDK 提供，编译不链接 Vulkan 运行库。在仓库根构建原生库，再用相应版本的 wrapper 打包。以 26.3 为例。

```powershell
cmake -S native/d3d12 -B native/d3d12/build -G Ninja -DCMAKE_BUILD_TYPE=Release
cmake --build native/d3d12/build
Set-Location 26.3
.\gradlew.bat :fabric:build :neoforge:build
```

1.20.1 的第二个任务用 `:forge:build`。应用 `gradle/resources-hygiene.gradle` 的加载器默认嵌入 DLL，文件缺失或为空时打包失败。打包 DLL 与宿主登记独立呈现是两个步骤。仅在明确需要无 DX12 的开发包时使用 `-PmuoniumDx12=false`。开发时可用 `-Dmuonium.dx12.native=<可信 DLL 绝对路径>` 明确覆盖内置库。修改 JNI 接口后需同步 ABI 并重建两端。没有本机偏好时，`-Dmuonium.dx12.enabled=true` 与 `-Dmuonium.dx12.fps=60` 可提供启动默认值。使用 `-Dmuonium.dx12.fps=-1` 可将启动默认值设为「无限制」。

在具备相应设备的 Windows 主机上，设置 `MUONIUM_DX12_NATIVE` 为新库的绝对路径和 `MUONIUM_VULKAN_INTEROP=1`，在 26.3 执行 `:fabric:test --tests '*DxInteropTest'`。测试在同一窗口重新绑定两种后端，检查独立动画、空闲、清屏及共享纹理。1.7.10 使用本树 `:client:test`、`:client:build` 和实例验证。

## 客户端验证

1. 使用与当前目标匹配的主包与签名，在独立实例播放一首本地曲目。开启上面的统计参数，保留普通主题，先确认游戏内界面。
2. 切到 Direct3D 12，打开全局设置和 HUD 工作室。切到 Vulkan，调整窗口大小，检查新尺寸。进入模板管理，切回 Direct3D 12，再选「跟随游戏」。每次切换确认运行详情、画面和鼠标交互，检查旧图层消失且游戏的后端保持不变。
3. 再次启用独立提交。用真实玻璃主题检查实时采样或游戏合成提示，在游戏世界内打开 3D 歌词检查深度与位置。保留独立后端并退出，核对工作线程 retired 记录。分别验证每个加载器，游戏能选 Vulkan 的目标需要另起一次该游戏后端的实例。
4. 对比同一个统计窗口内的 gameSwaps 和 dxgiPresents。uiBetweenUpdates 代表没有新游戏输入时由播放动画驱动的提交次数。Present 次数与最终显示的刷新次数不同，游戏自带截图可能不包含独立界面。

## 现代版本的共享纹理诊断

在隔离的开发实例临时加以下参数，测试将调整窗口并退出客户端。

```text
-Dmuonium.dx12.enabled=true
-Dmuonium.dx12.probe=true
-Dmuonium.dx12.probe.resize=true
-Dmuonium.dx12.probe.exit=true
```

诊断用测试图替代 DX12 界面，在合成前后读取 48×1 像素，验证变色块、半透明红色和未覆盖区域。第 60 次合成后改变尺寸。预期日志为 `[Muonium/DX12Probe] PASS checked=120 mismatches=0 swaps=120 resized=true`。26.2 至 26.4 在 present 返回处计数，早期版本在窗口交换前的合成回调计数。正常模式不执行这些读取。诊断后去掉参数，再单独检查真实界面。
