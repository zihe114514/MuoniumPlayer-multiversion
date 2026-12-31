# 26.3 主开发车道补充规范

> 继承仓库根 `AGENTS.md`；共享源码另遵守 `muonium-common/AGENTS.md`。核对：2026-11-11。
> 26.3 是新功能宿主适配与实测基准，**不是共享层语言/API 基线**。

## 运行中加载播放器

本树 RuntimeHost 负责 Minecraft.gui 的屏幕切换、游戏版本与 RenderPearl 窗口提交。Fabric API 0.161.0+26.3 的 afterExtract 使用五个参数，HUD 使用提取器和 DeltaTracker，NeoForge 26.3.0.16-beta 使用 RenderGuiEvent.Post。普通安装沿用原入口与 Mixin。复用原 SkijaHost、SkijaVulkanLayer 和 DxSession，验证规则见仓库根的「主包运行期接入与版本维护」。

运行中加载的渲染挂点从实际入口及描述符出发。遇到方法包装时，用共享 `RenderBody` 在当前类里定位唯一、参数槽兼容、具备全部必要指令的实现。保留入口和返回点语义。多个候选、局部指令分散或目标缺失时应报告失败，禁止按模组名称猜测。

26.3 OpenGL 只在播放器自身资源发生切换时复用已有游戏管线。资源包顺序、普通重载、用户主动更换资源包和 Vulkan 仍由游戏处理。修改 `RuntimePipelines` 时核对本树的 ShaderManager、PipelineCache 和重载监听器顺序，验证延迟调度、启停归还以及用户重载后的缓存所有权。26.4 的管线键和构造参数已变，不能直接复制此实现。

## API 使用与移植约束（强制）

- 本树分为 **Minecraft 26.3 × Fabric** 与 **Minecraft 26.3 × NeoForge** 两个独立核实组合；分别以当前实际解析的 loader/API 依赖、映射和访问配置为准。主开发树身份不赋予本树 API 跨版本有效性。
- 禁止编造 API、猜签名或凭其他版本套用。新增/替换调用先核实本组合依赖源码或字节码；同树现有调用、相邻版本、通用示例及本文快照都不能单独证明兼容。
- 类/成员、事件注册位置与阶段、线程、网络、GUI/输入、渲染及 Mixin 目标逐触点确认；同树另一个加载器能用，不代表当前加载器也能用。
- 跨树/跨加载器只复用已确认一致的业务语义；底层适配按实际分别实现，不为统一代码强行套用 API。
- 查不到准确依据时明确“未确认”，不得猜替代 API、用空实现假装支持或通过升级依赖掩盖问题。执行根规范「API 与版本事实」的证据要求。
- 分别记录两组合的核实、编译及实测结果；未验证不得写成通过，一侧成功不得称“双加载器已兼容”。

## 区块绘制与世界歌词（2026-12-29）

- 26.3 Fabric Loader 0.19.5、Fabric API 0.161.0+26.3 和 NeoForge 26.3.0.16-beta 的 LevelRenderer 字节码分别核对过。两端的 `extractSectionDrawGroups(ZLjava/util/List;Ljava/util/Map;)I` 在分发器加锁后逐区块读取 SectionMesh。原版循环从位置 94 开始调用 ChunkSectionLayer.values()，位置 13 的局部变量是唯一的 SectionMesh。两端的 `DynamicGpuData.ChunkSectionInfo(int,int,int,float)` 和 `DynamicGpuData.IndexedDraw(int,int,int,int,int)` 是只含标量的不可变记录。
- SectionDrawMixin 只在上述提取方法内筛选空层、复用完全相同的记录。两个组合的 `SectionMesh.SectionDraw` 位于局部槽 20，调用 `SectionRenderDispatcher.getRenderSectionSlice(SectionMesh, ChunkSectionLayer)` 位于偏移 140。每个组的新 `ArrayList()` 分别在 Fabric 的 471 和 NeoForge 的 468 创建。只传递上一轮的容量提示，新旧列表相互独立。
- SectionMeshMixin 仅在原版 CompiledSectionMesh 自身保留其层掩码和弱引用。两端的 CompileTask 都会构造新网格，ResortTransparencyTask 只重排 TRANSLUCENT。仅 SOLID 与 CUTOUT 的非自定义索引、已上传且未关闭的切片可命中。分发器变更、回收、setVertexBufferUploaded(ChunkSectionLayer)、setIndexBufferUploaded(ChunkSectionLayer) 或 close() 都会使缓存失效。透明层、特殊网格和分发器子类继续从原处查询。两端均检查 `GpuBuffer.isClosed()Z`。不得跨网格持有设备资源。
- 更换加载器、映射或渲染器后须重新核对注入点。可用 `-Dmuonium.performance.sectionCache=false` 关闭运行优化。用 `-Dmuonium.performance.verifySections=true` 在移动视角诊断中逐次与原版查询的缓冲身份和偏移比较。此类检查不参与性能计分。
- 26.3 的 `PoseStack.isEmpty()Z` 表示回到根位，复用姿态栈前必须满足这个条件。图集页局部写入和 `DynamicTexture.upload()V`、`close()V` 会通知 DX12 副本失效。两个加载器的 `muonium.mixins.json` 和运行时导出的 LevelRenderer 都须核对。探针源码位于 [bench](bench/README.md)，不得进入交付包。

### Vulkan 的 HUD 重绘与呈现

- 26.3 Fabric 0.19.5 与 NeoForge 26.3.0.16-beta 分端核对过 Minecraft.renderFrame 中的 blitFromTexture、CommandEncoder.submit、GpuSurface.present 顺序，位置分别为 606/686/716 和 619/699/729。VulkanCommandEncoder.submit()V 关闭 VulkanQueue.Submission，由 vkQueueSubmit2KHR 向同一图形队列提交。VulkanGpuSurface.present()V 的 RETURN 之后才能将已排队的备用图层标为可写。
- 普通 HUD 可复用另一个已交给 Skia 的图层。两张纹理归窗口所有，额外一张最多 32 MiB。重用上一张时不交换。主界面、实时底图、生成帧路径和同帧重复写保持原来的显式提交。窗口重建先排空队列再释放借用的表面和纹理。可用 -Dmuonium.performance.rotateVulkanHud=false 对照。
- 窗口诊断只在 Minecraft.isGameLoadFinished()Z 为真后运行。两端的 onResourceLoadFinished(GameLoadCookie) 都更新 gameLoadFinished，避免探针自动退出时资源线程仍在创建管线。游戏内正常绘制不受这个诊断闸门影响。
- 两端都完成Vulkan 窗口探针的 120 次逐帧颜色回读、120 次呈现、118 次图层轮换和一次窗口尺寸变化。此处验证的是游戏 Vulkan 的窗口层，Windows 独立 HUD 的提交另计。

## 配置快照

| 项目 | 当前值/来源 |
| --- | --- |
| MC / 外壳 | `26.3`；`fabric/` + `neoforge/` |
| Java 目标/运行 / daemon | 25 / 25；两侧 `build.gradle` 与 `gradle.properties` |
| Fabric Loader 开发 / 下限 | `0.19.5` / `0.19.3` |
| Fabric API | `0.161.0+26.3` |
| NeoForge 开发 / 下限 | `26.3.0.16-beta` / `26.3.0.0-beta` |
| Fabric / NeoForge 插件 | `net.fabricmc.fabric-loom 1.17.20` / `net.neoforged.moddev 2.0.147` |

## 新功能开发顺序

1. 中立业务、数据和算法直接放共享根，不在本树先放一份临时副本。
2. 先完成本树 compat/外壳适配与双加载器验证，再逐项回适其余六树。
3. 共享调用契约按七树可实现的语义设计，不能向共享层暴露仅本树存在的类型/方法。
4. 给出七树能力/降级与验证结果。只在本树实现的阶段性功能必须明确标注，不能把未移植当成版本天生不支持。
5. 共享改动按根规范第 8.2 节选择验证组合。主开发树通过只说明已测范围，不外推其余车道。

## 本树不可退回的实现约束

- 官方 jar 未混淆，Java 25，Fabric 非重映射。不能添加 `client_mappings`、Yarn/intermediary 或旧 remap 任务。
- 当前窗口/输入后端是 **SDL**。按本树 Display/Keyboard/Mouse、入口和 mixin 维护窗口句柄、scancode 与鼠标状态，不换回 GLFW 模板，也不把它直接复制到旧树。
- Screen 使用 `GuiGraphicsExtractor`/`extractRenderState`；渲染状态采集、世界提交、Skija 最终合成不是同一个阶段。改挂点前确认顺序和 GL/纹理拥有者。
- GL/GPU/相机等类路径按本树真实 API；不能仅因同属 26.x 就直接覆盖 26.1.2/26.2。
- NeoForge 当前依赖为 **beta**，交付时如实说明。MDG `2.0.147` 用于解决旧插件面对上游 HolderSet 访问变化的重编译问题，不能回退到 `2.0.144` 来“统一版本”。
- Kotlin 前置已移除；不要在 loader 元数据或构建里重新加回 FLK/KFF 或 kotlin-stdlib。
- 真实 GPU/性能探针有运行环境要求；跳过或环境不满足时明确报告，不将普通单元测试冒充 GPU 验收。

## 验证

在仓库根 PowerShell：

```powershell
.\tools\build-all.ps1 -Versions '26.3' -Task ':fabric:test' -KeepOldJars
.\tools\build-all.ps1 -Versions '26.3'
```

在本树目录：

```powershell
.\gradlew.bat :fabric:runClient
.\gradlew.bat :neoforge:runClient
```

保留 `Port263StaticTest`、布局、输入、渲染与打包守卫。按影响实测启动/切歌/切屏、SDL 输入、resize/失焦、世界歌词/光影及资源释放；性能结论记录场景、基线和测量数据。


### Windows 独立界面层（2026-12-28）

NeoForge 26.3.0.16-beta 的 `Minecraft.exitWorldAndClose()V` 经 `ClientLifecycleHooks.handleClientStopping` 投递 `ClientStoppingEvent`，由播放器停止播放。随后 `Minecraft.close()V` 关闭 GPU 表面与渲染器，经 `handleClientStopped` 在 `NeoForge.EVENT_BUS` 投递 `ClientStoppedEvent`。仅在后一事件等待 `ListeningStats.flush()` 完成，避开 FML 关闭模块后的类加载。

Fabric 和 NeoForge 经共享 MuoniumPlayerExtension.init 登记 Display::getHwnd。SDL3 游戏窗口上的 Direct3D 12 和 Vulkan 界面由 DxPresentation 管理独立代。保留 GlSurfaceMixin 的 GgtuFrame.handled() 守卫以及 IRC 依赖的 compositeFrame(int)、composeLayers(int)。VulkanGpuSurface 的 blitFromTexture 在 SkijaVulkanLayer.renderUi 中尝试交接，afterPresent 统计真实帧。窗口线程交接，合成线程独立 Present，不读 SDL 或游戏对象。世界歌词留在游戏。普通截屏与其他指定目标 FBO、依赖游戏纹理或岛屿顶层回调的场景须检查回退。

实时玻璃依赖 GL 互操作。核对日志中的 GPU layer handoff、尺寸变化和后端热切换，确认采样按游戏帧更新，独立队列仍可提交运镜。无法取得同适配器输入时保留普通独立输出能力。验证独立动画需关闭 composition.probe，分开记录 gameSwaps、dxgiPresents 与 uiBetweenUpdates。

在设置 MUONIUM_DX12_NATIVE 和 MUONIUM_VULKAN_INTEROP=1 后检查 CompositionPlaybackTest 和 DxInteropTest，额外在带 IRC 的成品中分开验证独立提交和宿主耗时。诊断标记不得作为真实 UI 动画的证据。

### OpenGL 窗口的旧共享纹理模式

本树 Fabric Loader 0.19.5 + Fabric API 0.161.0+26.3 和 NeoForge 26.3.0.16-beta 分别核对。两端 LWJGL OpenGL 3.4.3 与 Skija 0.143.17。此兼容模式使用 RenderPearl OpenGL 和 `-Dmuonium.dx12.composition=false`，不开启独立 Vulkan。启动参数、DLL 编译和探针见 [原生模块说明](../native/d3d12/README.md)。

两个加载器现有的 `GlSurfaceMixin` 都针对 `com.mojang.renderpearl.backend.opengl.GlSurface`。升级逐端核实 `present()V`、`close()V` 和 Window.getWidth/getHeight 的像素尺寸，确认 `present` 中的 SDL 窗口交换时序。HEAD 在 FBO 0 合成，RETURN 只用于探针计数，close HEAD 在 GL 仍可用时释放导入。

共享根 `compat/d3d12/` 和 `render/skija/DxSession` 负责七树设备与合成，版本差异留在本树。普通 UI 由 DxCapture 在游戏线程录制，DxWorker 在独立线程回放。DxOverlay 负责异步后端生命周期，DxProbe 为可选探针。玻璃、外部纹理、置顶歌词和顶层叠加由窗口线程自有的 DxGpu 接管，GlExchange 负责双向传输，DxLyrics 使用本树 LyricPresentRenderer 的矩阵和页段。禁止把 GL 借用图、直接上下文或可变界面对象交给工作线程。窗口尺寸变化或关闭前先撤掉外部图像源并清理材质、HUD、图集借用和共享句柄。升级时独立核对窗口、类路径、Skija ABI 和驱动扩展。

在运行 `:fabric:test` 前将环境变量 `MUONIUM_DX12_NATIVE` 设为当前 ABI 5 DLL 绝对路径。检查 DxInteropTest.roundTripOnWin64 确实运行，普通测试未设置此变量时只验证投影和缓冲区协议。游戏探针和真实界面另验。

### Vulkan 渲染与互操作探针（2026-12-18）

本树分别核对 Fabric Loader 0.19.5 + Fabric API 0.161.0+26.3 和 NeoForge 26.3.0.16-beta，均解析到 LWJGL Vulkan 3.4.3 和 Skija 0.143.17。两侧的 `muonium.mixins.json` 都注册本树的 `VulkanSurfaceMixin` 和 `GlSurfaceMixin`。由实际窗口类型选择路径，OpenGL 沿用原有 present 入口。Vulkan 首次挂接前跳过界面提取，缺原生库走原有重评，提交失败停用当前窗口图层。

升级时逐加载器复核 `Minecraft.renderFrame` → `GpuSurface.blitFromTexture` → `CommandEncoder.submit` → `GpuSurface.present`。本树目标为 `com.mojang.renderpearl.backend.vulkan.VulkanGpuSurface`，参数类型在 `renderpearl.backend.api` 和 `renderpearl.api.textures` 下。合成由 `RenderSystem.getCompiledPipeline`、`RenderPass.setPipeline` 和 `RenderPass.setUniform` 绑定窗口管线和采样器。

在渲染线程的 `VulkanGpuSurface.blitFromTexture(CommandEncoderBackend, GpuTextureView)` 入口，窗口首次用 `DirectContext.makeVulkan` 借用游戏设备和图形队列。播放器和 HUD 在 Skia 离屏绘制。MC 将专用单采样 RGBA8 纹理从 GENERAL 转到 COLOR_ATTACHMENT_OPTIMAL 并提交。Skija 依次画 HUD 和界面快照，按窗口 blit 的纵向翻转补偿 Y 轴并提交。MC 转回 GENERAL 后按预乘透明度采样合成，交换链和 present 信号量仍归游戏。仅释放图层时等待队列空闲。重建尺寸时先关借用的 Skia 对象再释放 MC 纹理，窗口 close 时释放缓存和上下文。

玻璃模式在 Skia 提交后、MC 合成前用 GPU blit 采集游戏底图，下一次绘制读取。传输前后对源图 GENERAL 和采集图 SHADER_READ_ONLY_OPTIMAL 做布局及读写屏障。封面等已解码素材使用 Skia 光栅图像按需上传，更新、删除和退出时关闭旧图像。Vulkan 下灵动岛将底图与当前 HUD 和主界面快照合成后用于折射。

世界歌词的绘光拖尾与商籁整幕使用 `VulkanLyricCanvas`。Skia 在同一图形队列回放 Picture，MC 用 `lyric_straight` 转为直通 alpha，按帧槽复用。常规模式照旧提交世界几何，光影采集模式在 `blitFromTexture` 内、Skija HUD 合成前用 `LyricPresentRenderer.drawVulkan` 绘制，通过 RenderPearl 的编译管线和 `setUniform` 绑定纹理。即使本帧没有 HUD 也必须消费已采集的歌词。窗口失效回退世界绘制，GPU 画布不可用时沿用 CPU 拖尾和逐字商籁。变更渲染顺序需复核同一槽重复写入、窗口退出、切换长短句、普通与加色混合及镜头投影。验收应分别检查真实界面方向、背景、缩放与 HUD、探针读回和 OpenGL 回归。

整行辉光和 Ultra 逐字辉光在图集未命中时由 `GpuTextGlow` 生成。OpenGL 用偏移视口写入图集，Vulkan 按窗口复用临时纹理，通过 `CommandEncoder.copyTextureToTexture` 将直通 alpha 的结果写到图集指定区域。关闭窗口时释放临时纹理和运行时着色器。`-Dmuonium.lyrics3d.gpuGlow=false` 可单独回退原始 CPU 辉光。验证时检查非零偏移、相邻格以及长短行交替。Vulkan 动画封面复用暂存位图和 GPU 表面，灵动岛与电影转场在主界面之后按序绘制，无 HUD 时也要消费回调。

恢复播放会话时，封面可能早于首次窗口合成到达。分配纹理时由本树 GLStateManagerImpl.generateTexture() 读取实际设备的 backendName()，Vulkan 直接分配应用句柄。SkijaImages 暂存像素，首次有上下文并采样时创建光栅图像，更新、删除和关闭时清理旧数据。回归应保留已有会话并检查开机封面上传。

在 Minecraft 视频设置选 Vulkan 并重启。启动目标客户端时给游戏 JVM 传 `-Dmuonium.vulkan.probe=true`，可加 `-Dmuonium.vulkan.probe.resize=true` 在第 60 帧切换窗口尺寸，`-Dmuonium.vulkan.probe.exit=true` 在回读完成后退出。默认均关闭。核对日志显示实际使用 Vulkan 和 `[Muonium/VulkanProbe] PASS checked=120 mismatches=0 presented=120`，要求缩放时还需 `resized=true`。检查的是最终 blit 之前主颜色纹理的局部 RGB 和 present 返回次数。普通 JUnit、构建及 OpenGL 启动均不能代替这项验证。

### 3D 歌词换句与局部颜色转换（2026-12-26）

本树 Fabric Loader 0.19.5 + Fabric API 0.161.0+26.3 和 NeoForge 26.3.0.16-beta 分别核对了实际游戏 JAR。两端的 `com.mojang.renderpearl.api.commands.RenderPass.enableScissor(int,int,int,int)` 返回 void。FrontendRenderPass 校验正尺寸与区域边界，VulkanRenderPass.setScissor 将偏移和尺寸原序传给 VkRect2D。若升级后改变原点或窗口翻转逻辑，须重新验证源图与直通 alpha 目标的坐标。

花信由 WorldBillboard 在当前渲染线程同步调用 BlossomDraw，借用 OpenGL 或 Vulkan 的 Skia 表面。两端分别核对了 AbstractTexture.getTexture() 返回 GpuTexture、GlTexture.glId() 返回 int、VulkanCommandEncoder.submit() 返回 void。沿用原纹理所有者、批末提交和同帧覆盖前的提交顺序。直绘前清除该槽的 Picture 命中与就绪标记，拒绝或在提交世界几何前报告 DrawFailed 时当帧回到录制路径。DX12 仍走 Picture。

花信预订只复用 WorldBillboard.ensureTrailTarget 的容量分配，与可见绘制共享纹理注册及退役队列。VulkanLyricCanvas.prepareSource 只对新源图执行一次初始化和提交，不更新内容命中或最后绘制帧。同帧再次覆盖仍要提交前次读取。批内共用 CommandEncoder、CompiledRenderPipeline 和最近点采样器，不跨批缓存，资源重载后重新取得。两加载器实际游戏 JAR 均核对了 TextureManager.register(Identifier, AbstractTexture) 返回 void、FrontendGpuDevice.createCommandEncoder() 返回已有的 CommandEncoder、RenderSystem.getCompiledPipeline(RenderPipeline) 返回 CompiledRenderPipeline、SamplerCache.getClampToEdge(FilterMode) 返回 GpuSampler。直通转换在透明和不透明处原值写回，半透明像素沿用整数反预乘。直绘预热依赖 Skija 0.143.17 的 Surface.makeSurface(int, int) 及 Canvas.drawImage(Image, float, float)，不得借用宿主可见区域当临时画布。

VulkanLyricCanvas 在入队前记下花信直绘返回的保守整数范围，或从花信、绘光的当前 Picture 取得范围，批末不读取已关闭的 Picture。局部转换先清空旧目标，采样范围与输出纹理容量保持原样。整图、辉光与无有效范围时继续按完整尺寸处理。批末失败也要清掉暂存区域。对照须从同一张 Skia 源纹理分别转换全图和局部，交替长短句、移动位置并比较整张 RGBA，包括旧笔迹区域。普通窗口探针只覆盖合成和呈现，不能单独证明歌词像素一致。

花信首次采样用的 8×1 表面从本槽源图按需派生。OpenGL 随 SkijaTrailRenderer.Target，Vulkan 随 VulkanLyricCanvas 管理，关闭时先释放采样表面再释放源图。两端只在直绘前消费已就绪的遮罩键，调用 WorldLyricsRenderer.BlossomDraw.primeMasks(Surface, Surface) 后必须保存返回的 Surface，不能把跨上下文的临时表面放进共享字体缓存。空批次不新建表面。

### 绘光拖尾提交与预热（2026-12-26）

26.3 Fabric Loader 0.19.5（Fabric API 0.161.0+26.3）和 NeoForge 26.3.0.16-beta 沿用下节的收集阶段。WorldBillboard 实现 StrokeHost，同步消费一行数据后才能返回。分块绘制直接写直通 RGBA。通用画笔路径保留原来的暂存和转换，不能把笔画数组交给延迟执行的几何回调。绘光仍使用原来的文字混合方式，花信的透明度规则只用于花信。

两端分别核对了本树解析的游戏、加载器和 API 字节码。Fabric 在 ClientModInitializer.onInitializeClient() 中用可访问的 RenderPipelines.registerOptional(RenderPipeline) 登记，返回 RenderPipeline。NeoForge 里该方法私有，由 Minecraft 构造期间的 ClientHooks.initClientHooks → RenderPipelines.registerCustomPipelines → ModLoader.postEvent 在模组总线派发 RegisterRenderPipelinesEvent，使用 registerOptionalPipeline(RenderPipeline) 返回 void。两个入口只登记描述。ShaderManager 在资源加载时编译可选管线，绘制通过 RenderSystem.getCompiledPipelineNullable(RenderPipeline) 取当前的 CompiledRenderPipeline，重载后不能复用老句柄。

分块着色器位于本树 assets/muonium/shaders/core/lyric_trails.fsh。两端 CommandEncoder.transientMemory() 的 allocateGpuMapped(long,long,int) 返回 GpuBufferSlice.MappedView。以 DeviceLimits.minUniformOffsetAlignment() 对齐，写入后关闭映射，RenderPass.setUniform(String,GpuBufferSlice) 绑定当前批次。两块 std140 缓冲分别为 14352 和 16384 字节。分块绘制只使用输出纹理，不改变源纹理布局。只有通用画笔、花信和辉光按需建立 Ganesh 源图。同槽再次绘制必须先处理之前待转换的内容。

Vulkan 在窗口呈现前经 SkijaVulkanLayer.renderUi 和 WorldBillboard.releaseIdleVulkanCanvases 进入菜单预热。只在游戏已加载、没有世界、已选绘光且启用世界歌词时推进。分块路径借用辉光暂存图绘制一块透明样本。分块管线失败后当前窗口使用原画笔，可用 -Dmuonium.lyrics3d.vulkanTiles=false 对照。预热不分配图集格、不发布世界行槽。窗口销毁时清理暂存图和预热进度。

### 3D 歌词可见性与墨格交接（2026-12-26）

26.3 Fabric Loader 0.19.5、Fabric API 0.161.0+26.3 和 NeoForge 26.3.0.16-beta 的游戏字节码分别核对。GameRenderer.renderLevel() 调用 ProjectionMatrixBuffer.getBuffer(Matrix4f) 后进入 LevelRenderer.render，视图乘入模型视图栈后进入 submitFeatures。Fabric rendering-v1 27.0.14 的 LevelRendererMixin 在该方法返回时触发 COLLECT_SUBMITS，NeoForge 由该方法派发 SubmitCustomGeometryEvent。沿用现有投影捕获和收集入口，不新增注入。

WorldBillboard 在 pushBillboard 后使用 PoseStack.last().pose() 的 Matrix4f。WorldLyricsHudDraw.outsideCanvas 使用 liveProjFresh、bobConjValid 和 CameraRenderState.viewRotationMatrix 校验本帧矩阵。普通世界姿态已经含防抖，最终合成采集则分别按有无防抖检查，任一可能可见时均绘制。光影启用且未走采集时不做此判断。JOML 1.10.9 的 Matrix4f.set(Matrix4fc)、mul(Matrix4fc) 返回 Matrix4f，get(float[]) 按列主序输出，isFinite() 返回 boolean。矩阵临时区仅限渲染线程同步借用。客户端合成探针不能代替真实世界转身、第三人称和光影包验证。

LyricGlyphAtlasBridge 仅因 PageTexture.uploadSub 在返回前已将输入写入独立 NativeImage 和页镜像，才声明 acceptsBorrowedPixels()。若改成延迟读取数组，必须同时撤销该能力或在返回前复制。异步墨格任务不得接触 MC 纹理、页句柄或上传入口。

### 商籁文字平面验证（2026-12-19）

商籁主体位于共享 `core/lyrics3d/Sonnet*`。正常渲染为透明 Skija Picture，经 `drawSonnetCanvas` 送进 3D 平面，与绘光拖尾使用不同的纹理槽。GPU 画布不可用或提交失败时走逐字商籁，不在渲染线程回放整幅 CPU 位图。不新增背景或 MC 挂点。

2026-12-19 核对线程归属。渲染线程管理场景、字体、整幕 Picture 和 GL 辉光缓存。商籁遮罩预热可将封口的纯文字 Picture 交给 `Muonium-SonnetMask` 独占回放和关闭。工作线程交付不可变的 A8 位图和 CPU Image，不访问宿主、共享字体缓存或 GL。交付前取消由工作线程释放，交付后由渲染线程管理和释放。退出世界、关闭歌词、无歌词和 `SkijaHost.shutdown` 沿用共享清理。验证缓存改动时用 `SkijaTrailGpuTest` 对照分步预热、换色命中和清空缓存后重绘的像素，并覆盖 `SonnetCanvasRendererTest` 的异步取消和字体回收。

`SonnetGpuProbeTest` 留在本树：它依赖本树 `SkijaTrailGpuTest` 的隐藏 SDL/OpenGL 和 MC RenderSystem 夹具，并实际执行 GPU 回读对照。需要显式 `-Dmuonium.ci.skipSkijaNative=false -Dmuonium.test.gpuTrails=true` 传进测试 JVM；普通 test 跳过它不构成 GPU 通过。此探针与源码/单测通过仍不等于 Minecraft 实际场景、光影或其他版本/加载器实测通过。验证范围仍遵守用户当轮授权，禁止自行扩展构建。


2026-11-30：普通世界通路的商籁整幅画布使用 `WorldBillboard.SONNET_CANVAS_PIPELINE` 与本树 `worldlyrics_text` 着色器，避免 vanilla `text.fsh` 的 alpha<0.1 裁剪吞掉细线/入退场尾部。`SonnetGpuProbeTest` 核对本树管线对象，并编译本树和共享老版 GLSL，分别验证低 alpha 合成；光影包继续按既有 beacon/final-present 分发，探针不代替各加载器的游戏实测。

## 全局设置与 HUD 工作室（2026-11-29）

设置界面没有本树专属代码：`SPlayerSettings*` 弹层与 `hudstudio/` 工作室都在共享根，由两侧既有 sourceSets 挂载，边界见根规范 6.2 与 `muonium-common/AGENTS.md` 3.1。本树只有 `compat/mc/SettingsHostAccess` 这一处 MC 触点：取当前屏幕与打开界面用 `Minecraft.getInstance().gui.screen()` / `gui.setScreen(...)`；26.1.2 及更早的树直接读 `screen` 字段、调 `setScreen(...)`，改垫片时逐树核实，不跨树套用。

本树 raster 探针留本树并登记 OPTIONAL_TEST：`core/screens/ncm/SPlayerSettingsRenderProbeTest` 与 `SPlayerSettingsSearchProbeTest` 依赖本树 Minecraft/Screen 夹具与 Windows 原生 Skija，只验证离屏版式，登记不代表游戏内交互已验收。HUD 工作室的单元测试在共享测试根，随七树 Fabric 测试执行。

旧 Skija 设置中心的六个适配触点、`mixin/configskija/ConfigToastMouseMixin`、两侧 `muonium.mixins.json` 的对应注册项以及 `MConfigHudRenderProbeTest` 已随旧界面移除，不再登记。`MuoniumPlayerClient` 里不再有 H 键分派、`dev_open_hud` 触发器或 `SkijaConfigService` 的 tick/HUD/屏幕回调；`isHudEditorScreen` 只认 `HudStudioScreen`。

`WorldBillboardCanvasPictureCacheTest` 依赖本树 `WorldBillboard` 包可见嵌套类型 `CanvasPictureCache`（其他六树未定义），按版本差异测试登记 OPTIONAL_TEST；它与设置界面无关。

## Gnetum 与独立 HUD（2026-12-26）

26.3 Fabric Loader 0.19.5、Fabric API 0.161.0+26.3 及 NeoForge 26.3.0.16-beta 分别核对了解析的游戏 JAR。两端 HudFrameMixin 只在 Gui.extractRenderState(DeltaTracker, boolean, boolean) 内围绕 Hud.extractRenderState(GuiGraphicsExtractor, DeltaTracker) 登记一次 Skija 请求，保留原版 HUD 事件的故障提示。NeoForge 外壳的 HudLayerGateMixin 在 GuiLayerManager.render 入口先按取消处理，通过 Pre 后在 renderInner 的调用前放行。追帧以最后一次进入的分支为准。不得用元素回调计数代替真实帧，不再调用 GnetumCompat 或写其配置。

两端使用各自加载器判断是否同装 Gnetum。开启快速启动且无启动修复页时，StartupGateMixin 将原版初始任务经 Minecraft.schedule(Runnable) 入队，等初始化尾部的元素收集结束后再进世界。NeoForge 客户端停止事件在模组类加载器关闭前运行原有播放器收尾，JVM 钩子保留为一次性后备。验证要覆盖全新配置快速进世界、正常进世界、隐藏 HUD、暂停拖动、切屏和退出。双后端的图层顺序与缓存条件见 GUI 渲染实现约定。

### HUD 局部合成（2026-12-26）

两端按本树 GUI 约定共用 HudRegions。只在可证实边界且窗口大小一致时限制最终混合区域。GL 批内一次性恢复游戏状态，Vulkan 在同一个 RenderPass 内按区域采样，Skia 交还与玻璃采集同帧时合并命令缓冲。不得把合并录入解释为取消图形队列依赖。新组件绘制需验证阴影、叠层、移动旧位置、变换矩阵及未知扩展回退。使用 HudRegionsTest、真实 GL 探针及双加载器双后端游戏回读对照，计时与读回分开运行。

### 第四阶段 HUD 动画时钟（2026-12-26）

26.3 两端使用 HudFrameClock。在本帧提取时采样时间，按基础层和延后绘制的玻璃岛分别判断到期，分别从本层上次实际绘制计算动画时间。缓存命中仍要向当前游戏画面合成。只有实际绘制的作用域可以复用一次播放毫秒读数，不能把暂停、拖动、切歌前的值传到下一帧。全局选行、歌词偏移、音频线程和镜像外推继续遵守既有播放约定。普通玻璃可复用 Skia 自管目标，OpenGL 实时玻璃保持逐帧采集。Vulkan 顶层独立刷新时要使最终合成层同时失效。回归覆盖 HudFrameClockTest、SkijaHudCacheTest 与四个游戏组合，分开比较默认实时与普通采集。

### HUD 缓存合成开销（2026-12-26）

尺寸和边界可信时保持局部合成，正式路径不做运行时 GPU 竞速。HudRegions 在收集和合并矩形时更新面积，重置时清零。SkijaGlBlit 只切换和恢复实际需要改变的 GL 状态，保留原有上下文状态快照。用 HudRegionsTest 和真实 GL 状态恢复探针回归，双端分别核对 OpenGL 与 Vulkan 的像素覆盖和歌词时间。

### 26.3 内嵌 IRC 与 HUD 合成（2026-12-27）

IRC 的 PlayerFrameUnderIrc 通过 SkijaHost.compositeFrame(int) 传入本次提前合成的目标帧缓冲。26.3 专用 PlayerFrameTargetMixin 围绕 composeLayers(I)V 保留底图采集、世界歌词顺序与合成结束清理。开发运行未必加载嵌套库。改合成流程后须核对两个加载器最终 JAR 中的 IRC 注入目标，并用内嵌包进游戏检查首帧。旧库和修复库都标为 2.8.1，不能只凭版本号判断。

### 3D 歌词世界合批与绘光网格（2026-12-27）

普通 OpenGL 优先使用共享 `GlLyricBatch`。世界收集只写入数值，`WorldLyricsHudDraw` 在同帧 `GameRendererRenderLevelMixin` 的关卡绘制后回调，从 `gameRenderer.mainRenderTarget()` 借用 RenderPearl 颜色目标。检查视图和投影，不能跨帧保留借用的模型、纹理或画布。光影采集和商籁仍经原宿主。以下原版节点网格适用于宿主提交路径。要恢复改动前的绘光对照，需同时关闭 `muonium.lyrics3d.batch`、`muonium.lyrics3d.ribbon` 和 `muonium.lyrics3d.vertexGlow`。

26.3 Fabric Loader 0.19.5、Fabric API 0.161.0+26.3 和 NeoForge 26.3.0.16-beta 的普通世界绘制支持两项独立对照。启动参数 `-Dmuonium.lyrics3d.ribbon=false` 恢复行画布，`-Dmuonium.lyrics3d.vertexGlow=false` 恢复逐亮度烘焙。Vulkan 经 `LyricDevice` 使用 RenderPearl 的 VertexFormat、组合图像采样器和已编译管线。DX12、光影包和最终合成采集沿用既有路径。上述开关不改持久化设置。

两端分别核对编译类路径中的游戏字节码。CustomFeatureRenderer.buildGroup 调用 SubmitNodeCollector.CustomGeometryRenderer.render(PoseStack.Pose, VertexConsumer)，读取 Pose.pose() 的 Matrix4f。VertexConsumer.addVertex(Matrix4fc,float,float,float) 与 setColor(int)、setUv(float,float)、setUv2(int,int)、setNormal(float,float,float)、setUv1(int,int) 都返回 VertexConsumer。继续经现有 LyricOnTopSubmitter 提交，回调只能捕获不可变行快照，不能持有同步借用的 Strokes。复用保留弱透明度的文字管线，独立 RenderSetup 不调用 sortOnUpload，以保持同一行内的笔画及三角形顺序。

纹理由 NativeImage(Format,int,int,boolean) 和 setPixelABGR(int,int,int) 写入，DynamicTexture(Supplier<String>,NativeImage) 建图，TextureManager.register(Identifier,AbstractTexture) 接管。close 时撤销材质引用。仅本树的 HuiguangRibbonGpuTest 依赖 SkijaTrailGpuTest.Gpu 提供的 SDL3 夹具，测试 JVM 需启用 `muonium.test.gpuTrails=true` 和原生 Skija，计时另开 `muonium.test.ribbonBenchmark=true`。离屏测量与实际游戏帧间隔分别报告。
