package com.muoniumplayer.core.ncm.music;

import com.google.gson.JsonObject;
import com.muoniumplayer.automix.analysis.AutomixEnvelope;
import com.muoniumplayer.automix.config.AutomixSettings;
import com.muoniumplayer.automix.inference.AutomixWork;
import com.muoniumplayer.automix.planning.AutomixPlan;
import com.muoniumplayer.automix.planning.AutomixPlanCache;
import com.muoniumplayer.automix.planning.AutomixPlanner;
import com.muoniumplayer.automix.planning.FoliaAutomixPlanner;
import com.muoniumplayer.automix.planning.FoliaTransitionStyle;
import com.muoniumplayer.automix.playback.ArmPreparation;
import com.muoniumplayer.automix.playback.AutomixAudioTasks;
import com.muoniumplayer.automix.playback.AutomixTransitionEngine;
import com.muoniumplayer.automix.playback.FoliaVocalStem;
import com.muoniumplayer.automix.playback.RoomAutomix;
import com.muoniumplayer.automix.ui.AutomixCueMarker;
import com.muoniumplayer.automix.ui.AutomixTransitionAnimation;
import com.muoniumplayer.automix.ui.AutomixTransitionCurve;
import com.muoniumplayer.core.ncm.kugou.KuGouLikedCache;
import com.muoniumplayer.core.ncm.kugou.KuGouListenTogetherService;
import com.muoniumplayer.core.ncm.kugou.KuGouMusicService;
import com.muoniumplayer.core.ncm.kugou.KuGouPlaybackReporter;
import com.muoniumplayer.core.ncm.music.lyrics.LyricChorusMarker;
import com.muoniumplayer.core.ncm.music.lyrics.LyricDisplay;
import com.muoniumplayer.core.ncm.music.lyrics.LyricManualMemory;
import com.muoniumplayer.core.ncm.music.lyrics.LyricOffsetMemory;
import com.muoniumplayer.core.ncm.music.lyrics.LyricRequests;
import com.muoniumplayer.core.ncm.music.lyrics.LyricSearchHit;
import com.muoniumplayer.core.ncm.music.lyrics.LyricSelection;
import com.muoniumplayer.core.ncm.music.lyrics.LyricTimelineSupport;
import com.muoniumplayer.core.ncm.music.preload.AudioPrefetch;
import com.muoniumplayer.core.ncm.music.preload.PreparationSchedule;
import com.muoniumplayer.core.ncm.music.queue.PlayNextLedger;
import com.muoniumplayer.core.ncm.music.queue.PlaybackQueue;
import com.muoniumplayer.core.ncm.music.queue.QueueNavigation;
import com.muoniumplayer.core.ncm.music.switching.CrossSourceSwitcher;
import com.muoniumplayer.core.ncm.netease.NeteaseAccountRepository;
import com.muoniumplayer.core.ncm.netease.NeteaseAccountSession;
import com.muoniumplayer.core.ncm.netease.NeteaseListenTogetherService;
import com.muoniumplayer.core.ncm.netease.NeteasePlaybackHistoryReporter;
import com.muoniumplayer.core.ncm.netease.NeteaseRecentPlaysService;
import com.muoniumplayer.core.ncm.qishui.QishuiBackend;
import com.muoniumplayer.core.ncm.qishui.QishuiMusicService;
import com.muoniumplayer.core.ncm.qishui.QishuiPlaybackReporter;
import com.muoniumplayer.core.ncm.youtube.YouTubeProxySettings;
import lombok.Getter;
import lombok.SneakyThrows;
import repackage.com.jsyn.exceptions.ChannelMismatchException;
import com.muoniumplayer.api.enums.EnumChatColor;
import com.muoniumplayer.core.MuoniumPlayerExtension;
import com.muoniumplayer.core.interfaces.SharedConstants;
import com.muoniumplayer.core.ncm.OptionsUtil;
import com.muoniumplayer.core.ncm.music.audio.OpenALAudioDevice;
import com.muoniumplayer.core.ncm.music.cover.MusicCoverService;
import com.muoniumplayer.core.music.source.SongUrl;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.ncm.music.dto.PlayList;
import com.muoniumplayer.core.ncm.music.dto.User;
import com.muoniumplayer.core.rendering.DownloadDynamicIsland;
import com.muoniumplayer.core.screens.ncm.LyricLine;
import com.muoniumplayer.core.screens.ncm.NCMPlayerConfig;
import com.muoniumplayer.core.settings.ConfigPaths;
import com.muoniumplayer.core.settings.HudConfig;
import com.muoniumplayer.core.settings.MediaStorage;
import com.muoniumplayer.core.utils.Location;
import com.muoniumplayer.core.utils.Tuple;
import com.muoniumplayer.core.utils.other.multithreading.BackgroundWork;
import com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil;
import com.muoniumplayer.party.MpPartyClient;
import com.muoniumplayer.core.ncm.spotify.SpotifyConnectMirror;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.FutureTask;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import static com.muoniumplayer.core.ncm.music.PlaybackFiles.trackDisplayName;
import static com.muoniumplayer.core.ncm.music.cover.CoverColors.publishCoverColors;

/** 本地播放入口。页面更新通过客户端绑定的 PlaybackView 交付。 */
public class CloudMusic implements SharedConstants {
    private static volatile PlaybackView playbackView;

    public static void bindView(PlaybackView view) {
        playbackView = view;
    }

    static void postView(java.util.function.Consumer<PlaybackView> update) {
        PlaybackView view = playbackView;
        if (view == null) return;
        MultiThreadingUtil.runOnMainThread(() -> {
            if (view == playbackView) update.accept(view);
        });
    }

    /** 手动换源回到主线程后提交。面板通知只在队列锁外发布。 */
    public static boolean applyManualSourceSwitch(List<Music> songs, int index, Music expected, Music replacement) {
        if (!PlaybackQueueEdits.replaceSource(songs, index, expected, replacement)) return false;
        postView(PlaybackView::panelChanged);
        return true;
    }

    @Getter
    private static final Map<String, String> headers = new HashMap<>();

    // 播放会话 generation：每次开始新歌递增，用于逻辑取消（logical cancellation）旧歌词任务。
    // 不要依赖 Thread.interrupt 判断歌词任务是否过期；结果提交前校验 generation + songId。
    public static final AtomicLong generation = new AtomicLong(0);

    /**
     * 当前播放会话（volatile：播放线程写、主线程读，保证跨线程可见性）。
     */
    public static volatile PlaybackSession currentSession = null;

    public static volatile AudioPlayer player;
    /**
 * 在 automix 交接期间正在淡出的播放牌。它已不再是活动播放器，但仍在出声，
 * 所以音量变化也必须送达它。
 */
    static volatile AudioPlayer fadingOutPlayer;
    static final Object PLAYER_STATE_LOCK = new Object();
    // 当前播放列表
    public static volatile List<Music> playList = new ArrayList<>();
    public static volatile int curIdx = 0;
    public static volatile Music currentlyPlaying;
    /**
 * 启动当前队列的真实网易云歌单；搜索/临时列表时为 null。
 */
    public static volatile PlayList currentPlaylistContext;
    public static volatile Thread playThread;
    /** 当前曲目在 URL 解析、下载、解码或播放器初始化失败后为 true。 */
    private static volatile boolean awaitingPlaybackAction;

    public static volatile User profile;
    public static volatile List<PlayList> playLists;
    public static volatile List<Long> likeList;

    public static volatile PlayMode playMode = PlayMode.Sequential;
    /**
 * 当前队列是否属于独立的私人 FM 会话。
 */
    private static volatile boolean personalFmActive;
    private static volatile PlayMode playModeBeforePersonalFm = PlayMode.Sequential;

    /**
     * 当前队列是否属于「心动模式」会话（SPlayer 的 {@code heartMode}）：以一首种子歌曲加
     * 「我喜欢的音乐」歌单，从网易云智能播放接口拿到的一批推荐。会话期间播放顺序锁定，
     * 播放键上显示心动图标；任何普通的点歌都会结束它。
     */
    private static volatile boolean heartModeActive;
    private static volatile PlayMode playModeBeforeHeartMode = PlayMode.Sequential;

    /**
     * 启动恢复的曲目与位置。仅「直接按播放」可一次性转交给同一首歌；
     * 点歌、FM、上一首/下一首等新意图作废它，不把旧位置套给新队列。
     */
    private static final AtomicReference<PlaybackResumePoint> pendingResume = new AtomicReference<>();
    /** UI-only direction hint; actual playback ownership is still published by beginNewSession. */
    private static volatile int pendingIslandTrackDirection;
    private static volatile String pendingIslandTrackFrom;
    private static volatile long pendingIslandTrackAt;

    public static volatile Quality quality = Quality.LOSSLESS;

    public static final List<LyricLine> lyrics = new CopyOnWriteArrayList<>();
    private static volatile LyricTimelineSupport.PreparedTimeline lyricTimeline;
    public static volatile LyricLine currentLyric = null;
    /**
 * {@link #lyrics} 所属曲目的稳定键，未提交任何内容时为 {@code null}。
 *
 * <p>歌词列表是全局的，只有在加载成功时才会被替换，所以加载失败后它仍保留着
 * <em>上一首</em>曲目的时间轴。任何根据这些时间戳得出结论的逻辑——automix 会从最后一句
 * 唱词选取混出点——都必须知道这些歌词属于谁，否则就会悄悄把一首歌的结构套到另一首上。</p>
 */
    public static volatile String lyricsTrackKey = null;
    /** Increments on timeline publication/clear, including reloading the same song. */
    public static volatile long lyricsRevision;

    /**
     * 当前提交的歌词时间轴是否真的属于正在出声的那首歌。
     *
     * <p>切歌（普通切换与 automix 无缝交接都一样）会先把 {@link #currentlyPlaying} 和 {@link #player}
     * 换成新歌，而歌词要等一次网络请求才回来。这中间的几百毫秒到数秒里，{@link #lyrics} 还是<b>上一首</b>
     * 的时间轴，却已经在被<b>新歌</b>的音频时钟驱动 —— 表现就是切歌瞬间歌词跳到一个毫不相干的位置、
     * 或者旧歌词继续按新歌进度滚。所有以时间轴下结论的地方都必须先过这一关。</p>
     */
    public static boolean lyricsMatchCurrentTrack() {
        Music current = currentlyPlaying;
        String owner = lyricsTrackKey;
        return current != null && owner != null && owner.equals(current.getStableKey());
    }
    public static boolean hasTransLyrics = false;
    public static boolean hasRomanization = false;
    public static boolean haveNoWords = false;

    public static final File COOKIE_FILE = ConfigPaths.NETEASE_COOKIE;

    @SneakyThrows
    public static void initNCM() {
        long started = System.nanoTime();
        String cookie = NeteaseAccountSession.getCookieFromFileOrOptions();
        MusicServices.initialize(cookie);
        // 内置音源层的凭证存储可能持有从新版账号管理中保存的网易云 Cookie。
        // 初始化后重新读取 Options，保证旧资料/歌单加载链路仍可复用。
        if (cookie.isEmpty()) {
            cookie = OptionsUtil.getCookie();
        }

        PlaybackPerformance.elapsed(PlaybackPerformance.Metric.SERVICES, started);
        if (cookie.isEmpty()) {
            restoreLocalPlayback();
        } else {
            NeteaseAccountSession.loadNCM(cookie, CloudMusic::restoreLocalPlayback);
        }
    }

    private static void restoreLocalPlayback() {

        // 酷狗的红心索引是「可再生缓存」：启动时先从磁盘恢复（一次文件读、不发请求），
        // 已登录时再在后台把服务端那份拉全。少了这一步，重启后所有已收藏的歌都会画成未收藏，
        // 用户再点一次就是重复收藏——网易云那边由 likeList 天然不会有这个问题，这是酷狗补齐的对等项。
        KuGouLikedCache.restoreFromDisk();
        KuGouMusicService.warmLikedSongsAsync();
        long started = System.nanoTime();
        restoreLastSession();
        PlaybackPerformance.elapsed(PlaybackPerformance.Metric.RESTORE, started);
    }

    /**
     * 恢复「上次播放到哪」：队列、当前歌、播放模式、歌单上下文全部就位，但<b>不出声</b>——
     * 不起 PlayThread、不碰音频、不解析音频 URL；封面沿用后台缓存/加载链路。
     * 用户点播放时才从上次的位置继续（见 {@link #pendingResume}）。本地账号状态就绪后、远端资料请求之前恢复。
     * 登录收尾只写入凭据，恢复时仍须验证当前播放所有权。
     *
     * <p>防御性要点（这一功能的不确定因素全在这里被兜住）：</p>
     * <ul>
     *   <li>快照任何校验不过 → 返回 null → 这里什么都不做，启动流程照旧；</li>
     *   <li>FM 会话不恢复（快照写入侧就拒了 FM，这里是第二道闸）；</li>
     *   <li>{@code context} 重建失败回落 null——「无来源的队列」是合法状态；</li>
     *   <li>{@code currentlyPlaying} 指向队列里那首但 {@code player == null} 是<b>既有受支持
     *       状态</b>（取流失败停下等操作就是这个形态），界面所有读取点都按判空写；</li>
     *   <li>不设 {@code playedFrom}：听歌打卡从真正续播那一刻才开始。</li>
     * </ul>
     */
    private static volatile List<Music> restoringWindow;
    private static int restoringIndex;

    static boolean pendingArchive(List<Music> queue) {
        return queue != null && queue == restoringWindow;
    }

    private static void restoreLastSession() {
        try {
            PlaybackResumeStore.Snapshot snapshot = PlaybackResumeStore.readWindow();
            if (snapshot == null || personalFmActive) return;
            PlaybackQueue queue = new PlaybackQueue(snapshot.queue);
            queue.restoreOrder(snapshot.order);
            long revision;
            int index = Math.max(0, Math.min(snapshot.index, queue.size() - 1));

            PlaybackResumePoint resume = new PlaybackResumePoint(queue.get(index), snapshot.positionMillis);
            synchronized (PLAYER_STATE_LOCK) {
                // Account initialization may finish after the user has already started another queue.
                if (generation.get() != 0L || playThread != null || player != null || currentlyPlaying != null
                        || !playList.isEmpty() || personalFmActive || MpPartyClient.inRoom()
                        || LiveStreamSession.isActive() || ExternalPlayback.isMirroring()
                        || SpotifyConnectMirror.isMirroring()) return;
                synchronized (playNextLedger) {
                    installQueue(queue, index);
                    playNextLedger.restore(queue, index, snapshot.pendingCount);
                    revision = queueRevision;
                    restoringWindow = snapshot.hasArchive() ? queue : null;
                    restoringIndex = index;
                }
                playMode = snapshot.playMode == null ? PlayMode.Sequential : snapshot.playMode;
                currentPlaylistContext = snapshot.context;
                currentlyPlaying = queue.get(index);
                pendingResume.set(resume);
            }
            if (snapshot.hasArchive()) {
                MultiThreadingUtil.runAsync(() -> {
                    PlaybackResumeStore.Snapshot full = PlaybackResumeStore.complete(snapshot);
                    PlaybackQueue expanded = full == null ? null : new PlaybackQueue(full.queue);
                    if (expanded != null) expanded.restoreOrder(full.order);
                    MultiThreadingUtil.runOnMainThread(() -> finishRestore(queue, revision, full, expanded));
                });
            }
            System.out.println("[NCM] Restored last session: " + queue.size() + " tracks, at "
                    + queue.get(index).getName() + " (" + resume.positionMillis + " ms)");
            // 播放条的大封面/总时长都来自「当前歌的资源预载」，正常点歌路径由 prepareForPlayback
            // 触发；恢复态没有播放线程，谁都不调它的话大封面没纹理、进度条两端全 00:00 ——
            // 看起来就像「记忆的歌丢了元数据」。封面服务自己有磁盘缓存，这里多半只是一次文件读。
            // 恢复出来的曲目没有封面色（色板是 transient 运行态），发布一次把渐变清回底色；
            // 封面提取完成后再由封面服务补上真正的色板。
            publishCoverColors(queue.get(index));
            loadMusicCover(queue.get(index));
            postView(PlaybackView::libraryChanged);
        } catch (Throwable failure) {
            // 恢复失败只是「这次启动没记忆」；启动链路本身绝不能被它打断。
            System.err.println("[NCM] Session restore skipped: " + failure);
            discardResumeOffset();
        }
    }

    static void finishRestore(PlaybackQueue window, long revision, PlaybackResumeStore.Snapshot full,
                              PlaybackQueue expanded) {
        long started = System.nanoTime();
        synchronized (PLAYER_STATE_LOCK) {
            synchronized (playNextLedger) {
                if (restoringWindow != window) return;
                restoringWindow = null;
                if (playList != window || personalFmActive || MpPartyClient.inRoom()
                        || LiveStreamSession.isActive() || ExternalPlayback.isMirroring()
                        || SpotifyConnectMirror.isMirroring() || curIdx < 0 || curIdx >= window.size()) return;
                boolean edited = queueRevision != revision || window.version() != 0;
                if (full != null && expanded != null) {
                    int pending = playNextLedger.pendingRun(window, curIdx);
                    int prefix = full.index - restoringIndex;
                    Music anchor = window.get(curIdx);
                    int extra = window.completeArchive(expanded, prefix, full.index, full.pendingCount);
                    if (extra < 0) {
                        PlaybackPerformance.Count.QUEUE_SKIPPED.mark();
                        return;
                    }
                    int previous = curIdx + prefix;
                    curIdx = findQueueEntry(window, previous, anchor);
                    if (curIdx == previous + extra && extra > 0) extra = 0;
                    playNextLedger.restore(window, curIdx, pending + extra);
                    if (!edited) PlaybackResumeStore.adoptRestored(window, full);
                    PlaybackPerformance.Count.QUEUE_MERGED.mark();
                }
                int run = playNextLedger.pendingRun(window, curIdx);
                if (playMode == PlayMode.Random && (full == null || full.playMode != playMode))
                    curIdx = window.shuffle(curIdx, run, null);
                else if (playMode == PlayMode.Sequential) curIdx = window.sequential(curIdx, run);
                queueRevision++;
                if (edited || playThread != null) PlaybackResumeStore.queueEdited();
            }
        }
        PlaybackPerformance.elapsed(PlaybackPerformance.Metric.QUEUE_MERGE, started);
        postView(PlaybackView::libraryChanged);
    }

    public static void notifyLibraryChanged() {
        postView(PlaybackView::libraryChanged);
    }

    public static void publishLoginPreview(Thread owner, String name, String avatar) {
        postView(view -> view.loginPreview(owner, name, avatar));
    }

    public static void loadNCM(String cookie) {
        NeteaseAccountSession.loadNCM(cookie);
    }

    public static boolean beginNeteaseRefresh() {
        return NeteaseAccountSession.beginNeteaseRefresh();
    }

    public static void endNeteaseRefresh() {
        NeteaseAccountSession.endNeteaseRefresh();
    }

    public static NeteaseRefreshResult refreshNeteaseAccountData() {
        return NeteaseAccountSession.refreshNeteaseAccountData();
    }

    public static boolean isUserCloudSong(long songId) {
        return NeteaseAccountSession.isUserCloudSong(songId);
    }

    @lombok.Getter
    public static final class NeteaseRefreshResult {
        private final boolean success;
        private final int playlistCount;
        private final int likeCount;
        private final long elapsedMillis;
        private final String message;

        private NeteaseRefreshResult(boolean success, long elapsedMillis, int playlistCount,
                                     int likeCount, String message) {
            this.success = success;
            this.elapsedMillis = elapsedMillis;
            this.playlistCount = playlistCount;
            this.likeCount = likeCount;
            this.message = message;
        }

        public static NeteaseRefreshResult success(long elapsedMillis, int playlistCount, int likeCount) {
            return new NeteaseRefreshResult(true, elapsedMillis, playlistCount, likeCount, "刷新成功");
        }

        public static NeteaseRefreshResult failure(long elapsedMillis, String message) {
            return new NeteaseRefreshResult(false, elapsedMillis, 0, 0,
                    message == null || message.trim().isEmpty() ? "刷新失败" : message.trim());
        }
    }

    @SneakyThrows
    public static void onStop() {
        File parent = COOKIE_FILE.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs() && !parent.isDirectory()) {
            throw new IOException("Unable to create MuoniumPlayer config directory: " + parent.getAbsolutePath());
        }
        com.muoniumplayer.core.settings.AccountStorage.save(COOKIE_FILE.toPath(), OptionsUtil.getCookie());
    }

    @Getter
    public enum PlayMode {
        Random("F", "随机播放"),
        LoopInList("I", "列表循环"),
        LoopSingle("L", "单曲循环"),
        Sequential("G", "顺序播放");

        private final String icon;
        private final String displayName;

        PlayMode(String icon, String displayName) {
            this.icon = icon;
            this.displayName = displayName;
        }
    }

    /**
     * 供播放器控制栏使用的播放模式循环：顺序播放 → 随机播放 → 单曲循环。
     * 列表循环保留给旧数据/兼容逻辑，不再作为主播放器的可见模式。
     */
    public static synchronized PlayMode cyclePlayMode() {
        if (MpPartyClient.interceptPlayModeCycle()) return playMode;
        // 私人 FM 拥有自己的队列顺序；普通模式不会改动它。
        if (personalFmActive) return playMode;
        switch (playMode) {
            case Sequential:
            case LoopInList:
                playMode = PlayMode.Random;
                prepareRandomQueue();
                break;
            case Random:
                playMode = PlayMode.LoopSingle;
                synchronized (playNextLedger) { queueRevision++; }
                break;
            case LoopSingle:
            default:
                playMode = PlayMode.Sequential;
                synchronized (playNextLedger) {
                    if (playList != restoringWindow && playList instanceof PlaybackQueue queue) {
                        curIdx = queue.sequential(curIdx, playNextLedger.pendingRun(queue, curIdx));
                    }
                    queueRevision++;
                }
                break;
        }
        PlaybackResumeStore.queueEdited();
        return playMode;
    }

    /** 先看原位置，再找移动过的同一个对象。等值的另一首不能接管这次点播。 */
    static int findQueueEntry(List<Music> queue, int preferred, Music selected) {
        return QueueNavigation.findEntry(queue, preferred, selected);
    }

    /** 切入随机模式保留当前对象，沿用同一列表实例供播放线程识别。 */
    private static void prepareRandomQueue() {
        synchronized (playNextLedger) {
            if (playList == restoringWindow || playList == null || playList.isEmpty()) return;
            int anchor = Math.max(0, Math.min(curIdx, playList.size() - 1));
            int pending = playNextLedger.pendingRun(playList, anchor);
            if (playList instanceof PlaybackQueue queue) {
                curIdx = queue.shuffle(anchor, pending, null);
            } else {
                PlaybackQueue shuffled = new PlaybackQueue(playList);
                curIdx = shuffled.shuffle(anchor, pending, null);
                Collections.copy(playList, shuffled);
            }
            queueRevision++;
        }
    }

    private static void reshuffleRandomQueueForNextCycle(List<Music> songs) {
        if (songs instanceof PlaybackQueue queue) queue.shuffle(-1, 0, currentlyPlaying);
        else QueueNavigation.shuffleNextCycle(songs, currentlyPlaying);
    }

    public static volatile boolean dontAdd = false;

    public static void prev() {
        if (SpotifyConnectMirror.isMirroring()) {
            SpotifyConnectMirror.previous();
            return;
        }
        if (ExternalPlayback.isMirroring()) {
            ExternalPlayback.previous();
            return;
        }
        if (MpPartyClient.interceptPrev()) return;
        if (!personalFmActive) RecommendationIntent.invalidate();
        // 私人 FM 没有"上一首"。原先的 curIdx <= 0 在实践中等于永远拦住：FM 队列以前每首歌都是一条
        // 独立的单曲队列。现在预备下一首会让队列真的长出历史，如果不改成无条件拦住，FM 就凭空多出
        // 一个官方客户端里并不存在的回退按钮。
        if (personalFmActive) return;
        if (!awaitingPlaybackAction && requestManualAutomixStep(-1)) {
            noteIslandTrackSelection(-1);
            return;
        }

        stepLocal(-1, null);
    }

    public static void next() {
        // 镜像态下「下一首」属于外部播放器：我们的队列是空的，走下面的路径会变成
        // 在本机悄悄起播一首自己的歌，而玩家的意图是让外部播放器切歌。
        if (SpotifyConnectMirror.isMirroring()) {
            SpotifyConnectMirror.next();
            return;
        }
        if (ExternalPlayback.isMirroring()) {
            ExternalPlayback.next();
            return;
        }
        if (MpPartyClient.interceptNext()) return;
        if (!personalFmActive) RecommendationIntent.invalidate();
        // FM 只在「队列里真的没有下一首」（预取还没回来）时才整体换批：
        // 换批走 playFm → stopExistingPlayThread，正在放的歌当场断掉、静音等网络。
        // 预取已把下一首接进队列时，落进下面的 requestManualSelection（原曲不停、
        // 就绪才交接）——FM 的 automix 因此与普通歌单同一条手动路径。
        if (personalFmActive && playList.isEmpty()) return;
        if (personalFmActive && curIdx + 1 >= playList.size()) {
            PersonalFmManager.requestNextBatchAsync();
            return;
        }
        if (playList.isEmpty()) {
            return;
        }

        // 手动切歌优先交给已经预解码好的 automix 备用轨，避免"关闭播放器 → 重新解析下载解码"的静音断点。
        if (!awaitingPlaybackAction && player != null && requestManualAutomixSkip()) {
            noteIslandTrackSelection(1);
            return;
        }

        if (!awaitingPlaybackAction && requestManualAutomixStep(1)) {
            noteIslandTrackSelection(1);
            return;
        }

        stepLocal(1, null);
    }

    /** 待播段的编辑与修订号更新共用账本的监视器。持锁期间不调用界面或启动播放。 */
    static final PlayNextLedger playNextLedger = new PlayNextLedger();

    /** 队列变化使 AUTOMIX 按旧顺序准备的曲目失效。 */
    static volatile long queueRevision;

    // A contiguous run of proven tail-only edits may reuse the same immediately following slot.
    private static volatile TailChanges tailChanges = new TailChanges(-1, -1);
    private record TailChanges(long from, long to) {}

    static void tailChanged() {
        long revision = queueRevision;
        TailChanges previous = tailChanges;
        tailChanges = new TailChanges(previous.to == revision - 1 ? previous.from : revision - 1, revision);
    }

    static boolean sameNext(long expected, long actual) {
        if (actual == expected) return true;
        TailChanges edits = tailChanges;
        return expected >= 0 && edits.to == actual && edits.from <= expected && expected < actual;
    }

    static boolean hasQueuedNext() {
        return PlaybackQueueEdits.hasQueuedNext();
    }

    public static int getQueuedNextCount() {
        return PlaybackQueueEdits.getQueuedNextCount();
    }

    public static boolean isQueuedNext(Music song) {
        return PlaybackQueueEdits.isQueuedNext(song);
    }

    public enum PlayNextResult { REJECTED, ROOM_HANDLED, STARTED, QUEUED }

    public static boolean playNext(Music song) {
        return playNextResult(song) != PlayNextResult.REJECTED;
    }

    /** 房间接管不代表已入队，直接起播也不产生待播项。 */
    public static PlayNextResult playNextResult(Music song) {
        return PlaybackQueueEdits.playNext(song);
    }

    public static int playNextBatch(List<Music> tracks) {
        return PlaybackQueueEdits.playNextBatch(tracks);
    }

    // Called under PLAYER_STATE_LOCK then the ledger. A new selection owns its future pending run.
    static int stageNextForSelection(List<Music> entries) {
        if (!(playThread instanceof PlayThread active)) return 0;
        var pending = active.manualSelection;
        if (pending == null || pending.naturalAdvance || !(pending.songs instanceof PlaybackQueue target)) return 0;
        int anchor = findQueueEntry(target, pending.index, pending.selectedSong);
        if (anchor < 0) return 0;
        if (pending.replaceQueue && target != playList) return target.stageAfter(anchor, entries);
        if (target != playList || anchor == curIdx) return 0;
        return enqueueAfterSelection(target, anchor, entries);
    }

    static int enqueueAfterSelection(PlaybackQueue target, int anchor, List<Music> entries) {
        int insertion = anchor + 1 + playNextLedger.pendingRun(target, anchor);
        int rank = playNextLedger.enqueueBatch(target, anchor, entries);
        // Going backwards can shift the audible slot. Its identity must stay stable until handover.
        if (insertion <= curIdx) curIdx += entries.size();
        queueRevision++;
        PlaybackResumeStore.queueEdited();
        return rank;
    }

    static boolean startQueuedBatch(List<Music> entries) {
        PlaybackQueue batch = new PlaybackQueue(entries);
        batch.stagePending(0, entries.size() - 1);
        currentPlaylistContext = null;
        play(batch, 0);
        List<Music> selected = selectedPlaybackQueue();
        return selected == batch || entries.size() == 1 && selected != null
                && !selected.isEmpty() && selected.get(0) == entries.get(0);
    }

    public static List<Music> getQueuedNextSongs() {
        return PlaybackQueueEdits.getQueuedNextSongs();
    }

    public static List<Music> queuedNextView(List<Music> previous) {
        return PlaybackQueueEdits.queuedNextView(previous);
    }

    public static boolean moveQueuedNext(int fromOffset, int toOffset) {
        return PlaybackQueueEdits.moveQueuedNext(fromOffset, toOffset);
    }

    public static boolean moveQueuedNext(int fromOffset, int toOffset, Music source, Music target) {
        return PlaybackQueueEdits.moveQueuedNext(fromOffset, toOffset, source, target);
    }

    public static boolean reorderQueuedNext(int[] order, List<Music> expected) {
        return PlaybackQueueEdits.reorderQueuedNext(order, expected);
    }

    public static boolean removeQueuedNext(int offset) {
        return PlaybackQueueEdits.removeQueuedNext(offset);
    }

    /** 只允许原队列、原播放位置上的最后一次删除原位撤销。令牌归发起操作的队列弹层持有。 */
    public static final class QueuedRemoval {
        private final List<Music> queue = playList;
        private final int current = curIdx;
        private final long revision = queueRevision;
        private final Music playing = currentlyPlaying;
        private final int offset;
        private final Music entry;

        QueuedRemoval(int offset, Music entry) {
            this.offset = offset;
            this.entry = entry;
        }

        public boolean isCurrent() {
            return queue == playList && current == curIdx && playing == currentlyPlaying && revision == queueRevision;
        }

        public boolean restore() {
            synchronized (playNextLedger) {
                if (!isCurrent() || current < 0 || current >= queue.size()
                        || offset > playNextLedger.pendingRun(queue, current)) return false;
                if (queue instanceof PlaybackQueue owned) owned.insertPending(current, current + 1 + offset, List.of(entry));
                else queue.add(current + 1 + offset, entry);
                playNextLedger.remember(entry);
                queueRevision++;
                if (offset > 0) tailChanged();
                PlaybackResumeStore.queueEdited();
                return true;
            }
        }
    }

    public static QueuedRemoval removeQueuedNextForUndo(int offset, Music expected) {
        return PlaybackQueueEdits.removeQueuedNextForUndo(offset, expected);
    }

    public static boolean removeQueuedNext(int offset, Music expected) {
        return PlaybackQueueEdits.removeQueuedNext(offset, expected);
    }

    public static int clearQueuedNextSongs() {
        return PlaybackQueueEdits.clearQueuedNextSongs();
    }

    static void clearQueuedNext() {
        PlaybackQueueEdits.clearQueuedNext();
    }

    public static boolean appendPrefetchedPersonalFmTrack(List<Music> expectedQueue, Music song) {
        return PlaybackQueueEdits.appendPrefetchedPersonalFmTrack(expectedQueue, song);
    }

    public static boolean setRoomNextTrack(Music next) {
        return PlaybackQueueEdits.setRoomNextTrack(next);
    }

    /**
     * 一起听房间：服务端说「现在就换下一首」，让播放线程用已经预解码好的那一首立刻交叠交接。
     *
     * <p>帧才是权威时刻。本机位置与房间时钟之间始终有几十毫秒抖动，按本地位置推算交叠点会让
     * 「帧先到还是本机先到」变成掷硬币；而帧先到时若走普通起播，本地刚叠上的尾巴会被整段掐掉。
     * 所以帧一到就交接，本机推算的 {@code fire} 只作为帧丢了时的兜底。</p>
     *
     * <p>与 {@link #requestManualAutomixSkip()} 同款：这里只置位，真正的交接仍在播放线程的
     * 10 ms 监督 tick 上完成，因此不会出现两个线程同时替换 player/session 的竞态。任一前置
     * 条件不满足（没有预备好的播放牌、那一首不是房间的下一个、用户关掉了无缝切换）都返回
     * false，调用方原样走旧的起播路径。</p>
     *
     * @return true 表示这次换歌已经交给交叠链路接走
     */
    public static boolean roomAutomixHandover() {
        try {
            if (!RoomAutomix.active()) return false;
            Thread active = playThread;
            if (!(active instanceof PlayThread)) return false;
            return ((PlayThread) active).requestRoomHandover();
        } catch (Throwable ignored) {
            // 房间换歌绝不能因为无缝路径上的意外而卡住：失败就当没有这条捷径。
            return false;
        }
    }
    /**
     * 房间里的 automix 交叠还剩多少毫秒；本机没在交叠时为 0。
     *
     * <p>存在的唯一理由是让一起听那一层知道「此刻这条时间轴正被两段播放着」。服务端心跳量的是
     * 本机播放头与房间位置之差，而交叠期间这两者本来就不该相等：一条在淡出，另一条刚从入口点
     * 淡进来，本机开始淡入的时刻又天然比房间晚几秒（帧延迟 + 一条落在软档里没纠的漂移 + 新
     * 播放牌的缓冲）。把那段读数拿去比硬阈值，就会在淡入还没结束时对刚进来的播放牌做一次硬跳
     * —— 用户报的「automix 听感被截断」正是这么来的。</p>
     *
     * <p>读的是执行器自己的渐变进度：暂停时由执行器平移内部时钟，所以暂停中的
     * 混音不会一边不动、一边把保护窗越推越长。</p>
     */
    public static long roomBlendRemainingMillis() {
        try {
            Thread active = playThread;
            if (!(active instanceof PlayThread)) return 0L;
            return ((PlayThread) active).blendRemainingMillis();
        } catch (Throwable ignored) {
            // 问不出长度就当没有交叠：纠偏照旧跑，最多是少了一层保护。
            return 0L;
        }
    }

    /**
 * 返回归一化到 {@code 0.0..1.0} 的持久化播放器音量。
 * 模组自有的 HUD 配置是权威来源，因此该值在完全重启 Minecraft 以及切换曲目后依然保留。
 */
    public static float getVolume() {
        return PlaybackControls.clampVolume(HudConfig.playerVolume);
    }

    /**
     * 界面上该显示的音量：正在镜像且知道外部播放器那一格时用它，否则回落到模组自己的持久化值。
     *
     * <p>{@link #getVolume()} 的语义要保持不变：它在起播时被直接喂给真正的音频播放器
     * （{@code player.setVolume(CloudMusic.getVolume())} 那几处），把它改成外部电平会让
     * 内置播放器按外部音量出声，退出镜像后还会留下一份被悄悄改掉的玩家音量设置。</p>
     */
    public static float displayVolume() {
        if (SpotifyConnectMirror.isMirroring()) return SpotifyConnectMirror.volumeOr(getVolume());
        return ExternalPlayback.volumeOr(getVolume());
    }

    // ─────────────────────────── 播放速度 ───────────────────────────

    /** 为什么现在不能改播放速度；界面在入口上置灰并说出 {@link #reason()}。 */
    public enum SpeedUnavailable {
        /**
         * 房间按原速的服务端时钟对齐每台成员（{@code MpPlayback.time} 拿本机位置与之比较后纠偏）。
         * 本机一旦变速，位置每秒偏掉 {@code speed - 1} 秒，接着被反复拉回，是一场拉锯。
         */
        IN_ROOM("一起听时由房间统一控制播放速度"),
        /** 出声的是外部播放器（镜像态），本模组拿不到它的变速通道。 */
        EXTERNAL("外部播放器的播放速度不归这里管"),
        /** 直播流没有可伸缩的素材。 */
        LIVE("直播不能变速");

        private final String reason;

        SpeedUnavailable(String reason) {
            this.reason = reason;
        }

        public String reason() {
            return reason;
        }
    }

    /**
     * 此刻能不能改播放速度；可以时返回 {@code null}。
     *
     * <p>判定的只是「真正在出声的是不是内置 deck」——只有它伸缩得了。没有歌在播<b>不算</b>不能改：
     * 值会套到下一首上，对话框照常能开，与 SPlayer 一致。只读现成的状态查询，不联网。</p>
     */
    public static SpeedUnavailable speedUnavailableNow() {
        if (isPlaybackSpeedLockedByRoom()) return SpeedUnavailable.IN_ROOM;
        if (LiveStreamSession.isActive()) return SpeedUnavailable.LIVE;
        if (ExternalPlayback.isMirroring() || SpotifyConnectMirror.isMirroring()) return SpeedUnavailable.EXTERNAL;
        return null;
    }

    /** 是否在需要按原速对齐的房间里（两套一起听任一在用）。 */
    private static boolean isPlaybackSpeedLockedByRoom() {
        return com.muoniumplayer.party.MpPartyClient.inRoom()
                || NeteaseListenTogetherService.isActive();
    }

    /**
     * 把此刻该生效的播放速度套到正在出声的 deck 上：活动的那一路，以及交接期还在淡出的那一路。
     *
     * <p>房间里一律套默认值。用户在进房前设的 1.5× 不能带进房间——那会让本机与房间时钟拉锯；
     * 退出房间后由 {@link PlaybackSpeed} 的监听器再把用户值套回去。</p>
     *
     * <p>与 {@link #setVolume(float, boolean)} 送给两路 deck 是同一个口径。新 deck 建出来之后调
     * {@link #applyPlaybackSpeedTo(AudioPlayer)}，让它出声之前就带上用户值。</p>
     */
    public static void applyPlaybackSpeedToActiveDecks() {
        AudioPlayer active = player;
        applyPlaybackSpeedTo(active);
        AudioPlayer fading = fadingOutPlayer;
        if (fading != null && fading != active) applyPlaybackSpeedTo(fading);
    }

    /** 把此刻该生效的播放速度套到一路 deck 上；{@code null} 时什么都不做。 */
    static void applyPlaybackSpeedTo(AudioPlayer deck) {
        if (deck == null) return;
        if (isPlaybackSpeedLockedByRoom()) {
            deck.applyUserSpeed(1.0f, 0, true);
            return;
        }
        deck.applyUserSpeed(PlaybackSpeed.speed(), PlaybackSpeed.semitones(), PlaybackSpeed.isPitchSynced());
    }

    /** 上一次观察到的「是否在房间里」；翻转时要把 deck 上的速度重新套一遍。 */
    private static volatile boolean playbackSpeedWasLockedByRoom;

    /**
     * 播放循环每 10 ms 调一次：只在进出房间的那一刻重新套一次速度。
     *
     * <p>进房时用户并没有改任何设置，{@link PlaybackSpeed} 的监听器不会响，但 deck 上还挂着进房前的
     * 1.5×——必须有人把它摘下来。绝大多数 tick 只是一次布尔比较。</p>
     */
    static void observePlaybackSpeedLock() {
        boolean locked = isPlaybackSpeedLockedByRoom();
        if (locked == playbackSpeedWasLockedByRoom) return;
        playbackSpeedWasLockedByRoom = locked;
        applyPlaybackSpeedToActiveDecks();
    }

    /**
 * 通过同一条路径为两个播放器界面和全局快捷键应用音量。
 * 数值会被量化到现有的百分之一配置精度。
 *
 * @return 持久化值是否发生了变化
 */
    public static boolean setVolume(float volume, boolean showNotice) {
        return PlaybackControls.setVolume(volume, showNotice);
    }

    /**
 * 按归一化的增量调整音量，并报告得到的百分比。
 */
    public static boolean adjustVolume(float delta) {
        return setVolume(displayVolume() + delta, true);
    }

    public static boolean seekByMillis(float deltaMillis) {
        return PlaybackControls.seek(deltaMillis, true, null);
    }

    /**
     * 把当前曲目跳到一个绝对位置。控制栏与歌词页的进度条原先各自直接调
     * {@code player.setPlaybackTime}，房间里那条路径绕过了传输控制权，会让拖条的人单独脱队；
     * 现在两处共用这一条，拦截与歌词对齐都只有一份。
     *
     * @return true 表示这次跳转已经生效（或已交给房间处理）
     */
    public static boolean seekToMillis(float absoluteMillis) {
        return seekToMillis(absoluteMillis, null);
    }

    public static boolean seekToMillis(float absoluteMillis, PlaybackSnapshot expected) {
        return PlaybackControls.seek(absoluteMillis, false, expected);
    }

    /**
     * 本地播放头<b>已经</b>移动之后通知 automix。
     *
     * <h2>为什么进度条必须过这一道</h2>
     *
     * <p>交叉淡化的曲线读的是<b>墙钟</b>（{@code (now − startedAt) / overlapMillis}），不是任何一张
     * 牌的位置。所以把新歌拖到 1:20 之后，那几条曲线还会照着「新歌刚从入点进来」继续跑完剩下的
     * 几秒：旧歌不停、新歌被低搁架与人声让路压着、音量从一半慢慢抬起来。用户听见的就是
     * 「我都拖走了那首还在响」。</p>
     *
     * <p>已经预备、还没点火的那一段不需要这里操心：{@code maybePreRollArmedDeck} 早就按位置复核过
     * 预卷牌有没有跑过头，而点火点被甩到身后由监督 tick 自己发现（{@code holdSeamForFreshCue}）——
     * 那一条判的是播放头与计划，与是谁移动了它无关。所以这里<b>不传位置</b>：本方法只能保证
     * 「动过」，真正该照哪个位置算，永远以本线程下一次读到的那个为准。</p>
     *
     * <p>本方法只做记账，<b>一张牌都不碰</b>：它会被界面线程、房间的帧处理线程、官方一起听的同步
     * 线程调到，而收尾要动两张牌、还要撤过渡动画，那些都归播放线程管。于是收尾排在它自己的
     * 10 ms tick 上，与自然结束时的交接同一根线程同一把锁。</p>
     */
    public static void onSeekApplied() {
        try {
            Thread active = playThread;
            if (!(active instanceof PlayThread)) return;
            ((PlayThread) active).recordSeek();
        } catch (Throwable ignored) {
            // 进度条是用户操作：automix 这边出任何意外都不能让它不生效。
        }
    }

    // ─────────────────────────── 播放记忆快照（PlaybackResumeStore 的捕获点） ───────────────────────────
    //
    // 恢复态没有音频时钟，但保存和展示仍须保留属于当前曲目的记忆位置。
    // 不能借此把 hasPlaybackClock 变成 true：那会让未起引擎的状态接受 seek。

    static PlaybackResumePoint restoredResumePoint() {
        PlaybackResumePoint resume = pendingResume.get();
        List<Music> queue = playList;
        int index = curIdx;
        if (resume == null || !resume.matches(currentlyPlaying) || queue == null
                || index < 0 || index >= queue.size()) return null;
        try {
            return resume.matches(queue.get(index)) ? resume : null;
        } catch (IndexOutOfBoundsException changedQueue) {
            return null;
        }
    }

    /** 当前展示曲目是否仍持有启动恢复记忆；不启动播放或创建音频时钟。 */
    public static boolean hasRestoredPlaybackMemory() {
        try {
            return restoredResumePoint() != null;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** 当前播放位置（毫秒）；未起播时保留匹配曲目的恢复位置。永不抛出。 */
    private static long currentPlaybackPositionMillis() {
        try {
            AudioPlayer active = player;
            if (active != null) return (long) active.getCurrentTimeMillis();
            PlaybackResumePoint resume = restoredResumePoint();
            return resume == null ? 0L : resume.positionFor(currentlyPlaying);
        } catch (Throwable ignored) {
            return 0L;
        }
    }

    static void wakePlaybackOwner() {
        if (playThread instanceof PlayThread owner) owner.selectionSignal.signal();
    }

    /** 切歌/队列推进等终态边界：无条件落盘。任何线程可调，store 内部自锁。 */
    static void saveQueueEdit() {
        synchronized (PLAYER_STATE_LOCK) {
            if (canRememberPlayback()) notePlaybackEvent();
        }
    }

    private static boolean canRememberPlayback() {
        List<Music> queue = playList;
        int index = curIdx;
        return queue != restoringWindow && currentlyPlaying != null && index >= 0 && index < queue.size()
                && queue.get(index) == currentlyPlaying && (player != null || restoredResumePoint() != null)
                && !personalFmActive && !MpPartyClient.inRoom() && !LiveStreamSession.isActive()
                && !ExternalPlayback.isMirroring() && !SpotifyConnectMirror.isMirroring();
    }

    static void notePlaybackEvent() {
        PlaybackResumeStore.requestSave(playList, curIdx, currentPlaybackPositionMillis(),
                playMode, currentPlaylistContext, 0L);
    }

    /** seek 去抖落盘（连拖进度条时不必每次都写）。 */
    static void noteSeekForResume() {
        PlaybackResumeStore.requestSave(playList, curIdx, currentPlaybackPositionMillis(),
                playMode, currentPlaylistContext, PlaybackResumeStore.MIN_INTERVAL_MILLIS);
    }

    /** 播放中的心跳落盘（15s 一拍，强杀时最多丢一段）。 */
    private static void noteHeartbeatForResume() {
        PlaybackResumeStore.requestSave(playList, curIdx, currentPlaybackPositionMillis(),
                playMode, currentPlaylistContext, PlaybackResumeStore.HEARTBEAT_MILLIS);
    }

    /** 用户主动选曲或清空队列时放弃续播。 */
    private static void discardResumeOffset() {
        pendingResume.set(null);
    }

    /** 只有明确的续播意图、且最终选中的是记忆曲目时才转交位置。 */
    private static long takeResumeOffset(Music selected, boolean resumeLastSession) {
        PlaybackResumePoint resume = pendingResume.getAndSet(null);
        return resumeLastSession && resume != null && resume.matches(selected)
                ? resume.positionMillis : 0L;
    }

    /** 在同一临界区选定目标和旧播放器，出锁后才发送听歌记录、停设备或重新起播。 */
    private static void stepLocal(int direction, PlayThread expected) {
        AudioPlayer active;
        Music previous;
        PlayList context;
        List<Music> queue;
        int target;
        boolean restart;
        synchronized (PLAYER_STATE_LOCK) {
            synchronized (playNextLedger) {
                if (expected != null && (playThread != expected || expected.playListChanged()
                        || expected.manualSelection != null || !expected.isSessionUsable(expected.session))) return;
                queue = playList;
                int base = playThread instanceof PlayThread owner ? owner.navigationBase(queue) : curIdx;
                target = QueueNavigation.manual(base, queue.size(), direction, playMode);
                if (target < 0) return;
                restart = awaitingPlaybackAction;
                active = player;
                if (!restart && active == null) return;
                previous = curIdx >= 0 && curIdx < queue.size() ? queue.get(curIdx) : null;
                context = playedFrom;
                if (expected == null) noteIslandTrackSelection(direction);
                discardResumeOffset();
                dontAdd = !restart;
                curIdx = target;
                if (restart) awaitingPlaybackAction = false;
                else playing.set(false);
            }
        }
        if (restart) {
            startPlaybackList(queue, target);
            return;
        }
        try {
            if (context != null && previous != null) previous.updPlayCount(context, active.getCurrentTimeSeconds());
        } finally {
            active.stopForReplacement();
            AudioPlayer.releaseLater(active::close);
        }
    }

    /**
     * Record a UI-only direction hint after the command passed room and queue gates.
     * The hint is consumed only when a new local playback session becomes audible.
     */
    private static void noteIslandTrackSelection(int direction) {
        Music current = currentlyPlaying;
        pendingIslandTrackFrom = current == null ? null : current.getStableKey();
        pendingIslandTrackDirection = direction < 0 ? -1 : 1;
        pendingIslandTrackAt = System.currentTimeMillis();
    }

    /** Discard stale direction hints when playback identity changes without consuming them. */
    public static void discardIslandTrackDirection() {
        pendingIslandTrackDirection = 0;
        pendingIslandTrackFrom = null;
        pendingIslandTrackAt = 0L;
    }

    /** Consume a manual direction only when the transition starts from the track that was selected. */
    public static int islandTrackDirection() {
        if (pendingIslandTrackDirection == 0 || pendingIslandTrackAt <= 0L
                || System.currentTimeMillis() - pendingIslandTrackAt > 10_000L) {
            discardIslandTrackDirection();
            return 0;
        }
        return pendingIslandTrackDirection;
    }

    public static String islandTrackDirectionFrom() {
        return islandTrackDirection() == 0 ? null : pendingIslandTrackFrom;
    }

    public static int consumeIslandTrackDirection(String fromTrackKey, String newTrackKey) {
        int direction = pendingIslandTrackDirection;
        String expectedFrom = pendingIslandTrackFrom;
        long at = pendingIslandTrackAt;
        discardIslandTrackDirection();
        if (direction == 0 || newTrackKey == null || newTrackKey.equals(fromTrackKey)
                || at <= 0L || System.currentTimeMillis() - at > 10_000L
                || expectedFrom != null && !expectedFrom.equals(fromTrackKey)) return 0;
        return direction;
    }

    /**
     * 请求正在播放的 {@code PlayThread} 用已经预解码好的下一首完成一次无缝交接。
     *
     * <p>这里只是"请求"：真正的交接仍然发生在播放线程的 10ms 监督 tick 上，和自然结束时的自动切歌
     * 走同一段 {@code performAutomixHandover}，因此不会出现两个线程同时替换 player/session 的竞态。
     * 任何一个前置条件不满足（无缝切换被关掉、下一首还没备好、备好的不是队列此刻预测的那一首、正在
     * 暂停、上一次淡化还没跑完）都返回 false，调用方原样走旧的切歌路径。</p>
     */
    private static boolean requestManualAutomixSkip() {
        try {
            if (!AutomixSettings.isEnabled()) return false;
            Thread active = playThread;
            if (!(active instanceof PlayThread)) return false;
            synchronized (PLAYER_STATE_LOCK) {
                return playThread == active && ((PlayThread) active).requestManualSkip();
            }
        } catch (Throwable ignored) {
            // 手动切歌是用户操作，绝不能因为无缝路径上的意外而卡住：失败就当没有这条捷径。
            return false;
        }
    }

    /** 未预备的手动上一首/下一首，不先改 curIdx，更不先停掉仍在出声的歌。 */
    private static boolean requestManualAutomixStep(int direction) {
        Thread active = playThread;
        return active instanceof PlayThread && ((PlayThread) active).requestManualStep(direction);
    }

    /** 渲染只读的选曲快照；真正的 currentlyPlaying/session 仍等音频交接才变。 */
    public static PlaybackPresentation playbackPresentation() {
        Music audible = currentlyPlaying;
        Thread active = playThread;
        if (active instanceof PlayThread) {
            PlayThread owner = (PlayThread) active;
            PlayThread.ManualSelection selection = owner.manualSelection;
            if (selection != null && owner.isSessionUsable(selection.session)) {
                AudioPlayer outgoing = owner.ownedPlayer;
                boolean paused = outgoing != null && outgoing.isUsable() && outgoing.isPausing() && !outgoing.isFinished();
                return new PlaybackPresentation(audible, selection.selectedSong, selection.requestNanos, paused);
            }
        }
        return new PlaybackPresentation(audible, null, 0L);
    }

    /** 搜索续播结果可能先于音频回来，此时应追加到待交接队列，而不是旧歌的队列。 */
    private static List<Music> selectedPlaybackQueue() {
        Thread active = playThread;
        if (active instanceof PlayThread) {
            PlayThread.ManualSelection selection = ((PlayThread) active).manualSelection;
            if (selection != null) return selection.songs;
        }
        return playList;
    }

    /**
     * 切换当前播放的暂停/继续。播放器界面的空格键与全局快捷键共用这一条路径，避免两处各写一份判空
     * 逻辑之后行为慢慢分叉；正在进行的无缝淡化由 {@code automixPlayback.tick} 一并挂起，这里不必特殊处理。
     *
     * @return 本次调用的实际结果；没有可操作的播放时返回 {@link PlayPauseResult#UNAVAILABLE}
     */
    public static PlayPauseResult togglePlayPause() {
        return togglePlayPause(null);
    }

    public static PlayPauseResult togglePlayPause(PlaybackSnapshot expected) {
        return PlaybackControls.togglePlayPause(expected);
    }

    static void resumeRestoredPlayback() {
        startPlaybackList(playList, curIdx, true);
    }

    /** 异步重载音频输出并在灵动岛回报结果（供设置页、播放栏菜单与输出信息弹层调用）。 */
    public static void reloadAudioOutputAsync() {
        PlaybackOutput.requestReload();
    }

    /**
     * 重新打开当前默认音频输出设备，保留当前解码位置与播放/暂停状态。
     * 先对活的 OpenAL sink 做原地重建；若 JSyn 引擎线程先前已因硬件掉线退出，则重启引擎并重挂当前 deck。
     */
    public static boolean reloadAudioOutput(boolean showNotice) {
        return PlaybackOutput.reload(showNotice);
    }

    public static String formatAudioDeviceName(String raw) {
        if (raw == null) return "";
        String trimmed = raw.trim();
        if (trimmed.startsWith("OpenAL Soft on ")) {
            trimmed = trimmed.substring("OpenAL Soft on ".length()).trim();
        }
        return trimmed;
    }

    /** {@link #togglePlayPause()} 的结果，供界面与快捷键决定要不要给反馈。 */
    public enum PlayPauseResult {
        /** 当前没有可暂停/继续的播放。 */
        UNAVAILABLE,
        PAUSED,
        RESUMED
    }

    /** 同步于待播账本。整队替换同时发布起始位置并使旧预备和待播身份失效。 */
    static void installQueue(List<Music> songs, int index) {
        synchronized (playNextLedger) {
            playList = songs;
            curIdx = index;
            dontAdd = false;
            clearQueuedNext();
            if (songs instanceof PlaybackQueue owned) {
                int staged = owned.takeStaged(index);
                if (staged > 0) playNextLedger.restore(songs, index, staged);
            }
        }
    }

    /**
     * 停下播放并把界面收回「未在播放」。
     *
     * <p>播放器本来没有这个状态：{@link #currentlyPlaying} 只会被换成下一首，从来不清空。本地
     * 歌单播完最后一首这样没问题 —— 队列还在，按一下播放就能重播。一起听不一样：房间放完最后
     * 一首、服务端广播停止之后，这一路播放的曲目和队列都属于房间，而房间已经空了。此时把
     * 「正在播放」留在那里，播放条就会一直挂着一个歌名和一条不动的进度条，点了也不会播。</p>
     *
     * <p>清完之后这几个静态字段与刚进游戏时逐字段相同（{@code player == null}、
     * {@code currentlyPlaying == null}、空队列），所以所有读它们的地方本来就处理过这种情况。</p>
     *
     * @param expected 只有正在播放的就是这一首时才停：房间的停止指令可能比用户手动点的下一首
     *                 晚到，不校验就会把用户刚点的歌掐掉。传 {@code null} 表示无条件停
     * @return 是否受理了这次停止；字段清空排在紧随其后的一次主线程回调里
     */
    @SneakyThrows
    public static boolean stopPlaybackAndClear(Music expected) {
        if (expected != null && currentlyPlaying != expected) return false;

        // 直播与引擎互斥的另一侧：显式停播把直播也收掉（底栏停止键的语义是"别响了"）。
        PersonalFmManager.clearPrefetchState();
        LiveStreamSession.stop("stopPlaybackAndClear");
        List<Music> stoppedQueue = playList;
        long stoppedGeneration = generation.get();

        // 走和「换一条队列」同一条收尾路径：它会让 session 失效、取消预备与正在淡出的另外两副
        // 牌，并关掉播放线程自己持有的那一副。
        stopExistingPlayThread();

        AudioPlayer active = player;
        if (active != null) {
            active.stopForReplacement();
            AudioPlayer.releaseLater(active::close);
        }
        // 字段清空排到主线程：界面上十几处都是「先判空、再取值」地读这两个 volatile 字段（最
        // 典型的是播放条歌名 lblMusicName），后台线程把它们从非空改成 null 的话，那两次读之间
        // 就能插进一个 NPE。渲染与客户端 tick 同在主线程，排上去之后这条缝根本不存在。
        MultiThreadingUtil.runOnMainThread(() -> {
            if (!clearStoppedQueue(stoppedQueue, stoppedGeneration, expected)) return;
            PlaybackResumeStore.requestClear();
        });
        return true;
    }

    /** 清空排到客户端后，即使新会话选择了同一首歌，也必须保留新队列。 */
    static boolean clearStoppedQueue(List<Music> stoppedQueue, long stoppedGeneration, Music expected) {
        synchronized (PLAYER_STATE_LOCK) {
            synchronized (playNextLedger) {
                if (playList != stoppedQueue || generation.get() != stoppedGeneration
                        || expected != null && currentlyPlaying != expected) return false;
                player = null;
                currentlyPlaying = null;
                installQueue(new ArrayList<>(), 0);
                playing.set(false);
                discardResumeOffset();
                return true;
            }
        }
    }

    /** 播放来源，用于记录播放时长。 */
    public static PlayList playedFrom = null;

    /**
     * 从搜索结果起播。
     *
     * <p>主流播放器在这里接的都是用户自己的播放上下文：点的是网易云的歌、而网易云确实登着时，
     * 只把用户点的那一首装进队列起播，随后用刷新过的"最近播放"续上后面的曲目 —— 搜索结果不是
     * 歌单，顺着它一路往下播是搜索关键词的排序，不是用户在听的东西。</p>
     *
     * <p><b>但这个上下文不是谁都有的，所以另一条路必须先判</b>：换别的音源（酷狗 / 汽水 / B 站 /
     * GD）点一首歌，或者网易云根本没登录时，退回与普通歌单完全同一条路 —— 整条列表当队列、
     * 从这一首往后播。原来这里不看音源也不看登录态，固定去拉网易云的最近播放，于是在酷狗的搜索
     * 结果里点一首，队列变成「1 首酷狗 + 上百首网易云听歌历史」；Cookie 过期时接口只回一份空历史，
     * 它又一声不吭地把整份搜索结果塞进队列。用户看到的症状就是「通知有时冒出来有时没有，
     * 而队列已经不是我点的那份了」。</p>
     *
     * <p>刻意先起播、再异步补队列：拉一次最近播放要走一次网络，让点击等它回来会有几百毫秒的"点了
     * 没反应"。补队列时会校验队列还是刚装进去的那一条，用户在这段时间里点了别的歌或者用了"下一首
     * 播放"就直接放弃追加。</p>
     *
     * @param selected      用户点的那一首
     * @param searchResults 当前搜索结果；没有续播上下文时它就是队列本身
     * @param selectedIndex {@code selected} 在搜索结果里的下标
     */
    public static void playFromSearchSelection(Music selected, List<Music> searchResults, int selectedIndex) {
        List<Music> results = searchResults == null
                ? Collections.<Music>emptyList() : new ArrayList<>(searchResults);
        // 搜索结果不是歌单，播放时长上报没有来源歌单可归属，与旧行为一致。
        currentPlaylistContext = null;

        if (selected == null || results.isEmpty()) {
            if (selected != null) play(Collections.singletonList(selected), 0);
            else play(results, selectedIndex);
            return;
        }

        if (!hasRecentPlayContext(selected)) {
            play(results, Math.max(0, Math.min(selectedIndex, results.size() - 1)));
            return;
        }

        play(Collections.singletonList(selected), 0);

        final List<Music> installedQueue = selectedPlaybackQueue();
        final MusicSourceIdentity source = MusicSourceIdentity.capture(selected.getSource());
        final List<Music> fallbackTail = tailAfterSelected(results, selectedIndex);
        MultiThreadingUtil.runAsync(() -> {
            List<Music> recent = NeteaseRecentPlaysService.fetchRecentSongs(
                    NeteaseRecentPlaysService.MAX_RECENT_SONGS);
            final boolean usedRecent = !recent.isEmpty();
            final List<Music> tail = usedRecent
                    ? NeteaseRecentPlaysService.buildTail(selected, recent)
                    : fallbackTail;
            MultiThreadingUtil.runOnMainThread(() -> {
                if (!source.invalidated()) appendSearchSelectionTail(installedQueue, selected, tail, usedRecent);
            });
        });
    }

    /**
     * 这次起播有没有「用户自己的续播上下文」可接。
     *
     * <p>判据用<b>曲目自己的来源</b>，不用 {@code MusicServices.getCurrentPlatform()}：当前音源
     * 是个全局设置，而用户完全可能挂着网易云音源去点一张汽水收藏的列表（那个列表就复用了
     * {@code searchResultList} 标记），那时候该接的是那份列表自己的后面，不是网易云的历史。</p>
     *
     * <p>登录态只查本地有没有 Cookie，不发请求：这一步在渲染线程上，一次点击多一次网络往返就是
     * 卡顿。Cookie 在但服务端已经作废的情况下，异步那趟只会回一份空历史，于是接的是搜索列表自己
     * 的后面 —— 与不接的效果一致。</p>
     */
    private static boolean hasRecentPlayContext(Music selected) {
        return selected.isNetease() && MusicServices.isLoggedIn(MusicPlatform.NETEASE);
    }

    /**
     * 普通歌单语义下「这一首后面还跟着什么」：从它的下一格一直到列表末尾，一格不多一格不少。
     *
     * <p>顺序必须正好是这样。旧写法兜底时把<b>整份</b>搜索结果接到后面，等于把用户点的那一首之前
     * 的那些歌塞到了它后面，跟直接点歌单里一行的行为不一致，也正是这里要修掉的一条。</p>
     */
    private static List<Music> tailAfterSelected(List<Music> results, int selectedIndex) {
        int from = selectedIndex + 1;
        if (from < 0 || from >= results.size()) return Collections.emptyList();
        return new ArrayList<>(results.subList(from, results.size()));
    }

    /**
     * 把 {@link #playFromSearchSelection} 拉到的队列尾部接到活队列上。必须在主线程调用。
     *
     * @param tail       要接上的曲目；空则什么都不做
     * @param usedRecent 尾部来自网易云最近播放而非搜索结果本身。只有前者会告诉用户，
     *                   因为后者就是这个列表本来该有的顺序，说一句"已接入"反而是在骗人
     */
    private static void appendSearchSelectionTail(List<Music> installedQueue, Music selected,
                                                  List<Music> tail, boolean usedRecent) {
        if (installedQueue == null || selected == null || tail == null || tail.isEmpty()) return;

        int appended;
        synchronized (playNextLedger) {
            // 队列必须还是当初装进去的那一条实例，并且仍然只有那一首：用户在这几百毫秒里换了歌、
            // 换了歌单、或者用"下一首播放"插了曲目，都不能再往里追加。
            if (selectedPlaybackQueue() != installedQueue || installedQueue.isEmpty() || MpPartyClient.inRoom()) return;
            Music head = installedQueue.get(0);
            if (head == null || !head.equals(selected)) return;

            List<Music> rest = new ArrayList<>(tail);
            // 用户点的这首如果就在历史里，它不该在队列里排两遍。
            rest.removeIf(head::equals);
            if (rest.isEmpty()) return;
            if (!(installedQueue instanceof PlaybackQueue owned)
                    || !owned.appendContinuation(1, rest, playMode == PlayMode.Random)) return;
            PlaybackResumeStore.queueEdited();
            appended = rest.size();
            // automix 之前按"没有下一首"预测过一次，递增 revision 让它重新预测并重新预解码。
            queueRevision++;
        }
        System.out.println("[NCM] 搜索起播：已接入" + (usedRecent ? "最近播放" : "搜索结果")
                + " " + appended + " 首");
        if (usedRecent) {
            DownloadDynamicIsland.showSearchQueueFromRecentPlays(appended);
        }
    }

    /**
     * 播放给定的列表中的所有歌曲
     *
     * @param songs    歌曲列表
     * @param startIdx 第一首播放的索引
     */
    @SneakyThrows
    /** The preview is a private copy. Only its own untouched playback queue can accept the tail. */
    public static void playPlaylist(PlayList source, int index) {
        MusicSourceIdentity account = MusicSourceIdentity.capture(source.getPlatform());
        List<Music> start = source.playableTracks();
        if (start.isEmpty() || account.invalidated()) return;
        if (!source.hasPreview()) {
            play(start, index);
            return;
        }
        List<Music> previous = selectedPlaybackQueue();
        play(start, index);
        List<Music> target = selectedPlaybackQueue();
        if (previous == target || !(target instanceof PlaybackQueue owned) || target.size() != start.size()) return;
        source.loadMusicsWithCallback(complete -> {
            if (account.invalidated() || !source.isMusicsLoaded() || complete.size() <= start.size()) return;
            for (int i = 0; i < start.size(); i++) {
                if (!java.util.Objects.equals(start.get(i).getStableKey(), complete.get(i).getStableKey())) return;
            }
            List<Music> tail = new ArrayList<>(complete.subList(start.size(), complete.size()));
            long started = System.nanoTime();
            synchronized (PLAYER_STATE_LOCK) {
                synchronized (playNextLedger) {
                    if (selectedPlaybackQueue() != owned || currentPlaylistContext != source
                            || MpPartyClient.inRoom()) return;
                    boolean keepNext = owned == playList && curIdx >= 0 && curIdx + 1 < owned.size();
                    if (owned.appendContinuation(start.size(), tail, playMode == PlayMode.Random)) {
                        queueRevision++;
                        if (keepNext) tailChanged();
                        PlaybackResumeStore.queueEdited();
                        PlaybackPerformance.Count.QUEUE_MERGED.mark();
                    } else PlaybackPerformance.Count.QUEUE_SKIPPED.mark();
                    PlaybackPerformance.elapsed(PlaybackPerformance.Metric.QUEUE_MERGE, started);
                }
            }
        });
    }

    public static void play(List<Music> songs, int startIdx) {
        RecommendationIntent.invalidate();
        exitPersonalFmSession();
        exitHeartMode();
        startPlaybackList(songs, startIdx);
    }

    /**
 * 启动一小批私人 FM 曲目，不应用普通的歌单播放模式。
 */
    @SneakyThrows
    public static void playFm(List<Music> songs, int startIdx) {
        if (songs == null || songs.isEmpty()) {
            System.err.println("[NCM] Ignoring empty personal FM batch.");
            return;
        }
        exitHeartMode();
        // 先退出心动模式再进 FM：FM 记下的「进入前的顺序」才是用户真正的那个，退出 FM 时才恢复得对。
        enterPersonalFmSession();
        startPlaybackList(songs, startIdx);
    }

    private static void startPlaybackList(List<Music> songs, int startIdx) {
        startPlaybackList(songs, startIdx, false);
    }

    @SneakyThrows
    private static void startPlaybackList(List<Music> songs, int startIdx, boolean resumeLastSession) {
        if (songs == null || songs.isEmpty()) {
            System.err.println("[NCM] Ignoring empty playlist.");
            return;
        }

        // 镜像模式开着时内部不起播：一个系统里只能有一个「正在播放」是真的，两个声源
        // 同放是体验事故，而把镜像悄悄切回内部又是一次玩家没要求的模式变更。
        // 这里是 play() 与 playFm() 的共用入口，拦这一处就够了，界面上不必各写一份。
        if (ExternalPlayback.refuseInternalPlayback()) return;
        if (SpotifyConnectMirror.refuseInternalPlayback()) return;

        // 直播流在响时点歌：先停掉直播再起引擎（与镜像同一互斥纪律，只是方向相反——
        // 用户点了明确的歌，直播让位是预期行为）。
        LiveStreamSession.stop("startPlaybackList");

        // 一起听房间里传输控制权归服务端：本地起播改成点歌，由服务端安排给全房同时播。
        // 房间自己下发的那一首会被放行（MpPlayback 起播时带着身份标记）。
        if (MpPartyClient.interceptStartPlayback(songs, startIdx)) {
            return;
        }

        // 旧队列即将被整条换掉，任何在途的 FM 预备结果都不再属于它。
        PersonalFmManager.clearPrefetchState();

        // 浅拷贝列表以避免打乱时影响来源歌单；FM 会话始终保持接口返回顺序。
        boolean batch = songs instanceof PlaybackQueue prepared && prepared.stagedCount() > 0;
        List<Music> safeSongList = batch || resumeLastSession && songs == playList ? songs : new PlaybackQueue(songs);
        if (!batch && !resumeLastSession && !personalFmActive && playMode == PlayMode.Random) {
            startIdx = handleRandomPlayMode(safeSongList, startIdx);
        }

        startIdx = Math.max(0, Math.min(normalizeStartIndex(startIdx), safeSongList.size() - 1));
        long resumeOffset = takeResumeOffset(safeSongList.get(startIdx), resumeLastSession);
        Thread active = playThread;
        if (active instanceof PlayThread
                && ((PlayThread) active).requestManualSelection(safeSongList, startIdx, true)) return;

        stopExistingPlayThread();
        startNewPlayThread(safeSongList, startIdx, resumeOffset);
    }

    public static boolean isPersonalFmActive() {
        return personalFmActive;
    }

    public static synchronized void enterPersonalFmSession() {
        if (!personalFmActive) {
            playModeBeforePersonalFm = playMode;
            personalFmActive = true;
            playMode = PlayMode.Sequential;
        }
    }

    public static synchronized void exitPersonalFmSession() {
        if (!personalFmActive) return;
        personalFmActive = false;
        playMode = playModeBeforePersonalFm;
        PersonalFmManager.clearPrefetchState();
    }

    /** 当前是否处在心动模式会话里（播放键图标、侧栏按钮的点亮状态都读它）。 */
    public static boolean isHeartModeActive() {
        return heartModeActive;
    }

    /**
     * 用一批智能播放推荐起播，并进入心动模式。曲目为空时什么都不做（调用方据此给出失败提示）。
     * 与 {@link #playFm} 不同：这批是完整队列，播完即止，不再继续拉取。
     */
    public static void playHeartMode(List<Music> songs) {
        if (songs == null || songs.isEmpty()) return;
        exitPersonalFmSession();
        if (!heartModeActive) {
            playModeBeforeHeartMode = playMode;
            heartModeActive = true;
            playMode = PlayMode.Sequential;
        }
        startPlaybackList(songs, 0);
    }

    /** 结束心动模式并恢复进入前的播放顺序。不在心动模式时什么都不做。 */
    public static synchronized void exitHeartMode() {
        if (!heartModeActive) return;
        heartModeActive = false;
        playMode = playModeBeforeHeartMode;
    }

    /**
     * 使当前播放会话失效（逻辑取消），用于切歌/切列表前阻止旧歌词任务污染新状态。
     * 不在此 increment generation：新歌 beginNewSession() 时再递增。
     */
    private static void invalidateCurrentSession() {
        PlaybackSession old = currentSession;
        if (old != null) {
            old.invalidate();
        }
    }

    /**
     * 开始播放一首新歌时生成唯一 Session：先失效旧 Session，再递增 generation，最后绑定新 Session。
     */
    public static PlaybackSession beginNewSession(Music song) {
        PlaybackSession old = currentSession;
        if (old != null) {
            old.invalidate();
        }
        long id = generation.incrementAndGet();
        PlaybackSession session = new PlaybackSession(id, song.getStableKey(), song.getId());
        currentSession = session;
        return session;
    }

    private static void stopExistingPlayThread() {
        invalidateCurrentSession();
        Thread previousThread = playThread;
        if (previousThread == null) return;

        doBreak = true;
        playing.set(false);
        if (previousThread instanceof PlayThread) {
            ((PlayThread) previousThread).cancelPlayback();
        } else {
            previousThread.interrupt();
        }
        // 取消是逻辑上的立即完成；旧线程自行在可中断点释放下载/解码资源。
        // 新歌不再等待旧线程的网络或转码收尾，避免主线程被 join 卡住。
        if (playThread == previousThread) {
            playThread = null;
        }
    }

    /**
     * 直播起播前只发取消信号，不等待旧线程的网络/转码收尾；新直播会话立即接管。
     */
    static void stopExistingPlayThreadForLiveStream() {
        PersonalFmManager.clearPrefetchState();
        stopExistingPlayThread();
    }

    /**
     * 直播起播前的 FM 会话退出（{@link LiveStreamSession#start} 调用）：引擎停了
     * {@code personalFmActive} 不能还挂着，否则 FM 专属的按钮语义会泄漏到直播态。
     * {@code exitPersonalFmSession} 是 synchronized 的静态方法，直播线程进来排队即可。
     */
    static void exitPersonalFmSessionForLiveStream() {
        exitPersonalFmSession();
    }

    private static int handleRandomPlayMode(List<Music> songs, int startIdx) {
        if (songs instanceof PlaybackQueue queue) {
            return queue.shuffle(Math.max(-1, Math.min(startIdx, queue.size() - 1)), 0, null);
        }
        if (startIdx == -1) {
            Collections.shuffle(songs);
        } else {
            Music selectedMusic = songs.get(startIdx);
            Collections.shuffle(songs);
            startIdx = findQueueEntry(songs, startIdx, selectedMusic);
        }
        return startIdx;
    }

    private static int normalizeStartIndex(int startIdx) {
        return startIdx == -1 ? 0 : startIdx;
    }

    private static void startNewPlayThread(List<Music> songs, int startIdx, long resumeOffset) {
        // 偏移由明确的续播入口转交；普通点歌传入 0，线程不再偷取全局记忆。
        PlayThread next = new PlayThread(songs, startIdx, Math.max(0L, resumeOffset));
        // 守护线程不阻塞 JVM 退出，正常切歌仍由 stopExistingPlayThread 显式取消。
        next.setDaemon(true);
        synchronized (PLAYER_STATE_LOCK) {
            if (songs != playList || startIdx != curIdx) installQueue(songs, startIdx);
            playThread = next;
            awaitingPlaybackAction = false;
            doBreak = false;
            playing.set(false);
        }
        next.start();
    }

    static volatile boolean doBreak = false;

    static AtomicBoolean playing = new AtomicBoolean(true);

    private static final AtomicBoolean playbackShutdown = new AtomicBoolean();

    static {
        // 用户改了播放速度：套到正在出声的两路 deck 上。房间里这一次也会被 applyPlaybackSpeedTo
        // 改写成默认值，所以用户值只是先存着，出房后再由 observePlaybackSpeedLock 套回去。
        PlaybackSpeed.addListener((speed, semitones, pitchSync) -> applyPlaybackSpeedToActiveDecks());
        // 游戏退出时的显式收尾：走与换歌同一条取消链路（invalidate session + cancelPlayback），
        // 让解码器/混音链在 JVM 存活期间就被打断并释放，而不是等守护线程被 JVM 直接遗弃。
        // 不等待 PlayThread。持久化的 JSyn 输出独立于歌曲，退出时由合成器限时等候设备清理。
        Runtime.getRuntime().addShutdownHook(new Thread(CloudMusic::shutdownPlayback, "MuoniumPlayer-PlaybackShutdown"));
    }

    /** Hosts with closeable module loaders must finish before their classes become inaccessible. */
    public static void shutdownPlayback() {
        if (!playbackShutdown.compareAndSet(false, true)) return;
        try {
            finishPlaybackForExit();
        } finally {
            // On Windows an active private OpenAL context can abort process detach.
            // Cancelling a deck alone leaves the shared output stream alive.
            repackage.processing.sound.Engine.shutdownOutput();
        }
    }

    private static void finishPlaybackForExit() {
        // 先把「最后听到的位置」写进快照，再做播放收尾——收尾会拆掉播放器，
        // 之后就再也读不到位置了。store 全 catch，钩子里不可能被它拖住。
        try {
            PlaybackResumeStore.flushPending();
            if (canRememberPlayback()) {
                PlaybackResumeStore.noteTrackEvent(playList, curIdx, currentPlaybackPositionMillis(),
                        playMode, currentPlaylistContext);
            }
        } catch (Throwable ignored) {
        }
        doBreak = true;
        playing.set(false);
        HudConfig.flushVolumeSave();
        LiveStreamSession.shutdown();
        Thread active = playThread;
        if (active instanceof PlayThread) {
            ((PlayThread) active).cancelPlayback();
        } else if (active != null) {
            active.interrupt();
        }
        // 全局分析池只在游戏退出时关闭，普通切歌只取消所属任务。
        com.muoniumplayer.automix.inference.FoliaMusicSeparator.shutdown();
        AutomixWork.shutdown();
    }

    static String preparationFailure(FutureTask<Void> task, long elapsedNanos) {
        if (task == null || task.isDone()) return "播放准备意外结束";
        return elapsedNanos >= 90_000_000_000L ? "播放准备超时" : null;
    }

    private static class PlayThread extends Thread {
        private volatile List<Music> songs;
        private final Music startEntry;
        private final String startTrackKey;
        /**
         * 起始曲目的续播偏移（毫秒，≥0）。只对队列的第一首生效一次，消费即归零；
         * 0 与「没有偏移」在这里合流——playFrom(0) 与 play() 对一首还没出声的
         * deck 等价，不值得为它分叉两条起播路径。仅在播放线程上读写。
         */
        private long startOffsetMillis;
        private final AtomicBoolean cancelled = new AtomicBoolean(false);
        private volatile PlaybackSession session;
        private volatile AudioPlayer ownedPlayer;
        /** 下一首曲目已解码完成，正在空闲播放牌上静默等待。 */
        private volatile ArmedTrack armed;
        private volatile AudioPlayer incomingForHandover;
        private final PlaybackTransfer startupIO = new PlaybackTransfer();
        private final SelectionSignal selectionSignal = new SelectionSignal();
        private volatile ManualSelection manualSelection;
        // Keep the audible session intact. Another step starts at the unavailable row, even after the deck ends.
        private record FailedRow(int index, Music song, long revision, PlaybackSession session,
                                 long access, Quality requestedQuality) {}
        private FailedRow failedRow;

        private void rememberUnavailable(ManualSelection selection) {
            if (selection.failure != null && !(selection.failure instanceof CancellationException)
                    && selection.songs == songs && !selection.replaceQueue) {
                failedRow = new FailedRow(selection.index, selection.selectedSong, selection.queueRevision, selection.session,
                        CrossSourceSwitcher.accessRevision(), quality);
            }
        }

        // Called under PLAYER_STATE_LOCK and playNextLedger.
        private int navigationBase(List<Music> queue) {
            FailedRow row = failedRow;
            if (row == null || row.session != session || row.revision != queueRevision || queue != songs
                    || row.access != CrossSourceSwitcher.accessRevision() || row.requestedQuality != quality
                    || row.index < 0 || row.index >= queue.size() || queue.get(row.index) != row.song) return curIdx;
            return row.index;
        }
        private volatile ManualSelection naturalSelection;
        private final PreparationSchedule schedule = new PreparationSchedule();
        private volatile boolean preparingSong;
        private volatile long pendingStartNanos;
        private boolean finishingTrack;
        private ArmedTrack skipInFlight;
        private long preparingRequestNanos;
        private final PlaybackPerformance performance = new PlaybackPerformance();
        private long firstRequest = System.nanoTime();
        private volatile long recentPreparationMillis;
        private long presentationRevision = Long.MIN_VALUE;
        private long presentationAfter;
        private volatile Quality scheduledQuality = quality;
        private volatile long islandRequestNanos;
        private volatile long islandRequestSession = Long.MIN_VALUE;
        /** 后台预备任务运行期间为 true，确保同一时间只有一次预备在进行。 */
        private volatile boolean arming;
        /** 当前预备的所有权令牌；队列修订时取消其独占分析任务。 */
        private volatile ArmPreparation armPreparation;
        // Only the transfer phase can be redirected. The analysis worker owns its deck exclusively.
        private record ArmTransfer(ArmPreparation owner, Music song, int index, long generation,
                                   long revision, Quality quality, PlaybackTransfer io) {}
        private ArmTransfer transferableArm;

        /** 本线程最后响应过的队列修订号；用户改动队列会使预备失效。 */
        private volatile long seenQueueRevision = -1L;
        /** 当预备好的播放牌接管时由等待循环设置，使 {@code run()} 跳过重新开始。 */
        private volatile boolean automixHandover;
        /**
 * 当用户按下的"下一首"应由已预备的播放牌来服务时，由 {@link #requestManualSkip()} 设置。
 * 等待循环在下一个 tick 消费它，因此交接总是在播放线程上执行，即使请求来自界面线程。
 */
        private volatile boolean manualSkipRequested;
        /**
         * 一起听房间下发的换歌帧要求立刻做一次交叠交接，见 {@link #requestRoomHandover()}。
         *
         * <p>与手动切换同一套「置位 → 由播放线程在下一个 tick 消费」的做法：交接永远发生在
         * 播放线程上，即使请求来自网络线程。</p>
         */
        private volatile boolean roomHandoverRequested;
        private final AudioPrefetch audioPrefetch = new AudioPrefetch(PLAYER_STATE_LOCK);
        /** 仅托管宿主播放牌；曲线、暂停时钟和音频任务归独立执行器。 */
        private final AutomixTransitionEngine<AudioPlayer> automixPlayback =
                new AutomixTransitionEngine<>(AUTOMIX_DECKS, AutomixAudioTasks.INSTANCE,
                        new AutomixTransitionEngine.Listener<AudioPlayer>() {
                            @Override
                            public void setPaused(boolean paused) {
                                if (playThread == PlayThread.this) AutomixTransitionAnimation.setPaused(paused);
                            }

                            @Override
                            public void releaseOutgoing(AudioPlayer outgoing) {
                                releaseFadedDeck(outgoing);
                            }
                        });
        /**
         * 混音进行中有人拖了进度条，见 {@link #recordSeek()}。
         *
         * <p>与 {@link #manualSkipRequested} 同一套「别的线程只置位，本线程的 10 ms tick 消费」：
         * 收尾要动两张牌（把进场方拉平、把出场方放掉）还要撤掉过渡动画，那些都归这根线程管。
         * 从界面线程直接 {@code finishAutomixFade()} 会跟正在跑的 {@code automixPlayback.tick} 抢
         * 同一个 {@code automixPlayback.current()}，最坏的情况是两张牌各自被释放一次。</p>
         */
        private volatile boolean seekDuringFadeRequested;
        /**
         * 顶住交接、等一条新接缝的截止墙钟时间；{@code 0} 表示没在顶。见
         * {@link #holdSeamForFreshCue(AudioPlayer)}。
         */
        private volatile long seamHoldUntil;
        private volatile long lastEngineRecoveryProbeAt;

        /** 包内播放牌方法的宿主适配；不在此计算曲线，也不改变原有直写路径。 */
        private static final AutomixTransitionEngine.DeckAccess<AudioPlayer> AUTOMIX_DECKS =
                new AutomixTransitionEngine.DeckAccess<AudioPlayer>() {
                    @Override
                    public boolean isPaused(AudioPlayer deck) {
                        return deck.isUsable() && !deck.isFinished() && deck.isPausing();
                    }

                    @Override
                    public boolean canPause(AudioPlayer deck) {
                        return deck.isUsable() && !deck.isPausing();
                    }

                    @Override
                    public void pause(AudioPlayer deck) { deck.pause(); }

                    @Override
                    public void resume(AudioPlayer deck) { deck.unpause(); }

                    @Override
                    public void stopForReplacement(AudioPlayer deck) { deck.stopForReplacement(); }

                    @Override
                    public void restore(AudioPlayer deck) {
                        deck.setFadeGain(1.0f);
                        deck.resetAutomixProcessing();
                    }

                    @Override
                    public float loudnessGain(AudioPlayer deck) { return deck.appliedTrackLoudnessGain(); }

                    @Override
                    public void writeIncoming(AudioPlayer deck, float gain, float bassDb,
                                              float vocalDepth, float midDb, float highDb) {
                        deck.applyAutomixFrame(gain, bassDb, vocalDepth, midDb, highDb);
                    }

                    @Override
                    public void writeOutgoing(AudioPlayer deck, float gain, float bassDb,
                                              float vocalDepth, float midDb, float highDb,
                                              float tempo, float pitch) {
                        deck.applyOutgoingAutomixFrame(gain, bassDb, vocalDepth, midDb, highDb, tempo, pitch);
                    }
                };

        public PlayThread(List<Music> songs, int startIdx) {
            this(songs, startIdx, 0L);
        }

        public PlayThread(List<Music> songs, int startIdx, long startOffsetMillis) {
            this.songs = songs;
            this.setName("Play Thread");

            Music startSong = songs != null && startIdx >= 0 && startIdx < songs.size()
                    ? songs.get(startIdx) : null;
            this.startEntry = startSong;
            this.startTrackKey = startSong == null ? null : startSong.getStableKey();
            this.startOffsetMillis = Math.max(0L, startOffsetMillis);
        }

        /**
         * 连续跳过的上限。整张歌单都是 VIP 专享时不能一路跳到底 —— 那等于把用户的歌单静默清空，
         * 到了上限就停下让用户处理（换歌单，或关掉自动跳过）。
         */
        private static final int ROOM_SKIP_LIMIT = 8;

        private int consecutiveRoomSkips;

        @Override
        public void run() {
            // 起始位置已随队列提交，迟到的线程不得重新写回旧目标。
            if (isPlaybackCancelled() || playThread != this || playListChanged()) return;

            try {
                if (awaitStartupChoice()) runPlaybackLoop();
            } catch (Throwable failure) {
                // 最后一道防线。播放链路里任何漏网的 Throwable（解码器 LinkageError、内存不足、
                // 第三方源解析里意外的 Error）如果直接逃出 run()，Play Thread 会静默死亡：
                // playing 留在 true、灵动岛不收尾、也不会有任何提示，表现为"下载完成却不播放"。
                // 这里统一提示一次并复位成"等待用户操作"，与解析失败不自动跳下一首保持一致。
                if (!isPlaybackCancelled() && !playListChanged()) {
                    handlePlayerInitializationError(currentlyPlaying, failure);
                    awaitingPlaybackAction = true;
                } else {
                    failure.printStackTrace();
                }
                if (playThread == this && !isPlaybackCancelled()) playing.set(false);
            } finally {
                audioPrefetch.cancel();
                cancelNaturalSelection();
                // 正在混音中途的播放牌不是活动播放器，所以其他任何路径都不会释放它。
                cancelManualSelection();
                cancelArmedTrack();
                finishAutomixFade();
            }
        }

        /** Only a new owner replacing unresolved audio waits. Further clicks update its row in place. */
        private boolean awaitStartupChoice() throws InterruptedException {
            while (pendingStartNanos != 0) {
                long remaining;
                synchronized (PLAYER_STATE_LOCK) {
                    if (isPlaybackCancelled() || playThread != this) return false;
                    remaining = SelectionSignal.QUIET_TIME - (System.nanoTime() - pendingStartNanos);
                    if (remaining <= 0) {
                        pendingStartNanos = 0;
                        break;
                    }
                }
                java.util.concurrent.TimeUnit.NANOSECONDS.sleep(remaining);
            }
            return !isPlaybackCancelled() && playThread == this;
        }

        private void runPlaybackLoop() throws InterruptedException {
            while (shouldContinuePlayback()) {
                if (playListChanged()) {
                    break;
                }

                if (automixHandover) {
                    // 已预备的播放牌已经在出声，并拥有 curIdx/session/lyrics。无需
                    // 再启动什么；只需恢复监督当前正在播放的曲目。
                    automixHandover = false;
                    resetArmState();
                } else {
                    Music currentSong;
                    synchronized (playNextLedger) {
                        if (playListChanged() || curIdx < 0 || curIdx >= songs.size()) break;
                        currentSong = songs.get(curIdx);
                    }
                    if (NeteaseListenTogetherService.shouldHostSkip(currentSong)) {
                        if (!skipRoomTrack(currentSong)) break;
                        continue;
                    }
                    consecutiveRoomSkips = 0;
                    prepareForPlayback(currentSong);

                    if (!playSong(currentSong)) {
                        // 绝不自动跳过播放失败的曲目。保持失败歌曲处于选中状态，并
                        // 等待用户重试、选择上一首/下一首，或另选一首歌。
                        if (playThread == this && !isPlaybackCancelled()) {
                            awaitingPlaybackAction = !playListChanged() && !doBreak;
                            playing.set(false);
                        }
                        break;
                    }

                    awaitingPlaybackAction = false;
                    resetArmState();
                }

                waitForPlaybackCompletion();
                if (automixHandover) {
                    // curIdx、session 和活动播放器已由交接本身推进。
                    continue;
                }

                cancelArmedTrack();
                finishAutomixFade();
                if (isPlaybackCancelled() || playListChanged() || awaitingPlaybackAction
                        || session == null || !session.isActive()) {
                    break;
                }
                handlePlaybackCompletion();
                updateCurrentIndex();
                if (personalFmActive && curIdx >= playList.size()) {
                    PersonalFmManager.requestNextBatchAsync();
                    break;
                }
            }
        }

        private boolean shouldContinuePlayback() {
            return curIdx >= 0 && curIdx < playList.size() && !doBreak && !isPlaybackCancelled();
        }

        private boolean isPlaybackCancelled() {
            return cancelled.get() || this.isInterrupted();
        }

        private boolean isSessionUsable(PlaybackSession targetSession) {
            return !isPlaybackCancelled() && targetSession != null && targetSession.isActive()
                    && !playListChanged();
        }

        private void cancelPlayback() {
            if (!cancelled.compareAndSet(false, true)) return;
            PlaybackSession activeSession = session;
            if (activeSession != null) activeSession.invalidate();
            interrupt();
            startupIO.cancel();
            audioPrefetch.cancel();
            AudioPlayer activePlayer;
            ArmedTrack prepared;
            AutomixTransitionEngine.Transition<AudioPlayer> fade;
            synchronized (PLAYER_STATE_LOCK) {
                cancelNaturalSelection();
                cancelManualSelection();
                activePlayer = ownedPlayer;
                cancelArmPreparation();
                prepared = armed;
                armed = null;
                cancelTrackAnalysis(prepared);
                fade = automixPlayback.detachForReplacement();
                manualSkipRequested = false;
                roomHandoverRequested = false;
                seamHoldUntil = 0L;
                if (activePlayer != null) activePlayer.stopForReplacement();
                if (prepared != null && prepared.deck != null) prepared.deck.stopForReplacement();
                if (fade != null) {
                    if (fadingOutPlayer == fade.outgoing()) fadingOutPlayer = null;
                }
                if (playThread == this) {
                    playing.set(false);
                    AutomixTransitionAnimation.cancel();
                }
            }
            AudioPlayer.releaseLater(() -> {
                try {
                    if (activePlayer != null) {
                        NeteasePlaybackHistoryReporter.finish(activePlayer,
                                NeteasePlaybackHistoryReporter.EndReason.REPLACED);
                        KuGouPlaybackReporter.finish(activePlayer, KuGouPlaybackReporter.EndReason.REPLACED);
                        ListeningStats.finish(activePlayer);
                    }
                } finally {
                    PlaybackDeckFactory.closeQuietly(activePlayer);
                    if (prepared != null) PlaybackDeckFactory.closeQuietly(prepared.deck);
                    if (fade != null) {
                        PlaybackDeckFactory.closeQuietly(fade.outgoing());
                        PlaybackDeckFactory.closeQuietly(fade.incoming());
                    }
                }
            });
        }

        private boolean playListChanged() {
            return playList != songs;
        }

        /** 房主跳过试听曲时只线性推进，单曲循环也不能回头。提示和取流均在账本锁外。 */
        private boolean skipRoomTrack(Music song) {
            boolean exhausted;
            synchronized (playNextLedger) {
                if (playThread != this || playListChanged() || isPlaybackCancelled()) return false;
                if (curIdx < 0 || curIdx >= songs.size() || songs.get(curIdx) != song) return true;
                exhausted = ++consecutiveRoomSkips > ROOM_SKIP_LIMIT || curIdx + 1 >= songs.size();
                if (exhausted) {
                    awaitingPlaybackAction = true;
                    playing.set(false);
                } else {
                    curIdx++;
                }
            }
            if (exhausted) {
                DownloadDynamicIsland.showListenTogetherNothingPlayable(consecutiveRoomSkips);
                consecutiveRoomSkips = 0;
            } else {
                DownloadDynamicIsland.showListenTogetherVipSkip(song.getName(), NeteaseListenTogetherService.skipReason());
            }
            return !exhausted;
        }

        private void prepareForPlayback(Music song) {
            stopPreviousPlayer();
            if (!isPlaybackCancelled() && playThread == this) loadMusicCover(song);
        }

        /**
         * 「只拿到试听片段」的归因文案：汽水按时下状态说真话，其他平台维持原判。
         *
         * <p>判定依据不是解码时长（那只说明「是试听」），而是取流层随流上传的权益状态：
         * 本机签名后端不在 → 临时降级，就绪后重播即得；未登录 → 登录后可放；
         * 都不是 → 才轮到「账号权益拿不到完整版」。此前一律归因「当前账号」，
         * 用户在后端未就绪时被误导去检查自己的会员。</p>
         */
        private static String trialFailureReason(Music song) {
            if (song != null && song.isQishui()) {
                if (!QishuiBackend.peekAvailable()) {
                    return "本机签名后端未就绪，就绪后重播可获取完整版";
                }
                if (!QishuiMusicService.isLoggedIn()) {
                    return "汽水账号未登录，登录后可播放完整版";
                }
                return "当前账号权益拿不到完整版";
            }
            if (song != null && song.getSource() == MusicPlatform.QQ) {
                // QQ 有取流层的 result 码，按码表说人话（对齐 QQMusicApi download.md）；
                // 解码时长只说明「播了半首」，为什么是半首由这里回答。
                switch (song.getQqResultCode()) {
                    case 104003:
                        return "需要 QQ 音乐绿钻会员（或该曲无版权）";
                    case 104004:
                        return "QQ 取流 VKey 失败，重播一次通常可恢复";
                    case 104013:
                        return "QQ 音乐登录设备已达上限，请在 App 内移除设备后重播";
                    default:
                        break;
                }
                return "当前账号只能拿到试听片段";
            }
            return "当前账号只能拿到试听片段";
        }

        private boolean playSong(Music song) {
            preparingRequestNanos = firstRequest != 0L ? firstRequest : System.nanoTime();
            firstRequest = 0L;
            preparingSong = true;
            try (var binding = startupIO.bind()) {
                return prepareAndPlaySong(song);
            } finally {
                preparingSong = false;
            }
        }

        private boolean prepareAndPlaySong(Music song) {
            if (isPlaybackCancelled()) return false;

            // 取消与新会话发布共用短锁，旧线程不能在检查后抢占新会话的 generation。
            synchronized (PLAYER_STATE_LOCK) {
                if (isPlaybackCancelled() || playThread != this || playListChanged()) return false;
                session = CloudMusic.beginNewSession(song);
                islandRequestNanos = preparingRequestNanos;
                islandRequestSession = session.sessionId;
                currentlyPlaying = song;
            }
            // 起播即销账：这一首已经轮到它播了，用户为它点的那次"下一首播放"到此兑现。
            PlaybackQueueEdits.noteQueuedTrackStarted(song);
            // 封面可能已经由上一轮预加载完成；切歌这一刻才把它提升为活动主题色与歌词渐变
            // 端点。代表色同款提升：否则渐变歌词要等新封面下载完才换色（预加载过的歌切过去
            // 一直是上一首的渐变）。发布口只有 publishCoverColors 一个，五条起播路径全走它。
            publishCoverColors(song);
            // 有了 FM 预备之后，推进不再每首都经过 PersonalFmManager.requestBatch，界面同步必须在这里补。
            if (personalFmActive) PersonalFmManager.noteFmTrackStarted(song);
            // 动态封面查找是可选的，绝不会阻塞音频启动或静态封面渲染。
            loadDynamicMusicCover(song);

            CachedStart cached = CachedStart.find(song);
            if (!isSessionUsable(session)) return false;
            if (cached != null) {
                if (initializeAndPlaySong(song, null, session, cached.file())) {
                    if (isSessionUsable(session)) DownloadDynamicIsland.showPlaybackQuality(
                            song.getPlaybackQuality().getDisplayName(), cached.format());
                    return true;
                }
                if (!isSessionUsable(session) || ownedPlayer != null && ownedPlayer == session.player) return false;
            }
            Tuple<String, String> playUrl = song.getPlayUrl();
            if (!isSessionUsable(session)) return false;

            if (playUrl == null) {
                // 官方链路与解灰都已扑空：最后试一次跨平台换源 —— 拿曲名 / 艺人去别的平台
                // 重新匹配一条真正的曲目，换掉队列里的这一格。失败或不在候选半径内时
                // 维持原行为（报「没有可用音频源」并停下等用户操作）。
                // 脚本还在起（转译器下载/init）时先让路：此刻靠脚本解 VIP 的候选必然解不出，
                // 跑一遍就是把这首歌的换源机会烧在「脚本没起完」上 —— 与 automix 预备
                // （armNoStreamRescue）的防线同一件事。让路不记失败，脚本准备好后可重试。
                boolean lxStillLoading = com.muoniumplayer.core.ncm.lxsource.LxSourceService.isLoading();
                CrossSourceSwitcher.Match replacement = resolveMissingStream(song, lxStillLoading);
                if (replacement == null || isPlaybackCancelled() || playListChanged()) {
                    // 用户在流水线跑的十几秒里切了歌：这张失败通报不属于眼前这首，
                    // 在新歌起播的一瞬弹出只会像「新歌坏了」。静默收场。
                    if (!isPlaybackCancelled() && !playListChanged()) {
                        if (lxStillLoading) {
                            // 让路是「暂时不能换」不是「没版权」：照搬 handleUnplayableSong
                            // 的「没有可用音频源」会让用户以为歌坏了，几分钟后重播同一首
                            // 却又能放 —— 归因要说清是自定义源还没准备好。
                            DownloadDynamicIsland.showPlaybackFailure(song.getName(),
                                    "自定义源正在准备，稍后重播即可");
                        } else if (tryApplePreviewFallback(song, session)) {
                            // Apple 试听兜底：完整链与整条候选表都落空，30 秒官方 preview
                            // 至少让用户确认「这首歌是对的」。播完照常走队列推进。
                            return true;
                        } else {
                            handleUnplayableSong(song);
                        }
                    }
                    return false;
                }
                // 流水线跑的十几秒里用户右键了同一首：手动结果马上回来，自动这份让路，
                // 否则两个替身先后录取，耳朵与面板行指向两个平台（用户的选择必须赢）。
                if (CrossSourceSwitcher.manualSwitchInFlight(song)) {
                    return false;
                }
                if (!adoptCrossSourceReplacement(song, replacement)) {
                    if (!isPlaybackCancelled() && !playListChanged()) {
                        handleUnplayableSong(song);
                    }
                    return false;
                }
                Music original = song;
                song = replacement.music;
                playUrl = replacement.url;
                boolean started = playResolvedStream(song, playUrl);
                if (started) PlaybackPerformance.Count.SOURCE_RECOVERED.mark();
                else if (isSessionUsable(session) && !isPlaybackCancelled())
                    CrossSourceSwitcher.expireKnownReplacement(original, song);
                return started;
            }

            return playResolvedStream(song, playUrl);
        }

        private CrossSourceSwitcher.Match resolveMissingStream(Music song, boolean lxStillLoading) {
            if (lxStillLoading) return null;
            return CrossSourceSwitcher.resolveMissingStream(song, CloudMusic.quality,
                    () -> !isPlaybackCancelled() && !playListChanged());
        }

        private boolean playResolvedStream(Music song, Tuple<String, String> playUrl) {
            boolean started = initializeAndPlaySong(song, playUrl, session, null);
            if (!started && isSessionUsable(session) && !isPlaybackCancelled() && !playListChanged()) {
                // 直链拿到了却放不出来 —— 两种成因共用这一条换源救援：
                // ① 下载 / 字节校验 / 解码抛错（CDN 直链过期、上游交付非音频载荷）；
                // ② 播得出来但只是试听片段（非会员在本平台开不了 VIP，60/30 秒就到底）。
                // 网易云与 GD 在 getMusicFile 内部已有各自的平台内兜底，那些也扑空之后才到这里；
                // AUTO_ATTEMPTED 10 分钟内只记一次，不会连环烧整张候选表的额度。
                // 脚本仍在 LOADING 时同样让路不记账（与第一级触发同一防线）。
                boolean switchable = !com.muoniumplayer.core.ncm.lxsource.LxSourceService.isLoading()
                        && CrossSourceSwitcher.canRecover(song);
                if (!switchable && lastStreamIncomplete) {
                    // 不救场时至少说清为什么停下：试听不是网络故障，归因要说准——
                    // 汽水的「只有试听」多半是本机后端未就绪或没登录，不是账号的错。
                    // （已切走/换列表的场景不加提示：isPlaybackCancelled 检查在最外层收尾。）
                    if (!isPlaybackCancelled() && !playListChanged()) {
                        DownloadDynamicIsland.showPlaybackFailure(song.getName(),
                                trialFailureReason(song));
                    }
                }
                CrossSourceSwitcher.Match brokenStream = null;
                if (switchable) {
                    try {
                        brokenStream = CrossSourceSwitcher.resolveMissingStream(song, CloudMusic.quality,
                                () -> isSessionUsable(session) && !isPlaybackCancelled() && !playListChanged());
                    } catch (Throwable failure) {
                        System.err.println("[Music/Switch] 流失败换源流水线异常 "
                                + song.getStableKey() + ": " + failure);
                    }
                    if (brokenStream != null && !isPlaybackCancelled() && !playListChanged()
                            && adoptCrossSourceReplacement(song, brokenStream)) {
                        Music original = song;
                        song = brokenStream.music;
                        playUrl = brokenStream.url;
                        started = initializeAndPlaySong(song, playUrl, session, null);
                        if (started) PlaybackPerformance.Count.SOURCE_RECOVERED.mark();
                        else if (isSessionUsable(session) && !isPlaybackCancelled())
                            CrossSourceSwitcher.expireKnownReplacement(original, song);
                        if (!started && lastStreamIncomplete) {
                            DownloadDynamicIsland.showPlaybackFailure(song.getName(),
                                    "换到的平台同样只有试听片段");
                        }
                    } else if (brokenStream == null && !isPlaybackCancelled() && !playListChanged()) {
                        // 二次救援搜空了却一声不吭 = 用户看着「正在换源」无声死去，
                        // 比「不可换源」分支（上面有归因文案）更差。与手动路径同款说明。
                        if (!song.isKuGou()) {
                            DownloadDynamicIsland.showCrossSourceFailure(song.getName(),
                                    "候选源没有匹配到可播放版本");
                        }
                    }
                }
            }
            if (!started && isSessionUsable(session) && !isPlaybackCancelled() && !playListChanged()) {
                // Apple 试听兜底（第二触发点）：本机引擎失败 → 二次换源又落空的路径。
                // 与第一触发点共用同一个方法与同一个开关（Apple 设置页可关）。
                if (tryApplePreviewFallback(song, session)) return true;
                if (song.isKuGou() && lastKuGouInitializationFailure != null) {
                    handlePlayerInitializationError(song, lastKuGouInitializationFailure);
                }
            }
            if (started && isSessionUsable(session)) {
                DownloadDynamicIsland.showPlaybackQuality(
                        song.getPlaybackQuality().getDisplayName(),
                        lastKuGouRecoveryFormat == null ? playUrl.getB() : lastKuGouRecoveryFormat);
            }
            return started;
        }

        /**
         * Apple 试听兜底：换源替身与本机引擎都落空后，用官方 30 秒 preview 收尾。
         *
         * <p>设置页可关（{@code AppleConfigStore} 的 previewFallback，默认开）。preview 地址
         * 优先用行上缓存（搜索/歌单拉行时就带了），没有才现查一次单曲详情。pv_ 键位隔离
         * 由 {@code PlaybackFiles.audioCachePrefix} 按行上的 {@code applePreviewOnly} 标记生效——必须
         * <b>先置标记再进 {@code initializeAndPlaySong}</b>，键位才是 pv_ 命名空间。
         * 只对 Apple 原行生效：走到这里的若是换源替身（非 Apple），直接放过。</p>
         */
        private boolean tryApplePreviewFallback(Music song, PlaybackSession fallbackSession) {
            if (song == null || !song.isApple()) return false;
            if (!com.muoniumplayer.core.ncm.apple.AppleConfigStore.snapshot().previewFallback) {
                return false;
            }
            String previewUrl = song.getApplePreviewUrl();
            if (previewUrl.isEmpty()) {
                try {
                    previewUrl = com.muoniumplayer.core.ncm.apple.AppleMusicService
                            .previewUrl(song.getSourceId());
                } catch (Throwable failure) {
                    System.err.println("[Music/Apple] 试听地址获取失败 "
                            + song.getStableKey() + ": " + failure);
                }
            }
            if (previewUrl == null || previewUrl.isEmpty()) return false;
            song.setApplePreviewOnly(true);
            System.out.println("[Music/Apple] 试听兜底播放: " + song.getName());
            return initializeAndPlaySong(song, new Tuple<>(previewUrl, "m4a"), fallbackSession, null);
        }

        /**
         * 换源成功后接管播放状态：把队列里的这一格换成新曲目，重建 session，
         * 并把封面 / 主题色 / FM 界面推进到新曲目上。返回 false 表示在接管过程中
         * 播放又被取消或替换，调用方按解析失败收尾。
         */
        private boolean adoptCrossSourceReplacement(Music oldSong, CrossSourceSwitcher.Match replacement) {
            synchronized (PLAYER_STATE_LOCK) {
                if (!isSessionUsable(session) || playThread != this) return false;
                synchronized (playNextLedger) {
                    if (playListChanged() || !PlaybackQueueEdits.replaceSource(
                            songs, curIdx, oldSong, replacement.music)) return false;
                }
                session = CloudMusic.beginNewSession(replacement.music);
                islandRequestNanos = preparingRequestNanos;
                islandRequestSession = session.sessionId;
                currentlyPlaying = replacement.music;
            }
            publishCoverColors(replacement.music);
            if (personalFmActive) PersonalFmManager.noteFmTrackStarted(replacement.music);
            loadMusicCover(replacement.music);
            loadDynamicMusicCover(replacement.music);
            System.out.printf("[NCM] 自动换源: %s(%s) → %s - %s [%s] 匹配度 %.2f\n",
                    oldSong.getName(), oldSong.getSource(), replacement.music.getName(),
                    replacement.music.getArtistsName(), replacement.platformLabel, replacement.score);
            return true;
        }

        /** 上一次 {@link #initializeAndPlaySong} 是否因「只有试听片段」中止；只在 Play Thread 上读写。 */
        private boolean lastStreamIncomplete;
        private Throwable lastKuGouInitializationFailure;
        private String lastKuGouRecoveryFormat;

        private boolean initializeAndPlaySong(Music song, Tuple<String, String> playUrl,
                                              PlaybackSession targetSession, File cachedFile) {
            MusicDownloadService.resetProgress();
            lastStreamIncomplete = false;
            lastKuGouInitializationFailure = null;
            lastKuGouRecoveryFormat = null;

            File selectedFile = cachedFile;
            final AudioPlayer preparedPlayer;
            try {
                // An eligible stream now prepares the resume position before handing off the deck.
                AudioPlayer progressivePlayer = cachedFile != null
                        ? null : PlaybackDeckFactory.tryProgressivePlayer(playUrl, song, false, startOffsetMillis);
                if (progressivePlayer != null) {
                    preparedPlayer = progressivePlayer;
                } else {
                    if (!isSessionUsable(targetSession)) return false;
                    if (selectedFile == null) selectedFile = PlaybackDeckFactory.getMusicFile(playUrl, song);
                    if (!isSessionUsable(targetSession)) return false;
                    preparedPlayer = PlaybackDeckFactory.initializePlayer(selectedFile, song);
                }
            } catch (Throwable e) {
                if (cachedFile == null && !isPlaybackCancelled() && isSessionUsable(targetSession)) {
                    reportOrDeferInitializationFailure(song, e);
                }
                return false;
            }
            final File musicFile = selectedFile;
            String recoveryFormat = PlaybackDeckFactory.kuGouRecoveryFormat(musicFile);
            boolean accepted;
            synchronized (PLAYER_STATE_LOCK) {
                accepted = isSessionUsable(targetSession);
                if (accepted) {
                    player = preparedPlayer;
                    ownedPlayer = preparedPlayer;
                    finishingTrack = false;
                    targetSession.player = preparedPlayer;
                }
            }
            if (!accepted) {
                preparedPlayer.stopForReplacement();
                AudioPlayer.releaseLater(() -> PlaybackDeckFactory.closeQuietly(preparedPlayer));
                return false;
            }

            if (!isSessionUsable(targetSession)) return false;

            if (!acceptDecodedStream(song, musicFile)) return false;

            // 歌词异步加载绑定本 Session（两阶段提交），歌词可先到或后到。
            // 网盘歌曲额外携带本地缓存文件，用于优先读取音频标签中的内嵌 LRC/YRC。
            loadLyric(song, targetSession, musicFile);
            if (!startPlayback(song, musicFile, targetSession)) return false;
            if (recoveryFormat != null && isSessionUsable(targetSession)) {
                song.setPlaybackQuality(Music.PlaybackQuality.STANDARD);
                lastKuGouRecoveryFormat = recoveryFormat;
            }
            targetSession.audioActive = true;
            return true;
        }

        private boolean acceptDecodedStream(Music song, File musicFile) {
            // 第三方搜索响应（GD Studio）不带时长。解码器现在知道了真实
            // 长度，所以在歌词/进度消费者读取它之前记录下来。
            AudioPlayer startedPlayer = ownedPlayer;
            long decodedMillis = startedPlayer == null ? 0L : (long) startedPlayer.getTotalTimeMillis();
            if (startedPlayer != null && !startedPlayer.isProgressive()) {
                song.applyDecodedDuration(decodedMillis);
            }

            // 试听片段检测：非会员在别的平台也可能「取流成功、字节合法、解码无误」，只是
            // 60/30 秒就到底 —— 前两级换源触发（取流失败 / 流是坏的）都看不见这种「完整地
            // 播半首」。拿解码器报出的真实长度对上曲目声明时长，判据在 CrossSourceSwitcher，
            // 与换源共享同一本 AUTO_ATTEMPTED 账，短歌与时长未知的曲目不会被误伤。
            // GD 落点例外：声明时长就是解码器回填的，主判据自指失效，走解码旁路。
            boolean trialClip = CrossSourceSwitcher.isIncompleteStream(song.getDuration(), decodedMillis)
                    || (song.durationCameFromDecoder()
                    && CrossSourceSwitcher.isDecoderBackedShortStream(song.getDuration(), decodedMillis));
            if (trialClip && (startedPlayer == null || !startedPlayer.isProgressive())) {
                // 汽水在自动换源关闭时的特殊约定：试听也是用户此刻真实能拿到的东西——
                // 后端未就绪/未登录只是暂时的，30 秒片段照常播完比掐断更尊重「我就想听听」。
                // 文件照留（权益世代在缓存键里，世代一翻它自然失配），界面常驻「仅试听」标识
                // 说明现状；automix/手动切歌的预备路径不适用——下一曲要在无人值守时无缝出声，
                // 预备了半首到点才现出原形更糟，那边维持丢弃重预备。
                boolean autoSwitchable = CrossSourceSwitcher.canAutoSwitch(song);
                if (!autoSwitchable && song.isQishui()) {
                    song.setQishuiTrialResolve(true);
                    lastStreamIncomplete = false;
                    System.out.println("[Music/Qishui] 仅试听播放（自动换源未开启，不打断）："
                            + song.getName() + "，解码 " + (decodedMillis / 1000L) + "s / 声明 "
                            + (song.getDuration() / 1000L) + "s");
                } else if (song.isApple()) {
                    // Apple 的 30 秒 preview 是兜底链路的「设计终点」而不是故障：完整链与
                    // 换源都失败后，官方试听是用户此刻真实能拿到的东西。文件落在 pv_ 键位
                    // （不会冒充完整版），照常播完；automix/预备路径不适用——无人值守时
                    // 预备半首到点才现原形更糟。
                    song.setApplePreviewOnly(true);
                    lastStreamIncomplete = false;
                    System.out.println("[Music/Apple] 仅试听播放（完整版与换源均未命中）："
                            + song.getName() + "，解码 " + (decodedMillis / 1000L) + "s / 声明 "
                            + (song.getDuration() / 1000L) + "s");
                } else {
                    lastStreamIncomplete = true;
                    if (startedPlayer != null) {
                        synchronized (PLAYER_STATE_LOCK) {
                            if (ownedPlayer == startedPlayer) {
                                ownedPlayer = null;
                            }
                        }
                        startedPlayer.stopForReplacement();
                        AudioPlayer.releaseLater(() -> PlaybackDeckFactory.closeQuietly(startedPlayer));
                    }
                    // Windows 上先释放解码器句柄再删除试听缓存；只在后台队列等待，避免占用状态锁。
                    AudioPlayer.releaseLater(() -> {
                        try {
                            AudioCacheFiles.invalidatePlayableAudio(musicFile);
                        } catch (Throwable ignored) {
                        }
                    });
                    return false;
                }
            }
            return true;
        }

        private enum NaturalStep { WAIT, RETRY, STOP, HANDED_OVER }

        private void waitForPlaybackCompletion() {
            while (true) {
                if (doBreak || !isSessionUsable(session)) break;

                AudioPlayer activePlayer = ownedPlayer;
                if (activePlayer == null) break;
                performance.observe(activePlayer);
                observePlayback(activePlayer);

                // 10 ms 监督 tick 兼任交叉淡化时钟：粒度足以
                // 平滑渐变，并且已经绑定了上面的会话/取消检查。
                // 拖进度条的收尾排在推进曲线之前：同一 tick 里先推进再收尾，等于明知这次混音
                // 已经作废还要再按旧曲线写一帧。
                if (seekDuringFadeRequested) {
                    seekDuringFadeRequested = false;
                    finishAutomixFade();
                }
                automixPlayback.tick(ownedPlayer);
                if (manualSelection != null) {
                    if (tryManualSelectionHandover(activePlayer)) {
                        automixHandover = true;
                        return;
                    }
                    ManualSelection failed = manualSelection;
                    if (failed != null && failed.failure != null) {
                        boolean ended = activePlayer.isFinished() || !playing.get();
                        synchronized (PLAYER_STATE_LOCK) {
                            if (manualSelection != failed) continue;
                            rememberUnavailable(failed);
                            cancelManualSelection();
                            if (ended) {
                                awaitingPlaybackAction = true;
                                playing.set(false);
                            }
                        }
                        handlePlayerInitializationError(failed.selectedSong, failed.failure);
                        if (ended) break;
                    } else {
                        if (!waitForNextTick()) break;
                        continue;
                    }
                }
                if (tryManualNextHandover(activePlayer)) {
                    automixHandover = true;
                    return;
                }
                maybePrefetchPersonalFm(activePlayer);
                maybeArmNextTrack(activePlayer);
                maybePrepareNextForCrossfade(activePlayer);
                maybePrefetchNextTrackAudio(activePlayer);
                maybeWarmPresentation(activePlayer);
                // 包络预热排在所有预备之后：它只服务于下一次交接，不该抢在真正要出声的那一张牌前面。
                PlaybackWarmup.flushPairSearchEnvelopeWarmup(activePlayer);
                // 复查接缝必须排在预卷之前：它可能在这一个 tick 里换掉入点，而预卷是按
                // plan.fireMillis − preRollMillis 判的。顺序反了就会先按旧入点出声、再被换掉。
                maybeReplanArmedTrack(activePlayer);
                // 顶住交接只跳过这两步（预卷 + 点火），其余照旧：预备、歌词、上报都不该因为
                // 多等一条新接缝就停一停。预卷也要跳——它按旧点火点算，这时候卷了等新计划
                // 装上还得重新定位一次，等于白做一遍。
                if (!holdSeamForFreshCue(activePlayer)) {
                    maybePreRollArmedDeck(activePlayer);
                    if (tryAutomixHandover(activePlayer)) {
                        automixHandover = true;
                        return;
                    }
                }

                switch (advanceNaturalSelection(activePlayer)) {
                    case HANDED_OVER -> {
                        automixHandover = true;
                        return;
                    }
                    case STOP -> {
                        synchronized (PLAYER_STATE_LOCK) {
                            if (manualSelection != null || manualSkipRequested) continue;
                            finishingTrack = true;
                        }
                        return;
                    }
                    case RETRY -> { continue; }
                    case WAIT -> { if (!waitForNextTick()) return; }
                }
            }
        }

        private boolean waitForNextTick() {
            ManualSelection pending = manualSelection;
            if (pending == null || !pending.deferred) return selectionSignal.awaitTick();
            return selectionSignal.awaitTick(pending.quietNanos - (System.nanoTime() - pending.requestNanos));
        }

        private void observePlayback(AudioPlayer activePlayer) {
            // 归属校验后再推进歌词：切歌后新解码器已经在出声，而歌词还是上一首的时间轴，
            // 用新时钟去查旧时间轴查出来的行必然是错的（这就是"切歌歌词不同步"的根因）。
            if (CloudMusic.lyricsMatchCurrentTrack()) {
                CloudMusic.updateCurrentLyric(activePlayer.getCurrentTimeMillis());
            }
            if (repackage.processing.sound.Engine.isCreated()
                    && !repackage.processing.sound.Engine.isOutputRunning()
                    && !activePlayer.isPausing() && !activePlayer.isFinished()) {
                long nowMillis = System.currentTimeMillis();
                if (nowMillis - lastEngineRecoveryProbeAt >= 500L) {
                    lastEngineRecoveryProbeAt = nowMillis;
                    if (OpenALAudioDevice.hasDefaultOutputDevice()) {
                        CloudMusic.reloadAudioOutput(false);
                    }
                }
            }
            NeteasePlaybackHistoryReporter.observe(activePlayer);
            KuGouPlaybackReporter.observe(activePlayer);
            ListeningStats.observe(activePlayer);
            observePlaybackSpeedLock();
            // 播放记忆心跳：store 内部按 15s 去抖，绝大多数 tick 是一次墙钟比较就返回。
            CloudMusic.noteHeartbeatForResume();
        }

        // The owner tick also covers tasks that never ran or exited without publishing a result.
        private void checkPreparation(ManualSelection selection) {
            if (selection == null || selection.failure != null) return;
            synchronized (PLAYER_STATE_LOCK) {
                if (selection != manualSelection && selection != naturalSelection) return;
                if (selection.failure != null) return;
                if (selection.ready != null) {
                    AudioPlayer deck = selection.ready.deck;
                    if (deck == null || !deck.isPrepared() || !deck.isUsable()) {
                        selection.failure = new IllegalStateException("预备音频已失效");
                    }
                    return;
                }
                long elapsed = System.nanoTime() - selection.requestNanos;
                if (selection.prefetch != null) {
                    // Never occupy a playback worker waiting for the shared download or its cache lock.
                    if (AudioPrefetch.waiting(selection.prefetch, selection.naturalAdvance, elapsed, System.nanoTime())) return;
                    if (!selection.prefetch.isDone()) selection.prefetch.cancel(false);
                    if (!selection.prefetch.isCompletedExceptionally()) {
                        selection.prefetchedFile = selection.prefetch.getNow(null);
                    }
                    selection.prefetch = null;
                    if (selection.naturalAdvance) dispatchNatural(selection);
                    else dispatchManual(selection);
                    return;
                }
                if (selection.deferred) {
                    if (elapsed < selection.quietNanos && playing.get()) return;
                    dispatchManual(selection);
                    return;
                }
                FutureTask<Void> task = selection.preparation;
                String reason = preparationFailure(task, elapsed);
                if (reason == null) return;
                selection.failure = new IllegalStateException(reason + " (" + selection.stage + ")");
                selection.io.cancel();
                if (task != null) task.cancel(true);
                System.err.println("[Music] " + reason + " stage=" + selection.stage
                        + " elapsedMs=" + elapsed / 1_000_000L + " natural=" + selection.naturalAdvance);
            }
        }

        private NaturalStep advanceNaturalSelection(AudioPlayer activePlayer) {
            if (manualSelection != null) return NaturalStep.RETRY;
            ManualSelection natural = naturalSelection;
            if (natural != null && (!sameNext(natural.queueRevision, queueRevision) || natural.requestedQuality != quality
                    || manualSelection != null || armed != null)) {
                cancelNaturalSelection();
                natural = null;
            }
            if (natural != null && natural.failure instanceof AccessDenied denial
                    && denial.revision != CrossSourceSwitcher.accessRevision()) {
                cancelNaturalSelection();
                schedule.naturalAccepted();
                natural = null;
            }
            checkPreparation(natural);
            if (natural != null && natural.failure != null && !(natural.failure instanceof AccessDenied)
                    && MediaStorage.memoryOnly()) {
                // Optional preloading can lose a memory reservation to a manual selection.
                cancelNaturalSelection();
                schedule.deferNatural(System.currentTimeMillis());
                natural = null;
            }
            if (natural != null && natural.failure != null) {
                boolean ended = activePlayer.isFinished() || !playing.get();
                if (ended) {
                    synchronized (PLAYER_STATE_LOCK) {
                        if (naturalSelection != natural || manualSelection != null
                                || !sameNext(natural.queueRevision, queueRevision)) return NaturalStep.RETRY;
                        rememberUnavailable(natural);
                        cancelNaturalSelection();
                        awaitingPlaybackAction = true;
                        playing.set(false);
                    }
                    handlePlayerInitializationError(natural.selectedSong, natural.failure);
                    return NaturalStep.STOP;
                }
                // 可重试的预备失败不打断当前歌曲。最后一次失败留到真正需要交接时再提示。
                if (!(natural.failure instanceof AccessDenied) && !schedule.naturalExhausted()) {
                    cancelNaturalSelection();
                    schedule.deferNatural(System.currentTimeMillis());
                }
                natural = null;
            }
            if (manualSelection != null) return NaturalStep.RETRY;
            if (!MediaStorage.memoryOnly() && naturalSelection == null && schedule.naturalExhausted()
                    && (activePlayer.isFinished() || !playing.get())) {
                synchronized (PLAYER_STATE_LOCK) {
                    if (manualSelection != null || manualSkipRequested) return NaturalStep.RETRY;
                    if (!isSessionUsable(session)) return NaturalStep.STOP;
                    awaitingPlaybackAction = true;
                    playing.set(false);
                }
                return NaturalStep.STOP;
            }
            if (natural != null && natural.ready != null) {
                long remaining = (long) activePlayer.getTotalTimeMillis()
                        - (long) activePlayer.getCurrentTimeMillis();
                // 关闭无缝切换时保留下一首预备以实现零等待切歌，但不再提前 1.2s 截断当前曲目尾部。
                boolean allowEarlyOverlap = AutomixSettings.isEnabled();
                if ((activePlayer.isFinished() || !playing.get()
                        || (allowEarlyOverlap && remaining <= NATURAL_QUICK_MIX_MILLIS))
                        && tryNaturalSelectionHandover(activePlayer, natural)) {
                    return NaturalStep.HANDED_OVER;
                }
            }
            if (playing.get() || (natural != null && natural.ready == null && natural.failure == null)) {
                return NaturalStep.WAIT;
            }
            return NaturalStep.STOP;
        }

        private void handlePlaybackCompletion() {
            AudioPlayer completedPlayer = ownedPlayer;
            if (completedPlayer == null || isPlaybackCancelled()) return;

            NeteasePlaybackHistoryReporter.finish(completedPlayer,
                    NeteasePlaybackHistoryReporter.EndReason.COMPLETED);
            KuGouPlaybackReporter.finish(completedPlayer, KuGouPlaybackReporter.EndReason.COMPLETED);
            ListeningStats.finish(completedPlayer);

            if (!dontAdd && playedFrom != null && curIdx >= 0 && curIdx < playList.size()) {
                playList.get(curIdx).updPlayCount(playedFrom, completedPlayer.getCurrentTimeSeconds());
            }

            boolean close;
            synchronized (PLAYER_STATE_LOCK) {
                close = !isPlaybackCancelled() && ownedPlayer == completedPlayer;
            }
            if (close) {
                completedPlayer.stopForReplacement();
                AudioPlayer.releaseLater(() -> PlaybackDeckFactory.closeQuietly(completedPlayer));
            }
        }

        private void stopPreviousPlayer() {
            AudioPlayer previousPlayer;
            synchronized (PLAYER_STATE_LOCK) {
                if (isPlaybackCancelled() || playThread != this) return;
                previousPlayer = CloudMusic.player;
                if (previousPlayer != null) previousPlayer.stopForReplacement();
            }
            if (previousPlayer != null) AudioPlayer.releaseLater(() -> PlaybackDeckFactory.closeQuietly(previousPlayer));
        }

        /** An explicit entitlement rejection cannot improve by repeating the same preparation. */
        private static class AccessDenied extends IllegalStateException {
            private final long revision = CrossSourceSwitcher.accessRevision();
            AccessDenied(String hint) { super(hint); }
        }

        private static AccessDenied accessFailure(Music song) {
            if (song.isQQ()) {
                if (song.getQqResultCode() == SongUrl.RESULT_NO_PERMISSION) return new QqUnavailable();
                if (song.getQqResultCode() == SongUrl.RESULT_DEVICE_LIMIT)
                    return new AccessDenied("QQ 音乐登录设备受限，请在官方客户端检查设备后重试");
            }
            if (song.isKuGou() && song.kuGouAccessDenied()) return new AccessDenied(song.kuGouPlaybackFailureHint());
            return null;
        }

        private static final class QqUnavailable extends AccessDenied {
            static final String HINT = "QQ 音乐暂无播放权限，可能受版权或账号权益限制";
            QqUnavailable() { super(HINT); }
        }

        private void handleUnplayableSong(Music song) {
            AccessDenied denied = accessFailure(song);
            if (denied != null) {
                PlaybackPerformance.Count.ACCESS_DENIED.mark();
                DownloadDynamicIsland.showPlaybackFailure(song.getName(), denied.getMessage());
                return;
            }
            if (song.isKuGou()) {
                DownloadDynamicIsland.showPlaybackFailure(song.getName(), song.kuGouPlaybackFailureHint());
                return;
            }
            api.printMessage(EnumChatColor.RED + "无法播放: " + song.getName() + " - " + song.getArtistsName());
            DownloadDynamicIsland.showPlaybackFailure(song.getName(), "没有可用音频源");

            System.err.printf("%s无法播放: %s - %s, 未获取到可用音频\n", EnumChatColor.RED, song.getName(), song.getArtistsName());
        }

        private void reportOrDeferInitializationFailure(Music song, Throwable failure) {
            if (song.isKuGou()) lastKuGouInitializationFailure = failure;
            else handlePlayerInitializationError(song, failure);
        }

        private void handlePlayerInitializationError(Music song, Throwable e) {
            if (e instanceof AccessDenied) {
                PlaybackPerformance.Count.ACCESS_DENIED.mark();
                DownloadDynamicIsland.showPlaybackFailure(song.getName(), e.getMessage());
                return;
            }
            e.printStackTrace();
            String message = rootCauseMessage(e);
            DownloadDynamicIsland.showPlaybackFailure(song == null ? "当前歌曲" : song.getName(),
                    e instanceof KuGouNoStream ? e.getMessage()
                            : describePlayerInitializationFailure(song, e, message));
            System.err.printf(EnumChatColor.RED + "[NCM] Failed to initiate audio player! Error: %s\n", message);
        }

        /**
         * 引擎异常翻译成用户能行动的信息。裸引擎话术（如「Tried to queue 6 channel data
         * to a 1 channel port」）只会让人以为网络坏了；声道不匹配说清是「这份音频的声道
         * 布局播放引擎不支持」，并且提醒删缓存重试（换一档音质往往就是普通立体声流）。
         */
        private String describePlayerInitializationFailure(Music song, Throwable e, String rawMessage) {
            Throwable cause = e;
            while (cause != null) {
                if (cause instanceof ChannelMismatchException) {
                    return "音频声道布局不受支持，请清除该歌曲缓存后重试";
                }
                cause = cause.getCause();
            }
            if (song != null && song.isKuGou()) {
                return "酷狗音频加载失败，请稍后重试或换一个音乐来源";
            }
            return rawMessage.isEmpty() ? "音频加载或解码失败" : rawMessage;
        }

        private static final class KuGouNoStream extends IllegalStateException {
            private KuGouNoStream(String hint) {
                super(hint);
            }
        }

        /** 暴露最深层的原因，使解码/内存限制被解释而不是被隐藏。 */
        private String rootCauseMessage(Throwable throwable) {
            Throwable cause = throwable;
            String message = "";
            int depth = 0;
            while (cause != null && depth++ < 6) {
                String candidate = cause.getMessage();
                if (candidate != null && !candidate.trim().isEmpty()) {
                    message = candidate.trim();
                }
                cause = cause.getCause();
            }
            return message.length() > 90 ? message.substring(0, 90) : message;
        }

        private boolean startPlayback(Music song, File musicFile,
                                      PlaybackSession targetSession) {
            AudioPlayer activePlayer = ownedPlayer;
            if (activePlayer == null || !isSessionUsable(targetSession)) return false;

            // 索引没变也可能已换源/换歌；位置只能给原始起始曲目，尝试后即作废。
            long offset = song == startEntry && song.getStableKey().equals(startTrackKey)
                    ? startOffsetMillis : 0L;
            startOffsetMillis = 0L;

            com.muoniumplayer.core.ncm.music.acoustics.AcousticsRuntime.onTrackChanged();
            try {
                synchronized (PLAYER_STATE_LOCK) {
                    if (!isSessionUsable(targetSession) || ownedPlayer != activePlayer) return false;
                    if (offset > 0L) {
                        // automix 交接同一条 playFrom 路径（cue 后 play 复用同一 voice）。
                        // clamp 到曲长：快照里的位置可能长于试听片段/损坏文件的实际时长。
                        float total = activePlayer.getTotalTimeMillis();
                        float target = total > 0f ? Math.min((float) offset, Math.max(0f, total - 1f)) : 0f;
                        if (target > 0f) {
                            activePlayer.playFrom(target);
                        } else {
                            activePlayer.play();
                        }
                    } else {
                        activePlayer.play();
                    }
                    playing.set(true);
                }
            } catch (ChannelMismatchException mismatch) {
                // 声道不匹配是<b>确定性</b>失败：同一条 URL 重新下载多少遍，字节都一样，
                // 重试注定同样失败（还白拖 4 秒下载）。这里不再走「重下载再试」，直接按
                // 初始化失败收场，归因走 handlePlayerInitializationError 的专门文案。
                // 解码侧的降混层（DownmixSample）已把多声道文件拦在引擎之前，
                // 这条路径只剩极端兜底语义（见 AudioPlayer.loadUsableSoundFile 的前置校验）。
                if (!isPlaybackCancelled() && isSessionUsable(targetSession)) {
                    reportOrDeferInitializationFailure(song, mismatch);
                }
                return false;
            }

            if (!isSessionUsable(targetSession)) return false;
            performance.begin(PlaybackPerformance.Metric.START, preparingRequestNanos, 0L);
            CloudMusic.notePlaybackEvent();
            // 出场侧整曲包络从 Folia 普通模式起播时异步预热，给下一次配对规划留出整首歌的时间。
            warmPairSearchEnvelope(activePlayer);
            NeteasePlaybackHistoryReporter.start(song, currentPlaylistContext, activePlayer);
            KuGouPlaybackReporter.start(song, activePlayer);
            QishuiPlaybackReporter.start(song, currentPlaylistContext);
            // 主页「本周时长 / 反复聆听」的本机统计，与上面几家上报同一个起播时刻。
            ListeningStats.start(song, activePlayer);
            final AudioPlayer callbackPlayer = activePlayer;
            callbackPlayer.setAfterPlayed(() -> {
                // 已被下一首复用/替换的播放器回调不能结束新会话。
                if (ownedPlayer == callbackPlayer && isSessionUsable(targetSession)) {
                    if (callbackPlayer.progressiveFailure() != null) {
                        DownloadDynamicIsland.showPlaybackFailure(song.getName(), "音频下载中断");
                    }
                    this.notifyWaitLock();
                }
            });
            return true;
        }

        // The audio, artwork and lyric predictions must agree, including a queued insert and list wrap.
        private void maybeWarmPresentation(AudioPlayer active) {
            long revision = queueRevision;
            if (sameNext(presentationRevision, revision) || System.nanoTime() < presentationAfter
                    || active.isPausing() || manualSelection != null || manualSkipRequested
                    || awaitingPlaybackAction || !isSessionUsable(session)) return;
            if (active.streamPending() && !active.permitsPreload((long) active.getCurrentTimeMillis(),
                    (long) active.getTotalTimeMillis())) return;
            Music next;
            synchronized (playNextLedger) {
                if (revision != queueRevision || playListChanged()) return;
                presentationRevision = revision;
                int index = peekNextIndex();
                if (index < 0 || index >= songs.size()) return;
                next = songs.get(index);
            }
            if (next == null || next == currentlyPlaying) return;
            PlaybackSession owner = session;
            try {
                MusicCoverService.preloadSelection(next, () -> owner.isActive() && sameNext(revision, queueRevision));
                LyricRequests.preload(next, owner, () -> sameNext(revision, queueRevision));
            } catch (RuntimeException failure) {
                System.err.println("[Music] Metadata preload skipped: " + failure.getClass().getSimpleName());
            }
        }

        private void updateCurrentIndex() {
            updateCurIdx();
        }

        private void notifyWaitLock() {
            playing.set(false);
            selectionSignal.signal();
        }

        // ─────────────────────────── automix（无缝交接） ───────────────────────────
        //
        // 原来的流程是：曲目结束 → 关闭播放器 → sleep(250) → 解析 URL →
        // 下载 → 解码 → 开始播放。那是两首歌之间数秒的静默。Automix 把所有这些
        // 工作提前：当前曲目仍在播放时，下一首就被解析、解码
        // 并静默保持在第二副播放牌上，到计划时刻两副播放牌交叉淡化。
        // 关闭 AutomixSettings 后这一切都不运行，原流程原样使用。

        /** 手动切换的短交叠时长。 */
        private static final long MANUAL_SKIP_FADE_MILLIS = 1_200L;
        /** 自然队列推进的无分析重叠时长。 */
        private static final long NATURAL_QUICK_MIX_MILLIS = 1_200L;
        /**
 * 在计划的交接前多久，静默启动已预备的播放牌。
 *
 * <p>播放牌通过一个小的滑动窗口从磁盘流式读取 PCM，该窗口由 JSyn 引擎线程
 * 补充，启动它还会向运行中的合成器添加单元并重新接线其电路。在交叉淡化
 * 的瞬间做这些，会把文件寻道、一次读取和一次图结构变更放进正在同时服务
 * 离场播放牌的音频回调里——在应该无缝的地方听起来就是一次卡顿。所以播放牌
 * 提前以完全静默启动，接缝本身只移动增益。</p>
 */
        private static final long PRE_ROLL_MILLIS = 400L;

        /**
 * 在静默播放牌被视为过期之前，离场曲目可以落后预卷点多远。
 * 只有故意的 seek 才会把它推到那么远；普通 tick 抖动只有 10 ms。
 */
        private static final long PRE_ROLL_REWIND_SLACK_MILLIS = 500L;

        /** 下一首曲目，已完全解码并在空闲播放牌上静默等待。 */
        private static final class ArmedTrack {
            private final Music song;
            private final File file;
            private final AudioPlayer deck;
            private final int index;
            /** 预备所针对的播放代数；更新的代数意味着预备已过期。 */
            private final long generation;
            /** 预测所依据的队列修订号；更新的修订号意味着预测错误。 */
            private final long queueRevision;
            private volatile AutomixPlan plan;
            /**
             * 该预备是为一起听房间准备的（计划来自 {@link RoomAutomix}）。
             *
             * <p>它同时意味着这份计划的来源是房主那一台：交接点、入口点与曲线都是房主用
             * 真正的音频分析算出来的，本机只负责照做。这一点很重要 —— 房间里的位置由服务端的
             * 权威时钟决定，本机若自己另算一条曲线，两台机器就会在同一刻叠出两条不同的波形。</p>
             *
             * <p>房间里的换歌点同样由服务端决定，本机按自己的音频位置推算会差出网络抖动，
             * 因此这类预备的交接以服务端下发的帧为触发（见 {@link CloudMusic#roomAutomixHandover()}），
             * 本地推算只作兜底。</p>
             */
            private volatile boolean roomMode;
            /** 实际可用的静默导入，即 min(PRE_ROLL_MILLIS, plan.incomingCueMillis)。 */
            private volatile long preRollMillis;
            /** 该播放牌已在（静默地）出声，不得再次入队或启动。 */
            private volatile boolean preRolled;
            /** 当播放本身暂停时，预卷播放牌被保持暂停期间为 true。 */
            private volatile boolean preRollPaused;
            /** 预卷牌等到音频线程完全停下后再重新定位。 */
            private volatile boolean rearmPending;
            private volatile long rearmRetryAt;
            /** 本次普通 Folia 配对搜索是否已有双方整曲包络；缺证据的基线计划不可缓存。 */
            private volatile boolean pairSearchEvidence = true;
            /** 证据到货那一次复查的记号（不论结果）——补算只许一遍，不许每 tick 抖一次接缝。 */
            private volatile boolean replanned;
            /**
             * 这条预备一共重算过几次（两个触发源合在一起记）：证据到货与「播放头越过点火点」
             * 都要花这份预算，拖十次进度条不该烧十趟整曲分析。
             */
            private volatile int replanCount;
            /** 复查正在后台算：算完把结果放进 {@link #replannedPlan}，由播放线程决定装不装。 */
            private volatile boolean replanning;
            /** 队列作废或交接时主动中断，避免单工作线程继续计算过期计划。 */
            private volatile CompletableFuture<Void> replanFuture;
            /**
             * 后台算好的新计划，等播放线程装上；没有就为 {@code null}。
             *
             * <p>为什么绕这一道：换接缝要按新入点重新 {@code prepareStart}，而这张牌的入点归
             * 播放线程管（预卷、提升都在这里）。后台只算不改，装上时就不需要任何锁，也不可能
             * 出现「后台正在改入点、播放线程同时开始出声」这种两边都以为自己在负责的事。</p>
             */
            private volatile AutomixPlan replannedPlan;

            /**
             * 已经接到这张牌上的<b>人声素材</b>；没接上时为 {@code null}。
             *
             * <p>留着它只为一件事：证据到货后重算的接缝可能换一个入点，而素材只覆盖歌曲开头那一窗。
             * 入点跑出窗口时要把素材整个退掉 —— 接了素材就意味着带限抵消器被按在 0，留着一份读不到
             * 的素材等于两条路同时不管这条 deck 的人声。</p>
             */
            private volatile FoliaVocalStem vocalMaterial;

            private ArmedTrack(Music song, File file, AudioPlayer deck, int index, long generation,
                               long queueRevision) {
                this.song = song;
                this.file = file;
                this.deck = deck;
                this.index = index;
                this.generation = generation;
                this.queueRevision = queueRevision;
            }
        }

        /**
 * 预测 {@link #updateCurIdx()} 将落在哪个下标，不触碰任何队列状态。
 * 只要下一首无法提前得知（挂起的手动切换、周期结束时的随机模式重排、
 * 仍需拉取的 FM 批次），就返回 -1，此时 automix 干脆不预备，
 * 由普通切换运行。
 */
        private int peekNextIndex() {
            synchronized (playNextLedger) {
                return QueueNavigation.preview(curIdx, songs.size(), playMode, personalFmActive,
                        playMode == PlayMode.LoopSingle && hasQueuedNext(), dontAdd);
            }
        }

        /**
         * 预备只有在当前这一代播放世代仍是最新一代、且队列仍预测同一首下一首曲目时才有用。
         * 用"播放下一首"排队其他内容会改变这一预测，因此修订号是有效性检查的一部分。
         */
        private boolean armStillValid(long armGeneration, long armRevision) {
            return !Thread.currentThread().isInterrupted() && !isPlaybackCancelled()
                    && !playListChanged() && !doBreak && manualSelection == null
                    && generation.get() == armGeneration
                    && sameNext(armRevision, CloudMusic.queueRevision) && scheduledQuality == quality
                    && AutomixSettings.isEnabled();
        }

        private void maybePrepareNextForCrossfade(AudioPlayer activePlayer) {
            if (arming) return;
            if (manualSelection != null || naturalSelection != null || armed != null || automixPlayback.isActive()) return;
            if (schedule.yieldToAutomix(AutomixSettings.isEnabled())) return;
            if (awaitingPlaybackAction || dontAdd || personalFmActive || activePlayer == null
                    || !activePlayer.isUsable() || !isSessionUsable(session)) return;
            if (MpPartyClient.inRoom() || NeteaseListenTogetherService.isActive()
                    || KuGouListenTogetherService.isActive()) return;

            long now = System.currentTimeMillis();
            if (!schedule.naturalReady(now)) return;
            long duration = (long) activePlayer.getTotalTimeMillis();
            long position = (long) activePlayer.getCurrentTimeMillis();
            if (!activePlayer.permitsPreload(position, duration)) return;
            if (!schedule.naturalDue(position, duration, audioPrefetch.running())
                    && (audioPrefetch.running() || !PreparationSchedule.earlyStart(position, duration,
                    recentPreparationMillis, PlaybackSpeed.speed()))) return;
            ManualSelection selection;
            synchronized (playNextLedger) {
                int nextIndex = peekNextIndex();
                if (nextIndex < 0 || nextIndex >= playList.size()) return;
                selection = new ManualSelection(playList, nextIndex, false, session, true);
                selection.queueRevision = queueRevision;
            }
            if (selection.selectedSong == null || RoomAutomix.awaitingPlan(selection.selectedSong)) return;
            if (!canPreload(selection.selectedSong)) return;

            synchronized (PLAYER_STATE_LOCK) {
                if (manualSelection != null || naturalSelection != null || !isSessionUsable(selection.session)
                        || selection.songs != playList || (selection.queueRevision != queueRevision && !sameNext(selection.queueRevision, queueRevision))) return;
                schedule.naturalStarted(now);
                // Capture the transfer before publishing the new owner invalidates the prefetch ticket.
                selection.prefetch = audioPrefetch.transferring(selection.selectedSong, selection.requestedQuality);
                naturalSelection = selection;
                if (selection.prefetch != null) {
                    selection.stage = "prefetch";
                    PlaybackPerformance.Count.JOINED.mark();
                    selection.prefetch.thenRun(selectionSignal::signal);
                } else dispatchNatural(selection);
            }
        }

        private void dispatchNatural(ManualSelection selection) {
            try {
                selection.preparation = BackgroundWork.submitCancellable(
                        () -> prepareNaturalSelection(selection), BackgroundWork.Priority.PREPARE);
            } catch (RuntimeException rejected) {
                selection.failure = rejected;
            }
        }

        private void resetArmState() {
            presentationRevision = Long.MIN_VALUE;
            presentationAfter = System.nanoTime() + 1_250_000_000L;
            scheduledQuality = quality;
            audioPrefetch.reset();
            schedule.trackChanged();
            if (naturalSelection != null) cancelNaturalSelection();
            // 一个从未被服务的请求（其 session 先已消亡）不得作用于接下来启动的曲目，
            // 因为用户要求退出的是另一首歌。
            manualSkipRequested = false;
            roomHandoverRequested = false;
            // 试听救援的乒乓预算同样一首一份：交接落到新的一首之后要能再救。
            armTrialSwitches = 0;
        }

        /**
         * 私人 FM 专属：在当前这首还在放的时候就把下一首推荐拉回来接到队列尾部。
         *
         * <p>普通歌单的下一首本来就躺在队列里，automix 直接预解码即可；私人 FM 的下一首却必须先发一次
         * 请求才存在，所以旧流程只能"播完 → 请求 → 重开播放线程"，中间的静音躲不掉，automix 也因为
         * {@code peekNextIndex()} 恒为 -1 而完全没生效。</p>
         *
         * <p>刻意不看 {@link AutomixSettings#isEnabled()}：即使用户关掉了无缝切换，提前把下一首接进队列
         * 也能省掉那一段"播完才开始下载解码"的空白，效果上就是普通的顺序播放。解析失败等待用户操作
         * （{@code awaitingPlaybackAction}）或用户正在手动切歌（{@code dontAdd}）时不预备，避免替一条
         * 马上要被换掉的队列白跑一次请求。</p>
         */
        private void maybePrefetchPersonalFm(AudioPlayer activePlayer) {
            if (!personalFmActive || dontAdd || awaitingPlaybackAction) return;
            if (activePlayer == null || !isSessionUsable(session)) return;

            List<Music> queue = playList;
            // 只有队尾就是正在播的这一首时才需要预备；已经有下一首就什么都不做。
            if (queue == null || curIdx < 0 || curIdx + 1 != queue.size()) return;

            long now = System.currentTimeMillis();
            if (!schedule.fmReady(now)) return;

            long total = (long) activePlayer.getTotalTimeMillis();
            long position = (long) activePlayer.getCurrentTimeMillis();
            long lead = AutomixSettings.getOverlapMillis() + AutomixSettings.ARM_LEAD_MILLIS;
            if (!schedule.fmDue(position, total, lead)) return;

            schedule.fmStarted(now);
            PersonalFmManager.prefetchNextAsync(queue);
        }

        /** 仅在预备播放牌让路后安排下一首的静默下载，磁盘探测留在后台。 */
        private void maybePrefetchNextTrackAudio(AudioPlayer activePlayer) {
            if (MediaStorage.memoryOnly()) return;
            if (audioPrefetch.running() || arming || armed != null || naturalSelection != null || manualSelection != null) return;
            if (schedule.yieldToAutomix(AutomixSettings.isEnabled())) return;
            if (dontAdd || awaitingPlaybackAction || manualSkipRequested) return;
            if (activePlayer == null || !isSessionUsable(session)) return;

            long now = System.currentTimeMillis();
            if (!audioPrefetch.ready(now)) return;

            long total = (long) activePlayer.getTotalTimeMillis();
            long position = (long) activePlayer.getCurrentTimeMillis();
            if (!audioPrefetch.due(position, total) || !activePlayer.permitsPreload(position, total)) return;

            final Music song;
            final long armRevision;
            synchronized (playNextLedger) {
                int nextIndex = peekNextIndex();
                if (nextIndex < 0 || nextIndex >= playList.size()) return;
                song = playList.get(nextIndex);
                armRevision = queueRevision;
            }
            if (!worthAudioPrefetch(song)) return;
            synchronized (PLAYER_STATE_LOCK) {
                final long armGeneration = generation.get();
                if (!isSessionUsable(session)) return;
                audioPrefetch.start(now, () -> prefetchStillValid(armGeneration, armRevision),
                        attempt -> PlaybackWarmup.prefetchTrackAudio(song, attempt));
            }
        }

        /** 预取只有在播放世代与队列预测都没变时才有意义（用户可能已经把下一首选成了别的）。 */
        private boolean prefetchStillValid(long expectedGeneration, long expectedRevision) {
            return !isPlaybackCancelled() && !playListChanged() && !doBreak
                    && manualSelection == null && naturalSelection == null && !arming && armed == null
                    && !MediaStorage.memoryOnly() && generation.get() == expectedGeneration
                    && sameNext(expectedRevision, CloudMusic.queueRevision);
        }

        /**
         * 开始解析并解码下一首曲目。这里刻意在当前曲目播放很早时就启动，而不是等到结束前几秒：
         * 第三方音源可能需要先解析、下载、转码，然后才能解码，这通常比交叠本身耗时更久。
         * 预备未能及时就绪就无法混音，因此"尽早开始"正是这一功能的全部意义。
         * 失败的尝试会在冷却后重试几次，因为一个不稳定的 URL 不应在曲目剩余播放期间静默地禁用混音。
         */
        private static boolean canPreload(Music song) {
            return !MediaStorage.memoryOnly() || song.isLocal() || ProgressiveMusic.fits(song.getDuration());
        }

        private void maybeArmNextTrack(AudioPlayer activePlayer) {
            long revision = CloudMusic.queueRevision;
            if (revision != seenQueueRevision && scheduledQuality == quality && sameNext(seenQueueRevision, revision)) {
                seenQueueRevision = revision;
                if (armed != null || arming || naturalSelection != null || audioPrefetch.running())
                    PlaybackPerformance.Count.QUEUE_REUSED.mark();
            }
            if (revision != seenQueueRevision || scheduledQuality != quality) {
                scheduledQuality = quality;
                cancelNaturalSelection();
                // 用户改变了接下来要播放的内容。之前预备的东西解码的是错误的曲目，而且
                // 尝试预算属于旧的预测，因此两者都被重置。
                seenQueueRevision = revision;
                audioPrefetch.reset();
                schedule.queueChanged();
                cancelArmedTrack();
            }
            if (armed != null || arming || naturalSelection != null || manualSelection != null) return;
            if (!AutomixSettings.isEnabled() || awaitingPlaybackAction) return;
            if (activePlayer == null || !isSessionUsable(session)) return;

            long now = System.currentTimeMillis();
            if (!schedule.armReady(now)) return;

            long total = (long) activePlayer.getTotalTimeMillis();
            long position = (long) activePlayer.getCurrentTimeMillis();
            long lead = AutomixSettings.getOverlapMillis() + AutomixSettings.ARM_LEAD_MILLIS;
            if (!activePlayer.permitsPreload(position, total)) return;
            if (!schedule.armDue(position, total, lead)
                    && !PreparationSchedule.earlyStart(position, total, recentPreparationMillis, PlaybackSpeed.speed())) return;

            final int nextIndex;
            final Music nextSong;
            synchronized (playNextLedger) {
                if (revision != queueRevision) return;
                nextIndex = peekNextIndex();
                if (nextIndex < 0 || nextIndex >= playList.size()) {
                    schedule.noArmTarget();
                    return;
                }
                nextSong = playList.get(nextIndex);
            }
            if (nextSong == null) {
                schedule.noArmTarget();
                return;
            }

            // 房间的下一首：房主的计划还没到就先不预备。入口点与曲线都该由房主那份计划决定，
            // 先按本机自己的判据解一遍再作废，等于白跑一次最重的后台任务。这里不计入尝试次数，
            // 于是计划一到（服务端广播）下一 tick 自然就开始预备，不需要任何唤醒机制。
            if (RoomAutomix.awaitingPlan(nextSong)) return;
            if (!canPreload(nextSong)) return;

            schedule.armStarted(now);
            final ArmPreparation preparation = new ArmPreparation();
            final PlaybackTransfer io = new PlaybackTransfer();
            synchronized (PLAYER_STATE_LOCK) {
                if (!isSessionUsable(session) || manualSelection != null || naturalSelection != null
                        || revision != queueRevision) return;
                arming = true;
                armPreparation = preparation;
                transferableArm = new ArmTransfer(preparation, nextSong, nextIndex, generation.get(), revision, quality, io);
            }
            final long armGeneration = generation.get();
            final Music song = nextSong;
            final int index = nextIndex;
            final long armRevision = revision;
            // 下载和解码沿用通用后台池；只有计划分析进入 AUTOMIX 的独占有界队列。
            try {
                preparation.attach(BackgroundWork.submitCancellable(
                        () -> {
                            try (var binding = io.bind()) {
                                armTrack(preparation, song, index, armGeneration, armRevision);
                            }
                        },
                        BackgroundWork.Priority.PREPARE));
            } catch (RuntimeException rejected) {
                finishArmPreparation(preparation);
            }
        }

        /** 解析、下载、解码并持有下一首曲目。运行于播放线程之外。 */
        private void armTrack(ArmPreparation preparation, Music song, int index,
                              long armGeneration, long armRevision) {
            AudioPlayer deck = null;
            boolean analysisSubmitted = false;
            try {
                if (!preparationStillValid(preparation, armGeneration, armRevision)) return;

                CachedStart cached = CachedStart.find(song);
                if (!preparationStillValid(preparation, armGeneration, armRevision)) return;
                Tuple<String, String> playUrl = cached == null
                        ? resolveArmStream(song, index, armGeneration, armRevision) : null;
                if (cached == null && playUrl == null) return;
                if (!preparationStillValid(preparation, armGeneration, armRevision)) return;

                File file = cached == null ? null : cached.file();
                if (file == null && MediaStorage.memoryOnly() && !song.isLocal()) {
                    deck = PlaybackDeckFactory.tryProgressivePlayer(playUrl, song, true, startOffsetMillis);
                    if (deck == null) return;
                } else {
                    if (file == null) file = PlaybackDeckFactory.getMusicFile(playUrl, song);
                    if (file == null || !file.isFile() || !preparationStillValid(preparation, armGeneration, armRevision)) return;
                    if (file.length() > AutomixSettings.maxDeckBytes()) return;
                    deck = new AudioPlayer(file);
                }
                if (!preparationStillValid(preparation, armGeneration, armRevision)) return;
                long decodedMillis = configureArmedDeck(song, file, deck);
                if (!preparationStillValid(preparation, armGeneration, armRevision)) return;

                // 试听片段判定的第四条路径：开着 automix 时「下一曲」根本走不到 playSong ——
                // 它在上面这里被解析、下载、解码，然后在交接点直接出声，三级换源触发谁也看不见
                // 它。非会员在下一平台的试听流同样「合法」：能下、能解、无声异议。所以预备平台
                // 的解码器报出真实长度之后做同一判定；是试听就丢掉这张牌，先去跨平台换源把队列
                // 里这一格换成完整曲目，下一轮预备对着替身重来。GD 落点走解码旁路（同 playSong）。
                boolean armTrialClip = CrossSourceSwitcher.isIncompleteStream(song.getDuration(), decodedMillis)
                        || (song.durationCameFromDecoder()
                        && CrossSourceSwitcher.isDecoderBackedShortStream(song.getDuration(), decodedMillis));
                if (armTrialClip) {
                    // 与 playSong 同一约定：自动换源关闭且是汽水时，试听照常预备——
                    // 到点出声的是 30 秒片段，界面会亮「仅试听」标识，比预备期直接弃牌
                    // （表现为下一曲没声）诚实。换源开着才丢牌走救援；文件同样照留，
                    // 交给缓存键的权益世代自然失配。
                    if (!CrossSourceSwitcher.canAutoSwitch(song) && song.isQishui()) {
                        song.setQishuiTrialResolve(true);
                        System.out.println("[Music/Qishui] 预备试听播放（自动换源未开启）："
                                + song.getName());
                    } else {
                        // 先放句柄再删文件：解码器正用 RandomAccessFile 读着这份缓存，Windows 上
                        // 打开中的文件删不掉。删缓存与 playSong 路径同一本账 —— 缓存键只有
                        // 「曲目 + 音质」不认直链，不删的话以后开了会员仍会预备命中这份试听坏缓存。
                        PlaybackDeckFactory.closeQuietly(deck);
                        deck = null;
                        try {
                            AudioCacheFiles.invalidatePlayableAudio(file);
                        } catch (Throwable ignored) {
                        }
                        armTrialClipRescue(song, index, armGeneration, armRevision);
                        return;
                    }
                }

                // Once analysis has claimed this deck a manual request must not reset its read head.
                ManualSelection recipient;
                synchronized (PLAYER_STATE_LOCK) {
                    if (transferableArm != null && transferableArm.owner == preparation) transferableArm = null;
                    recipient = armRecipient(preparation);
                    if (recipient == null && !preparationStillValid(preparation, armGeneration, armRevision)) return;
                }
                if (recipient != null) {
                    ArmedTrack ready = prepareSelectionStart(recipient, false, song, file, deck);
                    synchronized (PLAYER_STATE_LOCK) {
                        if (armRecipient(preparation) != recipient) return;
                        recipient.ready = ready;
                        recipient.adoptedArm = null;
                        recipient.preparation = null;
                        deck = null;
                        selectionSignal.signal();
                    }
                    return;
                }

                final AudioPlayer preparedDeck = deck;
                final File preparedFile = file;
                deck = null;
                analysisSubmitted = true;
                preparation.submit(preparedDeck, AutomixWork::submit,
                        claimed -> analyseArmedTrack(preparation, song, index, armGeneration,
                                armRevision, preparedFile, claimed, decodedMillis),
                        abandoned -> AudioPlayer.releaseLater(() -> PlaybackDeckFactory.closeQuietly(abandoned)),
                        () -> finishArmPreparation(preparation));
            } catch (Throwable failure) {
                if (!(failure instanceof CancellationException)) {
                    System.err.println("[Automix] 无法预备 " + song.getName() + "：" + failure.getMessage());
                }
            } finally {
                PlaybackDeckFactory.closeQuietly(deck);
                if (!analysisSubmitted) finishArmPreparation(preparation);
            }
        }

        private Tuple<String, String> resolveArmStream(Music song, int index, long armGeneration, long armRevision)
                throws InterruptedException {
            // 自定义源还在起的时候，先在这条允许阻塞的后台线程上把它等就绪，再去解析。
            // getPlayUrl() 里的那一跳只敢等 8 秒（链的另一头可能是游戏主线程），而脚本发
            // inited 的上限是 30 秒 —— 野花这类要先跑一次「检查更新」的源经常刚好差一点。
            // 预备期弃权不等于「下一首再说」：交接点直接把这张牌提上去、不会重新解析，
            // 于是这一首就这么按非 LX 的结果定死了。
            long readyWaitMs = lxArmReadyWaitMillis();
            if (readyWaitMs > 0L && !com.muoniumplayer.core.ncm.lxsource.LxSourceService
                    .awaitReady(readyWaitMs)) {
                System.out.println("[Automix] arming " + song.getName() + ": custom source still"
                        + " not ready after " + (readyWaitMs / 1000L) + "s, resolving without it");
            }

            Tuple<String, String> playUrl = song.getPlayUrl();
            if (playUrl == null) {
                // 预备路径也认「整条链路取不到流」这一路。只 return 的话，换源的搜索匹配就要
                // 等队列真轮到这一首才由 playSong 现搜现验 —— 那一下就是可听的卡顿加硬切，
                // automix 这一轮等于白预备。
                armNoStreamRescue(song, index, armGeneration, armRevision);
                return null;
            }
            return playUrl;
        }

        private long configureArmedDeck(Music song, File file, AudioPlayer deck) {
            deck.setTrackName(trackDisplayName(song, file));
            deck.setVolume(CloudMusic.getVolume());
            applyPlaybackSpeedTo(deck);
            deck.setFadeGain(0.0f);
            // 这张牌要一直静默等到交接点。把它所在的组在淘汰账本上置顶：同期另一次
            // 下载触发的容量淘汰不该把它挤出去——deck 持有句柄时整组改不了名固然删不掉，
            // 但它一旦在交接前被取消释放，那份刚解码好的缓存就该还留在盘上供下一次预备复用。
            MusicAudioCache.touch(file);
            // 第三方搜索结果不带时长；解码器现在知道真实时长了。
            long decodedMillis = (long) deck.getTotalTimeMillis();
            song.applyDecodedDuration(decodedMillis);
            return decodedMillis;
        }

        private boolean preparationStillValid(ArmPreparation preparation, long expectedGeneration,
                                              long expectedRevision) {
            synchronized (PLAYER_STATE_LOCK) {
                return !preparation.cancelled() && !Thread.currentThread().isInterrupted()
                        && (armRecipient(preparation) != null || armPreparation == preparation
                        && armStillValid(expectedGeneration, expectedRevision));
            }
        }

        private ManualSelection armRecipient(ArmPreparation preparation) {
            ManualSelection target = manualSelection;
            return target != null && target.adoptedArm == preparation && target.failure == null
                    && manualSelectionCurrent(target) ? target : null;
        }

        private void finishArmPreparation(ArmPreparation preparation) {
            synchronized (PLAYER_STATE_LOCK) {
                ManualSelection target = manualSelection;
                if (target != null && target.adoptedArm == preparation && target.failure == null
                        && isSessionUsable(target.session)) {
                    // A preloader can decline a large file or trial clip. Preserve normal manual fallback.
                    target.adoptedArm = null;
                    target.preparation = null;
                    target.stage = "queue";
                    dispatchManual(target);
                    selectionSignal.signal();
                }
                if (armPreparation == preparation) {
                    armPreparation = null;
                    transferableArm = null;
                    arming = false;
                }
            }
        }

        private void cancelArmPreparation() {
            ArmPreparation preparation;
            synchronized (PLAYER_STATE_LOCK) {
                preparation = armPreparation;
                if (transferableArm != null) transferableArm.io.cancel();
                transferableArm = null;
                armPreparation = null;
                arming = false;
            }
            if (preparation != null) preparation.cancel();
        }

        /** 计划、模型和素材准备只在 AUTOMIX 单工作线程内运行。 */
        private void analyseArmedTrack(ArmPreparation preparation, Music song, int index,
                                      long armGeneration, long armRevision, File file,
                                      AudioPlayer deck, long decodedMillis) {
            boolean transferred = false;
            try {
                AutomixWork.checkCancelled();
                if (!preparationStillValid(preparation, armGeneration, armRevision)) return;
                boolean roomOwns = RoomAutomix.handles(song);
                boolean roomAnalyser = roomOwns && AutomixSettings.isFoliaEngine()
                        && RoomAutomix.analyzingHere();
                boolean pairSearchRequired = AutomixSettings.isFoliaEngine() && (!roomOwns || roomAnalyser);
                AudioPlayer outgoingDeck = ownedPlayer;
                boolean outgoingEnvelope = !pairSearchRequired || (outgoingDeck != null
                        && AutomixEnvelope.load(outgoingDeck.getSourceFile()) != null);
                boolean incomingEnvelope = !pairSearchRequired || AutomixEnvelope.load(file) != null;
                if (roomAnalyser) {
                    outgoingEnvelope = outgoingDeck != null && warmPairSearchEnvelopeNow(
                            outgoingDeck.getSourceFile(), (long) outgoingDeck.getTotalTimeMillis());
                    incomingEnvelope = warmPairSearchEnvelopeNow(file, decodedMillis);
                } else if (pairSearchRequired) {
                    warmPairSearchEnvelope(deck);
                }

                ArmedTrack track = new ArmedTrack(song, file, deck, index, armGeneration, armRevision);
                track.pairSearchEvidence = !pairSearchRequired || (incomingEnvelope && outgoingEnvelope);
                long lastVocalEnd = estimateLastVocalEndMillis(ownedPlayer);
                track.plan = RoomAutomix.planWith(ownedPlayer, deck, song, lastVocalEnd, track.pairSearchEvidence);
                track.roomMode = roomOwns && track.plan != null;

                if (track.plan == null && !roomOwns) {
                    planLocalTransition(track, deck, lastVocalEnd);
                }
                if (track.plan == null || !preparationStillValid(preparation, armGeneration, armRevision)) return;

                // 启动所需的一切（除了发声之外）都在预备线程上完成：
                // 给读取器设入点、接好低搁架滤波、从磁盘拉取第一个流式窗口。
                track.preRollMillis = Math.min(PRE_ROLL_MILLIS, Math.max(0L, track.plan.incomingCueMillis));
                deck.setBassGainDb(track.plan.incomingBassDb(0.0));
                // 人声素材：量得出、也对得上就接上，之后这条 deck 的人声让路整个改由素材来做
                // （分派在 AudioPlayer.routeVocalDepth，接上时它会把带限抵消器的深度按在 0）。
                // 这一步必须在 setVocalDuckDepth 之前，也要在 prepareStart 之前 —— 预卷一旦开始
                // 读盘，素材就要已经在那儿等着，否则第一个音节是用抵消器减的，接缝中段才换成素材。
                track.vocalMaterial = attachVocalMaterial(deck, track.plan);
                // 在 prepareStart 之前调用，这样链路会直接采用这两个值而无需渐变过渡：预卷好的
                // 播放牌早在接缝之前就已（静默地）渲染数据块，而一个直到交接时才开始淡入的闪避
                // 会让第一个音节漏出来。
                deck.setVocalDuckDepth(track.plan.incomingVocalDepth(0.0));
                deck.prepareStart(track.plan.incomingCueMillis - track.preRollMillis);
                if (!deck.isPrepared()) return;
                if (!preparationStillValid(preparation, armGeneration, armRevision)) return;

                synchronized (PLAYER_STATE_LOCK) {
                    if (!preparationStillValid(preparation, armGeneration, armRevision)) return;
                    armed = track;
                    long elapsed = System.nanoTime() - preparation.startedNanos();
                    PlaybackPerformance.Metric.ARM.add(elapsed);
                    recentPreparationMillis = elapsed / 1_000_000L;
                    PlaybackPerformance.Count.PREPARED.mark();
                    transferred = true;
                    deck = null; // 在取消路径可见之前完成所有权交接。
                }
                // 上一张牌的记账不该跟着新牌活下来（顶住交接的截止时间、拖进度条的收尾位）。
                seamHoldUntil = 0L;
                seekDuringFadeRequested = false;
                deck = null;   // 所有权移交给已预备的曲目
                System.out.println("[Automix] armed " + song.getName() + " · " + track.plan.summary);
                DownloadDynamicIsland.showAutomixArmed(song.getName());
            } catch (Throwable failure) {
                if (!(failure instanceof CancellationException)) {
                    System.err.println("[Automix] unable to arm " + (song == null ? "next track" : song.getName())
                            + ": " + failure.getMessage());
                }
            } finally {
                if (!transferred) {
                    PlaybackDeckFactory.closeQuietly(deck);
                }
                // 只有交给 armed 的播放牌才由播放线程收尾；被取消或失败的分析由本任务释放。
            }
        }


        private void planLocalTransition(ArmedTrack track, AudioPlayer deck, long lastVocalEnd) {
            if (track.plan == null) {
                // 本机自己的交接：先看之前算过的同一对曲目。列表循环、以及「同一首歌反复
                // 播放」这两种最常见的场景下，这一下直接省掉整轮分析（装了模型就是一次
                // Python 的 stem 分离）。键里带着两首歌的音频与全部相关设置，所以命中的
                // 计划与现在重算一遍得到的必然是同一条。
                track.plan = AutomixPlanCache.load(ownedPlayer, deck, lastVocalEnd);
                // 缓存那一份是按<b>上一次</b>预备时的播放头成立的，重放时它不再自证。预备晚几秒
                // （前几次尝试失败、自定义源脚本起得慢）就会拿到一个已经过去的退场点，
                // 「位置已过点火点」当场为假 → 混音在歌的中段立刻开始，听起来就是一次硬切。
                // 计算路径上这条复查在规划器里（FoliaAutomixPlanner 的 5 秒余量），复用路径补在这里。
                if (track.plan != null && ownedPlayer != null) {
                    long playhead = (long) ownedPlayer.getCurrentTimeMillis();
                    if (track.plan.fireMillis < playhead + REUSED_PLAN_FIRE_LEAD_MILLIS) {
                        System.out.println("[Automix] 复用计划已过期：fire " + track.plan.fireMillis
                                + " < 播放头 " + playhead + " + " + REUSED_PLAN_FIRE_LEAD_MILLIS
                                + "，改为重算");
                        track.plan = null;
                    }
                }
            }
            if (track.plan == null) {
                track.plan = AutomixPlanner.plan(ownedPlayer, deck, lastVocalEnd);
                // 缺少任一包络时，本次只用 Folia 启发式结果，不将它作为 AutoCue 命中缓存。
                if (track.pairSearchEvidence) {
                    AutomixPlanCache.store(ownedPlayer, deck, lastVocalEnd, track.plan);
                }
            }
        }
        /** 预备阶段每次交接给「新一首」都重新计数：换源救援的乒乓上限。 */
        private int armTrialSwitches;

        /**
         * 预备期为「脚本还没起完」最多等多久。取 {@code LxRuntime.INIT_TIMEOUT_MS} 再减一截：
         * 过了那个点脚本注定是失败了，继续等只是把这一轮的预备预算白白吃掉。
         */
        private static final long LX_ARM_READY_WAIT_CEILING_MS = 22_000L;

        /** 等完脚本还要留给「解析 + 下载 + 解码」的时间；剩余跑道不够就干脆不等。 */
        private static final long ARM_RESOLVE_BUDGET_MILLIS = 30_000L;

        /**
         * 这一轮预备愿意为脚本就绪等多久，返回 0 表示不等。
         *
         * <p>只有「启用了脚本、且它正在起」才有等的必要 —— 没启用是常态，起失败是既成事实，
         * 两种都不该挡路。再按当前曲目的剩余跑道裁剪：等完已经来不及解析下载解码的等待没有意义，
         * 那种情况本来就该退回普通切歌。</p>
         */
        private long lxArmReadyWaitMillis() {
            if (!com.muoniumplayer.core.ncm.lxsource.LxSourceService.isEnabled()) return 0L;
            if (!com.muoniumplayer.core.ncm.lxsource.LxSourceService.isLoading()) return 0L;
            AudioPlayer active = ownedPlayer;
            if (active == null) return 0L;
            long total = (long) active.getTotalTimeMillis();
            long position = (long) active.getCurrentTimeMillis();
            if (total <= 0L) return 0L;
            long runway = total - position
                    - (AutomixSettings.getOverlapMillis() + AutomixSettings.ARM_LEAD_MILLIS
                            + ARM_RESOLVE_BUDGET_MILLIS);
            if (runway <= 0L) return 0L;
            return Math.min(LX_ARM_READY_WAIT_CEILING_MS, runway);
        }

        /**
         * 「下一曲」是试听片段时在预备阶段救场：不预备半首歌，先跨平台换源。
         */
        private void armTrialClipRescue(Music song, int index, long armGeneration, long armRevision) {
            armCrossSourceRescue(song, index, armGeneration, armRevision,
                    "下一曲在该平台只有试听片段");
        }

        /**
         * 「下一曲」整条链路取不到流时在预备阶段救场 —— 和 {@code playSong} 的第一级触发同一件事，
         * 只是提前到预备期做。换源的搜索匹配若等到真播这一首才开工，用户听到的就是切歌前那几秒
         * 空白加一次硬切，automix 这一轮等于白预备。
         *
         * <p>脚本仍在 {@code LOADING} 时这一轮<b>不跑</b>：候选表里靠脚本解 VIP 的那几格此刻必然
         * 解不出来，整条流水线跑一遍等于把这一首唯一一次自动换源机会（{@code AUTO_ATTEMPTED}）
         * 烧在「脚本还没起完」上，等真能解的时候反而不再换 —— 那比不救更糟。留给下一轮预备
         * （{@code ARM_RETRY_MILLIS} 之后）与 {@code playSong} 的兜底触发。</p>
         */
        private void armNoStreamRescue(Music song, int index, long armGeneration, long armRevision) {
            if (com.muoniumplayer.core.ncm.lxsource.LxSourceService.isLoading()) {
                System.out.println("[Automix] arm skipped for " + song.getName()
                        + ": no stream yet and the custom source is still loading");
                return;
            }
            System.out.println("[Automix] arm switching for " + song.getName()
                    + ": no playable stream on " + song.getSource());
            // 没换成时这一路不出灵动岛提示：队列真轮到它时 playSong 会把原因说清楚。
            armCrossSourceRescue(song, index, armGeneration, armRevision, null);
        }

        /**
         * 预备期跨平台换源的公共身体：跑流水线、把队列里那一格换成替身、作废旧计划。
         *
         * <p>整体跑在 BackgroundWork 低优先级池上，允许网络。找到替身后直接换掉队列里那一格并
         * bump {@code queueRevision}（丢弃按旧格做的计划与重试预算归零），下一轮 arm 会对替身
         * 重新预备 —— 交接与出声走的是正常 automix 链路。找不到替身时保持沉默：队列真正轮到
         * 这首歌时 {@code playSong} 的三级触发还会兜底并给出提示。{@code armTrialSwitches}
         * 防候选表乒乓连环换（智能过度）。</p>
         *
         * @param failureHint 本轮不救场时给灵动岛的一句话原因；{@code null} 表示这条路上不说话，
         *                    留给 {@code playSong} 收尾
         */
        private void armCrossSourceRescue(Music song, int index, long armGeneration, long armRevision,
                                          String failureHint) {
            if (armTrialSwitches >= 2) {
                if (failureHint != null) {
                    DownloadDynamicIsland.showPlaybackFailure(song.getName(), failureHint);
                }
                return;
            }
            CrossSourceSwitcher.Match replacement = CrossSourceSwitcher.findOrReuse(song, CloudMusic.quality);
            if (replacement == null) {
                // 预备期没换成不报错：这一首真到队尾时 playSong 的三级触发还会再兜一次，
                // 由那边给出用户看得懂的原因。这里只留一行日志，供事后查「为什么没提前换」。
                System.out.println("[Automix] arm switch found no replacement for "
                        + song.getStableKey());
                return;
            }
            synchronized (playNextLedger) {
                // 搜索期间用户可能已重排或移除目标。确认后才能修改本格和同曲副本。
                if (!armStillValid(armGeneration, armRevision)) return;
                if (!PlaybackQueueEdits.replaceSource(playList, index, song, replacement.music)) return;
                armTrialSwitches++;
            }
            DownloadDynamicIsland.showCrossSourceSwitched(replacement.music.getName(),
                    replacement.platformLabel);
        }

        /**
         * 当前播放曲目最后一行歌词的结束位置；若其无时间轴歌词则为 {@code -1}。
         * 在最后一个词之后混音退出，正是为了避免两组人声发生碰撞。
         */
        private long estimateLastVocalEndMillis(AudioPlayer outgoing) {
            try {
                Music current = currentlyPlaying;
                if (current == null) return -1L;
                // 歌词列表在加载失败后仍会保留，因此它可能仍描述着上一首曲目。
                // 使用那些时间戳会导致按错误歌曲的结构来安排混音退出。
                String owner = CloudMusic.lyricsTrackKey;
                if (owner == null || !owner.equals(current.getStableKey())) return -1L;

                List<LyricLine> lines = CloudMusic.lyrics;
                if (lines == null || lines.isEmpty()) return -1L;
                for (int index = lines.size() - 1; index >= 0; index--) {
                    LyricLine line = lines.get(index);
                    if (line == null || line.lyric == null || line.lyric.trim().isEmpty()) continue;
                    // 普通 LRC 行不带时长；假定为一个短小的演唱乐句。
                    long span = line.duration > 0L ? line.duration : 2_500L;
                    long end = line.timestamp + span;
                    if (end <= 0L) return -1L;
                    // 超出音频末尾的歌词属于这首歌的另一个版本剪辑。
                    long total = outgoing == null ? 0L : (long) outgoing.getTotalTimeMillis();
                    if (total > 0L && end > total) return -1L;
                    return end;
                }
                return -1L;
            } catch (Throwable ignored) {
                // 歌词会被加载器并发替换；找不到它们并非错误。
                return -1L;
            }
        }

        /**
         * 在计划交接前不久，让已预备的播放牌以全静音启动，这样接缝本身只移动增益，
         * 在两个播放牌同时被渲染时，无需再分配、设入点、重新接线或从磁盘读取。
         * 这复刻了参考实现中预备/释放分离的做法，并适配到采样读取器引擎上。
         *
         * <p>静音播放牌与暂停状态保持同步：若放任其继续运行，在听者已停止播放时，
         * 它会越过计划对齐到小节线的入点。</p>
         */
        private void maybePreRollArmedDeck(AudioPlayer activePlayer) {
            ArmedTrack track = armed;
            if (track == null || track.plan == null || track.deck == null) return;
            if (activePlayer == null || !activePlayer.isUsable()) return;

            AudioPlayer deck = track.deck;
            boolean playbackPaused = activePlayer.isPausing() || !playing.get();
            if (track.rearmPending) {
                if (System.currentTimeMillis() < track.rearmRetryAt) return;
                deck.prepareStart(track.plan.incomingCueMillis - track.preRollMillis);
                if (!deck.isPrepared()) {
                    track.rearmRetryAt = System.currentTimeMillis() + 250L;
                    return;
                }
                track.rearmPending = false;
                track.preRollPaused = false;
                return;
            }
            if (track.preRolled) {
                if (playbackPaused && !track.preRollPaused) {
                    if (!deck.isPausing()) deck.pause();
                    track.preRollPaused = true;
                } else if (!playbackPaused && track.preRollPaused) {
                    deck.startPrepared();
                    track.preRollPaused = false;
                }
                // 向后拖动会把交接点再次推远，而该播放牌仍在继续运行：
                // 等到它最终触发时，它会在错误的位置进入歌曲，或者已经
                // 静默地播完了。应把它放回入点，并在稍后重新预卷。
                long current = (long) activePlayer.getCurrentTimeMillis();
                if (deck.isFinished() || current + PRE_ROLL_REWIND_SLACK_MILLIS
                        < track.plan.fireMillis - track.preRollMillis) {
                    rearmPreRoll(track, deck);
                }
                return;
            }
            if (playbackPaused || !deck.isPrepared()) return;
            // 没有可预卷进去的内容：进入的曲目在（或几乎在）其自身起点进入，因此
            // 提前运行它会吞掉歌曲最初的片刻。它仍会预热启动。
            if (track.preRollMillis <= 0L) return;
            if (!armStillValid(track.generation, track.queueRevision)) return;

            long position = (long) activePlayer.getCurrentTimeMillis();
            if (position < track.plan.fireMillis - track.preRollMillis) return;

            try {
                deck.setVolume(CloudMusic.getVolume());
                applyPlaybackSpeedTo(deck);
                deck.setFadeGain(0.0f);
                deck.setBassGainDb(track.plan.incomingBassDb(0.0));
                deck.startPrepared();
                track.preRolled = true;
            } catch (Throwable failure) {
                System.err.println("[Automix] pre-roll failed for " + track.song.getName() + ": "
                        + failure.getMessage());
            }
        }

        /** 把已预卷的播放牌在其入点处恢复为静音，以便稍后重新预卷。 */
        private void rearmPreRoll(ArmedTrack track, AudioPlayer deck) {
            try {
                if (!deck.isPausing()) deck.pause();
                deck.setFadeGain(0.0f);
                deck.prepareStart(track.plan.incomingCueMillis - track.preRollMillis);
                if (!deck.isPrepared()) {
                    track.rearmPending = true;
                    track.rearmRetryAt = System.currentTimeMillis() + 250L;
                    track.preRolled = false;
                    track.preRollPaused = true;
                    return;
                }
            } catch (Throwable failure) {
                System.err.println("[Automix] unable to re-cue the pre-rolled deck for "
                        + track.song.getName() + ": " + failure.getMessage());
                track.rearmPending = true;
                track.rearmRetryAt = System.currentTimeMillis() + 250L;
                track.preRolled = false;
                track.preRollPaused = true;
                return;
            }
            track.preRolled = false;
            track.preRollPaused = false;
        }

        /**
         * 复查一条接缝需要的最小跑道：换了退场点要按新入点重新预卷，贴着接缝改计划只会把这一次
         * 交接做成错位。取预备窗的同一量级，宁可少改一次，也不要改在半道上。
         */
        private static final long REPLAN_MIN_LEAD_MILLIS = 12_000L;

        /**
         * 旧接缝<b>已经作废</b>时只要这么点跑道。
         *
         * <p>常规复查的对照物是「什么都不做」，那很安全；播放头越过点火点之后的对照物是
         * 「当场在一个任意位置叠起来」，那不安全。所以这一类允许用更短的跑道，代价是新入点只能
         * 少预卷一点。与默认配对搜索的播放头安全余量同量级。</p>
         */
        private static final long STALE_REPLAN_MIN_LEAD_MILLIS = 5_000L;

        /**
         * 顶住交接、等新接缝算出来的最长时间。到点还没结果就照今天的行为交接 ——
         * 「晚一点接」永远胜过「静默空隙」，但也不许为了等一条更好的接缝把出场曲拖到播完。
         */
        private static final long SEAM_HOLD_MILLIS = 1_500L;

        /** 一条预备最多重算几次：拖十次进度条不该烧十趟整曲分析。 */
        private static final int MAX_REPLAN_PER_ARM = 3;

        /**
         * 复用缓存计划时要求的余量：点火点至少要落在当前播放头之后这么多毫秒，否则那份计划
         * 是默认 Folia 配对搜索计划；播放头安全余量保护规划/复用时的未来点火位置。</p>
         */
        private static final long REUSED_PLAN_FIRE_LEAD_MILLIS = 5_000L;

        /**
         * 证据到货后把接缝<b>回头重算一次</b>（一条预备只许一遍）。
         *
         * <h2>为什么需要这一条</h2>
         *
         * <p>预备发生得出奇地早：{@code position >= EARLY_ARM_MILLIS}（10 秒）就开始了，而不是等到
         * 曲尾。而出场那一首的整曲包络是它自己起播时才提交去扫的 —— 于是第一次播的一对歌，
         * 规划经常踩着「没有包络」那条兜底路径定下来，之后 <b>没人再算第二遍</b>：包络二十秒后
         * 落盘了，接缝却还是那条没证据的。名义上是整曲配对，实际一次都没跑过。</p>
         *
         * <p>这里在接缝还没动之前补一次。刻意保守，四个条件同时成立才走：进阶模式开着；这一条
         * 不是房间的（房主那份计划全房共用，本机另算会让两台机器在同一刻叠出两条不同的波形）；
         * 两份包络<b>此刻</b>都在；离点火点还有足够跑道。装的时候还要再按新计划的点火点复验一次
         * —— 因为「跑道够」是相对于<b>旧</b>计划判的，而新计划的退场点可能更早。</p>
         *
         * <p>本方法只做两件事：把后台算好的结果装上（同一根线程，与预卷改入点同一套动作），
         * 或者把重算提交给低优先级池。算本身绝不在这根线程上跑。</p>
         *
         * <p>播放头越过点火点之后的那一次重算是另一条路（{@link #holdSeamForFreshCue}）：那条的
         * 判据是「旧计划已经作废」，跟证据有没有到货无关，也不要求这一条还没走过。</p>
         */
        private void maybeReplanArmedTrack(AudioPlayer activePlayer) {
            ArmedTrack track = armed;
            if (track == null || track.plan == null || track.deck == null) return;
            // 装结果排在所有「要不要再算」的判据之前：预算位（replanned / replanCount）在提交时
            // 就已经花掉了，把它放在下面的早退里会让后台算好的那份永远没人装。
            if (track.replannedPlan != null) {
                installReplannedPlan(track, activePlayer);
                return;
            }
            if (track.replanned || track.roomMode) return;
            if (activePlayer == null || !activePlayer.isUsable()) return;
            if (track.pairSearchEvidence || track.replanning || track.preRolled) return;
            long position = (long) activePlayer.getCurrentTimeMillis();
            if (position + REPLAN_MIN_LEAD_MILLIS > track.plan.fireMillis - track.preRollMillis) return;
            // Tick 只看轻量侧车存在位；文件解析与重扫始终留在后台线程。
            if (!AutomixEnvelope.isPresent(track.file)
                    || !AutomixEnvelope.isPresent(activePlayer.getSourceFile())) return;

            requestReplan(track, activePlayer);
        }

        /**
         * 提交一次后台重算。谁该重算是调用方的事（证据到货、还是接缝作废），这里只管预算、
         * 互斥与「别在播放线程上算」。
         */
        private void requestReplan(ArmedTrack track, AudioPlayer activePlayer) {
            if (track.replanning || track.replanCount >= MAX_REPLAN_PER_ARM) return;
            if (!armStillValid(track.generation, track.queueRevision)) return;
            track.replanning = true;
            track.replanCount++;
            final long generation = track.generation;
            final long revision = track.queueRevision;
            try {
                CompletableFuture<Void> future = AutomixWork.submit(() -> replanArmedTrack(track, generation, revision));
                track.replanFuture = future;
                future.whenComplete((ignored, failure) -> {
                    if (failure != null) {
                        track.replanning = false;
                        track.replanned = true;
                    }
                });
                if (armed != track || !armStillValid(generation, revision)) future.cancel(true);
            } catch (Throwable rejected) {
                // 池子拒了（关服、队列满）就当这次没复查，绝不留一个永远为真的进行中位。
                track.replanning = false;
                track.replanned = true;
            }
        }

        private void cancelTrackAnalysis(ArmedTrack track) {
            if (track == null) return;
            CompletableFuture<Void> future = track.replanFuture;
            track.replanFuture = null;
            if (future != null) future.cancel(true);
        }

        /** {@link #maybeReplanArmedTrack} 的分析部分，只在 AUTOMIX 独占工作队列运行。 */
        private void replanArmedTrack(ArmedTrack track, long armGeneration, long armRevision) {
            try {
                AutomixWork.checkCancelled();
                if (!armStillValid(armGeneration, armRevision) || armed != track) return;
                AudioPlayer outgoing = ownedPlayer;
                if (outgoing == null) return;
                long lastVocalEnd = estimateLastVocalEndMillis(outgoing);
                AutomixPlan plan = AutomixPlanner.plan(outgoing, track.deck, lastVocalEnd);
                AutomixWork.checkCancelled();
                if (plan == null || !armStillValid(armGeneration, armRevision) || armed != track) return;
                // 落盘放在这条后台线程上：install 跑在 10 ms 监督 tick 里，那里一次都不许写文件。
                // 存了之后万一装不上（跑道不够、已经预卷），这份计划也只是多缓存了一对
                // 有证据的位置 —— 它按同一对歌与同样的设置算出来，下次命中是对的。
                if (AutomixEnvelope.load(outgoing.getSourceFile()) == null
                        || AutomixEnvelope.load(track.file) == null) return;
                AutomixPlanCache.store(outgoing, track.deck, lastVocalEnd, plan);
                track.replannedPlan = plan;
            } catch (Throwable failure) {
                if (!(failure instanceof CancellationException)) {
                    System.err.println("[Automix] unable to re-plan " + track.song.getName() + ": "
                            + failure.getMessage());
                }
            } finally {
                track.replanning = false;
                track.replanned = true;
            }
        }

        /**
         * 见 {@link CloudMusic#onSeekApplied()}：别的线程只留个记号，收尾排在这根线程的 tick 上。
         */
        void recordSeek() {
            if (automixPlayback.isActive()) seekDuringFadeRequested = true;
            selectionSignal.signal();
        }

        /**
         * 播放头已经赶上或越过点火点时，<b>顶住这次交接</b>等新接缝算出来（最多
         * {@link #SEAM_HOLD_MILLIS} 毫秒）。返回 true 表示本 tick 不许预卷、不许点火。
         *
         * <h2>这是「拖进度条」真正缺的那一半</h2>
         *
         * <p>接缝定的是<b>出场曲里的绝对位置</b>。用户把出场曲往后拖过那个位置，计划就作废了：
         * {@code tryAutomixHandover} 看见 {@code position >= fireMillis} 立刻点火，两首歌就在用户
         * 随手拖到的那一句中间叠起来 —— 对拍、低频互补、人声让路在那个位置全都谈不上。上一轮给
         * 规划器加了 {@code minimumFireMillis}（不许选已经播过去的位置），可那是<b>算的时候</b>的
         * 约束；拖完进度条没人再算一遍，那条约束也就没人再遵守。这里补的就是「再算一遍」。</p>
         *
         * <h2>顶住不等于静音</h2>
         *
         * <p>顶住的这段时间里出场曲照常出声（它本来就在播），只是这一次不点火，所以最坏的情况
         * 「白等一趟、接缝也没了」并不存在：到点照今天的行为交接。这也意味着顶住的时间不能长 ——
         * 它上限 1.5 秒，且要求剩余长度还放得下一次交叠加上这 1.5 秒。</p>
         *
         * <h2>六道闸</h2>
         *
         * <p>进阶模式开着（默认关时普通路径的行为一字不改）、不是房间（点火点归服务端）、两份整曲
         * 包络都在（否则重算只会得出同一条启发式结论，白等）、还没预卷（预卷了改动就太晚了）、
         * 出场曲没播完也没暂停、重算预算没花完。</p>
         */
        private boolean holdSeamForFreshCue(AudioPlayer activePlayer) {
            if (!AutomixSettings.isAdvancedModeEnabled()) return false;
            if (seamHoldUntil == 0L) return startSeamHold(activePlayer);

            ArmedTrack track = armed;
            if (track == null || track.plan == null || track.deck == null) {
                seamHoldUntil = 0L;
                return false;
            }
            if (track.replannedPlan != null) {
                // 结果到了但还没装：安装在前面那一步（maybeReplanArmedTrack）里做，它装完会把
                // 这个位清掉。这里继续顶一个 tick，避免出现「一边装一边点火」。
                return true;
            }
            if (activePlayer == null || activePlayer.isFinished()) {
                seamHoldUntil = 0L;
                return false;
            }
            if (!track.replanning || System.currentTimeMillis() >= seamHoldUntil) {
                // 那一趟结束了却没给出结果（算失败、或池子拒了），或者等过头了：别再拖。
                seamHoldUntil = 0L;
                return false;
            }
            return true;
        }

        /** {@link #holdSeamForFreshCue} 的第一次判定：条件全成立才起顶，起顶必须先真的把活儿交出去。 */
        private boolean startSeamHold(AudioPlayer activePlayer) {
            ArmedTrack track = armed;
            if (track == null || track.plan == null || track.deck == null || track.roomMode) return false;
            if (track.preRolled || track.replanning || track.replannedPlan != null) return false;
            if (activePlayer == null || !activePlayer.isUsable() || activePlayer.isFinished()
                    || activePlayer.isPausing()) return false;
            if (!AutomixEnvelope.isPresent(track.file)
                    || !AutomixEnvelope.isPresent(activePlayer.getSourceFile())) return false;

            long position = (long) activePlayer.getCurrentTimeMillis();
            if (position + track.preRollMillis < track.plan.fireMillis) return false;   // 计划还赶得上
            // 剩下的长度还得放得下一次交叠 + 这段等待，否则更好的接缝根本不存在。
            long remaining = (long) activePlayer.getTotalTimeMillis() - position;
            if (remaining <= track.plan.overlapMillis + SEAM_HOLD_MILLIS + 2_000L) return false;

            requestReplan(track, activePlayer);
            if (!track.replanning && track.replannedPlan == null) return false;   // 没提交成功就别顶
            seamHoldUntil = System.currentTimeMillis() + SEAM_HOLD_MILLIS;
            System.out.println("[Automix] 播放头越过点火点，顶住交接等新接缝 · " + track.song.getName()
                    + " · fire " + track.plan.fireMillis + "ms position " + position + "ms");
            return true;
        }

        /**
         * 给进场播放牌接上离线分好的人声素材；接上了才把那份素材还回去。
         *
         * <p>整条路是尽力而为，任何一种「对不上」都直接不要素材：没跑过分离模型、缓存被清、
         * 采样率跟播放素材不一致、接缝落在素材覆盖之外。退回来就是今天已经验证过的那条路
         * （带限中央声道抵消器），它永远可用，只是没那么准。</p>
         *
         * <p>这里可以同步读盘（一份素材约 5 MB），因为调用点在预备线程上，那条线程本来就要为
         * {@code prepareStart} 从磁盘拉第一个流式窗口。监督 tick 与音频线程都不许走到这儿。</p>
         */
        private FoliaVocalStem attachVocalMaterial(AudioPlayer deck, AutomixPlan plan) {
            try {
                // 闸在消费侧，不在生产侧：素材是离线分析顺手写的（写了就有 5 MB），而 profile
                // 一旦落盘就不会重算 —— 把「写」也挂在进阶模式后面，就等于「先关着进阶模式听过
                // 的歌，以后打开进阶模式永远没有素材」。关掉时这条 deck 保持今天的信号图，逐位一致。
                if (!AutomixSettings.isAdvancedModeEnabled()) return null;
                int rate = deck.sampleRate();
                FoliaVocalStem stem = FoliaVocalStem.load(deck.getSourceFile(), rate);
                if (stem == null) return null;
                if (!stem.covers(plan.incomingCueMillis, plan.overlapMillis, rate)) {
                    System.out.println("[Automix/VocalMaterial] 接缝在素材窗口之外，退回抵消器 · 入点 "
                            + plan.incomingCueMillis + "ms 交叠 " + plan.overlapMillis
                            + "ms · 素材 " + stem.firstMillis(rate) + "-" + stem.endMillis(rate) + "ms");
                    return null;
                }
                if (!deck.attachVocalMaterial(stem)) return null;
                System.out.println("[Automix/VocalMaterial] 人声走素材淡入 · " + rate + "Hz · 投影 "
                        + stem.ratio + " · 自第 " + stem.firstFrame + " 帧起 " + stem.samples.length + " 帧");
                return stem;
            } catch (Throwable failure) {
                System.err.println("[Automix/VocalMaterial] 接料失败: " + failure.getMessage());
                return null;
            }
        }

        /**
         * 把后台算好的新计划装上：换入点、换曲线，然后照旧交给预卷与交接那两步。
         *
         * <p>装不上就整个丢掉、沿用旧接缝 —— 旧接缝再差也是今天已经验证过的行为，一个装到一半
         * 的新接缝不是。<b>例外</b>是旧接缝已经作废（播放头越过点火点，见
         * {@link #holdSeamForFreshCue}）：那时候「沿用」等于在一个任意位置当场叠起来，
         * 所以这一类只要求 {@link #STALE_REPLAN_MIN_LEAD_MILLIS} 那么点跑道。</p>
         */
        private void installReplannedPlan(ArmedTrack track, AudioPlayer activePlayer) {
            AutomixPlan fresh = track.replannedPlan;
            track.replannedPlan = null;
            AutomixPlan old = track.plan;
            // 顶住交接是为了等这一份：不管装不装得上，等都有了结论，先把位清掉。
            seamHoldUntil = 0L;
            if (fresh == null || old == null || armed != track) return;
            // 结论一样就别动：换入点要重新预卷，代价远大于「原地不动」，而原地不动正是结果。
            if (fresh.fireMillis == old.fireMillis && fresh.incomingCueMillis == old.incomingCueMillis
                    && fresh.overlapMillis == old.overlapMillis) {
                track.pairSearchEvidence = true;
                return;
            }
            if (track.preRolled) return;
            long position = (long) activePlayer.getCurrentTimeMillis();
            long preRoll = Math.min(PRE_ROLL_MILLIS, Math.max(0L, fresh.incomingCueMillis));
            // 「跑道够」上次是按旧计划判的，新计划的退场点可能更早，这里按它自己再复验一次。
            // 判据也按旧计划是否已经作废分两档：不作废时不动是安全选项，作废时不动才是危险选项。
            long requiredLead = old.fireMillis - track.preRollMillis <= position
                    ? STALE_REPLAN_MIN_LEAD_MILLIS : REPLAN_MIN_LEAD_MILLIS;
            if (position + requiredLead > fresh.fireMillis - preRoll) return;

            AudioPlayer deck = track.deck;
            try {
                // 入点换了，素材可能就不盖住新接缝了。盖不住要整个退掉再往下设深度：留着那份
                // 读不到的素材，抵消器还按在 0，交接期就变成两个人一起唱。
                if (track.vocalMaterial != null && !track.vocalMaterial
                        .covers(fresh.incomingCueMillis, fresh.overlapMillis, deck.sampleRate())) {
                    System.out.println("[Automix/VocalMaterial] 重算后的接缝出了素材窗口，退回抵消器 · "
                            + track.song.getName());
                    deck.releaseVocalMaterial();
                    track.vocalMaterial = null;
                }
                track.preRollMillis = preRoll;
                deck.setBassGainDb(fresh.incomingBassDb(0.0));
                deck.setVocalDuckDepth(fresh.incomingVocalDepth(0.0));
                deck.prepareStart(fresh.incomingCueMillis - preRoll);
                track.plan = fresh;
                if (!deck.isPrepared()) {
                    track.rearmPending = true;
                    track.rearmRetryAt = System.currentTimeMillis() + 250L;
                    track.preRolled = false;
                    track.preRollPaused = true;
                    return;
                }
            } catch (Throwable failure) {
                System.err.println("[Automix] re-cue for the re-planned handover failed for "
                        + track.song.getName() + ": " + failure.getMessage());
                track.rearmPending = true;
                track.rearmRetryAt = System.currentTimeMillis() + 250L;
                track.preRolled = false;
                track.preRollPaused = true;
                return;
            }
            track.plan = fresh;
                track.pairSearchEvidence = true;
            // 这一条在 10 ms 监督 tick 上跑：只改内存与播放牌，落盘已经在后台做完了。
            System.out.println("[Automix] 整曲包络到货，接缝重算 -> " + track.song.getName()
                    + " · 旧 fire " + old.fireMillis + "ms cue " + old.incomingCueMillis
                    + "ms → " + fresh.summary);
            DownloadDynamicIsland.showAutomixArmed(track.song.getName());
        }
        /** 独立于自动预备的用户意图。所有权发布/撤销与播放器提交共用 PLAYER_STATE_LOCK。 */
        private static final class ManualSelection {
            volatile List<Music> songs;
            final int index;
            final Music selectedSong;
            volatile long requestNanos = System.nanoTime();
            final boolean replaceQueue;
            final PlaybackSession session;
            volatile boolean naturalAdvance;
            final Quality requestedQuality = quality;
            volatile boolean deferred;
            long quietNanos = SelectionSignal.QUIET_TIME;
            boolean repeating;
            boolean cacheChecked;
            boolean coverRequested;
            ArmPreparation adoptedArm;
            PlaybackTransfer io = new PlaybackTransfer();
            CompletableFuture<File> prefetch;
            File prefetchedFile;
            volatile long queueRevision;
            FutureTask<Void> preparation;
            volatile String stage = "queue";
            volatile ArmedTrack ready;
            volatile Throwable failure;

            ManualSelection(List<Music> songs, int index, boolean replaceQueue, PlaybackSession session) {
                this(songs, index, replaceQueue, session, false);
            }

            ManualSelection(List<Music> songs, int index, boolean replaceQueue,
                            PlaybackSession session, boolean naturalAdvance) {
                this.songs = songs;
                this.index = index;
                this.selectedSong = songs.get(index);
                this.replaceQueue = replaceQueue;
                this.session = session;
                this.naturalAdvance = naturalAdvance;
            }
        }

        /** No outgoing deck yet. Keep the current queue, including duplicates and pending inserts. */
        private boolean stepDuringStartup(int direction) {
            if (playThread != this || !isAlive() || isPlaybackCancelled() || playListChanged() || doBreak
                    || awaitingPlaybackAction || MpPartyClient.inRoom() || NeteaseListenTogetherService.isActive()
                    || KuGouListenTogetherService.isActive()) return false;
            PlayThread next;
            synchronized (playNextLedger) {
                int target = QueueNavigation.manual(curIdx, songs.size(), direction, playMode);
                if (target < 0 || songs.get(target) == null) return false;
                if (pendingStartNanos != 0) {
                    curIdx = target;
                    pendingStartNanos = System.nanoTime();
                    return true;
                }
                next = new PlayThread(songs, target, 0L);
                next.setDaemon(true);
                next.pendingStartNanos = System.nanoTime();
                curIdx = target;
                playThread = next;
                dontAdd = false;
                playing.set(false);
            }
            cancelPlayback();
            next.start();
            return true;
        }

        private boolean requestManualStep(int direction) {
            synchronized (PLAYER_STATE_LOCK) {
                if (ownedPlayer == null || finishingTrack) return stepDuringStartup(direction);
                ManualSelection pending = manualSelection;
                List<Music> queue = pending == null ? songs : pending.songs;
                ManualSelection selection;
                synchronized (playNextLedger) {
                    ArmedTrack skip = manualSkipRequested ? armed : skipInFlight;
                    if (skip != null && skip.generation != generation.get()) skip = null;
                    int base = pending != null ? findQueueEntry(queue, pending.index, pending.selectedSong)
                            : skip != null && skip.queueRevision == queueRevision ? skip.index : navigationBase(queue);
                    if (base < 0) base = curIdx;
                    if (queue.isEmpty()) return false;
                    int index = QueueNavigation.manual(base, queue.size(), direction, playMode);
                    if (index < 0) return pending != null || skip != null;
                    if (queue.get(index) == null) return false;
                    selection = new ManualSelection(queue, index, pending != null && pending.replaceQueue, session);
                }
                return requestManualSelection(selection);
            }
        }

        private boolean requestManualSelection(List<Music> queue, int index, boolean replaceQueue) {
            synchronized (PLAYER_STATE_LOCK) {
                // startPlaybackList 刚创建的队列，还未发布给其他线程。
                if (index < 0 || index >= queue.size() || queue.get(index) == null) return false;
                return requestManualSelection(new ManualSelection(queue, index, replaceQueue, session, false));
            }
        }

        /** Called under the state lock. No sleeps in either playback executor. */
        private void dispatchManual(ManualSelection selection) {
            selection.deferred = false;
            if (selection.ready == null) {
                try {
                    selection.preparation = BackgroundWork.submitPlayback(() -> prepareManualSelection(selection));
                } catch (RuntimeException rejected) {
                    selection.failure = rejected;
                }
            }
        }

        private boolean requestManualSelection(ManualSelection selection) {
            synchronized (PLAYER_STATE_LOCK) {
                int index = selection.index;
                if (playThread != this || finishingTrack || awaitingPlaybackAction || MpPartyClient.inRoom()
                        || NeteaseListenTogetherService.isActive()
                        || KuGouListenTogetherService.isActive()
                        || doBreak || !isSessionUsable(session)) return false;
                AudioPlayer outgoing = ownedPlayer;
                if (outgoing == null || outgoing != player || !outgoing.isUsable()
                        || (outgoing.isPausing() && (playing.get() || !outgoing.isFinished()))) return false;

                ManualSelection pending = manualSelection;
                if (matchesRequest(pending, selection)) {
                    // A fresh playlist copy can carry new successors. Only the selected object is shared.
                    if (selection.replaceQueue) pending.songs = selection.songs;
                    return true;
                }
                boolean unresolved = pending != null && pending.failure == null && pending.ready == null;
                long interval = unresolved ? selection.requestNanos - pending.requestNanos : Long.MAX_VALUE;
                boolean burst = interval < SelectionSignal.QUIET_TIME;
                selection.repeating = interval >= 0 && interval < SelectionSignal.REPEAT_LIMIT;
                if (selection.repeating && !selection.selectedSong.isLocal() && !outgoing.isFinished()) {
                    selection.quietNanos = SelectionSignal.networkWindow(interval, pending.repeating);
                }
                CompletableFuture<File> transfer = audioPrefetch.transferring(selection.selectedSong,
                        selection.requestedQuality);
                audioPrefetch.cancel();
                ManualSelection natural = naturalSelection;
                boolean sameNatural = matchesRequest(natural, selection);
                if (sameNatural && natural.prefetch != null) {
                    transfer = natural.prefetch;
                    natural.prefetch = null;
                }
                if (sameNatural && natural.ready == null && natural.preparation != null
                        && !natural.preparation.isDone()) {
                    // Preserve the exact worker, including a download or decoder already in progress.
                    naturalSelection = null;
                    PlaybackPerformance.Count.JOINED.mark();
                    natural.requestNanos = selection.requestNanos;
                    natural.naturalAdvance = false;
                    manualSelection = natural;
                    manualSkipRequested = false;
                    BackgroundWork.promotePlayback(natural.preparation);
                    selectionSignal.signal();
                    return true;
                }
                if (sameNatural && natural.ready != null
                        && natural.ready.deck.isUsable() && natural.ready.deck.isPrepared()) {
                    // 已在 0 处预备好的普通下一首也可以直接交接，避免先关闭再取流。
                    PlaybackPerformance.Count.REUSED.mark();
                    selection.ready = natural.ready;
                    // Natural selection is always primed at zero, unlike an analyzed AUTOMIX cue.
                    selection.ready.plan = manualSelectionPlan();
                    natural.ready = null;
                }
                cancelNaturalSelection();
                cancelManualSelection();
                if (selection.ready == null && takeArmTransfer(selection)) return true;
                cancelArmPreparation();
                ArmedTrack ready = armed;
                // 另一张歌单的同一下标也可能有已预备的曲目。只转交所选对象的播放牌。
                if (selection.ready == null && ready != null && ready.index == index && ready.song == selection.selectedSong
                        && !ready.preRolled && !ready.rearmPending
                        && ready.deck != null && ready.deck.isUsable() && ready.deck.isPrepared()
                        && armStillValid(ready.generation, ready.queueRevision)) {
                    armed = null;
                    cancelTrackAnalysis(ready);
                    PlaybackPerformance.Count.REUSED.mark();
                    selection.ready = ready;
                } else {
                    synchronized (playNextLedger) { queueRevision++; }
                    if (ready != null) {
                        armed = null;
                        cancelTrackAnalysis(ready);
                        if (ready.deck != null && ready.deck != outgoing) {
                            if (ready.preRolled) {
                                ready.deck.stopForReplacement();
                                AudioPlayer.releaseLater(() -> PlaybackDeckFactory.closeQuietly(ready.deck));
                            } else releaseSilentSelection(ready);
                        }
                    }
                }
                selection.queueRevision = queueRevision;
                manualSelection = selection;
                manualSkipRequested = false;
                // Single clicks start immediately. During a burst only the final unresolved target
                // starts work after the quiet interval. A ready deck always bypasses that interval.
                if (transfer != null && selection.ready == null) {
                    selection.stage = "prefetch";
                    PlaybackPerformance.Count.JOINED.mark();
                    selection.prefetch = transfer;
                    transfer.thenRun(selectionSignal::signal);
                } else {
                    selection.deferred = burst && selection.ready == null;
                    if (!selection.deferred) dispatchManual(selection);
                }
                selectionSignal.signal();
                return true;
            }
        }

        private boolean matchesRequest(ManualSelection old, ManualSelection next) {
            return old != null && old.session == session && old.queueRevision == queueRevision
                    && old.failure == null && old.requestedQuality == next.requestedQuality
                    && old.index == next.index && old.selectedSong == next.selectedSong
                    && old.replaceQueue == next.replaceQueue && (old.songs == next.songs || next.replaceQueue);
        }

        private boolean takeArmTransfer(ManualSelection selection) {
            ArmTransfer transfer = transferableArm;
            if (transfer == null || transfer.owner != armPreparation || transfer.owner.cancelled()
                    || com.muoniumplayer.core.ncm.lxsource.LxSourceService.isLoading()
                    || transfer.song != selection.selectedSong || transfer.index != selection.index
                    || transfer.quality != selection.requestedQuality || !sameNext(transfer.revision, queueRevision)
                    || transfer.generation != session.sessionId || armed != null || selection.songs != songs) return false;
            FutureTask<Void> task = transfer.owner.transferTask();
            if (task == null || task.isDone()) return false;
            selection.queueRevision = transfer.revision;
            selection.adoptedArm = transfer.owner;
            selection.io = transfer.io;
            selection.preparation = task;
            PlaybackPerformance.Count.JOINED.mark();
            selection.stage = "transfer";
            manualSelection = selection;
            manualSkipRequested = false;
            armPreparation = null;
            transferableArm = null;
            arming = false;
            BackgroundWork.promotePlayback(task);
            selectionSignal.signal();
            return true;
        }

        private boolean manualSelectionCurrent(ManualSelection selection) {
            return manualSelection == selection && !Thread.currentThread().isInterrupted()
                    && isSessionUsable(selection.session);
        }

        private boolean naturalSelectionCurrent(ManualSelection selection) {
            return naturalSelection == selection && !Thread.currentThread().isInterrupted()
                    && isSessionUsable(selection.session)
                    && sameNext(selection.queueRevision, queueRevision);
        }

        private void prepareManualSelection(ManualSelection selection) {
            prepareSelectionDeck(selection, false);
        }

        private void prepareNaturalSelection(ManualSelection selection) {
            prepareSelectionDeck(selection, true);
        }

        private void prepareSelectionDeck(ManualSelection selection, boolean natural) {
            AudioPlayer deck = null;
            Music song = selection.selectedSong;
            try (var binding = selection.io.bind()) {
                if (!selectionCurrent(selection, natural)) return;
                File prefetched = selection.prefetchedFile;
                if (prefetched != null) {
                    File raw = quality == selection.requestedQuality && !MediaStorage.memoryOnly()
                            ? PlaybackWarmup.cachedAudioFileFor(song) : null;
                    if (raw == null || !prefetched.equals(AudioCacheFiles.getDecodedWavFile(raw))
                            || !AudioCacheFiles.isReusableDecodedWavFast(raw, prefetched)) prefetched = null;
                }
                if (prefetched == null && !selection.cacheChecked) {
                    selection.stage = "cache";
                    CachedStart cached = CachedStart.find(song);
                    if (!selectionCurrent(selection, natural)) return;
                    if (cached != null) prefetched = cached.file();
                    else if (!natural && selection.quietNanos > SelectionSignal.QUIET_TIME
                            && System.nanoTime() - selection.requestNanos < selection.quietNanos) {
                        synchronized (PLAYER_STATE_LOCK) {
                            if (!manualSelectionCurrent(selection)) return;
                            // Return this worker to the pool. The owner tick dispatches the remaining URL stage.
                            selection.cacheChecked = true;
                            selection.stage = "repeat";
                            selection.preparation = null;
                            selection.deferred = true;
                            selectionSignal.signal();
                            return;
                        }
                    }
                }
                selection.stage = "url";
                Tuple<String, String> url = prefetched == null ? song.getPlayUrl() : null;
                if (!selectionCurrent(selection, natural)) return;
                // A cache eviction between probe and open must still get the normal provider attempt.
                for (int attempt = prefetched == null ? 0 : -1; attempt < 2; attempt++) {
                    Throwable streamFailure = null;
                    if (url != null || prefetched != null) {
                        try {
                            File file = prefetched;
                            prefetched = null;
                            selection.stage = "stream";
                            boolean preload = natural && selection.naturalAdvance;
                            if (file == null && (!preload || MediaStorage.memoryOnly())) {
                                deck = PlaybackDeckFactory.tryProgressivePlayer(url, song, preload, startOffsetMillis);
                            }
                            if (!selectionCurrent(selection, natural)) return;
                            if (deck == null) {
                                selection.stage = "download/decode";
                                if (file == null) file = PlaybackDeckFactory.getMusicFile(url, song);
                                if (!selectionCurrent(selection, natural)) return;
                                deck = new AudioPlayer(file);
                            }
                            if (!selectionCurrent(selection, natural)) return;
                            deck.setTrackName(trackDisplayName(song, file));
                            deck.setVolume(CloudMusic.getVolume());
                            applyPlaybackSpeedTo(deck);
                            deck.setFadeGain(0f);
                            long duration = (long) deck.getTotalTimeMillis();
                            if (!deck.isProgressive()) song.applyDecodedDuration(duration);
                            if (!selectionCurrent(selection, natural)) return;
                            if (!deck.isProgressive() && (CrossSourceSwitcher.isIncompleteStream(song.getDuration(), duration)
                                    || (song.durationCameFromDecoder()
                                    && CrossSourceSwitcher.isDecoderBackedShortStream(song.getDuration(), duration)))) {
                                if (!CrossSourceSwitcher.canAutoSwitch(song) && song.isQishui()) {
                                    song.setQishuiTrialResolve(true);
                                } else {
                                    PlaybackDeckFactory.closeQuietly(deck);
                                    deck = null;
                                    AudioCacheFiles.invalidatePlayableAudio(file);
                                    throw new IllegalStateException(trialFailureReason(song));
                                }
                            }
                            selection.stage = "prepare";
                            ArmedTrack ready = prepareSelectionStart(selection, natural && selection.naturalAdvance, song, file, deck);
                            synchronized (PLAYER_STATE_LOCK) {
                                if (!selectionCurrent(selection, natural)) return;
                                if (natural && !selection.naturalAdvance) ready.plan = manualSelectionPlan();
                                selection.ready = ready;
                                if (attempt > 0) PlaybackPerformance.Count.SOURCE_RECOVERED.mark();
                                long took = System.nanoTime() - selection.requestNanos;
                                PlaybackPerformance.Metric.PREPARE.add(took);
                                recentPreparationMillis = took / 1_000_000L;
                                if (selection.naturalAdvance) PlaybackPerformance.Count.PREPARED.mark();
                                selection.preparation = null;
                                deck = null;
                                selectionSignal.signal();
                            }
                            return;
                        } catch (Throwable failure) {
                            PlaybackDeckFactory.closeQuietly(deck);
                            deck = null;
                            streamFailure = failure;
                        }
                    }
                    if (!selectionCurrent(selection, natural)) return;
                    if (attempt < 0) {
                        selection.stage = "url";
                        url = song.getPlayUrl();
                        if (!selectionCurrent(selection, natural)) return;
                        continue;
                    }
                    selection.stage = "fallback";
                    CrossSourceSwitcher.Match replacement = null;
                    AccessDenied denied = url == null ? accessFailure(song) : null;
                    if (attempt == 0 && !com.muoniumplayer.core.ncm.lxsource.LxSourceService.isLoading()) {
                        replacement = CrossSourceSwitcher.resolveMissingStream(song, selection.requestedQuality,
                                () -> selectionCurrent(selection, natural) && selection.requestedQuality == quality);
                        if (replacement == null && !selection.naturalAdvance && selectionCurrent(selection, natural)
                                && CrossSourceSwitcher.canAdoptQueued(song)) {
                            replacement = CrossSourceSwitcher.retryWithQueuedStandIn(selection.songs, selection.index, song,
                                    () -> selectionCurrent(selection, natural) && selection.requestedQuality == quality);
                        }
                    } else if (attempt == 1 && selectionCurrent(selection, natural)) {
                        CrossSourceSwitcher.expireKnownReplacement(selection.selectedSong, song);
                    }
                    if (replacement == null) {
                        if (streamFailure != null) throw streamFailure;
                        if (denied != null) throw denied;
                        if (song.isKuGou()) throw new KuGouNoStream(song.kuGouPlaybackFailureHint());
                        throw new IllegalStateException("没有可用音频源");
                    }
                    if (!selectionCurrent(selection, natural)) return;
                    if (CrossSourceSwitcher.manualSwitchInFlight(song)
                            || selection.requestedQuality != quality) throw new CancellationException();
                    song = replacement.music;
                    url = replacement.url;
                }
            } catch (Throwable failure) {
                synchronized (PLAYER_STATE_LOCK) {
                    if (selectionCurrent(selection, natural)) {
                        PlaybackPerformance.Count.FAILED.mark();
                        selection.failure = failure;
                        selectionSignal.signal();
                    }
                }
            } finally {
                PlaybackDeckFactory.closeQuietly(deck);
            }
        }

        private ArmedTrack prepareSelectionStart(ManualSelection selection, boolean natural,
                                                 Music song, File file, AudioPlayer deck) {
            if (!natural && AutomixSettings.isEnabled()) {
                deck.enableManualTransitionProcessing();
            }
            deck.prepareStart(0f);
            if (!deck.isUsable() || !deck.isPrepared()) {
                throw new IllegalStateException("音频解码或播放预备失败");
            }
            ArmedTrack ready = new ArmedTrack(song, file, deck, selection.index,
                    generation.get(), selection.queueRevision);
            ready.plan = natural ? AutomixPlan.naturalQuickMix(NATURAL_QUICK_MIX_MILLIS)
                    : manualSelectionPlan();
            return ready;
        }

        private boolean selectionCurrent(ManualSelection selection, boolean natural) {
            if (!natural) return selection.failure == null && manualSelectionCurrent(selection);
            // Serialize the ownership check with promotion, including the instant between the two slots.
            synchronized (PLAYER_STATE_LOCK) {
                return selection.failure == null && (selection.naturalAdvance
                        ? naturalSelectionCurrent(selection) : manualSelectionCurrent(selection));
            }
        }

        /** 固定短频谱交接：从歌曲开头起播，轻量 EQ，不等待分析、变速或移调。 */
        private static AutomixPlan manualSelectionPlan() {
            return AutomixPlan.manualQuickMix(MANUAL_SKIP_FADE_MILLIS);
        }

        private boolean tryNaturalSelectionHandover(AudioPlayer outgoing, ManualSelection selection) {
            if (selection == null || selection.requestedQuality != quality) return false;
            ArmedTrack track = selection.ready;
            if (!selection.naturalAdvance || naturalSelection != selection || automixPlayback.isActive()
                    || manualSelection != null || (selection.queueRevision != queueRevision && !sameNext(selection.queueRevision, queueRevision))
                    || peekNextIndex() != selection.index || !isSessionUsable(selection.session)) return false;
            if (track == null || track.deck == null || !track.deck.isPrepared()) return false;
            return performAutomixHandover(outgoing, track, NATURAL_QUICK_MIX_MILLIS, selection);
        }

        private void cancelNaturalSelection() {
            synchronized (PLAYER_STATE_LOCK) {
                ManualSelection selection = naturalSelection;
                naturalSelection = null;
                if (selection == null) return;
                PlaybackPerformance.Count.CANCELLED.mark();
                selection.io.cancel();
                if (selection.prefetch != null) selection.prefetch.cancel(false);
                if (selection.preparation != null) selection.preparation.cancel(true);
                ArmedTrack ready = selection.ready;
                selection.ready = null;
                if (ready != null && ready.deck != ownedPlayer && ready.deck != player) releaseSilentSelection(ready);
            }
        }

        private boolean tryManualSelectionHandover(AudioPlayer outgoing) {
            ManualSelection selection;
            synchronized (PLAYER_STATE_LOCK) {
                selection = manualSelection;
                if (selection == null) return false;
                checkPreparation(selection);
                if (armed != null || armPreparation != null) cancelArmedTrack();
            }
            if (selection.failure != null) return false;
            // Start the audio immediately. Only speculative artwork waits out key-repeat bursts.
            // A ready deck always requests its artwork during handover.
            if (!selection.deferred && !selection.coverRequested && selection.ready == null
                    && System.nanoTime() - selection.requestNanos >= selection.quietNanos
                    && manualSelectionCurrent(selection)) {
                selection.coverRequested = true;
                try {
                    MusicCoverService.preloadSelection(selection.selectedSong, () -> manualSelection == selection);
                } catch (RuntimeException failure) {
                    System.err.println("[Music] 手动切歌封面预取失败: " + failure);
                }
            }
            ArmedTrack track = selection.ready;
            if (track == null || track.deck == null || !track.deck.isPrepared()) return false;
            if (outgoing.isPausing() && !outgoing.isFinished()) return false;
            // Only shorten plain repeated skips. Keep analyzed transitions and manual DSP intact.
            long fade = selection.repeating && !AutomixSettings.isEnabled()
                    ? 180L : MANUAL_SKIP_FADE_MILLIS;
            return performAutomixHandover(outgoing, track, fade, selection);
        }

        private void cancelManualSelection() {
            synchronized (PLAYER_STATE_LOCK) {
                ManualSelection selection = manualSelection;
                manualSelection = null;
                if (selection == null) return;
                if (selection.deferred) PlaybackPerformance.Count.MERGED.mark();
                PlaybackPerformance.Count.CANCELLED.mark();
                selection.io.cancel();
                if (selection.prefetch != null) selection.prefetch.cancel(false);
                if (selection.preparation != null) selection.preparation.cancel(true);
                ArmedTrack ready = selection.ready;
                selection.ready = null;
                if (ready != null && ready.deck != ownedPlayer && ready.deck != player) releaseSilentSelection(ready);
            }
        }

        // A claimed deck has already been removed from selection.ready. These candidates never started.
        private void releaseSilentSelection(ArmedTrack ready) {
            AudioPlayer.releaseLater(() -> {
                ready.deck.stopForReplacement();
                PlaybackDeckFactory.closeQuietly(ready.deck);
            });
        }

        /**
         * 用户按下的"下一首"能否由已预备的播放牌来服务，而不是走常规的
         * 关闭/解析/下载/解码切换流程。本方法从界面线程调用，因此它只检查状态并置位标志——
         * 这里不触碰 {@code player}、{@code session} 或队列。
         *
         * @return 该请求是否被接受；{@code false} 表示调用方必须按常规方式切换
         */
        boolean requestManualSkip() {
            if (doBreak || isPlaybackCancelled() || !isSessionUsable(session)) return false;
            // 已经请求过了；待处理请求将在下一个 tick 被服务。
            if (finishingTrack || manualSkipRequested || manualSelection != null || skipInFlight != null) return false;
            synchronized (playNextLedger) {
                if (navigationBase(songs) != curIdx) return false;
            }
            if (MpPartyClient.inRoom() || NeteaseListenTogetherService.isActive()
                    || KuGouListenTogetherService.isActive()) return false;
            // 混音仍在进行。现在提升第三个播放牌会让两首曲目与新的一首同时可闻，
            // 因此这次切换必须走常规的硬切。
            if (automixPlayback.isActive()) return false;

            AudioPlayer active = ownedPlayer;
            if (active == null || !active.isUsable() || active.isFinished() || active.isPausing()) return false;

            ArmedTrack track = armed;
            if (track == null || track.plan == null || track.deck == null || !track.deck.isUsable()
                    || !track.deck.isPrepared() || track.rearmPending) return false;
            if (!armStillValid(track.generation, track.queueRevision)) return false;
            // 已预卷的 deck 从预卷那一刻起就在静音地往前放，而预卷时刻是按
            // plan.fireMillis 算的（见 maybePreRollArmedDeck）。手动切歌忽略 fireMillis、
            // 立刻就要接缝，于是进场曲目会从 cue 点之后若干秒才出声 —— 预卷得越早，
            // 被吃掉的开头越多。这种 deck 只能走普通切歌重新定位，不能拿来做无缝交接。
            //
            // 注意这里只拦手动切歌：自动路径恰好等到 fireMillis，preRolled 正是它想要的状态。
            if (track.preRolled) return false;
            // 已解码的播放牌必须恰好是队列当前预测的那首曲目，否则手动
            // “next” 落到的歌曲会与普通切换本来要播放的那首不同。
            if (track.index != peekNextIndex()) return false;

            manualSkipRequested = true;
            selectionSignal.signal();
            return true;
        }

        /**
         * 一起听房间的换歌帧要求立即交叠交接：置位，由本线程的 10 ms 监督 tick 消费。
         *
         * <p>只有「房间模式下预备出来的那一首」才认这个请求 —— 本机自己的歌单不该被房间帧
         * 提前拿走。不满足时返回 false，{@code MpPlayback} 随后照常走普通起播（硬切），
         * 也就是房间没开交叠、或下一首还没解码完时的行为。</p>
         */
        private boolean requestRoomHandover() {
            ArmedTrack track = armed;
            if (track == null || track.plan == null || !track.roomMode || track.rearmPending
                    || track.deck == null || !track.deck.isPrepared()) return false;
            if (!armStillValid(track.generation, track.queueRevision)) return false;
            roomHandoverRequested = true;
            return true;
        }
        /** 一起听保护窗复用执行器的暂停时钟。 */
        long blendRemainingMillis() {
            return automixPlayback.remainingMillis();
        }

        /**
         * 处理待处理的手动跳过。与自动路径不同，这里会忽略 {@code plan.fireMillis}：
         * 用户要求立即离开当前曲目，因此接缝在本 tick 发生，使用较短的
         * 渐变，而不是在计划的小节线处。
         */
        private boolean tryManualNextHandover(AudioPlayer activePlayer) {
            if (!manualSkipRequested) return false;
            ArmedTrack track;
            synchronized (PLAYER_STATE_LOCK) {
                if (!manualSkipRequested || manualSelection != null) return false;
                if (activePlayer != null && activePlayer.isPausing() && !activePlayer.isFinished()) return false;
                track = armed;
                skipInFlight = track;
                manualSkipRequested = false;
            }
            try {
                return handOverManualSkip(activePlayer, track);
            } finally {
                synchronized (PLAYER_STATE_LOCK) {
                    skipInFlight = null;
                }
            }
        }

        private boolean handOverManualSkip(AudioPlayer activePlayer, ArmedTrack track) {
            boolean usable = activePlayer != null && activePlayer.isUsable() && !activePlayer.isFinished()
                    && !activePlayer.isPausing()
                    && track != null && track.plan != null && track.deck != null
                    && track.deck.isPrepared() && !track.rearmPending
                    && armStillValid(track.generation, track.queueRevision)
                    && track.index >= 0 && track.index < playList.size();
            if (!usable) {
                // 自从请求发出后这几毫秒内，播放牌已经消失了。用户仍然按了
                // “next”，因此回退到普通切换，而不是什么都不做。
                synchronized (PLAYER_STATE_LOCK) {
                    if (manualSelection != null) return false;
                    cancelArmedTrack();
                }
                performOrdinaryNextAfterFailedHandover();
                return false;
            }

            if (!performAutomixHandover(activePlayer, track, MANUAL_SKIP_FADE_MILLIS)) {
                synchronized (PLAYER_STATE_LOCK) {
                    if (manualSelection != null) return false;
                    if (armed == track && activePlayer.isPausing()) {
                        manualSkipRequested = true;
                        return false;
                    }
                }
                performOrdinaryNextAfterFailedHandover();
                return false;
            }
            return true;
        }

        /**
         * 原始的手动切换路径，在无缝切换路径无法使用时由播放线程运行。
         * 与 {@link CloudMusic#next()} 在没有任何预备时的行为完全相同：归属
         * 正在退出的曲目，将索引标记为被播放器控件修改，并关闭播放器，使
         * 监督循环开始下一首曲目。
         */
        private void performOrdinaryNextAfterFailedHandover() {
            if (doBreak || isPlaybackCancelled() || !isSessionUsable(session) || manualSelection != null) return;
            stepLocal(1, this);
        }

        /**
         * 一旦退出曲目到达计划点就触发交接；如果它已经结束则立即触发
         * （较晚的预备仍然胜过静默空隙）。
         */
        private boolean tryAutomixHandover(AudioPlayer activePlayer) {
            ArmedTrack track = armed;
            if (track == null || track.plan == null || activePlayer == null
                    || track.rearmPending || track.deck == null || !track.deck.isPrepared()) return false;
            if (!armStillValid(track.generation, track.queueRevision)) {
                cancelArmedTrack();
                return false;
            }
            if (track.index < 0 || track.index >= playList.size()) {
                cancelArmedTrack();
                return false;
            }
            long position = (long) activePlayer.getCurrentTimeMillis();
            boolean ended = activePlayer.isFinished() || !playing.get();
            // 暂停中的曲目不得交接：进入的播放牌会自行开始发声
            // 而界面仍显示播放处于暂停状态。
            if (!ended && activePlayer.isPausing()) return false;
            // 一起听房间：服务端的换歌帧就是交叠起点。各端本地位置与房间时钟之间有几十毫秒
            // 抖动，按本地位置推算会让「帧先到还是本机先到」变成掷硬币 —— 而帧先到的那一刻这
            // 里还没触发，随后那记 S_PLAY 会把刚叠上的尾巴整段掐掉。所以帧到了就立刻交接。
            boolean byRoomFrame = track.roomMode && roomHandoverRequested;
            if (byRoomFrame) roomHandoverRequested = false;
            if (!byRoomFrame && !ended && position < track.plan.fireMillis) return false;
            return performAutomixHandover(activePlayer, track);
        }

        /**
         * 本帧该画在进度条上的接缝位置，没有则 {@code null}。渲染线程每帧调一次
         * （经 {@link CloudMusic#automixCueNow()}）。
         *
         * <p>两个来源、两种归属，顺序不能反：交接<b>已经发生</b>时进度条显示的是进场那一首，
         * 位置只能取计划的 {@code incomingCueMillis}；还没交接时进度条是出场曲的，取
         * {@code fireMillis}。先问 {@code automixPlayback.current()} 也正是这个意思——交接一旦开始，
         * {@code currentlyPlaying} 就已经换成新歌了。</p>
         *
         * <p>读的全是 {@code volatile} 引用与 {@code final} 字段，不加锁也不写任何东西：
         * 计划由预备线程与播放线程换手的规矩（见 {@link #installReplannedPlan}）不归这里管，
         * 界面只可能被滞后一帧看见，不可能看见半个计划。</p>
         */
        private AutomixCueMarker automixCueView() {
            AutomixTransitionEngine.Transition<AudioPlayer> fade = automixPlayback.current();
            if (fade != null) {
                long duration = deckDurationMillis(fade.incoming());
                if (duration <= 0L) return null;
                return new AutomixCueMarker(fade.plan().incomingCueMillis,
                        fade.plan().incomingCueMillis + fade.overlapMillis(), duration, true);
            }
            ArmedTrack track = armed;
            if (track == null || track.plan == null) return null;
            // 预备已经作废（换了一首、队列动了、播放换了世代）就别预报：那份计划描述的
            // 是一次不会发生的交接。判据与预卷与点火用的是同一条，不另立一套。
            if (!armStillValid(track.generation, track.queueRevision)) return null;
            long duration = deckDurationMillis(ownedPlayer);
            if (duration <= 0L) return null;
            AutomixPlan plan = track.plan;
            return new AutomixCueMarker(plan.fireMillis,
                    plan.fireMillis + plan.overlapMillis, duration, false);
        }

        /** 这张牌已知的总时长，毫秒；牌不可用或时长还没落地时为 0。 */
        private static long deckDurationMillis(AudioPlayer deck) {
            AudioPlayer active = deck;
            if (active == null || !active.isUsable()) return 0L;
            long duration = Math.round(active.getTotalTimeMillis());
            return duration > 0L ? duration : 0L;
        }

        private boolean performAutomixHandover(AudioPlayer outgoing, ArmedTrack track) {
            return performAutomixHandover(outgoing, track, 0L);
        }

        /**
         * @param overlapOverrideMillis 用于替代计划重叠的渐变，或传 {@code 0} 以保留
         *                              计划自身的长度。用户按下的“next”会覆盖它：
         *                              计划的混音以小节为单位衡量，在响应按钮
         *                              按下时会显得迟缓。
         */
        private boolean performAutomixHandover(AudioPlayer outgoing, ArmedTrack track,
                                               long overlapOverrideMillis) {
            return performAutomixHandover(outgoing, track, overlapOverrideMillis, null);
        }

        /** 取走预备牌，锁外准备，锁内复核并起播，最后由监督线程发布界面和历史事件。 */
        private boolean performAutomixHandover(AudioPlayer outgoing, ArmedTrack track,
                                               long overlapOverrideMillis, ManualSelection selection) {
            // 从预备槽取走到新播放器发布之间，客户端仍可识别正在交接的同一个候选。
            if (selection == null || selection.naturalAdvance) incomingForHandover = track.deck;
            try {
                return completeHandover(outgoing, track, overlapOverrideMillis, selection);
            } finally {
                incomingForHandover = null;
            }
        }

        private boolean completeHandover(AudioPlayer outgoing, ArmedTrack track,
                                         long overlapOverrideMillis, ManualSelection selection) {
            AudioPlayer incoming = track.deck;
            if (incoming == null) return false;
            if (!claimHandover(track, selection)) return false;
            cancelTrackAnalysis(track);
            boolean natural = selection != null && selection.naturalAdvance;
            AutomixHandover handover;
            boolean prepared;
            try {
                long remaining = Math.max(0L, (long) outgoing.getTotalTimeMillis()
                        - (long) outgoing.getCurrentTimeMillis());
                handover = AutomixHandover.resolve(track.plan, overlapOverrideMillis, natural,
                        AutomixSettings.isEnabled(), !outgoing.isUsable() || outgoing.isFinished(), remaining);
                prepared = handover.prepare(incoming);
            } catch (RuntimeException failure) {
                return rejectHandover(track, selection, failure);
            }
            if (!prepared) return rejectHandover(track, selection, null);
            AutomixPlan plan = handover.plan();
            long effectiveOverlap = handover.overlapMillis();
            PlayList previousPlaylist;
            Music previousSong;
            PlaybackSession nextSession;
            synchronized (PLAYER_STATE_LOCK) {
                boolean selectionOwnerValid = selection == null
                        ? manualSelection == null
                        : selection.naturalAdvance ? naturalSelection == selection
                        : manualSelection == selection;
                if (!isSessionUsable(session) || ownedPlayer != outgoing || !selectionOwnerValid
                        || selection != null && selection.session != session) {
                    return rejectHandover(track, selection, null);
                }
                if (outgoing.isPausing() && !outgoing.isFinished() && playing.get()) {
                    // 准备期间按下暂停。归还预备牌，恢复播放后可重新核验并交接。
                    if (selection != null) selection.ready = track;
                    else armed = track;
                    return false;
                }
                if (!natural) cancelNaturalSelection();
                synchronized (playNextLedger) {
                    int target = handoverIndex(track, selection);
                    if (target < 0) return rejectHandover(track, selection, null);
                    try {
                        if (!handover.start(outgoing, incoming, track.preRolled, track.preRollPaused)) {
                            return rejectHandover(track, selection, null);
                        }
                    } catch (RuntimeException failure) {
                        return rejectHandover(track, selection, failure);
                    }
                    // 起播成功才允许关闭前一次淡出、变更队列与推进会话。
                    if (selection != null) finishAutomixFade();
                    if (selection != null && handover.processing()) outgoing.enableManualTransitionProcessing();
                    previousPlaylist = dontAdd ? null : playedFrom;
                    previousSong = curIdx >= 0 && curIdx < playList.size() ? playList.get(curIdx) : null;
                    commitQueuePosition(track, selection, target);
                }
                nextSession = publishActiveDeck(outgoing, incoming, track, selection, plan, effectiveOverlap);
            }

            // 统计可能首次读取文件，不能占用播放控制锁或待播账本。
            boolean direct = effectiveOverlap == 0L;
            if (selection != null) {
                long ended = direct && outgoing.player != null ? outgoing.player.lastEndNanos() : 0L;
                performance.begin(natural ? PlaybackPerformance.Metric.GAP : PlaybackPerformance.Metric.SWITCH,
                        selection.requestNanos, ended);
            } else performance.begin(null, 0L, 0L);
            try {
                AutomixHandover.finishOutgoing(outgoing, previousPlaylist, previousSong);
            } finally {
                if (direct) AudioPlayer.releaseLater(() -> releaseFadedDeck(outgoing));
            }
            if (isSessionUsable(nextSession) && ownedPlayer == incoming) {
                publishHandover(track, nextSession, selection, handover);
            }
            return true;
        }

        private boolean claimHandover(ArmedTrack track, ManualSelection selection) {
            // 从已预备槽取走所有权。即使准备期间用户切换目标，取消方也不能同时关闭同一播放牌。
            synchronized (PLAYER_STATE_LOCK) {
                if (selection == null) {
                    if (armed != track) return false;
                    armed = null;
                } else {
                    if (selection.ready != track || (selection.naturalAdvance
                            ? naturalSelection != selection : manualSelection != selection)) return false;
                    selection.ready = null;
                }
                seamHoldUntil = 0L;
            }
            return true;
        }

        /** 调用方持有播放状态锁和待播账本锁。 */
        private void commitQueuePosition(ArmedTrack track, ManualSelection selection, int target) {
            if (selection != null) {
                if (selection.naturalAdvance) {
                    naturalSelection = null;
                    schedule.naturalAccepted();
                } else {
                    manualSelection = null;
                }
                // 只有交接成功才更新原行徽标与配对信息，切歌取消或解码失败要保留原行。
                if (selection.selectedSong != track.song) {
                    CrossSourceSwitcher.propagateUnblockLabel(selection.selectedSong, track.song);
                }
                if (selection.replaceQueue) {
                    songs = selection.songs;
                    installQueue(songs, target);
                } else {
                    playNextLedger.replacePendingIdentity(selection.selectedSong, track.song);
                }
                if (songs instanceof PlaybackQueue owned) owned.replaceSlot(target, track.song);
                else songs.set(target, track.song);
                dontAdd = false;
            }
            curIdx = target;
            currentlyPlaying = track.song;
            PlaybackQueueEdits.noteQueuedTrackStarted(track.song);
        }

        /** 在播放状态锁内一次发布交接后的会话和两路播放牌。 */
        private PlaybackSession publishActiveDeck(AudioPlayer outgoing, AudioPlayer incoming, ArmedTrack track,
                                                  ManualSelection selection, AutomixPlan plan, long effectiveOverlap) {
            // 无缝交接是独立起播路径，色板必须在这里自己发布一次：它不经过
            // prepareAndPlaySong，而下一首的封面通常已经被 preloadNextCover 提过
            // （纹理在、色板也在），loadMusicCover 会整条跳过 —— 不发布就整首沿用
            // 上一首的封面取色。这就是「主动切歌后第一首跟着上一首变色」的病根。
            publishCoverColors(track.song);
            if (track.song.isKuGou() && PlaybackDeckFactory.isKuGouRecoveryFile(track.file)) {
                track.song.setPlaybackQuality(Music.PlaybackQuality.STANDARD);
            }
            PlaybackSession nextSession = CloudMusic.beginNewSession(track.song);
            islandRequestNanos = selection == null ? System.nanoTime() : selection.requestNanos;
            islandRequestSession = nextSession.sessionId;
            session = nextSession;
            nextSession.player = incoming;
            nextSession.audioActive = true;
            player = incoming;
            ownedPlayer = incoming;
            if (effectiveOverlap > 0L) {
                fadingOutPlayer = outgoing;
                automixPlayback.start(outgoing, incoming, plan, effectiveOverlap);
            } else {
                fadingOutPlayer = null;
                PlaybackPerformance.Count.DIRECT.mark();
            }
            playing.set(true);
            return nextSession;
        }

        private void publishHandover(ArmedTrack track, PlaybackSession nextSession,
                                     ManualSelection selection, AutomixHandover handover) {
            AudioPlayer incoming = track.deck;
            AutomixPlan plan = handover.plan();
            long effectiveOverlap = handover.overlapMillis();
            // 在封面、歌词与上报工作之前对齐视觉时钟；UI 不等待这些异步内容。
            boolean curveAnimation = AutomixSettings.getTransitionAnimationStyle()
                    == AutomixSettings.TransitionAnimationStyle.CURVE;
            if (AutomixSettings.isTransitionAnimationEnabled()
                    && (effectiveOverlap >= 5_000L || curveAnimation
                    && effectiveOverlap >= AutomixTransitionAnimation.MIN_ISLAND_DURATION_MILLIS)) {
                if (curveAnimation || AutomixSettings.isFoliaEngine() && plan.style != null
                        && plan.style != FoliaTransitionStyle.PLAIN_BLEND) {
                    AutomixTransitionCurve curve = AutomixTransitionCurve.from(plan);
                    AutomixTransitionAnimation.start(effectiveOverlap, curve.crossover(),
                            plan.animationPeriodMillis, curve);
                } else if (!AutomixSettings.isFoliaEngine()) {
                    DownloadDynamicIsland.showAutomixHandover(track.song.getName());
                }
            }

            final AudioPlayer callbackPlayer = incoming;
            final PlaybackSession callbackSession = nextSession;
            incoming.setAfterPlayed(() -> {
                if (ownedPlayer == callbackPlayer && isSessionUsable(callbackSession)) {
                    if (callbackPlayer.progressiveFailure() != null) {
                        DownloadDynamicIsland.showPlaybackFailure(track.song.getName(), "音频下载中断");
                    }
                    this.notifyWaitLock();
                }
            });

            loadMusicCover(track.song);
            loadDynamicMusicCover(track.song);
            loadLyric(track.song, nextSession, track.file);
            // 手动切歌不等分析；已出声后才为后续自动交接异步预热。
            if (selection != null && !selection.naturalAdvance) warmPairSearchEnvelope(incoming);
            NeteasePlaybackHistoryReporter.start(track.song, currentPlaylistContext, incoming);
            KuGouPlaybackReporter.start(track.song, incoming);
            QishuiPlaybackReporter.start(track.song, currentPlaylistContext);
            ListeningStats.start(track.song, incoming);
            // 无缝交接同样是"一首 FM 曲目开始出声"，面板与预备标记都要跟着走。
            if (personalFmActive) PersonalFmManager.noteFmTrackStarted(track.song);
        }

        /** 在队列锁内重查目标，不能把旧下标套到用户刚刚调整的列表上。 */
        private int handoverIndex(ArmedTrack track, ManualSelection selection) {
            if (selection == null) {
                return track.queueRevision == queueRevision && track.generation == generation.get()
                        && track.index >= 0 && track.index < songs.size() ? track.index : -1;
            }
            if (selection.naturalAdvance) {
                return sameNext(selection.queueRevision, queueRevision) && selection.songs == songs
                        && peekNextIndex() == selection.index && selection.index >= 0 && selection.index < songs.size()
                        && songs.get(selection.index) == selection.selectedSong ? selection.index : -1;
            }
            List<Music> queue = selection.replaceQueue ? selection.songs : songs;
            int index = findQueueEntry(queue, selection.index, selection.selectedSong);
            if (index < 0 && track.song.isCrossSourcePeerOf(selection.selectedSong)) {
                index = findQueueEntry(queue, selection.index, track.song);
            }
            return index;
        }

        /** 只回收本次取走的牌。用户在准备期间发起的新请求必须保留。 */
        private boolean rejectHandover(ArmedTrack track, ManualSelection selection, RuntimeException failure) {
            synchronized (PLAYER_STATE_LOCK) {
                if (selection != null && selection == manualSelection) {
                    manualSelection = null;
                    DownloadDynamicIsland.showPlaybackFailure(selection.selectedSong.getName(), "新歌启动失败，保留原曲");
                } else if (selection != null && selection == naturalSelection) {
                    naturalSelection = null;
                    schedule.deferNatural(System.currentTimeMillis());
                }
                if (track.deck != ownedPlayer && track.deck != player) PlaybackDeckFactory.closeQuietly(track.deck);
            }
            if (failure != null) System.err.println("[Automix] handover failed: " + failure);
            return false;
        }

        /** 宿主只处理动画归属，曲线收尾与音频任务撤销由执行器负责。 */
        private void finishAutomixFade() {
            if (playThread == this) AutomixTransitionAnimation.cancel();
            automixPlayback.finish(ownedPlayer);
        }

        private void releaseFadedDeck(AudioPlayer deck) {
            if (deck == null) return;
            synchronized (PLAYER_STATE_LOCK) {
                if (fadingOutPlayer == deck) fadingOutPlayer = null;
                // 被一个与本次渐变竞争的切换提升为活跃播放器：不归我们负责关闭。
                if (deck == ownedPlayer || deck == CloudMusic.player) {
                    // 但它必须被拉平，否则它会带着混音的低音切除继续播放
                    // 并在曲目剩余部分保持被扭曲的 tempo。
                    deck.resetAutomixProcessing();
                    return;
                }
            }
            PlaybackDeckFactory.closeQuietly(deck);
        }

        /** 丢弃一个从未触发的 arm（预备），释放其已解码的采样。 */
        private void cancelArmedTrack() {
            cancelArmPreparation();
            ArmedTrack track = armed;
            armed = null;
            cancelTrackAnalysis(track);
            // 已没有可交接的对象，因此一个挂起的手动请求只能回退到
            // 普通切换，而不是等待一个已不复存在的播放牌。
            manualSkipRequested = false;
            // 房间换歌请求同理：它只对「当时那一张」播放牌有意义。
            roomHandoverRequested = false;
            // 顶住交接等的是「这一张牌的新接缝」：牌没了，等也没有意义，立刻放行。
            seamHoldUntil = 0L;
            if (track == null || track.deck == null) return;
            if (track.deck == ownedPlayer || track.deck == CloudMusic.player) return;
            PlaybackDeckFactory.closeQuietly(track.deck);
        }


        private void loadMusicCover(Music song) {
            CloudMusic.loadMusicCover(song);
        }

        private void updateCurIdx() {
            if (!personalFmActive) notePlaybackEvent();
            synchronized (playNextLedger) {
                if (playThread != this || playListChanged() || isPlaybackCancelled()) return;
                var step = QueueNavigation.finish(curIdx, songs.size(), playMode, personalFmActive,
                        playMode == PlayMode.LoopSingle && hasQueuedNext(), dontAdd);
                dontAdd = false;
                if (step.shuffle()) reshuffleRandomQueueForNextCycle(songs);
                curIdx = step.index();
                if (step.newCycle()) clearQueuedNext();
            }
        }

        private void sleep(int millis) {
            try {
                Thread.sleep(millis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    public static void loadMusicCover(Music music) {
        loadMusicCover(music, false);
    }

    public static void loadMusicCover(Music music, boolean forceReload) {
        MusicCoverService.loadMusicCover(music, forceReload);
    }

    public static void loadDynamicMusicCover(Music music) {
        MusicCoverService.loadDynamicMusicCover(music);
    }

    /**
     * 渲染层用这个决定绑哪张封面:动态封面(网易云 MP4 抽帧)就绪时用它,否则用传入的静态封面。
     * 只有正在播放的曲目会有动态封面,歌单缩略图始终走静态图。
     */
    public static Location preferredCoverLocation(Music music, Location fallback) {
        return MusicCoverService.preferredCoverLocation(music, fallback);
    }

    /**
     * 背景（全屏歌词页与桌面歌曲信息条那张底）该绑哪张模糊图。
     *
     * <p>镜像中且外部播放器自己给了封面时，用由那张图现算的模糊；否则用曲目自己那张
     * {@code cover_blurred}。传 null 也返回 null，调用方不必先判空。</p>
     */
    public static Location preferredBlurredCoverLocation(Music music) {
        if (music == null) return null;
        Location external = ExternalArtwork.blurredLocation(music);
        return external != null ? external : music.getBlurredCoverLocation();
    }

    public static BufferedImage gaussianBlur(BufferedImage imgIn, int blur) {
        return MusicCoverService.gaussianBlur(imgIn, blur);
    }

    static void downloadMusic(String playUrl, File music, Music song) {
        // 只有 YouTube 曲目读取 YouTubeProxySettings；按曲目来源分流，避免按 URL 猜域名。
        MusicDownloadService.downloadMusic(playUrl, music,
                song != null && song.isYouTube() ? YouTubeProxySettings.createHttpProxy() : null, song);
    }

    static boolean quietDownload() {
        return PlaybackWarmup.quietDownload();
    }

    static boolean worthAudioPrefetch(Music song) {
        return PlaybackWarmup.worthAudioPrefetch(song);
    }

    public static boolean prefetchRoomTrackAudio(String playUrl, String reportedType, Music song) {
        return PlaybackWarmup.prefetchRoomTrackAudio(playUrl, reportedType, song);
    }

    public static File cachedAudioFileFor(Music song) {
        return PlaybackWarmup.cachedAudioFileFor(song);
    }

    /** 后台清理时保护正在出声、淡出、预备中的歌曲与关联的解码文件。 */
    static boolean audioCacheInUse(java.nio.file.Path file) {
        String fileName = file.getFileName().toString();
        if (fileName.endsWith(".voc.f32")) return player != null || fadingOutPlayer != null;
        if (fileName.endsWith(".stream")) return player != null || fadingOutPlayer != null;
        if (usesCacheFile(player, file) || usesCacheFile(fadingOutPlayer, file)) return true;
        if (playThread instanceof PlayThread owner) {
            PlayThread.ArmedTrack armed = owner.armed;
            PlayThread.ManualSelection manual = owner.manualSelection;
            PlayThread.ManualSelection natural = owner.naturalSelection;
            if (armed != null && usesCacheFile(armed.deck, file)) return true;
            String name = file.getFileName().toString();
            if (manual != null && name.startsWith(manual.selectedSong.getStableKey() + "_")) return true;
            if (natural != null && name.startsWith(natural.selectedSong.getStableKey() + "_")) return true;
        }
        return false;
    }

    public static boolean handingOverTo(AudioPlayer candidate) {
        return candidate != null && playThread instanceof PlayThread owner
                && (owner.incomingForHandover == candidate || player == candidate);
    }

    /** 只借用已发布的下一张播放牌识别来源，不解析 URL、不移动队列或启动播放。 */
    public static AudioPlayer preparedStemDeck(AudioPlayer current) {
        if (current == null || current != player || !(playThread instanceof PlayThread owner)
                || doBreak || owner.manualSelection != null || !owner.isSessionUsable(owner.session)
                || MpPartyClient.inRoom() || NeteaseListenTogetherService.isActive()
                || KuGouListenTogetherService.isActive()) return null;
        PlayThread.ManualSelection natural = owner.naturalSelection;
        PlayThread.ArmedTrack track = natural == null ? owner.armed : natural.ready;
        if (track == null || track.roomMode || track.deck == current || track.deck == null
                || track.generation != generation.get() || !sameNext(track.queueRevision, queueRevision)
                || track.index != owner.peekNextIndex() || track.deck.getSourceFile() == null
                || !track.deck.isPrepared()) return null;
        return track.deck;
    }

    private static boolean usesCacheFile(AudioPlayer deck, java.nio.file.Path file) {
        if (deck == null) return false;
        File source = deck.getSourceFile();
        return source != null && java.util.Objects.equals(source.toPath().toAbsolutePath().normalize().getParent(),
                file.toAbsolutePath().normalize().getParent())
                && MusicAudioCache.groupOf(source.getName()).equals(MusicAudioCache.groupOf(file.getFileName().toString()));
    }

    public static long audioCacheUsedBytes() {
        return PlaybackWarmup.audioCacheUsedBytes();
    }
    /** 用户设置的音频缓存上限（字节）；{@code 0} = 不限制。 */
    public static long audioCacheLimitBytes() {
        try {
            return NCMPlayerConfig.getMusicCacheLimitBytes();
        } catch (Throwable ignored) {
            return 0L;
        }
    }

    public static long audioCacheFreeSpaceBytes() {
        return PlaybackWarmup.audioCacheFreeSpaceBytes();
    }

    public static boolean automixProfileWarmupReady() {
        return PlaybackWarmup.automixProfileWarmupReady();
    }

    /** 交接预备或独占分析队列忙碌时，房间的推测性预热让路。 */
    public static boolean automixAnalysisBusy() {
        Thread active = playThread;
        return AutomixWork.isBusy() || active instanceof PlayThread && ((PlayThread) active).arming;
    }

    public static File existingPlayableAudioFile(Music song) {
        return PlaybackWarmup.existingPlayableAudioFile(song);
    }

    static boolean warmPairSearchEnvelopeNow(File source, long durationMillis) {
        return PlaybackWarmup.warmPairSearchEnvelopeNow(source, durationMillis);
    }

    static void warmPairSearchEnvelope(AudioPlayer deck) {
        PlaybackWarmup.warmPairSearchEnvelope(deck);
    }

    public static boolean warmAutomixProfile(Music song) {
        return PlaybackWarmup.warmAutomixProfile(song);
    }

    public static void writeTo(InputStream src, OutputStream dest) {
        MusicDownloadService.writeTo(src, dest);
    }

    public static void initLyrics(JsonObject rawLyricData, Music music, List<LyricLine> parsedLyrics) {
        long revision = installLyrics(rawLyricData, music, parsedLyrics);
        notifyLyrics(music, revision);
    }

    private static long installLyrics(JsonObject rawLyricData, Music music, List<LyricLine> parsedLyrics) {
        return installTimeline(music, LyricTimelineSupport.prepare(rawLyricData, parsedLyrics));
    }

    private static long installTimeline(Music music, LyricTimelineSupport.PreparedTimeline timeline) {
        synchronized (lyrics) {
            hasTransLyrics = timeline.translated;
            hasRomanization = timeline.romanized;
            lyrics.clear();
            lyrics.addAll(timeline.lines);
            currentLyric = lyrics.get(0);
            haveNoWords = timeline.haveNoWords;
            lyricTimeline = timeline;
            lyricsTrackKey = music == null ? null : music.getStableKey();
            return ++lyricsRevision;
        }
    }

    private static void notifyLyrics(Music music, long revision) {
        postView(view -> {
            if (lyricsRevision == revision && currentlyPlaying == music) view.lyricsChanged();
        });
    }

    /**
     * 两阶段提交的第二阶段：只在 Minecraft 主线程调用，把已验证的歌词结果提交为当前 Timeline。
     * 提交前再做一次 sessionId + songId 双重校验，并用当前 AudioPlayer 的真实 positionMs 对齐
     * currentLyric（歌词可先到或后到，均以声音时钟为准）。
     */
    public static void applyLyricTimeline(PlaybackSession session, JsonObject rawLyricData, List<LyricLine> parsedLyrics) {
        Music current = currentlyPlaying;
        if (!session.isActive() || current == null || !current.getStableKey().equals(session.trackKey)) {
            return;  // 提交瞬间已切歌：丢弃旧歌词，不污染新状态
        }

        long revision = installLyrics(rawLyricData, current, parsedLyrics);
        alignLyrics(session, current, revision);
    }

    /** Prepared on the lyric worker. Only publication, clock alignment and view notification run here. */
    public static void applyPreparedLyrics(PlaybackSession session, LyricTimelineSupport.PreparedTimeline timeline) {
        Music current = currentlyPlaying;
        if (!session.isActive() || current == null || !session.trackKey.equals(current.getStableKey())) return;
        alignLyrics(session, current, installTimeline(current, timeline));
    }

    private static void alignLyrics(PlaybackSession session, Music current, long revision) {
        restoreLyricOffsetFor(current);

        AudioPlayer p = session.player != null ? session.player : player;
        if (p != null) updateCurrentLyric(p.getCurrentTimeMillis());
        // 主线程投递可能同步执行，必须在恢复偏移和对齐当前行之后通知页面。
        notifyLyrics(current, revision);
    }

    /**
     * 不可变播放快照：渲染一帧只获取一次，本帧歌词、进度条、逐字高亮全部使用同一快照，
     * 避免一帧内跨线程读取到不同歌曲 / 不同 position。
     */
    public static class PlaybackSnapshot {
        public final long sessionId;
        public final long songId;
        public final long positionMs;
        public final long durationMs;
        public final boolean playing;
        public final AudioPlayer player;
        public final Music music;
        /** 展示准备态不借用仍在出声的旧曲时钟或播放器。 */
        public final boolean preparing;
        public final long requestNanos;

        public PlaybackSnapshot(long sessionId, long songId, long positionMs, long durationMs, boolean playing, AudioPlayer player, Music music) {
            this(sessionId, songId, positionMs, durationMs, playing, player, music, false, 0L);
        }

        public PlaybackSnapshot(long sessionId, long songId, long positionMs, long durationMs, boolean playing,
                                AudioPlayer player, Music music, boolean preparing, long requestNanos) {
            this.sessionId = sessionId;
            this.songId = songId;
            this.positionMs = preparing ? 0L : positionMs;
            this.durationMs = durationMs;
            this.playing = !preparing && playing;
            this.player = preparing ? null : player;
            this.music = music;
            this.preparing = preparing;
            this.requestNanos = requestNanos;
        }
    }

    /** 音乐卡在已受理的切歌请求上响应；不等待封面、取流或新声部淡入。 */
    public static PlaybackSnapshot islandPresentationSnapshot(PlaybackSnapshot actual) {
        if (actual == null) return null;
        return islandPresentationSnapshot(actual, playbackPresentation());
    }

    static PlaybackSnapshot islandPresentationSnapshot(PlaybackSnapshot actual, PlaybackPresentation presentation) {
        PlaybackSession session = currentSession;
        if (presentation.preparing && presentation.displayTrack != null && session != null && session.isActive()
                && session.sessionId == actual.sessionId && actual.music != null
                && session.trackKey.equals(actual.music.getStableKey())) {
            Music requested = presentation.displayTrack;
            return new PlaybackSnapshot(-1L, requested.getId(), 0L, Math.max(0L, requested.getDuration()),
                    false, null, requested, true, presentation.requestNanos);
        }
        Thread active = playThread;
        if (active instanceof PlayThread) {
            PlayThread owner = (PlayThread) active;
            if (owner.preparingSong && !awaitingPlaybackAction && !doBreak && !owner.cancelled.get() && owner.session == session
                    && session != null && session.isActive() && actual.music != null
                    && session.sessionId == actual.sessionId && session.trackKey.equals(actual.music.getStableKey())
                    && currentlyPlaying == actual.music && !isAudibleSnapshot(actual)) {
                return new PlaybackSnapshot(actual.sessionId, actual.songId, 0L,
                        Math.max(0L, actual.music.getDuration()), false, null, actual.music, true, owner.islandRequestNanos);
            }
            if (owner.islandRequestSession == actual.sessionId && owner.islandRequestNanos > 0L
                    && session != null && session.sessionId == actual.sessionId && session.isActive()
                    && actual.music != null && session.trackKey.equals(actual.music.getStableKey())
                    && (actual.player == null || actual.player == session.player)) {
                return new PlaybackSnapshot(actual.sessionId, actual.songId, actual.positionMs, actual.durationMs,
                        actual.playing, actual.player, actual.music, false, owner.islandRequestNanos);
            }
        }
        return actual;
    }

    /** True only after the new session has started producing audio, not when play is merely requested. */
    public static boolean isAudibleSnapshot(PlaybackSnapshot snapshot) {
        return PlaybackSnapshots.isAudibleSnapshot(snapshot);
    }

    public static PlaybackSnapshot getSnapshot() {
        return PlaybackSnapshots.current();
    }

    /** 音乐卡的渲染采样可在准备期间跳过旧播放器时钟查询。 */
    public static PlaybackSnapshot getIslandSnapshot() {
        return PlaybackSnapshots.getIslandSnapshot();
    }

    /**
     * 这一帧有没有一个可用的播放时钟。
     *
     * <p>界面上原先写的是 {@code CloudMusic.player != null}，那在镜像态下是假的：
     * 外部播放器在响，只是不经过我们的音频引擎。这个判断就是给那几处用的。</p>
     */
    public static boolean hasPlaybackClock() {
        return PlaybackSnapshots.hasPlaybackClock();
    }

    /**
     * 本帧进度条该不该画出 automix 的接缝，画在哪儿；不该画时返回 {@code null}。
     *
     * <p>界面原本对 automix 一无所知：进度条在交接前后长得一模一样，玩家听得到接缝却看不见
     * 它。这里把已经算好的那份计划（{@code AutomixPlan} 与其字段都是包内可见的，界面跨着包
     * 读不到）转成四个进度条用得上的数，三处绘制点只问这一处。</p>
     *
     * <p>四道短路，都是「宁可不画也不要画错」：</p>
     * <ul>
     *   <li>设置里关了「切点标记」；</li>
     *   <li>关着「无缝切换」——这时根本不会有交接，标记会预报一件不会发生的事；</li>
     *   <li>系统播放器镜像态（{@link ExternalPlayback#isMirroring()}）——出声的是外部播放器，
     *       本机的音频链路完全没参与，一份本机计划都不存在；</li>
     *   <li>播放线程还没换到这一代（{@code playThread} 声明成 {@code Thread}，拿不到
     *       {@code PlayThread} 上的 {@code armed} / {@code automixPlayback.current()}）。</li>
     * </ul>
     */
    public static AutomixCueMarker automixCueNow() {
        if (!AutomixSettings.isCueMarkerEnabled() || !AutomixSettings.isEnabled()) return null;
        if (ExternalPlayback.isMirroring() || SpotifyConnectMirror.isMirroring()) return null;
        Thread thread = playThread;
        if (!(thread instanceof PlayThread)) return null;
        return ((PlayThread) thread).automixCueView();
    }

    /**
     * 从玩家视角看「现在有没有声音在放」。暂停与没在放走同一支显示。
     *
     * <p>原先各处直接写 {@code player == null || player.isPausing()}。这里保留内部播放时
     * 的逐字段语义（播完一首但引擎还在也算「在响」，跟旧行为一致），只额外接上镜像。</p>
     */
    public static boolean isAudibleNow() {
        return PlaybackSnapshots.isAudibleNow();
    }

    /**
     * 有没有一首「正在播或暂停中」的曲目 —— 内部引擎与外部镜像都算。
     *
     * <p>界面上原先写的是 {@code player != null && !player.isFinished()}。镜像态下没有内部
     * 引擎，照原样判会让桌面歌词与歌曲信息条整块不画，表现成「镜像明明接管了，屏幕上却
     * 什么都没多出来」。内部播放的语义这里一个字都不改：还是「引擎在且这首没放完」。</p>
     */
    public static boolean hasLiveTrack() {
        return PlaybackSnapshots.hasLiveTrack();
    }

    /**
     * 这一帧该显示的位置，毫秒。
     *
     * <p>内部播放照旧直接读引擎，不改动逐字高亮现有的时序口径；镜像态下出声的是外部
     * 播放器，只能取快照里那份（外报位置已经过同一套墙钟外推，逐帧仍然连续）。</p>
     */
    public static long positionMsNow() {
        return PlaybackSnapshots.positionMsNow();
    }

    /** 这一帧该显示的总时长，毫秒。口径与 {@link #positionMsNow()} 一致。 */
    public static long durationMsNow() {
        return PlaybackSnapshots.durationMsNow();
    }

    /**
     * 直播起播后把「正在播放」指向频道的替身模型：底栏歌名、灵动岛、桌面歌词读的
     * {@code currentlyPlaying} 因此显示频道名。引擎字段（player/queue/session）一律不动
     * ——出声的是 LiveStreamPlayer，这里只是把展示层对齐。
     */
    public static void adoptLiveStreamNowPlaying(Object station, Object liveInfo) {
        // station 是 DjRadio（面板侧规避了 core→screens 的依赖方向），这里同样以 Object
        // 接住再窄化：真正要的是名字与封面。
        if (!(station instanceof com.muoniumplayer.core.ncm.music.dto.DjRadio radio)) return;
        Music standIn = new Music(radio.displayName(), radio.displayName(), "", radio.getId(),
                java.util.Collections.singletonList(
                        new com.muoniumplayer.core.ncm.music.dto.Artist(0L, "广播电台 · " + radio.getCategoryName(),
                                java.util.Collections.emptyList(), java.util.Collections.emptyList())),
                java.util.Collections.emptyList(),
                new com.muoniumplayer.core.ncm.music.dto.Album(0L, radio.displayName(), radio.coverUrl(),
                        java.util.Collections.emptyList()),
                0L, 0L, 0L, java.util.Collections.emptyList());
        standIn.setExternalCoverUrl(radio.coverUrl());
        standIn.setDjProgram(true);
        currentlyPlaying = standIn;
        // 直播没有可提取的封面色：歌词渐变回到底色，绝不沿用上一首歌的取色。
        publishCoverColors(standIn);
        installQueue(new ArrayList<>(), 0);
        currentSession = new PlaybackSession(generation.incrementAndGet(), standIn.getStableKey(), standIn.getId());
        playing.set(true);
        // 直播没有歌词：主动清掉上一首的时间轴，桌面歌词/歌词页显示"暂无歌词"。
        clearLyrics(true);
    }

    /**
     * 镜像让出播放态时的清场。
     *
     * <p>歌词一定要跟着清：{@link #lyrics} 是全局的，只有加载成功才会被替换，留着上一首
     * （很可能正是外部那首）的时间轴、而归属键 {@link #lyricsTrackKey} 还指得上的话，
     * 关掉镜像后桌面歌词会继续按内部播放器的进度滚 external 的词。</p>
     */
    public static void clearExternalMirrorState() {
        player = null;
        currentlyPlaying = null;
        publishCoverColors(null);
        currentSession = null;
        installQueue(new ArrayList<>(), 0);
        clearLyrics(false);
    }

    /**
     * 外部镜像（Spotify Connect，见 {@code SpotifyConnectMirror}）落地「正在播放」的入口。
     *
     * <p>协议与 {@link ExternalPlayback} 的 apply 一致：接管前必须先把内部音频真的停下来
     * （否则「内置播放的一首」与「Spotify 在放的另一首」同时存在，界面却只显示后者）；
     * 然后按「递增 generation 作废旧会话 → 新建 PlaybackSession → 写 currentlyPlaying →
     * 清队列」的顺序换血。放在这一侧而不是镜像侧，是因为队列与 queued-next 的清理要碰
     * 包内私有成员。歌词走 {@link #loadLyric}：Spotify 行没有本家词，会落进按标题搜索的
     * 兜底链，找不到就显示「暂无歌词」。</p>
     */
    public static void adoptExternalMirrorTrack(Music music) {
        if (player != null) {
            try {
                stopPlaybackAndClear(currentlyPlaying);
            } catch (Throwable failure) {
                System.err.println("[Music/Spotify] 接管前停内部播放失败: " + failure);
            }
            player = null;
        }
        // 直播流与 SMTC 接管同一条互斥纪律：不写 player，得显式停（否则双声源）。
        LiveStreamSession.stop("mirrorTakeover");
        long sessionId = generation.incrementAndGet();
        PlaybackSession session = new PlaybackSession(sessionId, music.getStableKey(), music.getId());
        currentSession = session;
        currentlyPlaying = music;
        // 镜像曲目没有本家封面：宁可回到底色，也不能让歌词渐变留在内部播放的上一首上。
        publishCoverColors(music);
        installQueue(new ArrayList<>(), 0);
        loadLyric(music, session);
    }

    private static void clearLyrics(boolean haveNoTimedWords) {
        synchronized (lyrics) {
            lyrics.clear();
            lyricTimeline = null;
            currentLyric = null;
            lyricsTrackKey = null;
            haveNoWords = haveNoTimedWords;
            hasTransLyrics = false;
            hasRomanization = false;
            lyricsRevision++;
        }
    }

    /**
     * 更新当前歌词行
     *
     * @param songProgress 歌曲进度 (ms)
     */
    /**
     * 当前歌的歌词时间轴偏移（毫秒），正数表示<b>歌词提前</b>。
     *
     * <p>曲子与歌词版本对不齐是常态（现场版、重制版、第三方歌词源），自动匹配再准也会有需要手动
     * 微调的时候。所有歌词时钟都汇到 {@link #findCurrentLyric(double)}，所以补偿只需要在那里加一次——
     * 逐字高亮、扫光、发光、居中定位读的都是同一个 {@code currentLyric}，不会出现某一层跟着偏、
     * 另一层没偏的错位。</p>
     */
    private static volatile long lyricOffsetMillis = 0L;

    public static long getLyricOffsetMillis() {
        return lyricOffsetMillis;
    }

    /**
     * 设置当前歌的偏移并记住它。调用方自行保证在主线程执行（会重算当前行）。
     *
     * @return 实际生效的偏移（已夹取到 ±10 秒）
     */
    public static long setLyricOffsetMillis(long offsetMillis) {
        long clamped = LyricOffsetMemory.clamp(offsetMillis);
        lyricOffsetMillis = clamped;
        Music current = currentlyPlaying;
        if (current != null) {
            LyricOffsetMemory.write(current.getStableKey(), clamped);
        }
        applyOffsetImmediately();
        return clamped;
    }

    /** 在当前偏移上加一个增量。 */
    public static long adjustLyricOffsetMillis(long deltaMillis) {
        return setLyricOffsetMillis(lyricOffsetMillis + deltaMillis);
    }

    /**
     * 拖动中的实时预览：只改内存值并立刻重算，<b>不写盘</b>。
     *
     * <p>滑块是逐帧回调的，一帧一次 {@code LyricOffsetMemory.write} 会把整张「歌曲→偏移」表
     * 反复序列化（最多上千条）。所以拖动期间走这条轻量路径，松手时再 {@link #commitLyricOffset()}
     * 落盘一次。</p>
     */
    public static long previewLyricOffsetMillis(long offsetMillis) {
        lyricOffsetMillis = LyricOffsetMemory.clamp(offsetMillis);
        applyOffsetImmediately();
        return lyricOffsetMillis;
    }

    /** 把当前偏移（通常来自拖动预览）落盘到这首歌的记忆里。 */
    public static void commitLyricOffset() {
        Music current = currentlyPlaying;
        if (current == null) return;
        LyricOffsetMemory.write(current.getStableKey(), lyricOffsetMillis);
    }

    /** 偏移归零并从记忆里删掉这一首。 */
    public static void resetLyricOffset() {
        setLyricOffsetMillis(0L);
    }

    /** 切歌时把这一首上次用过的偏移捡回来。 */
    private static void restoreLyricOffsetFor(Music music) {
        lyricOffsetMillis = music == null ? 0L : LyricOffsetMemory.read(music.getStableKey());
    }

    /** 改完偏移立刻按当前播放位置重算，用户马上能看到对不对齐。 */
    private static void applyOffsetImmediately() {
        final PlaybackSession session = currentSession;
        AudioPlayer active = session != null && session.player != null ? session.player : player;
        if (active == null) return;
        MultiThreadingUtil.runOnMainThread(new Runnable() {
            @Override
            public void run() {
                if (lyricsMatchCurrentTrack()) {
                    updateCurrentLyric(active.getCurrentTimeMillis());
                }
            }
        });
    }

    /** 仅重取当前歌曲，连同手动钉选一起清除。换来源则保留钉选。 */
    public static void reloadLyrics() {
        LyricSelection.reload(currentlyPlaying, true);
    }

    public static int getLyricSource() {
        return LyricSelection.source(currentlyPlaying);
    }

    public static int getServedLyricSource() {
        return LyricSelection.servedSource(currentlyPlaying);
    }

    public static void setLyricSource(int source) {
        LyricSelection.setSource(currentlyPlaying, source);
    }

    public static void cycleLyricSource(boolean forward) {
        LyricSelection.cycleSource(currentlyPlaying, forward);
    }

    public static void pinLyric(LyricSearchHit hit) {
        LyricSelection.pin(currentlyPlaying, hit);
    }

    public static void pinLyric(Music music, LyricSearchHit hit) {
        LyricSelection.pin(music, hit);
    }

    public static void clearPinnedLyric() {
        LyricSelection.unpin(currentlyPlaying);
    }

    public static LyricManualMemory.Pin getPinnedLyric() {
        return LyricSelection.pinned(currentlyPlaying);
    }

    public static void updateCurrentLyric(float songProgress) {
        currentLyric = findCurrentLyric(songProgress);
    }

    /**
     * 按播放位置查当前行。
     *
     * <p>用户设置的歌词偏移在这里统一生效，因此这个方法是唯一的时钟入口：内部调用、面板布局、
     * 全屏样式都走它。</p>
     */
    public static LyricLine findCurrentLyric(double songProgress) {
        var timeline = lyricTimeline;
        return timeline == null ? null : timeline.find(songProgress + lyricOffsetMillis);
    }

    /** 用同一份已发布的时间轴取相邻行，切歌期间不会跨列表拼接。 */
    public static LyricLine adjacentLyric(LyricLine line, boolean preferPrevious) {
        var timeline = lyricTimeline;
        return timeline == null ? null : timeline.adjacent(line, preferPrevious);
    }

    /**
     * 副歌强调量 0..1，供渲染层直接使用。
     *
     * <p>{@code LyricChorusMarker} 是包内私有类，渲染层在别的包里，所以由这个门面转一手——
     * 顺便把「传进去的进度要不要加偏移」这个决定收在一处：这里加，渲染层只管把播放进度递进来。</p>
     */
    public static double chorusEmphasis(LyricLine line, double songProgress) {
        return LyricChorusMarker.emphasis(line, songProgress + lyricOffsetMillis);
    }

    public static void resetLyricStatus() {
        LyricDisplay.resetStatus(lyrics);
    }

    public static String getSecondaryLyrics(LyricLine lyricLine) {
        if (!hasTransLyrics && !hasRomanization) return "";
        return LyricDisplay.secondary(lyricLine, hasTransLyrics, hasRomanization,
                MuoniumPlayerExtension.getInstance().musicLyrics.showRoman.getValue());
    }

    public static boolean hasSecondaryLyrics() {
        boolean hasAvailableLyrics = hasTransLyrics || hasRomanization;
        boolean showTranslationEnabled = MuoniumPlayerExtension.getInstance().musicLyrics.showTranslation.getValue();
        return hasAvailableLyrics && showTranslationEnabled;
    }

    public static void loadLyric(Music music, PlaybackSession session) {
        loadLyric(music, session, null);
    }

    private static void loadLyric(Music music, PlaybackSession session, File playbackFile) {
        LyricRequests.request(music, session, playbackFile);
    }

    public static String qrCodeLogin() {
        return NeteaseAccountSession.qrCodeLogin();
    }

    public static User getUserProfile() {
        return NeteaseAccountRepository.getUserProfile();
    }

    public static List<Music> search(String keyWord) {
        return search(MusicSourceIdentity.current(), keyWord);
    }

    public static List<Music> search(MusicSourceIdentity source, String keyWord) {
        if (keyWord == null || keyWord.isBlank() || source.invalidated()) return List.of();
        long start = System.nanoTime();
        try {
            return UnifiedMusicSearchService.songs(source, keyWord.trim(), () -> searchSelected(source, keyWord));
        } finally {
            PlaybackPerformance.elapsed(PlaybackPerformance.Metric.SEARCH, start);
        }
    }

    private static List<Music> searchSelected(MusicSourceIdentity source, String keyWord) {
        List<Music> muResults = MusicServices.searchSelected(source, keyWord, 50);
        MusicPlatform platform = source.platform();
        // 只有网易云才有"原 API 兜底"这条退路。这里按"不是网易云就直接返回"来判定，而不是把非网易云的
        // 平台一个个列出来 —— 漏掉一个（酷狗就差点漏掉）就会让该平台的空搜索结果偷偷落到网易云搜索上。
        if (!muResults.isEmpty() || platform != MusicPlatform.NETEASE) {
            return muResults;
        }

        return NeteaseAccountRepository.searchSongs(keyWord);
    }

    public static List<Long> likeList() {
        return NeteaseAccountRepository.loadLikeList(profile);
    }

    public static String qrKey() {
        return NeteaseAccountRepository.qrKey();
    }

}
