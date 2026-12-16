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
  `CloudMusic#publishCoverColors(Music)`（五条起播迁移：普通起播、无缝交接、自动换源、
  外部镜像、直播接管），封面提取完成时由 `MusicCoverService` 补一次；色板缺失时渐变端点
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

七树共用 `CloudMusic.PlayThread`。在待播账本锁内读取下一首和队列修订号，释放后核对房间计划。在 `PLAYER_STATE_LOCK` 内复核会话、队列和手动意图，登记本次预备任务。手动和自然预备都通过 `BackgroundWork.submitCancellable` 绑定具体任务。撤销时移除排队任务或中断该任务，禁止保留线程引用供以后打断。成功移交后清掉任务引用，原有播放牌与音频端口写入权不变。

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
- 未命中时按现有有界窗口分析，六轨取模型的第 0、1、3 路。桌面 HTDemucs 整曲与窗口共用一个推理信号量，AUTOMIX 最多等待 200 ms，超时不保存未完成画像，保留降级规划，后续可以重试。Beat This! 独立。桌面脚本以标准输出交付 JSON，Java 将结果和诊断日志分别重定向，避免 Windows 拒绝子进程覆盖 JSON。
- 复查 FoliaMusicSeparatorTest、StageMixTest、VocalMaterialStaticTest、RoomPrefetchStaticTest、RoomAutomixStaticTest、ModelInstallNoticeStaticTest 和 FoliaRunnerTest。实际验证分离模型时须区分仅窗口推理、整曲缓存命中、节拍模型与真实房间交接。

## 2026-12-16 · 14.1 与 14.2 分块续分与同步试听

适用于七树的 Windows x64 本地四轨和六轨。输入仍要求当前播放器已经解码完整的本地或磁盘缓存歌曲。只在用户发起后启动，随身听开关关闭时可预制，打开时可边听边分。未就绪的位置保留原曲。播放器仍是唯一时钟，快速跳转不重启整曲任务。

- PortableStemCache 在本地以模型版本、源内容 SHA-256、48 kHz 总帧数和窗口号定位断点。每个 .stem 保存包含重叠区的 44.1 kHz PCM16 和覆盖文件名及数据的 SHA-256。临时文件关闭后原子发布。恢复检查长度和摘要，缺失或损坏的块才重算。源文件标识、大小和修改时间每块复核，整曲发布前再比对源摘要。取消或切歌保留完整断点，重新请求时由后台串行交接，上一项退出期间新请求仍可取消。整曲与断点共用 768 MiB 回收预算，临时写入的额外空间单独预检。超过一天未完成的专用临时文件在下次准备时回收。
- StemWindows 先恢复缓存，在本地脚本加载权重并通过标准输出发送 R 后才选择首个待推理窗口。模型和脚本要与 Java 同版。每个窗口开始前检查客户端发布的曲目进度，播放时前看半个步长，暂停时从当前位置开始。连续输入复用上一个窗口的源尾部，跨区间按帧丢弃解码结果，向后跳转可能需要从头解码。每次只推理一个窗口，当前窗口完成后才调整优先级。
- 每个窗口写入整曲 WAV 的绝对位置。相邻窗口都完成后合成重叠区，最终仍以整曲文件摘要命名并原子发布，成功后移除断点。AUTOMIX 仍只接受完整 WAV，其余时间沿用窗口推理及忙时降级。
- StageMaterial 在后台按需分配 48 kHz PCM 页。窗口起点向前对齐 147 帧以保持 160:147 重采样相位。相邻窗口共同决定的样本在拼接完毕后才经 volatile 区间快照交给两个混音器。播放端仅按块查询连续区间，不读文件、不调用模型。分轨不足时预留 960 帧淡出，至少半秒连续数据或可播到曲尾时再淡入。输出帧观测失效、混入其他音频等情况仍立即旁路。内存预算沿用整曲上限，当前没有无限长曲目的循环换页支持。
- 回归入口为 FoliaMusicSeparatorTest、StreamingStemsTest、PortableMixTest、StageMixTest。覆盖逆序补块、重复恢复、摘要损坏、源变更、重叠区边界、缺块回退和逐帧增益变化。真实推理与游戏内听感需分开验证。
