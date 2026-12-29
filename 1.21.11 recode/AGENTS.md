# 1.21.11 车道补充规范

## 运行期加载约定

Fabric API 0.141.6+1.21.11 的 afterRender 对应 GuiGraphics，HudRenderCallback 接收 DeltaTracker。NeoForge 21.11.45 使用 RenderGuiEvent.Post。主目标 RenderTarget.blitToScreen()V 的 Fabric 正式名是 method_1237。保留窗口关闭和 GgtuFrame 的交接顺序。 两种入口使用同一个主包。适配变更按仓库根的运行期维护规则逐组合验证。

## 3D 歌词世界合批（2026-12-27）

沿用 `Camera.xRot()` / `yRot()` 的根姿态。只在 `bobFreeApply` 为世界写入纯透视时缓存本帧矩阵，恢复后失效。NeoForge 21.11.45 的 `ValidationGpuTexture.getRealTexture()` 仅在加载器入口接线，主目标、字形页和绘光／商籁画布都由 `WorldLyricsBridge.textureId` 解析。Fabric 的 `GlTexture` 可直接借用，未知纹理退回原宿主。

> 继承仓库根 `AGENTS.md`；共享源码另遵守 `muonium-common/AGENTS.md`。核对：2026-11-11。
> `recode` 是目录名的一部分，不改变 Minecraft 版本号。

## API 使用与移植约束（强制）

- 本树分为 **Minecraft 1.21.11 × Fabric** 与 **Minecraft 1.21.11 × NeoForge** 两个独立核实组合；分别以当前实际解析的 loader/API 依赖、映射和访问配置为准，不按笼统“1.21.x”或“接近 26.x”推断行为。
- 禁止编造 API、猜签名或凭其他版本套用。新增/替换调用先核实本组合依赖源码或字节码；同树现有调用、相邻版本、通用示例及本文快照都不能单独证明兼容。
- 类/成员、事件注册位置与阶段、线程、网络、GUI/输入、渲染及 Mixin 目标逐触点确认；同树另一个加载器能用，不代表当前加载器也能用。
- 跨树/跨加载器只复用已确认一致的业务语义；底层适配按实际分别实现，不为统一代码强行套用 API。
- 查不到准确依据时明确“未确认”，不得猜替代 API、用空实现假装支持或通过升级依赖掩盖问题。执行根规范「API 与版本事实」的证据要求。
- 分别记录两组合的核实、编译及实测结果；未验证不得写成通过，一侧成功不得称“双加载器已兼容”。

## 配置快照

| 项目 | 当前值/来源 |
| --- | --- |
| MC / 外壳 | `1.21.11`；`fabric/` + `neoforge/` |
| Java 目标/运行 / daemon | 21 / 21；两侧 `build.gradle` 与 `gradle.properties` |
| Fabric Loader 开发 / 下限 | `0.19.3` / `0.17.3` |
| Fabric API | `0.141.6+1.21.11` |
| NeoForge 开发 / 下限 | `21.11.45` / `21.11.0` |
| Fabric / NeoForge 插件 | `fabric-loom 1.17.20` / `net.neoforged.moddev 2.0.144` |

## 本树的版本边界

- 仍是有映射的 Fabric 车道：`loom.officialMojangMappings()`、官方名源码、发布重映射。不能照搬 26.x Loom/Java 25 配置。
- GUI 仍是 `GuiGraphics`/`render`；输入用事件封装类型。GUI 为延迟批处理，Skija 开帧/绘制与最终合成阶段不可随意合并。
- **实体渲染不能当成 1.20.1/1.21.1**：本树已有渲染状态提取/提交体系。通透/陀螺等注入逐项确认，旧文档将 1.21.11 归为 `EntityRenderDispatcher.render` 的描述已不可靠。
- GL 类路径、GPU 对象、FBO/纹理生命周期看本树 `SkijaHost` 与 mixin；既不能因还叫 1.21 就全用老 API，也不能推导为 26.x `renderpearl`。
- 不把 26.3 SDL/scancode 窗口输入实现复制到此树。
- Java 目标 21。
- ModernUI 面板适配（`external/modernui/`、`-PskipModernUi`、mVUS 构件与仓库、`fabric.mod.json` 的 `modernui` suggests）已于 2026-11-29 随旧设置界面移除；不要按旧构建记录恢复。设置入口只有共享的 SPlayer 全局设置弹层。

## 验证

在仓库根 PowerShell：

```powershell
.\tools\build-all.ps1 -Versions '1.21.11 recode' -Task ':fabric:test' -KeepOldJars
.\tools\build-all.ps1 -Versions '1.21.11 recode'
```

在本树目录：

```powershell
.\gradlew.bat :fabric:runClient
.\gradlew.bat :neoforge:runClient
```

保留 `Port121StaticTest`、按键与渲染层守卫。Mixin/渲染改动检查运行时命中和合成阶段，不能以“与旧树同文”替代验证。共享改动按根规范第 8.2 节选择验证组合。

## Windows 独立界面（2026-12-28）

两端通过 Window.handle() 获取 GLFW 窗口，主 RenderTarget.blitToScreen()V TAIL 走延迟合成。保留 GGTU 自有目标以及 Window.close()V HEAD 释放。独立界面只处理 2D 图层，NeoForge 的验证纹理解包和 Fabric 的 GL 借用仍留在世界路径。

切换 Direct3D 12、Vulkan 与跟随游戏只更换模组界面后端。宿主登记、图层所有权和降级见[共享规范](../muonium-common/AGENTS.md)，原生库 ABI、打包及验证见[原生模块说明](../native/d3d12/README.md)。
