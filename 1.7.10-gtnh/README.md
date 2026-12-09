# MuoniumPlayer 1.7.10 GTNH 车道

面向 **Minecraft 1.7.10（`lwjgl3ify` + LWJGL 3 + Java 17/21/25）** 的纯客户端适配车道，重点实测环境为 **GT New Horizons 2.9.0**（含 Angelica 2.2.x）。

## 功能范围

- **已接入核心功能**：
  - 音乐平台登录与播放（实机验证 B 站，同时完整保留网易云音乐、QQ 音乐等共享音源）；
  - 完整 Skija GPU UI（播放器、桌面歌词、灵动岛、毛玻璃背景、内置全局设置面板，按右 Shift 打开）；
  - FFmpeg + OpenAL Soft 独立音频管线、ViPER 音效与原版 BGM 避让；
  - 多人「一起听」客户端通道（`mpsync:c2s` / `mpsync:s2c`，透明 30 KB 分片重组）与局域网/直连房间。
- **暂未接入**：3D 世界歌词、运镜相机、旋转/透明玩家、场景声学与环境选曲探针。
- **专用服务端**：1.7.10 专用服务端同步模组（`MuoniumSync-1.7.10-server`）遵循主仓纯客户端边界，独立维护于 `mpsync`。

## 关键适配说明

- **零 Mixin 架构**：全部客户端挂接使用 Forge 1.7.10 原生事件、反射与 `FMLEventChannel`。
- **`@Lwjgl3Aware` 自动标注**：编译后通过 ASM 9 为 `com/muoniumplayer/**` 写入 `@me.eigenraven.lwjgl3ify.api.Lwjgl3Aware`。
- **SLF4J 兼容重映射**：针对 GTNH `LaunchClassLoader` 排除 `org.slf4j.` 的限制，通过 ASM `ClassRemapper` 将共享模块中的 `org/slf4j/*` 映射到内置 Log4j2 兼容层。
- **Angelica 2.x 渲染兼容**：
  - `RawGl` 通过 `MethodHandles` 直通调用原生 LWJGL 3，绕过 Angelica `GLSMRedirector`，供 `SkijaHost`（及 `GlassBackdrop` / `SkijaTrailRenderer` / `ScreenCapture`）完整拍摄并真正还原底层 GPU 状态（含 UBO/SSBO/EBO/PBO/双面 Stencil/Sampler/DrawBuffers）；
  - `AngelicaBridge` 在 Skija 帧外将封面上传路由到 Angelica `GLSMTextures`（无 Angelica 时自动回退原生 LWJGL 3），帧末刷新 FFP `ShaderManager` 缓存，防止黑屏与闪烁。
- **跨平台 Skija 原生库**：默认与主仓其余车道一致，走 `SkijaCompanionDownload` 按平台自动下载原生库（兼容 Windows / Linux / macOS）；本地构建如需打进 Windows x64 原生库可附带 `-PbundleSkijaWindows=true`。
- **窗口句柄兼容**：`Display.getHwnd()` 同时兼容 SDL3（`lwjgl3ify 3.x`）与 GLFW（旧版 `lwjgl3ify 2.x`）。

## 构建方法

需要 JDK 25+ 运行 Gradle 9 + RetroFuturaGradle 2.0.6（模组字节码编译目标为 Java 17，Gradle Toolchain 会自动查找或下载 JDK 17 / JDK 8）：

```powershell
cd 1.7.10-gtnh
$env:JAVA_HOME = "<path-to-jdk-25>"
.\gradlew.bat buildAll
```

常用可选参数：
- `-Plwjgl3ifyJar="<path-to-lwjgl3ify.jar>"`：离线复用本地实例中的 `lwjgl3ify` jar；
- `-PbundleSkijaWindows=true`：将 `skija-windows-x64` 一并打包进客户端 jar（用于 Windows 免重启测试）。

构建产物输出到仓库根目录 `dist/MuoniumPlayer-1.7.10-gtnh-<version>.jar`。
