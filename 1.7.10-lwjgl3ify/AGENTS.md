# 1.7.10（lwjgl3ify）车道补充规范

## 中文输入与候选框（2026-12-27）

- Forge 10.13.4.1614 的 `Minecraft.displayGuiScreen` 先派发 `GuiOpenEvent`，再关闭旧界面并初始化新界面。lwjgl3ify 3.0.42 的 `ClientProxy.onGuiChange` 在界面变化时调用 `TextFieldHandler.resetTextInput()`。输入深度归零后保留原始按键字符，关闭时跳过递减，下一帧再申请输入。
- `HostGuiScreen` 用界面实例持有输入，IRC 保留无参接口。Forge 在客户端 tick 结束时用 `ChatHost.ownsScreen` 判断 IRC 前台界面。聊天时保留输入，仍采样快捷键按下沿并抑制派发。
- 在 Skija 帧内成对调用 `TextInputFocus.beginFrame()/endFrame()`。设备像素经 `MainThreadExec.runOnMainThread(BooleanSupplier)` 在 SDL 主线程按 `SDLVideo.SDL_GetWindowPixelDensity(long)` 换算，调用 LWJGL 3.4.3 的 `SDLKeyboard.nSDL_SetTextInputArea(long,long,int)`。仅对成功设置的区域去重，失焦、更换持有者和重新申请输入时失效。无 SDL3 的旧环境不能依赖候选框定位。
- 运行 `:client:test` 核对 `Lwjgl3ifyTextInputTest`。游戏验收另测播放器搜索、Ctrl+F、窗口缩放、IRC 与原版聊天切换及快捷键。

## 3D 歌词世界合批（2026-12-27）

`WorldLyricsBridge` 在原世界矩阵生效时读取兼容层的模型视图和投影，使用 `Minecraft.getFramebuffer()` 返回的颜色纹理及尺寸。仅帧缓冲可用的普通 GL 世界走合批。`GlLyric*`、`GlFlowerAtlas`、`GlGlyphWorker`、`GlTrailStrokes` 和 `LyricWglContext` 中实际 GPU 操作要经 `RawGl` 精确描述符重路由，含本链路使用的三个 ARB 扩展。保留 Angelica 的固定管线恢复。矩阵查询仍需看到游戏的模拟矩阵。

> 继承仓库根 `AGENTS.md`；共享源码另遵守 `muonium-common/AGENTS.md`。核对：2026-12-22。
> 本文快照不代替配置；变更依赖时同步核对并更新本文。

## API 使用与移植约束（强制）

- 本树面向 **Minecraft 1.7.10 × Forge 10.13.4.1614 × lwjgl3ify 2.x/3.x × LWJGL 3.4.3 × Java 17–25**（无特定整合包硬依赖，主要实测环境：GT New Horizons 2.9.0 含 Angelica 2.2.x）。
- **不支持传统 Java 8 + LWJGL 2 原生 1.7.10**：共享层基线为 Java 17，且直接依赖 LWJGL 3（OpenAL Soft / TinyFD / OpenGL 3.3+）与新版 Gson（2.10.1）。
- 本树保持**纯客户端**边界（不在此目录构建独立服务端 mod；1.7.10 专用服务端同步 mod 单独维护于 `mpsync` 的 `1.7.10forge`）。

## 配置快照

| 项目 | 当前值 / 来源 |
| --- | --- |
| MC / 外壳 | `1.7.10`；`client/`（Forge 1.7.10，RetroFuturaGradle 2.0.6，`loaderId = forge-lwjgl3ify`） |
| Java 目标 / 运行 | 17（`--release 17`）；游戏运行环境 Java 17–25（lwjgl3ify） |
| Gradle / Daemon JDK | Gradle 9.6.1；Daemon 需 JDK 25+（RFG 2.0.6 为 v69 字节码），Java 17 编译通过 Gradle Toolchain 提供 |
| 映射 | MCP `stable_12`，发布产物经 `reobfJar` 重映射为 SRG |
| LWJGL / lwjgl3ify | LWJGL `3.4.3`（`compileOnly`）+ `lwjgl3ify 3.0.42`（`compileOnly`，可选 `-Plwjgl3ifyJar=<path>`） |
| 渲染后端 | 游戏使用 OpenGL，模组可切换独立 DX12 / Vulkan（默认打包 `muoniumDx12=true`），保留 Angelica 2.x 桥接与 `RawGl` 直通 |
| 内嵌第三方库 | `skija-shared:0.143.17`、`types:0.2.0`、`zxing:core:3.5.3`、`muonium.rhino`（重定位）、`jna/jna-platform:5.14.0`；默认走 `SkijaCompanionDownload` 按平台自动下载原生库（可选 `-PbundleSkijaWindows=true`） |
| 内嵌音频运行时 | 复用 `../gradle/ffmpeg-audio.gradle` 打包 `META-INF/muonium/ffmpeg/muonium-ffmpeg-audio.jar` |

## 此车道不可照搬的地方

1. **零 Mixin 挂接**：使用 Forge 事件、轮询和 FML CoreMod。PlayerPlugin 排序 1001，PlayerTransformer 处理 EntityRenderer、RenderManager、RendererLivingEntity、EntityClientPlayerMP，以及 Minecraft 的关窗清理。发布包须同时保留 FMLCorePlugin 和 FMLCorePluginContainsFMLMod。
2. **`@Lwjgl3Aware` 自动标注（`tagLwjgl3Aware` 任务）**：`lwjgl3ify` 会把普通 1.7.10 mod 的 `org/lwjgl/*` 重定向到 `org/lwjglx/*`；本树通过 ASM 9 在编译后为 `com/muoniumplayer/**` 写入 RuntimeVisible `@me.eigenraven.lwjgl3ify.api.Lwjgl3Aware`，窗口/键鼠兼容层显式调用 `org.lwjglx.*`。
3. **SLF4J 兼容重映射**：部分 1.7.10 `LaunchClassLoader` 配置会将 `org.slf4j.` 列入 loader exclusion，打包 `slf4j-api` 会在运行期抛 `ClassNotFoundException`。构建期通过 ASM `ClassRemapper` 将共享代码中的 `org/slf4j/*` 重映射到 `com/muoniumplayer/compat/slf4j/*`（底层直接转发到 1.7.10 内置 Log4j2）。
4. **Angelica `GLSMRedirector` 隔离（`RawGl` + `AngelicaBridge`）**：
   - Angelica 2.2.x 的 `GLSMRedirector` 会把字节码里所有 `org/lwjgl/opengl/GL*` 静态调用（即使带 `@Lwjgl3Aware`）改写进 `GLStateManager` 缓存，导致 `SkijaHost.GlSnapshot.restore()` 被静默吞成空操作，进而触发 3D 世界漆黑/闪烁或 `NoSuchMethodError`；
   - 因此 `SkijaHost`、`ScreenCapture` 以及经 ASM 重路由的 `GlassBackdrop` / `SkijaTrailRenderer` / `SkijaGlBlit` 必须经 `RawGl`（运行期 `MethodHandles` 直通原生 LWJGL 3）操作真实 GPU；帧外封面上传经 `AngelicaBridge` 对接 `GLSMTextures`（未安装 Angelica 时自动回退原生 LWJGL 3）；帧末调用 `AngelicaBridge.invalidateFfpProgram()` 刷新 Angelica FFP 缓存。
5. **树内覆写的 6 个共享文件**：`client/build.gradle` 在挂载共享源时排除了 `KeyboardUtils.java`、`MuoniumPlayerExtension.java`、`OnboardingOverlay.java`、`AcousticGeometry.java`、`DxProbe.java`、`LanMpPlatform.java`，并在 `client/src/main/java` 提供 1.7.10 最小适配副本；修改共享层对应文件时需同步检查本树副本。 另排除现代 GameOpenAPI，本树的 OpenAPIImpl 直接提供原有游戏窗口、线程、输入和客户端版本，不增加另一份 GameOpenAPI。
6. **视角与节拍**：CineProbe 在客户端 tick 末尾采样并恢复视角与 HUD，PlayerEffects 消费共享姿态和 MusicSpin、TransparentMode。帧末合成黑边。改目标须重跑 PlayerTransformerTest，并实测 Angelica、切屏、退出、受伤和输入归还。离线 ASM 验证不能代替运行时注入验证。

## 独立 UI 输出（2026-12-28）

本树 MuoniumPlayerExtension.init 登记 Display::getHwnd。lwjgl3ify 3.x 由 org.lwjglx.opengl.Display.getWindow() 取 SDL 窗口，再取 Win32 HWND。FML 总线的 RenderTickEvent.END 在当前帧 framebufferRender 之前，运镜之后交接同帧 HUD 和播放器。GlExchange 与 DxSession 中的 GL 调用纳入 RawGl 描述符校验。PlayerTransformer 在 Minecraft.shutdownMinecraftApplet()V / func_71405_e()V 头部调用 PlayerEffects.releaseUi，在 Display.destroy 之前关闭窗口资源。按 MCP 和 SRG 两份产物运行 PlayerTransformerTest。

本树只接入 DirectComposition 独立模式，禁用独立模式时保留游戏内路径。现代树的共享纹理探针不适用。验证需区分编译时 lwjgl3ify 版本、运行时整合包版本、是否加载 Angelica 及 JNI 是否实际启用。

## 跟随 dev 更新

- 更新检查和公告使用 `1.7.10` 与 `forge-lwjgl3ify`，Gradle 子工程名为 `client`。根升版脚本同步本树 gradle.properties、MuoniumPlayerClient.MOD_VERSION 和 MuoniumPlayerExtension.VERSION。单线热修保留其他树的版本。
- 默认 buildAll 包含本树。核对主包元数据、引导、凭据存储、RawGl、FFmpeg 与 ABI 5 DLL，排除两种 slim 中间包。本树使用 :client:test，与 Fabric 测试分开。
- 交付默认带 IRC。开发构建传入 `-PircRoot=<IRC目录>` 或设置 `MUONIUM_IRC_ROOT`。协议握手用 forge，更新检查仍为 forge-lwjgl3ify。`legacy-chat.gradle` 挂载 IRC 共享层、Forge 适配和测试，随主项目完成 SRG 重映射。
- 正式签名构建在已配对的 IRC 仓库根目录执行 `py -B IRC/integration/legacy_release.py --output dist/legacy-signed`。只交付该命令输出的主包和配套签名。该树使用平铺 JAR，核对 `META-INF/services/com.muoniumplayer.loader.forge.ChatHost`、服务实现和 `META-INF/muonium/irc/connection.properties`。正式包还须通过运行时验签和整包验签。开发包不可用于正式服。

## 构建与验证命令

```powershell
cd 1.7.10-lwjgl3ify
# 需要 JDK 25+ 启动 Gradle Daemon（RFG 2.0.6 要求），Java 17 编译通过 toolchain 指定或自动拉取
$env:JAVA_HOME = "<path-to-jdk-25>"
$env:MUONIUM_IRC_ROOT = "E:/Mu/chat/IRC"  # 按本机仓库位置调整
.\gradlew.bat :client:build buildAll --stacktrace
```

上述开发构建产物输出到仓库根目录 `dist/MuoniumPlayer-1.7.10-lwjgl3ify-<mod_version>.jar`。


## 2026-12-29 直接 GL 歌词批次

本树的 GlLyricBatch 也使用分段上传。编译依赖 lwjgl-opengl 3.4.3 的 GL15.glBufferData(int,long,int) 和 GL15.glBufferSubData(int,long,ByteBuffer) 均为静态 void。保持 RawGl 的 LyricCalls 句柄和同描述符重载，客户端字节码处理会按 GlLyric 前缀重路由。验收须核对处理后的实际调用和两个方法描述符。
