# 1.21.8 车道补充规范

> 继承仓库根 `AGENTS.md`；共享源码另遵守 `muonium-common/AGENTS.md`。
> 此树是独立车道，不是 1.21.10 / 1.21.11 的目录别名。

## API 使用与移植约束（强制）

- 本树核实组合为 **Minecraft 1.21.8 × Fabric**；`neoforge/` 外壳文件按上游惯例保留，但本次不纳入构建。以当前实际解析的 loader/API 依赖、映射和访问配置为准，不能由 1.21.1 / 1.21.10 / 1.21.11 推断本版 API。
- 禁止编造 API、猜签名或凭其他版本套用。新增/替换调用先核实本组合依赖源码或字节码；同树现有调用、相邻版本、通用示例及本文快照都不能单独证明兼容。
- 类/成员、事件注册位置与阶段、线程、网络、GUI/输入、渲染及 Mixin 目标逐触点确认。
- 跨树/跨加载器只复用已确认一致的业务语义；底层适配按实际分别实现，不为统一代码强行套用 API。
- 查不到准确依据时明确“未确认”，不得猜替代 API、用空实现假装支持或通过升级依赖掩盖问题。执行根规范「API 与版本事实」的证据要求。
- 未验证不得写成通过；NeoForge 侧本树不出产物，不得写成“双加载器已兼容”。

## 配置快照

| 项目 | 当前值/来源 |
| --- | --- |
| MC / 外壳 | `1.21.8`；`fabric/`（`neoforge/` 外壳保留，不构建） |
| Java 目标/运行 / daemon | 21 / 21；两侧 `build.gradle` 与 `gradle.properties` |
| Fabric Loader 开发 / 下限 | `0.19.3` / `0.17.0` |
| Fabric API | `0.136.1+1.21.8` |
| NeoForge 开发 / 下限 | `21.10.64` / `21.10.0`（外壳元数据，本次不构建） |
| Fabric / NeoForge 插件 | `fabric-loom 1.17.20` / `net.neoforged.moddev 2.0.144` |

## 过渡车道的适配规则

- 使用 Mojang 官方名。Fabric 仍是 `loom.officialMojangMappings()` + 重映射，不能因接近 26.x 而切换非重映射构建。
- Screen 本树使用散装输入形参（`keyPressed(int,int,int)` / `charTyped(char,int)` / `mouseClicked(double,double,int)`）；`net.minecraft.client.input` 包在本版不存在。这些边界不能用一句“旧 GUI”或“新输入”概括并批量覆盖。
- 世界/实体渲染、RenderType、GPU 与输入分别核对本树源码/字节码；不要从 1.21.1 复制整套 compat，也不要从 1.21.11/26.x 推导注入描述符。
- 实体渲染是单段式：状态在 `EntityRenderer#createRenderState(Entity,float)`（final）里生成；Dispatcher 无 `extractEntity`，无 `CameraRenderState` / `SubmitNodeCollector`。
- Java 目标仍为 21。
- ModernUI 面板适配已于旧设置界面移除；不要按旧构建记录恢复。设置入口只有共享的 SPlayer 全局设置弹层。
- 此树必须参与共享改动的跨树验收；不能因为新规范漏列 1.21.8 而跳过。

## 验证

在本树目录：

```powershell
.\gradlew.bat :fabric:test
.\gradlew.bat :fabric:build
.\gradlew.bat :fabric:runClient
```

本树只出 Fabric 产物：`settings.gradle` 只 `include 'fabric'`，`neoforge/` 外壳保留但不构建，
所以 `:neoforge:*` 任务不存在。移植细节见 `docs/PORTING-1.21.8-NOTES.md`。

保留 `Port1218StaticTest`、按键与渲染层守卫。它钉的是 1.21.8 的形状（散装输入形参、
`Window#getWindow()`、`isKeyDown(long,int)`、`EntityRenderer#createRenderState` 单段式、
两矩阵 `renderLevel`、字符串按键分类），不要按 1.21.10 那份改回去。GUI/输入变化实测字符输入、
组合键、鼠标按住/释放、滚轮和 resize；世界渲染变化检查正确绘制阶段及光影兼容。
