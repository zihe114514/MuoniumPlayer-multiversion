# 26.1.2 车道补充规范

## 运行期加载约定

Fabric API 0.155.3+26.1.2 使用五参数 afterExtract 和双参数 HudElement，NeoForge 26.1.2.126 监听 RenderGuiEvent.Post。Minecraft.screen 与 setScreen 直接管理屏幕。在主目标 RenderTarget.blitToScreen()V 末尾复用本树 OpenGL 合成，保留原版图形 API 限制。 两种入口使用同一个主包。适配变更按仓库根的运行期维护规则逐组合验证。

## 区块绘制与歌词设备（2026-12-29）

已分别核对本树 Fabric Loader 0.19.3 与 API 0.155.3+26.1.2、NeoForge 26.1.2.126 的实际编译依赖。LevelRenderer.prepareChunkRenders(Lorg/joml/Matrix4fc;)Lnet/minecraft/client/renderer/chunk/ChunkSectionsToRender; 在一次提取中只读同一形参，循环内 Matrix4f(Matrix4fc) 生成的快照只交给 DynamicUniforms.ChunkSectionInfo。DynamicUniformStorage.writeUniforms 通过 CommandEncoder 映射当前缓冲，在返回前调用 ChunkSectionInfo.write。Std140Builder.putMat4f 只读矩阵写入 ByteBuffer。@Share 将副本限制在本次调用，禁止借给后一次相机或阴影提取。只复用第二个 ChunkSectionLayer.values() 只读循环的枚举数组。draw 在原始槽位 19，缺失时原版跳至同一循环末尾，保留自定义分发器的 getRenderSectionSlice 查询。

两个加载器要在 muonium.mixins.json 登记并用导出后的 LevelRenderer 检查实际命中。可用 -Dmuonium.performance.sectionCache=false 关闭复用，-Dmuonium.performance.verifySections=true 开启实机逐次核对。后者有额外开销，不能用于计分。

## 3D 歌词世界合批（2026-12-27）

`WorldLyricsHudDraw` 使用 `Minecraft.getMainRenderTarget()` 提供的 Blaze3D 目标，`getColorTexture()` 必须指向可用的 `GlTexture`。世界收集与绘制分离，沿用本树 `GameRendererRenderLevelMixin` 在关卡绘制之后的时机，离开当前帧前清掉待提交数据。

> 继承仓库根 `AGENTS.md`；共享源码另遵守 `muonium-common/AGENTS.md`。核对：2026-11-11。
> 此树独立构建与验证，不是 26.2 的产物别名。

## API 使用与移植约束（强制）

- 本树分为 **Minecraft 26.1.2 × Fabric** 与 **Minecraft 26.1.2 × NeoForge** 两个独立核实组合；分别以当前实际解析的 loader/API 依赖、映射和访问配置为准。不能因同属 26.x 就套用 26.2/26.3。
- 禁止编造 API、猜签名或凭其他版本套用。新增/替换调用先核实本组合依赖源码或字节码；同树现有调用、相邻版本、通用示例及本文快照都不能单独证明兼容。
- 类/成员、事件注册位置与阶段、线程、网络、GUI/输入、渲染及 Mixin 目标逐触点确认；同树另一个加载器能用，不代表当前加载器也能用。
- 跨树/跨加载器只复用已确认一致的业务语义；底层适配按实际分别实现，不为统一代码强行套用 API。
- 查不到准确依据时明确“未确认”，不得猜替代 API、用空实现假装支持或通过升级依赖掩盖问题。执行根规范「API 与版本事实」的证据要求。
- 分别记录两组合的核实、编译及实测结果；未验证不得写成通过，一侧成功不得称“双加载器已兼容”。

## 配置快照

| 项目 | 当前值/来源 |
| --- | --- |
| MC / 外壳 | `26.1.2`；`fabric/` + `neoforge/` |
| Java 目标/运行 / daemon | 25 / 25；两侧 `build.gradle` 与 `gradle.properties` |
| Fabric Loader 开发 / 下限 | `0.19.3` / `0.18.4` |
| Fabric API | `0.155.3+26.1.2` |
| NeoForge 开发 / 下限 | `26.1.2.126` / `26.1.2` |
| Fabric / NeoForge 插件 | `net.fabricmc.fabric-loom 1.17.20` / `net.neoforged.moddev 2.0.144` |

## 此车道的硬边界

- 官方 jar 未混淆，直接官方名，Fabric 不重映射；不添加 `client_mappings`、Yarn/intermediary、旧 mapping 依赖或 remap 任务。
- daemon/编译/游戏使用 Java 25；Java 21 无法读取此版 MC class。共享源码仍受 Java 17 基线限制。
- GUI 使用 `GuiGraphicsExtractor`/`extractRenderState`；提取不是最终绘制，Skija 合成必须留在正确的帧阶段。
- **26.x 不是一个相同 API 车道**：26.1.2 与 26.2/26.3 的 GL/GPU 类路径、纹理与世界渲染接口要逐项确认。当前文件中沿用的“26.2”注释不构成版本依据。
- 不复制 26.3 的 SDL 窗口/输入实现；先看本树 Display/Keyboard/Mouse 和宿主库。
- NeoForge 本树使用稳定依赖 `26.1.2.126` 和当前 MDG `2.0.144`；不因主开发树需要 `2.0.147` 就盲目整体覆盖构建文件。
- 共享改动按根规范第 8.2 节选择验证组合。执行七树验收或涉及本树适配时不能漏掉 26.1.2。

## 验证

在仓库根 PowerShell：

```powershell
.\tools\build-all.ps1 -Versions '26.1.2' -Task ':fabric:test' -KeepOldJars
.\tools\build-all.ps1 -Versions '26.1.2'
```

在本树目录：

```powershell
.\gradlew.bat :fabric:runClient
.\gradlew.bat :neoforge:runClient
```

保留 `Port2612StaticTest`、双加载器/依赖、按键与渲染层守卫。世界歌词、屏幕提示、GUI 合成等变化须运行实测。

## Windows 独立界面（2026-12-28）

两端通过 Window.handle() 获取 GLFW 窗口。主 RenderTarget.blitToScreen()V TAIL 在真实帧调用 beginComposite，GGTU 已处理帧不得重复消费。在 Window.close()V HEAD 关闭。独立界面模式仍在游戏内调用 WorldLyricsHudDraw.presentComposite。

切换 Direct3D 12、Vulkan 与跟随游戏只更换模组界面后端。宿主登记、图层所有权和降级见[共享规范](../muonium-common/AGENTS.md)，原生库 ABI、打包及验证见[原生模块说明](../native/d3d12/README.md)。
