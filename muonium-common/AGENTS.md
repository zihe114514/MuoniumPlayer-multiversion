# muonium-common 共享层规范

## 3D 歌词世界合批（2026-12-27）

Vulkan 的 `DeviceLyricBatch` 只持有私有辅助纹理及数值，版本差异交给 26.2、26.3、26.4、26.4.1 的 `LyricDevice`。同帧借用的字形页和主目标在提交或取消后立即归还。两条路径共用 `LyricBatchMode`、顶点编码、颜色系数、花信掩码和退回条件。改材质格式时同时核对 GL 内置着色器和共享资源的 `lyric_batch`。

`core/lyrics3d` 负责采样、排版、辉光系数与 `LyricScene` 数值批次。`render/skija/GlLyricBatch` 仅在有当前 GL 上下文的渲染线程借用宿主纹理，在世界帧内完成消费。投影、视图为列主序 float 数组，保持 Java 17 和 1.7.10 无 IRC 构建。图集归宿主，私有 GL 对象由批次持有，同上下文心跳回收，退出前释放。新增样式需保留原宿主回退及透明混合顺序。

> 继承仓库根 `AGENTS.md`。适用：本目录 Java 源码、资源及测试。核对：2026-11-29。

## 1. 模块定位

本目录是九棵现代树、十八个加载器目标的**同一份编译输入**，没有独立 Gradle 构建。1.7.10 按其覆盖清单挂载，独立桌面工程按 [desktop/build.gradle](../desktop/build.gradle) 挂载播放器源码、界面与资源，独立提供窗口、输入和画布。

| 源根 | 用途 | 编译/执行宿主 |
| --- | --- | --- |
| `src/main/java/` | 版本中立 Java 主体 | 九树的两个加载器 |
| `src/main/resources/` | 共享字体/图形/配置模板等资源 | 九树的两个加载器 |
| `src/test/java/` | 共用 JUnit/静态守卫 | 九树 Fabric 子工程 |

Java 与资源由各 loader `build.gradle` 挂载；Kotlin 源根与构建接线已随 2026-11-29 去前置移除，不要再创建。

“共享”不是“所有代码都不许使用 MC”：已验证九树/双加载器一致的官方 API 可沿用。真正禁止的是加载器耦合、版本专属 API 和破坏最低车道的语言/库调用。需要接触易变 MC API 时优先使用现有 compat/宿主桥。

## 共享兼容性的判定（强制）

- 遵守根规范「API 与版本事实」：共享根由各目标挂载，**不等于它们的 MC/加载器 API 相同**。同一棵树的 Fabric 与 Forge/NeoForge 也必须分别核实。
- 只有对实际受影响组合核实了存在性、签名、访问条件和所需行为的调用，才能认定为可共享；不能靠官方名相同、代码相同或一个目标编译通过做结论。
- **统一的是项目自己定义的业务契约，不是外部 API**。各树 compat、各加载器宿主桥可以且应当采用不同实现；不得为了表面同文强行调用目标不存在的方法。
- Java 最低语言基线只约束语言和 JDK/标准库使用范围，不证明 Minecraft API 或 loader 行为兼容；第三方库也以各组合实际解析版本为准。
- 共享调用变化逐组合检查适配端。能力不等价时明确能力边界及经确认的降级路径；未确认就标为未确认，不用空实现、反射猜方法或吞异常伪造支持。
- 验收记录按「MC 精确版本 × 加载器/依赖版本」区分声明核实、编译、测试和实测；不得用 Fabric 的结果替 Forge/NeoForge 背书。

## 播放器与宿主的边界

跨 MC 版本复用与脱离游戏运行分别验证。播放器偏好只由 `core/settings/NCMPlayerConfig` 持久化。播放器与业务服务均直接使用它，禁止配置层反向调用界面。迁移时保留 ConfigPaths.PLAYER、JsonConfigStorage 的读写语义和原有键名。1.7.10 的 MuoniumPlayerExtension 单独维护，同步检查其引用。

`DesktopBoundaryTest` 用 Java 17 和空类路径编译可移植时钟、音频算法、输入、窗口契约、歌词模型及通用动效，歌词解析另加 Gson。向这些代码添加宿主依赖前，先把宿主操作移到调用方。新增可独立编译的功能时更新覆盖范围，不能用游戏类桩或扩大类路径绕过检查。配置的跨进程读写另由 `PlayerPreferencesTest` 验证。

独立播放器与游戏共同使用 NCMScreen 与设置弹层。游戏引导和 HUD 工作室通过 PlayerControls.Game 接入。音乐设置默认两端可用，纯游戏分类在 HudSettingsModel.build 中登记，游戏专属分组或条目标记 gameOnly()。不要在设置搜索另建名单。OpenAPI 由窗口所有者在扩展初始化前安装。现代游戏宿主的线程、窗口诊断和客户端标识由 GameOpenAPI 提供。独立宿主没有游戏世界，灵动岛的展示模型和可见性规则共用 IslandAmbientModel 与 IslandVisibility，采样留在宿主。

独立进程用私有资料目录和便携布局。旧凭据导入源、当前账号库及媒体目录都要跟随该进程的工作目录。不得将游戏账号或曲库复制到安装包。

### 歌词、播放监督和控件

- `core/lyrics` 持有歌词内容与格式解析。平台原始 DTO 仍归 `core/music/source`。不要混用两个 LyricLine。显示状态按组件实例持有。播放方发出失效信号，渲染方在自身线程消费，不从播放线程操作字体、布局或画布。
- AudioSample 的当前回调从命令入队持有到停止或正常完成。音频线程首次读取时发布该命令的 reading 状态。AudioPlayer 用 hasStartedReading 区分正在读取和仍在排队的命令，暂停和去重均需覆盖二者。禁止用短超时或跨线程观察空队列放弃暂停权。回归用 SteadyPlaybackTest 和桌面播放器实际暂停、恢复。
- `playback` 保持 JDK 独立。具体曲目观察由 PlaybackSupervisor 调用，设备恢复由 PlaybackOutput 接管。改变等待、重试、权限、锁和 AUTOMIX 写入权前重新核对线程约定。
- `core/rendering/ui` 的提示框与滚动条读 WidgetStyle，品牌图标接受绘制方法。Display、Mouse 与 ScaledResolution 的窗口采样由 GameWindow 实现 PlayerWindow。原有窗口和输入契约不因接口名称一致就认定所有版本已实测。
- 共享层禁止新增受检反向依赖。即使手工修改 shared.tsv 也不能恢复已退休的例外。不要用移动包名避开扫描。
- 主界面的键盘重复、按键与滚轮读取、公告返回目标走 PlayerControls。保持触摸捕获和弹层分派顺序。消费滚轮每帧只有一次。PlayerScreenBoundaryTest 还检查 class 文件中的游戏方法描述符，源码包名扫描不能替代它。

## 2. 依赖与语言底线

- 禁止 `net.fabricmc.*`、`net.neoforged.*`、`net.minecraftforge.*`、`cpw.mods.*` 的直接引用或反射绕行；加载器注册留外壳。
- 共享 Java 按 **Java 17** 的语法和 JDK API 上限写；不能在 26.3 用 Java 25 编译通过后就算完成。
- 本仓库已移除 Kotlin 前置与构建接线；共享层继续只用 Java，不引入 `.kt`、Kotlin runtime 或 kotlinx。
- 不因新语言接入改线程模型、引入协程/序列化框架或批量迁移既有 Java/Mixin。

## 3. 版本差异的正确放法

新增能力先区分三部分：

1. **业务语义/算法/纯数据**：放本目录，只保留一份。
2. **MC/窗口/渲染 API 适配**：放九树各自的 `compat/`，提供相同共享调用契约。
3. **加载器事件/生命周期/网络注册**：放 `<树>/<加载器>/src/main/`。

契约要求：共享调用的类名、方法名、参数、返回值、单位、线程、生命周期和降级语义保持一致；接口只暴露可跨车道理解的类型，不从新版本向共享层泄漏独有 MC 类型。必要时用已有中立 DTO/接口承接。

- 九树适配可以内部不同，但不能“方法同名、行为相反”。缺能力要明确无操作/失败返回或降级，不伪造成功。
- 不能为了一个版本差异回搬整个共享文件，也不能在共享层堆版本号分支或探测 loader。
- 现有树内留守类仍按守卫维护；收敛历史副本须单独评估其 API 与行为差异，不机械合并。
- Mixin 留树内并校验注入阶段与描述符；源码碰巧相同不构成共享理由。

### 3.1 全局设置与 HUD 工作室（2026-11-29）

- 设置界面只有一份，位于共享根：`core/screens/ncm/SPlayerSettings*`（应用内弹层）与 `core/screens/hudstudio/`（全屏 HUD 工作室）。入口是播放器顶栏菜单的「全局设置」，经 `NCMScreen.openSettings()` 打开；没有独立按键，也不是独立 Screen。
- `core/screens/hud/` 包含 `HudSettingsModel`、按分类定义条目的 `*HudSection`、`GuiPresetSettings` 与 `PresetSettings{Actions,Layout,Panel}`：它们是设置内容模型与模板预设界面，不是旧设置中心。不要按目录名把整个 `hud/` 当成遗留界面，也不要往里加回设置入口。
- 设置条目只来自 `HudSettingsModel`；弹层、设置搜索与预设域共用它。增删条目要重新生成 `HudSettingsInventoryTest` 基线并同步 `HudSettingsTaxonomyStaticTest` 的条数。
- 旧 Skija 设置中心（`configskija/`、`assets/muoniumconfigskija/`、`ConfigToastMouseMixin`、各树 `configskija/host/*`）、旧 HUD 编辑器与独立设置 MOD/ModernUI 的桥接已移除，不再在 `SharedLayoutStaticTest` 登记。`KeyMappingProbe` 随其唯一调用方一并移除。需要按键显示名时按实际调用方重新评估，不从旧代码恢复。
- 树内与设置相关的 MC 触点只有 `compat/mc/SettingsHostAccess`（四个静态方法，九树同名同签名）。共享 UI/model 不直接注册 loader 事件、不另建渲染上下文；入口线程、调用阶段和资源释放按实际调用链核实。

- 并行用户的 `26.3/src/test/.../WorldBillboardCanvasPictureCacheTest.java` 只引用本树包可见内部 API `WorldBillboard.CanvasPictureCache`；其他六树当前未定义该类型。该测试检查 Picture/纹理对象身份、像素尺寸和失效规则，按版本差异测试登记 OPTIONAL_TEST；不是直接调用原版 MC 新 API 的证据。本轮只读确认归属，未执行或改动测试，不计入设置中心验证成果。

2026-12-28 补充。全局设置的分组索引和主题、样式、速度预览均在共享 `core/screens/ncm`。控件按条目模型给出的可见性、锁定原因与可选值绘制。标题和开关借用音效工作台的绘制逻辑，各弹层独立持有画笔、派生字体和时钟。退出或宿主关闭时释放，不让上一页继续响应输入。当前约定见[全局设置弹层](../docs/实现约定-内置Skija设置中心.md)的首节。

### 3.2 播放队列与封面流（2026-12-13）

- `PlayNextLedger` 以插入副本区分每次排队，编辑范围仅限当前曲目之后的连续待播段。显示角标才按音源身份或换源配对匹配。换源时每个待播位置独立迁移，不能让多个位置共用一个替身对象。
- `CoverflowOverlay` 与 `CoverflowAlbums` 由共享根提供。封面流和主播放器各自只将 `playerFadeSpeed` 用于整屏转场。屏幕回调、键鼠与绘制仍走版本桥。后台完成分组后在客户端校验本次加载，关屏和重新打开都作废旧结果。
- `AnimationSpeedStaticTest`、`PlayerFadeSpeedProbeTest` 已收为共享测试。调整职责时同步检查这两组、`SharedLayoutStaticTest` 和相关行为测试。

### 可选运行期入口

`src/runtime/java` 只由现代树通过 `gradle/player-runtime.gradle` 挂载到主包。此目录仍遵守 Java 17、零加载器符号和唯一归属。它负责已启动实例的会话、主包类环境和窗口回调交接。实际事件、映射和不同游戏版本的屏幕调用分别在外壳和 RuntimeHost。验证与移植规则见仓库根的「主包运行期接入与版本维护」。

## 4. 新文件与归属变更

### 4.1 日常新增版本中立文件

直接在本目录合适源根创建文件和共用测试。检查所有挂载根无同名路径/类，遵守最低车道，按根规范第 8.2 节选择验证组合。**不需要先在九树复制八份，再运行迁移器。**

### 4.2 新增树内留守类

先说明不能共享的具体 API/生命周期原因，并尝试将差异缩成 compat 方法。确需新文件时：

- 在 `SharedLayoutStaticTest` 对应 `REQUIRED_MAIN_JAVA` / `OPTIONAL_MAIN_JAVA` 或测试表登记。
- REQUIRED 表示每树必有；OPTIONAL 表示允许部分树存在，不是允许九树任意丢实现。
- 在 `tools/share-trees.py` 的 `REASONS` 记录原因；此工具当前被忽略，交付时说明本机改动是否纳入版本控制。
- 在对应版本/子系统规范写清存在范围、行为差异和验收；不要把历史迁移清单当实时登记系统。
- 修改守卫的理由必须是架构边界变化，不能只是“测试红了”。

### 4.3 将既有树内类收敛进共享

逐树比较代码与语义，先拆出 compat 差异，再移动成一份；删除各树副本，调整守卫和归属理由，验证所有车道。文件归属修改与行为重构尽量分开，不能留下双份定义。

## 5. 迁移工具不是日常检查器

`tools/share-trees.py` 是历史跨树去重迁移器。当前仓库已迁移完成：

| 子命令/文件 | 当前含义与限制 |
| --- | --- |
| `classify` | 扫迁移前各树并写 `.scratch/share-snapshot.json`；不是只读命令，当前已有共享主体时会主动拒绝 |
| `apply --confirm` | 按历史底片搬运/删除文件并生成清单；不是日常新增文件或刷新清单入口，不运行来修测试 |
| `verify` | 对照本机历史底片检查迁移集合；会受后来新增文件/旧底片影响，不是当前布局验收的替代品 |
| `wire` | 会写各 loader 构建文件，依赖历史文本锚点；不是无副作用检查 |
| `SHARE-MANIFEST.md` | 历史迁移生成记录；统计与“存在树”可能过时，不手改统计、不宣称它完整反映现状 |

**日常权威**是实际 sourceSets、当前文件布局与 `src/test/java/com/muoniumplayer/SharedLayoutStaticTest.java`。不要重跑迁移或改写 `.scratch` 底片来掩盖归属错误。

## 6. 资源、线程和生命周期

- 资源按原始字节读写/比较/复制；禁止把 png/ttf/dll 等当 UTF-8 文本归一化。
- 共享、本树与外壳资源不能靠覆盖顺序解决冲突；版本专有资源留本树，loader 元数据留外壳。
- 共用测试使用 `ProjectPaths` 定位共享根/本树根；不硬编码工作目录、盘符或某树的 build 输出。
- 新增扫描守卫只针对 `.java`；仓库不再接受 `.kt` 生产源码。
- 音频、网络、渲染的线程所有权和异步发布沿用子系统约定；缓存/原生资源修改必须定义失效与释放路径。
- 对外字段/反射方法、持久化 key/default、缓存版本与协议字段按契约维护，不做无兼容迁移的随手改名。

### 6.1 重构期间的共享层检查（2026-12-16）

- 共享基础控件从调用方接收主题、时间、焦点与动作。页面选择数据源，决定提交、取消、保存和撤销。复用前先查现有控件、时钟和绘制函数。Widget 树与即时绘制可共用几何、状态和绘制，不强求统一宿主。
- 设置弹层与 HUD 工作室的共用颜色和设计像素归 `core/rendering/ui/theme`。宿主在绘制前从 `NCMTheme.settingsPalette()` 采样，控件使用本帧色板。共享层不反向读取页面状态或重复插值，缩放与布局差异留在各自宿主。
- 两页的开关、滑条、数值框、下拉菜单、取色器和动作按钮优先复用 `core/rendering/ui/control`。基础控件不读取设置模型。设置滑条的单位换算和写值后同步归 `core/screens/hud/SettingSlider`，提交时机、保存和撤销由宿主管理。
- 播放器弹层和一起听面板共用 `DialogWidgets` 的底板、卡片、描边与渐变，以及 `DialogText` 的图文对齐。按钮和未读点优先复用 `ButtonContent`、`NotificationBadge`。等高列表通过 `UniformRows` 计算可见范围，条目身份、滚轮消费、按键与退出通知归宿主。
- 设置与 HUD 工作室的定时补间优先用 `core.rendering.ui.motion` 下的 `Tween` 和 `SettingsMotion`。曲线表可共享，每个控件独立拥有补间状态。宿主传单调纳秒，时长用毫秒，不能拿时间戳的正负或零值表示未启动。
- 同一包的 `FrameDelta` 负责相邻采样差，`ExponentialFollow` 负责半衰期跟随。播放器绘制回调优先读 `SPlayerStyle.frameNanos()`，控件按原策略选择速度、到位阈值和长帧处理。业务超时与音乐进度沿用各自时间源。
- 播放器模态层在 PlayerLayers 登记，绘制次序与 ModalRouter.Id 输入优先级分别核对。按键、滚轮、触摸和关屏沿用同一路由。新增层补充返回、退场与释放测试，禁止再追加页面级模态名单。
- 在已有行为用例保护下逐个迁移入口。包移动与语义修改分开。输入路由、播放写入、设备和原生资源在交接期间各有唯一拥有者。按实际时间单位命名，写清后台结果何时作废。
- `SharedArchitectureTest` 随九树 Fabric 测试扫描本目录和一起听共享生产 Java。它检查基础 UI 与播放包指向页面包、基础 UI 指向播放包的新增显式引用。旧引用记录在 `src/test/resources/architecture/shared.tsv`，清除后同步删掉对应 edge 行。禁止直接用扫描结果覆盖清单。
- 从仓库根用完整 JDK 17 或更高版本执行 `java '-Dfile.encoding=UTF-8' muonium-common/src/test/java/com/muoniumplayer/testsupport/ArchitectureScan.java`。输出在根 `build/architecture/`。超过 600 行的文件、超过 80 行的方法按相对基线的增量审查，尺寸本身不判失败。测试实际执行时还写入各树 `build/architecture/increases.txt`。按职责判断是否拆分，勿为缩行压代码。
- 组件与页面测试优先验证输入、状态、输出及释放次数。固定时间用例不能用休眠代替。调整旧静态守卫前须有覆盖相同风险的测试，保留加载器隔离和布局检查。内部执行细则见仓库的《实现约定-共享架构与重构验收》。

### 存储边界（2026-12-24）

- 存储布局由共享层 StorageManager 解析，配置和用户数据通过 ConfigPaths、UserStorage 登记。业务代码不得自行拼接用户根、实例根或运行库路径。旧组件候选文件使用 ComponentStorage.state，校验后再复用。
- HUD 坐标、个人设置、主题、预设和歌单用明文 UTF-8 JSON。账号、Cookie、代理密钥及可能内嵌凭据的脚本集合走 AccountStorage，不混入普通配置备份。
- 迁移应保留用户已修改的目标文件。新布局及历史路径变动须补 StorageManagerTest 与迁移测试，涉及登录的进程级测试使用独立的系统用户数据目录。

### 组件与缓存（2026-12-24）

- 新增可下载组件通过 ComponentManager 登记目录提供者。默认网络传输传入与下载页一致的组件 ID，复用统一队列、断点和镜像校验。耗时校验只在后台运行，锁内复核现有文件后才可下载。受管文件删除须验证归属，不能递归清理用户选择的目录。
- 新增媒体类型时同步 MediaCache 分类、CacheManager 回收保护和 CacheGuard 使用锁测试。诊断结果不得直接授权删除。组件、凭据、个人配置和本地原曲不进入媒体缓存额度。

### 存储设置界面（2026-12-29）

- 入口保持 PresetsHudSection 的 presets 分类。配置模式和外部组件路径经 StoragePreferences 存在用户根的实例偏好文件中。系统用户目录不可用时，实例的 `config/muonium/storage/mode-v1.json` 只保存存储模式。安卓仅将已登记的登录信息和 Cookie 明文保存在当前实例的 `MuoniumPlayer/auth/android-v1/`，不共享、不导入旧凭据，不扩展到代理、GD 或 LX 配置。其他环境缺少系统用户根时仍停用账号读写。禁止从整合包自动采纳可执行组件路径。诊断与目录访问在后台执行，设置页只消费统计结果。用户主动选择的模式与目录下次启动生效。

## 7. 验收与交付

从仓库根执行：

```powershell
# 日常共享改动的默认验证，包含布局与加载器符号等守卫
.\tools\build-all.ps1 -Versions '26.3' -Task ':fabric:test' -KeepOldJars
```

`test` 不能覆盖另一 loader 编译，`build` 不能证明游戏内渲染、音频或 Mixin 成功。按根规范补运行验证，并逐项列明通过、失败和未运行范围。纯 Markdown 改动只需文档一致性校验。

## Windows 独立界面（2026-12-28）

九树在各自挂载的 MuoniumPlayerExtension.init 中登记本树 Display::getHwnd，调用时再从窗口线程读取实际句柄。设置只切换播放器和 HUD。RenderMode 的 host、dx12、vulkan 是本机键，兼容已有 renderBackend 和 dx12Fps。游戏后端与 UI 后端须分开记录，禁止重建游戏设备来实现界面切换。启动失败或驱动不兼容时保留游戏内路径。

只有登记了 HWND 来源的宿主可启用 DirectComposition。DxPresentation 在窗口线程管理代际、回退和关闭，CompositionWorker 独占交换链、Skija 上下文和本地 Fence。DxCapture 发布封口图层和不可变的运镜、播放时间及几何数据。仅在游戏线程访问控件、字体、音频对象和输入。不可拆分的 saveLayer 或路径裁剪保留原始录制。不要把游戏回调、借用的 GPU 图像或录制画布交给独立线程。HudFrameClock 的位置复用仅限当前绘制，独立时钟按速度有界外推。窗口重建、清层、丢帧和退出分别归还持有的图层引用。

OpenGL 游戏窗口的独立 DX12 模式由窗口线程的 DxGpu 采集实时纹理。只交接持有原生引用的 D3DDevice.Layer，独立队列等待生产完成再复制，读取 Fence 完成前 FrameRing 不可复用该槽。发布、覆盖、取消和退出都要归还引用，取消也须保留生产 Fence。单独验证普通录制、实时层、切换和窗口重建。世界歌词的资源与批处理不交给呈现线程。

ABI 4 起的 VulkanOutput 以 DXGI 适配器 LUID 创建独立 Vulkan 1.2 设备，复用三张 D3D12 共享纹理和两条时间线。窗口没有 GL 上下文时禁止读取 GL 设备信息。独立 Vulkan 不借用游戏 Vulkan 设备或队列。上下文的排空、Skia 资源释放、原生对象销毁按所有权顺序进行。GPU 私有纹理的帧若不能跨设备共享，必须退回游戏内合成，设置如实显示。切换时先停止旧代，退出后才对同一 HWND 创建另一个目标。

独立路径共用 `render/d3d12`、`compat/d3d12` 和 `render/skija/DxSession`。宿主保留本树的 SkijaHost、窗口注入或事件、图集适配。延迟合成树用 beginComposite，原本即时合成的树在单个真实帧末用 finishImmediateFrame。Vulkan 宿主先尝试交接封口 UI，再消费游戏侧世界歌词或不适用独立呈现的图层。尺寸变化、切换和退出需撤销外部图像提供者、清理玻璃和 HUD 引用并归还导入资源。

「渲染方式」由 RenderingHudSection 加入 HudSettingsModel。INFO 是只读动态说明。后端与帧率只通过 HudConfig.localSnapshot 保存及本机读档恢复，不写入预设或分享码。dx12Fps 为 -1 时取消独立界面的提交上限，缺失或 0 沿用启动默认值。所有限速点通过 RenderMode.frameIntervalNanos() 取得间隔。ABI 5 的即时提交仍等待交换链可用与上一轮 GPU 完成，静止时必须休眠。库打包和探针见[原生模块说明](../native/d3d12/README.md)。

非 Windows x64 平台只允许「跟随游戏」。渲染菜单保留独立后端名称，置灰并注明平台要求，鼠标、方向键和循环操作都不能选中。启动参数与旧配置同样受 RenderMode 的平台判断约束，游戏自身使用 Vulkan 不影响该判断。
