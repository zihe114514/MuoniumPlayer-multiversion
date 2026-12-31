# 1.21.1 车道补充规范

## 运行期加载约定

Fabric API 0.116.15+1.21.1 的 HudRenderCallback 接收 DeltaTracker。NeoForge 21.1.249 使用 ClientTickEvent.Post 和 RenderGuiEvent.Post，窗口关闭时结束运行期会话。主界面在 endFrame 已绘制，主目标 blitToScreen(II)V 的 Fabric 正式名是 method_1237。仅处理主目标的运镜和 DX 提交。 两种入口使用同一个主包。适配变更按仓库根的运行期维护规则逐组合验证。

## 3D 歌词世界合批（2026-12-27）

在 `WorldLyricsBridge` 的世界绘制范围内借用 `RenderSystem.getProjectionMatrix()` 和主目标的 `getColorTextureId()`。纹理页取 `AbstractTexture.getId()`。根姿态已带相机旋转，恢复视图栈前完成合批。光影包的 HUD 直画仍走原入口。

> 继承仓库根 `AGENTS.md`；共享源码另遵守 `muonium-common/AGENTS.md`。核对：2026-11-11。
> 快照只说明当前配置；升级时同步更新，不作为自动追新的理由。

## API 使用与移植约束（强制）

- 本树分为 **Minecraft 1.21.1 × Fabric** 与 **Minecraft 1.21.1 × NeoForge** 两个独立核实组合；分别以当前实际解析的 loader/API 依赖、映射和访问配置为准，不能用其他 1.21.x 版本代证。
- 禁止编造 API、猜签名或凭其他版本套用。新增/替换调用先核实本组合依赖源码或字节码；同树现有调用、相邻版本、通用示例及本文快照都不能单独证明兼容。
- 类/成员、事件注册位置与阶段、线程、网络、GUI/输入、渲染及 Mixin 目标逐触点确认；同树另一个加载器能用，不代表当前加载器也能用。
- 跨树/跨加载器只复用已确认一致的业务语义；底层适配按实际分别实现，不为统一代码强行套用 API。
- 查不到准确依据时明确“未确认”，不得猜替代 API、用空实现假装支持或通过升级依赖掩盖问题。执行根规范「API 与版本事实」的证据要求。
- 分别记录两组合的核实、编译及实测结果；未验证不得写成通过，一侧成功不得称“双加载器已兼容”。

## 配置快照

| 项目 | 当前值/来源 |
| --- | --- |
| MC / 外壳 | `1.21.1`；`fabric/` + `neoforge/` |
| Java 目标/运行 / daemon | 21 / 21；两侧 `build.gradle` 与 `gradle.properties` |
| Fabric Loader 开发 / 下限 | `0.19.3` / `0.15.11` |
| Fabric API | `0.116.15+1.21.1` |
| NeoForge 开发 / 下限 | `21.1.249` / `21.1.0` |
| Fabric / NeoForge 插件 | `fabric-loom 1.17.20` / `net.neoforged.moddev 2.0.144` |

## 本树边界

- 两侧写 Mojang 官方名。Fabric 用 `loom.officialMojangMappings()` 并重映射；NeoForge 直接官方名，不借 Yarn patch 对齐。
- 保持 Java 21；不复制 26.x 的 Java 25、非重映射 Loom 或 GUI extractor 配置。
- 此版 Screen 输入及世界/实体渲染按本树真实签名适配；不要把 1.21.10/11 的事件 record、较新渲染阶段或 26.3 SDL 代码回贴到此树。
- NeoForge 开发期模块路径可能暴露依赖 split package，不能因新树启动正常就删此树打包隔离；共享库能力与 Fabric 对齐，但嵌包方式按外壳维护。
- `HudConfig`、`HudSetting`、`HudSettingsModel` 自 2026-11-28 起是共享根的一份，本树只留 `compat/mc/SettingsHostAccess` 这个 MC 触点垫片。改设置键/default/schema 直接改共享根，并用本树的 `:fabric:test` 验证；不要在本树加回副本。
- 本树不再编译 Kotlin；共享源码只受 Java 17 基线限制。
- ModernUI 面板适配（`external/modernui/`、`-PskipModernUi`、`compileOnly` 构件、`maven.izzel.io` 仓库与 `fabric.mod.json` 的 `modernui` suggests）及外仓 MuoniumConfig 开发期加载说明已于 2026-11-29 随旧设置界面移除；不要按旧构建记录恢复。设置入口只有共享的 SPlayer 全局设置弹层。

## 验证

在仓库根 PowerShell：

```powershell
.\tools\build-all.ps1 -Versions '1.21.1' -Task ':fabric:test' -KeepOldJars
.\tools\build-all.ps1 -Versions '1.21.1'
```

在本树目录：

```powershell
.\gradlew.bat :fabric:runClient
.\gradlew.bat :neoforge:runClient
```

保留 `Port1211StaticTest` 等版本守卫；测试通过不代表新 Mixin 运行时已命中。共享改动按根规范第 8.2 节选择验证组合。

### 3D 歌词 HUD 直画（2026-11-14）

- 仅本树的「光影 + 更激进的适配」窗口使用歌词专用 `MultiBufferSource.immediate(ByteBufferBuilder)`，全部批次在恢复投影/模型视图前收完，原生缓冲用 try-with-resources 当次关闭；不要换回宿主共享的文字/实体缓冲。
- `WorldBillboard` 的现代字形和特效经 `putVertex` 在树侧完成仿射变换，再调用 `addVertex(float,float,float)`；相机旋转仍只存在于 `basePose`，不能再叠加全局相机矩阵。
- 依据为本树实际解析的 Fabric MC 1.21.1 Mojmap JAR 与 NeoForge 21.1.249 JAR 中 `VertexConsumer.addVertex(Matrix4f,float,float,float)`、`MultiBufferSource.immediate(ByteBufferBuilder)`、`ByteBufferBuilder.close()`；两侧已分别核实声明。`Port1211StaticTest` 覆盖提交坐标与 HUD 收批边界，不证明 Iris/Sodium 运行兼容。
- 本次兼容性隔离不改共享回屏保持算法、不关闭光晕或现代化风格，也不直接移植到其他车道。指定光影组合实测前不能将它称为已证实的唯一根因修复；具体证据与复测清单见内部实现约定。

## Windows 独立界面（2026-12-28）

两端通过 Window.getWindow() 取 GLFW 窗口。普通 UI 回调在绘制点收集，主 RenderTarget.blitToScreen(II)V TAIL 用 finishImmediateFrame 一次交接 HUD、主界面与运镜。GGTU 真实帧提前交接时不得重复。Window.close()V HEAD 释放。游戏内回退仍写入原绘制点保存的 FBO，世界歌词调用不变。

切换 Direct3D 12、Vulkan 与跟随游戏只更换模组界面后端。宿主登记、图层所有权和降级见[共享规范](../muonium-common/AGENTS.md)，原生库 ABI、打包及验证见[原生模块说明](../native/d3d12/README.md)。
