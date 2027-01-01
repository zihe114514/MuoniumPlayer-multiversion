# 26.3 渲染对照测试

这些工具只在隔离目录中编译测试入口，不修改正式模组的首次运行状态，也不打进 JAR。每次启动使用独立的用户目录和存档副本。运行数据默认在仓库根目录的 build/fps263 下。本机使用 Windows x64、JDK 25、Python 3。固定验收机器是 NVIDIA GeForce GTX 1650。

## 保存同一输入

先关闭准备复制的世界。选择可以在固定坐标飞行的 26.3 存档，并在两个版本间保留同一份模板、启动配置、探针代码、驱动和设置。命令从仓库根目录运行。对照版与修改版分别导出和冻结一次，标签和运行名不能覆盖。新环境只在第一次加 --prepare。已有模板时直接省略该参数。

~~~powershell
$env:JAVA_HOME='D:/JDK25'
$env:PYTHONUTF8='1'
Push-Location 26.3
.\gradlew.bat -I bench/export.gradle :fabric:exportBench
Pop-Location
py -B 26.3/bench/run.py baseline --stage --prepare '26.3/fabric/run/saves/New World'
py -B 26.3/bench/solo.py baseline --compile
~~~

完成生产代码切换后再执行下面的命令。原始代码和优化代码都需要可用的同版加载器依赖与字体。

~~~powershell
Push-Location 26.3
.\gradlew.bat -I bench/export.gradle :fabric:exportBench
Pop-Location
py -B 26.3/bench/run.py optimized --stage
py -B 26.3/bench/solo.py optimized --compile
~~~

NeoForge 功能检查可用同一树的 :neoforge:exportNeo 和 run.py 的 --stage --neoforge。正式数值以 Fabric 单一车道比较。无需改本机 Minecraft 选项或关闭教程。启动时只在暂存的 ShortcutGuide 副本里隐藏引导，计时过程中检测教程是否绘制。程序会主动关闭隔离实例中的启动公告。

固定镜头测试只在两边的暂存版 MouseButtonStateMixin 拦截 MouseHandler.turnPlayer(D)V，避免桌面鼠标影响视角。正常游戏包不含这段注入。进入测试后仍逐帧检查相机、模拟状态和窗口尺寸。基线也要重新暂存，不能混用旧探针。

## 运行与复算

~~~powershell
py -B 26.3/bench/series.py first baseline optimized --order abba
py -B 26.3/bench/series.py second baseline optimized --order baab
py -B 26.3/bench/compare.py first second --out build/fps263/reports/full
py -B 26.3/bench/pixels.py first second --out build/fps263/reports/full/gpu
py -B build/fps263/reports/full/audit.py
py -B 26.3/bench/stability.py build/fps263/reports/full
~~~

使用 --cases 可以只跑指定组合。gl、vk 为跟随游戏，gl-dx、vk-dx、gl-vk、vk-vk 分别表示游戏窗口与独立界面后端。bridge 单独覆盖 OpenGL 游戏与同步 DX12 互操作。带 -live 的组合保留集成服务器模拟。默认集合包括 gl-live 和 vk-live，另外四种独立组合要显式指定。solo-gl、solo-dx、solo-vk 是独立投影渲染探针。A 为优化前，B 为优化后。成对测试串行执行，每次启动新进程。每轮都保留原始数据，失败和重跑分开记录。结果目录中的 audit.py 可仅凭标准库读取 raw.zip 核对逐帧数据，无需游戏和 Java。

下列命令在持续模拟的世界中覆盖两个游戏后端和两种独立界面设备。第一段是游戏窗口，第二段是 Windows 界面。仅开启世界歌词时没有独立界面提交，仍按游戏窗口计时。

~~~powershell
py -B 26.3/bench/series.py windows-live baseline optimized --order baab --cases gl-dx-live vk-dx-live gl-vk-live vk-vk-live
~~~

只复查歌词可以用 --cases lyrics-gl lyrics-vk，依次执行纯 3D 歌词和 HUD 加 3D。使用 active-gl 或 active-vk 会先加一段纯 HUD。每段的预热、画质和计时规则与全套一致。BENCH-LOAD 在测量之外记录粒子、实体和可见区块数量，便于检查启动期间形成的负载差异。

每一组样式顺序固定。以下命令将它们与两种游戏窗口和三种 UI 输出方式交叉。每组包含仅 HUD 和叠加世界歌词两种状态。用 compare.py 时把基础轮和样式轮的名字都列在 --out 前面。各轮标签必须相同。

~~~powershell
py -B 26.3/bench/series.py regular baseline optimized --order abba --cases ui-gl ui-vk ui-gl-dx ui-vk-dx ui-gl-vk ui-vk-vk
py -B 26.3/bench/series.py lenses baseline optimized --order abba --cases glass-gl glass-vk glass-gl-dx glass-vk-dx glass-gl-vk glass-vk-vk
~~~

| 组合 | 桌面歌词 | 信息卡 | 灵动岛 | 频谱 |
|---|---|---|---|---|
| pill | 经典 | 封面 | 经典胶囊 0 | 全宽 |
| compact | Blossom | 封面 | 紧凑状态 2 | 双翼 |
| bounce | 经典 | 透明 | 回弹胶囊 7 | 双翼 |
| capsule | Blossom | 封面 | 音乐胶囊 8 | 全宽 |
| liquid | Blossom | 真玻璃 | 液态玻璃 6 | 全宽 |
| crystal | 经典 | 真玻璃 | 音乐胶囊 8 | 双翼 |

额外场景使用确定性生成的封面、每秒 30 组数值频谱输入和常驻轮播。*-hud.csv 记录真实桌面歌词、封面、灵动岛、频谱绘制次数及各透镜成功次数。真玻璃依赖游戏底图，启动参数不能证明实际走过独立设备。host_frames 为跟随游戏，independent_frames 为独立绘制，live_frames 为游戏线程在 DX12 上绘制后交接给窗口线程，fallback_frames 表示交回游戏合成。独立线程实际呈现间隔见 *-overlay.csv。暂停或无界面时该线程可能没有提交。状态切换、程序异常或样式未命中必须重跑。

像素对比工具 pixels.py 需要 NumPy。它会逐通道计算预乘 BGRA 回读的绝对误差，保留各后端、各采样时刻的不同原始结果。纯帧时间分析只需要标准库。

## 场景和计时

- 游戏固定视点在 (34.346, 85.62, -356.817)，水平 30°，俯仰 8°。关闭垂直同步，Minecraft 帧率选项为 260，界面独立输出无限制。HUD 重绘仍为原有的 60 Hz。固定场景使用服务器冻结，另外两组正常运行。保留原版界面。每个场景预热 12 秒，然后以游戏窗口完成呈现的时间戳采满至少 30 秒。
- HUD 包含歌曲卡片和经典逐字歌词。世界歌词使用绘光、拖尾、发光、四个手动渐变色、翻译和固定种子。所有场景都推进相同的合成时钟和自编字符序列，不启动音乐下载或解码。无模组界面对应两个开关都关闭。
- 独立探针只跑相同的三行投影网格和真实字形纹理，1280×720、51 个字形，预热 8 秒。两行倾斜、一行正面，每 6 秒循环一次。逐帧获取缓冲、绘制、提交、呈现。四个固定时刻的回读在计时之前完成。这里使用生产中的 DxLyrics，游戏原生 OpenGL 和 Vulkan 世界路径另在客户端测量。
- 游戏列来自交换或呈现完成后的真实间隔。独立界面线程单独统计。P50、P95、P99 按所有原始间隔升序取向上取整的序位，单位毫秒。平均 FPS 用帧数除以实际时长。30 秒后只完成跨过终点的最后一帧。计数数组不足会失败，不缩短窗口。没有慢帧过滤。显示器刷新率由显示硬件决定。
- --screen、--profile、--export-renderer、--disable-sections 只用于诊断。正式运行期间不调整窗口、打开菜单、最小化、编译或启动另一个 GPU 测试。探针在分辨率、世界状态、视角或渲染方式变化时拒绝该轮。

## 检查游戏帧率稳定性

stability.py 读取同目录的 runs.csv 和 raw.zip。每个游戏场景按连续六段各 5 秒计算完成帧数，比较同一时间段的 FPS。同时保留前后平均 FPS、P95 和 P99 帧时间。只有 FPS 上升且两个慢帧分位都下降，fps_and_tails 才记为 1。分段结果有时间相关性，不能当作六轮独立重复实验。独立投影探针不参与游戏稳定性统计。

压力测试命令仅用于检查资源与生命周期。section_stress.py 根据指定的暂存标签建立 stress- 前缀的副本，配合 run.py 的 --live --scenes none --warm 4300 --ms 24000 --export-renderer 进行 16 次视点移动与切片命中核对。handoff_stress.py 建立 toggle- 前缀的副本，使用 --host opengl --output vulkan --scenes none,hud --warm 5800 --ms 10000 反复开关 HUD 100 次。


## 基线、前次交付和本次候选同时复测

三个目录必须用同一份 run.py、SceneProbe、HudProbe 和固定探针生成。triad.py 先核验冻结目录的哈希和运行器。按每种后端 A、B、C、C、B、A 各启动六次独立进程，A 是原始基线，B 是上一个交付，C 是新候选。各版本的两次启动在时间上对称，减少单向温度漂移的影响。传入 --gradle-home 后对照其中 daemon 日志的 busy 与 idle 记录，采样时段重叠的整次启动标记无效并保留记录。它只覆盖有对应日志的 Gradle 任务。失败后原命令加 --resume 可续跑，计划或二进制变化时必须换名称。

~~~powershell
py -B 26.3/bench/triad.py core initial previous current --cases gl gl-vk vk-vk vk gl-dx vk-dx --order abccba --gradle-home $env:GRADLE_USER_HOME
py -B 26.3/bench/triad.py fixed initial previous current --cases solo-gl solo-dx solo-vk --order cbaabc --gradle-home $env:GRADLE_USER_HOME
foreach ($side in 'base','prev') {
    $out = "build/fps263/reports/check/$side"
    py -B 26.3/bench/compare.py "core-$side" "fixed-$side" --out $out
    py -B "$out/audit.py"
    py -B 26.3/bench/stability.py $out
}
py -B 26.3/bench/trends.py build/fps263/reports/check build/fps263/reports/check/base build/fps263/reports/check/prev
~~~

两份两两比较中分别取 A、C 和 B、C，原始进程编号和 UTC 时间均可回查，两份报告的候选样本相同。trends.py 生成 three-builds.csv 和 game-fps.csv，按各场景两次 30 秒的中位数比较，汇总时每个后端将四场景全部游戏帧数除以这些样本的总时长。repeat_wins 要求至少两轮且每次游戏 FPS 都更高，repeat_joint 要求每次的 P95 和 P99 也同时降低。独立合成计数和固定 3D 探针均不计入游戏总帧数。
