# 26.2 车道补充规范

## 运行期加载约定

本树 Fabric API 0.158.0+26.2 的屏幕提取回调接收五个参数，HUD 接收提取器和 DeltaTracker。NeoForge 26.2.0.72 使用 RenderGuiEvent.Post。RuntimeHost 接入 Blaze3D 的 GlSurface 和 VulkanGpuSurface，窗口设备和纹理类型以本树为准。 两种入口使用同一个主包。适配变更须按仓库根的运行期维护规则分别核对实际接口和游戏启动。

## 区块绘制与歌词设备（2026-12-29）

启动时的 `SectionDrawMixin` 只适用于原版区块循环。其他渲染器用 `@Overwrite` 替换同签名的方法后，Mixin 会先检查归属和优先级，再统计指令匹配数。仅设置 `require = 0` 仍可能在准备阶段引发启动崩溃。Fabric 和 NeoForge 的配置都须注册 `VanillaSectionSelector`，在目标选择阶段排除已经标记 `MixinMerged` 的方法。保留原版方法中的缓存处理，不按模组 ID、版本或优先级猜测所有权。

回归时分别验证普通安装和运行中加载。26.2 Fabric 的复现组合为 Fabric Loader 0.20.1、Fabric API 0.161.1+26.2、Sodium 0.9.2+mc26.2，另用 0.9.4+mc26.2 和无替换渲染器的组合对照。普通启动必须越过 `LevelRenderer` 初始化并识别已安装状态，热加载必须收到播放器的真实首帧。

已分别核对本树 Fabric Loader 0.19.3 与 API 0.158.0+26.2、NeoForge 26.2.0.72 的实际编译依赖。LevelRenderer.prepareChunkRenders(Lorg/joml/Matrix4fc;)Lnet/minecraft/client/renderer/chunk/ChunkSectionsToRender; 在一次提取中只读同一形参，循环内 Matrix4f(Matrix4fc) 生成的快照只交给 DynamicUniforms.ChunkSectionInfo。DynamicUniformStorage.writeUniforms 通过 GpuBufferSlice.map 映射当前缓冲，在返回前调用 ChunkSectionInfo.write。Std140Builder.putMat4f 只读矩阵写入 ByteBuffer。@Share 将副本限制在本次调用，禁止借给后一次相机或阴影提取。只复用第二个 ChunkSectionLayer.values() 只读循环的枚举数组。draw 在原始槽位 19，缺失时原版跳至同一循环末尾，保留自定义分发器的 getRenderSectionSlice 查询。

两个加载器要在 muonium.mixins.json 登记并用导出后的 LevelRenderer 检查实际命中。可用 -Dmuonium.performance.sectionCache=false 关闭复用，-Dmuonium.performance.verifySections=true 开启实机逐次核对。后者有额外开销，不能用于计分。跟随 Vulkan 的 LyricDevice 只在最多四槽的普通墨迹与平面管线上启用 LYRIC_FOUR_PAGES，其余模式保留完整采样器布局。独立 Windows HUD 使用各自的录制与回放路径。

## 3D 歌词世界合批（2026-12-27）

Vulkan 使用本树 `LyricDevice` 的 Blaze3D 入口，着色器按 DynamicTransforms 的颜色在前布局绑定，采样器由 `withSampler` 与 `bindTexture` 交接。NeoForge 26.2.0.72 测试实例启动 Vulkan 时，若早期窗口引发 GLFW 65540，仅在隔离实例里关闭 `earlyWindowControl` 后重试。普通 OpenGL 无须更改此项。

NeoForge 从 `Minecraft.exitWorldAndClose` 调用 `ClientLifecycleHooks.handleClientStopping`，在 `NeoForge.EVENT_BUS` 上发出 `ClientStoppingEvent`。客户端回调要在 FML 关闭模块之前执行幂等的 `CloudMusic.shutdownPlayback()`。

26.2.0.72 的 `Minecraft.close()V` 在 `GpuSurface.close` 和 `RenderSystem.shutdownRenderer` 后调用 `handleClientStopped`。在同一总线的 `ClientStoppedEvent` 等待 `ListeningStats.flush()` 完成。此时不再调用图形 API，不能把最后一次历史记录拖到游戏模块卸载之后。

`WorldLyricsHudDraw` 从 `gameRenderer.mainRenderTarget()` 借用 Blaze3D 颜色附件。在 `GameRendererRenderLevelMixin` 的关卡绘制后回调消费投影、视图和本帧数值批次。不能将 Vulkan 的纹理当作 OpenGL 名称，光影采集沿用原路径。

> 继承仓库根 `AGENTS.md`；共享源码另遵守 `muonium-common/AGENTS.md`。核对：2026-11-11。
> 此树使用稳定依赖车道，但不是其他 26.x 版本的通用模板。

## API 使用与移植约束（强制）

- 本树分为 **Minecraft 26.2 × Fabric** 与 **Minecraft 26.2 × NeoForge** 两个独立核实组合；分别以当前实际解析的 loader/API 依赖、映射和访问配置为准。不能以 26.1.2 或 26.3 的实现代证。
- 禁止编造 API、猜签名或凭其他版本套用。新增/替换调用先核实本组合依赖源码或字节码；同树现有调用、相邻版本、通用示例及本文快照都不能单独证明兼容。
- 类/成员、事件注册位置与阶段、线程、网络、GUI/输入、渲染及 Mixin 目标逐触点确认；同树另一个加载器能用，不代表当前加载器也能用。
- 跨树/跨加载器只复用已确认一致的业务语义；底层适配按实际分别实现，不为统一代码强行套用 API。
- 查不到准确依据时明确“未确认”，不得猜替代 API、用空实现假装支持或通过升级依赖掩盖问题。执行根规范「API 与版本事实」的证据要求。
- 分别记录两组合的核实、编译及实测结果；未验证不得写成通过，一侧成功不得称“双加载器已兼容”。

## 配置快照

| 项目 | 当前值/来源 |
| --- | --- |
| MC / 外壳 | `26.2`；`fabric/` + `neoforge/` |
| Java 目标/运行 / daemon | 25 / 25；两侧 `build.gradle` 与 `gradle.properties` |
| Fabric Loader 开发 / 下限 | `0.19.3` / `0.18.4` |
| Fabric API | `0.158.0+26.2` |
| NeoForge 开发 / 下限 | `26.2.0.72` / `26.2.0` |
| Fabric / NeoForge 插件 | `net.fabricmc.fabric-loom 1.17.20` / `net.neoforged.moddev 2.0.144` |

## 本树适配重点

- 官方未混淆名称、Java 25、Fabric 非重映射路线；不要恢复 1.21.x mapping/remap 配置。共享语言/API 基线仍由最老车道决定。
- GUI 是 `GuiGraphicsExtractor`/`extractRenderState`，世界渲染与 GPU/GL 接口看本树 compat；不把提取阶段当成最终画面提交。
- 此树 `compat/lwjgl2/Display` 当前使用 GLFW；26.3 使用 SDL，窗口句柄、按键码、滚轮/按住状态不能直接回贴。
- 本树存在光影期世界歌词直画相关适配；改 `LyricPresentRenderer`、`LyricBlaze3DRenderer`、`WorldLyricsHudDraw` 或挂点时，检查 GL 状态交接、矩阵来源、深度/混合与最终阶段。
- 当前 NeoForge `26.2.0.72` 配 MDG `2.0.144`；升级到引入 HolderSet 访问变化的较新 NeoForge 时，必须重新核对插件兼容，不能照旧版本能编译就假定新版本也行。
- 版本中立修复直接改共享根；此树只承担本版 API 适配，不维护第二份业务主体。

## Vulkan 渲染与互操作探针（2026-12-18）

本树 Fabric Loader 0.19.3 + Fabric API 0.158.0+26.2 和 NeoForge 26.2.0.72 分别核对，均解析到 LWJGL Vulkan 3.4.1、Skija 0.143.17。两侧的 `muonium.mixins.json` 都注册本树的 `VulkanSurfaceMixin` 和 `GlSurfaceMixin`，按实际窗口分流。OpenGL 继续在 `GlSurface.present()` 合成。

**NeoForge 26.2.0.72 的本机启动条件**。切换 Vulkan 前将实例的 `config/fml.toml` 中 `earlyWindowControl` 设为 `false` 并重启。FML 11.0.16 默认创建早期 OpenGL 窗口，补丁后的 `Window.createGlfwWindow` 会经 `EarlyLoadingScreenController.takeOverGlfwWindow()` 复用它。实测可触发 GLFW 65540，Vulkan 建窗要求 GLFW_NO_API。这个选项在模组初始化之前生效，不由模组改写。Fabric 没有此项。

升级时逐加载器复核 `Minecraft.renderFrame` → `GpuSurface.blitFromTexture` → `CommandEncoder.submit` → `GpuSurface.present`。在 `com.mojang.blaze3d.vulkan.VulkanGpuSurface.blitFromTexture(systems.CommandEncoderBackend, textures.GpuTextureView)` 入口等 `Minecraft.isGameLoadFinished()`，避免首个加载画面抢在着色器就绪之前编译。实际合成用 Blaze3D 的 `RenderPass.setPipeline(RenderPipeline)` 和 `bindTexture`。不要套用 RenderPearl 的编译管线和采样器接口。

首次挂接前跳过界面提取。缺原生库走原有重评，提交失败停用当前窗口图层。窗口持有 Skia 上下文和 MC 分配的单采样 RGBA8 图层。渲染线程在同一图形队列提交，MC 在 GENERAL 与 COLOR_ATTACHMENT_OPTIMAL 之间切换布局，Skia 提交 HUD 和界面快照，补偿窗口纵向翻转。玻璃底图在合成前经带屏障的 blit 采集，下一次绘制读取。尺寸变化和关闭时先排空队列再释放借用视图及纹理。世界歌词的绘光拖尾与商籁整幕使用 `VulkanLyricCanvas`。Skia 在同一图形队列回放 Picture，MC 用 `lyric_straight` 转为直通 alpha，按帧槽复用。常规模式照旧提交世界几何，光影采集模式在 `blitFromTexture` 内、Skija HUD 合成前用 `LyricPresentRenderer.drawVulkan` 绘制，使用 Blaze3D 的 `setPipeline(RenderPipeline)` 和 `bindTexture`。即使本帧没有 HUD 也必须消费已采集的歌词。窗口失效回退世界绘制，GPU 画布不可用时沿用 CPU 拖尾和逐字商籁。变更渲染顺序需复核同一槽重复写入、窗口退出、切换长短句、普通与加色混合及镜头投影。

整行辉光和 Ultra 逐字辉光在图集未命中时由 `GpuTextGlow` 生成。OpenGL 用偏移视口写入图集，Vulkan 按窗口复用临时纹理，通过 `CommandEncoder.copyTextureToTexture` 将直通 alpha 的结果写到图集指定区域。关闭窗口时释放临时纹理和运行时着色器。`-Dmuonium.lyrics3d.gpuGlow=false` 可单独回退原始 CPU 辉光。验证时检查非零偏移、相邻格以及长短行交替。Vulkan 动画封面复用暂存位图和 GPU 表面，灵动岛与电影转场在主界面之后按序绘制，无 HUD 时也要消费回调。

恢复播放会话时，封面可能早于首次窗口合成到达。分配纹理时由本树 GLStateManagerImpl.generateTexture() 读取实际设备的 backendName()，Vulkan 直接分配应用句柄。SkijaImages 暂存像素，首次有上下文并采样时创建光栅图像，更新、删除和关闭时清理旧数据。回归应保留已有会话并检查开机封面上传。

给游戏 JVM 传 `-Dmuonium.vulkan.probe=true -Dmuonium.vulkan.probe.resize=true -Dmuonium.vulkan.probe.exit=true` 运行诊断。检查实际后端和 `[Muonium/VulkanProbe] PASS checked=120 mismatches=0 presented=120 resized=true`。探针验证主纹理局部 RGB 和 present 返回次数。关闭探针后分别在两个后端检查播放器、液态玻璃、缩放及 HUD 工作室。

## 验证

在仓库根 PowerShell：

```powershell
.\tools\build-all.ps1 -Versions '26.2' -Task ':fabric:test' -KeepOldJars
.\tools\build-all.ps1 -Versions '26.2'
```

在本树目录：

```powershell
.\gradlew.bat :fabric:runClient
.\gradlew.bat :neoforge:runClient
```

保留 `Port262StaticTest` 等版本守卫。涉及世界歌词/GL 时按影响补无光影和相关光影场景、FBO/resize/GUI scale 与退出清理验证。共享改动按根规范第 8.2 节选择验证组合。

## Windows 独立界面（2026-12-28）

两端用 GLFW 窗口句柄。Blaze3D 的 GlSurface 在 present()V HEAD 调用 beginComposite，RETURN 更新真实帧计数，close()V 释放。VulkanGpuSurface 经 SkijaVulkanLayer.renderUi 先交接 UI，再执行世界歌词与必要的游戏内回放。单独验证 NeoForge 早期窗口设置与 Fabric 的 Vulkan 启动。

切换 Direct3D 12、Vulkan 与跟随游戏只更换模组界面后端。宿主登记、图层所有权和降级见[共享规范](../muonium-common/AGENTS.md)，原生库 ABI、打包及验证见[原生模块说明](../native/d3d12/README.md)。
