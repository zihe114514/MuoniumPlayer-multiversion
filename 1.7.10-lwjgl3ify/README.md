# MuoniumPlayer 1.7.10（lwjgl3ify）车道

面向 **Minecraft 1.7.10 Forge（`lwjgl3ify` + LWJGL 3 + Java 17/21/25）** 的通用纯客户端适配车道（无特定整合包硬依赖；实测环境为 **GT New Horizons 2.9.0** 含 Angelica 2.2.x）。

## 功能范围

- **已接入功能**：
  - 音乐平台登录、搜索与边下边播（B 站、网易云音乐、QQ 音乐、酷狗、自定义源等）；
  - 完整 Skija GPU UI（新版 SPlayer 播放器、HUD 工作室、歌曲信息卡、桌面歌词、频谱、液态玻璃灵动岛、全局设置面板、更新与公告提示）；
  - HUD 离屏缓存节流 + `SkijaGlBlit` 原生 GL 预乘合成；
  - 主菜单/任意界面全局播放快捷键（零 Mixin 硬件轮询，自动在聊天/改键/文本框界面抑制）；
  - 3D 世界歌词（心象 / 绘光 / 商籁、Skija 字形图集、拖尾批处理复用、光影 HUD 阶段直画适配）；
  - 场景声学与世界音响（客户端局部区块快照、单箱/双箱/多声道舞台、世界声线调试绘制）与环境选曲；
  - FFmpeg + OpenAL Soft 独立音频管线、ViPER 音效、C++20 JNI SMTC 与原版 BGM 避让；
  - 多人「一起听」（`mpsync:c2s` / `mpsync:s2c` 30 KB 透明分片重组、局域网与直连房间；当前 dev 的 IRC 登录和托管中继尚未在此车道验证）。
- **暂未接入**：运镜相机（`Cine*`）、旋转/透明玩家。
- **专用服务端**：1.7.10 专用服务端同步模组（`MuoniumSync-1.7.10-server`）遵循主仓纯客户端边界，独立维护于 `mpsync`。

## 关键适配说明

- **零 Mixin 架构**：全部客户端挂接使用 Forge 1.7.10 原生事件、反射与 `FMLEventChannel`。
- **`@Lwjgl3Aware` 自动标注**：编译后通过 ASM 9 为 `com/muoniumplayer/**` 写入 `@me.eigenraven.lwjgl3ify.api.Lwjgl3Aware`。
- **SLF4J 兼容重映射**：通过 ASM `ClassRemapper` 将共享模块中的 `org/slf4j/*` 映射到内置 Log4j2 兼容层，避免 `LaunchClassLoader` 排除 `org.slf4j.` 导致崩溃。
- **Angelica 2.x 可选兼容**：
  - `RawGl` 通过 `MethodHandles` 直通调用原生 LWJGL 3，绕过 Angelica `GLSMRedirector`，供 `SkijaHost`、`ScreenCapture` 及重路由后的 `GlassBackdrop` / `SkijaTrailRenderer` / `SkijaGlBlit` 安全保存并还原底层 GPU 状态；
  - `AngelicaBridge` 与 `ShaderPackProbe` 均为纯反射可选桥接，未安装 Angelica 时自动回退原生 LWJGL 3。
- **跨平台 Skija 原生库**：默认走 `SkijaCompanionDownload` 按平台自动下载（兼容 Windows / Linux / macOS）；本地构建如需打进 Windows x64 原生库可附带 `-PbundleSkijaWindows=true`。
- **窗口句柄兼容**：`Display.getHwnd()` 同时兼容 SDL3（`lwjgl3ify 3.x`）与 GLFW（旧版 `lwjgl3ify 2.x`）。

## 构建方法

需要 JDK 25+ 运行 Gradle 9 + RetroFuturaGradle 2.0.6（模组字节码编译目标为 Java 17）：

```powershell
cd 1.7.10-lwjgl3ify
$env:JAVA_HOME = "<path-to-jdk-25>"
.\gradlew.bat buildAll
```

常用可选参数：
- `-Plwjgl3ifyJar="<path-to-lwjgl3ify.jar>"`：离线复用本地实例中的 `lwjgl3ify` jar；
- `-PbundleSkijaWindows=true`：将 `skija-windows-x64` 一并打包进客户端 jar（用于 Windows 免重启测试）。

构建产物输出到仓库根目录 `dist/MuoniumPlayer-1.7.10-lwjgl3ify-<version>.jar`。
