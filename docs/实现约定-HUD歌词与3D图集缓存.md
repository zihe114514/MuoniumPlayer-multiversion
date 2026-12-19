# 实现约定：HUD 歌词与 3D 图集缓存

核对日期：2026-12-13。适用七树挂载的 `muonium-common`。HUD 缓存使用布局单位，3D 图集保存烘焙像素。下文按日期保留历史验证数据。

## HUD 桌面歌词

- `CloudMusic.initLyrics` 在 `lyrics` 锁下替换同一个列表的内容，更新 `lyricsTrackKey`、`haveNoWords` 并推进 `lyricsRevision`。同一首歌换源也可能是新时间轴。发布后的行时序/词表变更需要随时间轴重新发布，不能仅靠列表引用判断。
- `BlossomLyricStyle.render` 在同一把锁下消费。每个样式实例只持有一份 `BlossomLayout`；曲目键、歌词修订、行数任一改变均废弃旧布局、上浮状态和弹簧锚点。字体对象或 `CFontRenderer.metricsRevision()`、盒高、折行宽、行槽高、字高改变则重排，保持当前曲目的上浮状态。移动盒子只改屏幕落点。布局不创建原生字体、画布或 GL 资源；只借用当前渲染器，重排时替换旧 Java 数据。
- 活动行仍是第一条 `positionMs < timestamp + max(0, duration)` 的行，否则最后一行。重叠句的结束时间不一定单调，二分的对象是结束时间的前缀最大值，不是原始结束时间。单行模式仅排当前行；多行首次排全曲，之后只重测有非空词宽为零的行，行高变了从最早变化处重算后缀并重定向弹簧。物理行宽按词宽累加；对齐和缩放锚点仍读取 `DesktopLyricSetting`。
- 位置和缩放弹簧分别跟踪是否仍需推进。排队中的目标也算未到达，不能只推进屏幕内的行。大跳或重播种用 `SpringAnimation.snapTo` 丢弃旧延迟，同时重置缩放活动集。常规换行只改前后两个缩放目标，按 `BitSet` 推进所有仍在运动的缩放弹簧，包括旧行。位置动画需要保留整组延迟。字体分档选择不再逐帧构造数组。
- 经典样式 `MusicLyricsWidget.renderAllLyrics` 复用下标前重新核对对象身份。普通原文与译文共用 `renderWrapped`，每个物理行只量宽一次，对齐和防裁剪使用同一宽度。KTV 保持逐词 `lineAdvance` 口径。对唱的单行模式仍显示整组。
- `LayoutCache` 归经典歌词组件持有，按访问顺序保留最多 64 个逻辑行。在歌词锁内，每帧核对歌词修订、取整后的内容宽度、主副字体对象和度量版本、行距、副行与音译开关。条件改变时整份替换，命中时直接用 `LyricLine` 查找。缓存借用字体，只负责 Java 排版数据。对唱组超过视口高度时，紧凑布局复用原文和逐字排版。组长度不变时复用工作数组，超过 64 行只临时分配。

## 3D 字形图集

- 世界文字帧从首个可见行开始取一次相机亮度。配色由 `WorldLyricsSettings` 在渲染线程捕获，自动色板随 `CoverGradientColors.version()` 刷新，手动色板逐项比较四个 RGB。已发布数组只读，渐变表与商籁录制按数组身份校验，编辑时不复用旧色。完整商籁画布另走独立入口。
- `WorldLyricsState.switchLine` 在换句时接续来源句，预热下一句只备图集。逐字时间、关键词、绘光飞行和词块按非空白字符从零计数。心象按物理行切分时间轴，每块计算一次姿态，块内横向步进从零开始。缺少逐字轴时仍推进字符下标。回归见 `CadenzaMotionTest`、`WorldLyricsHuiguangHandoffTest` 和 `WorldLyricsPerformanceRegressionTest`。

- `WorldLyricsRenderer.renderSnapshot` → `LyricGlyphAtlas.prewarmBloomFields`（Ultra）→ `prewarmUpcomingCells`。两阶段共用一个空闲帧名额；本帧已烘墨格、晕格或装饰格时不叠加。卷积字段按精确扩散值区分，晕格按原强度/扩散档位量化。Ultra 不带墨色，Standard/High 带墨色。轮廓、白色遮罩、墨、晕四种键用独立记录类型隔离。
- `Upcoming` 仅保留当前下一句按首次出现去重的字符，跳过空白和代理码元；字段与格子各有前进游标。命中、失败和被淘汰的前缀都不让游标倒退。换文本重建，换扩散值重置字段进度，格子参数改变重置对应进度。预热不保证常驻；按需绘制仍可重试。不能为凑齐长句逐帧从头扫描有容量限制的 LRU。
- `GlyphCell.page` 是树侧页句柄。归属页记录最后使用序号，只在图集锁内更新。真实时钟用于烘焙预算和逐页淘汰防抖。上传成功后才提交页位置。淘汰的页留到下一次 `beginFrame()` 交还创建它的宿主，避免提前删除延迟几何仍在用的纹理。
- 字体切换或回退链热接入调用 `onFontChanged()`。立即清空度量、卷积字段、预热计划和派生字体，推进字体代数。旧格保留原键。正常命中和预热只看当前代。预算耗尽时，墨、晕、描边和色散遮罩才按完整参数查上一代。借来的格子不写回新代，下一帧仍可重新烘焙。首次出现且无旧格的字、上传失败和超大格不在此保证内。
- 新旧页合计最多 8 个可查找页。旧页只读，满页先腾出最久未用的旧页，新代页仍受 1 秒逐出防抖。整帧未借用则下一帧回收，持续借用也在换代后的第 32 次 `beginFrame()` 回收。再次换代不保留更早的页。切换宿主或画质档触发整批失效，`invalidateAll()` 不允许借用，删除仍遵守帧边界。这里计的是 3D 渲染帧，不保证停绘时按墙钟释放。

### 2026-12-20 逐字预热、CPU 辉光和最终提交

- 心象预热按与上屏相同的下一行起点、逐字时刻和物理行分块取色。绘光使用同一个关键字匹配器，区分原色、未唱暗色和飞行亮色。渐变优先，黑色有效。点亮时刻不早于入场窗口结束时，跳过不可能显示的飞行亮晕。渐变保持原有光强运算顺序。仅预热主行，超过 512 个 UTF-16 单元的动效行仍由正式绘制处理。切换行对象、词数、行末时刻、颜色配置或档位时重建相应计划。预热永远只是提示，未命中按实际显示参数查图集。
- 图集锁内用 512 个墨格和 1024 个晕格引用做直接索引。比较同一代的完整量化条件，冲突查原表。页逐出、换字体和整体失效时清空索引。引用不拥有纹理，命中仍更新页的使用顺序。已开启 GL 分组并且队列仅含一个小字形时可在同一预算内合成第二种色调。
- 逐字和整行 CPU 光晕、墨格和拖尾共用 LyricBitmap。渲染线程只在 Bitmap 和 Pixmap 有效期间读取 N32，无法借用内存时回到复制路径。只传独占 float 数组给原有 Muonium-LyricGlow 工作线程。TextGlow 的双线性采样按调用缓存相邻两行，模糊只跳过半径之外的全零列，灰色光晕复用单通道强度。局部坐标抖动表按需发布，只含数字，最多 576 KiB，随类释放。
- HuiguangTrailCanvas 每笔一次提交开放折线，保留 21 个采样点、四层圆头圆接、渐变与 2× 超采样。渲染线程复用 PathBuilder 和 Paint，关闭时一并释放。CPU 稀疏读回只转换保守笔迹范围，画布外保持透明。外部或过期 Picture 回放读整图。
- 在调用 LyricSegmentBatch 的最终采集路径，按原始完整段划分最多 64 个四边形的窗口，单独的超长段直接保序。按实际 MVP 投影并逐个检查能否合并同页同混合的四边形。不得跨越重叠区域或投影异常的四边形，保留两像素安全距离。临时数组由该渲染器复用，不持有纹理。普通世界几何的提交方式不变。
- 回归见 LyricGlyphAtlasBloomFieldTest、LyricSegmentBatchTest、HuiguangTrailCanvasTest、HuiguangMotionTest、TextGlowBloomGoldenTest 和 26.3 的 SkijaTrailGpuTest。GPU 测试使用真实 OpenGL 设备。离屏基准与 Minecraft 游戏帧率分开记录。

- 心象和绘光的逐字 Ultra 光晕在支持共享、直接纹理访问和区域复制的 Windows OpenGL 宿主上可用独立线程。窗口线程录制封口的字形 Picture，Muonium-LyricGL 持有私有 WGL 绘制表面、上下文和 Skija 资源，一次处理一个字的最多三种色调。工作线程确认栅栏完成后，窗口线程仅复制已就绪的直通 RGBA8 图像。正式纹理始终归宿主，校验结果随图集页、上下文代数和纹理名失效。取消时未取走的图像归工作线程释放，已取走的由窗口线程释放。复制计入耗时预算，只有真正成功的复制才退还同步烘焙名额。
- 切词、换色、字体失效和切歌取消旧请求。关闭特效或更换上下文停止后台工作，快速重开不等待旧线程。后台不可用或设置 `-Dmuonium.lyrics3d.asyncGlow=false` 时沿用原有路径。控制项不影响常规 GL、Vulkan 或 DX12 的宿主选择。26.3 的专测需同时开启 `muonium.test.gpuTrails` 和 `muonium.test.gpuGlyphWorker`。

## 验证口径

- 共享回归：`BlossomLayoutTest`、`SpringAnimationPerformanceTest`、`DesktopLyricAlignTest`、`DesktopLyricsViewportStaticTest`、`LyricGlyphAtlasTest`、`LyricGlyphAtlasLifecycleTest`、`LyricGlyphAtlasBloomFieldTest`。`@RequiresSkijaNative` 要在测试 JVM 显式设置 `muonium.ci.skipSkijaNative=false`；普通测试报告里跳过不算通过。
- 26.3 Fabric / JDK 25 / Windows Skija 0.143.17：对照改动前 `603ee3fd`，同一冻结时间轴的 36 组 Blossom（逐字/普通、三种对齐、1/3/5 行、225/450 宽）与 48 组经典歌词（逐字/普通、三种对齐、单行/多行、独唱/对唱、225/450 宽）离屏像素逐组相同。经典路径从 `renderAllLyrics` 进入；Blossom 从 `render` 进入，关闭背景模糊、底色与节拍边框。未覆盖游戏窗口、动态背景和全套交互。
- 图集热命中微测：24 个拉丁字符，墨格和 Ultra 晕格各一次为一对，预热 100 万对后测 9 轮、每轮 50 万对；中位数约 140.3 → 41.3 ns/对，线程分配 168 → 0 B/对，坐标校验和相同。只代表此 JVM 上热查找，不代表冷烘焙、上传、帧率。长句超容量与上传失败跨句污染测试在旧实现上均失败、在新实现上通过。
- Blossom 多行稳定布局在 500 行/600 帧回归中不再逐帧读取全曲。另用 450×120 卡片、3 行、关闭模糊和节拍描边、100/500 行普通歌词做 CPU 栅格整帧对照，未观察到稳定提速；JFR 样本主要在 Skija 原生圆角与文字绘制。不把局部节省折算为游戏 FPS。
- 26.3 Fabric 隐藏 SDL/OpenGL 探针：`SkijaTrailGpuTest` 与 `SonnetGpuProbeTest` 开启 GPU 及玻璃检查后执行通过 10 项，两个耗时基准未启用。该结果不覆盖其他组合、光影包或实际客户端。

### 2026-12-12 验收记录

各工程分别执行 `gradlew.bat :fabric:test :fabric:build :neoforge:build --offline --console=plain --continue`，仅 1.20.1 改用 `:forge:build`。不调用 `collectDist`，避免替换现有 `dist` 包。各树两个加载器的构建均成功，逐包检查新布局与图集类各一份、废弃的三个内部类无残留，字节码主版本符合目标。

| MC | Fabric 通过 / 跳过 | 另一构建目标 | class 主版本 |
| --- | ---: | --- | ---: |
| 1.20.1 | 3431 / 241 | Forge | 61 |
| 1.21.1 | 3443 / 241 | NeoForge | 65 |
| 1.21.10 | 3438 / 241 | NeoForge | 65 |
| 1.21.11 | 3446 / 241 | NeoForge | 65 |
| 26.1.2 | 3447 / 241 | NeoForge | 69 |
| 26.2 | 3447 / 241 | NeoForge | 69 |
| 26.3 | 3455 / 275 | NeoForge | 69 |

常规测试按树累计 24,107 通过、1,721 条件跳过、0 失败/错误。另在 26.3 Fabric 打开原生门禁：Gradle 定向 63 项通过；复用该树实际测试运行时 classpath，JUnit Launcher 跑 `core.lyrics3d` 与 `core.widget.impl` 两包 346 项通过、4 项跳过，GPU 另跑见上。各轮有重叠，不重复计数。未启动完整游戏，不代表七树实机画面或性能结论。

## 2026-12-12 续：逐字几何与行级辉光（基线 `2cb9445a`）

本节覆盖上文中与逐字几何、行级辉光有关的部分，仍仅改共享根和共享测试。算法测试和宿主像素核对必须分开：同输入 `TextGlow` 应逐像素相同，但 **RowGlowSprite 交给宿主的像素有意修正**，不能宣称整个 3D 画面和旧版一致。

### 桌面歌词

- `LyricWordRun` 只持有码点片段和前缀步进，不持有字体、原生资源或前缀字符串。不能把单字符宽度相加替代前缀量宽：字距调整会影响填涂。Blossom 只在首、尾词需要拉丁字母强调时创建，归属当前 `BlossomLayout.Row`，与旧布局一起失效；膨胀系数为零时仍逐字绘制，只跳过恒等矩阵。
- `KaraokeLayoutBuilder.Segment` 保留原词宽度、片段在原词中的前缀宽度和码点偏移。经典模式与逐字回退共用物理行左缘、前沿、时间轴，逐字切片只在发光填涂或逐字回退时懒建。2026-12-13 起缓存条件统一保存在上文的 `LayoutCache` 中。
- `KaraokeTextCompositor` 使用局部 `saveLayer`，没有自持 FBO，不再传从未读取的旧超采样与清屏颜色参数。羽化回退仍按实际屏幕缩放算条数。`DST_IN` 用完恢复共享画笔的 shader 与混合模式，绘制失败不把遮罩状态带到下一次绘制。

### 辉光数学与上传契约

- `TextGlow`：共享亮部提取，8 位覆盖度精确命中时查表，否则按原公式计算。高斯跳过严格全零的首尾行；复用水平暂存时，纵向不得采到上一层的旧行，贴边时保留 clamp 延拓。像素中心和帐篷采样表保留两种不同的浮点乘除顺序、偏移与边缘权重。历史核的重复采样可共用结果，不得把权重合并后重排加法。逐字卷积的末级暂存成为宽晕场；行级帐篷直接累加到目标级，最终放大复用底层缓冲，不增加跨帧大数组。
- `WorldLyricsRenderer.updateBackdropPrefix` 每帧按可见性和间隙复查，不变时复用句身字符串；右缘仍重算，使用 `PixelWidthOf.charWidth`。`RowGlowSprite` 仅有进程内缓存，文本和掩码用不同值类型键，8 项 / 16 MiB 限制和掩码命中完整比较不变。字体代数或基准对象更换会在下一次文字烘焙前关闭旧缓存并重建。
- `RowGlowSprite.bake` 文字入口：50 像素字号相对世界字号为 5×，不是 2×。先用 `CFontRenderer.lineBox()` 取实际行盒（`fontHeight` 为其两倍），按光栅域对称留白，抵消 `drawGlyphsOn` 的 y−2。实际像素按 2×2 alpha 加权解析，交给宿主 `width() × height()` 个连续、直通 alpha 的 ABGR int；设计文字宽与边距按 5× 从光栅域换算。旧算法直接交出整幅 ARGB 却按半宽半高依次读取，既会错行又会交换红蓝。**上传宽度保持原算法，高度因去除重复行盒减小**。`bakeFromMask` 保留原分辨率 ARGB 结果及其原有尺寸元数据，不是宿主上传入口。
- 释放：七树 `SkijaHost.shutdown()` 与 `WorldLyricsBridge` 禁用/无歌词分支经 `WorldLyricsRenderer.releaseResources()` 调 `RowGlowSprite.close()`；GUI 心跳 `releaseIdleResources()` 在连续 3 秒未使用之后也回收。渲染线程关闭 Canvas、Bitmap、派生字体并清 LRU；借用的 `FontManager.pf25bold` 和宿主已上传纹理不归它管。没有新增生命周期事件。

### 声明与实测依据

取七树各加载器 `main.compileClasspath`，对照各自 `WorldBillboard.drawGlowBackdrop` 与真实依赖字节码。未改任何 MC、GL、Skija 外部接口或宿主源码。Fabric 1.20.1 至 26.2 Loader 0.19.3，26.3 Loader 0.19.5；以下版本依次为 Fabric API 和另一加载器的开发依赖。14 侧 Skija 0.143.17 与 types 0.2.0 解析文件一致。

| MC | Fabric API / 另一侧 | 像素写入证据（同树两侧分别核实） |
| --- | --- | --- |
| 1.20.1 | 0.92.11+1.20.1 / Forge 47.4.0 | `NativeImage.setPixelRGBA(int,int,int):void` 直接 `memPutInt` |
| 1.21.1 | 0.116.15+1.21.1 / NeoForge 21.1.249 | `setPixelRGBA` 同签名，直接写整数 |
| 1.21.10 | 0.138.4+1.21.10 / NeoForge 21.10.64 | `NativeImage.setPixelABGR(int,int,int):void` 直接写整数 |
| 1.21.11 | 0.141.6+1.21.11 / NeoForge 21.11.45 | `setPixelABGR` 同签名，直接写整数 |
| 26.1.2 | 0.155.3+26.1.2 / NeoForge 26.1.2.126 | `TrailTexture.uploadSub`，`getPointer()` 目标，RGBA 小端整数，连续上传 `w*h` |
| 26.2 | 0.158.0+26.2 / NeoForge 26.2.0.72 | `uploadSub`，`getPixelBytes():ByteBuffer`，RGBA 小端整数，连续上传 `w*h` |
| 26.3 | 0.161.0+26.3 / NeoForge 26.3.0.16-beta | `uploadSub`，`getPixelBytes():ByteBuffer`，RGBA 小端整数，连续上传 `w*h` |

- 26.3 Fabric / JDK 25，Windows。离屏 HUD 84 组基础帧 + 264 组不同时点（普通合成、强制逐字回退、Blossom 各 88 组，覆盖超宽原词、emoji、字母强调、宽度与对齐），逐组像素摘要匹配。逐字/行级算法 255 组、2,555,775 个像素逐个一致；与上传修复分开测试。`NativeImage` 读回：五段字符串 × 三种扩散 × 两种颜色，走 `WorldBillboard.writeCanvasPixels` 并用 `getPixel` 复核，旧版 30 组色相反向，新版 30 组通过，还检查了行跨度和容量外哨兵。仅验证 CPU 图像写入，不等于完整游戏采样。
- 微测限制：`TextGlow` 合成掩码，先预热 26 轮再测 61 轮，取单轮中位数。相同 154×189 逐字 Ultra（末组复测）3.433 → 2.215 ms，548,936 → 428,688 B；511×97 行级 4.306 → 2.425 ms；1024×192 行级 17.685 → 9.305 ms，3,670,448 → 2,679,608 B。实际文字行另测“在微光中听见远方的歌声”，强度 .7、扩散 1.3，旧版缓存像素数组 337,440 B，新版 47,880 B（仅一条的 int 数据，不含临时图和纹理；上传从 285×74 改为 285×42）。
- HUD 450×120，冻结时钟，逐字英文长词，关闭 Blossom 面板、模糊和描边。三个前后 JVM 对照各预热 9 批、采样 15 批；经典无发光 3,496 → 1,184 B/帧、经典发光 3,416 → 1,104 B/帧、Blossom 首尾词强调 6,176 → 3,440 B/帧。线程分配包含夹具，三次一致，整帧耗时有波动。以上不折算为游戏 FPS。

### 2026-12-12 深度优化最终验收修正

在补入 `RowGlowSprite` 空闲资源回收后，1.21.1 的第一次共享 Gradle 轮次因测试编译读到旧的已编译主类而失败，已用 `--max-workers=2` 重跑 Fabric 测试和双加载器构建，1.21.1 通过。26.3 第一次全量轮次是 Gradle daemon 在测试开始后异常消失，没有用例失败报告；用 `--no-daemon --max-workers=2` 重跑，26.3 通过，首次 daemon 退出原因未确认。1.21.10 与 1.21.11 另用 `--rerun-tasks` 重新运行。最终统计来自七树各自的 JUnit XML。

最终七树 Fabric `:test` 与双加载器 `build`：

| MC | tests / failures / errors / skipped | passed | 构建 |
| --- | ---: | ---: | --- |
| 1.20.1 | 3682 / 0 / 0 / 243 | 3439 | Fabric + Forge |
| 1.21.1 | 3694 / 0 / 0 / 243 | 3451 | Fabric + NeoForge |
| 1.21.10 | 3689 / 0 / 0 / 243 | 3446 | Fabric + NeoForge |
| 1.21.11 | 3697 / 0 / 0 / 243 | 3454 | Fabric + NeoForge |
| 26.1.2 | 3698 / 0 / 0 / 243 | 3455 | Fabric + NeoForge |
| 26.2 | 3698 / 0 / 0 / 243 | 3455 | Fabric + NeoForge |
| 26.3 | 3740 / 0 / 0 / 277 | 3463 | Fabric + NeoForge |

合计 **25,898 tests / 0 failures / 0 errors / 1,735 skipped / 24,163 passed**。26.3 实际测试运行时额外专项：字体/上传/辉光 28 项通过，GPU/玻璃 10 项通过、2 项可选跳过，歌词与 HUD 包 354 项通过、4 项跳过。14 个当前构建目标包均检查了新增类存在、旧删除类不残留与 Java class 主版本；最终游戏客户端仍未启动，不能把这些结果写成完整实机视觉或 FPS 验收。

## 2026-12-13 共享渲染复核

基线为 `68b30858`。本节覆盖其后的共享代码，上一节“未启动客户端”只适用于当日那轮。角落黑块的旧版复现、世界收批与视口交接证据见 [3D 歌词 GPU 拖尾](实现约定-3D歌词GPU拖尾.md) 第八节。

### 构建与行为

各树独立执行 `gradlew.bat :fabric:test :fabric:build :neoforge:build --offline --console=plain --max-workers=2 --no-daemon --continue`，1.20.1 使用 `:forge:build`。表中为取消默认限帧和修正图集换代后重新运行的结果。JUnit XML 按版本分别统计，重复挂载的共享测试按运行次数计。

| MC | 通过 | 跳过 | 失败 / 错误 | 目标包 |
| --- | ---: | ---: | ---: | --- |
| 1.20.1 | 3449 | 246 | 0 / 0 | Fabric + Forge |
| 1.21.1 | 3463 | 246 | 0 / 0 | Fabric + NeoForge |
| 1.21.10 | 3458 | 246 | 0 / 0 | Fabric + NeoForge |
| 1.21.11 | 3466 | 246 | 0 / 0 | Fabric + NeoForge |
| 26.1.2 | 3465 | 246 | 0 / 0 | Fabric + NeoForge |
| 26.2 | 3465 | 246 | 0 / 0 | Fabric + NeoForge |
| 26.3 | 3473 | 280 | 0 / 0 | Fabric + NeoForge |

总计 25,995 次，24,239 通过、1,756 跳过。14 个 2.7.5 主包各有一份 `WorldLyricsRenderer$TrailSlot` 和 `MusicLyricsWidget$LayoutCache`，这两个类的主版本分别符合 Java 17、21、25 的目标。没有旧 `LyricLayoutKey` 和 `probe/`。另核对了包内的动画时钟判定和上一代字形借用方法。26.3 Fabric 测试运行时另开 Skija 原生与 GPU 测试，歌词、组件和 GPU 拖尾专项 376 通过、3 跳过。默认与显式 60 FPS 两组各 31 通过，和上表重叠，不累加。实机数据见[本轮性能报告](审查报告-HUD与3D歌词性能-2026-12-13.md)。

### HUD 离屏对照

Windows、JDK 25、26.3 Fabric 测试运行时、Skija 光栅画布。经典、强制回退、Blossom 分别 352、352、88 帧，逐帧摘要与基线一致。450×120 布局，逐字长词和 32 行带译文场景，关闭 Blossom 模糊、踩点描边和面板底色。两个版本按旧新新旧顺序跑两轮，旧版只替换两个 HUD 样式类，源文件按 Git 对象校验。每个独立 JVM 预热 9 批、测 15 批。下表为四次 JVM 中位数的中位数，分配包含夹具。

| 场景 | 每帧线程分配 B，旧 → 新 | 每帧中位数 ms，旧 → 新 |
| --- | ---: | ---: |
| 经典单行 | 1184 → 1096 | 1.046 → 1.028 |
| 经典单行发光 | 1104 → 1016 | 5.021 → 4.793 |
| Blossom 单行强调 | 3440 → 3400 | 0.636 → 0.605 |
| 经典多行译文 | 1808 → 1272 | 6.348 → 6.190 |

四组的耗时范围都重叠，另一次单独前后对照还出现过反向波动。能稳定复现的是分配量减少。离屏时间不能换算成玩家帧率，也不覆盖真实音频、整合包或光影。

### 字体热加载闪烁的复现与回归

1.21.10 Fabric 开发存档首次加载时，`FontAssetDownload` 在第 1041 帧附近完成两档韩文回退字体接入，随后第 1043 帧的高亮像素从 1033 降到 183，又恢复至 752。当时没有 GL 错误。调用链是 `applyFullFontAssets → applyKoreanFallback → LyricGlyphAtlas.onFontChanged`。原实现直接清空所有格子，世界渲染器对预算内来不及补齐的字返回空值，树侧 `drawSmoothGlyph` 在图集仍可用时跳过该字。该场景在只触发图集换代时也能复现。

在 1.21.10 Fabric、无 Sodium、1280×720、现代绘光、Ultra 逐字晕、七行定时中文的开发存档副本里，用测试时钟让每个播放位置停留 6 帧，每次前进 50 ms。第 201、725、1043、1211 帧前直接调用 `onFontChanged()`。窗口交换前抓取连续三帧，取画面自上而下第 80–431 行，排除左上歌曲卡及准星。画面统计量为每个像素 `max(0,min(R,G,B)-193)` 的总和，下降率用中间帧相对两侧较小值计算。前后两次的锚点由游戏生成，不对两次运行的绝对亮度作比较。

- 旧实现四次分别下降 43.97%、38.36%、40.02%、34.77%。第 201 帧原图从“风吹过安静的田野”变成“风”，随后补出“吹”。修复后同一组四个位置均无此下降，截图中句子连续。
- 26.3/JDK 25 另跑真实 Skija 图集与页生命周期专项，13 项通过。验证新键独立、预算不足才借用、异色或异字不借用、旧页有界回收、压满 8 页后的淘汰和宿主切换。热点微测为 24 个拉丁字母的墨格与 Ultra 晕格各查找一次，预热 8 轮、测 15 轮，每轮 50 万对。以 `68b30858` 的图集类为基线，按旧新新旧顺序独立启动 JVM。两次旧版中位数 37.28、37.77 ns/对，新版 37.33、37.12 ns/对，线程分配均为 0 B，坐标校验相同。这不含冷启动、换代、纹理上传和 GPU 绘制。
- 以上覆盖字体变化导致的短时缺字。没有解释用户整合包中所有可能的闪烁，也没有把 `Unknown buffer name` 归因给字体变更。

## 2026-12-14 增量更新与停绘回收

- 共享 HUD 的歌曲卡与灵动岛从 CloudMusic.adjacentLyric 读取同一份发布结果中的相邻行。灵动岛只缓存上一条格式化结果，比较歌词修订、行对象、词序号和词内 UTF-16 分界。歌词内容在发布后按只读处理。逐词时钟、单字起亮、颜色与属性发布规则不变。主画布、弹簧、遮罩、滚动和封面转场继续逐帧推进。
- 3D 文字沿用 WorldLyricsRenderer.render → LyricGlyphAtlas.beginFrame。每次帧头重置闲置计时。七树 SkijaHost 的 GUI 心跳经 WorldLyricsRenderer.releaseIdleResources 传入单调时间，第一次观察开始计时，连续 30 秒没有新的世界歌词帧才撤下全部页和缓存，并在锁外交给创建页的 Host.deletePage。已退休页也一并排空。若恢复世界帧，先按原规则处理退休页。没有 GUI 心跳时不承诺按墙钟释放。
- 30 秒为本轮选定的折中，避免短时切屏反复冷烘焙。长时间关闭再恢复需重新烘焙，首帧仍受原有预算限制。生命周期测试见 LyricGlyphAtlasLifecycleTest，文字增量测试见 IslandTextTest。宿主回收调用次数不能换算成驱动实测显存。

## 2026-12-15 歌曲卡文字与 3D 主行几何

- MusicInfoWidget 持有一份 MusicCardText。已播时间与总时长分别缓存最后一组分秒，回拖、直播计时和时长修正按当前显示值刷新。准备提示按歌手文字复用。副行的等待时间、模式与动画时长仅在模式或时长变化时写入同一个 ScrollText。时钟读数、像素宽度、滚动偏移、进度、滤镜、透明度、混音接缝继续由每帧绘制决定。没有新增贴图、离屏画布和字体所有权。
- WorldLyricsRenderer 仅在现代字体且图集可用时提供 cachedTextMetrics。WorldLyricsState 的每个 SpawnedLine 自有一份 TextMetrics，只有使用该实例时才惰性构造 LineGeometry。保存主行整行宽、字符步进、入场时刻和确定性种子。整行宽仍取 widthOf，不以字符累加替代。空白字符占布局下标，逐字时间按非空白字符推进，短时间轴取末项。字体代数或宿主变化时连同旧度量一起替换。无稳定度量的路径直接量宽，翻译、姿态、飞行、颜色与淡出逐帧求值。
- 句内字符宽度按高八位、中四位、低四位寻址，实际访问时才分配 16 个 float 的组。句身发布后文本与时间轴只读。所有新增数据随组件或句身回收，不另设全局缓存。回归见 MusicCardTextTest 与 WorldLineGeometryTest，测量见[本轮报告](审查报告-歌曲卡分层与3D字形几何-20261215.md)。


## 2026-12-18　26.2 与 26.3 的 GPU 辉光

- 只在宿主声明可用且当前线程持有渲染上下文时启用。GpuTextGlow 在 Skia Ganesh 上使用 N32 预乘覆盖图，Ultra 与行级辉光的提亮、卷积、上采样仍使用 F16。录完最后一次依赖绘制后关闭中间快照，由 Skia 决定实际复用时机。行级通过 2 倍域绘制、历史帐篷核、指数色调映射和线性缩小输出。Ultra 逐字使用 4 倍域、三级降采样和独立核心。CPU 与 GPU 共用布局、色调、扩散、增益参数。Skia 模糊核、字形抗锯齿、抖动与透明边缘舍入可能产生差异，不能按字节等价推断。
- GPU 绘制只发生在缺字、换行内容或相应缓存键变化时。GPU 可用时跳过 CPU 无色卷积场预热，仍在原有预算下预热最终字格。页面只在写入成功后提交占位。CPU 端镜像只跟踪 CPU 上传的区域，不能再用整页上传覆盖 GPU 格。字体变更、页淘汰或资源重建须按原有代际逻辑失效。
- GL 目标按 viewport 原点修正 texelFetch，避免非零页偏移影响单格。Vulkan 使用窗口持有的临时纹理，MC copyTextureToTexture 的区域参数依次为 mip、目标 x/y、源 x/y、宽高。连续同槽写入先提交前次采样与复制。字形用双槽，长行单独复用，长时间无绘制或关窗回收。正式链路没有 CPU 回读。
- 缺失 GPU 支持、禁用或绘制异常时保留原始烘焙和上传。可在游戏 JVM 传 -Dmuonium.lyrics3d.gpuGlow=false 单独关掉 GPU 辉光；原 gpuTrails=false 也会关闭依赖该互操作路径的 GPU 任务。不声明 GPU 辉光能力的宿主仍走原路径。

### 2026-12-18 第二阶段的图集与预热

- 26.2、26.3 的 LyricGlyphAtlasBridge 声明 supportsInkTint。字母、汉字和数字的白色墨格按字符和字体代际复用，正式绘制与预热共用键。WorldBillboard 在世界提交和最终合成采集时都把原来的墨色与顶点色相乘结果按通道舍入到 8 位。符号保持原着色。阴影和晕格继续按原有规则着色。普通墨字首次栅格化仍在 CPU。
- Standard 和 High 在同一个 GPU 覆盖图上按 TextGlow 的分层半径和颜色使用 ImageFilter 模糊并加色合成。写入失败沿用同一未提交格执行 CPU 烘焙。高档仍按墨色区分内环。覆盖图没有降低卷积累加精度，边缘不保证逐像素一致。
- 商籁稳定前缀沿用 CPU A8 遮罩和已有容量限制。直接绘制的空闲帧逐层查找第一个缺失的可缓存层，每帧最多新烘一层，过渡帧不预热。对应 TextBlob 关闭后按原本的逐帧清理释放。
- 定向验证入口为 LyricGlyphAtlasBloomFieldTest、SkijaTrailGpuTest 和 Sonnet 系列测试。
