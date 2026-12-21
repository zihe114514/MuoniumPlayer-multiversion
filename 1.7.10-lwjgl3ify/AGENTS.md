# 1.7.10（lwjgl3ify）车道补充规范

> 继承仓库根 `AGENTS.md`；共享源码另遵守 `muonium-common/AGENTS.md`。核对：2026-12-20。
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
| 渲染后端 | OpenGL（`muoniumDx12=false`），支持可选 Angelica 2.x 反射桥接与 `RawGl` 直通 |
| 内嵌第三方库 | `skija-shared:0.143.17`、`types:0.2.0`、`zxing:core:3.5.3`、`muonium.rhino`（重定位）、`jna/jna-platform:5.14.0`；默认走 `SkijaCompanionDownload` 按平台自动下载原生库（可选 `-PbundleSkijaWindows=true`） |
| 内嵌音频运行时 | 复用 `../gradle/ffmpeg-audio.gradle` 打包 `META-INF/muonium/ffmpeg/muonium-ffmpeg-audio.jar` |

## 此车道不可照搬的地方

1. **零 Mixin 挂接**：本树全部事件、渲染、输入、全局快捷键轮询（`MusicKeyPolling`）与原版 BGM 避让使用 Forge 1.7.10 原生事件与反射，不注册 Mixin，降低与大型 1.7.10 整合包核心模组的冲突面。
2. **`@Lwjgl3Aware` 自动标注（`tagLwjgl3Aware` 任务）**：`lwjgl3ify` 会把普通 1.7.10 mod 的 `org/lwjgl/*` 重定向到 `org/lwjglx/*`；本树通过 ASM 9 在编译后为 `com/muoniumplayer/**` 写入 RuntimeVisible `@me.eigenraven.lwjgl3ify.api.Lwjgl3Aware`，窗口/键鼠兼容层显式调用 `org.lwjglx.*`。
3. **SLF4J 兼容重映射**：部分 1.7.10 `LaunchClassLoader` 配置会将 `org.slf4j.` 列入 loader exclusion，打包 `slf4j-api` 会在运行期抛 `ClassNotFoundException`。构建期通过 ASM `ClassRemapper` 将共享代码中的 `org/slf4j/*` 重映射到 `com/muoniumplayer/compat/slf4j/*`（底层直接转发到 1.7.10 内置 Log4j2）。
4. **Angelica `GLSMRedirector` 隔离（`RawGl` + `AngelicaBridge`）**：
   - Angelica 2.2.x 的 `GLSMRedirector` 会把字节码里所有 `org/lwjgl/opengl/GL*` 静态调用（即使带 `@Lwjgl3Aware`）改写进 `GLStateManager` 缓存，导致 `SkijaHost.GlSnapshot.restore()` 被静默吞成空操作，进而触发 3D 世界漆黑/闪烁或 `NoSuchMethodError`；
   - 因此 `SkijaHost`、`ScreenCapture` 以及经 ASM 重路由的 `GlassBackdrop` / `SkijaTrailRenderer` / `SkijaGlBlit` 必须经 `RawGl`（运行期 `MethodHandles` 直通原生 LWJGL 3）操作真实 GPU；帧外封面上传经 `AngelicaBridge` 对接 `GLSMTextures`（未安装 Angelica 时自动回退原生 LWJGL 3）；帧末调用 `AngelicaBridge.invalidateFfpProgram()` 刷新 Angelica FFP 缓存。
5. **树内覆写的 6 个共享文件**：`client/build.gradle` 在挂载共享源时排除了 `KeyboardUtils.java`、`MuoniumPlayerExtension.java`、`OnboardingOverlay.java`、`AcousticGeometry.java`、`DxProbe.java`、`LanMpPlatform.java`，并在 `client/src/main/java` 提供 1.7.10 最小适配副本；修改共享层对应文件时需同步检查本树副本。
6. **当前未接入模块**：运镜相机（`Cine*`）与旋转/透明玩家暂未接入本树（3D 世界歌词、场景声学、多箱舞台、环境选曲、全局快捷键与 HUD 离屏缓存合成均已接入）。

## 构建与验证命令

```powershell
cd 1.7.10-lwjgl3ify
# 需要 JDK 25+ 启动 Gradle Daemon（RFG 2.0.6 要求），Java 17 编译通过 toolchain 指定或自动拉取
$env:JAVA_HOME = "<path-to-jdk-25>"
.\gradlew.bat :client:build buildAll --stacktrace
```

产物输出到仓库根目录 `dist/MuoniumPlayer-1.7.10-lwjgl3ify-<mod_version>.jar`。
