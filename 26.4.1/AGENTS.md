# Minecraft 26.4.1 客户端

2026-12-31 核对。继承仓库根规范。此树只接受正式版 26.4.1，保留 26.4 独立工程。客户端 version.json 指定 Java 25、资源格式 104.0 和世界版本 5141。Gradle 9.8.0，官方未混淆名称。

## 加载器和运行期

- Fabric Loom 1.19.7，Loader 0.20.1，Fabric API 0.170.1+26.4.1。API 的 fabric.mod.json 要求 Loader 至少 0.20.0，最低版本另测。ScreenEvents.AfterExtract.afterExtract(Screen, GuiGraphicsExtractor) 与 HudElement.extractRenderState(GuiGraphicsExtractor) 分别接屏幕与 HUD。保留 Fabric 的 LevelRendererAlwaysOnTopGateMixin 和可选 GgtuPresentMixin。
- ModDevGradle 2.0.147，NeoForge 26.4.1.7-beta，NeoForm 26.4.1-1。RenderHudEvent.Post(GuiGraphicsExtractor) 与 ScreenEvent.Render.Post(Screen, GuiGraphicsExtractor) 分别接 HUD 与屏幕。Minecraft 补丁通过 ClientLifecycleHooks 发送停止前后事件。世界提交使用 SubmitCustomGeometryEvent，保持本端的独立 Mixin 清单。
- 分别检查本树 Fabric 合并 JAR 和 NeoForge 补丁 JAR。Camera.alignWithEntity(F)V 首次调用 setPosition(DDD)V 后处理跟随。ChatComponent.extractRenderState(GuiGraphicsExtractor, Font, int, ChatComponent.DisplayMode, boolean) 返回 void。运行期 ChatEvents 必须匹配单个整数参数，RuntimeChat 使用已验签的 VulkanItemAtlas。
- LevelRenderer.extractSectionDrawGroups(ZLjava/util/List;Ljava/util/Map;)I 按层创建 DynamicGpuData.ChunkSectionInfo(IIIFII)。区块绘制缓存和 TerrainEvents 保留两个偏移。检查导出类的局部变量与重定向，不能从编译成功推断命中。
- VulkanGpuSurface 和 D3D12GpuSurface 均在 blitFromTexture(CommandEncoderBackend, GpuTextureView) 入口合成，present 返回后计帧，close 入口释放。窗口设备字段分别为 device 与 vulkanDevice。GlDevice.stateManager 属于实例。独立验证 OpenGL、Vulkan 和 DXGI。

## 验收

本树运行 .\gradlew.bat :fabric:test :fabric:build :neoforge:build。按根规范分别构建配对 IRC 并签名，目标为 26.4.1/fabric 与 26.4.1/neoforge。正式包和开发客户端分开验证。开发客户端的 VulkanProbe 使用 muonium.vulkan.probe、muonium.vulkan.probe.resize 和 muonium.vulkan.probe.exit 三个 JVM 属性。探针不覆盖正常播放器交互和世界歌词。
