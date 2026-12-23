package com.muoniumplayer.core.ncm.music;

import com.google.gson.JsonObject;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.ncm.music.library.LocalMusicLibrary;
import com.muoniumplayer.core.ncm.spotify.SpotifyConnectMirror;
import com.muoniumplayer.core.rendering.DownloadDynamicIsland;
import com.muoniumplayer.core.settings.ConfigPaths;
import com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Locale;
import java.util.concurrent.ConcurrentLinkedQueue;

/** 客户端 tick 负责播控和发布状态，JNI 工作线程负责 Windows 会话。 */
public final class SmtcPublisher {

    /** 播放中时间轴的推送间隔。与微软「约 5 秒」建议比是加密了，但一行文本的代价可以忽略。 */
    static final long TIMELINE_INTERVAL_MS = 1_000L;

    /**
     * 发布会话在系统里的身份。这个 AUMID 同时是三样东西的键：
     * 浮窗显示名的注册表键（Software\Classes\AppUserModelId\...）、
     * 镜像端「不镜像自己」的排除键、发布会话的全局身份。
     */
    public static final String PUBLISH_AUMID = "MuoniumPlayer.SMTC";
    public static final String PUBLISH_DISPLAY = "MuoniumPlayer";

    private static final Object CONFIG_LOCK = new Object();
    private static boolean configLoaded;
    private static volatile boolean enabled = true;

    /**
     * 媒体键回传的队列。助手的事件线程写入，主线程 tick 里取走执行——
     * CloudMusic 的播控不是线程安全的，绝不能在管道读线程上直接调。
     */
    private static final ConcurrentLinkedQueue<String[]> COMMANDS = new ConcurrentLinkedQueue<String[]>();

    /** 上一次推送出去的曲目键；换歌检测与「没有在播」的收起动作都靠它。 */
    private static String pushedTrackKey = "";
    private static String pushedState = "";
    private static long lastPosition;
    private static long lastTimelinePushMs;
    /** 上一次整套重推时的助手世代号；换代（崩溃重启/看门狗强杀）后增量状态全部作废。 */
    private static int pushedGeneration = -1;
    /** 镜像/无播放时已经收起过一次的记号，避免每 tick 重复发 pub off。 */
    private static boolean collapsed;
    /** 发布图标落盘后的绝对路径；null 表示还没解出来（浮窗暂时没图标，不影响显示名）。 */
    private static volatile String iconPath;
    private static volatile boolean iconReady;
    /** 双开游戏的另一个实例已占用发布会话时只说一次。 */
    private static boolean warnedAlreadyRunning;

    private SmtcPublisher() {
    }

    /** 发布是否开着。文件还没读到时按默认（开）回答。 */
    public static boolean enabled() {
        ensureConfigAsync();
        return enabled;
    }

    /** 设置页将来接开关用；写盘在后台，立即生效的是内存值。 */
    public static void setEnabled(boolean value) {
        enabled = value;
        ensureConfigAsync();
        final boolean v = value;
        MultiThreadingUtil.runAsync(() -> {
            synchronized (CONFIG_LOCK) {
                writeConfig(v);
            }
        });
    }

    /**
     * 主线程每 tick 调用（挂在 {@link ExternalPlayback#onClientTick()} 的最前面，
     * 早于一切镜像分支的 return——发布在任何模式下都要被喂）。
     *
     * <p>整段包在 try 里：它依赖原生会话与配置文件，任何一步出错都只该让
     * 「这一拍不推送」，不该把镜像或游戏带下去。</p>
     */
    static void onClientTick() {
        try {
            if (!ExternalPlayback.supportsPlatform()) return;
            ensureConfigAsync();
            // 愿望先行：发布开着时助手必须活着（即使玩家还没开播，浮窗里要有位置）。
            ExternalMediaService.setPublishDesired(enabled);
            if (!ExternalMediaService.isRunning()) return;
            if (!enabled) { collapse(); return; }

            drainCommands();

            CloudMusic.PlaybackSnapshot snap = CloudMusic.getSnapshot();
            boolean mirrorOccupied = ExternalPlayback.isMirroring()
                    || SpotifyConnectMirror.isMirroring();
            Music track = snap == null ? null : snap.music;
            if (mirrorOccupied || track == null) {
                collapse();
                return;
            }

            String trackKey = track.getStableKey();
            boolean trackChanged = !trackKey.equals(pushedTrackKey);
            // 换代前的最后一拍，浮窗里挂着一条不知何时才更新的僵尸会话。
            boolean helperRebirth = ExternalMediaService.helperGeneration() != pushedGeneration;
            if (collapsed || trackChanged || helperRebirth) {
                collapsed = false;
                pushedTrackKey = trackKey;
                pushedState = "";
                pushedGeneration = ExternalMediaService.helperGeneration();
                // 身份先行：AUMID 必须在会话创建前定型（helper 侧拿到才建会话），
                // 同时它也是镜像端「不镜像自己」的排除键。
                ensureIconAsync();
                ExternalMediaService.sendPublishAppId(PUBLISH_AUMID, PUBLISH_DISPLAY, iconPath);
                ExternalMediaService.sendPublishOn();
                ExternalMediaService.sendPublishMeta(metaFields(track));
                pushedCover = null;
                ExternalMediaService.sendPublishArt(null);
                loadLocalCover(track);
                lastTimelinePushMs = 0L;   // 换歌后时间轴立刻推一拍，不等间隔
            }

            Cover updated = cover;
            if (updated != null && updated != pushedCover && trackKey.equals(updated.key)) {
                pushedCover = updated;
                ExternalMediaService.sendPublishArt(updated.bytes);
            }
            String state = snap.playing ? "Playing" : "Paused";
            if (!state.equals(pushedState)) {
                pushedState = state;
                lastTimelinePushMs = 0L;
                ExternalMediaService.sendPublishState(state);
            }

            long now = System.currentTimeMillis();
            if (snap.playing || trackChanged || lastTimelinePushMs == 0L || Math.abs(snap.positionMs - lastPosition) > 250) {
                if (now - lastTimelinePushMs >= TIMELINE_INTERVAL_MS) {
                    lastTimelinePushMs = now;
                    lastPosition = snap.positionMs;
                    ExternalMediaService.sendPublishTimeline(
                            Math.max(0L, snap.positionMs), Math.max(0L, snap.durationMs));
                }
            }
        } catch (Throwable failure) {
            System.err.println("[Music/SMTC] 发布 tick 异常: " + failure);
        }
    }

    /** 游戏退出/总闸：收起会话并撤掉对助手的愿望。幂等。 */
    public static void shutdown() {
        try {
            ExternalMediaService.sendPublishOff();
        } catch (Throwable ignored) {
        }
        ExternalMediaService.setPublishDesired(false);
    }

    /** 镜像接管或没有内部播放：把发布会话收起来，浮窗里只剩外部播放器那条。 */
    private static void collapse() {
        if (collapsed) return;
        collapsed = true;
        pushedTrackKey = "";
        pushedState = "";
        ExternalMediaService.sendPublishOff();
    }

    /** 测试入口：清空推送基线。生产代码不需要调它（世代号初始 -1 自带首推语义）。 */
    static void resetPushBaselineForTest() {
        pushedTrackKey = "";
        pushedState = "";
        pushedGeneration = -1;
        collapsed = false;
    }

    /** 把媒体键回传落进 CloudMusic 的播控。主线程，每 tick 清一次队列。 */
    private static void drainCommands() {
        String[] command;
        while ((command = COMMANDS.poll()) != null) {
            String key = command[0];
            String arg = command[1];
            try {
                if ("denied".equals(key)) {
                    onPublishDenied();
                } else if ("toggle".equals(key) || ("play".equals(key) && !CloudMusic.getSnapshot().playing)
                        || ("pause".equals(key) && CloudMusic.getSnapshot().playing)) {
                    CloudMusic.togglePlayPause();
                } else if ("next".equals(key)) {
                    CloudMusic.next();
                } else if ("prev".equals(key)) {
                    CloudMusic.prev();
                } else if ("stop".equals(key)) {
                    CloudMusic.stopPlaybackAndClear(CloudMusic.currentlyPlaying);
                } else if ("seek".equals(key)) {
                    long ms = -1L;
                    try { ms = Long.parseLong(arg.trim()); } catch (Throwable ignored) { }
                    if (ms >= 0L) CloudMusic.seekToMillis((float) ms);
                }
            } catch (Throwable failure) {
                System.err.println("[Music/SMTC] 媒体键命令执行失败: " + key + " " + failure);
            }
        }
    }

    /** JNI 工作线程调用：只入队，不执行。 */
    static void enqueueCommand(String key, String argument) {
        COMMANDS.add(new String[] {key, argument});
    }



    /**
     * 助手回了 already_running：系统里已有另一条 mod 发布会话（双开游戏的另一个
     * 实例，或上一个进程还没死干净）。这是设计内的行为——发布会话全系统只能一条，
     * 本实例的发布静默让位，但要让玩家知道为什么浮窗里没有自己。
     */
    static void onPublishDenied() {
        if (warnedAlreadyRunning) return;
        warnedAlreadyRunning = true;
        try {
            DownloadDynamicIsland.showExternalMedia(
                    "另一局游戏已占用系统媒体会话，本局的发布会让位", false);
        } catch (Throwable ignored) {
        }
    }

    /**
     * 把 jar 里的 mod 图标解到 SMTC 目录，给发布浮窗当 IconUri——没有它浮窗
     * 图标是默认的灰方块（显示名靠注册表，与图标无关）。后台线程做，只做一次。
     */
    private static void ensureIconAsync() {
        if (iconReady) return;
        MultiThreadingUtil.runAsync(() -> {
            try {
                File target = new File(ConfigPaths.SMTC_DIR, "muonium-icon.png");
                if (!target.isFile() || target.length() == 0L) {
                    java.io.InputStream in = SmtcPublisher.class
                            .getResourceAsStream("/assets/muonium/icon.png");
                    if (in == null) return;   // jar 打包缺资源：浮窗没图标，不算错
                    try {
                        Files.copy(in, target.toPath(),
                                java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                    } finally {
                        in.close();
                    }
                }
                iconPath = target.getAbsolutePath();
                iconReady = true;
                // 首次发布时图标往往还没解出来，这里补发一次身份（带图标路径）。
                ExternalMediaService.sendPublishAppId(PUBLISH_AUMID, PUBLISH_DISPLAY, iconPath);
            } catch (Throwable failure) {
                // 图标缺失只影响浮窗好看与否，不值得打扰。
                System.out.println("[Music/SMTC] 发布图标落盘失败: " + failure);
            }
        });
    }

    /** 曲目元数据的一行 JSON。字段缺失就发空串，助手侧对空值一律照收。 */
    private static String metaFields(Music track) {
        return String.join("\0", safe(track.getName()).replace("\0", ""),
                safe(firstArtist(track)).replace("\0", ""),
                track.getAlbum() == null ? "" : safe(track.getAlbum().getName()).replace("\0", ""), "", "");
    }

    private static String firstArtist(Music track) {
        try {
            if (track.getArtists() != null && !track.getArtists().isEmpty()) {
                return safe(track.getArtists().get(0).getName());
            }
        } catch (Throwable ignored) {
        }
        return "";
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }

    private record Cover(String key, byte[] bytes) {}
    private static volatile Cover cover;
    private static Cover pushedCover;

    public static void offerCoverArt(Music track, byte[] bytes) {
        if (track == null || track != CloudMusic.currentlyPlaying || bytes == null
                || bytes.length == 0 || bytes.length > 8388608) return;
        cover = new Cover(track.getStableKey(), bytes);
    }

    private static void loadLocalCover(Music track) {
        if (!track.isLocal()) return;
        MultiThreadingUtil.runAsync(() -> {
            try {
                File file = LocalMusicLibrary.coverFileOf(track);
                if (file != null && file.isFile() && file.length() <= 8388608) {
                    offerCoverArt(track, Files.readAllBytes(file.toPath()));
                }
            } catch (Exception ex) {
                System.err.println("[SMTC] 本地封面读取失败 " + ex);
            }
        });
    }
    private static void ensureConfigAsync() {
        if (configLoaded) return;
        synchronized (CONFIG_LOCK) {
            if (configLoaded) return;
            configLoaded = true;
        }
        MultiThreadingUtil.runAsync(() -> {
            try {
                // 启动参数优先：排查问题时 -Dmuonium.smtc.publish=false 一条就够，不用改文件。
                String overrideValue = System.getProperty("muonium.smtc.publish");
                if (overrideValue != null && !overrideValue.trim().isEmpty()) {
                    enabled = Boolean.parseBoolean(overrideValue.trim());
                    return;
                }
                File file = ConfigPaths.SMTC_PUBLISH;
                if (file.isFile()) {
                    String text = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
                    JsonObject json = com.google.gson.JsonParser.parseString(text).getAsJsonObject();
                    if (json.has("enabled")) enabled = json.get("enabled").getAsBoolean();
                }
            } catch (Throwable failure) {
                // 读不出配置就按默认（开）：发布的失败半径是「浮窗里多一条会话」。
                System.out.println("[Music/SMTC] 发布配置读取失败，按默认开: " + failure);
            }
        });
    }

    /** 只在持有 {@link #CONFIG_LOCK} 的后台线程里调。 */
    private static void writeConfig(boolean value) {
        try {
            JsonObject json = new JsonObject();
            json.addProperty("enabled", value);
            Files.write(ConfigPaths.SMTC_PUBLISH.toPath(),
                    json.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Throwable failure) {
            System.err.println("[Music/SMTC] 发布配置写盘失败: " + failure);
        }
    }
}
