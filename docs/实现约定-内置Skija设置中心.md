# 实现约定：内置 Skija 设置中心

## HUD 工作室（2026-12-29 核对）

从「全局设置 → 编辑 HUD」进入共享 HudStudioScreen。原宿主桥、窗口输入倍率、布局轴和 HUD 绘制顺序不变。本次覆盖共享逻辑和 26.3 Fabric 离屏验证。工作室五个组件的右栏继续使用 HudSettingsModel 的真实条目。桌面歌词页聚焦 HUD 显示，歌词获取策略、音源顺序和全屏样式从全局设置调整。优先级列表不能在工作室中渲染为单个重置动作。

- **手势**　按下和释放按事件顺序处理，按住期间每帧使用当前指针。面板标题、工具条、滚动槽、编辑浮层与舞台分别认领整次按压。按下空白不在经过组件时重新抓取。舞台以按下时的矩形和缩放作基准，移动超过 4 个布局单位才开始拖动。Esc 回退本次抓取，未拖动时依次退出输入、取消选择和关闭工作室。
- **移动与缩放**　信息卡四角沿对角线等比缩放。桌面歌词四边与四角拉伸，按实际缩放换算为原始尺寸，拖动西侧或北侧时用钳制后的真实尺寸保持对边。灵动岛只纵向定位、水平恒居中，缩放只写相对挂高的差量。频谱底部固定，滚轮调高度。世界歌词在右栏调整，不提供屏幕把手。滚轮以指针为锚，120 单位一格，高精度增量按比例应用。
- **吸附与历史**　StudioSnap 为 X、Y 两轴分别比较屏幕与其它可见组件的边沿、中心及相邻边。8 个单位内吸引，进入 2.25 个单位内锁定，偏离超过 5.5 个单位脱离。按住 Shift 放开吸附。参考线直接使用目标坐标，在当前选框处留空。方向键每次移动一个布局单位。选中信息卡或桌面歌词后可直接选六个对齐位置。历史操作沿用 StudioLayoutHistory，同组件连续滚轮和微调按 360 毫秒合并，Ctrl+Z、Ctrl+Y 与右栏撤销和重做走同一入口。
- **动效与资源**　真实布局不带弹簧延迟。图标、工具条高亮、面板开合、指针焦点、抓取前轮廓、吸附节点、坐标和尺寸读数分别过渡。拖过工具条或面板时弱化遮挡。StudioSamples 在无真实播放内容时按当前布局画本地示意，不启动播放。右栏沿用设置的主题对比度、字体和工作台开关。StudioPanel 在当前页面内按条目缓存测量和折行结果，宽度、缩放或字体度量变化时失效。动作按钮仍重新测量动态文案。StudioTweens.release 在关屏时释放工作台画笔和派生字体。
- **复验**　StudioClockTest、StudioDragTest、StudioGeometryTest、StudioChromeTest、StudioPanelTest、StudioLayoutHistoryTest 及相关探针检查定位、对边、撤销、拖动捕获和缩放。离屏时使用实际控件和模拟指针，不将演示背景、视频编码帧率或界面探针对应为游戏实测。

## 控件反馈和效果示意（2026-12-29）

适用于共享设置弹层及 26.3 Fabric 离屏探针。输入仍从播放器转发到 SPlayerSettingsSheet，未新增宿主或加载器接口。

- 弹层、分组和控件用 useClickBounds 接收当前事件坐标。只有已绘制且仍可见的交互区可以命中。点击小样仅重播，不能穿透到整行开关。滚动后不可见的 SettingRow 通过 clearViewportHover 撤销上一帧命中。切页期间上一页保持只读。
- SPlayerSettingsGlyph 复用播放器的 IconGesture 和 IconParts。停留 70 毫秒或选中触发一次，停在图标上不会持续循环。标题、HUD 入口、搜索与分类都用设置帧时钟推进。分组标签依据实际分组锚点逐项出现。下拉框选定后旧文案退出，再显示新文案。
- ScrollPanel 的 paintScrollIndicator 只交给子类绘制。滚动范围、命中、指针捕获和释放仍归 ScrollInput.Bar。正文右侧由 SPlayerSettingsRail 用同一滑块坐标绘制刻度、当前位置和分组提示。提示用实际滚动位置，不提前显示目标位置。切页时清空提示。
- HudSettingsModel.Entry.motionSample 只标记可演示的值控件。选项和主开关可显式声明，滑杆按 HudSetting 匹配。与多选缩略图互斥。SPlayerMotionPreview 持有单行的显示时间，悬停 155 毫秒后演一遍，数值型小样主要在操作中出现。播放器的两种速度使用独立 PlayerIslandMotion 和 SPlayerRouteTransition。其他小样用 SPlayerSampleScene 将显示值映射为简化图形。示意不使用真实曲目、音频线程、相机、实体或外部纹理。画布只在绘制时借用，字体由设置弹层统一管理。
- 悬停短选项、移动下拉菜单焦点时，候选仅传给小样。Esc 和移开指针恢复已选项，确认才走原条目的写入接口。滑杆轨道的候选点和气泡共用 SettingSlider 的换算，右侧数字保留实际值。场景声学的强度档位调用 AcousticsSettings.setStrengthPercent。
- 复验使用 SPlayerSettingsMotionContractTest、HudSettingsTaxonomyStaticTest、HudSettingsInventoryTest、SettingsPinyinTest、ScrollPanelTraversalTest 以及 SPlayerSettingsRenderProbeTest、SPlayerSettingsSearchProbeTest。Windows 原生离屏检查需要将测试 JVM 的 muonium.ci.skipSkijaNative 设为 false。另设环境变量 MUONIUM_SETTINGS_BENCH=1 可运行静止帧采样。离屏结果不代表游戏帧率或实体触屏实测。

## 全局设置弹层（2026-12-28 核对）

本节适用于共享的播放器设置。以 `SPlayerSettingsSheet`、`HudSettingsModel`、`PlayerLayers`、`SettingsHostAccess` 和 26.3 Fabric 探针为准。下方旧设置中心的章节仅保留历史记录。

- 账号与音源沿用 security 分类。PresetsHudSection 定义平台动作和解析开关，SettingRow 共用搜索定位与分组动画，PlatformControl 把切换音源和打开表单的点击范围分开。账号资料和令牌不写入 HUD 预设。表单与设置共用 NcmSheet.DialogClock，首次入场与中途反向关闭沿用 SettingsMotion，表单页内按条目错峰。扫码页取码后展开左侧白盘，右侧步骤随取码、扫码和确认状态更新，窄窗口保留居中白盘和状态行。YouTube 同一表单可在 Cookie 与浏览器授权之间切换。Apple Music 保留多行 cookies.txt 原文，仅在用户点登录后提交。设置的账号列表不显示凭据。
- 从播放器顶栏的「全局设置」打开弹层。「编辑 HUD」和模板操作走原宿主桥。侧栏保留模型顺序，使用短标题与分段标签。分组索引只为当前有内容的组建立锚点。输入坐标、滚动位置和布局均使用播放器逻辑单位。
- 只有一项可选的渲染后端菜单仍可展开。条目通过 `restrictTo` 提供可用值与置灰说明，普通行和搜索结果共用下拉框。受限项不跟随指针或键盘移动焦点，也不触发保存。非 Windows x64 平台显示「跟随游戏」并隐藏独立渲染帧率。
- 筛选、正文和预设使用同一份条目声明。名称、描述、拼音和滑杆枚举名均参与搜索。输入时保留正文与滚动位置，点行内控件保留查询。方向键选结果、回车定位、Esc 逐层退出。下拉菜单用方向键选中一行后，移动鼠标才重新按指针位置选中。跳转后高亮 2.5 秒。尚未显示的条件项不参与搜索。置灰项在悬停和点按时显示模型提供的条件，不执行写入。
- 简短选项按宽度使用分段选择器。带 `Preview` 的 CHOICE 仍写原选项文案。图形选择器只画示意，灵动岛按实际可用样式名匹配。配色缩略图按模型提供的主题列表取色，复用主题选择的 setter 和平台可用性检查。控件不保存第二份配置。文案改动使用 `HudSettingsInventoryTest` 重新生成清单，同时比对去掉说明后的条目标识与分类数量。
- 「外观 → 主题与颜色 → 全局配色」与歌词快捷面板共用 `ThemeColorSource`。通过 `NCMTheme.setColorSource` 进入原有的过渡和存储流程，主题预设域仍保存 `colorSource`。封面色只作用于当前显示，选中卡片显示播放器实际色，其余卡片仍显示基础预设。没有可用色板时用当前主题。切换预设明暗时，哪怕封面版本未变，也要用新的明暗重算封面色板。测试覆盖直接切换、模板应用、换色和恢复自定义色。
- 工作台的标题、开关与弹簧通道通过 `WorkbenchControls` 和 `EffectsMotion` 复用。宿主读取 `NCMTheme.settingsPalette()`，只对当前帧做可读性修正。明暗变化由设置弹层在 280 毫秒内插值。底色在中间帧经过同一灰度，文字在此切换明暗以保留对比度。HUD 工作室使用同一组主题色和可读性修正。时间来自 `SPlayerSettingsMotion.now()`。速度预览独立使用 `PlayerIslandMotion` 和 `SPlayerRouteTransition`，不驱动真实播放器。滑杆只对显示位置补间，直接拖动按实际输入计算，提交时沿用原单位换算和保存路径。
- 联动刷新复用原控件，离页、锁定或隐藏时先回收编辑状态。搜索与联动刷新时按分组复用索引，保留横向滚动与正在运动的标记。旧页仅保留视口内已显示的行，脱离输入树后在正文裁剪内淡出。二次切换、尺寸或字体变化、退场完成、宿主关闭时丢弃。下拉和取色器退场不再处理旧选择。面板独占的两支画笔和派生字体由弹层在退场完成或宿主关闭时释放。主字体由 FontManager 持有。主字体对象或度量代次变化时清理派生字号，按新宽度重排。
- `SPlayerSettingsBackdrop` 在面板尚未完全展开时绘制整窗遮罩，展开后仅绘制圆角外侧的四个区域。阴影使用向外逐渐变淡的圆角轮廓，不保留背景快照。弹层仍使用 `DialogWidgets.dialog` 和 `DialogWidgets.background` 的输入与玻璃底板。关闭时遮罩与面板各自沿当前开度退场。
- 验证时在 26.3 Fabric 运行 `:fabric:test` 与 `:fabric:build`。Windows 离屏检查需在测试 JVM 显式传入 `-Dmuonium.ci.skipSkijaNative=false`。覆盖 `SPlayerSettingsRenderProbeTest`、`SPlayerSettingsSearchProbeTest`、`SPlayerSettingsMotionContractTest` 和设置清单、分类测试。游戏内另测首次打开、返回、搜索、HUD 工作室与模板预设，按组合记录结果。离屏与运行证据分开报告。

## 旧版实现（历史）

> **历史记录，2026-12-16 复核**　以下 H 键、configskija、旧配置服务与六个适配触点已于 2026-11-29 退役。当前入口为播放器顶栏菜单 → 全局设置 → NCMScreen.openSettings() → SPlayerSettingsSheet。编辑 HUD 经 SettingsHostAccess 打开 HudStudioScreen。设置内容共用 HudSettingsModel。当前归属见[共享层规范](../muonium-common/AGENTS.md)和[重构验收约定](实现约定-共享架构与重构验收.md)。下文仅保留历史设计和当时的验证记录。

> 核对：2026-11-24。适用：主仓七树/十四个 loader 目标的内置设置中心归属与接线。
> 事实来源：共享 `configskija/**`、七树对应适配源码、各侧 `build.gradle` / `muonium.mixins.json`、各树 `gradle.properties` 和 `SharedLayoutStaticTest`。本轮不新增或替换 MC API；以下差异是源码盘点，不是目标依赖声明或运行验证。

## 1. 当前边界

H 的设置中心直接内置在 MuoniumPlayer。UI/model/版本中立 host 在 `muonium-common/src/main/java/com/muoniumplayer/configskija/`，图标、语言、声音等资源在 `muonium-common/src/main/resources/assets/muoniumconfigskija/`。十四个 loader 沿用共享 sourceSets；`muonium-common` 不是独立 Gradle 模块。

正常路径不依赖 OneConfig/MuoniumConfig 独立 MOD、Compose 外仓、反射发现、远端清单或下载后重启。旧类名、资源命名空间和持久化 key 不单独证明仍有外部依赖；兼容数据的处置应查实际消费方，禁止因清理名字而破坏旧数据。本约定取代旧设置中心外仓 UI、自动下载和自更新流程；历史文件保留迁移证据，不作为当前接线入口。

## 2. 一份主体与六个适配触点

| 归属 | 路径（相对各 Java 源根） | 约束/留守原因 |
| --- | --- | --- |
| 共享 model | `com/muoniumplayer/configskija/model/**` | ConfigHost、Notifications、设置/历史/预设等模型与契约；按 package 放入 /model，不留包根副本 |
| 共享 UI | `com/muoniumplayer/configskija/ui/**` | ConfigView、页面、HUD、搜索与通知组件；不复制回七树 |
| 共享 host | `com/muoniumplayer/configskija/host/**`，排除下列五个适配文件 | 会话、屏幕、配置存储、业务服务、字体/绘制接合；复用既有 compat 与 Skija |
| 每树 REQUIRED | `com/muoniumplayer/configskija/host/WindowAccess.java` | GLFW/SDL scale、当前屏幕与 HUD 帧状态读取 |
| 每树 REQUIRED | `com/muoniumplayer/configskija/host/avatar/AvatarSkinAccess.java` | SkinManager/玩家皮肤对象及标识符、客户端线程与账号匹配 |
| 每树 REQUIRED | `com/muoniumplayer/configskija/host/avatar/AvatarTextureAccess.java` | DynamicTexture/NativeImage 读像素与 ABGR/ARGB 转换 |
| 每树 REQUIRED | `com/muoniumplayer/configskija/host/keys/NativeKeyAccess.java` | KeyMapping 分类、KEYSYM/KEYBOARD、GLFW/SDL 按钮编号 |
| 每树 REQUIRED | `com/muoniumplayer/configskija/host/sound/McSoundBackend.java` | 音效标识符构造及 MC SoundManager 播放接合 |
| 每树 REQUIRED | `com/muoniumplayer/mixin/configskija/ConfigToastMouseMixin.java` | MouseHandler 描述符、窗口句柄及鼠标后端；真实 package 为 `com.muoniumplayer.mixin.configskija` |

五个 host 适配与一个 Mixin 是逐组合维护的边界。代码相同只表示当前文本相同，不豁免对 Fabric 与 Forge/NeoForge 分别核实实际依赖声明、访问权限、线程和注入行为。现有头像 fallback 是源码行为，不能解释成旧车道永远不支持；未确认能力不能自行补空实现。

## 3. 源码差异盘点

下表仅列本次触点的源码形态。包名/方法名是定位证据，未核实的依赖声明和运行行为仍为未确认。

| MC | WindowAccess / 输入 / Mixin 源码 | 头像 / 声音源码 |
| --- | --- | --- |
| 1.20.1 | GLFW scale；mc.screen；options.renderDebug；KEYSYM / 字符串分类；onMove(JDD)V + onPress(JIII)V；getWindow() | 皮肤 local/resolve 当前返回 null；getPixelRGBA 经 fromAbgr；new ResourceLocation |
| 1.21.1 | GLFW scale；mc.screen；debug overlay；KEYSYM / 字符串分类；onMove(JDD)V + onPress(JIII)V；getWindow() | 皮肤 local/resolve 当前返回 null；getPixelRGBA 经 fromAbgr；ResourceLocation.fromNamespaceAndPath |
| 1.21.10 | GLFW scale；mc.screen；KEYSYM / Category.label；onMove(JDD)V + onButton(MouseButtonInfo)；handle() | SkinManager.get + skin.body().texturePath；ResourceLocation；getPixel |
| 1.21.11 | GLFW scale；mc.screen；KEYSYM / Category.label；onMove(JDD)V + onButton(MouseButtonInfo)；handle() | 同类皮肤接合使用 Identifier；getPixel；Identifier.fromNamespaceAndPath |
| 26.1.2 | GLFW scale；mc.screen；KEYSYM / Category.label；onMove(JDD)V + onButton(MouseButtonInfo)；handle() | Identifier / getPixel |
| 26.2 | GLFW scale；mc.gui.screen()；KEYSYM / Category.label；onMove(JDD)V + onButton(MouseButtonInfo)；handle() | Identifier / getPixel |
| 26.3 | SDL_GetWindowDisplayScale；mc.gui.screen()；KEYBOARD / SDL 按钮转换；onMove(JDDDD)V + onButton(MouseButtonInfo)；handle() | Identifier / getPixel |

`onButton(MouseButtonInfo)` 的源码完整描述符为 `onButton(JLnet/minecraft/client/input/MouseButtonInfo;I)V`。不得将表内缩写用于生成注入描述符；以目标组合实际 JAR 与访问配置重新核实。

## 4. 宿主接线与生命周期

- 各树客户端的 H 入口调用 `SkijaConfigScreen.openSettings()`；`SkijaConfigService.tick()` 驱动会话。HUD 后和屏幕后分别调用 `afterHud()` / `afterScreen()`；会话内部按当前屏幕分发全局 HUD/通知。
- 每侧 `muonium.mixins.json` 的包前缀是 `com.muoniumplayer.mixin`，`client` 中只登记一次 `configskija.ConfigToastMouseMixin`。源码统一位于标准 `src/main/java/com/muoniumplayer/mixin/configskija/`，声明包为 `com.muoniumplayer.mixin.configskija`，路径、声明和 JSON 前缀须一致。
- `SkijaConfigScreen` 复用 `ExtensionScreen` / 既有 compat 宿主；绘制复用模组 Skija 通路，不创建第二套渲染上下文。`ToastInputBridge` 的鼠标取消要求客户端线程，处理窗口、失焦及当前屏幕状态。
- 会话状态和资源载入由 `UiStateStore` / assets future 驱动；头像使用 worker 与客户端回调桥。新异步工作须保持账号/屏幕过期结果处理，不阻塞客户端或渲染线程。
- 关屏 `onGuiClosed` 释放 view 并调用 `session.removed`，该路径保存偏好、释放 ambience、取消通知输入，持久 HUD 会话保留。`SkijaConfigService.shutdown` 与 `ConfigBackdrop.close/clearTargets` 是退出及绘图资源清理触点；存在方法不能证明所有宿主已接入。改动资源拥有者、缓存或退出接线时须复核调用链。

## 5. 守卫与用户探针

`SharedLayoutStaticTest` 保留原有留守清单、重复定义、共享中立性与 sourceSets 等断言，另要求六个适配文件每树存在、共享关键入口存在、共享 configskija Java 包名与路径一致，以及两侧鼠标 Mixin 登记。不会将缺实现改成 OPTIONAL 或为通过而调高留守数量上限；现有上限由明确登记的清单推导。

用户已有的 `26.3/src/test/java/com/muoniumplayer/core/screens/hud/MConfigHudRenderProbeTest.java` 登记为 OPTIONAL_TEST 并留在 26.3：它依赖本树 Minecraft/Screen 构造及 Unsafe 单例夹具、Windows Skija 字体/raster 环境。它不启动游戏，但会写 PNG，实际渲染的是 `MConfigHudScreen.renderProbe`。本轮只登记归属，不执行或改写该探针，不将其等同于迁入 `configskija.ui.ConfigView`、真实 GPU 或游戏验证。

并行用户的 `26.3/src/test/java/com/muoniumplayer/compat/mc/WorldBillboardCanvasPictureCacheTest.java` 也登记为 OPTIONAL_TEST。只读依据是本树 `WorldBillboard.java` 的包可见嵌套类型 `static final class CanvasPictureCache` 及其 `matches(Object,Object,int,int)`、`store(Object,Object,int,int)`、`invalidate()`；其他六树对应 WorldBillboard 当前未定义该类型。测试直接检查 Picture/纹理对象身份、像素尺寸和显式失效。这是 26.3 宿主内部 API 契约测试，不能写成原版 MC 新 API 验证。本次仅登记归属，没有修改或执行该测试，也不将其计为设置中心验证成果。

`tools/share-trees.py` 的 REASONS 同步记录六个触点和探针原因；工具及本文所在 docs 当前被 Git 忽略，本机修改不等于已纳入版本控制。历史 `SHARE-MANIFEST.md` 不手改，不运行 classify/apply/wire 来刷新布局。

## 6. 本次范围与证据等级

本轮仅执行 26.3 Fabric Gradle 验证，未启动游戏。实际结果（2026-11-24）：

- `:fabric:compileJava` 与 `:fabric:assemble` 通过。
- `SettingsNavigationTest` 三项通过：真实宿主分类 ID 唯一稳定、逐个点击全部 11 个分类绘制对应选项、分类前进/后退恢复滚动。
- `EmbeddedSettingsRasterTest` 通过，CPU 输出全部 11 个真实分类页；独立工具另输出 15 张夹具页面与 9 张 HUD 面板图。图片仅为离屏渲染，不能证明真实 GPU/Mixin 命中。
- 真实模型探针会初始化遗留宿主单例，因此通过 `ConfigProbeProcess` 放在独立测试 JVM，避免污染同一进程中的歌词设置和 `SharedConstants.api`。
- 整轮 `:fabric:test` 共 3,110 项：2,870 通过、239 跳过、1 失败。唯一失败为与本次设置中心修改无关的 `SkijaTrailWiringStaticTest.capablePortsKeepTheSameQuadPathAndRasterFallbackWhileLegacyMipStaysIntact`，其 26.3 源码字符串断言仍要求 `if (picture != null) return false;`。该类未被本任务修改；不能将整轮或 `:fabric:build` 记为通过。
- 仅执行 `:fabric:assemble` 得到主成品 `MuoniumPlayer-26.3-fabric-2.6.1.jar`。归档检查确认主 ID 为 `muonium`，包含内置页面类和资源，不含独立验收 MOD 元数据、OneConfig 运行类或 OneConfig suggests。
- 开发 `26.3/fabric/run/mods` 内已确认的旧配置 MOD、独立 Skija 验收包和旧主包均改名追加 `.disabled-skija-integrated` 保留，防止下次开发启动重复加载。

| MC / 配置来源 | Fabric 开发 Loader / API | 另一侧开发依赖 | 本轮验证级别 |
| --- | --- | --- | --- |
| 1.20.1 | 0.19.3 / 0.92.11+1.20.1 | Forge 1.20.1-47.4.0 | 两侧仅只读源码/接线核对；未编译、测试或运行 |
| 1.21.1 | 0.19.3 / 0.116.15+1.21.1 | NeoForge 21.1.249 | 两侧仅只读源码/接线核对；未编译、测试或运行 |
| 1.21.10 | 0.19.3 / 0.138.4+1.21.10 | NeoForge 21.10.64 | 两侧仅只读源码/接线核对；未编译、测试或运行 |
| 1.21.11 | 0.19.3 / 0.141.6+1.21.11 | NeoForge 21.11.45 | 两侧仅只读源码/接线核对；未编译、测试或运行 |
| 26.1.2 | 0.19.3 / 0.155.3+26.1.2 | NeoForge 26.1.2.126 | 两侧仅只读源码/接线核对；未编译、测试或运行 |
| 26.2 | 0.19.3 / 0.158.0+26.2 | NeoForge 26.2.0.72 | 两侧仅只读源码/接线核对；未编译、测试或运行 |
| 26.3 | 0.19.5 / 0.161.0+26.3 | NeoForge 26.3.0.16-beta | Fabric：编译/assemble 与设置中心回归、离屏图通过；全量 test 仍 1 项无关守卫失败；NeoForge 未构建；均无游戏实测 |

七树入口、关闭生命周期、十四侧 Toast Mixin 元数据已接线；Notifications 已移到 model 标准目录。其余六树及 26.3 NeoForge 的实际 API、编译及运行仍不能用本次 Fabric 结果代证。

### 2026-11-24 先前布局检查快照（历史结果）

- 十四侧 `build.gradle` 当时均静态找到共享 Java/资源 sourceSets；七树各有六个适配文件。彼时只有 26.3 两侧登记鼠标 Mixin，其他十二侧尚未登记。
- 独立 javac 以 `--release 17 -encoding UTF-8` 编译布局测试和 ProjectPaths，在 `26.3/fabric` 下执行 JUnit：15 项启动、13 项通过、2 项失败、0 项跳过。这是路径/归属续改前的结果，不是修改后通过证据。
- 当时失败为 Notifications 仍在包根，以及并行缓存测试未登记。前者本次只读看到已位于 `configskija/model/Notifications.java`，包根旧文件不存在；后者本次经实际内部 API 核对后已登记 OPTIONAL_TEST。这里只记录文件/登记状态，未重跑证明失败已消除。

### 2026-11-24 本次只读接线核对与待验收

- 七树 Toast Mixin 均已在标准 `src/main/java/com/muoniumplayer/mixin/configskija/ConfigToastMouseMixin.java`，声明包均为 `com.muoniumplayer.mixin.configskija`，旧错位路径均不存在。这是 Rawls 并行实现的只读核对结果，本次仅同步守卫和规范。
- 十四份 `muonium.mixins.json` 的 `package` 均为 `com.muoniumplayer.mixin`，`client` 中 `configskija.ConfigToastMouseMixin` 均出现一次；不等于编译、注入或运行通过。
- SettingsNavigationTest 的 3 项通过按用户报告登记；WorldBillboardCanvasPictureCacheTest 和 MConfigHudRenderProbeTest 均未在本次执行，不计为设置中心验证成果。
- 标准路径、归属登记与 Notifications 修正后的布局/统一 Gradle 验收待主 agent 执行；最终构建尚未运行，其他车道与 NeoForge 无新增测试结论。


## 7. 人工反馈修复（2026-11-25）

- H 的默认调用改为 `SkijaConfigScreen.openSettings()`，显式创建 `Navigation.Page.SETTINGS`，不沿用上次 HUD 页面记忆。`openHud()` 保留给页面内 HUD 工作室；显式 ModernUI 选择保留原桥接行为。
- `Painter.text` 继续以行顶为 y。控件标签改用 `TextBounds` / `textTopForCenter` / `textCenteredY` / `textCentered`；生产度量由 `HostTextRenderer` 使用与绘制相同的已缓存字体、字形和基线生成，HUD dp 包装按密度双向转换。段落、长文与标题的普通 line-top 契约不变。
- 设置页滚轮沿共享 `Motion.Scroll` 按墙上时间采样，反向输入可打断并立即转向，边界钳制；直接定位和滚动条拖动使用 jump。分类/页面使用不超过 220ms 的当前页淡入和 8px 轻位移，不同时复用旧页面实例渲染，绘制与点击共同使用布局坐标。输入焦点、过期命中与历史状态在路由边界清理/恢复，动画偏好关闭时定位直接生效。
- 播放时编辑器缩小的已确认调用链：`HudStudio → HudRuntime.render → MuoniumHost.renderHostHud → MusicLyricsWidget.renderEditorPreview → onRender`。经典歌词以前先 `cleanupRender()` 再 `endClip()`，前者的 pop 弹掉了裁剪层，后者无法再释放外层变换，最后遗留一层歌词缩放。现在先 endClip，再在 finally 清理歌词变换；Blossom 分支共用同一层 finally 配对。每个宿主预览另以 SkijaGfx 自身深度计数隔离，离开时恢复，不创建第二套 Canvas/GL。
- `HudPlaybackPreviewTest` 在子 JVM 内装配真实歌词绘制与无声播放状态夹具，不构建 AudioPlayer 或打开音频设备。经典/Blossom × 0.25/0.608/1.0/1.7 缩放后，断言原始 Canvas 矩阵、save count、SkijaGfx 深度均不变，再用真实 HostTextRenderer 绘制编辑器检查可用控件命中。它是离屏播放状态回归，不等于游戏实测。

本轮验证仅 26.3 Fabric；其余组合未构建、未游戏实测。历史记录已迁入 `muonium-common/src/test/config-probes/INTEGRATION.md`。

## 8. 内置资源瘦身（2026-11-25）

- 设置中心生产代码和资源分别由 `muonium-common/src/main/java/com/muoniumplayer/configskija` 与共享资源目录提供，不再有独立配置 MOD 工程或额外 JAR；离屏探针迁入 `muonium-common/src/test/config-probes`。
- 界面及旧 HUD 字体选项复用 `FontManager`、当前 UI 字体和 SkijaText 字体登记，旧 Minecraft 字体文件不再打包；旧选择值仍可读取，但不再切换独立字体外观。
- 两种主题的环境音共用一个短循环，界面打开、关闭、点击和滑条音效保留；原 Minecraft 环境音四首已移除，因此其曲目不再轮播。旧字形索引、语言、颜色贴图及未使用的旧 blur 资源也已移除。
- `EmbeddedConfigAssetsTest` 检查可用图标、保留的五个音频事件和被移除的字体/环境音资源；探针目录的字体与音效测试核对新契约。单树测试及离屏验证不代表游戏实测或其他组合通过。

## 9. 设置列表滚动（2026-11-25）

- `SettingsPage` 在每页保留最多 2048 项的折行结果，键包含原文、宽度、字号和粗体；文字超 2048 字符不进入缓存。每次页面或搜索结果帧开始时核对 Painter 实例与文字度量版本，字体热切换和主动失效经 `HostTextRenderer.textMetricsRevision()` 清空旧折行结果；选项值、可见性、布局宽度仍每帧按实时数据计算。
- 普通不透明设置行使用画布保存替代离屏透明层；被禁用或被锁定的行保留分组透明合成。保留既有滚动、动画、剪裁和命中区域计算。
- `SettingsHarness` 的 48 项长标题离屏夹具记录首帧和后续滚动帧文字测量次数，并验证动态标题、字体版本失效及禁用态透明层；它不是游戏帧率测试。
