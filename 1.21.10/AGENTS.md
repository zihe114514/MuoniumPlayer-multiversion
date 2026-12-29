# 1.21.10 车道补充规范

## 运行期加载约定

Fabric API 0.138.4+1.21.10 的屏幕事件为 afterRender，HUD 接收 DeltaTracker。NeoForge 21.10.64 监听 RenderGuiEvent.Post。主目标 RenderTarget.blitToScreen()V 的 Fabric 正式名是 method_1237。本树在游戏 blit 后调用无参 compositeFrame 和 afterSwap。 两种入口使用同一个主包。适配变更按仓库根的运行期维护规则逐组合验证。

1.21.10 的 Fabric 运行库中 OSHI 6.6.5 调用 Kernel32.IsProcessorFeaturePresent(int)。两个 JNA 内嵌库与当前实际解析的 5.15.0 保持一致。5.14.0 缺少这个声明，启动时可能抢先于游戏库加载，需在普通安装和运行期两边核对。其他车道独立核查。

## 3D 歌词世界合批（2026-12-27）

投影是切片。`bobFreeApply` 成功写入当前世界透视时同步保存同一份 `Matrix4f` 的 16 个数，`bobFreeRestore` 清除有效位。保留 `Camera.getXRot()` / `getYRot()` 的根姿态。本树 NeoForge 21.10.64 由入口为主目标、图集和绘光／商籁画布借用 `ValidationGpuTexture.getRealTexture()` 返回的底层对象，Fabric 直接读取 `GlTexture.glId()`。禁用验证层不能替代双端实测。

> 继承仓库根 `AGENTS.md`；共享源码另遵守 `muonium-common/AGENTS.md`。核对：2026-11-11。
> 此树是独立车道，不是 1.21.1 或 1.21.11 的目录别名。

## API 使用与移植约束（强制）

- 本树分为 **Minecraft 1.21.10 × Fabric** 与 **Minecraft 1.21.10 × NeoForge** 两个独立核实组合；分别以当前实际解析的 loader/API 依赖、映射和访问配置为准，不能由 1.21.1 或 1.21.11 推断本版 API。
- 禁止编造 API、猜签名或凭其他版本套用。新增/替换调用先核实本组合依赖源码或字节码；同树现有调用、相邻版本、通用示例及本文快照都不能单独证明兼容。
- 类/成员、事件注册位置与阶段、线程、网络、GUI/输入、渲染及 Mixin 目标逐触点确认；同树另一个加载器能用，不代表当前加载器也能用。
- 跨树/跨加载器只复用已确认一致的业务语义；底层适配按实际分别实现，不为统一代码强行套用 API。
- 查不到准确依据时明确“未确认”，不得猜替代 API、用空实现假装支持或通过升级依赖掩盖问题。执行根规范「API 与版本事实」的证据要求。
- 分别记录两组合的核实、编译及实测结果；未验证不得写成通过，一侧成功不得称“双加载器已兼容”。

## 配置快照

| 项目 | 当前值/来源 |
| --- | --- |
| MC / 外壳 | `1.21.10`；`fabric/` + `neoforge/` |
| Java 目标/运行 / daemon | 21 / 21；两侧 `build.gradle` 与 `gradle.properties` |
| Fabric Loader 开发 / 下限 | `0.19.3` / `0.17.0` |
| Fabric API | `0.138.4+1.21.10` |
| NeoForge 开发 / 下限 | `21.10.64` / `21.10.0` |
| Fabric / NeoForge 插件 | `fabric-loom 1.17.20` / `net.neoforged.moddev 2.0.144` |

## 过渡车道的适配规则

- 使用 Mojang 官方名。Fabric 仍是 `loom.officialMojangMappings()` + 重映射，不能因接近 26.x 而切换非重映射构建。
- Screen 本树使用 `GuiGraphics`/`render`；输入已使用 `KeyEvent`、`MouseButtonEvent` 等封装类型。这些边界不能用一句“旧 GUI”或“新输入”概括并批量覆盖。
- 世界/实体渲染、RenderType、GPU 与输入分别核对本树源码/字节码；不要从 1.21.1 复制整套 compat，也不要从 1.21.11/26.x 推导注入描述符。
- `RenderTypeCreateAccessor` 有本版四参 `create` 形态；不能替换为 26.x 的 `RenderSetup` 形态 accessor。改时同时核查 mixin 配置和真正调用处。
- Java 目标仍为 21。
- ModernUI 面板适配（`external/modernui/`、`-PskipModernUi`、mVUS 构件与仓库、`fabric.mod.json` 的 `modernui` suggests）已于 2026-11-29 随旧设置界面移除；不要按旧构建记录恢复。设置入口只有共享的 SPlayer 全局设置弹层。
- 共享改动按根规范第 8.2 节选择验证组合。执行七树验收或涉及本树适配时不能漏掉 1.21.10。

## 验证

在仓库根 PowerShell：

```powershell
.\tools\build-all.ps1 -Versions '1.21.10' -Task ':fabric:test' -KeepOldJars
.\tools\build-all.ps1 -Versions '1.21.10'
```

在本树目录：

```powershell
.\gradlew.bat :fabric:runClient
.\gradlew.bat :neoforge:runClient
```

保留 `Port12110StaticTest`、按键与渲染层守卫。GUI/输入变化实测字符输入、组合键、鼠标按住/释放、滚轮和 resize；世界渲染变化检查正确绘制阶段及光影兼容。

## Windows 独立界面（2026-12-28）

两端通过 Window.handle() 获取 GLFW 窗口，主 RenderTarget.blitToScreen()V TAIL 走无参数 SkijaHost.compositeFrame()，独立输出使用窗口目标 0。在 Window.close()V HEAD 关闭。保留本树世界渲染与 NeoForge 验证纹理适配。

切换 Direct3D 12、Vulkan 与跟随游戏只更换模组界面后端。宿主登记、图层所有权和降级见[共享规范](../muonium-common/AGENTS.md)，原生库 ABI、打包及验证见[原生模块说明](../native/d3d12/README.md)。
