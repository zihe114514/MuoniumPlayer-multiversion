# MuoniumPlayer · GUI 渲染与文字显示约定

改动模组界面（`core/screens/**`、`core/rendering/ui/**`）前先读本文。

> 2026-12-13 核对。播放器顶栏「全局设置」由 `NCMScreen.openSettings()` 打开 `SPlayerSettingsSheet`。其中「编辑 HUD」通过各树 `SettingsHostAccess.openHudStudio()` 进入共享 `HudStudioScreen`。旧 H 键入口和 configskija 已移除。桌面歌词布局与渲染缓存见 [HUD 歌词与 3D 图集缓存](实现约定-HUD歌词与3D图集缓存.md)。

播放器灵动岛转场另遵守 [播放器灵动岛转场约定](实现约定-播放器灵动岛转场.md)，其中规定首开分阶段装配、速度连续和缓存资源拥有者。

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

## 播放器双布局接线修复（2026-11-26）

适用共享播放器 Classic / SPlayer 主界面，本次回归验证宿主为 26.3 Fabric。

- Classic 子实现通过 `addChild` 挂进真实控件树，父级递归输入、滚轮、tick 和透明度继承使用现有 `AbstractWidget` 契约。禁止只 `setParent` 后在壳里手动绘制；父级输入遍历不会调用那种代理的 `onMouseClickReceived`。
- Classic 主页和播放栏在绘制回调中取得父级实时宽高，原点为 `(0, 0)`；不再额外复制已继承的 alpha。主页异步 pump 保留当前页校验，以所挂载的 HomePanel 壳为页面 owner。
- 布局切换先登记请求，下一次允许重建的 UI 更新再关闭旧主页、递增宿主世代、作废导航请求、清理导航历史和转场快照，然后重新装配。请求尚未应用时，几何与输入按已装配的侧栏样式走，避免同帧混用新配置和旧控件树。
- Classic 侧栏提供可见的“切换至 SPlayer 界面”按钮；SPlayer 使用右上设置菜单的“主界面布局”。旧缩放按钮中键入口保留兼容。
- 账号头像首字按完整 Unicode 码点截取，孤立代理单元回退 `?`；不向 Skija 传半个 emoji 或扩展汉字。

验证依据：26.3 Fabric 编译与定向回归测试通过，包含实际控件子树的点击/键盘分发、尺寸/resize/alpha 和 Unicode 初字；客户端已重新拉起。游戏画面、两套界面互切、歌单/账号操作与重开效果由人工验收。未据此宣称其他版本、NeoForge、GPU 或完整游戏场景通过。

### 归属更正：侧栏与播放栏不是同一种宿主关系（2026-11-26 复查）

复查 Classic 底栏错位时确认，原始 `dev` 里两个组件的宿主关系并不相同，接入双布局时必须分别保留：

- **侧栏 `NavigateBar` 是 `basePanel` 的子控件**，用相对坐标：`setBounds(width, height)` + `setPosition(0, 0)`，透明度沿父子链继承，输入走 `basePanel` 的子树遍历。Classic 模式下 `ClassicNavigateBar` 仍作为 `NavigateBar` 的真实子节点挂在 `(0,0)`，不要移出子树单独渲染。
- **播放栏 `ControlsBar` 不是 `basePanel` 的子控件**：宿主 `NCMScreen` 每帧直接 `setBounds(x, y, w, h)` 给出**屏幕坐标**，随后直接 `renderWidget`。它内部大量使用 `center()`、`getParentWidth()` 这类相对布局，一旦被降级成某个面板的子控件，`getX()` 会把父级原点再加一次，整条播放栏随之偏移。
- 因此 Classic 模式下 `ControlsBar` 只做转发外壳：`classicDelegate` **不加入 `getChildren()`**，由外壳把 `setBounds` / `setAlpha` / `renderWidget` / 输入 / `onInit` 原样转给 `ClassicControlsBar`。判断是否嵌套的回归断言见 `PlayerUiRegressionTest#classicControlsStayAScreenSpaceRootSoThePanelOriginIsNotAddedTwice`。
- 内容区缓存的补绘遮罩：Classic 只补侧栏一条；SPlayer 另补顶栏与横跨底边的播放栏。`beginClip` / `endClip` 必须成对，Classic 分支不得在空遮罩上多调用一次 `endClip`。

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

Classic 和 SPlayer 共用 `HomeRecommendations` 与 `HomeRequests`。每个推荐来源持有一份进程内页面缓存和一个可发布结果的请求。后台执行音源调用，锁内只管理状态，客户端回调再次检查来源、发布顺序和页面代次。列表只读，内部歌单对象仍按原有模型管理。缓存不持有 Skija 资源。关屏解除订阅，清空待建卡片，其他页面仍可接收结果。会话变化时使对应来源失效，活跃页面在下一次更新中重新订阅。失败页不覆盖已缓存的可用部分，未完整结果可在后续订阅时补取。

首个请求的发布时限为 120 秒。无缓存时中途加入的页面单独等待 20 秒。超时或账号切换撤销对应发布权，底层网络调用仍可能持续到音源自己的超时。保留客户端按帧创建卡片的预算，渲染和纹理的创建、释放仍归原有宿主。见 `HomeRequestsTest`、`ScrollPanelTraversalTest`、`PlayNextLedgerTest` 和[多版本性能报告](审查报告-多版本渲染播放与AUTOMIX性能-20261214.md)。
