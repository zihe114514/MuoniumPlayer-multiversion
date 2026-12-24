# 实现约定：AUTOMIX 交叉淡化曲线的执行路径（音频线程） 从 `.workbuddy/memory/MEMORY.md` 拆出来的常驻约定。改 AUTOMIX 的淡化执行、deck 链参数、
暂停/结束路径之前必读。 ## 一、曲线写入只有一份实现 `CloudMusic.writeTransitionFrame(fade, progress)`。监督 tick（`driveAutomixFade`）与 JSyn 音频任务
**都走它** —— 兜底帧必须与音频线程帧形状一致，两份实现会在交接的边界上产生跳变。 频率：`FRAMES_PER_BLOCK = 8` × `BLOCKS_PER_BUFFER = 8` = 64 帧 → 44.1 kHz 下 **≈1.45 ms / ≈689 Hz**
（对比监督 tick 的 10 ms / 100 Hz）。 ## 二、想「立刻生效」就必须直写端口 `UnitInputPort.set()` 会 `queueCommand()`，命令要到**下一个**块才由 `processScheduledCommands()`
抽干（`SynthesisEngine:380`）；而 `runAudioTasks()` 在同一次 `generateNextBuffer()` 的**更前面**
（`:331`）。所以音频线程上的 setter 必须用 `port.setValueInternal(v)`（`UnitBlockPort` 里是 public，
正是那条队列命令最终执行的动作）。 按这条走的：`SoundFile.setAmplitudeNow` / `setRateNow` / `setRateAndStretchNow`、
`AudioPlayer.applyAutomixFrame`。 **`setAmplitudeNow` 要一并同步 `amp` 与 `volume` 两个字段** —— `play()` 会用 `amp` 覆盖端口，
只写端口的话下一次 `play()` 就把音量打回去了。 ## 三、滤波器参数可以每帧发，但绝不许每帧清状态 `FilterLowShelf.resetTo` / `VocalDuckFilter.resetDepthTo` / `resetToneTo` 都会 `clearState()`，
那套重置只对「还没出声的 deck」成立。 每音频缓冲跑一次（≈689 Hz）会把双二阶的历史一直清零 → 带限中心永远收敛不了（听感上就是
「参数发了但没效果」）。所以 `AutomixDeckChain.setTargetsNow` **只调四个 volatile setter**，
**不是**基于 `resetTo` 实现的 —— 测试钉死了这一条。 ## 四、写入权交接 **纯增量交接**：tick 保留生命周期（暂停 / 恢复 / 结束 / 拆除），仅在
`now - fade.audioDrivenAt >= AUDIO_DRIVEN_WINDOW_MILLIS(40L)` 时自己写曲线。 这样「注册失败 / 抛异常 / 引擎没了」都只是**掉分辨率**，转场不可能卡住。 **任务按一次淡化注册 / 注销** —— 捕获引用会把已经结束的会话留在内存里（也留住了它的 deck）。 **暂停**：tick 每个 tick 只冻一次 `startedAt`，所以必须把冻结进度发布到
`AutomixFade.pausedProgress`，否则音频任务会在两次 tick 之间先冲出去、再被拽回来。 **结束竞态**：`activeFade` 先清空、再 `resetAutomixProcessing()`；复位走**命令队列**，必然排在
任何直写帧之后。前提是「计划在 p=1.0 的终值就是抹平后的值」——
由 `AutomixAudioThreadExecutionStaticTest` 用四个计划形状实测钉住。 ## 五、默认值与开关 - `AutomixSettings.DEFAULT_ENGINE = Engine.FOLIA`（2026-09-13 从 `LEGACY` 改过来）， `performanceMode` 默认 `false`，`enabled` / `modelInferenceStatus` 默认 `true`。 改默认值要同时改 `fromStored` 的 null 分支，否则老用户读不到新默认。
- 缺分析模型时在**本次启动第一次打开播放器**弹一次 `ModelInstallNoticeOverlay`。闸门是 `FoliaModelNotice.shownThisSession`（**纯内存、不落盘**，所以每次启动都会再弹一次）； `NCMScreen.onGuiClosed` 只丢浮层实例、**不清闸门**。测试 `ModelInstallNoticeStaticTest`。 ## 六、检测函数 / 谱面字段的单位契约 **这一节就是当年 bug 审计的结论要点**（完整四重证据已随历史文档清理，见 git 历史）： - `detectIntroEnd` / `detectOutroLanding` 返回**毫秒**（哨兵分别是 `0` 与 `-1`， 换算绝对时间点前**先判哨兵再相加**）；
- `FoliaTrackProfile` 的三个 `*Millis` 字段也是毫秒，可直接与 planner 的毫秒锚点比较；
- **动这两个字段的单位必须 `FoliaTrackProfile.VERSION` +1**，否则 `read()` 会原样复用旧缓存。

## 七、分析入口的去重与错峰（2026-11-29）

适用：`FoliaTrackProfiler.loadOrAnalyse`、`BeatPulseSource`、`warmPairSearchEnvelope`、
`AutomixEnvelope.scan`、`FfmpegAnalysisAudio.analyzeWhole`、`Music.getPlayUrl`、
`MusicAudioCache`。事实来源：2026-11-29 26.3 Fabric 实机日志
（`26.3/fabric/run/logs/latest.log`，14:54–15:04）。

**背景（日志实证）**：节拍可视化 `BeatPulseSource` 在每首歌起播后于 `BackgroundWork` 池
（`muonium-bg-*`）调 `loadOrAnalyse(deck, false)` 触发 Beat This!；AUTOMIX 的 arm 预备在
`muonium-automix-analysis` 上对 incoming 也调 `loadOrAnalyse(incoming, false)`。两条入口互不
知情，日志里每首歌的「推理未全开」成对出现（14:55:07 / 14:55:11、14:57:24 / 14:57:39、
15:03:51 / 15:04:08 …），**模型被完整地跑了两遍**。桌面路径一次是 Python 子进程，
超时预算 120 秒。

**现行规则**：

1. **profile 只去重、不排队**：`loadOrAnalyse` 以 `(文件 × 角色)` 为键，`IN_FLIGHT.add` 失败
   的后来者直接返回 `null`（调用方按「这次没有 profile」走既有降级）。刻意不让后来者等待：
   等待会把 `AutomixWork` 那条唯一的独占线程占住。
2. **节拍可视化让位交接预备**：`BeatPulseSource.readProfile` 要等歌曲播过
   `VISUAL_ANALYSIS_AFTER_MILLIS`（25 秒）才提交，且提交到 `AutomixWork` 独占队列；任务
   轮到自己时若 `AutomixWork.hasWorkQueuedOrLockedByOther()` 为真就放弃这一次（下一帧再问）。
   `hasWorkQueuedOrLockedByOther` 是给「已经占着那条线程的任务」自查用的——它对自身而言
   `isBusy()` 恒为真。
3. **包络预热错峰**：`warmPairSearchEnvelope` 只登记待办，由监督 tick 的
   `flushPairSearchEnvelopeWarmup` 在播过 `PAIR_ENVELOPE_WARMUP_AFTER_MILLIS`（8 秒）后、
   且排在所有 arm/预取之后才提交。它只服务于下一次交接，不该挤在起播高峰。
4. **长扫描分块让核**：`AutomixEnvelope.scan`（55 秒一块）、`FfmpegAnalysisAudio.analyzeWhole`
   （4096 帧一块）在块间调 `FoliaInferenceBudget.yieldToGame()`，与模型推理同一个让步点。
5. **取流在途合并**：`Music.getPlayUrl` 同一实例同时只解析一次，后来者等那一份；直链按分钟
   过期，所以**只合并在飞、绝不缓存结果**。首请求者被取消（以自己的中断位为准，因为解析器
   多把中断吞成返回 null）时其结果不作数，等待者回到循环顶重解析。锁必须惰性创建：
   Gson 经 `Unsafe.allocateInstance` 建 DTO 不执行字段初始化式。
6. **流式预取线程不在本次改动范围**：`RafFloatSample.PrefetchRing` 的线程优先级在 HEAD
   （991548d7）上**本来就是** `MIN_PRIORITY`。2026-11-29 的梳理曾把它误记为 `NORM_PRIORITY`
   并声称「降为最低优先级」，那是把工作区里未提交的改动当成了基线；本条只作订正，
   现行实现不变（环深 0.65 秒吸收调度延迟，见《实现约定-流式采样读线程模型》）。

**缓存侧**：`PROTECTED_RECENT_GROUPS` 从 6 提到 12，arm 好的牌在 `new AudioPlayer` 后
`MusicAudioCache.touch(file)`。HiRes 一首解码后 100–160 MB，上限 4 GB 时余量只有二三十首，
日志里出现过两秒内连续两次淘汰（15:02:06 / 15:02:08）。

**验证**：`MusicPlayUrlResolutionTest`（并发只解析一次 / 首请求者被取消时等待者重解析 /
Gson 实例不 NPE / 不缓存）；七树 `:fabric:test`。
## 八、交接的界面侧副作用：封面色板必须发布（2026-12-01）

`performAutomixHandover` 是**独立起播路径**：它自己写 `curIdx / currentlyPlaying /
session / player`，不经过 `prepareAndPlaySong`。凡是「这一首开始播」之后要成立的界面状态，
都得在这里各自补一次，**不能指望普通起播那条路顺手做掉**。

- **封面色板（2026-12-01 缺陷）**：`publishCoverColors(track.song)` 紧跟
  `currentlyPlaying = track.song`。漏这一句时，主动切歌/点歌后的第一首歌会整首沿用上一首
  的封面取色（3D 歌词渐变读 `CoverGradientColors`，频谱与主题读 `CoverThemePalette`），
  播完自动切下一首才被普通起播纠正。**为什么不会自己恢复**：下一首的封面通常已经被
  `preloadNextCover` 提过，纹理在、色板也在，交接尾部的 `loadMusicCover` 见纹理已在就整条
  跳过，而两个快照的 `set` 对空数组是静默忽略 —— 没有任何一处会把色板推上去。发布口统一在
  `music.cover.CoverColors#publishCoverColors(Music)`，覆盖普通起播、无缝交接、自动换源、
  外部镜像、直播接管和播放恢复。异步取色完成时由 `CoverColors.applyTo` 复查当前对象并补发。色板缺失时渐变端点
  走 `CoverGradientColors.clear()` 回到底色，绝不继承上一首。
- **销账**：`noteQueuedTrackStarted(track.song)` 同样只在这里，漏了用户排过的歌会一直挂在
  「下一首播放」账上。
- **歌词/封面/上报**：交接尾部一次性提交（`loadLyric` / `loadMusicCover` /
  `loadDynamicMusicCover` 与三家上报），都排在 `playing.set(true)` 之后、不阻塞出声。

**验证**：`CoverColorPublicationStaticTest`（五条迁移都发布、写口唯一）、
`CoverColorSnapshotTest`（set/clear 语义）、七树 `:fabric:test`。

## 九、手动选曲复用预备结果（2026-12-13）

七树共用 `CloudMusic.PlayThread`。`requestManualSelection` 只在下标、曲目引用、代次和队列修订号符合且播放牌已准备好、未预卷、未准备重新定位时接收预备结果。移交时清空 `armed` 并取消旧分析。只有尚无可用结果时才向 `BackgroundWork` 提交手动预备，避免第二次解析覆盖已接收的播放牌。

`tryManualSelectionHandover` 先核对原位置，再按对象引用找移动后的同一项。原项已被换源时，只允许已配对且实际用于解码的对象接管。自然推进和手动切换在交接时都要处理待播对象迁移和销账。此处不改变 JSyn 音频回调、淡化曲线或端口写入权。接线与行为分别见 `ManualAutomixSelectionStaticTest`、`ManualAutomixSelectionTest`、`QueueReorderIdentityTest`。

## 十、预备任务的取消与分析窗口（2026-12-14）

七树共用 `CloudMusic.PlayThread`。在待播账本锁内读取下一首和队列修订号，释放后核对房间计划。在 `PLAYER_STATE_LOCK` 内复核会话、队列和手动意图，登记本次预备任务。手动点播通过 `BackgroundWork.submitPlayback`，自然预备通过 `BackgroundWork.submitCancellable` 绑定具体任务。撤销时移除排队任务或中断该任务，禁止保留线程引用供以后打断。成功移交后清掉任务引用，原有播放牌与音频端口写入权不变。

`FoliaTrackProfiler` 读取单声道窗口后交给节拍和分轨分析复用。响度接受数组区间，短窗口首尾相同时只算一次。K 加权保留滤波顺序、400 ms 分块及门控语义。频谱消费者只在已有待取帧且无未完成任务时提交 FFT，音频回调只搬运采样。

桌面模型由分析工作线程通过 `FoliaRunner` 传递小端浮点平面，每次写入复用 64 KiB 缓冲区。输出重定向到临时日志，Beat This 等待 120 秒，HTDemucs 等待 180 秒。取消或超时后终止仍存活的子进程并清理临时文件，调用方恢复中断标记。检测到取消后跳过后续分析和画像写入。既有缓存键保持不变。

Java 与 Python 按 1,500 帧、两端各 6 帧的边界分块，右补齐量不能为负。音频外补零，重叠处保留最早块，有序强拍单向匹配最近节拍，等距取前者。见 `FoliaRunnerTest`、`FoliaAutomixNumericTest`、`BackgroundWorkTest`、`SpectrumCaptureTest` 和[多版本性能报告](审查报告-多版本渲染播放与AUTOMIX性能-20261214.md)。

## 十一、预备任务的排序与播放时钟（2026-12-14）

`BackgroundWork` 仍为低优先级的 1 至 2 个工作线程，不在提交线程执行重活。所有入队项均使用同一种可排序任务。排序值为序号减去优先偏移，普通任务为 0，自然预备为 8，手动选曲为 16。相同排序值时先执行较早提交的任务，运行中的任务不被抢占。只有最近的排队工作允许被越过，排队超过该距离的旧任务优先。普通队列仍不设硬上限，禁止同步等待同池工作。按需调用 `BackgroundWork.stats()` 可取排队数、活动数、累计启动次数、累计与最长等待纳秒数。无逐帧轮询或日志。

允许丢弃旧请求的时间轴编译与歌词加载使用 `LatestWork` 各自限流。排队请求被替换，正在执行的任务检查发布权，不能把要求完整执行的持久化写入放在这里。

`CloudMusic.getSnapshot()` 继续提供原有快照类型。`PlaybackSnapshots` 负责直播、系统媒体镜像、Spotify Connect 与本地状态采样，三条需外推的路径各持有独立 `PlaybackClock`。暂停、刚恢复、会话或曲目改变及明显跳转时重新校时。恢复记忆没有可用引擎时只读保存位置，播放牌和音频端口的所有者不变。测试见 `PlaybackClockTest`、`BackgroundWorkTest` 和[专项审查](审查报告-世界歌词调度与播放器拆分-20261214.md)。

## 十二、播放控制与交接所有权（2026-12-14）

本节细化第九至十一节。七树共享的 `CloudMusic` 保留原有对外入口，`PlaybackControls` 负责暂停、恢复、音量和跳转的路由与本地提交。相对跳转与绝对跳转合用 `seek`，先经过一起听拦截，直播不能定位，镜像交给对应来源。传入预期快照时须核对有效会话、歌曲和播放器。本地读头移动及 `onSeekApplied` 标记处于同一状态锁作用域，界面歌词和续播记录在锁外同步。淡化收尾仍在播放监督循环。

- 输出引擎已停止时，恢复播放只登记播放意图。播放监督循环原有的 500 ms 设备探测负责触发重建，重挂时按最新意图决定继续播放还是保持暂停。手动设备重载走独立 `PlaybackOutput` 队列，至多一项在执行、一项待处理。禁止在播放器状态锁内进入设备重建锁。
- `PlayThread.performAutomixHandover` 在状态锁内检查并取走预备牌。此时槽位已空，取消方不得再释放已取走的牌。`AutomixHandover` 决定普通计划、自然短交叠和手动交叠。非自然交接的剩余时间不足 400 ms 或已结束时沿用 700 ms 晚到渐变，手动与自然交叠沿用各自 1,200 ms。手动复用已分析的播放牌要重置原处理参数并回到曲首，即使预备期间关闭效果也如此。
- 读头定位及流式窗口预热在两把锁之外。回到状态锁后复核当前播放牌、会话与选择归属，暂停则归还预备牌。再在待播账本锁内复核队列目标。手动选择保留对象身份和换源配对规则，自然选择核对修订与预测下标。先写首块增益再发起播放，已经静音预卷且未暂停时不重复启动。只有接收成功才结束旧淡出、变更队列、新建会话、启动原有的淡化执行器。
- 失败时只清理本次拥有的牌，后到的选择保留。曲目历史、统计收尾、界面、封面和歌词调用位于提交锁之外。未改音频回调的生命周期或端口写入权。

重点检查 `AutomixHandoverTest`、`ManualAutomixSelectionTest`、`ManualAutomixSelectionStaticTest`、`PlaybackControlsTest` 和[专项报告](审查报告-播放控制与交接及商籁录制峰值-20261214.md)。

## 十三、内存曲目预备边界（2026-12-14）

仅内存播放下，已完成解码的渐进音频实现 AudioPlayer.openAnalysisAudio()，以独立 PCM 窗口供经典规划器和 Folia 常规启发式分析。下一首预备仍由低优先级 BackgroundWork 执行。解码等待和样本准备不进入客户端或 JSyn 回调。交接仍经过同一播放世代、队列修订与房间权限检查。取消排队传输会中断并回收 PCM。AUTOMIX 分析完成回调可能在取消调用栈执行，因此只从回调摘除遗留播放牌，并交由音频释放线程清理。

内存牌没有源文件。文件型 AutomixEnvelope、模型分轨、响度画像缓存与房间文件预分析不保证可用，采用既有启发式规划路径。未在真实游戏与房间实测。
## 2026-12-14 出场包络预热

CloudMusic 保留普通起播、手动交接和监督入口。PairEnvelopeWarmup.register 将待办键存入对应 AudioPlayer 的单个原子槽，成功换音频时清空。监督循环仍在其他预备后、复查接缝前调用 flush。未登记或播放不足 8 秒时不读取文件元数据。到点通过 CAS 取得待办，复查文件路径、长度和修改时间组成的键，失配则丢弃。只有在途扫描使用全局去重集合。提交异常由调用方清理，返回 future 后统一由完成回调移除，避免旧任务二次移除新登记。扫描仍经 AutomixWork，有效性校验与房间同步预备路径沿用原规则。此变更不涉及 JSyn 回调、规划参数或淡化曲线。守卫见 AutomixAdvancedModeStaticTest。

## 2026-12-16 · Windows x64 共用分离模型

- FoliaModelManager.stemKind 在全新安装时推荐六轨，只有旧四轨时继续使用旧模型，两者都存在时优先六轨。其他平台仍选旧四轨。Beat This! 仍负责节拍。安装提示、首次引导、设置、预热以及一起听的本地能力声明使用同一选择规则。旧四轨画像键保留 S，六轨用 6，两者不会相互覆盖。一起听不传输音频或分轨。
- FoliaStemSeparator 首先检查有无本机整曲缓存。只在后台核对内容摘要、模型前缀、容器布局、采样率和长度。按 44.1 kHz 的窗口起点定位，仅读出所需的鼓、贝斯和人声，复用 FoliaStemOnnx.evidence 计算阈值、时间戳和投影，进场侧按原格式生成单声道人声，出场侧不写素材。缓存读取仍需摘要校验，不是零磁盘开销。
- 未命中时按现有有界窗口分析，六轨取模型的第 0、1、3 路。桌面 HTDemucs 整曲与窗口共用一个推理信号量，AUTOMIX 最多等待 200 ms，超时不保存未完成画像，保留降级规划，后续可以重试。Beat This! 独立。仍走单次脚本的桌面路径以标准输出交付 JSON，Windows x64 分轨自 14.3 起使用下述常驻会话。
- 复查 FoliaMusicSeparatorTest、StageMixTest、VocalMaterialStaticTest、RoomPrefetchStaticTest、RoomAutomixStaticTest、ModelInstallNoticeStaticTest 和 FoliaRunnerTest。实际验证分离模型时须区分仅窗口推理、整曲缓存命中、节拍模型与真实房间交接。

## 2026-12-16 · 14.1 与 14.2 分块续分与同步试听

适用于七树的 Windows x64 本地四轨和六轨。输入要求本地或完整落盘歌曲。随身听开关关闭时可预制，打开时可边听边分。自动起播与渐进下载见下文 2026-12-17 更新。未就绪的位置保留原曲。播放器仍是唯一时钟，快速跳转不重启整曲任务。

- PortableStemCache 在本地以模型版本、源内容 SHA-256、48 kHz 总帧数和窗口号定位断点。每个 .stem 保存包含重叠区的 44.1 kHz PCM16 和覆盖文件名及数据的 SHA-256。临时文件关闭后原子发布。恢复检查长度和摘要，缺失或损坏的块才重算。源文件标识、大小和修改时间每块复核，整曲发布前再比对源摘要。取消或切歌保留完整断点，重新请求时由后台串行交接，上一项退出期间新请求仍可取消。整曲与断点共用 768 MiB 回收预算，临时写入的额外空间单独预检。超过一天未完成的专用临时文件在下次准备时回收。
- StemWindows 先恢复缓存，在本地脚本加载权重并通过标准输出发送 R 后才选择首个待推理窗口。模型和脚本要与 Java 同版。每个窗口开始前检查客户端发布的曲目进度，播放时前看半个步长，暂停时从当前位置开始。连续输入复用上一个窗口的源尾部，跨区间按帧丢弃解码结果，向后跳转可能需要从头解码。每次只推理一个窗口，当前窗口完成后才调整优先级。
- 每个窗口写入整曲 WAV 的绝对位置。相邻窗口都完成后合成重叠区，最终仍以整曲文件摘要命名并原子发布，成功后移除断点。AUTOMIX 仍只接受完整 WAV，其余时间沿用窗口推理及忙时降级。
- StageMaterial 在后台按需分配 48 kHz PCM 页。窗口起点向前对齐 147 帧以保持 160:147 重采样相位。相邻窗口共同决定的样本在拼接完毕后才经 volatile 区间快照交给两个混音器。播放端仅按块查询连续区间，不读文件、不调用模型。分轨不足时预留 960 帧淡出，至少半秒连续数据或可播到曲尾时再淡入。输出帧观测失效、混入其他音频等情况仍立即旁路。首次推理仍检查整曲内存预算，已生成的缓存按下文的播放窗口管理。
- 回归入口为 FoliaMusicSeparatorTest、StreamingStemsTest、PortableMixTest、StageMixTest。覆盖逆序补块、重复恢复、摘要损坏、源变更、重叠区边界、缺块回退和逐帧增益变化。真实推理与游戏内听感需分开验证。

## 2026-12-16 · 14.3 分轨会话与下一首预备

适用于七树共享的 Windows x64 分轨路径。模型、运行包和音频仍在本机，预热与预分轨均不触发下载。其他系统沿用原有 AUTOMIX 路径，不启用随身多音轨。

- 打开随身多音轨且没有当前素材时，若已开启自动分轨且有播放器，直接等待起播。其余情况下，StemLookahead 尝试在低优先级工作线程预热已安装的模型。StemSession 用同一把公平信号量串行服务随身听、世界舞台和 AUTOMIX。Python 导入运行时与 Java 校验权重摘要并行，收到 L 才加载模型，完成后回复 R。每次借用核对模型档位、权重和解释器的路径、文件标识、长度和修改时间。切换模型或文件变化时重建并重新校验。正常复用不重复读完整权重。
- B 处理普通窗口，T 处理本次请求的最后一个窗口并请求 ONNX Runtime 回收 CPU 临时内存。整曲保留 1/8 重叠，AUTOMIX 沿用双份单声道输入和 1/4 重叠，只取鼓、贝斯和人声。Java 负责证据计算与人声素材发布。缓存完整命中时不借模型。
- 只复用握手成功、没有未读结果的会话。每次复用先发送 P 并等待 R，2 秒内无响应则销毁旧进程并重建。取消、线程中断、单次初始化或窗口超过 120 秒时看门线程终止对应进程。空闲 60 秒、可用物理内存低于 768 MiB 或退出时释放。能取得物理内存统计时，后台六轨至少需 1408 MiB 可用，四轨至少需 768 MiB。此门槛仅约束预热和预分轨，用户主动分轨仍执行原预算检查。
- 「智能预分下一首」初始关闭，随身听需同时开启自动分轨，世界舞台仍可独立预分。当前 AI 分轨完成、已播放至少 8 秒、剩余 3.5 至 45 秒时，客户端每五个 tick 检查 CloudMusic 已经解码好的下一首。核对播放会话、队列修订、世代与下一项索引，排除一起听、手动选歌、仅内存和同源循环。后台只生成六轨前两块或四轨前三块，写入与 14.1 相同的 .stem，预备时不分配第二份整曲分轨 PCM。已知候选变更、切歌或关闭开关时取消，保留已发布的块。

### 2026-12-17 · 随身多音轨起播与偏好保存

- 在 Windows x64 上，客户端首次 tick 异步读取实例内 config/muonium/portable_tracks.json，保存总开关、播放时自动分轨、智能预分下一首和四轨或六轨选择。首次总开关关闭，打开后默认自动分轨。只有旧四轨模型时初始选四轨。修改后按顺序在后台原子写入，世界舞台临时使用六轨不改随身偏好。
- 开启自动分轨后，PortableTracks.tick 在绑定 48 kHz 双声道播放器且收到播放请求后启动本曲任务，首曲、手动选歌和自然切歌均无需命中预备槽。配置就绪前已开始播放的歌曲同样适用。缺组件仅提示下载，纯内存播放或无源文件时跳过。暂停恢复、取消分轨或返回双声道均不触发本曲重试。手动准备、重新开启或切换档位可重试。
- 随身听切歌按实际歌曲与模型校验整曲缓存和断点。同轨数沿用上首声场位置、音量和静音等控制，这些混音细节不跨进程保存。预备槽到新播放器发布之间通过 incomingForHandover 确认交接中的候选，交接成功或失败后均清空。世界舞台保留手动搭台和原有曲目边界，重新搭台可读相同断点。混音线程不参与预热、候选筛选和文件操作。
- 回归入口为 FoliaMusicSeparatorTest、StreamingStemsTest、EffectsWorkbenchRenderTest。真实模型另核对冷启动、重复借用进程号、下一首首块发布时间、完整区间、AUTOMIX 素材帧数、空闲释放与子进程工作集，不能据此推断游戏帧率。

### 2026-12-17 · 分轨缓存按播放位置读入

- 适用于上述 Windows x64 客户端路径。PortableTracks 用单工作线程 LatestWork 准备本曲，切歌先取消旧请求，队列只保留最新一次。分轨模型仍用原有进程和并发闸。播放位置以 48 kHz 原曲帧传给缓存，只有模型挑选推理窗口时才换算为 44.1 kHz 并按播放状态前看半个步长。
- 整曲缓存仍核对源文件和 WAV 内容摘要。超过 655360 帧的缓存由 StemPageCache 按位置读取。每组为 10 页，每页 16384 帧，首批最多两组，顺播保留上一组、当前组和下一组。每段向两端各扩展最多 147 个输入帧供 FFmpeg 滤波，换算回 48 kHz 后裁掉保护区。短曲沿用整曲解码。首次推理逐页写入，完成并发布 WAV 后复用当前位置的页，在下一次混音块交接时释放其余历史。不能把缓存常驻量当作推理峰值。
- 随身与世界六箱共用素材。合成线程在 playable 固定本块页表并更新所需组号。客户端 tick 调度一次后台预取，同一素材只有一个在途任务，目标变化则丢弃过期结果。跳转未命中时原声接管，沿用 960 帧过渡和半秒重新进入门槛。读取前后核对文件身份、修改时间和长度，缓存丢失或被替换时撤回素材并提示。切歌或退出该素材时取消尚未完成的读页，文件句柄只在后台读取期间持有。
- StreamingStemsTest 对四轨和六轨分别核对整曲解码与分页解码的逐样本结果，覆盖连续播放、跨页、反向跳转、曲尾、取消和文件被替换。性能对照使用 180 秒 FLAC 和重复拼接真实四轨推理结果的等长 WAV，在曲首和第 91 秒交替读取，跳过首轮 JVM 初始化。五次单线程准备的耗时中位数约从 760 ms 降到 319 ms，ThreadMXBean 记录的该线程分配量由约 69.75 MB 降到 3.08 MB。该测量只包含缓存准备，未计后续异步读页、模型子进程和游戏帧率。

### 2026-12-17 · 在线首播与再次播放

- Windows x64 玩家声源开启自动分轨时，首次客户端 tick 在设置就绪后安排一次后台内置 FFmpeg 预热。仅内存播放跳过。不会在游戏启动时主动加载模型。边下边播已收到播放请求且正在向磁盘缓存时，允许预热已安装的模型，等待本次传输通过完整性检查和文件发布，按实际解码帧数启动分轨。没有第二次下载。暂停期间不发起新的自动任务。
- 普通重播的输入是 48 kHz WAV。PortableStemCache 在受管目录里按同名压缩源和 mnat 清单寻找首次分轨结果。使用源摘要作为候选索引，核对实际文件内容、声明路径、大小、时间和分轨时间轴，命中时继续使用原压缩源，避免混用不同输入的断点。未命中沿用已有 WAV 键。原有整曲分轨和断点的摘要验证仍然执行。
- 26.3 Fabric 离线播放器探针以本机 HTTP 提供一段 18 秒 FLAC，模拟发布延迟，首次播放完成四轨分离，换成已解码 WAV 再次播放时复用同一份结果。另在两个新 JVM 中单次对照，同一缓存直接读取约 2781 ms，预热完成后读取约 190 ms，后台预热本身约 2480 ms。若在预热完成前点播，仍可能需要等待。保留长度和修改时间、替换压缩源首字节后 AUTOMIX 拒绝命中，恢复原字节后重新命中。探针使用模拟输出设备，未覆盖游戏内音频、在线服务或六轨模型推理。

本机离线复查采用两首缓存歌曲的 19 秒和 22 秒片段。以 48 kHz 的 912000 帧和 1056000 帧为完整区间，依次执行第一首整曲分轨、第二首的 4 秒 AUTOMIX 分析、预分开头、恢复并完成第二首，检查整个序列只有一个模型子进程。两档的 AUTOMIX 均得到 176400 帧 float32 人声。第二首从进入 prepare 到首段发布，四轨约 51 ms，六轨约 108 ms，不包含提前计算和播放器交接。六轨子进程峰值工作集约 1093 MiB，末块回收后约 318 MiB，空闲约一分钟退出。以上是单次记录，受并行构建和系统负载影响。

另以真实解码的两首歌和模拟输出设备检查切换，在预备槽清空与新曲发布之间插入多个 tick，确认队列修订能使旧候选失效，同一个播放器接棒后保留声源位置、静音和增益。强制终止自建模型子进程后立即再次借用，P/R 探活能淘汰旧管道并重建。该检查没有启动 Minecraft 或实测扬声器听感。

## 监督循环与自然交接（2026-12-17）

共享 `CloudMusic.PlayThread` 在 `waitForPlaybackCompletion` 校验会话和设备后，经 `observePlayback` 更新歌词、检查输出恢复、报告收听及记录续播心跳。消费跳转后的淡化取消标记仍早于 `automixPlayback.tick`。手动选择、手动下一首、预备与接缝判断先于自然交接。

`advanceNaturalSelection` 在监督线程返回 `NaturalStep`。WAIT 走原有 10 ms 等待，中断后恢复中断标志并退出。RETRY 用于持锁复核时发现选择已被替换，直接重读。STOP 交回原有完成处理。HANDED_OVER 由监督循环设置交接标志并返回。无缝关闭时保留下一首预备，禁止提前 1,200 ms 截断当前曲目。静态顺序与行为复查见 ManualAutomixSelectionStaticTest、AutomixAudioThreadExecutionStaticTest、AutomixHandoverTest。

## 2026-12-17 播放预备与交接的职责

共享播放线程按现有次序安排私人 FM、AUTOMIX、自然切换和音频预取。核对入口为 CloudMusic.PlayThread、music.preload.PreparationSchedule、music.preload.AudioPrefetch 和 automix.playback.ArmPreparation。播放位置决定何时有资格启动，墙钟控制重试。未知或无效时长不触发预备。

| 任务 | 首次可用窗口 | 重试与让路 |
| --- | --- | --- |
| 私人 FM | 播放满 5 秒或进入交叠加预备提前量 | 每曲最多 3 次，间隔 15 秒，队列修订不补充次数 |
| AUTOMIX | 播放满 10 秒或进入交叠加预备提前量 | 最多 3 次，间隔 20 秒，没有候选时停止尝试，队列修订后重算 |
| 自然切换 | 满 10 秒，或距曲尾不超过 30 秒 | 最多 4 次，间隔 5 秒。预取尚未结束时等待尾部窗口 |
| 只下载音频 | 播放满 3 秒，磁盘缓存模式下符合预取条件的曲目 | 60 秒内不重复探测，缓存未命中后才计入最多 2 次的解析预算 |

启用 AUTOMIX 且仍有尝试次数时，自然切换与只下载音频都让路。换曲重置全部窗口。队列修订重置受下一首影响的窗口，原队列锁和播放状态锁的先后关系保持不变。

音频预取使用共享后台池，撤回时不强制中断正在进行的下载。任务开始、缓存未命中记账和地址解析后均检查有效性。AUTOMIX 预备任务沿用独占取消和分析结果释放路径。JSyn 音频回调不参与以上调度。

回归运行 PreparationScheduleTest、AudioPrefetchTest、YouTubePrefetchStaticTest、ArmPreparationTest、QueueReorderIdentityTest 与 ManualAutomixSelectionTest。真实房间同步、音源限速和设备输出需另行实测。

## 2026-12-23 手动切歌与自然预备的等待边界

共享层 CloudMusic 以单调时钟从创建选曲请求计时。手动点歌使用最多两个独立工作线程和一个排队槽，撤销只取消该任务。后台预载仍用原池。播放监督循环检查当前请求，90 秒仍无结果、任务结束未交付或预备牌失效时走原失败回收，不允许旧结果覆盖新请求。已备好的曲目等待用户恢复时不自动起播，底栏播放键可恢复原曲并继续交接。整曲下载在读块返回时检查 180 秒预算和 45 秒不足 16 KiB 的低速窗口，单次阻塞仍依赖传输层超时。回归见 PlaybackPresentationTest、MusicDownloadCancellationTest、BackgroundWorkTest 和 ManualAutomixSelectionStaticTest。

## 2026-12-24 选曲接管、连续切歌与任务撤销

范围为共享 CloudMusic.PlayThread、SelectionSignal、PlaybackTransfer、PlaybackWarmup、AudioPrefetch、ArmPreparation 和 BackgroundWork。26.3 Fabric 是本轮回归车道。没有新增加载器符号或音频回调中的磁盘、网络操作。

- 监督线程最多按 10 ms 节奏维护淡化和进度。手动请求、播放结束、预备成功和失败发出可保留的唤醒信号，取消中断仍保留。普通手动首击立即提交；若上一个尚未准备好的请求距本次小于 24 ms，只更新目标和预览，等最后一次输入满 24 ms 再启动。等待不占用选曲工作线程。已就绪或可接管的工作走直接路径。
- 尚无活动播放牌的首次起播中按上下曲时，撤销旧所有者。替代线程使用原队列和选中下标，续播偏移为零，起步前留 24 ms 合并窗口。下一次切歌从待选位置计算，自动预备牌已取走但还未提交时也保留临时位置，代数或队列修订不符的旧位置不可复用。
- 普通自然预备按会话、队列、位置、曲目对象、修订与音质匹配。匹配时转交原任务或曲首已预热的播放牌。重复的同位置点歌以最新歌单副本为准。只提升还在排队的工作；运行中的 Future 不重复执行。AUTOMIX 限定在解析、下载、解码至分析领取之前接管，领取后仍保持独占。已进入预卷的牌不能直接从中段起播。预备放弃时，只有仍持有请求的手动选曲能重新走普通准备。
- 静默预取只向同一对象、音质及有效代数的手动请求交还文件结果。等待不持有工作线程，不跨请求保存 URL。共享预取仍可完成；接收端在后台复核当前缓存、权益键与 PCM 有效性。失效或失败重新走正常解析路径。
- 播放状态锁内只做选择、取消标记、领取和最后提交等控制动作。手动封面预取移到监督线程锁外，静音候选由已有回收线程停止并关闭。已出声或有预卷的牌仍先止声。播放牌启动前后继续校验所有者，提交前保持原队列与原曲。房间和外部镜像仍走既有控制门禁。
- PlaybackTransfer 绑定独占工作，退出作用域恢复前一个绑定。撤销向 FFmpeg 的令牌发信号，已取得的专用下载流由后台关闭，重复关闭只计一次。连接建立、第三方地址解析与不响应中断的提供者仍可能等各自超时。下载进度按代数发布，旧下载不能取消后一轮进度。静默任务不占用可见进度槽。

回归覆盖 ManualAutomixSelectionTest、PlaybackTransferTest、BackgroundWorkTest、AudioPrefetchTest、PlayUrlRequestsTest、AutomixHandoverTest 和共享静态守卫。真实扬声器延迟、弱网和多端同步需要单独实测。

## 2026-12-24 第五阶段 · 下一曲调度与交接

适用于共享 CloudMusic.PlayThread 和 PreparationSchedule。QueueNavigation.preview 是普通预备、AUTOMIX、下一首音频、封面和歌词的共同预测源。遵守插播、列表末尾回绕、单曲循环和个人 FM 约定，随机模式尚未洗出的下一轮不提前猜。交接和首次起播均在短暂稳定后预加载下一首展示资源，队列修订后重新预测。原有房间计划与控制权限保持不变。

普通预备与自动分析继续互斥，沿用原冷却和尝试上限。除原窗口外，按最近成功的预备耗时在正常速度下约 3 至 7 秒后尝试提前准备。已进入曲尾、倍速播放或短曲目可提前。当前仍在渐进取流时，只有磁盘模式且剩余缓冲足够才放行。至少 25 秒播放余量且最近约一秒素材的解码供给速度达到实际速度的 1.5 倍，或者已覆盖声明时长且仍有至少 6 秒余量。此处衡量解码后供给速度，不代表网络连接的额定带宽。预取时不另开第二张播放牌，匹配的普通预备可以接管仍在下载的 Future，手动选择也能再次接手。已准备的牌沿用原有会话、歌曲对象、下标、修订号及音质校验。修改音质会重开预备窗口。

正常自然交接沿用原有曲尾判断。上一首已结束或普通自然切换未启用 AUTOMIX 时，下一首先写入单位淡入增益，不启动额外的淡化时钟。原音量、响度归一化和处理链仍由播放牌控制，旧牌完成统计后异步释放。启用自动混音且仍有可交叠时间时保留原计划。该实现仍经过监督线程与音频队列，不承诺采样级无间隙。

连续点击在 24 毫秒内仍沿用原合并策略。两次连续替换未完成的目标后，若相邻操作间隔为 24 至不足 135 毫秒，非本地目标先探测完整缓存，未命中时才把取址留到间隔加 15 毫秒、最多 145 毫秒后。等待从点击时起计，未占用选曲池。当前歌曲结束可提前唤醒。已取得的预备牌、在途移交和正常单击沿用直接路径。

验证入口为 PreparationScheduleTest、ManualAutomixSelectionTest、AutomixHandoverTest、PlaybackPerformanceTest、ProgressiveQueueTest。手动连按探针使用受控阻塞的假音源，不能用于推断真实网络起播耗时。

## 2026-12-24 持续播放与引擎登记

适用于共享 JSyn 及 processing.sound 代码。按 SynthesisEngine.generateNextBuffer 的原顺序生成，每块仍为 8 帧，每次写出 8 块。ScheduledQueue 在锁内维护下一时间戳，合成线程仅在命令到期时获取队列锁。双声道使用同序交错写入，其他布局沿用通用循环。UnitGenerator 在端口注册时按命名表顺序保留上游输入。重复注册同名端口需重建输入顺序。getPorts 交付可变视图后沿用原表遍历，确保外部移除端口后仍能正确拉取。反馈环的帧号检查、输出观察与完成屏障顺序不变。

Engine.stop 先提交断线，再主动注销该来源。非音频线程发出的断线命令可能尚在队列内，不能用 isConnected 的旧值决定是否释放登记。合成器与宿主各自的登记采用并发集合。重启时清理登记，播放同一实例时重新加入，已排队的命令仍由原线程按序消费。此注销只影响登记，实际信号连接仍由端口命令处理。

FilterLowShelf 与 VocalDuckFilter 仅在当前值和目标值都处于直通时略过平滑系数计算。帧数改变时重新计算平滑系数，分频系数沿原采样率初始化，增益、历史清理和对输出的运算顺序维持原契约。验证入口为 SteadyPlaybackTest、AutomixAudioThreadExecutionStaticTest、AutomixHandoverTest 和音效测试。离线引擎统计不含真实游戏、声卡驱动及图形负载。

## 2026-12-24 手动交互与输出队列

共享层 PlaybackControls 完成暂停或恢复后唤醒播放监督线程，记忆快照在释放播放器锁后捕获。跳转沿用原有交叠收尾标志并唤醒监督线程，音频端口仍由原所有者写入。AudioSample 以当前排队命令的回调身份过滤已被替换的完成通知。暂停中只 cue，播放中才 jump，进度末端按采样帧边界限制。

连续手动请求覆盖尚未完成的请求时，关闭 AUTOMIX 的普通交接采用 180 ms。启用 AUTOMIX 和普通单次交接保留原策略。手动交接时若上曲已结束，直接以完整增益开始，不启用需要淡化过程恢复的入场滤波。自动分析计划迟触发仍走原有策略。

OpenALAudioDevice 只对 JSyn 音乐流启用 OpenAlPcmSink 的排队上限。写入方把环形缓存、传输中和设备排队帧数合计，正常预算按 100 ms 向上取整到 1024 帧块，至少 5 块。每次观察到驱动耗尽后重启增加 2 块余量，最多增加 8 块，受原物理容量约束。计数沿用 sink 生命周期，重建 sink 后重置。等待沿用原状态锁与停止、清空、关闭通知，不在交互线程清空 PCM。多声道直出等其他写入方保持原容量。验收入口为 AutomixHandoverTest、OpenAlPcmSinkTest、ManualAutomixSelectionStaticTest 与 PlaybackControlsTest。
