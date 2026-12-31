# 26.4 客户端移植

## 运行期加载约定

本树 Fabric API 0.169.4+26.4 的屏幕提取回调接收 Screen 和 GuiGraphicsExtractor，HUD 只收提取器。NeoForge 26.4.0.34-beta 使用 RenderHudEvent.Post。RuntimeHost 接入 RenderPearl 的 GlSurface、VulkanGpuSurface 和 D3D12GpuSurface。后两个窗口分别持有 device 和 vulkanDevice。 两种入口使用同一个主包。适配变更须按仓库根的运行期维护规则分别核对实际接口和游戏启动。

## 区块绘制与歌词设备（2026-12-29）

已分别核对本树 Fabric Loader 0.20.1 与 API 0.169.4+26.4、NeoForge 26.4.0.34-beta 的实际编译依赖。LevelRenderer.extractSectionDrawGroups(ZLjava/util/List;Ljava/util/Map;)I 在 SectionRenderDispatcher 锁内按层生成 DynamicGpuData.ChunkSectionInfo(IIIFII)，两个末尾偏移是 bufferStartOffset 和 bakedBufferOffset。相同位置也必须逐层复核这两个偏移。IndexedDraw(IIIII) 仍逐项核对。两个加载器的原始 sectionMesh 与 draw 局部变量分别在槽位 14 和 20，以类型和序号捕获。只在原版不可变网格的 SOLID 和 CUTOUT 上借用弱切片，上传、关闭、分发器更换或缓冲关闭时失效。保留透明排序和当帧可见性。

两个加载器要在 muonium.mixins.json 登记并用导出后的 LevelRenderer 检查实际命中。可用 -Dmuonium.performance.sectionCache=false 关闭复用，-Dmuonium.performance.verifySections=true 开启实机逐次核对。后者有额外开销，不能用于计分。跟随 Vulkan 的 LyricDevice 只在最多四槽的普通墨迹与平面管线上启用 LYRIC_FOUR_PAGES，其余模式保留完整采样器布局。独立 Windows HUD 使用各自的录制与回放路径。

## 3D 歌词世界合批（2026-12-27）

Vulkan 的 `LyricDevice` 通过 `LyricTexture.layout` 选择当前附件格式，创建渲染通道之后才能使用 `activeSubpass()` 取得已编译管线。全屏三角形取 `core/screentriangle`。测试实例要核对实际后端日志，缺少版本号的 options 会经数据迁移还原默认图形后端。

NeoForge 26.4.0.34-beta 在 `Minecraft.exitWorldAndClose` 开头经 `ClientLifecycleHooks.handleClientStopping` 向 `NeoForge.EVENT_BUS` 投递 `ClientStoppingEvent`。在该回调执行幂等的 `CloudMusic.shutdownPlayback()`，避免 JVM 退出时访问已关闭的加载器。

`Minecraft.close()V` 在关闭 RenderPearl 的 GPU 表面与渲染器后，经 `ClientLifecycleHooks.handleClientStopped` 投递 `ClientStoppedEvent`。在同一游戏总线接收后调用 `ListeningStats.flush()` 等待历史写入完成。该阶段不得重新创建渲染资源。

`WorldLyricsHudDraw` 取 `gameRenderer.mainRenderTarget()`，颜色与字形页通过本树已登记的 `GlTextureAccessor` 获取 GL 名称。保持两个加载器的访问器及 `GameRendererRenderLevelMixin` 注册。仅在本帧世界绘制回调消费数值批次，原有非 OIT 管线和 Vulkan 后端保留。

继承仓库根规范。2026-12-18 核对。此树单独维护 Minecraft 26.4，暂不将 26.4.1 纳入元数据。26.3 仍是共享业务的日常验证树。

- Java 25，Gradle 9.8.0。Fabric Loom 1.19.7 使用官方未混淆名称。开发 Loader 0.20.1，Fabric API 0.169.4+26.4 的元数据要求 Loader 至少 0.20.0。下限不等于实测组合。
- NeoForge 26.4.0.34-beta，发布下限暂取同版。ModDevGradle 2.0.147。分别核对实际解析的依赖、补丁和 Mixin 目标。不要将原版 JAR 的检查算作两个加载器的运行验收。
- 版本、依赖和插件以本树 gradle.properties、两个 build.gradle 和 wrapper 配置为准。客户端 version.json 的 resource_major 为 104。

## 适配边界

### Vulkan 窗口与 DXGI（2026-12-27，#66）

2026-12-28 增补。Fabric 与 NeoForge 的 SDL3 HWND 由本树 Display 提供。GlSurface.present 进入共享 beginComposite。VulkanGpuSurface 和 D3D12GpuSurface 在真正的 blitFromTexture 回调内进入 SkijaVulkanLayer.renderUi，先处理独立 UI 的交接，再执行本树原有合成与世界歌词。设置只切换模组界面。用 `muonium.dx12.composition.stats=true` 核对 game surface 与 renderer 两个独立字段，分别验证 preferDXGIPresent 开、关和 OpenGL 宿主。

分别核对 Fabric 0.20.1 / API 0.169.4+26.4 和 NeoForge 26.4.0.34-beta 的编译依赖。RenderPearl 的 `VulkanDevice.createSurface(long, BooleanSupplier, boolean)` 在 DXGI 可用且请求开启时创建 `D3D12GpuSurface`，普通路径创建 `VulkanGpuSurface`。两者均在渲染线程由 `Minecraft.renderFrame` 经 `FrontendGpuSurface.blitFromTexture` 进入 `blitFromTexture(CommandEncoderBackend, GpuTextureView): void`。共用 `VulkanSurfaceMixin` 在 HEAD 合成，`present()V` RETURN 计帧，`close()V` HEAD 释放。两端原有 Mixin 配置均已登记此类。

设备取自 `RenderSystem.getDevice(): GpuDevice`，经已注册的 `FrontendDeviceAccessor` 读取 `FrontendGpuDevice.backend: GpuDeviceBackend`。两个窗口字段分别名为 `vulkanDevice` 和 `device`，不能在多目标 Mixin 上共用字段别名。探针验收须核对日志中的实际窗口类、缩放、回读和呈现计数，仅看到 DXGI 能力启用不足以确认实际走了 DXGI。

原版 Screen、AbstractWidget 和 Hud 通过 GuiGraphicsExtractor 提取状态。鼠标坐标和部分刻从提取器读取。MouseHandler 的缩放坐标按 GUI 尺寸折算到 framebuffer 像素。Fabric HudElement、ScreenEvents.AfterExtract 和 NeoForge RenderHudEvent.Post、ScreenEvent.Render.Post 分端核对。世界歌词继续在 Fabric LevelRenderEvents.COLLECT_SUBMITS 和 NeoForge SubmitCustomGeometryEvent 收集。NeoForge 的 LevelRenderer 补丁已处理置顶节点，Fabric 仍须校验两处 frameHasAlwaysOnTopGizmos 调用。

GlBackend.createDevice 创建 FrontendGpuDevice。通过 FrontendDeviceAccessor 读取 backend，再用 GlDeviceAccessor 读取实例 stateManager。GlTextureAccessor 调用非公开类的 glId()。仅在 OpenGL 使用，不能在 Vulkan 上触发。GlSurface.present 入口在 SDL 交换前合成，close 时清理。Vulkan 在 VulkanGpuSurface.blitFromTexture 合成，窗口交换链归 MC。按颜色格式缓存单颜色附件 RenderPassLayout，按 activeSubpass 编译管线。全屏三角形用 core/screentriangle。GPU 回读在复制之后排入栅栏任务。

外部歌词纹理由 LyricTexture 管理。ExternalTextureProvider 在资源重载时借用句柄，releaseTexture 不释放显存。页淘汰、延迟回收和窗口关闭均由渲染线程显式释放。关闭时清掉 WorldBillboard 的槽位和管线引用，再释放纹理视图、纹理及 CPU 镜像。窗口重建不得复用旧设备的对象。

## 验收

26.4 两端的 `Minecraft.onResourceLoadFinished(GameLoadCookie)` 设置首次加载完成标志，`Minecraft.isGameLoadFinished()Z` 读取它。VulkanProbe 在该标志为真后才开始 120 帧计数，避免探针自动退出时资源线程仍在编译 Vulkan 管线。此条件不限制正常界面合成。

在本目录执行 .\gradlew.bat :fabric:test :fabric:build :neoforge:build。再分端运行 :fabric:runClient 和 :neoforge:runClient，核对 Mixin 命中、播放器与 HUD、输入缩放、世界歌词、资源重载、一起听、关闭和重进。OpenGL 与 Vulkan 分开验收，另测 Windows DX12 可选路径。Vulkan 探针参数见 VulkanProbe 和 VulkanSurfaceMixin。构建或静态测试通过不代表探针已运行。

### 2026-12-18 验证记录

- Java 25.0.3，Windows 11 x64，按上面的开发依赖运行。Fabric 的 :fabric:test 和 :fabric:build、NeoForge 的 :neoforge:build 分别通过。构建使用本机临时 Gradle init 脚本提供已缓存的同坐标依赖，未验证纯在线冷启动。两份主包通过 ZIP 校验并核对了版本范围与 Mixin 配置。
- 分别执行 :fabric:runClient、:neoforge:runClient，设置 JVM 属性 muonium.vulkan.probe、muonium.vulkan.probe.resize、muonium.vulkan.probe.exit 为 true。GTX 1650 上两个开发客户端均从 854×480 切至 960×540，各自回读 120 帧，零差异，呈现 120 帧后正常退出。
- 探针与正常 UI 互斥，仅验证 Vulkan 窗口合成、回读、缩放和退出。未验证正式包安装、Loader 下限、OpenGL、DX12、播放器交互、进入世界后的歌词和一起听。启动日志出现在线服务握手或认证失败，不能据此判断联网能力。
