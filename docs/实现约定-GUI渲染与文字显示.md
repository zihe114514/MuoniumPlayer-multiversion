# MuoniumPlayer · GUI 渲染与文字显示约定

## 2026-12-29 空 HUD 与独立动画

26.3 用 SkijaHudCache.EmptyHud 过滤可以确定为空的 HUD。关闭全部内置显示、没有通知、下载或过渡且没有未知扩展时，首次清空后只保留空闲维护。有效内容、设置变化、缓存失效、进入界面都会唤醒下一帧。外部事件和组件仍走完整分发。教程可见性继续由 ShortcutGuide 决定，基准工具只在隔离的副本中临时屏蔽。

共享的 SkijaGlBlit 将 HudRegions 已合并的最多四块不重叠区域一次提交。纹理坐标取自同一归一化矩形，程序重建强制刷新 uniform。无法确认边界时走完整视口。独立界面只把同一变换和裁剪作用域内的连续逐字动画放在一起，遇到普通绘制或结束一行先提交已录制的部分。每个字的放大变换单独恢复。合成线程只读取已封存的字形画面和播放时钟值。层引用回收时关闭各自持有的 Picture。

26.3 在 OpenGL 游戏窗口和同窗口的 DX12 实时交接中，由 IslandReplay 把常驻岛前景与实时透镜分开。前景按 HUD 上限刷新，透镜每个合成帧用当前底图绘制。录制的是同一窗口的数值、裁剪、设备矩阵和图片，不保存回调。借用的纹理限制在当前帧。未启用上限、通知、下载、交接、回弹与卡片交互保留原始路径。退出常驻、尺寸、样式、GUI 比例变化或窗口关闭时清理。不能确定合成范围时全屏合成。频谱的两种布局都上报含边缘的底部区域。

同一 GlassLiquidSurface 透镜有且仅有一份上次绑定，缓存键是输入 Shader 身份与全部 80 字节参数。GL 原地更新可保留相同视图。外部快照被替换或关闭前先使绑定失效。窗口更换或底图清理时释放 Paint 与 Shader。采集期间剪裁测试要在 blit 前关闭，结束后恢复，避免原版遗留的限制截断底图。

## 琉璃和液态玻璃底图（2026-12-27，#67）

GlassLiquidSurface 的输入是已完成的游戏画面。不可透视的树叶也可能向颜色附件写入零或部分 alpha，RGB 仍然是屏幕颜色。镜片直接采样 RGB，仅按镜片自身透明度预乘输出，不能再除以采样 alpha。保留 GlassBackdrop 原有 GL 采集和 Vulkan 外部图像所有权。用启用原生库的 GlassLiquidSurfaceTest 比较同一暗色在三种底图 alpha 下的像素、折射和镜片透明度。

改动模组界面（`core/screens/**`、`core/rendering/ui/**`）前先读本文。

> 2026-12-13 核对。播放器顶栏「全局设置」由 `NCMScreen.openSettings()` 打开 `SPlayerSettingsSheet`。其中「编辑 HUD」通过各树 `SettingsHostAccess.openHudStudio()` 进入共享 `HudStudioScreen`。旧 H 键入口和 configskija 已移除。桌面歌词布局与渲染缓存见 [HUD 歌词与 3D 图集缓存](实现约定-HUD歌词与3D图集缓存.md)。

播放器灵动岛转场另遵守 [播放器灵动岛转场约定](实现约定-播放器灵动岛转场.md)，其中规定首开分阶段装配、速度连续和缓存资源拥有者。

### 播放器文字和主页复用（2026-12-20）

首开时由 `PlayerWarmup` 在客户端空闲 tick 逐段装配，提前读取引导状态及本地歌单，查询账号歌单推迟到实际显示后。`PlayerMotionPaint` 用小型光栅画布准备内置标签、图标和轮廓，只在宿主已开启的 HUD 帧内借用当前设备预热 GPU，临时 Surface 当场关闭。用户中途打开时接续已完成的布局，ESC 收起期间再次初始化窗口不会反向展开。回归见 `PlayerOpeningMotionTest`、`PlayerTransitionShaderTest`、`PlayerIslandLandingTest` 及 26.3 的 `PlaylistBatchRenderProbeTest`。

`SPlayerStyle` 用 `CFontRenderer.getGlyphBounds("国")` 的实绘墨迹中心统一普通与缩放文字的基线，字体切换由渲染器清理度量缓存。首次展示侧栏不再额外加载 AWT 字形轮廓。其他使用 `GlyphInkMetrics.of` 的控件按字体渲染器、`metricsRevision()` 与字符复用墨迹度量，单个渲染器最多留 256 个字符。字体或回退链变动沿用 `CFontRenderer.buildSkiaFonts()` 推进版本，重载仍可用 `clearCache()` 清空度量。`SPlayerStyle.truncate` 只缓存超宽且不超过 256 个 UTF-16 单位的标题，每个渲染器最多 128 条，命中要求原文、可用宽度和字体版本一致。两个表都以渲染器为弱键，只保存 Java 数据。

灵动岛开合时，`NCMScreen` 在绘制表面期间限定文字复用的目标画布。短纯色标签按落定像素比例栅格化，`MotionTextMasks` 以 TextBlob 身份和前景 RGB 复用 A8 覆盖率。Skia 根据前景亮度调整字形边缘，变色需要重建，位置和透明度可随帧变化。仅在运动期间采样，静止时直接画字。格式码、光晕、着色器和超预算标签保留原路径。最多 128 项、共 2,097,152 像素。布局淘汰或字体重建由 `TextBlobCache` 一并释放对应 Image。关屏立即释放所有 GPU 图层。仅 CPU 侧 A8 文字和图标遮罩允许复用 4 秒，客户端 tick 到期或下次开屏时回收，比例变化及宿主清理时立即释放。

主页内容缓存归 `PlayerTransitionContentCache` 所有。鼠标在内容区外或仍在已悬停的同一歌单封面内移动时可保留稳定网格。跨卡后沿用同一张不透明快照中的静态区域，按可见行合并相邻卡片。只复用身份、位置、大小、字体和纹理仍匹配的静态项。先回放已含裁剪覆盖率的像素，再裁剪和绘制悬停、退场与动画中的控件。部分复用帧不作为下一次快照来源。推荐数据仍在渲染前推进，刷新时取消旧分块。滚动、重排、玻璃背景、菜单与模态层走实时页。转场快照已含底色，绘制底板时从外层圆角裁剪中扣掉内容矩形，绘制快照前恢复裁剪。

`PlayerBarCache` 在渲染线程分别持有侧栏列表、顶栏和底栏按钮文字的透明图像。每区最多 1,048,576 像素。静止时几何稳定 150ms、展开时稳定 24ms 后，每帧最多建立一块。收起只读现成图像。`AbstractWidget.paintLayer` 在捕获时剥离根节点透明度，保留子控件自身透明度，并在退出时恢复。静止时按设备像素原位回放，运动时沿用外层矩阵与圆角裁剪，整组透明度只在回放时施加一次。搜索提示的悬停值独立于父层透明度。鼠标命中的控件和仍在退场的悬停区域实时画，分界会切到邻居时重画整组。控件按下、涟漪、图标或菜单状态变化走实时路径。进度条、时钟、音量浮层、封面、频谱和玻璃背景始终在外层绘制。侧栏用纵向索引，行高在入列前确定，歌单增删时重建列表。控件保留横向留白，移出视口时清理悬停。

缩放、设备、主题、字体和控件重建使对应图像失效。`TextureManager.revision()` 还覆盖直接安装、替换与删除贴图。关屏、切换和设备释放前清理图像。OpenGL、Vulkan 从宿主取内容区，DX12 只允许当前主画布从同设备的主表面取图。后台 Picture 录制仍走实时控件。回归见 `PlayerTransitionCacheTest`、`PlayerTransitionShaderTest`、`ScrollPanelTraversalTest` 与 26.3 的 `PlaylistBatchRenderProbeTest`、`ControlsBarRenderProbeTest`。帧间隔用对应后端的客户端另测。

## 1. 只用一条渲染栈：Skija 模组自己的界面一律走 Skija（`CFontRenderer` / `SkijaShapes` / `core/rendering/ui/` 的组件）。
**别再混用两套栈** —— 历史上 `GuiFfmpegNotice` 就是「原版 `GuiScreen` 画底板 + `GuiGraphics.drawString`
画字」的混合实现，症状是「只有两个按钮的文字可见」，排查时很容易怀疑错方向。 **现在两个主菜单提示都已整屏改 Skija，混合实现已经绝迹**： | 界面 | 本体（`core/screens/ncm/`） | 宿主（`core/screens/`） |
|---|---|---|
| 没装 ffmpeg | `FfmpegNoticeOverlay` | `GuiFfmpegNotice` |
| 有新版本 | `UpdateNoticeOverlay` | `GuiUpdateNotice` | 两个宿主**只是薄壳**：开帧（compat `GuiScreen.render` 已经做了）→ 每帧灌窗口尺寸 → 转发鼠标/键盘
→ `shouldClose()` 时回上一屏。**壳里不许再出现 `fontRendererObj` / `drawCenteredString` /
`GuiButton` / `drawRect`** —— `UpdateCheckStaticTest` 有一条断言钉着这件事。 改这些界面时最容易漏的两点，都是「同一个 bug 的两份拷贝」：
这里犯过的错，另一个界面大概率也犯过（空 alpha、`setMaxWidth` 时序都是这样成对出现的）。 ## 2. 原版文字链路的空 alpha 陷阱 原版 `GuiGraphics.drawString` 把颜色当 **ARGB 直接取高字节作透明度**。传 `0xFFFFFF` / `0xE8E8E8` /
`0xC8C8C8` / `0xFFB74D` 这类**高字节为 `0x00`** 的常量，画出来是**全透明**（不是变暗，是完全看不见）。 - 1.8.9 的 `renderString` 有「alpha 为 0 就当不透明」的兜底，**1.21 没有**。 `javap -c` 查过 `Font` 与 `GuiGraphics` 的字节码，都没有这个兜底；`GuiGraphics` 里唯一那处 `-16777216`（`0xFF000000`）是物品耐久条的底色，不相干。
- 而按钮标签走的是 1.21.9+ 新增的 `ActiveTextCollector`（`textRendererForWidget`），颜色是带 alpha 的 —— 于是出现「只有按钮文字正常」这种很迷惑的现象。
- **排查手法：颜色常量先看高字节，别先怀疑渲染栈。** ## 3. GUI 文字的变换只能施加在 `GuiGraphics` 自己的 pose 栈上 - `GuiGraphics.pose()` 在 1.21.11 返回 `org.joml.Matrix3x2fStack`；GUI 由 `GuiRenderState` 驱动， `GuiRenderer.render(GpuBufferSlice)` **不接收任何矩阵**。
- `RenderSystem.getModelViewStack()` 是给 3D 世界的 `Matrix4fStack`，**对 GUI 绘制完全无效**。 曾用它压栈缩放 `GuiFfmpegNotice` 的标题 → 变换被丢弃，标题按未变换坐标画到 `(0 - 宽度/2, 0)`，即**屏幕左上角、左半被裁**，看起来像「跑出面板」。
- 1.20.1 是 `PoseStack`、1.21.11/26.2 是 `Matrix3x2fStack`：想跨版本做文字缩放，得先在 compat 层 的 `GuiScreen` 里加个辅助方法才保得住「四版本同文」。 ## 4. `LabelWidget.setMaxWidth` 必须在 `beforeRenderCallback` 里设 不能在 `onInit()` 里设。原因链： 1. `onInit()` 时 `Panel` 还没被定尺寸，`Bounds.width` 是普通 double 字段 = **`0`**；
2. `Math.max(1, dialog.getWidth() - …)` 于是被夹成 **1px**；
3. `LabelWidget` 在 `maxWidth != -1` 且 `TRIM_TO_WIDTH` 时，每帧画的是 `font.trim(lbl, maxWidth)`；
4. `CFontRenderer.trim(text, w)` 在 `w <= 0` 时直接返回 `""`，`w` 小到连 `"..."` 都放不下时也返回 `""`；
5. 于是**整行文字静默地什么都不画** —— 不报错、不留日志，界面上只留一个空底板。 正确写法是在各标签自己的 `beforeRenderCallback` 里取宽度，那时卡片已由它自己的
`beforeRenderCallback = layoutDialog` 定过尺寸： ```java
label.setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
label.setBeforeRenderCallback(() -> { label.setMaxWidth(Math.max(1, dialog.getWidth() - SIDE_INSET * 2)); label.setColor(getColor(NCMScreen.ColorType.SECONDARY_TEXT)); label.setPosition(...);
});
``` 标题一直正常，正因为它的写法本来就是「在回调里取」。 踩过的两处（均已修）：`FfmpegNoticeOverlay` 的正文行与兜底说明行、
`ModelInstallNoticeOverlay` 的 `rowLabel` / `infoLabel` / `pathLabel` / `statusLabel`。
一次性修复脚本见 `.workbuddy/tmp/fix-overlay-maxwidth.py`（含审计启发式）。 > **编写这类搬运脚本的坑**：`(?P<expr>Math\.max\(1, dialog\.getWidth\(\)[^;]*)\)\);`
> 里的 `[^;]*` 是**贪婪**的，会把 `Math.max(...)` 的收尾括号也吃进 `));` 尾巴，
> 写进文件后每行少一个 `)`（编译必挂）。**要么用非贪婪 + 明确收尾，要么事后按括号配平校验**
> —— 只看脚本打印的「改了 N 处」是发现不了这个错的。 ## 5. 独立 Skija 界面（主菜单上的提示）的宿主模式 `FfmpegNoticeOverlay` 这类提示要在**主菜单**就弹，那时播放器界面还没打开、没有宿主浮层可用。
做法是让原版 `Screen` 只当薄壳： - compat 的 `GuiScreen.render()` 本来就每帧 `SkijaHost.beginFrame/endFrame`（合成在帧末 mixin）， **Skija 通道一直是通的**，宿主不必自己开帧；
- 宿主每帧灌窗口尺寸 → 转发鼠标/键盘 → 轮询 `shouldClose()` → 回上一屏；
- 界面本体 `extends NCMPanel`，用 `Panel.renderWidget(mouseX, mouseY, dWheel)` + `onMouseClickReceived(x, y, button)`；套路参照 `ConfirmationOverlay`；
- 坐标就是 MC 的 GUI 坐标（`SkijaHost` 按 `window.getGuiScaledWidth()` 缩放画布，与 `Screen.width` 同源）， **不用碰 RenderSystem**；
- 参照物：`OnboardingScreen` 里独立渲染的 `AccountManagerOverlay`；
- **坑**：`initGui()` 会因窗口 resize 被重复调用，浮层只能 `onInit()` 一次。 ### 5.1 正文换行的缓存键必须带上「原文」 `FfmpegNoticeOverlay` / `UpdateNoticeOverlay` 的正文都是自己按宽度折行的（这套字体渲染器没有多行
绘制），结果按「宽度 + 字形是否就绪」缓存。**如果这段文字的来源可能是异步的，缓存键还要加原文**： ```java
String source = buildBody();
if (!wrappedWithLoadedGlyphs || !source.equals(wrappedSource) || Math.abs(contentWidth - wrappedForWidth) >= .5) { ... 重新折行 ... }
``` 原因：版本清单是在守护线程上拉的，界面有可能先弹出来、正文后到。只按宽度缓存的话，第一次算出来的
「最新 （）」会被一直留在屏幕上，直到窗口尺寸变化才刷新 —— 而它恰恰是最不该出错的展示内容。 同理，`UpdateChecker` 在预览模式（`Preview.OUTDATED`）下会**同步**预填演示条目，
就是为了不让第一帧显示空版本号。 ### 5.2 要分行就自己切段子，`fitWidth` 不认换行符 `CFontRenderer.fitWidth` 的断点表（`breakable` / `wrapStarts` / `wrapEnds`）里只有空白与标点两类
断点，**换行符不在其中** —— 把带 `"\n"` 的整段丢给它，换行符会被当成普通字符留在行里：
文字既不会真的另起一行，行尾还多一份看不见的宽度。想强制分行必须自己先切： ```java
for (String paragraph : source.split(PARAGRAPH_BREAK, -1)) { // "\n" lines.addAll(List.of(FontManager.pf14.fitWidth(paragraph.trim(), width)));
}
``` `UpdateNoticeOverlay.wrapParagraphs()` 就是这么做的（正文三段：当前/最新版本、还能先不更新几次、
更新公告 —— **公告必须另起一行**，挤在次数说明后面会被读成同一句话，而它恰恰是最长的一段）。
切段之后再套 `MAX_BODY_LINES` 截断，顺序不能反。 ## 6. 查 MC API 的快捷手法 反编译源码 jar 里只有 NeoForge 包，MC 本体只有 class。直接查字节码： ```bash
javap -cp "C:/Users/24914/.gradle/caches/fabric-loom/minecraftMaven/net/minecraft/\
minecraft-merged/1.21.11-loom.mappings.1_21_11.layered+hash.2198-v2/\
minecraft-merged-1.21.11-loom.mappings.1_21_11.layered+hash.2198-v2.jar" \ net.minecraft.client.gui.GuiGraphics
``` 比翻反编译源码快，能直接看到 `pose()` 的返回类型、`textRendererForWidget` 等。 ## 7. 验证折行结果：真类 harness（不起 Gradle） 折行、行数、卡片高度这类东西静态测试断言不到，靠读代码也容易看漏。用 `.workbuddy/tmp/` 下的一次性
harness 直接加载**已编译的类**跑，几秒出结果：反射把 `UpdateChecker` 的私有静态状态位摆成想要的
情形（`state/currentVersion/latestVersion/releaseNotes/loaded/skipCount`），再反射调私有
`buildBody()` / `wrapParagraphs()`。 **关键一条：要把 `build/resources/main` 加进 `-cp`。** 缺它时 `FontManager.readFont` 拿到的资源流是
`null`，`loadFonts()` 直接 NPE，`pf14` 一直是 `null` → `fitWidth` 抛异常被吞 → 折行退化成
「一段一行」，看上去「公告确实另起一行了」其实什么宽度都没验到。加上之后 **`FontManager.loadFonts()`
无 GL 也能加载真字体**（Skija 的字体管理不依赖 GL），量出来的就是真实行宽与真实行数。
实测：清单里那条公告在正文宽 402 折 2 行、262 折 3 行。

## 8. 韩文字体回退（2026-12-13 核对）

`FontManager.loadFonts()` 用 `SystemTextFonts.regular()/bold()` 准备内置正文字体栈。实际字族随系统和用户设置变化。韩文 Noto Sans KR 放在回退链尾，保留前面字体已有字形的优先级。

- 主包不带两份韩文字体。缺文件时 `FontAssetDownload` 下载 `notosanskr_regular.ttf` 和 `notosanskr_bold.ttf`，每份约 6 MB，大小与哈希见 `PACKS`。资源归属由 `FontAssetDownloadStaticTest` 核对。
- **热接入走 `FontManager.applyKoreanFallback`**：首下载走 `CFontRenderer.appendFallbackFont`
  （链尾追加），字体包更新重下走 `swapFallbackFont`（按身份替换）；`TextSlot.koreanFallback`
  同步登记——用户换字体/换回内置的组链（`retargetTextFonts`/`restoreBuiltinTextFonts` 的
  `withKorean`）都从槽位取韩文，缺了这步换字体后韩文就丢。
- **启动装配期** `createText` 会尝试 `koreanFontOrNull` 从缓存直读（缓存优先路径复用
  `readFontBytes` 的钉值判断）；缓存没有就安静返回 null——这是正常形态，不是错误。
- 更换文件时同步分发仓 `fonts/`、`FontAssetDownload.PACKS` 和交付目录的 SOURCE.txt。
- 回退链实际改变后，正文渲染器原地重建，使用方需要核对度量版本。`applyKoreanFallback` 调用 `LyricGlyphAtlas.onFontChanged()` 切换 3D 字形代数。重复接入相同字体实例不再触发图集换代。旧页的限时借用和回收详见 [HUD 歌词与 3D 图集缓存](实现约定-HUD歌词与3D图集缓存.md)。
- 字体来源：Google Fonts 的 Noto Sans KR 静态字重 400/700（经 npm
  `@expo-google-fonts/noto-sans-kr` 取字节），OFL 1.1，允许再分发；指纹见
  `交付/fonts-korean/SOURCE.txt`。

## 播放器单一布局（2026-12-15）

共享主界面由 `NCMScreen` 装配 SPlayer。2026-11-26 的双布局接线已经退役。旧配置的 `uiStyle` 和 `uiStyleMigrated` 不参与读取或保存，加载时无需为布局重写文件。主题、音源、账号、窗口尺寸、历史记录沿用各自存储。全屏歌词样式独立。

- 侧栏是 `basePanel` 的子组件，使用相对坐标。顶栏、底栏和待播弹层由宿主按屏幕坐标分别布局，内容区保留顶栏与横跨底边的播放栏空间。绘制缓存快照时，补绘侧栏、顶栏与底栏的遮罩成对开合。
- 路由使用 `SPlayerRouteTransition`。离场期间再换页只替换等待进入的目标。旧页离场时禁用指针，入场时命中区域随页面纵向移动。封面接力复用路由进度。换源先释放旧源页面。
- 2026-12-15 核对共享播放器。底栏与歌词页之间的 CoverHeroTransition 跟随同帧时钟、实际封面位置与当前切歌混合状态，限制掉帧时单帧的位移进度。只借用当帧封面，不接管纹理生命周期。进度边界见 CoverFlightTest。
- 详情页 DetailTextLine 将换行收成空格，静止时按可用宽度省略，悬停后在本行裁剪区内滚动。歌单作者、数量与时长独占统计行。歌曲行 TrackBadges 按可见字形边界统一视觉高度与中心，字体或度量版本变化后重算，标题与标签共享宽度预算。用 DetailTextLineTest 和 26.3 歌单、搜索离屏探针检查。
- 歌单、榜单与单曲搜索共用 `MusicWidget.RowLayout.COMPACT`。以内容区左缘为原点，列表边距为 6，序号、播放图标、音柱和复选框中心在 15，封面从 24 开始，歌名从 52 开始，均为 GUI 逻辑单位。搜索骨架跟随对应布局，切换分类时按仍在显示的列表计算边距。复用行在重新绑定时更新序号字宽。用 `PlayerUiStyleStaticTest`、`PlaylistViewportTest` 和 26.3 歌单、搜索离屏探针核对。
- 首屏条目只做平移与透明度变化，文字保持原字号。滚动、复用以及视口退出不重放整页进场。批量复选状态和点击反馈随行重绑重置。
- 账号头像首字按完整 Unicode 码点截取，孤立代理单元回退 `?`。
- 验证依据包括 `PlayerUiStyleStaticTest`、`PlayerUiRegressionTest`、`PanelTransitionStaticTest`、`SidebarLayoutMotionTest` 与 `PlaylistViewportTest`。离屏探针与游戏内验证分开记录。

## 封面流的共享归属与可见范围（2026-12-13）

七树从共享根加载 `core/screens/ncm/CoverflowOverlay` 和 `CoverflowAlbums`。入口仍在 `PlaylistPanel`，输入经各树 `GuiScreen`、`Keyboard`、`Mouse`。对应 `HudConfig` 的整屏淡入倍率，播放器和封面流各只读一次。1.20.1、1.21.1、1.21.10 过去只在播放器读取，现对齐另外四树。翻面、滚动、歌词动画不读此倍率。七树运行同一套 `AnimationSpeedStaticTest` 与 `PlayerFadeSpeedProbeTest`。

后台在独立对象中按歌单首次出现顺序分组。客户端只接收当前加载产生的结果，关屏或重新加载时换代，清理曲目与专辑显示状态。纹理仍由已有纹理管理器拥有。搜索先列专辑名命中项，再列曲名和译名命中项，重算后立刻夹紧索引。绘制只访问中心和左右各七张专辑，由远到近，标题在还原投影后绘制。背面只绘制与裁剪区相交的行，点击按实际行号选择。投影、每张封面的变换和背面裁剪各自配对恢复。

回归覆盖 `SharedLayoutStaticTest`、`CoverflowAlbumsTest` 和两组动画守卫。还要区分离屏逻辑验证与真实客户端的滚轮、翻面、关闭重进、窗口变更和纹理上传。

## 可见列表、待播抽屉与首页订阅（2026-12-14）

### 歌单详情的虚拟行与本页搜索（2026-12-14）

共享 `PlaylistPanel` 交付歌曲快照时设置 `PlaylistViewport` 的逻辑范围。滚动仍由 `ScrollPanel` 处理，等高路径用 `uniformRowCount` 计算候选区间，`prepareUniformWindow` 在子控件遍历前绑定，返回第一个挂载子项对应的逻辑行号。只保留视口和原有上下预留行，末尾 30 像素空白只计入滚动长度。普通等高列表和索引网格保留原有挂载方式。

歌曲位置按页内原始下标区分，不以歌曲 ID 合并。重叠行复用原实例。离开视口后记录该位置已开始的进场动画与封面淡入进度，备用池最多保留 12 行。只有徽标、权限与按钮结构一致的 `MusicWidget.RowStyle` 才复用。复用前清除悬浮、点击、选中、滚字和爱心动画，重新绑定封面、标题、歌手、行号与操作目标。右键菜单打开时捕获曲目与位置，异步操作在提交前捕获目标。批量会话仍归 `TrackBatch`，沿用原有选择语义。改行控件时，检查是否捕获构造参数或旧位置，新增条件子树需补入结构判定。

`PlaylistSearchIndex` 在客户端按页管理字段。聚焦时每帧预处理最多 128 首，首次输入补齐剩余字段，后续扩展查询可在上轮命中下标中继续筛选。歌名、译名、各歌手和专辑独立匹配，结果保留原顺序。清空查询恢复全部位置，换源、重新交付和重建页面重置索引与行池。定位先查原下标，再映射到筛选后的行号。搜索范围仅为此页的已加载歌曲。验证见 `PlaylistViewportTest` 及[第二阶段报告](审查报告-第二阶段歌单虚拟化与搜索-20261214.md)。

### 其他容器和订阅

七树共用 `ScrollPanel.updateViewport`。等高列表与索引网格都按当前滚动偏移更新位置。仅在可见对象或顺序改变时替换有序快照，给移出视口的对象发送退出通知。已有渲染遍历可以继续读旧快照。子项尺寸、隐藏状态和布局变化仍需按容器约定失效。

`PlayQueuePanel` 将上一份本地只读列表传回 `CloudMusic.queuedNextView`。2026-12-14 起，自有 `PlaybackQueue` 按实例、槽位版本、当前指针与账本变动复用待播快照，外部列表仍逐项校验。角标按需建立音源与 ID 索引，换源配对读实时字段。变化后按对象引用分组，每组按出现顺序取回旧行，保留重复歌曲的动画。本地拖动在提交时核对源和目标对象，移除核对该格对象，外部重排时取消过期拖动。房间模式读取房间快照，控制继续走房间桥。禁止按歌曲 ID 合并不同点播。

SPlayer 首页使用 `HomeRecommendations` 与 `HomeRequests`。每个推荐来源持有一份进程内页面缓存和一个可发布结果的请求。后台执行音源调用，锁内只管理状态，客户端回调再次检查来源、发布顺序和页面代次。列表只读，内部歌单对象仍按原有模型管理。缓存不持有 Skija 资源。关屏解除订阅，清空待建卡片，其他页面仍可接收结果。会话变化时使对应来源失效，活跃页面在下一次更新中重新订阅。失败页不覆盖已缓存的可用部分，未完整结果可在后续订阅时补取。

首个请求的发布时限为 120 秒。无缓存时中途加入的页面单独等待 20 秒。超时或账号切换撤销对应发布权，底层网络调用仍可能持续到音源自己的超时。保留客户端按帧创建卡片的预算，渲染和纹理的创建、释放仍归原有宿主。见 `HomeRequestsTest`、`ScrollPanelTraversalTest`、`PlayNextLedgerTest` 和[多版本性能报告](审查报告-多版本渲染播放与AUTOMIX性能-20261214.md)。


2026-12-26 补充（首页分批与公开榜单预览）：

- `HomeRecommendations` 的网易云、QQ、波点三路会先发布 `complete=false, cacheable=true` 的中间页。网易云依次是公开榜单预览、推荐歌单、个性化歌单、第一页热门歌单；第一页之后的翻页只出现在最终页。QQ、波点在个性化曲目行加入之前先发推荐歌单。中间页同样进入来源缓存，请求失败或超时且已有可用部分时沿用它。
- 后台在发布之后仍会继续修改自己的累积列表，所以交给页面的列表必须是快照（`HomeRecommendations.batch`），客户端线程不得遍历正在变化的列表。
- `HomeRecommendations.beginOpening` 在冷开的第一个表面帧订阅后立即关闭，只为提前启动请求。关闭订阅不取消在途工作，首页随后加入时直接拿到已缓存的中间页；来源失效规则不变。见 `HomeRequestsTest`。
- `HomePanel` 对新到的批次先判断 `extendsGrid`：已布局的卡片按对象身份是新列表的前缀时，只把新增卡片排进分批队列，不重建网格。预览页和第一个线上批次不是同一批对象，此时正常整页布局一次。关屏时若推荐订阅仍在，保留已布局列表和未建完的卡片，重开后接着建；来源失效或平台变化时清空重排。见 `HomeGridExtensionTest`。
- `HomePreview` 是可再生缓存 `ConfigPaths.HOME_PUBLIC_CACHE`（缓存根下的 `home-public-v1.json`）。只保存公开榜单的 id、名称、封面地址、曲目数与播放数，封面地址只接受网易云 CDN 且不带查询串；最多 24 张，24 小时过期；文件超过 128 KiB、损坏、时间超前或超龄都按空处理。纯内存存储模式不读不写。推荐歌单、账号标识和签名地址不落盘，删除该文件只会让冷开首页晚一点出现内容。见 `HomePreviewTest`。

2026-12-26 补充（共享播放器重开与纹理调度）

- HomePanel 关屏时关闭订阅，保留当前网格、未建完的卡片和曲目游标。仅 HomeRequests.Subscription.ownsComplete 确认来源仍有效、无在途请求且列表为同一份完整快照时，重开才跳过重复派发。平台变化或来源失效时重建。界面不跨关屏持有额外 GPU 表面。
- NCMScreen 在空闲预热阶段使用临时绘制上下文准备首屏标签、时间数字与当前标题。Textures 在原有消费线程调用 TextureUploadQueue.drainFrame，按动画状态、上一帧耗时及纹理后端限制批次。预算只在两次上传之间检查，单张上传仍可能超时。资源释放、重载归属不变。回归见 HomeRequestsTest、TextureUploadQueueTest。

## 26.2 与 26.3 的双后端增量（2026-12-18）

- 两树各自的 CineHudMixin 在 extractRenderState 尾部登记回调。Vulkan 由 SkijaHost.drawVulkanFrame 依次消费 HUD、主界面、灵动岛与电影转场／黑边。没有前两层也能仅凭覆盖层启动合成。电影帧不复用静止 HUD 的顶层快照，关闭、提交失败和每次帧末都清掉待执行任务。OpenGL 保持已有帧末消费路径。
- Vulkan 顶层折射由 GlassBackdrop.prepareExternalTopmost 混合最近的游戏底图与当前帧 HUD、播放器快照。底图的游戏部分仍有采集间隔。顶层独立缓存，只在岛绘制期间可见，不能采样岛自身。GPU 离屏使用正向 GUI 矩阵，纵向翻转在对接 MC 主图的最后一层完成。窗口或尺寸变化时旧目标须释放。
- 动画封面持有帧像素，切换时更换数组引用。OpenGL 沿用分块上传，Vulkan 使用渲染线程上的可复用 BGRA 暂存 Bitmap 和逐句柄 GPU Surface，写前释放旧快照，删除纹理和关闭上下文时释放资源。上传失败恢复原有按需光栅图像路径。静态资源、首次解码和主题颜色提取仍可使用 CPU。
- 2026-12-18 起，AnimatedCoverTexture 在渲染线程按整段动画的 RGBA 字节数预留预算，单段最多 24 帧及 24 MiB，全局 48 MiB。该预算不含驱动额外开销。帧零保留原句柄，后续帧首次出现时分配独立纹理，往返播放时切换句柄。超限或额外上传失败时回到单纹理更新。使用方绘制时须重新取当前句柄。
- TextureManager 淘汰动画时从对象释放所有帧，直接删除和 SkijaImages.clear 也会回收缓存。上下文重建后首次使用缓存过的动画时重新分配基底。检查往返播放时同一帧句柄复用和删除路径。

### 26.2 / 26.3 Vulkan 最终 HUD 图层复用（2026-12-18）

每次 renderCachedHud 实际重画成功后增加代数。SkijaVulkanLayer 仅在当前窗口、相同像素尺寸、纯 HUD、相同代数和相同 HUD 顶层有无状态时复用已合成图层。无 UI 帧、非 HUD 顶层、主界面、电影覆盖和重建目标都会中断复用。命中时保留 GENERAL 布局，跳过中间层清屏、两次布局转换与 Skia 重新提交，游戏底图采集、世界歌词和最终混合仍逐帧按需执行。顶层内容变动沿用 HUD 脏标记和刷新节奏。调试玻璃模式首次命中记录 Reusing composed HUD layer。

### 26.2 / 26.3 的批量状态交接（2026-12-18 第三阶段）

- 两树各自的 Fabric、NeoForge 沿用现有宿主。OpenGL 仍对实际纹理、采样器、FBO、视口、颜色掩码等逐批拍快照。仅按 GL.getCapabilities() 对象缓存最大绘制缓冲数，关闭时清除。连续的 Skia 离屏绘制共享一次 resetAll 和解包布局重置。两树的 WorldBillboard、LyricGlyphAtlasBridge 在批内创建、上传、释放 GL 纹理时标记状态已变。以后增加会触碰 GL 状态的宿主调用时也要标记。组内转换后仍重置 Skia，最终交还 MC 时恢复完整快照。
- 同一组转换只在目标变化时挂载 FBO，结束或异常时解绑。固定存储的拖尾和商籁纹理按宿主纹理对象弱引用及 GL 名称校验，换对象、换名、源表面扩容和上下文关闭都使旧校验失效。只有名称时每次挂载仍要检查完整性。SkijaTrailRenderer.setBatchTimings 仅供渲染线程的诊断程序传入计数数组，默认不采样。
- VulkanLyricCanvas.Batch 先提交 Skia 绘制，再把各个不同源图的布局转换分别合并到采样前后两条 vkCmdPipelineBarrier 调用。每张图仍有独立 VkImageMemoryBarrier。命令按原序进入同一设备的 VulkanCommandEncoder，逐个完成直通 alpha 转换与图集复制。重复使用同一源图先排空，失败时在 finally 恢复布局并丢弃待处理引用。
- SkijaVulkanLayer 的私有画布源图及 UI 图层，在 MC 端仅由片段着色器采样，因此该端使用 FRAGMENT_SHADER 和 SHADER_READ。首次初始化、Skia 端及游戏背景采集保留原来的宽同步范围。首次使用、同帧覆盖和销毁的提交或等待规则不变。
- 依据为两树 Fabric 与 NeoForge 实际依赖中的 VulkanDevice.createCommandEncoder()、VulkanCommandEncoder.execute(VkCommandBuffer)、LWJGL VK10.vkCmdPipelineBarrier 及 GL.getCapabilities()。26.2 使用 Blaze3D 与 LWJGL 3.4.1，26.3 使用 RenderPearl 与 LWJGL 3.4.3。验证查看 SkijaTrailGpuTest、两版的 Port 静态守卫与客户端采样，不能从构建结果推断驱动行为。

## 2026-12-24 切歌封面

共享播放线程对手动选择使用与连续输入相同的 24 ms 安静时间控制推测性封面请求。已完成交接的歌曲直接走正式加载。CoverRequests 通过可撤销票据区分推测性加载和正常请求，正式起播、列表及其他使用者可以接管同一位置的请求。过期时在读图前、返回后、发布或上传前退出。主图与模糊图共享需求状态，开始安装后允许同组另一张完成。动态封面在 BackgroundWork 中只保留当前任务，换歌时撤销旧任务并允许再试。取址、下载、解帧和主线程安装分段检查，未安装的旧纹理按原有生命周期释放。

CoverCache.Cover 在后台按 BufferedImage.getRGB 的 ARGB 语义生成像素，同一份封面共享给取色、主图和缩略图。模糊图仍使用原卷积和裁切。Textures.Pixels 只在上传结束前保留，DynamicTexture 仍由渲染线程创建并经过已有 OpenGL 或栅格上传路径，静态过滤方式不变。当前曲目主图与缩略图优先，普通队列有积压时最多连续优先两项，所有任务共享原 tick 限额。色板按纹理位置最多记录 128 项，只有弱引用的纹理仍是管理器内的同一实例时才交给新队列对象，强制刷新跳过复用。删除、替换或重载导致实例失配，退出释放记录。

验证入口为 CoverPipelineTest、TextureUploadQueueTest、CoverColorPublicationStaticTest、VideoCoverFramesTest。无游戏窗口的栅格探针仅验证安装与队列行为，游戏端 Vulkan 与 OpenGL 的帧时间和动效仍需单独实测。

## GGTU 超分与插帧（2026-12-26）

支持范围按 [GGTU 发行列表](https://modrinth.com/mod/ggtu/versions) 与本仓库目标取交集。下表的 ID 指向本次逐包核对的发行文件，可通过 Modrinth 的版本 API 复核 SHA-512。其公开仓库的 1.1.0 只适合了解流程。当前实现以发行 JAR 内的 Mixin 配置、FrameGenMixin、WorldRenderHook、FramePresentHook、FrameGenerator、FramePresenter 和对应加载器实际解析的游戏 JAR 为准。

| MC | 加载器与开发依赖 | GGTU 版本与 Modrinth ID | 合成触点 |
| --- | --- | --- | --- |
| 1.20.1 | Fabric 0.19.3、API 0.92.11+1.20.1 | 5.2.6 / Rqo1Yz6M | 即时主 FBO，运镜在插帧前 |
| 1.20.1 | Forge 47.4.0 | 1.2.6 / f3UX1c4C | 即时主 FBO，DX 继续走 RenderTickEvent.END |
| 1.21.1 | Fabric 0.19.3、API 0.116.15+1.21.1 | 5.2.6 / 9nMpMoi6 | 即时主 FBO，运镜在插帧前 |
| 1.21.1 | NeoForge 21.1.249 | 1.2.6 / gO8OcrbF | 即时主 FBO，运镜在插帧前 |
| 1.21.11 | Fabric 0.19.3、API 0.141.6+1.21.11 | 5.2.6 / tV6b1wWj | Blaze3D GlTexture |
| 26.1.2 | Fabric 0.19.3、API 0.155.3+26.1.2 | 5.2.6 / rhAnfR2T | Blaze3D GlTexture |
| 26.2 | Fabric 0.19.3、API 0.158.0+26.2 | 1.2.6 / 4tWXD7d3 | Blaze3D GlTexture 或 Vulkan |
| 26.3 | Fabric 0.19.5、API 0.161.0+26.3 | 1.2.6 / xagFv2Di | RenderPearl GlTexture 或 Vulkan |
| 26.3 | NeoForge 26.3.0.16-beta | 1.2.6 / t0SVRzCx | RenderPearl GlTexture 或 Vulkan |
| 26.4 | Fabric 0.20.1、API 0.169.4+26.4 | 1.2.6 / UtF9Vztp | RenderPearl GlTextureAccessor 或 Vulkan |

26.3 的 t0SVRzCx 在 META-INF/neoforge.mods.toml 中要求 NeoForge `[26.3.0.51-beta,26.4)` 和 Cloth Config `[26.3.159,27)`。仓库开发版本 26.3.0.16-beta 只能验证播放器构建，不能用它声称完成两模组联测。Forge 47 的外壳不登记 GgtuPresentMixin。表外加载器和 1.21.10 不额外登记。

### 帧归属与清理

GGTU 在世界绘制阶段切换内部目标，恢复主目标以后再处理原版 GUI。1.20.1、1.21.1 的 FrameGenMixin 重定向主目标的 blitToScreen(II)V，1.21.11、26.1.2 对应 blitToScreen()V。26.2 的 GpuSurface.blitFromTexture 使用 Blaze3D 的 CommandEncoder、GpuTextureView。26.3 和 26.4 分别使用 RenderPearl 的 api.commands.CommandEncoder、api.textures.GpuTextureView。GGTU 取得真实主目标后调用 com.maxim.resolutionscaler.render.FramePresentHook.present(RenderTarget):void，再进入 presentFrame、presentGenerated、FrameGenerator.generate。生成器从含 GUI 的真实帧提取 UI，可能暂存多张图或交给独立线程显示。FrameSwapMixin 还能跳过已发生的交换。因此不能用交换次数推进 HUD 或消耗正在收集的下一帧。

除 1.20.1 Forge 外，表中加载器在树内登记可选 GgtuPresentMixin。静态 HEAD 回调在游戏渲染线程执行，目标参数为 com.mojang.blaze3d.pipeline.RenderTarget，1.x Fabric 发行命名空间为 net.minecraft.class_276。presentForeign(Runnable):void、尺寸不匹配或无有效目标时交还原版路径。无 GGTU 时沿用原帧末入口。升级 GGTU 后要复查两个方法、实际重定向链及各加载器登记，尤其要在最终重映射 JAR 确认注入。不可跨线程访问 Skija 或 GGTU 的合成队列。

即时端口只在外壳确认 resolutionscaler 已载入且主目标和窗口像素尺寸相同的情况下选用 Minecraft.getMainRenderTarget().frameBufferId。普通界面、缓存 HUD 与玻璃使用同一目标，恢复时读写绑定分别取自原快照。Forge 47 保留只加载启动救援 Mixin 的约束。

延迟端口在真实帧入口借用 RenderTarget.getColorTexture()。GL 由 glId():int 取得名称，26.4 通过既有 Invoker 访问。GgtuFrame 只拥有一个 FBO，每次按当前纹理挂接，检查完整性，再依次执行底图采样、帧末歌词、HUD 和界面、顶层采样与灵动岛。DX 互通也使用相同目标。即使回调失败也在 finally 脱离纹理、分别恢复读写绑定。关闭和重载随 SkijaHost 释放，窗口关闭入口可重复释放。原版路径仍显式传入 FBO 0。

Vulkan 沿用首次窗口 blit 创建的 SkijaVulkanLayer，在真实帧入口以 RenderTarget.getColorTextureView() 和窗口所属 VulkanDevice.createCommandEncoder() 合成，一次推进一个帧槽。生成帧的 blit 与 present 不再次消费图层。MC 继续拥有交换链、颜色视图与队列，关闭走原窗口生命周期。专用 VulkanProbe 仍独立于生产界面。

### 回归方法

各受影响版本运行 Fabric 测试和双加载器构建。26.3 的 SkijaTrailGpuTest.ggtuBorrowsOnlyTheRealColorAndRestoresSeparateBindings 使用隐藏 SDL 窗口检查颜色落点、异常退场、附件解绑和释放。客户端分别检查插帧关闭、同步和异步插帧、缩放窗口、播放器开关及退出，区分真实帧输入、生成器返回图和最终窗口。26.3 Fabric 的本地探针使用 960×540 与 800×500、Iris 1.12.3、Sodium 0.9.4 和 MakeUp-UltraFast 9.6，另用无这两个模组的 Vulkan 环境。标记应独立于会给图层加暗色遮罩的页面测量，完整页面另查截图。生成器返回图的读回不代表所有显示器交换、光影、歌词样式或驱动均已覆盖。

本次在隔离构建快照中完成七树 Fabric 测试与双端构建，客户端仅实测表中七个 Fabric 组合。OpenGL、MakeUp-UltraFast 9.6、开启超分与 2 倍插帧，按上表 Fabric 顺序，真实帧和生成帧各自命中 60/60、60/60、59/59、77/77、77/77、77/77、77/77 个标记。26.3 在 present 入口临时强制切换窗口尺寸的单独压力测试中，两次主图与窗口异尺寸的当帧未读到标记，尺寸一致后恢复。缺 Iris 的 1.20.1 和 1.21.11 对照均在 GGTU FrameGenerator.generate 中发生纹理槽 12 越界。26.1.2 与 26.2 的 Sodium 0.9.4 元数据排除 Iris 1.11.4，两版均用 Sodium 0.9.2 与 Iris 1.11.4 完成实测。

### 播放器 HUD 与 Gnetum 自动缓存（2026-12-28）

除 26.3 外，七棵现代树在现有播放器 HUD 回调内调用共享 `GnetumCompat.onHudRender()`。Skija 的合成结果不在 Gnetum 缓存里，跳过回调会使卡片间歇消失。不要在 tick 猜测元素键、读写 gnetum.json 或 reload。26.3 保留下节的独立入口，1.7.10 无此接线。

在客户端渲染线程，仅读取 `me.decce.gnetum.Gnetum` 的静态字段 `boolean rendering` 和 `currentElement`。仅分帧渲染且当前元素非空时调用 `public static void disableCachingForCurrentElement(String)`。Gnetum 对生效中的 AUTO 修改临时默认值并丢弃当前缓存帧，显式 ON/OFF 保持原样。未解析归属的回调可能共用一个元素，按上游分组生效。只缓存反射入口，不持有元素或配置，重载后重新按当前元素处理。缺少 Gnetum 时跳过，接口不匹配时记录一次并停用此兼容。

逐包核对的 Gnetum 字节码范围如下。1.20.1 Forge 2.5.2、1.21.1 NeoForge 3.3.6 和 3.3.7 在 Post 监听器前设置字符串键与 POST 类型，读取 mapModdedElementsPost。4.7.0 和 4.8.0 的 1.21.1 Fabric、1.21.11 及 26.1.2、26.2、26.4 双端由 CachedElement.begin/end 包围回调。1.20.1 Fabric、1.21.10 双端及 1.7.10 未在本次发行清单找到对应包。回归看 GnetumCompatStaticTest，游戏内另测无配置首次进世界、播放、F1、切屏、重载、关闭 Gnetum 与退出重进，逐帧查看卡片。

### 26.3 双后端 HUD 与 Gnetum（2026-12-26）

范围限 26.3。Fabric 0.19.5、API 0.161.0+26.3 与 NeoForge 26.3.0.16-beta 均使用原名。分别对 compile-classpath 中的 merged 与 patched JAR 执行 javap -p -c。GameRenderer.extract 内偏移 136 调用 Gui.extractRenderState(DeltaTracker, boolean, boolean)，其中调用 Hud.extractRenderState(GuiGraphicsExtractor, DeltaTracker) 的字节码偏移分别为 104、103。两者返回 void。HudFrameMixin 在调用后、Screen 提取前驱动播放器，保留 Hud.isHidden()、LevelLoadingScreen 以及界面判定。NeoForge 的 GuiLayerManager.render(GuiGraphicsExtractor, DeltaTracker) 在 Pre 取消时直接返回，正常分支偏移 30 调用同参私有 renderInner，独立外壳只记录这一决定。两端事件继续提交原版故障提示。

Gnetum 4.7.0 的 HudMixin 可以在追帧时再次调用原版 HUD，RootLayerMixin 和 NeoForge 的图层拦截可以跳过独立监听器。26.3 已取消对 gnetum.json 的读取、写入和反射刷新，现有配置不做逆向迁移。新目录中首次 Quick Play 经 Minecraft.onGameLoadFinished(GameLoadCookie) 调用 Gui.buildInitialScreens 返回的 Runnable，加载界面会同步触发 Gnetum 调试层，而它在 onGameLoadFinished 尾部才填充元素表。两端 GameLoadCookie.quickPlayData().isEnabled() 为 true 且同装时，沿 BlockableEventLoop<Runnable>.schedule(Runnable) 入客户端队列。此方法在本线程也只入队，原有修复页面优先。启动探测由 FabricLoader.isModLoaded(String) 或 ModList.isLoaded(String) 提供。

基础 HUD、主界面、岛和电影按序合成。电影与岛分开登记，电影不写入岛缓存。GL 上同帧两者存在时，独立回调在同一次顶层绘制中顺序运行。Vulkan 保持原有图层提交、翻转及队列屏障。GGTU 的真实帧消费入口保持不变。两端 Skija 0.143.17 的 Surface.getGenerationId() 返回 int。清屏之后与恢复画布之后比较写入代数，无写入就跳过对应层混合。未知代数及 DX 录制保守保留。独立世界歌词和电影不受空 HUD 阻塞。基础 HUD 是否请求底图随缓存记录，首个无像素请求也要有机会采集。GL 的岛从当前目标单独采样，Vulkan 在消费待办前快照采集需求。尺寸、GUI 缩放、隐藏恢复、曲目、播放状态、暂停位置、歌词修订及岛的显隐都会触发相应更新。窗口释放和上下文重建沿用 SkijaHost 关闭路径。

暂停仅在没有滚动、动画封面、岛、界面交互、玻璃采样、歌词弹簧等持续绘制需求时，沿用 1.5 秒稳定期后最高 10 Hz 的空闲策略。显示中的快捷键引导也会阻止休眠。播放位置沿用音频和镜像时钟。全局选行原有的 300 ms 提前量与 Blossom 按行尾选行分别验收。

NeoForge 26.3.0.16-beta 的 Minecraft.exitWorldAndClose 在开头调用 ClientLifecycleHooks.handleClientStopping，在 NeoForge.EVENT_BUS 同步发布 ClientStoppingEvent。该事件在模块关闭前执行 CloudMusic.shutdownPlayback，一次性闸门避免 JVM 钩子重复执行。房间退出和普通切歌都不提前关闭分析池。

### 26.3 HUD 局部合成与状态交接（2026-12-26）

只在 26.3 SkijaHost 的常规缓存 HUD 和独立顶层选择区域路径。HudRegions 是渲染线程临时记录器。各区域表示这张缓存纹理的全部可见内容，命中时照常叠到新游戏画面上。原纹理尺寸、清屏、抗锯齿、预乘混合、采样方式和歌词时钟不变。其他车道不启动记录器。

桌面歌词、歌曲卡和可确定边界的灵动岛在实际绘图矩阵下报告局部矩形。使用 Surface.getGenerationId() 比对每段已知绘制之外的写入，遇到额外扩展绘制、调试文字、未结束的段、无效矩阵或跨尺寸复用即回退整屏。边界先在布局空间留出轮廓和文字余量，再向外取整和增加设备像素余量。最多四块，重叠区域反复合并以免半透明像素混合两次，覆盖达到四分之三时整屏合成。扩展组件若无法限定笔迹范围，保持未登记。新特效若会越出已登记矩形，要扩大范围或撤销对应登记。换窗口、重建离屏目标、失败或重新绘制时废弃旧范围。记录器结束后不保留 Surface、Canvas 和变换回调。

OpenGL 的 SkijaGlBlit 保持整屏视口，一次保存状态后绘制不重叠的裁剪区，最后恢复 GL_SCISSOR_BOX 及开关、FBO、采样器、程序与纹理单元。Windows 自管顶层从 beginFrame 到最后贴图沿用同一份 GlSnapshot，仅限没有外部后端交接的连续阶段。独立 FBO 与 DX 路径仍显式交接。Vulkan 的合成范围与 composedHud 同步复用，在一次最终 RenderPass 内按区域绘制。两端的窗口裁剪 Y 都从顶向下坐标换成 height - bottom。Skia 的矩形裁剪在原画布矩阵下执行，不再手工翻转。

Vulkan 界面重画与底图采集同时发生时，先向同一临时命令缓冲写入界面图层交还屏障，再录入采集原有的屏障与 blit。命令缓冲只结束并交给 encoder.execute 一次。无底图需求、时间闸未到或采集失败且未入队时，仍需单独交还图层。encoder.submit 和 Skia submit 的队列时序不变。缓存命中时不可再次把 GENERAL 当成 COLOR_ATTACHMENT_OPTIMAL 交还。

独立核对 26.3 Fabric 0.19.5 + API 0.161.0+26.3、NeoForge 26.3.0.16-beta 的实际游戏和依赖字节码。Skija 0.143.17 的 Canvas.getLocalToDeviceAsMatrix33()、Matrix33.getMat() 返回变换与 float[]，Canvas.clipRect(Rect,boolean) 接受本地裁剪框。LWJGL 3.4.3 GL11.glGetIntegerv(int,int[]) 与 glScissor(int,int,int,int) 均为静态 void。RenderPearl RenderPass.enableScissor 和 draw 都接收四个 int 并返回 void，FrontendRenderPass 校验范围，VulkanRenderPass 将坐标传入 VkRect2D。VulkanCommandEncoder.execute(VkCommandBuffer) 把命令记录交给 submissionBuilder，并不替代显式提交。回归见 HudRegionsTest 与 SkijaTrailGpuTest.cachedHudBlitSamplesUnitZeroAndRestoresActiveTextureAfterRebuild，客户端核对整张离屏像素、移动、缩放、透明边缘和帧耗时。

### 26.3 HUD 时间采样与分层复用（2026-12-26）

适用于 26.3 Fabric 0.19.5、API 0.161.0+26.3 及 NeoForge 26.3.0.16-beta。沿用第三阶段的 Skija 表面、区域与 GPU 交接，不增加 MC、加载器或图形 API 注入点。其余车道未传入 HudFrameClock，沿用原间隔判定。

基础层和延后绘制的岛各自维护下一次更新时间。正常按周期累加截止时间，保留显示帧取整造成的余量。迟到一个完整周期后从当前帧重新起算，单次请求不补画历史帧。muonium.skija.hudFps 表示平均重画目标，默认 60，最高 240，非正值仍走不节流路径。显隐边沿、Tab、换曲、歌词版本、暂停拖动、恢复、窗口像素与 GUI 尺寸变化可提前唤醒。暂停无持续动画且岛已移到独立层时，基础层可以在 1.5 秒稳定期后按最高 10 Hz 更新。未分层的岛与歌曲卡、歌词和频谱仍在基础层，不能假定任意扩展都能独立冻结。

SkijaHost 只在本轮 HUD 调度时取一个纳秒值。渲染时为对应图层安装时间步长，finally 恢复 RenderSystem 并撤销线程局部时钟。MuoniumPlayerEventHandler 在该作用域内不重复执行 Interpolations.calcFrameDelta。基础层组件用 HudFrameClock.positionMillis 从 CloudMusic.positionMsNow 首次取值，当前帧其余读取复用。画布之外不缓存该读数。准备态显示轨与实际播放轨不可互换。通知过期、下载、音频和网络仍用各自时间来源。

OpenGL 普通玻璃模式可复用 Skia 自管或宿主自持的顶层，保持完整 GL 状态快照。实时背景采集仍逐帧更新，不能为省采集成本修改用户的实时设置。Vulkan 纯 HUD 的最终合成版本在基础层或岛任一更新时推进，重画一层不强制重新绘制另一层。屏幕、电影、失败、窗口重建不能复用旧内容。上下文关闭时清空调度状态，由原宿主释放表面。既有 DX 路径不复用 GL 顶层。

验证用 HudFrameClockTest 的合成时钟、时间步长与采样边界，配合 HudRegionsTest、SkijaHudCacheTest 及真实游戏同装探针。性能比较应分开纯歌词、实时底图和普通底图，核对可见重画次数、暂停静止后岛是否继续更新，以及恢复或拖动当帧是否实际绘制。

### 缓存合成开销（2026-12-26）

26.3 Fabric Loader 0.19.5、API 0.161.0+26.3 与 NeoForge 26.3.0.16-beta 实测。沿用已核对的 GL 调用、Vulkan 混合通道与本树时钟，不新增宿主接口。GPU 时间戳对照只用于开发实验。局部合成的 GPU 中位耗时较低，运行中反复试画整屏缺少稳定的整帧收益，交付路径不分配查询池、不做自动切换。

HudRegions 在 reset 时清空面积。在 add 合并时逐个扣除旧矩形，最后只加一次合并后的包围框。size 只检查有效性、窗口尺寸和原有 75% 面积阈值，不按显示帧重复遍历。OpenGL 与 Vulkan 保持相同的区域判定。SkijaGlBlit 在已有 GL 状态快照内核对绘制帧缓冲、视口、颜色掩码、深度测试与写入、面剔除和混合开关，相同时跳过设置和恢复。裁剪框、纹理单元、混合因子和着色器的保护仍按原流程。没有跨帧缓存外部 GL 状态，不调整底图采集、分辨率、歌词时间或动画周期。

回归覆盖 HudRegionsTest、SkijaTrailGpuTest.cachedHudBlitSamplesUnitZeroAndRestoresActiveTextureAfterRebuild 以及 Gnetum 同装的四组客户端画面读回。对照开关与逐帧计数只放在开发探针。

### 私人 FM 唱片与调频刻度（2026-12-27）

共享 PersonalFmPanel 在渲染前按本帧内容宽高计算 FmLayout。页眉、歌曲和推荐模式行固定。分组场景行与最近推荐共享下方纵向 ScrollPanel，首项在排版前就给出展开高度。场景行保留独立的横向滚动位置，内容完全可见时滚轮交回纵向列表。QQ 不显示网易云模式，汽水使用自己的分组快照。

FmConsole 沿用 SPlayerStyle 调色和绘制。调频刻度只读当前 FM 曲目的播放进度。封面经 HomeSections.requestCover 和原封面服务加载，缺图时绘制日落封套，面板无需持有原生纹理。切歌时文字和唱片立即进场，旧图最多等新图 1200 毫秒。动画状态属于面板实例，原地重排时保留。切模式的请求结束后，即使返回同一首也应退出等待态。

封面和播放键对当前歌曲切换暂停。普通换歌使用 openOrRefresh。只有支持负反馈的当前 FM 曲目才允许通过碎心图标调用 skipCurrentAndRequestNext。喜欢仍走 LikeButton。验证用 PersonalFmLayoutStaticTest、PersonalFmModeStaticTest、SheetGlassCoverageStaticTest 和宽窄窗口离屏绘制。真实账号下的推荐、反馈和播放需另作客户端验证。

### 播放器统计页（2026-12-27）

共享 StatisticsPanel 在 ScrollPanel 排版前按本帧宽度测量所有分区。概览、图表和榜单各自换列，最后一项单独成行时占满整行。榜单按同行最多条目确定高度。点击与悬停共用 StatisticsGeometry.rankAt 和实际行边界，反馈动画不移动命中区。歌曲与专辑沿用代表曲目播放，歌手沿用历史搜索入口。

ListeningStats.snapshot(90) 在后台生成快照，客户端收到后由 StatisticsCharts 取得起始日期、每小时播放次数和最近七天收听秒数。小时分布沿用原始统计范围。记录不含可靠的音频格式，不按当前音质推算历史。热力图和七天图使用同一快照的日期，空白周格不显示读数。StatisticsMotion 从首次绘制有数据的页面开始按 SPlayerStyle.frameNanos 计时，定期刷新不重置进度。图表不持有原生资源，曲线与渐变绘制后当帧关闭。封面由原有服务和 RoundedImageWidget 管理。

验证用 StatisticsGeometryTest、StatisticsArtistUiStaticTest 和 ListeningStatsTest。离屏按宽窄布局检查跨月、空记录、悬停读数、长标题和榜尾，游戏实测另查真实封面加载、导航返回与播放操作。
