# MuoniumPlayer 1.7.10 GTNH 移植版

面向 **GT New Horizons 2.9.0**（Java 17–25 + `lwjgl3ify 3.0.42` + `LWJGL 3.4.3` + `Angelica 2.2.x`）的 Minecraft 1.7.10 客户端与服务端适配工程。

## 功能范围

- **保留核心功能**：
  - 音乐平台登录与播放（优先验证 B 站，同时保留网易云音乐、QQ 音乐等共享音源实现）；
  - 完整 Skija GPU UI（播放器、桌面歌词、灵动岛、内置设置面板，按右 Shift 打开）；
  - FFmpeg + OpenAL Soft 独立音频管线与原版 BGM 避让；
  - 多人服务器「一起听」同步（客户端 `mpsync:c2s` / `mpsync:s2c` 通道 + 独立轻量级 1.7.10 服务端模组 + 局域网/直连房间）。
- **按需裁剪**：不接入运镜相机、3D 世界歌词、旋转/透明玩家、场景声学与环境音乐探针。

## 关键适配说明

- **零 Mixin 架构**：全部客户端与服务端挂接使用 Forge 1.7.10 原生事件、反射与 `FMLEventChannel`，避免与 GTNH 大型核心模组冲突。
- **`@Lwjgl3Aware` 自动标注**：编译后通过 ASM 9 为 `com/muoniumplayer/**` 写入 `@me.eigenraven.lwjgl3ify.api.Lwjgl3Aware`，避免 `lwjgl3ify` 重定向原生 LWJGL 3 OpenGL/OpenAL 调用。
- **SLF4J 兼容重映射**：GTNH `LaunchClassLoader` 排除了 `org.slf4j.`，构建期通过 ASM `ClassRemapper` 将共享模块中的 `org/slf4j/*` 映射至 `com/muoniumplayer/compat/slf4j/*` 并转发到 1.7.10 内置 Log4j2。
- **Angelica 2.x 渲染兼容**：
  - `RawGl` 通过 `MethodHandles` 直通调用原生 LWJGL 3，绕过 Angelica `GLSMRedirector` 劫持，确保 `SkijaHost` 帧前后完整拍摄并真正还原底层 GPU 状态（含 UBO/SSBO/EBO/PBO/双面 Stencil/Sampler/DrawBuffers）；
  - `AngelicaBridge` 在 Skija 帧外将封面上传路由到 Angelica `GLSMTextures`，帧末刷新 FFP `ShaderManager` 缓存，防止与 Angelica GL 状态缓存不同步导致世界黑屏或闪烁。

## 构建方法

需要 JDK 25+ 运行 Gradle 9 + RetroFuturaGradle 2.0.6（模组字节码编译目标为 Java 17，Gradle Toolchain 会自动查找或下载 JDK 17 / JDK 8）：

```powershell
cd 1.7.10-gtnh
$env:JAVA_HOME = "<path-to-jdk-25>"
.\gradlew.bat buildAll
```

如需离线复用本地 GTNH 实例中的 `lwjgl3ify` jar，可附加 `-Plwjgl3ifyJar="<path-to-lwjgl3ify.jar>"`。

构建产物输出到仓库根目录 `dist/`：
- `MuoniumPlayer-1.7.10-gtnh-<version>.jar`：客户端模组（放进客户端 `.minecraft/mods/`）；
- `MuoniumSync-1.7.10-server-<version>.jar`：专用服务端同步模组（仅放进 GTNH 服务端 `mods/`，`acceptableRemoteVersions = "*"` 不影响未安装客户端模组的玩家进服）。
