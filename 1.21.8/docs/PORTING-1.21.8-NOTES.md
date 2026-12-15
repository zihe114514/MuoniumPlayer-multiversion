# 1.21.8 移植说明（从上游 1.21.10 Fabric 树降版）

上游 `zihe114514/MuoniumPlayer-multiversion` 只维护 1.20.1 / 1.21.1 / 1.21.10 / 1.21.11 / 26.1.2 / 26.2 / 26.3
七棵树，**没有 1.21.8**。1.21.8 与 1.21.10 之间隔着 1.21.9 那次「输入事件改记录类型 + 实体渲染改
extract/submit」的重构，所以这棵树是**从 1.21.10 源码向下降版**得到的，而不是从 1.20.1 往上抬。

用户手里那份 `MuoniumPlayer-1.20.1-forge-2.5.2.jar` 是 **Forge 1.20.1 构建**（`META-INF/mods.toml`
+ `accesstransformer.cfg` + kotlinforforge，3240 个 class，内含 Rhino / Skija / zxing / javazoom 的
shaded 副本）。逐字节改 class 不可能，所以走源码级重编。

## 一、代际差异清单（只列这棵树真正踩到的）

| 主题 | 1.21.10 形状 | 1.21.8 形状 | 依据 |
| --- | --- | --- | --- |
| 屏幕输入 | `keyPressed(KeyEvent)` / `charTyped(CharacterEvent)` / `mouseClicked(MouseButtonEvent, boolean)` | `keyPressed(int,int,int)` / `charTyped(char,int)` / `mouseClicked(double,double,int)`；`net.minecraft.client.input` 包**不存在** | javap `Screen` / `GuiEventListener` |
| 鼠标回调 | `MouseHandler#onButton(J, MouseButtonInfo, I)` | `onPress(JIII)`（GLFW 原始形状） | javap `MouseHandler` |
| 键盘回调 | `KeyboardHandler#keyPress(J, I, KeyEvent)` | `keyPress(JIIII)` | javap `KeyboardHandler` |
| 窗口句柄 | `Window#handle()` | `Window#getWindow()` | javap `com.mojang.blaze3d.platform.Window` |
| 硬件按键查询 | `InputConstants.isKeyDown(Window,int)` | `isKeyDown(long,int)` | javap `InputConstants` |
| 按钮回调 | `AbstractButton#onPress(InputWithModifiers)` | `onPress()`（无参） | javap `AbstractButton` |
| 按键分类 | `KeyMapping.Category` 记录 + `key.category.<ns>.<path>` | `KeyMapping(String,int,String)` + `key.categories.muonium` | javap `KeyMapping` |
| 实体渲染 | `extractEntity` → `submit(state, camera, …, SubmitNodeCollector)` 双段式 | `render(Entity, …)` → 私有 `render(state, x,y,z, pose, buffers, light, renderer)` 单段式；状态在 `EntityRenderer#createRenderState(Entity,float)`（final）里生成 | javap `EntityRenderDispatcher` / `EntityRenderer` + 字节码 |
| 世界渲染 | `LevelRenderer#renderLevel(GraphicsResourceAllocator, DeltaTracker, Z, Camera, Matrix4f, Matrix4f, Matrix4f, GpuBufferSlice, Vector4f, Z)` | 同前但**只有两个 Matrix4f**（视锥 + 投影） | javap `LevelRenderer` |

## 二、代码改动（7 个文件 + 2 个语言文件 + 1 个常量）

1. `compat/mc/GuiScreen.java` — 四个输入覆写改回散装形参；`mouseScrolled` 的四参形状两代相同，未改。
2. `compat/mc/GuiButton.java` — `onPress()` 去形参。
3. `compat/mc/GuiTextField.java` — 转发键盘/字符/鼠标时改回 `keyPressed(int,int,int)`、`charTyped(char,int)`、`super.mouseClicked(double,double,int)`。
4. `mixin/ChatIslandMouseMixin.java` — 目标从 `onButton(...)` 换成 `onPress(JIII)V`，`MouseButtonInfo` 拆成 `button` 形参。
5. `mixin/CineKeyboardMixin.java` / `mixin/CineMouseMixin.java` — 同上；`getWindow().handle()` 全部改 `getWindow().getWindow()`。
6. `mixin/TransparentEntityMixin.java` — 去掉 `CameraRenderState` / `SubmitNodeCollector`，改注入私有 8 参状态渲染：
   起点 `PoseStack.translate(DDD)` ordinal 0（AFTER）、终点 `EntityRenderState.displayFireAnimation` 字段读（0）。
   两处注入点用 javap 反汇编确认在本版方法体内仍然存在（偏移 50 / 66）。`LivingEntity` 判断改成
   `state instanceof LivingEntityRenderState`，与 1.21.1 单段式树的语义一致（只压生物）。
7. `mixin/SpinEntityMixin.java` — **1.21.8 没有 `EntityRenderDispatcher#extractEntity`**，状态生成内联在
   `EntityRenderer#createRenderState(Entity,float)`（final，内部取 `reusedState` 再 `extractRenderState`），
   注入点随之改挂它的 RETURN。
8. `compat/lwjgl2/Display.java` / `Keyboard.java` — `getWindow()`、`isKeyDown(win.getWindow(), key)`。
9. `MuoniumPlayerClient.java` — `KEY_CATEGORY` 从 `KeyMapping.Category` 改回字符串
   `"key.categories.muonium"`；`MC_VERSION` 由 `"1.21.10"` 改 `"1.21.8"`（更新检查与公告按它分桶）。
10. `assets/muonium/lang/{en_us,zh_cn}.json` — 分类标题键从单数 `key.category.muonium.player` 改回复数
    `key.categories.muonium`。

## 三、构建链路

* JDK 21（21.0.7 或更新）；Gradle 走仓库内 wrapper；机器相关的 JDK 路径不写进 `gradle.properties`，
  由开发者按本机安装位置配置。
* `settings.gradle` 只 `include 'fabric'`；`neoforge/` 外壳文件保留但本次不纳入构建。
* rhino 走预置改名产物 `libs/rhino-relocated-1.7.15.jar`（`include('muoniumplayer:rhino-relocated:1.7.15')`
  + `flatDir`），不再挂 `com.gradleup.shadow` 做 relocate。成品里的
  `META-INF/jars/rhino-relocated-1.7.15.jar` 实测 574 个 `muonium/rhino/` 类、0 个 `org/mozilla/` 类，
  relocate 语义与 shadow 那条路等价。
* `native/` 必须齐（`gradle/ffmpeg-audio.gradle` 会校验 DLL 与 companion zip 的字节数与 SHA-256），
  已随树提供。

## 四、测试层收口

* `Port12110StaticTest` → `Port1218StaticTest`：判据整体换成 1.21.8 的形状（散装输入、`getWindow()`、
  `isKeyDown(long,int)`、单段实体渲染、两矩阵 `renderLevel`、字符串按键分类），并登记进
  `SharedLayoutStaticTest.OPTIONAL_TEST_JAVA`（它必须是版本差异测试，不能进共享层）。
* `UpdateCheckStaticTest.MC_VERSION` 改 `"1.21.8"`。
* `ThirdPartyPackagingStaticTest.rhino全链relocate` 承认第二种合法收口（预置改名产物），并**加了一条更硬的
  断言**：直接拆开 `libs/rhino-relocated-1.7.15.jar`，要求只剩 `muonium/rhino/`。
* 交叉树静态测试（KeybindLang / Acoustics / RoomTransition / PresetUi / TouchScroll / WorldLyrics 等）会扫描
  另外六棵树，因此本工程需要那六棵树的源码目录在场；缺失时它们报的是「文件不存在」，与移植无关。

## 五、验收记录

* `:fabric:compileJava` — 通过（首次全量约 9 分钟）。
* `:fabric:remapJar` — 无 `Cannot remap …` 警告（mixin 的方法描述符全部在 1.21.8 里找到了落点）。
* `:fabric:test` — **3661 个用例，0 失败，240 跳过**（跳过的是需要原生 Skija 光栅夹具的探针）。
* `:fabric:build` — 产出 `MuoniumPlayer-1.21.8-fabric-2.7.5.jar`（23.64 MB，7 个 JiJ 依赖 + ffmpeg 伴生包）。
* `:fabric:runClient` — 启动到标题界面，日志里 `channel=1.21.8-fabric`，Skija 建帧并完成首次帧末合成，
  无 `InvalidInjectionException` / `Mixin apply failed`（`muonium.mixins.json` 是 `defaultRequire: 1`，
  任何一处注入失败都会直接崩，能进标题界面即 16 个 mixin 全部落地）。

## 六、没有做的事

* **NeoForge 侧不出产物**：1.21.8 线没有上游 NeoForge 构建，且 `maven.neoforged.net` 在本机连接超时，
  `settings.gradle` 已移除该子工程。
* 进世界后的实机观感（通透模式的实体压缩、陀螺模式的朝向、3D 世界歌词的绘制时机）未逐项肉眼验收；
  这些路径的注入点已在启动期随类加载应用成功，但视觉正确性仍建议进一次存档确认。