# 1.20.1 车道补充规范

## 运行期加载约定

保留游戏 Java 17。Fabric API 0.92.11+1.20.1 的 HudRenderCallback 第二参数为 float。Forge 47.4.0 只在 TickEvent 的 END 阶段驱动 tick 和原有 DX 交接。主目标 blitToScreen(II)V 对应 Fabric 的 method_1237 和 Forge 的 m_83938_。不要把 NeoForge 事件引入本树。 两种入口使用同一个主包。适配变更按仓库根的运行期维护规则逐组合验证。

## 3D 歌词世界合批（2026-12-27）

Fabric 的 renderLevel 尾部和 Forge 的 AFTER_LEVEL 进入同一版本桥。主目标取 `Minecraft.getMainRenderTarget()` 和 `RenderTarget.getColorTextureId()`。投影取本帧去摇晃后的 `RenderSystem.getProjectionMatrix()`，相机旋转已在根姿态中，恢复投影前完成合批。图集沿用 `AbstractTexture.getId()`。保留两处回调的单帧去重。

> 继承仓库根 `AGENTS.md`；共享源码另遵守 `muonium-common/AGENTS.md`。核对：2026-11-11。
> 本文快照不代替配置；变更依赖时同步核对并更新本文。

## API 使用与移植约束（强制）

- 本树分为 **Minecraft 1.20.1 × Fabric** 与 **Minecraft 1.20.1 × Forge** 两个独立核实组合；分别以当前实际解析的 loader/API 依赖、映射和访问配置为准。Forge 不按 NeoForge 规则处理。
- 禁止编造 API、猜签名或凭其他版本套用。新增/替换调用先核实本组合依赖源码或字节码；同树现有调用、相邻版本、通用示例及本文快照都不能单独证明兼容。
- 类/成员、事件注册位置与阶段、线程、网络、GUI/输入、渲染及 Mixin 目标逐触点确认；同树另一个加载器能用，不代表当前加载器也能用。
- 跨树/跨加载器只复用已确认一致的业务语义；底层适配按实际分别实现，不为统一代码强行套用 API。
- 查不到准确依据时明确“未确认”，不得猜替代 API、用空实现假装支持或通过升级依赖掩盖问题。执行根规范「API 与版本事实」的证据要求。
- 分别记录两组合的核实、编译及实测结果；未验证不得写成通过，一侧成功不得称“双加载器已兼容”。

## 配置快照

| 项目 | 当前值/来源 |
| --- | --- |
| MC / 外壳 | `1.20.1`；`fabric/` + `forge/` |
| Java 目标/运行 | 17；两侧 `build.gradle` 的 `targetJavaVersion` |
| Gradle daemon | JDK 21；`gradle.properties` 的 `org.gradle.java.home` |
| Fabric Loader 开发 / 下限 | `0.19.3` / `0.18.2` |
| Fabric API | `0.92.11+1.20.1` |
| Forge 开发 / 下限 | `1.20.1-47.4.0` / `47.0.0` |
| Fabric / Forge 插件 | `fabric-loom 1.17.20` / `net.neoforged.moddev.legacyforge 2.0.144` |

## 此车道不可照搬的地方

- **这是 Forge，不是 NeoForge**：保留 `net.minecraftforge.*` 外壳与 `META-INF/mods.toml`；插件名含 neoforged 不改变运行加载器身份。不回退到 ForgeGradle 6 模板。
- 两侧源码统一写 Mojang 官方名；Fabric 使用 `loom.officialMojangMappings()`，发布需重映射。不能直接使用 Yarn 或 26.x 非重映射配置。
- daemon 为 21 不代表游戏目标可抬到 21；保留 Java 17 编译/toolchain。批量脚本的启动器配置与 daemon 不同，手动执行也要分清。
- 此树是全仓共享 Java 的最低车道，不能通过提高语言/API 或运行时依赖来“修好共享层编译”。
- GUI/实体绘制和输入采用此版 API；不要复制事件 record、extract/submit 或 SDL 实现。已有 compat 将宿主输入转换为共享层约定。
- 世界歌词相关 protected 访问通过现有 AW/AT 处理；改 Fabric access widener 时检查 Forge access transformer 的对等能力与挂载。
- Forge dev 的类路径/模块与最终 JarJar 产物是不同路径；改第三方打包必须同时检查 runClient 和最终 jar，防止 split package。
- FFmpeg 音频运行时（`muonium-ffmpeg-audio`）自 2026-12-03 起是**嵌入资源 + 私有子类加载器**，不走 JarJar/Loom `include`。不要把 `org.bytedeco.*` 放回 MOD 模块：FML 同一 JPMS 层只允许一个 `ModuleClassLoader`，与同样自带 bytedeco 的 mod（如 WaterMedia）会在层定义阶段失败。见 `gradle/ffmpeg-audio.gradle` 与共享 ffmpeg README 的「装载隔离」。
- ModernUI 面板适配（`external/modernui/`、`-PskipModernUi`、`compileOnly` 构件与 `fabric.mod.json` 的 `modernui` suggests）已于 2026-11-29 随旧设置界面移除；不要按旧构建记录恢复。设置入口只有共享的 SPlayer 全局设置弹层。

## 改动与验证

业务语义放共享根；本树只保留登记过的 compat、入口、Mixin 与版本测试。修改本树差异不要求伪造 26.3 改动，但要判断其他六树是否同样受影响。

### Forge 侧启动救援与核心 Mixin（2026-12-28）

2027-01-01 核对运镜兼容性。Forge 47.4.0 的 `GameRenderer.renderLevel(FJLcom/mojang/blaze3d/vertex/PoseStack;)V`（SRG `m_109089_`）保存 `ForgeHooksClient.onCameraSetup` 返回的唯一 `ViewportEvent.ComputeCameraAngles` 后依次读取 yaw、pitch、roll。47.4.20 的 userdev 补丁也保留此顺序。`CineWorldRollMixin` 按该类型在 STORE 后接入，保留原始调用指令供 Ending Library 2.2.2 / 2.2.3 的 `render_afterCamera(float)` 定位。勿重定向该调用或硬编码局部变量槽号。

Forge 47.4.0 从主包清单 `MixinConfigs` 登记两份 Forge 专属配置。`muonium.startup.mixins.json` 只含启动救援，`muonium.mixins.json` 启用运镜、通透、压低原版音乐等。后者由 ModDevGradle LegacyForge 2.0.144 的 `mixin.add` 与 Mixin 0.8.5 注解处理器生成 `muonium.refmap.json`，正式包须核对 SRG 注入目标和重混淆后的 Shadow 成员。开发环境通过 `mixin.config` 登记。不得引入 Fabric 的启动、窗口和呈现适配。Forge 的帧末 DX 提交归 RenderTickEvent.END，FramebufferMixin 仅消费运镜叠层。世界歌词只走 Forge AFTER_LEVEL，不登记 Fabric 的 LevelRendererLateStageMixin。

- Forge 的 `Minecraft.setInitialScreen(RealmsClient, ReloadInstance, GameConfig.QuickPlayData)` 在本树 `namedToIntermediate.tsrg` 对应 `m_278684_`。专用注入显式列出两个方法名并关闭注解重映射。在选择 Quick Play 前检查 Skija，未加载时只进入原版救援页。客户端 tick 对标题菜单另做检查。不得将该入口扩展为通用 Forge Mixin 清单。
- 播放快捷键在本树继续使用 `compat/mc/MusicKeyPolling` 每 tick 读硬件键态（`InputConstants.isKeyDown` = `glfwGetKey`），而不是 `MusicKeybindMixin`。两者不可同时启用（会双触发）。
- 不要为绕开这一点给 `mods.toml` 加 `[[mixins]]` 后声称已修复：那条语法在 Forge 47 不生效，Mixin 注入也不会被验证。

从仓库根 PowerShell：

```powershell
.\tools\build-all.ps1 -Versions '1.20.1 recode' -Task ':fabric:test' -KeepOldJars
.\tools\build-all.ps1 -Versions '1.20.1 recode'
```

在本树目录：

```powershell
.\gradlew.bat :fabric:runClient
.\gradlew.bat :forge:runClient
```

共享改动按根规范第 8.2 节选择验证组合。本树 Mixin、输入、GUI/GL、网络或打包变更补相应双加载器运行验证，不能只看编译成功。

## Windows 独立界面（2026-12-28）

两端通过 Window.getWindow() 取 GLFW 窗口。Fabric 在主 RenderTarget.blitToScreen(II)V TAIL 或 GGTU 真实帧回调执行 finishImmediateFrame，在 Window.close()V HEAD 释放。Forge 47.4.0 入口登记 usePreBlitDxPresentation，在游戏事件总线 RenderTickEvent.END、主目标解绑与 blit 前交接，原 FBO 留给兼容路径，GameShuttingDownEvent 释放。Forge 专属配置也登记 FramebufferMixin，帧尾只消费运镜叠层，禁止第二次交接。

切换 Direct3D 12、Vulkan 与跟随游戏只更换模组界面后端。宿主登记、图层所有权和降级见[共享规范](../muonium-common/AGENTS.md)，原生库 ABI、打包及验证见[原生模块说明](../native/d3d12/README.md)。
