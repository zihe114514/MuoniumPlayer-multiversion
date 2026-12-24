# 实现约定：JavaCPP FFmpeg 统一音频链路

2026-12-16 · 七树共享 `StageMaterial` 使用独立后台解码器，每次只打开一个本地文件，强制 48 kHz 并保留声道。四条分轨分别允许单声道或立体声。单文件只接收掩码 0x33 / 0x603 的四声道及 0x3f / 0x60f 的 5.1。5.1 中央和 LFE 混入前左右，独听、静音针对折叠后的四路。总帧数容差 48 帧，少量尾差补零或截尾，不校验内容或自动对齐起点。每页 16384 帧，按 16383 倍有符号 short 量化保留约 6 dB 余量，非有限或绝对值 >2 拒绝加载。PCM 总预算取 256 MiB 和最大堆 10% 的较小值，逐轨检查剩余堆并预留 64 MiB。取消仅发信号，释放在解码任务内完成，无落盘缓存。验收见 StageMixTest。

> 适用：七棵版本树十四目标共享音频；核对：2026-11-29。旧试验性重构已按用户要求还原并留存备份，本约定描述新 native 路线。实现与验收结果分别记录，未实测平台不得宣称通过。

## 边界与线程

2026-12-17 · 七树渐进播放的磁盘发布回调返回实际落盘文件。ProgressiveMusic 仅在完整解码与传输校验成功后发布给 AudioPlayer.stemSource()，不改变 getSourceFile() 和主播放时钟。已有同键文件时比对本次完整临时实体，内容不同则不给分轨使用。纯内存、关闭、发布失败均不提供文件。客户端只检查就绪状态，禁止在 tick 上等待下载、读取文件或解码。OnlinePlaybackTest 覆盖本机 HTTP 单次请求、阻塞发布、无文件回退和纯内存路径。

2026-12-17 · 七树共用的 FfmpegBridge 在后台用一份 128 KiB 缓冲依次计算内嵌运行包与本地副本的 SHA-256。若缓存缺失或损坏，重新打开资源流写入临时文件，第二次摘要与首次一致才替换。保留原来的私有类加载器、目录及原子移动回退。FfmpegRuntimeClassLoaderTest 覆盖跨缓冲区、命中不改写、等长损坏与截断修复。26.3 Windows x64 本机对照中，运行包命中时仅 FfmpegBridge.service() 所在线程的 Java 分配量从约 34.55 MB 降至 0.99 MB，未计首次原生解码器打开、推理与后续读页。

`core/audio/ffmpeg` 只有 Java17/JDK 和匹配 JavaCPP API，未新增 Minecraft/loader 调用。打开、探测、read、seek 由单一后台 owner 操作；跨线程取消只发信号，释放与活动 native 操作串行。AVIO interrupt callback 保持强引用至释放。bounded PCM blocks 为交错 float32，携带有效帧、采样率、声道布局；libswresample 管必要的格式、采样率和布局转换。

`NativeAudioPreparation` 是现有文件播放向 JSyn 的适配层：主音乐 PCM 统一输出 **48 kHz 双声道 float32 WAV**，由 libswresample 在后台完成一次带限转换；同文件仍携带 mnat 来源/内容校验信息，播放命中路径先走轻量化 `isReusableFast`（RIFF/WAVE/mnat 头 + `CACHE_VERSION` + 源路径/大小/mtime）并避免重复探测与二次整盘读取以缩短启播等待。这样 JSyn 主读头按 1:1 相位读取，不再在音频线程对 44.1/96 kHz 曲目做线性插值，同时原生对齐 ViPERDDC/VHE/OpenAL 48 kHz 硬件域。文件只在完整解码/校验后原子替换；用户源文件只读，下载来源的专用请求、解密、权利/预取逻辑保留。seek/read 分析使用独立 native 句柄，继续保留源采样率，不移动 live deck 的采样窗口。旧 JLayer、JAAD、jFLAC、jorbis/jogg 的 vendored codec 源码由统一实现替代。

主音乐 PCM 缓存版本为 `...-f32-48k-stereo-v3`。旧版 44.1/96 kHz 或无匹配版本 sidecar 因 mnat 版本/采样率校验不匹配自动失效并重建，不能继续喂给 48 kHz 引擎。

OpenAL 通过专用 owner 管线程局部 context/capabilities、资源与有界队列。主 JSyn 仍保留既有 ViPER→声学→focus→observer 顺序；不能为宣传 5.1 绕过它们。multi-channel 解码/转换与 output sink 已具备相应契约，但现有歌曲 deck/DSP 仍须后续整体扩展。

## 主音乐输出诊断与峰值保护（2026-12-16）

播放器「输出信息」里的「音频诊断」默认关闭。开启后关窗仍计量，再次进入可停止，状态不落盘。源文件采样率从新缓存的可选 `source.rate` 或渐进解码信息获取。老缓存只在受管同目录原文件与清单匹配时后台探测，缺少证据显示空值。保留原缓存版本。

JSyn 总线在最后一级处理后、写设备前记录超满幅样本、非有限样本、块耗时超过音频时长的次数。耗时只覆盖输出处理器。P99 按最近 2048 块近似统计，卷积显示单次峰值。OpenAL 上下文频率不代表物理 DAC 实际频率。队列为软件与原生帧数之和的估计上界，耗尽重启与设备重开按当前音乐流累计，不能由超时块数推断实际断音次数。

仅主音乐设备写出前的 `MusicPeakGuard` 联动双耳，利用当前块斜坡抑制超满幅，80 ms 时间常数释放。正常输入且无恢复中的增益时保留原样，非有限值归零。保留上游 float 余量和独立流媒体输出语义。该保护不测真峰值，未涵盖系统混音和硬件。

## 流媒体

URI 输入已作为正式接口保留 HTTP/HTTPS/HLS，seekable 与 live 分开。HLS playlist、TS/fMP4 分段与 AES-128/key 所需能力纳入 native 白名单。电台不进入整曲文件缓存；暂停取消当前attempt，恢复重新连接直播边缘，close 不在UI上执行网络nativefree。重试由电台worker拥有，避免与FFmpeg内部无界重连相乘。旧会话回调不得清新会话，onStarted仅表示首块输出队列接受，不等于硬件出声。

通用M3U/PLS、在线点播UI、任意协议入口未因此自动实现；来源层仍决定能否把URL交解码器。YouTube分段Range/代理、Apple伪URL、汽水解密与Bilibili头不能被统一解码绕过。

## 版本、包体与原生

锁FFmpeg8.1.2 / JavaCPP1.5.14，真实release JAR源与签名在构建报告登记。七ABI为windows-x86_64、linux-x86_64/arm64、macosx-x86_64/arm64、android-arm64/x86_64；WindowsARM当前没有匹配release，不伪造支持。Android APK路径在生成通用JAR时规范化为JavaCPP资源路径，实际启动器加载仍需真机。

最终分发决策：每个MC/加载器仍只有一个MOD。默认内置已验证的Windows x64源码精简native与Java绑定（音频+封面嵌套runtime约5.51MiB），并内置Android arm64源码精简companion ZIP（5.15MiB，11个扁平native；2026-12-08修复recipe.write_jar压缩级别静默丢失后由5.39MiB重打包）；Linux x64仍首次使用按需下载源码精简ZIP，其他平台停止本轮精简投入、仅保留上游classifier下载接口。主包不再塞入七平台native。

Android 内嵌只去掉首次联网：`FfmpegNativeAssets` 仍把 ZIP 解到 `config/muonium/native/ffmpeg/<version>/android-arm64`，`FfmpegNativeStaging` 仍要把 `.so` 复制到与 `libjvm.so` 同处的启动器私有目录——外部存储的 native 会被 Android 链接器命名空间拒绝。内置 archive 与下载 archive 走同一条长度/SHA256校验与解压白名单，只是来源从 `transport.fetch` 换成运行时 JAR 里的资源；`autoDownload=false` 不阻止内置解压。`targetRuntimeTested` 仍为 false，真机加载未验证。

`FfmpegNativeAssets`在任何native类初始化前，由准备worker下载当前ABI；公开资源`muonium/ffmpeg-native.properties`钉每个ZIP的文件名、长度、SHA256及多个HTTPS URL，复用`HttpDownloadRace`。安装以完整校验后原子切换、逐文件摘要和单次合并控制，失败不污染旧完整目录。状态接入既有DownloadCatalog；无需因下载而重启。存储凭据只用于上传，不进源码或MOD。

Windows五库合计5,132,288bytes并有实际运行证据。Android五库9,179,288bytes、Linux五库14,581,856bytes，静态链接OpenSSL/zlib且无VA/DRM/udev依赖。保留音频白名单，新增仅H264/HEVC decoder/parser和swscale9；无avfilter/编码器/muxer/程序。两个平台已真实交叉构建、匹配官方JNI与强符号闭包校验。Android API24/16KiB对齐，Linux官方JNI要求glibc2.34+及系统C++ runtime；未实际跑目标设备。

动态封面改为`FfmpegCoverDecoder`独立worker一次顺序解码、swscale生成RGBA，256方框/10fps/50帧/30秒以及尺寸、包、解码帧数均有限制；保留方向矩阵与透明补边。Windows十五项真实native回归通过。外部FFmpeg可执行探测、PATH搜索、安装、提示、进程抽帧以及七树宿主接线均已删除，并新增生产源码守卫。静态/GIF图像通路保留；未编入视频codec时继续静态封面。

证书身份专项按用户要求延期；维持现有tls_verify和CA设置，常规HTTPS功能纳入测试，不扩展证书专项或将其作为本轮验收gate。

## 验证

七树Fabric共用测试、十四目标build与双侧smoke分别记录。FFmpeg测试真实加载universal runtime并检查文件精度、尾帧、seek、取消、HTTP/HTTPS/HLS；OpenAL包含实际loopback的6/8声道映射和资源恢复测试。stock和Windows slim分别验证，不混淆TLS后端/能力库存。所有构建、跳过项、大小、哈希和未验证范围保存在本轮审查报告；游戏实测不由编译/loopback冒充。

## 2026-12-14 可选的内存点播

七树沿用 ProgressiveMusic 后台单次传输和 FFmpeg 顺序解码，默认保留原始压缩文件缓存与映射 PCM 预备。全局设置「模板与缓存」的「仅内存播放」在实例的 config/muonium/storage 保存偏好。下次取流起不为该点播写压缩文件或临时 PCM，已启动的工作按原生命周期结束。封面、歌词、播放记忆、配置和运行库仍有独立存储。直播和本地文件继续走原路径。

只接入原本可以走渐进解码的网易云、QQ、GD、酷我普通 HTTP(S) 直链，包括 MP3、FLAC、OGG、WAV 和 AAC，要求声明时长 5 秒至 14 分钟，受原有完整性与权限检查约束。云盘、试听、专用解密源、同步房间和需要文件的自动交接预备不承诺可用。无法使用时提示改回缓存模式，避免悄悄整曲落盘。堆预算是所有内存播放合计不超过最大堆六分之一和 384 MiB 的较小值，按 48 kHz 双声道 float32 和声明时长加 5 秒向上按块预留，实际按需分配。播放读头只读取已发布帧，不做网络请求或磁盘读写。完整 PCM 便于回拖，预算不足的长曲需切换回缓存模式。

已验证 MemoryProgressiveSampleTest 和[本机模拟流测试](审查报告-缓存管理内存播放与登录存储-20261214.md)。

## 2026-12-14 内存点播扩展与复核

本节修订早前“只接入四类来源、解密音源不支持”的阶段性范围。共享层 OnlineAudio 使用已解析播放地址、已有来源请求头、YouTube 分段读取、Apple 播放解析结果和汽水当前授权解密接口。Apple HTTP 媒体响应也在 32 KiB 分块读取时限制总大小，拒绝先将超限响应整体分配。兼容的自包含顺序容器可边收边解码。YouTube 分段、Bilibili、Bodian、Apple、汽水授权解密及未知容器先在唯一受限的后台组装槽中完成压缩实体，再用可 seek AVIO 解码。组装大小上限为最大堆二十分之一且不超过 64 MiB，并发数为 1。超过上限或授权无效时显示失败，不转为隐式落盘。Apple 与汽水只复用现有授权路径。

在线播放由曲目的实际解析结果驱动，不按名称推定每个平台各格式必然可用。设备或服务返回的容器须在当前 FFmpeg 解复用白名单中，服务端鉴权、地区、版权、账号等级及 URL 有效期仍决定能否取流。歌曲暂缺时长可在有限总堆预算内动态扩展，但受 15 分钟 PCM 上限约束。切歌取消传输并释放该 deck 的预留量。

AUTOMIX 的后台预备可解码整首内存歌曲，并在交接分析线程提供独立单声道 PCM 窗口。常规规划器和 Folia 启发式路径覆盖。依赖落盘源文件的人声/节拍包络、分轨模型、缓存模型画像与部分房间预分析没有内存等价数据，会使用既有回退或不产生该类证据，不应宣称完整高级模型覆盖。房间交接仍受原权限、计划与同步条件约束。主音频回调只读已发布 PCM，下载、FFmpeg、等待、AUTOMIX 分析及释放留在后台。

测试见 OnlinePlaybackTest、七树 Fabric 测试、14 个构建目标和本轮审查报告。loopback 样本不代表真实服务账号、Minecraft 出声设备或房间实测。
## 2026-12-14 预取与内存预算

- 七树共享 `BackgroundWork` 保留一到两个后台工作线程。按提交序号计算的优先级在积压时再按队头排名收紧，手动与预备分别取队头加 1、加 4 和原排名中的较小值。此约束不抢占执行中的任务，也不保证固定等待时间。普通 Future 被取消时移除队列项，已运行的工作自行结束。
- 2026-12-17 核对。播放线程通过 `music.preload.AudioPrefetch` 登记任务，由 `PlaybackWarmup.prefetchTrackAudio` 在后台探测缓存，命中不占下载次数，重复探测走原有冷却。队列变动、替换播放和退出时撤回排队项。播放世代、队列修订号和任务身份共同约束执行，完成回调只释放自己登记的任务。在途下载可能持续到源端结束。普通预备在距曲尾超过 30 秒时让同一首的预取先完成。临近尾声优先准备切换。
- 堆内 PCM 由 `ProgressivePcmSample` 统一以比较交换申请预算。结束解码后，按已分配的 2 MiB 块保留可回拖样本，立即返还未用预留量。重复 finish、close 不重复记账。映射文件和设备回调的所有权沿用原路径。
- 验证见 BackgroundWorkTest、YouTubePrefetchStaticTest、MemoryProgressiveSampleTest 及第三阶段审查报告。模拟短流返还的额度不等于所有曲目的实际堆降幅。

## 2026-12-24 共享播放起播与取流

CloudMusic 在普通点播、手动选择和 AUTOMIX 的准备线程查询 CachedStart。播放设备回调不参与文件检查。解码缓存校验仍按原有 RIFF、fmt、fact、data 和 mnat 结构，连续读取固定头，在内存中解析。完整校验仍逐块核对 PCM 摘要。缓存不适用时沿用原音源解析与试听、换源、备用地址处理。手动切歌在缓存打开失败后给原音源一次正常机会，再执行换源。

PlayUrlRequests 只合并同一曲目实例且平台、曲目标识、音质、房间地址和类型一致的在途请求。不同范围串行写回，不持久化直链。B 站最多保留 64 份视频分 P 的 view 元数据，按视频与分 P 隔离，60 秒到期，会员状态失效时清空，解析异常清除对应项。播放地址照常取新。YouTube 窗口关闭或线程中断后停止重试，波点在档位间检查中断。

磁盘渐进播放扩展至符合原有时长、容器和 HTTP 条件的咪咕，以及直出 MP3、FLAC 的波点。渐进传输单独持有 PlaybackTransfer，关闭时取消读取，完整性检查成功后才允许发布原始文件。发布前复核存储模式、请求音质和源身份世代。内存组装、专用授权流和本地文件沿各自入口。PCM 以 48 kHz 计算，正常储备 28800 帧，已知正时长、非试听、播放速度大于零且不超过原速、输入就绪起 100 毫秒内已解出 19200 帧时可提前起播。完整结束也能解除等待。未更改输出采样格式、选档顺序和增益。

验证入口为 OnlinePlaybackTest、PlayUrlRequestsTest 和 NativeAudioPreparationTest。回环静音流只测软件准备耗时，真实网络、设备首声和游戏帧时间需另测。

## 2026-12-24 快速起播与播放统计

ProgressiveMusic 达到既有快速条件后，SoundFile 对首次从零开始的命令放行 19200 帧。其他起点及重新缓冲仍为 24000 帧，正常消费时低于 8192 帧暂缓。已完成的流继续按实际可读尾部结束。音频回调只在队列开始与结束时写单调时间戳，在缓冲状态切换时计数，不排版、不做日志和文件操作。

播放栏更多菜单的输出信息提供播放统计。PlaybackPerformance 的时间窗口每类最多 128 项，进程内累计次数独立。起播时间从播放线程创建或新一轮准备开始，手动切歌从请求建立开始，终点均为 JSyn 读头首次进入队列块。自然间隔仅统计结束后直接接续时两个读头的回调时间差，不计混音交叠。流式就绪是传输开始到解码达到提前起播条件。缓存准备包括需要时的 PCM 重建，整曲下载与文件解码分开记，取址包括同曲等待。预备、取址、封面、歌词各自统计，可能并行且有后台请求，不能相加成实际起播耗时。封面从任务提交到主图安装，歌词从请求到有效时间轴提交。HUD 帧间隔来自渲染事件，排除超过两秒的间隔，堆为播放期间约每秒抽样的 JVM 已用堆峰值。统计不保存歌曲、URL、账号或音频内容，不写盘或上传。停止音频诊断只影响原有 DSP 诊断，不清空播放统计。

## 2026-12-24 持续读流、输出与频谱

本节适用于共享播放层。AudioPlayer 在文件加载线程准备初始播放窗口，已在有效范围内的 cue 复用缓存。RafFloatSample 的预读环维持原环深和窗口大小。除已写入的末端外还要检查当前连续区间的起点，防止跳位后短距离回拖读出之前位置的数据。生产者填满或遇到文件尾时在读盘锁外 park。读头跨越 4096 采样窗口、显式准备、应急读或关闭通过 unpark 唤醒，仍保留原有未命中应急路径。关闭先设置标记并唤醒，等待线程退出后释放文件。验证见 RafFloatSampleTest。

OpenAlPcmSink 未改动设备格式、音量、环深、上传块大小和峰值保护。空闲或暂停时最长等待 32 毫秒，有输入与控制命令时由原通知唤醒。设备队列有余量时扣除一个可能正在消费的原生块，按余量时间的八分之一计算轮询等待，范围 2 至 6 毫秒。保留原有健康检查和停滞恢复。验证见 OpenAlPcmSinkTest。

频谱仅在已有捕获租约时读取时钟，最近一次请求后的有效期仍为 200 毫秒。FFT 仍限制同时最多一项工作，执行线程空闲 30 秒回收。Music 按线程保留最近一个平台、曲目 ID、区域设置与稳定键，另按最近一个封面键复用四个 Location。切换时更新，不持有曲目对象、像素或纹理句柄。验证见 SpectrumCaptureTest 与 CoverPipelineTest。

## 2026-12-24 跨平台换源取消

共享层 CrossSourceSwitcher 的高置信候选与排名候选共用 24 秒搜索和验证期限。切歌中断时保留调用方中断标志，取消待验证任务及未结束的搜索，撤回本次自动尝试记录。中断不代表曲目无可用来源。取消仅请求后台任务停止，底层网络调用可能继续至自身超时。回归入口为 CrossSourceSwitcherStaticTest.cancelledValidationStopsWaitingAndPreservesInterrupt。官方取流和外部脚本各自的等待不计入此期限。

QQ 官方无权限（104003）本身不能区分版权与账号权益。其他取流途径也没有地址时，手动选择和自然预备按自动换源开关与房间权限检索或复用匹配。全部失败后保留当前播放身份，停止针对同一预备的重试，等待用户操作。同一会话和队列修订号内再次按上一首或下一首，从失败槽位导航。换队列、换会话或槽位对象变化后失效。回归见 ManualAutomixSelectionTest.nextAfterUnavailableQqRowKeepsAudibleTrackAndRespectsQueueChanges。

## 2026-12-25 断流恢复、定位与自适应缓冲

适用共享层。普通 HTTP 实体在 ResumableAudio 内按已交付字节续传，渐进解码与整曲下载共用。最多重试两次，等待 150 / 600 ms，429 只接受明确的 0–2 秒 Retry-After。已有字节时，已知总长且具有强 ETag 的响应可以请求 Range 和 If-Range。206 必须同时符合起始位置、末字节、总长度、实体标签与编码。只能从头重读时逐字节累计摘要，已交付前缀校验通过才把新字节继续送给原解码器。取消、协议冲突及不一致的前缀终止本次传输。长度未知的干净 EOF 仍需后续解码与时长检查。登录过期等 401 / 403 / 410 只允许普通点播按当前曲目和音质重新取址一次，排除预览、专用授权、房间、静默预取等情形，不新增降档或跨源规则。

ProgressiveMusic 仍由单个后台线程执行下载、解码和缓存发布。全长已知、强 ETag、声明按字节定位的普通渐进流，目标领先连续解码位置至少 3 秒时可使用 AudioRange。FFmpeg 独立 AVIO 游标完成时间定位和预卷，Java seek 回调只更改字节游标，网络读取在读取回调执行。目标前 100 ms 至后续 PCM 形成独立可读区间，最后一次目标优先。原顺序解码负责补齐空洞和完整原文件，定位用的压缩数据不发布为缓存。额外请求会消耗流量，不支持定位或校验失败时回到顺序路径。内存模式保持原预算，完整实体、试听和同步播放保留各自准备要求。已缓冲区间由 JSyn 读头直接访问，音频线程不发请求、不等待工作线程。

48 kHz 下快路径保留 400 ms，普通路径 600 ms。低吞吐时启动提高到 1–2 秒，重缓冲从 500 ms 起，连续不足时每次增加 250 ms，最多 2 秒，稳定积累 5 秒恢复下限。缓冲超过 180 ms 才显示等待状态，暂停不显示。底栏浅色仅表示完整前缀。PlaybackPerformance 计数属于进程内诊断，重连和定位不等于硬件出声。

未接管的预取随目标撤销，接管后由播放选择负责取消。没有取得下载进展时手动最多等待 6 秒，自然交接 25 秒，仍有进展时保留 90 秒总上限。YouTube 继续专用分段并校验返回位置，Apple 保持原授权流程并校验声明长度与取消，汽水保持原授权处理。直播仍按直播边缘重连，连续仅提供少量帧即中断的链路增加退出上限。验收入口为 AudioRecoveryTest、OnlinePlaybackTest、AudioPrefetchTest、PlaybackTransferTest、LiveStreamPlayerTest 和 YouTubeStaticTest。
