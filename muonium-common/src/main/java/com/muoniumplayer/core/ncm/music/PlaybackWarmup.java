package com.muoniumplayer.core.ncm.music;

import com.muoniumplayer.automix.analysis.AutomixEnvelope;
import com.muoniumplayer.automix.analysis.FoliaTrackProfiler;
import com.muoniumplayer.automix.config.AutomixSettings;
import com.muoniumplayer.automix.inference.AutomixWork;
import com.muoniumplayer.automix.model.FoliaModelManager;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.ncm.music.preload.AudioPrefetch;
import com.muoniumplayer.core.settings.MediaStorage;
import com.muoniumplayer.core.utils.Tuple;

import java.io.File;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;

import static com.muoniumplayer.core.ncm.music.CloudMusic.quality;
import static com.muoniumplayer.core.ncm.music.PlaybackFiles.cachedAudioFile;
import static com.muoniumplayer.core.ncm.music.PlaybackFiles.resolvePlayableAudioFile;
import static com.muoniumplayer.core.ncm.music.PlaybackFiles.trackDisplayName;

/** 下一首音频预取、房间预取和 AUTOMIX 预热。去重和静默标记仅覆盖后台准备期间。 */
final class PlaybackWarmup {
    private PlaybackWarmup() {}

    /** 只有缓存未命中才解析地址，失败留给实播端的换源与提示处理。 */
    static void prefetchTrackAudio(Music song, AudioPrefetch.Attempt attempt) {
        beginQuietDownload();
        File playable = null;
        Quality requested = quality;
        try {
            if (!attempt.current()) return;
            if (cachedAudioFileFor(song) != null) return;
            if (!attempt.claimMiss()) return;
            Tuple<String, String> playUrl = song.getPlayUrl();
            if (playUrl == null || !attempt.current()) return;
            PlaybackTransfer transfer = new PlaybackTransfer(attempt::noteProgress);
            if (requested != quality || !attempt.beginTransfer(song, requested, transfer::cancel)) return;
            File file;
            try (var binding = transfer.bind()) {
                if (PlaybackTransfer.cancelled()) return;
                file = PlaybackDeckFactory.getMusicFile(playUrl, song);
            }
            if (file != null && file.isFile()) {
                if (quality == requested) playable = file;
                System.out.println("[Music/Prefetch] 已提前取满 " + song.getName()
                        + "：" + PlaybackMemoryLimits.megabytes(file.length()) + "MB");
            }
        } catch (Throwable failure) {
            System.out.println("[Music/Prefetch] 提前取流未命中 " + song.getName() + "：" + failure);
        } finally {
            endQuietDownload();
            attempt.finishTransfer(playable);
        }
    }

    // ─────────────────── 房间队列的提前下载与 automix profile 预热 ───────────────────
    //
    // 给 mpparty-common 的 MpRoomPrefetch 用：收到房间歌单后，把「当前这首之后」的若干首按实播
    // 那套缓存键提前落到磁盘，再把已经下好的那几首的交接 profile 先算出来。
    //
    // 三条约束，都是这套东西能成立的前提：
    //   1. 缓存键只有一份实现（PlaybackFiles#cachedAudioFile）。提前下载算出另一个键，实播就永远
    //      命中不上那份预下载，功能整体退化成「同一首歌下两遍」。
    //   2. 直链由调用方给。房间队列条目本身就带着点歌人解析好的 url，这里绝不再去解析一次
    //      —— 解析是「代解析」那套链路的活，而且 Music#getPlayUrl() 会真发网络请求、会动
    //      playbackQuality 这类播放侧状态。
    //   3. 不建常驻播放牌、不碰队列与 curIdx。这两个方法跑在调用方自己的低优先级线程上，
    //      和播放线程唯一的交集就是磁盘。

    /**
     * 提前下载的去重集：{@code 稳定键 + 音质}，与缓存键同构（不含直链 —— 同一条曲目的直链
     * 每次解析都不一样，拿它去重等于没去）。一次队列刷新会排下几份同样的下载，CDN 连接与
     * 上行带宽一起被打爆，所以同一个键同时只允许一个在跑。
     */
    private static final Set<String> PREFETCH_IN_FLIGHT =
            java.util.concurrent.ConcurrentHashMap.newKeySet();

    /**
     * 本线程正在做「提前下载 / profile 预热」这一类后台取流，下载卡片与
     * {@code musicInfo.downloading} 一律不许因此打到<b>正在播放的那一首</b>上。
     *
     * <p>刻意按线程记：预热线程与播放线程会同时在下载不同的歌，共用一位就会把真人那一次的
     * 进度条一起吞掉，那比多弹一张卡更糟。每条后台取流路径在入口置位，出口必清除。
     */
    private static final ThreadLocal<Boolean> QUIET_DOWNLOAD = new ThreadLocal<>();

    /** 后台预取链路自己问一句：这一趟的下载/转码要不要免扰界面。 */
    static void beginQuietDownload() {
        QUIET_DOWNLOAD.set(Boolean.TRUE);
    }

    static void endQuietDownload() {
        QUIET_DOWNLOAD.remove();
    }

    static boolean quietDownload() {
        return Boolean.TRUE.equals(QUIET_DOWNLOAD.get());
    }

    /**
     * 这一首值不值得在后台先替它把音频取满。
     *
     * <p>两类源值得：</p>
     *
     * <ul>
     *   <li><b>YouTube</b>：它的字节由那台出口 IP 的余额配给（约一秒攒一秒播放量），
     *       现取最坏要等接近曲长。把这段时间挪到「上一首还在响」的时候花掉，点下去就是本地秒开。</li>
     *   <li><b>汽水</b>：它的直链也是普通 CDN，一两秒就落盘 —— 贵的不是网络，是<b>落盘之后</b>。
     *       汽水交付的是 AAC/M4A，模组必须先做一次 AES-CTR 逐样本解密、再做一次整曲 AAC→WAV
     *       转码（引擎只按扩展名认 wav/flac/mp3，没有 AAC 解码器，见
     *       {@code SampleLoader#loadStreamedFloatSample}），这两步都与曲长成正比、单线程、跑在
     *       取流线程上。现取就是「点下去等好几秒的黑屏」。其余源没有这两步，所以不在此列：
     *       它们提前取只是白占用户的带宽与缓存。</li>
     * </ul>
     *
     * <p>只判「是不是这类源」，不判「此刻值不值得」——后者由调用点的位置闸与磁盘命中检查管。</p>
     */
    static boolean worthAudioPrefetch(Music song) {
        // Apple 与 YouTube/汽水同款：完整版兑换要跑授权+下载+解封装（秒级起步），
        // 现取就是「点下去干等」的黑屏；替身链上的解码边车对 Apple 行同样成立。
        return song != null && (song.isYouTube() || song.isQishui() || song.isApple());
    }

    /**
     * 把房间队列里的一首按<b>与实播完全相同</b>的缓存键落到磁盘。
     *
     * <p>语义就是「等它真轮到时，播放线程直接命中磁盘」：命中已有缓存时立刻返回，不发任何网络
     * 请求；没命中才走 {@link PlaybackFiles#cachedAudioFile} 那条序列（容器探测命名、touch、
     * 删同曲其余音质、容量兜底、汽水 DRM）。不建播放牌、不碰播放状态、不改队列。</p>
     *
     * <p>与实播的两处有意差异：① 不做 AAC→WAV 转码（那是「能不能出声」的一步，实播与 profile
     * 预热各自按需做，见 {@link #warmAutomixProfile}）；② 失败只回 {@code false} 并留一行日志，
     * 绝不抛给调用方 —— 提前下载失败的正确处理是「等真轮到时按实播再下一遍」。</p>
     *
     * <p>调用方必须在<b>非渲染帧</b>的线程上（这里会真的下载）。失败/进行中的同一首由调用方自己
     * 记账，本方法只保证不会同时跑两份。</p>
     *
     * @param playUrl       点歌人给好的直链；为空即拒绝，本方法不解析、不调 {@code Music#getPlayUrl}
     * @param reportedType  协议里报的容器类型，可空。按 {@code getMusicFile} 同样的方式归一化，
     *                      只影响「先试哪个扩展名」的顺序，落盘文件名恒由真实字节决定
     * @return 结束时磁盘上有没有这份缓存
     */
    static boolean prefetchRoomTrackAudio(String playUrl, String reportedType, Music song) {
        if (MediaStorage.memoryOnly()) return false;
        if (song == null || playUrl == null || playUrl.trim().isEmpty()) {
            return false;   // 没有可用直链：跳过，绝不为它去解析
        }
        // 取一次当前音质，去重槽与落盘用同一档：中途换音质不会让两份下载错开键。
        final Quality selected = quality;
        String slot = song.getStableKey() + '|' + selected.getQuality();
        if (!PREFETCH_IN_FLIGHT.add(slot)) {
            return false;   // 同一首已经有一份在下了
        }
        QUIET_DOWNLOAD.set(Boolean.TRUE);
        try {
            return PlaybackFiles.cachedAudioFile(playUrl,
                    AudioContainerSupport.normalizeReportedContainer(reportedType),
                    song, selected, true) != null;
        } catch (Throwable failure) {
            // 坏链接、CDN 抽风、容器校验拒绝都走这里：留一行日志，队列真轮到它时实播会重走一遍
            // 完整链路（包括按字节的换源兜底），提前下载没有资格替它判定「这首歌不能播」。
            System.out.println("[MpPrefetch] 提前下载未命中 " + song.getName() + "：" + failure);
            return false;
        } finally {
            QUIET_DOWNLOAD.remove();
            PREFETCH_IN_FLIGHT.remove(slot);
        }
    }

    /**
     * 这一首在实播会用的那个缓存键上是不是已经有文件了。
     *
     * <p>只问磁盘，绝不联网、绝不下载。命中时顺手 {@code touch} 一笔（那是共用序列的一部分），
     * 所以房间反复问同一份歌单就等于把这几首在容量淘汰的最近使用账本上<b>置顶</b>：淘汰按
     * 「最冷的组」下手，房间即将播到的那些因此排在别人后面被删。</p>
     *
     * <p>缓存目录还不存在／权限异常等一律当作「没有缓存」：这是一个探测，不是播放步骤，
     * 没有资格抛异常把预热整条链路带崩。</p>
     */
    static File cachedAudioFileFor(Music song) {
        if (song == null) return null;
        try {
            return PlaybackFiles.cachedAudioFile(null, null, song, quality, false);
        } catch (Throwable ignored) {
            return null;
        }
    }

    static long audioCacheUsedBytes() {
        try {
            return MusicAudioCache.totalBytes();
        } catch (Throwable ignored) {
            return Long.MAX_VALUE;      // 问不出来就别下新东西
        }
    }

    /** 缓存所在分区的剩余空间（字节）；问不出来时按 0 处理（宁可不预热）。 */
    static long audioCacheFreeSpaceBytes() {
        try {
            return MusicAudioCache.directory().getUsableSpace();
        } catch (Throwable ignored) {
            return 0L;
        }
    }

    /**
     * 本机此刻能不能做 profile 预热。
     *
     * <p>判据与 {@code MpPlayback.capabilityEngine()} 报 {@code "model"} 的那一条一致：
     * 引擎选了智能混音 <b>且</b>运行时与两套权重（Beat This! 出节拍栅格、HTDemucs 出
     * 人声素材）都在盘上。模型缺失时不启动推测性预热，避免重复扫描。多加一条「用户开着无缝切换」：
     * 关了 automix 就没有任何东西会用这份 profile。</p>
     */
    static boolean automixProfileWarmupReady() {
        try {
            if (!AutomixSettings.isEnabled()) return false;
            if (!AutomixSettings.isFoliaEngine()) return false;
            return FoliaModelManager.isInstalled(FoliaModelManager.Kind.BEAT_THIS)
                    && FoliaModelManager.hasStemModel()
                    && FoliaModelManager.runtimeReady();
        } catch (Throwable ignored) {
            return false;   // 问不出来就按「不能跑」处理，绝不为预热去惊动模型下载
        }
    }

    /**
     * 只找<b>已经存在</b>的可播文件，绝不转码、绝不删文件。
     *
     * <p>所有文件都使用 native 准备出的 float32 PCM 缓存。本方法仅校验已存在的产物，
     * 不解码、不删除源文件或旧成品；缺失或身份/完整性校验失败时返回 {@code null}。
     * 文件哈希属于后台准备工作，不能在渲染或音频线程调用。</p>
     */
    static File existingPlayableAudioFile(Music song) {
        File cached = cachedAudioFileFor(song);
        if (cached == null || !cached.isFile()) return null;
        try {
            File decoded = AudioCacheFiles.getDecodedWavFile(cached);
            return AudioCacheFiles.isReusableDecodedWavFast(cached, decoded) ? decoded : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** 在后台预备线程确保配对搜索包络可读；规划器自身仍只调用 AutomixEnvelope.load。 */
    static boolean warmPairSearchEnvelopeNow(File source, long durationMillis) {
        if (source == null || !source.isFile() || durationMillis <= 0L) return false;
        if (AutomixEnvelope.load(source) != null) return true;
        try {
            AutomixEnvelope.ensure(source, durationMillis);
        } catch (Throwable failure) {
            System.out.println("[Automix/Envelope] 配对搜索预备扫描失败 " + source.getName() + "：" + failure);
        }
        return AutomixEnvelope.load(source) != null;
    }

    static void warmPairSearchEnvelope(AudioPlayer deck) {
        PairEnvelopeWarmup.register(deck);
    }

    static void flushPairSearchEnvelopeWarmup(AudioPlayer activePlayer) {
        PairEnvelopeWarmup.flush(activePlayer);
    }

    /**
     * 为已缓存歌曲预热单曲特征，不计算与当前出场歌曲绑定的配对计划。
     *
     * <p>调用方必须是允许等待的后台线程。下载与解码仍在原后台调用链，模型分析提交到
     * AUTOMIX 独占有界队列；等待线程被中断时取消所属 future。播放牌由分析任务自己创建和
     * 释放，取消等待不会抢先关闭仍被原生推理读取的资源。</p>
     *
     * @return 本次单曲分析是否成功完成
     */
    static boolean warmAutomixProfile(Music song) {
        if (!automixProfileWarmupReady()) return false;
        File cached = cachedAudioFileFor(song);
        if (cached == null) return false;
        CompletableFuture<Void> analysis = null;
        QUIET_DOWNLOAD.set(Boolean.TRUE);
        try {
            AutomixWork.checkCancelled();
            final File playable = PlaybackFiles.resolvePlayableAudioFile(cached, song);
            long limit = AutomixSettings.maxDeckBytes();
            if (playable.length() > limit) {
                System.out.println("[MpPrefetch] 跳过 profile 预热 " + song.getName() + "："
                        + PlaybackMemoryLimits.megabytes(playable.length()) + "MB 超出 "
                        + PlaybackMemoryLimits.megabytes(limit) + "MB 的播放牌预算");
                return false;
            }
            analysis = AutomixWork.submit(() -> warmProfileOnAnalysisThread(song, playable));
            analysis.get();
            return true;
        } catch (InterruptedException cancelled) {
            if (analysis != null) analysis.cancel(true);
            Thread.currentThread().interrupt();
            return false;
        } catch (CancellationException cancelled) {
            return false;
        } catch (Throwable failure) {
            Throwable cause = failure instanceof ExecutionException ? failure.getCause() : failure;
            System.out.println("[MpPrefetch] profile 预热失败 " + song.getName() + "：" + cause);
            return false;
        } finally {
            QUIET_DOWNLOAD.remove();
        }
    }

    /** 播放牌的整个分析生命周期都留在独占任务中，外部取消只发中断信号。 */
    private static void warmProfileOnAnalysisThread(Music song, File playable) {
        AudioPlayer deck = null;
        try {
            AutomixWork.checkCancelled();
            deck = new AudioPlayer(playable);
            deck.setTrackName(PlaybackFiles.trackDisplayName(song, playable));
            FoliaTrackProfiler.loadOrAnalyse(deck, false);
            AutomixWork.checkCancelled();
            if (AutomixSettings.isFoliaEngine()) {
                AutomixEnvelope.ensure(playable, (long) deck.getTotalTimeMillis());
            }
            AutomixWork.checkCancelled();
        } catch (CancellationException cancelled) {
            throw cancelled;
        } catch (Exception failure) {
            throw new IllegalStateException("AUTOMIX 单曲预热失败：" + song.getName(), failure);
        } finally {
            if (deck != null) {
                try {
                    deck.close();
                } catch (Throwable ignored) {
                    // 初始化未完成的播放牌也必须尝试释放，不能覆盖原始分析错误。
                }
            }
        }
    }
}
