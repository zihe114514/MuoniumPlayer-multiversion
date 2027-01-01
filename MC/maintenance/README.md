# MuoniumPlayer 维护导航

从功能进入源码，确认谁写入状态，再选择验证范围。本页所有命令从 MC 根目录执行。下文的 26.3 仅作为查找宿主的例子。实际版本和加载器以各树工程为准。

## 从哪里开始

| 要修改的行为 | 先看这里 | 维护边界 |
| --- | --- | --- |
| 播放控制、队列、换歌 | [CloudMusic](../muonium-common/src/main/java/com/muoniumplayer/core/ncm/music/CloudMusic.java) · [PlaybackControls](../muonium-common/src/main/java/com/muoniumplayer/core/ncm/music/PlaybackControls.java) · [队列](../muonium-common/src/main/java/com/muoniumplayer/core/ncm/music/queue) | 先查会话和队列的写入者。房间播放走统一权限路径 |
| 搜索、音源、账号 | [MusicServices](../muonium-common/src/main/java/com/muoniumplayer/core/ncm/music/MusicServices.java) · [各平台](../muonium-common/src/main/java/com/muoniumplayer/core/ncm) | 按平台分开维护元数据、取流和账号能力 |
| 本地曲库与媒体缓存 | [曲库](../muonium-common/src/main/java/com/muoniumplayer/core/ncm/music/library) · [MusicAudioCache](../muonium-common/src/main/java/com/muoniumplayer/core/ncm/music/MusicAudioCache.java) | 数据路径由存储层提供。音频回调不承担文件操作 |
| 音频解码与输出 | [FFmpeg](../muonium-common/src/main/java/com/muoniumplayer/core/audio/ffmpeg/README.md) · [OpenAL](../muonium-common/src/main/java/com/muoniumplayer/core/audio/output/README.md) · [AUTOMIX](../muonium-common/src/main/java/com/muoniumplayer/automix) | 解码、音频处理和设备输出各自管理资源及线程 |
| 播放器偏好 | [NCMPlayerConfig](../muonium-common/src/main/java/com/muoniumplayer/core/settings/NCMPlayerConfig.java) · [ConfigPaths](../muonium-common/src/main/java/com/muoniumplayer/core/settings/ConfigPaths.java) · [JsonConfigStorage](../muonium-common/src/main/java/com/muoniumplayer/core/settings/JsonConfigStorage.java) | 播放、音源和界面共享偏好，沿用 player.json。不得回调页面或复制配置 |
| 全局设置与 HUD | [设置模型](../muonium-common/src/main/java/com/muoniumplayer/core/screens/hud/HudSettingsModel.java) · [弹层](../muonium-common/src/main/java/com/muoniumplayer/core/screens/ncm/SPlayerSettingsSheet.java) · [HUD 工作室](../muonium-common/src/main/java/com/muoniumplayer/core/screens/hudstudio) | 入口由播放器打开，配置项只登记一次。游戏窗口操作走宿主 |
| 首页、底栏、动效 | [NCMScreen](../muonium-common/src/main/java/com/muoniumplayer/core/screens/ncm/NCMScreen.java) · [面板](../muonium-common/src/main/java/com/muoniumplayer/core/screens/ncm/panels) · [通用动效](../muonium-common/src/main/java/com/muoniumplayer/core/rendering/ui/motion) | 主界面维持一份，版本层只适配生命周期、输入和绘制环境 |
| 歌词 | [加载](../muonium-common/src/main/java/com/muoniumplayer/core/ncm/music/lyrics/LyricLoadService.java) · [歌词行](../muonium-common/src/main/java/com/muoniumplayer/core/lyrics/LyricLine.java) · [世界歌词](../muonium-common/src/main/java/com/muoniumplayer/core/lyrics3d) | 内容来自 core/lyrics。每个视图维护独立显示状态，位置变化不重建字体缓存 |
| 游戏适配 | [26.3 兼容层](../26.3/src/main/java/com/muoniumplayer/compat) · [Mixin](../26.3/src/main/java/com/muoniumplayer/mixin) · [SkijaHost](../26.3/src/main/java/com/muoniumplayer/render/skija/SkijaHost.java) | 逐组合核实宿主 API。游戏专属功能可以跨版本共用 |
| 一起听 | [客户端规则](../mpparty-common/AGENTS.md) · [只读镜像](../mpserver-core) | 平台网络接入留在宿主，镜像只走单向同步 |
| 加载与原生组件 | [运行期入口](../gradle/player-runtime.gradle) · [嵌入 IRC](../gradle/optional-irc.gradle) · [系统媒体](../muonium-native/README.md) · [原生组件](../native) | 运行期加载仍属于游戏。签名、平台映射、原生库校验独立验收 |

## 统一目标入口

用精确游戏版本和子工程名定位目标，每棵树有独立的 wrapper。尤其是 1.20.1 和 1.21.11 的目录名含空格，1.7.10 对应 client。无需在脚本中另抄目录名。

```powershell
py -B maintenance/minecraft.py 26.3/fabric test --plan
py -B maintenance/minecraft.py 1.20.1/forge build --plan
py -B maintenance/minecraft.py all test --plan
py -B maintenance/minecraft.py all build --plan
```

去掉 --plan 才实际执行。all test 运行现代 Fabric 共享测试和旧版 client 测试。all build 逐树串行调用各加载器的 build，记录每个工程的退出码并在失败时汇总。只调用版本 wrapper，不触发 collectDist 或发布签名。--jdk 只选择启动 JDK。离线缓存齐全才加 --offline。旧版要带 IRC 时按本树规范设置 MUONIUM_IRC_ROOT，现代版另备每个目标对应的库。构建、签发和游戏实测分别验收。

### 保留现有构建目录

主仓已有签名产物时，先用 [stage.py](stage.py) 在仓库外建立一次性回归副本。以下命令从 MC 根目录执行。先按需要设置 JDK、旧版 IRC 根及本机图形测试环境。

```powershell
$tree = py -B maintenance/stage.py $env:TEMP
if ($LASTEXITCODE) { throw '准备构建副本失败' }
Push-Location -LiteralPath $tree
try {
    py -B maintenance/minecraft.py all build
    if ($LASTEXITCODE) { throw '有工程未通过' }
} finally {
    Pop-Location
}
py -B maintenance/verify_matrix.py $tree
if ($LASTEXITCODE) { throw '构建输入、测试记录或产物核对失败' }
```

副本使用 Git 索引中的构建输入和工作区当前字节，排除已删除文件，补充新 Java、测试基线、维护脚本、目标 IRC 库、DX12 库和可用的图标检查脚本。新资源及 Gradle 配置需要先确认已进入索引。每次建立新目录并写入 build-inputs.json，未复制 Git 元数据和已有 run、dist、build 目录。这个清单描述本次输入，不能证明发布签名有效。不要将副本当作新的源码主仓或对外分发。

[verify_matrix.py](verify_matrix.py) 从 MC 根目录运行，读取刚完成的构建副本。逐项核对输入摘要、Java 类版本、桌面类隔离、FFmpeg、加载器元数据、运行入口和内嵌库。现代版比较内嵌 IRC 与本次输入的每个字节，旧版检查独立打包的 ChatClient。只统计 Fabric 和旧版 client 的 JUnit 报告。检查失败时不要沿用旧报告。发行仍按独立签名目录执行验签、隔离登录和客户端实测。

## 按需验证

在根目录运行 `py -B maintenance/workspace.py` 可以只读查看 MC 目录归属、Git 索引中的文件数、关键本地工具是否存在和各工作树状态。输出包含本机路径，只在本地保存。检查不读取账号文件、不递归扫描被忽略的目录，也不执行整理或删除。

| 任务 | 入口 | 缺失时 |
| --- | --- | --- |
| 单树构建与测试 | 对应工程的 gradlew 或 gradlew.bat | 先核对受控 wrapper 和目标 JDK |
| 多树构建、版本号修改 | [构建](../tools/build-all.ps1) 与 [版本号](../tools/bump-version.ps1) 脚本由 MC 根目录批处理调用 | 检查本产品是否完整签出，禁止手改版本常量 |
| 差异、镜像和开源导出 | [差异检查](../tools/diff-shared-java.ps1)，本机私有的 tools/sync-mpserver-core.ps1 和 tools/make-opensource.py | 先恢复所需的私有工具。镜像保持只读，禁止直接复制私仓对外发布 |

在 MC 目录用 Python 3 运行以下只读检查。它们不调用 Gradle、不访问账户、不改写 dist，也不依赖本机 tools。

```powershell
py -B maintenance/targets.py
py -B -m unittest discover -s maintenance -v
```

[targets.py](targets.py) 从[根规范表](../AGENTS.md)获取预期项目，核对目录、settings.gradle 的 include、wrapper、MC 版本、加载器 Java 目标和三个共享源码目录的声明。表中显示开发依赖值，Fabric 同时显示 Loader 和 API，旧版 client 显示 lwjgl3ify。脚本只识别当前工程使用的声明格式。更换 Gradle 写法时同步更新解析和[反例测试](test_targets.py)。实际依赖解析、编译和运行仍须逐目标验证。

在 26.3 目录使用 JDK 25 运行以下命令。第一条适合定位共享边界，第二条覆盖默认 Fabric 测试。

```powershell
.\gradlew.bat :fabric:test --tests '*SharedArchitectureTest' --tests '*SharedLayoutStaticTest' --tests '*DesktopBoundaryTest' --tests '*PlayerPreferencesTest'
.\gradlew.bat :fabric:test
```

| 检查 | 能回答的问题 |
| --- | --- |
| [SharedLayoutStaticTest](../muonium-common/src/test/java/com/muoniumplayer/SharedLayoutStaticTest.java) | 共享根和本树的源码归属是否符合约定 |
| [SharedArchitectureTest](../muonium-common/src/test/java/com/muoniumplayer/SharedArchitectureTest.java) | 是否引入受检反向依赖，历史例外是否已清除。只解析显式依赖 |
| [DesktopBoundaryTest](../muonium-common/src/test/java/com/muoniumplayer/DesktopBoundaryTest.java) | 选定播放算法、窗口、交互和动效能否只用 Java 17 编译，歌词解析能否只额外依赖 Gson |
| [PlayerPreferencesTest](../muonium-common/src/test/java/com/muoniumplayer/core/settings/PlayerPreferencesTest.java) | 临时实例用实际配置和 Gson，在无 MC 运行类路径下能否读取旧数据、写入并重启 |
| [存储测试](../muonium-common/src/test/java/com/muoniumplayer/core/settings/StorageManagerTest.java) · [输出测试](../muonium-common/src/test/java/com/muoniumplayer/core/audio/output/OpenAlPcmSinkTest.java) | 存储模式及音频输出行为是否保持 |

### 共享边界

| 职责 | 对应文件 |
| --- | --- |
| 音源结果和曲目身份 | [ProviderTracks](../muonium-common/src/main/java/com/muoniumplayer/core/ncm/music/search/ProviderTracks.java) · [TrackIds](../muonium-common/src/main/java/com/muoniumplayer/core/music/TrackIds.java) |
| 前台下载与缓存 | [进度票据](../muonium-common/src/main/java/com/muoniumplayer/core/download/AudioDownloadProgress.java) · [文件名](../muonium-common/src/main/java/com/muoniumplayer/core/ncm/music/cache/CacheFileNames.java) |
| 播放时钟与监督 | [时钟与重试](../muonium-common/src/main/java/com/muoniumplayer/playback) · [观察顺序](../muonium-common/src/main/java/com/muoniumplayer/core/ncm/music/PlaybackSupervisor.java) |
| 显示与输入 | [窗口契约](../muonium-common/src/main/java/com/muoniumplayer/host/PlayerWindow.java) · [交互契约](../muonium-common/src/main/java/com/muoniumplayer/host/PlayerControls.java) · [控件样式](../muonium-common/src/main/java/com/muoniumplayer/core/rendering/ui/WidgetStyle.java) |

- 新增纯 Java 逻辑优先放到功能所属包，在空类路径验证可移植性，禁止补游戏桩。
- [1.7.10](../1.7.10-lwjgl3ify/AGENTS.md) 单独检查挂载和覆盖。修改共享配置的包名时检查两份 MuoniumPlayerExtension 及相关路径测试。

## 本地目录的处理原则

| 用途 | 当前处理 |
| --- | --- |
| 版本工程、共享源码、原生库 | 路径不变。移动前先核对 ProjectPaths、CI、Gradle、外仓和本地脚本 |
| 根 tools 和 docs | 先检查 git ls-files。两个根批处理依赖本机脚本，干净检出优先用版本 wrapper |
| dist、交付、历史签名 | 按版本和加载器保留原件。测试不清理 dist，禁止用新包覆盖旧签名对 |
| 日志与实验 | 新记录按目标和任务写到仓库外。归档时保留原路径、字节数及 SHA-256 |
| 工作树、参考、用户数据 | 先用 git worktree list --porcelain 核对登记。不要批量处理隐藏目录、运行实例、账号、恢复目录或只读参考 |

更多要求见[根规范](../AGENTS.md)和[共享层规范](../muonium-common/AGENTS.md)。
