package com.muoniumplayer.core.rendering;

import com.muoniumplayer.automix.config.AutomixSettings;
import com.muoniumplayer.core.interfaces.SharedConstants;
import com.muoniumplayer.core.interfaces.SharedRenderingConstants;
import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.screens.ncm.NCMScreen;
import com.muoniumplayer.core.screens.ncm.WindowAdaptiveScale;
import com.muoniumplayer.core.settings.HudConfig;
import com.muoniumplayer.core.rendering.rendersystem.RenderSystem;
import com.muoniumplayer.render.skija.SkijaGfx;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.ArrayList;

public final class DownloadDynamicIsland implements SharedConstants, SharedRenderingConstants {
    private static final DownloadDynamicIsland INSTANCE = new DownloadDynamicIsland();
    public static final double TOP_MARGIN = 6;
    private static final double[] LIVE_ANCHOR_BOUNDS = {-1, -1, -1, -1, -1};
    private static boolean playerSurfaceTransition;
    private static boolean playerLayoutPrewarmed;
    private static int hudFramesBeforePlayerPrewarm;
    private boolean visibilityInitialized;
    private final PulseDynamicIsland.Motion visibility = new PulseDynamicIsland.Motion();

    public record SecondaryActivity(String key, String icon, int color, Runnable onActivate) {}
    private static volatile SecondaryActivity secondaryActivity;

    public static synchronized void setSecondaryActivity(String key, String icon, int color, Runnable onActivate) {
        secondaryActivity = new SecondaryActivity(key, icon, color, onActivate);
    }

    public static synchronized void clearSecondaryActivity(String key) {
        if (secondaryActivity != null && secondaryActivity.key().equals(key)) secondaryActivity = null;
    }

    private static long musicDownloadSequence, musicDownloadToken;
    private static String musicDownloadKey;
    private static Thread musicDownloadWorker;
    private static java.util.function.BooleanSupplier musicDownloadCurrent;
    private static double musicDownloadProgress = Double.NaN, musicDecodeProgress;
    private static long musicDownloadStarted, musicDownloadDone, musicDecodeStarted, musicDecodeDone;

    public static synchronized SecondaryActivity secondaryActivity() {
        return secondaryActivity(System.currentTimeMillis());
    }

    static synchronized SecondaryActivity secondaryActivity(long now) {
        if (musicDownloadToken == 0) return secondaryActivity;
        if (!musicDownloadCurrent.getAsBoolean()) {
            finishMusicDownload(musicDownloadToken);
            return secondaryActivity;
        }
        String icon = "island-download";
        long finished = musicDecodeStarted != 0 ? musicDecodeDone : musicDownloadDone;
        if (finished != 0 && now >= finished + 720) {
            finishMusicDownload(musicDownloadToken);
        } else if (secondaryActivity != null && secondaryActivity.key().equals(musicDownloadKey)) {
            if (musicDecodeStarted != 0 && now >= musicDecodeStarted) {
                icon = musicDecodeDone != 0 && now >= musicDecodeDone ? "island-check" : "island-decode";
            } else if (musicDownloadDone != 0 && now >= musicDownloadDone) icon = "island-check";
            if (!secondaryActivity.icon().equals(icon)) setSecondaryActivity(musicDownloadKey, icon, 0xFFF5F5F7, null);
        }
        return secondaryActivity;
    }

    public static synchronized long beginMusicDownload(java.util.function.BooleanSupplier current) {
        return beginMusicDownload(current, System.currentTimeMillis());
    }

    static synchronized long beginMusicDownload(java.util.function.BooleanSupplier current, long now) {
        if (!current.getAsBoolean()) return 0;
        musicDownloadToken = ++musicDownloadSequence;
        musicDownloadKey = "music-download:" + musicDownloadToken;
        musicDownloadWorker = Thread.currentThread();
        musicDownloadCurrent = current;
        musicDownloadProgress = -1;
        musicDecodeProgress = -1;
        musicDownloadStarted = now;
        musicDownloadDone = musicDecodeStarted = musicDecodeDone = 0;
        setSecondaryActivity(musicDownloadKey, "island-download", 0xFFF5F5F7, null);
        beginDownload();
        return musicDownloadToken;
    }

    public static synchronized boolean isMusicDownloadCurrent(long token) {
        return token != 0 && token == musicDownloadToken && musicDownloadCurrent.getAsBoolean();
    }

    public static synchronized void updateMusicDownload(long token, double progress) {
        if (!isMusicDownloadCurrent(token) || musicDownloadDone != 0) return;
        musicDownloadProgress = DynamicIslandMath.clamp01(progress);
        updateProgress(progress);
    }

    public static synchronized void completeMusicDownload(long token) {
        completeMusicDownload(token, System.currentTimeMillis());
    }

    static synchronized void completeMusicDownload(long token, long now) {
        if (!isMusicDownloadCurrent(token)) return;
        musicDownloadProgress = 1;
        musicDownloadDone = Math.max(now, musicDownloadStarted + 750);
        cancelDownload();
    }

    public static synchronized long beginMusicDecode(java.util.function.BooleanSupplier current) {
        return beginMusicDecode(current, System.currentTimeMillis());
    }

    static synchronized long beginMusicDecode(java.util.function.BooleanSupplier current, long now) {
        if (!current.getAsBoolean()) return 0;
        boolean following = musicDownloadWorker == Thread.currentThread()
                && isMusicDownloadCurrent(musicDownloadToken) && musicDownloadDone != 0;
        if (!following) beginMusicDownload(current, now);
        musicDecodeStarted = following ? Math.max(now, musicDownloadDone + 480) : now;
        musicDecodeDone = 0;
        musicDecodeProgress = -1;
        if (!following) {
            cancelDownload();
            setSecondaryActivity(musicDownloadKey, "island-decode", 0xFFF5F5F7, null);
        }
        return musicDownloadToken;
    }

    public static synchronized void updateMusicDecode(long token, double progress) {
        if (isMusicDownloadCurrent(token) && musicDecodeDone == 0) musicDecodeProgress = DynamicIslandMath.clamp01(progress);
    }

    public static synchronized void completeMusicDecode(long token) {
        completeMusicDecode(token, System.currentTimeMillis());
    }

    static synchronized void completeMusicDecode(long token, long now) {
        if (!isMusicDownloadCurrent(token)) return;
        musicDecodeProgress = 1;
        musicDecodeDone = Math.max(now, musicDecodeStarted + 600);
    }

    public static synchronized double musicDownloadProgress(String key) {
        return musicDownloadProgress(key, System.currentTimeMillis());
    }

    static synchronized double musicDownloadProgress(String key, long now) {
        if (musicDownloadToken == 0 || !musicDownloadKey.equals(key)) return Double.NaN;
        boolean decoding = musicDecodeStarted != 0 && now >= musicDecodeStarted;
        long started = decoding ? musicDecodeStarted : musicDownloadStarted;
        long finished = decoding ? musicDecodeDone : musicDownloadDone;
        if (finished != 0 && now >= finished) return Double.NaN;
        double progress = decoding ? musicDecodeProgress : musicDownloadProgress;
        if (progress < 0) return -1;
        return Math.min(progress, PulseDynamicIsland.curve(Math.max(0, now - started) / (decoding ? 600.0 : 750.0)));
    }

    public static synchronized void finishMusicDownload(long token) {
        if (token == 0 || token != musicDownloadToken) return;
        clearSecondaryActivity(musicDownloadKey);
        musicDownloadToken = 0;
        musicDownloadCurrent = null;
        musicDownloadWorker = null;
        musicDownloadProgress = Double.NaN;
        cancelDownload();
    }

    public enum DynamicIslandStyle {
        CLASSIC_CARD(8, "经典音乐卡"),
        PULSE(9, "律动胶囊");
        private final int id;
        private final String displayName;
        DynamicIslandStyle(int id, String displayName) { this.id = id; this.displayName = displayName; }
        public int getId() { return id; }
        public String getDisplayName() { return displayName; }
        public static DynamicIslandStyle fromId(int id) { return id == CLASSIC_CARD.id ? CLASSIC_CARD : PULSE; }
    }

    public static DynamicIslandStyle getStyle() { return DynamicIslandStyle.fromId(HudConfig.dynamicIslandStyle); }
    public static void setStyle(int id) {
        HudConfig.dynamicIslandStyle = DynamicIslandStyle.fromId(id).getId();
        PulseDynamicIsland.INSTANCE.syncStyle();
        java.util.Arrays.fill(LIVE_ANCHOR_BOUNDS, -1);
    }
    public static String getStyleName() { return getStyle().getDisplayName(); }
    private DownloadDynamicIsland() {}

    public static boolean isMusicCardOpen() {
        return HudConfig.dynamicIslandEnabled && HudConfig.islandHoverExpand
                && PulseDynamicIsland.INSTANCE.isExpanded(System.currentTimeMillis());
    }
    public static double[] musicCardBounds() { return isMusicCardOpen() ? getLiveAnchorBounds() : null; }
    public static void collapseMusicCard() { PulseDynamicIsland.INSTANCE.collapse(); }
    public static void maintainMusicCardContext() {
        if (!HudConfig.dynamicIslandEnabled || playerSurfaceTransition
                || !IslandVisibilityGate.allowSurface(IslandVisibilityGate.capture())) {
            PulseDynamicIsland.INSTANCE.cancelConfirmation();
        }
    }
    public static boolean needsChatOverlay() {
        return HudConfig.dynamicIslandEnabled && IslandVisibilityGate.isChatOpen()
                && CloudMusic.getIslandSnapshot().music != null
                && IslandVisibilityGate.allowSurface(IslandVisibilityGate.capture());
    }
    public static boolean needsTrackNoticeOverlay() { return false; }
    public static boolean needsMusicCardBackdrop() { return false; }
    public static boolean needsPulseBackdrop() { return false; }
    public static void renderHudOverlay() {
        maintainMusicCardContext();
        if (!IslandVisibilityGate.capture().anyScreenOpen) render();
    }
    public static void render() {
        if (!com.muoniumplayer.core.screens.ncm.PlayerIslandTransition.needsFrameBudget()) {
            com.muoniumplayer.core.management.FontAssetDownload.pollFromRenderThread();
        }
        if (!playerLayoutPrewarmed && ++hudFramesBeforePlayerPrewarm >= 45
                && !com.muoniumplayer.core.screens.ncm.PlayerIslandTransition.isBusy()) {
            NCMScreen.prewarmLayout();
            playerLayoutPrewarmed = NCMScreen.isLayoutPrewarmComplete();
        }
        boolean owned = !RenderSystem.FIXED_SCALE;
        if (owned) WindowAdaptiveScale.beginForced();
        try { INSTANCE.renderInternal(); }
        finally { if (owned) WindowAdaptiveScale.end(); }
    }
    public static boolean needsScreenOverlay() { return needsScreenOverlay(IslandVisibilityGate.capture()); }
    static boolean needsScreenOverlay(IslandVisibilityGate.Scene scene) {
        pauseNoticeClock();
        return !playerSurfaceTransition && !scene.playerUiOpen && IslandVisibilityGate.allowSurface(scene)
                && HudConfig.dynamicIslandEnabled && (CloudMusic.getIslandSnapshot().music != null
                || INSTANCE.visibility.at(System.currentTimeMillis()) > .001);
    }
    public static void beginPlayerSurfaceTransition() { playerSurfaceTransition = true; }
    public static void finishPlayerSurfaceTransition() {
        playerSurfaceTransition = false;
        INSTANCE.visibility.snap(0, System.currentTimeMillis());
        PulseDynamicIsland.INSTANCE.resetExpansion();
    }
    public static void preparePlayerAbsorb() {
        playerSurfaceTransition = true;
        INSTANCE.visibility.snap(HudConfig.dynamicIslandEnabled ? 1 : 0, System.currentTimeMillis());
        PulseDynamicIsland.INSTANCE.resetExpansion();
    }
    public static void beginPlayerAbsorbImpact() {
        playerSurfaceTransition = false;
        INSTANCE.visibility.snap(HudConfig.dynamicIslandEnabled ? 1 : 0, System.currentTimeMillis());
    }
    public static void cancelPlayerSurfaceTransition() { playerSurfaceTransition = false; }
    public static double[] getPrimaryAnchorBounds() {
        double scale = DynamicIslandMath.clamp(HudConfig.dynamicIslandScale, .60, 1.35);
        double width = Math.min(RenderSystem.getLayoutWidth() / scale - 24,
                176 * HudConfig.dynamicIslandMaxWidth / 250.0) * scale;
        double height = 34 * scale;
        return new double[]{(RenderSystem.getLayoutWidth() - width) * .5,
                TOP_MARGIN + DynamicIslandMath.clamp(HudConfig.dynamicIslandY, -20, 400), width, height, height * .5};
    }
    public static double[] getAnchorBounds() {
        double[] bounds = getPrimaryAnchorBounds();
        if (secondaryActivity() != null) {
            double extra = 16 * DynamicIslandMath.clamp(HudConfig.dynamicIslandScale, .60, 1.35);
            bounds[0] -= extra * .5;
            bounds[2] += extra;
        }
        return bounds;
    }
    public static double[] getLiveAnchorBounds() {
        return INSTANCE.visibility.at(System.currentTimeMillis()) > .72 && LIVE_ANCHOR_BOUNDS[2] > 1
                ? LIVE_ANCHOR_BOUNDS.clone() : getPrimaryAnchorBounds();
    }
    public static int getAnchorSurfaceColor() { return 0xFF000000; }
    public static void renderEditorPreview() { INSTANCE.renderIsolated(() -> INSTANCE.draw(true, 1f), false); }
    public static boolean handleMusicCardMouseButton(int button, int action) {
        if (button != 0) return false;
        if (action == 0 && !PulseDynamicIsland.INSTANCE.hasCapture()) return false;
        if (action != 0 && (!HudConfig.dynamicIslandEnabled || !HudConfig.islandHoverExpand
                || !IslandVisibilityGate.isChatOpen() || playerSurfaceTransition
                || !IslandVisibilityGate.allowSurface(IslandVisibilityGate.capture()))) return false;
        return PulseDynamicIsland.INSTANCE.mouseButton(action, musicMouseLayout(), getLiveAnchorBounds(), System.currentTimeMillis());
    }
    private void renderInternal() {
        long now = System.currentTimeMillis();
        advanceQueuedNotice(now);
        pauseNoticeClock();
        boolean allowed = !playerSurfaceTransition && !IslandVisibilityGate.capture().playerUiOpen
                && IslandVisibilityGate.allowSurface(IslandVisibilityGate.capture());
        PulseDynamicIsland.INSTANCE.tickExpansion(IslandVisibilityGate.isChatOpen(), !allowed,
                CloudMusic.getIslandSnapshot().music != null, now, musicMouseLayout(), getLiveAnchorBounds());
        if (!allowed) { visibility.snap(0, now); return; }
        boolean shown = HudConfig.dynamicIslandEnabled && CloudMusic.getIslandSnapshot().music != null
                && (HudConfig.dynamicIslandAlwaysOn || IslandVisibilityGate.isChatOpen() || secondaryActivity() != null);
        if (!visibilityInitialized) { visibility.snap(0, now); visibilityInitialized = true; }
        visibility.to(shown ? 1 : 0, now, HudConfig.dynamicIslandEntranceDuration);
        float alpha = (float) visibility.at(now);
        if (alpha <= .001f) return;
        renderIsolated(() -> {
            draw(false, alpha);
            double[] mouse = musicMouseLayout();
            if (mouse != null && IslandVisibilityGate.isChatOpen()) PulseDynamicIsland.INSTANCE.drawConfirmation(mouse[0], mouse[1]);
        }, true);
    }
    private void draw(boolean preview, float alpha) {
        long now = System.currentTimeMillis();
        double scale = DynamicIslandMath.clamp(HudConfig.dynamicIslandScale, .60, 1.35);
        double centerX = RenderSystem.getLayoutWidth() * .5;
        double top = TOP_MARGIN + DynamicIslandMath.clamp(HudConfig.dynamicIslandY, -20, 400);
        double baseWidth = Math.min(RenderSystem.getLayoutWidth() / scale - 24,
                176 * HudConfig.dynamicIslandMaxWidth / 250.0);
        double split = preview ? (secondaryActivity == null ? 0 : 1) : PulseDynamicIsland.INSTANCE.tickSecondary(now);
        double compactWidth = PulseDynamicIsland.compactWidth(baseWidth, split);
        double width = preview ? compactWidth : PulseDynamicIsland.INSTANCE.width(baseWidth, now)
                - (baseWidth - compactWidth);
        double height = preview ? 34 : PulseDynamicIsland.INSTANCE.height(34, now);
        double opening = preview ? 0 : PulseDynamicIsland.INSTANCE.sizeProgress(now, true);
        double openingHeight = preview ? 0 : PulseDynamicIsland.INSTANCE.sizeProgress(now, false);
        double fit = Math.min(1, Math.min((RenderSystem.getLayoutWidth() / scale - 24) / PulseDynamicIsland.designWidth(),
                (RenderSystem.getLayoutHeight() / scale - Math.max(6, top) - 12) / PulseDynamicIsland.designHeight()));
        width += (PulseDynamicIsland.designWidth() * fit - width) * opening;
        height += (PulseDynamicIsland.designHeight() * fit - height) * openingHeight;
        double y = top - (height + 11) * (1 - alpha);
        double x = centerX - width * .5 + PulseDynamicIsland.compactOffset(split);
        double radius = preview ? height * .5 : PulseDynamicIsland.INSTANCE.surfaceRadius(width, height, fit, now);
        api.getGLStateManager().pushMatrix();
        try {
            scaleAtPos(centerX, top, scale);
            PulseDynamicIsland.INSTANCE.draw(x, y, width, height, alpha, true, "STATUS", "", "", 0, false, preview, now, null, fit);
            if (!preview) {
                LIVE_ANCHOR_BOUNDS[0] = centerX + (x - centerX) * scale;
                LIVE_ANCHOR_BOUNDS[1] = top + (y - top) * scale;
                LIVE_ANCHOR_BOUNDS[2] = width * scale;
                LIVE_ANCHOR_BOUNDS[3] = height * scale;
                LIVE_ANCHOR_BOUNDS[4] = radius * scale;
                PulseDynamicIsland.INSTANCE.updateSecondaryBounds(LIVE_ANCHOR_BOUNDS[0], LIVE_ANCHOR_BOUNDS[1],
                        width * scale, height * scale, split);
            }
        } finally { api.getGLStateManager().popMatrix(); }
    }
    private static volatile boolean downloading;
    private static volatile double downloadProgress;
    private static volatile String downloadSpeed = "0 b/s";
    private static volatile long downloadStartedAt;
    private static volatile long downloadCompletedAt;
    private static volatile boolean transcoding;
    private static volatile double transcodeProgress;

    private static volatile long transcodeProgressAdvancedAt;

    private static volatile IslandNoticeType noticeType = IslandNoticeType.NONE;
    private static volatile String noticeTitle = "";
    private static volatile String noticeValue = "";
    private static volatile long noticeShownAt;
    private static volatile long noticeRevision;
    private static volatile boolean noticePersistent;

    private static final Object NOTICE_QUEUE_LOCK = new Object();
    private static final Deque<QueuedNotice> NOTICE_QUEUE = new ArrayDeque<QueuedNotice>();
    private enum NoticePriority {
        LOW(0), NORMAL(1), INSTANT(2), HIGH(3);
        final int rank;
        NoticePriority(int rank) { this.rank = rank; }
    }

    private static final long PLAYLIST_REFRESH_NOTICE_TIMEOUT_MILLIS = 30_000L;

    private static final long GD_SOURCE_NOTICE_TIMEOUT_MILLIS = 45_000L;

    private static final long PLAYLIST_TRACK_ADD_NOTICE_TIMEOUT_MILLIS = 20_000L;

    private static final long TRANSCODE_STALL_TIMEOUT_MILLIS = 30_000L;

    private static final long DEFAULT_PERSISTENT_NOTICE_TIMEOUT_MILLIS = 30_000L;

    private static final long MODEL_INFERENCE_TIMEOUT_MILLIS = 240_000L;

    private static volatile long noticeDeadlineAt;
    private static volatile long noticeExpiresAt;
    private static final IslandVisibleClock NOTICE_VISIBLE_CLOCK = new IslandVisibleClock();
    private static volatile long noticeBudgetMillis;
    private static boolean noticeProtectedResume;
    private static String noticeChannelKey="";
    private static volatile String transcodeChannelKey="TRANSCODING";
    private final IslandVisibleClock completionVisibleClock = new IslandVisibleClock();
    private volatile long acknowledgedCompletionAt;

    private static volatile boolean noticeUsesQueueInterval;


    public static void showTheme(String themeName) {
        publishNotice(IslandNoticeType.THEME, "当前主题", safeNoticeValue(themeName, "默认主题"));
    }


    public static void showPlayerScale(int scalePercent) {
        int safePercent = Math.max(50, Math.min(150, scalePercent));
        publishNotice(IslandNoticeType.SCALE, "播放器大小", safePercent + "%");
    }




    public static void showVolume(int percent) {
        int safePercent = Math.max(0, Math.min(100, percent));
        publishNotice(IslandNoticeType.VOLUME, "音乐音量", safePercent + "%");
    }


    public static void showVanillaMusicDucker(boolean enabled) {
        publishNotice(IslandNoticeType.VOLUME, enabled ? "已压掉游戏音乐" : "游戏音乐已恢复",
                enabled ? "播放时原版音乐自动让路" : "原版音乐不再被打断");
    }

    public static void beginTranscode(String trackName, String sourceFormat, String targetFormat) {
        synchronized (NOTICE_QUEUE_LOCK) {
            transcoding = true;
            transcodeProgress = 0.0;
            transcodeProgressAdvancedAt = System.currentTimeMillis();
            transcodeChannelKey=operationKey(IslandNoticeType.TRANSCODING,trackName);
            publishOperation(IslandNoticeType.TRANSCODING,"音频转码",
                    formatTranscodeValue(trackName,sourceFormat,targetFormat),trackName);
        }
    }


    public static void updateTranscodeProgress(double progress) {
        synchronized (NOTICE_QUEUE_LOCK) { updateTranscodeProgressLocked(progress); }
    }


    public static void updateTranscodeProgress(String trackName, double progress) {
        synchronized (NOTICE_QUEUE_LOCK) {
            if (operationKey(IslandNoticeType.TRANSCODING,trackName).equals(transcodeChannelKey)) {
                updateTranscodeProgressLocked(progress);
            }
        }
    }

    private static void updateTranscodeProgressLocked(double progress) {
        if (!transcoding) return;
        double clamped = DynamicIslandMath.clamp01(progress);
        if (clamped > transcodeProgress) transcodeProgressAdvancedAt = System.currentTimeMillis();
        transcodeProgress = clamped;
    }


    public static void finishTranscode(String trackName, String sourceFormat, String targetFormat,
                                       long elapsedMillis) {
        synchronized (NOTICE_QUEUE_LOCK) {
            if (operationKey(IslandNoticeType.TRANSCODING,trackName).equals(transcodeChannelKey)) {
                transcoding = false;
                transcodeProgress = 1.0;
                transcodeProgressAdvancedAt = 0L;
            }
        }



        completePersistentNotice(IslandNoticeType.TRANSCODING, IslandNoticeType.TRANSCODE_SUCCESS,
                "转码完成", formatTranscodeValue(trackName, sourceFormat, targetFormat) + " · "
                        + Math.max(0L, elapsedMillis) + " ms",operationKey(IslandNoticeType.TRANSCODING,trackName));
    }


    public static void cancelTranscode() {
        synchronized (NOTICE_QUEUE_LOCK) { cancelTranscodeLocked(transcodeChannelKey); }
    }

    public static void cancelTranscode(String trackName) {
        synchronized (NOTICE_QUEUE_LOCK) {
            cancelTranscodeLocked(operationKey(IslandNoticeType.TRANSCODING,trackName));
        }
    }

    private static void cancelTranscodeLocked(String channelKey) {
        if (channelKey.equals(transcodeChannelKey)) {
            transcoding = false;
            transcodeProgress = 0.0;
            transcodeProgressAdvancedAt = 0L;
        }
        dropQueuedOperationLocked(channelKey);
        if (noticeType == IslandNoticeType.TRANSCODING && noticeChannelKey.equals(channelKey)) {
            long now=System.currentTimeMillis();
            QueuedNotice next=pollNextNoticeLocked(now);
            if (next != null) restoreQueuedNoticeLocked(next,now);
            else publishActiveNoticeLocked(IslandNoticeType.NONE,"","",false,false,now);
        }
    }


    private static String formatTranscodeValue(String trackName, String sourceFormat, String targetFormat) {
        return safeNoticeValue(trackName, "当前歌曲") + " "
                + safeNoticeValue(sourceFormat, "?") + "→" + safeNoticeValue(targetFormat, "wav");
    }
    public static void showPlaylistRefreshInProgress() {
        publishNotice(IslandNoticeType.REFRESHING, "歌单同步", "正在刷新…", true);
    }

    public static void showPlaylistRefreshSuccess(int playlistCount, long elapsedMillis) {
        int safeCount = Math.max(0, playlistCount);
        long safeElapsed = Math.max(0L, elapsedMillis);
        completePersistentNotice(IslandNoticeType.REFRESHING, IslandNoticeType.REFRESH_SUCCESS,
                "歌单同步", "已同步 " + safeCount + " 个歌单 · " + safeElapsed + " ms");
    }

    public static void showPlaylistRefreshFailure(String message) {
        completePersistentNotice(IslandNoticeType.REFRESHING, IslandNoticeType.REFRESH_ERROR,
                "歌单同步失败", safeNoticeValue(message, "网络请求失败"));
    }


    public static void showFontAssetProgress(int percent) {
        int safePercent = Math.max(0, Math.min(100, percent));
        publishNotice(IslandNoticeType.FONT_ASSET, "字体资源",
                safePercent >= 100 ? "下载完成，正在启用完整字体…" : "正在下载完整字体 " + safePercent + "%",
                true);
    }


    public static void showFontAssetFailure(String reason) {
        completePersistentNotice(IslandNoticeType.FONT_ASSET, IslandNoticeType.FONT_ASSET_ERROR,
                "字体资源下载失败", safeNoticeValue(reason, "网络不可用") + " · 稍后自动重试");
    }


    public static void showFontAssetReady() {
        completePersistentNotice(IslandNoticeType.FONT_ASSET, IslandNoticeType.FONT_ASSET_SUCCESS,
                "字体资源", "完整字体已启用 · 生僻字/韩文可用");
    }


    public static void showLxTranspilerProgress(int percent) {
        int safePercent = Math.max(0, Math.min(100, percent));
        publishNotice(IslandNoticeType.LX_TRANSPILER, "脚本转译器",
                safePercent >= 100 ? "下载完成，下次转译脚本时启用…" : "正在下载脚本转译器 " + safePercent + "%",
                true);
    }


    public static void showLxTranspilerFailure(String reason) {
        completePersistentNotice(IslandNoticeType.LX_TRANSPILER, IslandNoticeType.LX_TRANSPILER_ERROR,
                "脚本转译器下载失败", safeNoticeValue(reason, "网络不可用") + " · 稍后自动重试");
    }


    public static void showRenderLayerHotReloaded() {
        publishNotice(IslandNoticeType.REFRESH_SUCCESS, "渲染层", "热启用成功 · 无需重启");
    }


    public static void showLxTranspilerReady() {
        completePersistentNotice(IslandNoticeType.LX_TRANSPILER, IslandNoticeType.LX_TRANSPILER_SUCCESS,
                "脚本转译器", "已就绪 · 自定义源已自动加载");
    }


    public static void showQishuiBackendProgress(int percent) {
        int safePercent = Math.max(0, Math.min(100, percent));
        publishNotice(IslandNoticeType.QISHUI_BACKEND, "汽水音乐源",
                safePercent >= 100 ? "下载已接收，正在校验…" : "正在下载汽水音乐后端 " + safePercent + "%",
                true);
    }

    public static void showQishuiBackendInstalling() {
        publishNotice(IslandNoticeType.QISHUI_BACKEND, "汽水音乐源", "下载校验通过，正在解压安装…", true);
    }

    public static void showQishuiBackendStarting() {
        publishNotice(IslandNoticeType.QISHUI_BACKEND, "汽水音乐源", "后端已安装，正在启动并检查状态…", true);
    }

    public static void showQishuiBackendFailure(String reason) {
        completePersistentNotice(IslandNoticeType.QISHUI_BACKEND, IslandNoticeType.QISHUI_BACKEND_ERROR,
                "汽水音乐后端未就绪", safeNoticeValue(reason, "网络不可用") + " · 稍后自动重试");
    }

    public static void showQishuiBackendReady() {
        completePersistentNotice(IslandNoticeType.QISHUI_BACKEND, IslandNoticeType.QISHUI_BACKEND_SUCCESS,
                "汽水音乐源", "签名后端已就绪 · 完整版可用");
    }


    public static void showAppleGamdlPreparing(String trackName) {
        publishOperation(IslandNoticeType.APPLE_GAMDL, "Apple Music · 准备完整版",
                safeNoticeValue(trackName, "当前歌曲") + " · gamdl 下载解密中", "current");
    }


    public static void showAppleGamdlResolved(String trackName) {
        completePersistentNotice(IslandNoticeType.APPLE_GAMDL, IslandNoticeType.APPLE_GAMDL_SUCCESS,
                "Apple 完整版已就绪",
                safeNoticeValue(trackName, "当前歌曲") + " · Apple Music 256k AAC",
                IslandNoticeType.APPLE_GAMDL.name());
    }


    public static void showAppleGamdlFailure(String trackName, String reason) {
        completePersistentNotice(IslandNoticeType.APPLE_GAMDL, IslandNoticeType.APPLE_GAMDL_ERROR,
                "Apple 完整版获取失败",
                safeNoticeValue(trackName, "当前歌曲") + " · "
                        + safeNoticeValue(reason, "gamdl 未交付") + " · 将尝试换源",
                IslandNoticeType.APPLE_GAMDL.name());
    }


    public static void showZstdNativeProgress(int percent) {
        int safePercent = Math.max(0, Math.min(100, percent));
        publishNotice(IslandNoticeType.ZSTD_NATIVE, "听歌打卡",
                safePercent >= 100 ? "下载完成，下一轮播放自动恢复上报…" : "正在下载听歌打卡组件 " + safePercent + "%",
                true);
    }


    public static void showZstdNativeFailure(String reason) {
        completePersistentNotice(IslandNoticeType.ZSTD_NATIVE, IslandNoticeType.ZSTD_NATIVE_ERROR,
                "听歌打卡组件下载失败", safeNoticeValue(reason, "网络不可用") + " · 稍后自动重试");
    }


    public static void showZstdNativeReady() {
        completePersistentNotice(IslandNoticeType.ZSTD_NATIVE, IslandNoticeType.ZSTD_NATIVE_SUCCESS,
                "听歌打卡", "组件已就绪 · 上报自动恢复");
    }


    public static void showCacheSweep(String detail, boolean success) {
        publishNotice(success ? IslandNoticeType.REFRESH_SUCCESS : IslandNoticeType.REFRESH_ERROR,
                success ? "缓存已清理" : "缓存清理失败", safeNoticeValue(detail, "没有可回收的缓存"));
    }


    public static void showExternalMedia(String detail, boolean success) {
        publishNotice(success ? IslandNoticeType.REFRESH_SUCCESS : IslandNoticeType.REFRESH_ERROR,
                "系统播放器镜像", safeNoticeValue(detail, success ? "已接管" : "操作未完成"));
    }


    public static void showModelOperationResult(String title, String detail, boolean success) {
        publishNotice(success ? IslandNoticeType.REFRESH_SUCCESS : IslandNoticeType.REFRESH_ERROR,
                safeNoticeValue(title, success ? "模型操作完成" : "模型操作失败"),
                safeNoticeValue(detail, success ? "操作已完成" : "请检查网络与模型目录"));
    }


    public static void beginModelInference(String trackName, String modelNames) {
        publishOperation(IslandNoticeType.MODEL_INFERENCE,"模型推理中",
                safeNoticeValue(trackName,"当前歌曲") + " · " + safeNoticeValue(modelNames,"Folia 模型"),trackName);
    }


    public static void finishModelInference(String trackName, String modelNames, long elapsedMillis) {
        completePersistentNotice(IslandNoticeType.MODEL_INFERENCE, IslandNoticeType.MODEL_INFERENCE_SUCCESS,
                "模型推理完成", "下一首就绪 · " + safeNoticeValue(trackName, "当前歌曲") + " · "
                        + safeNoticeValue(modelNames, "Folia 模型") + " · "
                        + Math.max(0L, elapsedMillis) + " ms",operationKey(IslandNoticeType.MODEL_INFERENCE,trackName));
    }


    public static void failModelInference(String trackName, String modelNames) {
        completePersistentNotice(IslandNoticeType.MODEL_INFERENCE, IslandNoticeType.MODEL_INFERENCE_FAILURE,
                "模型推理未完成", safeNoticeValue(trackName, "当前歌曲") + " · "
                        + safeNoticeValue(modelNames, "Folia 模型") + " · 已回退传统分析",operationKey(IslandNoticeType.MODEL_INFERENCE,trackName));
    }

    public static void showPlaylistTrackAddInProgress(String playlistName) {
        publishOperation(IslandNoticeType.PLAYLIST_TRACK_ADDING,"加入歌单",
                "正在加入「" + safeNoticeValue(playlistName,"目标歌单") + "」",playlistName);
    }


    public static void showPlaylistTrackAddSuccess(String playlistName) {
        completePersistentNotice(IslandNoticeType.PLAYLIST_TRACK_ADDING,IslandNoticeType.PLAYLIST_TRACK_ADD_SUCCESS,"已加入歌单",
                "网易云已确认「" + safeNoticeValue(playlistName,"目标歌单") + "」",operationKey(IslandNoticeType.PLAYLIST_TRACK_ADDING,playlistName));
    }
    public static void showPlaylistTrackAlreadyExists(String playlistName) {
        completePersistentNotice(IslandNoticeType.PLAYLIST_TRACK_ADDING,IslandNoticeType.PLAYLIST_TRACK_ALREADY_EXISTS,"歌曲已在歌单中",
                "已确认「" + safeNoticeValue(playlistName,"目标歌单") + "」",operationKey(IslandNoticeType.PLAYLIST_TRACK_ADDING,playlistName));
    }
    public static void showPlaylistTrackAddFailure(String playlistName, String message) {
        String value = safeNoticeValue(message, "服务端未确认加入成功");
        completePersistentNotice(IslandNoticeType.PLAYLIST_TRACK_ADDING,IslandNoticeType.PLAYLIST_TRACK_ADD_ERROR,"加入歌单失败",
                safeNoticeValue(playlistName,"目标歌单") + " · " + value,operationKey(IslandNoticeType.PLAYLIST_TRACK_ADDING,playlistName));
    }


    public static void showPlaybackQuality(String quality, String format) {
        String safeQuality = safeNoticeValue(quality, "标准");
        String safeFormat = safeNoticeValue(format, "未知").toUpperCase(java.util.Locale.ROOT);
        publishNotice(IslandNoticeType.QUALITY, "获取音质：" + safeQuality, "格式: " + safeFormat);
    }


    public static void showUnsupportedMp4Container(String sourceName) {
        publishNotice(IslandNoticeType.PLAYBACK_ERROR, "检测到不兼容 MP4 容器",
                safeNoticeValue(sourceName, "当前音频") + " · 已跳过并尝试备用音源");
    }


    public static void showPlaybackFailure(String songName, String reason) {
        String safeSong = safeNoticeValue(songName, "当前歌曲");
        String safeReason = safeNoticeValue(reason, "无法获取可播放音频");
        publishNotice(IslandNoticeType.PLAYBACK_ERROR, "播放失败", safeSong + " · " + safeReason);
    }


    public static void showNeteaseUploadStarted(String label) {
    }


    public static void showRecentPlayUploadSuccess(long elapsedMillis) {
    }


    public static void showRecentPlayUploadFailure(long elapsedMillis, String reason) {
    }


    public static void showListeningDurationUploadSuccess(int playedSeconds, long elapsedMillis) {
    }


    public static void showListeningDurationUploadFailure(int playedSeconds, long elapsedMillis, String reason) {
    }
    public static void showAutomixHandover(String trackName) {
    }


    public static void showManualTrackLoading(String trackName) {
    }


    public static void showAutomixArmed(String trackName) {
    }


    public static void showQueuedNext(String trackName, int pending) {
        String detail = pending > 1
                ? "已排在当前这首之后第 " + pending + " 位 · 播完后回到歌单"
                : "下一首就播 · 播完后回到歌单";
        publishNotice(IslandNoticeType.PLAY_NEXT, "已加入下一首播放",
                safeNoticeValue(trackName, "所选歌曲") + " · " + detail);
    }


    public static void showSearchQueueFromRecentPlays(int count) {
    }


    public static void showPersonalFmPrefetched(String trackName) {
    }


    public static void showQueuedNextStarted(String trackName) {
    }


    public static void showPlaybackPaused(String trackName) {
        if (isMusicCardOpen()) return;
        publishNotice(IslandNoticeType.PLAYBACK_TOGGLE, "已暂停",
                safeNoticeValue(trackName, "当前播放") + " · 再按一次继续");
    }


    public static void showPlaybackResumed(String trackName) {
        if (isMusicCardOpen()) return;
        publishNotice(IslandNoticeType.PLAYBACK_TOGGLE, "继续播放",
                safeNoticeValue(trackName, "当前播放"));
    }


    public static void showPlaybackToggleUnavailable() {
        publishNotice(IslandNoticeType.PLAYBACK_TOGGLE, "暂停快捷键", "当前没有正在播放的歌曲");
    }


    public static void showAutomixToggle(boolean enabled, String detail) {
        publishNotice(IslandNoticeType.AUTOMIX, enabled ? "无缝切换已开启" : "无缝切换已关闭",
                safeNoticeValue(detail, enabled ? "切歌时自动交叉淡化" : "切歌恢复为直接切换"));
    }


    public static void showAmbientScene(String moodLabel, String trackName) {
        publishNotice(IslandNoticeType.AMBIENT_SCENE, safeNoticeValue(moodLabel, "环境选曲"),
                safeNoticeValue(trackName, "正在按环境选歌"));
    }


    public static void showGdSourceResolving(String sourceName) {
    }


    public static void showGdSourceResolved(String sourceName, String format) {
        completePersistentNoticeSilently(IslandNoticeType.GD_SOURCE_LOADING, gdSourceChannelKey());
    }


    public static void showGdSearchFallback(String requestedSource, String servedSource,
                                            boolean requestedSourceFailed) {
    }


    public static void showGdSearchFailure(String requestedSource, String reason) {
        publishNotice(IslandNoticeType.GD_SOURCE_ERROR, "音源搜索失败",
                safeNoticeValue(requestedSource, "所选音源") + " · "
                        + safeNoticeValue(reason, "请求失败"));
    }

    public static void showGdSourceFailure(String sourceName, String reason) {
        String source = safeNoticeValue(sourceName, "GD 音乐源");
        completePersistentNotice(IslandNoticeType.GD_SOURCE_LOADING, IslandNoticeType.GD_SOURCE_ERROR,
                "GD音乐台链接获取失败", source + " · " + safeNoticeValue(reason, "解析失败"),
                gdSourceChannelKey());
    }



    public static void showNeteaseUnblockSearching(String trackName) {
    }


    public static void showNeteaseUnblocked(String trackName, String sourceLabel, String format) {
    }


    public static void showNeteaseUnblockFailure(String trackName) {
        publishNotice(IslandNoticeType.GD_SOURCE_ERROR, "解灰失败",
                safeNoticeValue(trackName, "当前歌曲") + " · 第三方源没有匹配到可播放版本");
    }


    public static void showCrossSourceSearching(String trackName) {
    }


    public static void showCrossSourceSwitched(String trackName, String sourceLabel) {
    }


    public static void showCrossSourceFailure(String trackName, String reason) {
        publishNotice(IslandNoticeType.GD_SOURCE_ERROR, "换源失败",
                safeNoticeValue(trackName, "当前歌曲") + " · " + safeNoticeValue(reason, "没有匹配到可播放版本"));
    }


    public static void showNetworkConnectionSuccess(String target) {
        publishNotice(IslandNoticeType.NETWORK_SUCCESS, "网络连接成功",
                safeNoticeValue(target, "音乐服务") + " · 已建立连接");
    }


    public static void showListenTogetherVipSkip(String trackName, String reason) {
        publishNotice(IslandNoticeType.PLAY_NEXT, "一起听 · 已跳过本曲",
                safeNoticeValue(trackName, "当前歌曲") + " · " + safeNoticeValue(reason, "房内有成员无法完整播放"));
    }


    public static void showListenTogetherNothingPlayable(int skipped) {
        publishNotice(IslandNoticeType.NETWORK_ERROR, "一起听 · 没有可播曲目",
                "连续跳过 " + Math.max(1, skipped) + " 首 VIP 专享 · 请换歌单或关掉自动跳过");
    }
    public static void showNetworkConnectionFailure(String target, String reason) {
        publishNotice(IslandNoticeType.NETWORK_ERROR, "网络连接失败",
                safeNoticeValue(target, "音乐服务") + " · " + safeNoticeValue(reason, "请检查网络后重试"));
    }
    private static long noticeHoldMillis(boolean queueMode) {
        return DynamicIslandMath.completionHoldMillis(queueMode
                ? HudConfig.dynamicIslandQueueIntervalSeconds
                : HudConfig.dynamicIslandCompletionHoldSeconds);
    }

    private static void publishNotice(IslandNoticeType type, String title, String value) {
        publishNotice(type, title, value, false);
    }

    private static void publishNotice(IslandNoticeType type, String title, String value, boolean persistent) {
        publishNotice(type, title, value, persistent, 0L);
    }


    private static void publishNotice(IslandNoticeType type, String title, String value,
                                      boolean persistent, long ttlMillis) {
        publishNotice(type,title,value,persistent,ttlMillis,type == null ? "" : type.name());
    }

    private static String operationKey(IslandNoticeType type,String identity) {
        return type.name() + ":" + safeNoticeValue(identity,"current");
    }

    private static void publishOperation(IslandNoticeType type,String title,String value,String identity) {
        publishNotice(type,title,value,true,0L,operationKey(type,identity));
    }


    private static String gdSourceChannelKey() {
        return operationKey(IslandNoticeType.GD_SOURCE_LOADING, "current");
    }

    private static void publishNotice(IslandNoticeType type,String title,String value,
                                      boolean persistent, long ttlMillis, String channelKey) {
        IslandNoticeType safeType = type == null ? IslandNoticeType.NONE : type;
        String safeTitle = safeNoticeValue(title, "状态");
        String safeValue = safeNoticeValue(value, "—");
        boolean modelInferenceStatusEnabled = (safeType == IslandNoticeType.MODEL_INFERENCE
                || safeType == IslandNoticeType.MODEL_INFERENCE_SUCCESS)
                && AutomixSettings.isModelInferenceStatusEnabled();
        if (IslandNoticeRules.suppressAuxiliaryNotice(safeType.name(), safeTitle,
                HudConfig.islandAuxiliaryNotices, modelInferenceStatusEnabled)) return;
        long now = System.currentTimeMillis();
        long expiresAt = ttlMillis > 0L ? now + ttlMillis : 0L;
        if (isLowestPriorityNotice(safeType)) {
            boolean durationChannel = safeType == IslandNoticeType.LISTENING_DURATION_SUCCESS
                    || safeType == IslandNoticeType.LISTENING_DURATION_ERROR
                    || (safeType == IslandNoticeType.NETEASE_UPLOADING && "听歌时长上报".equals(safeTitle));
            boolean recentChannel = safeType == IslandNoticeType.RECENT_PLAY_SUCCESS
                    || safeType == IslandNoticeType.RECENT_PLAY_ERROR
                    || (safeType == IslandNoticeType.NETEASE_UPLOADING && "听歌历史上报".equals(safeTitle));
            channelKey = durationChannel ? "telemetry:duration"
                    : recentChannel ? "telemetry:recent" : "telemetry:" + safeTitle;
        }
        synchronized (NOTICE_QUEUE_LOCK) {
            if (safeType == IslandNoticeType.NONE) return; // 取消必须走自己的通道，不能全队列清空。
            boolean latestOnly = isInstantStateChannel(safeType) || persistent
                    || safeType == IslandNoticeType.AUTOMIX_BLENDING || isLowestPriorityNotice(safeType);
            long originalDeadline=0L;
            if (persistent) {
                for (QueuedNotice waiting:NOTICE_QUEUE) {
                    if (waiting.persistent && waiting.channelKey.equals(channelKey)) originalDeadline=waiting.deadlineAt;
                }
                dropQueuedOperationLocked(channelKey);
            } else if (isLowestPriorityNotice(safeType)) {
                java.util.Iterator<QueuedNotice> iterator=NOTICE_QUEUE.iterator();
                while (iterator.hasNext()) {
                    QueuedNotice waiting=iterator.next();
                    if (isLowestPriorityNotice(waiting.type) && waiting.channelKey.equals(channelKey)) iterator.remove();
                }
            } else if (latestOnly) dropQueuedNoticesOfTypeLocked(safeType);
            boolean sameTelemetryChannel = isLowestPriorityNotice(safeType)
                    && isLowestPriorityNotice(noticeType) && noticeChannelKey.equals(channelKey);
            if (latestOnly && noticePersistent == persistent && noticeChannelKey.equals(channelKey)
                    && (noticeType == safeType || sameTelemetryChannel)) {
                publishActiveNoticeLocked(safeType,safeTitle,safeValue,persistent,
                        noticeUsesQueueInterval,now,expiresAt,noticeType == safeType);
                noticeChannelKey=channelKey;
                return;
            }
            if (noticeType == IslandNoticeType.NONE) {
                publishActiveNoticeLocked(safeType,safeTitle,safeValue,persistent,false,now,expiresAt);
                noticeChannelKey=channelKey;
                return;
            }
            NoticePriority incomingPriority=noticePriority(safeType,persistent);
            NoticePriority currentPriority=noticePriority(noticeType,noticePersistent);
            boolean protectedResume=noticeProtectedResume && NOTICE_VISIBLE_CLOCK.elapsed() < 700L;
            if (IslandNoticeRules.preempts(incomingPriority.rank,currentPriority.rank,noticePersistent,
                    persistent,isInstantStateChannel(safeType),protectedResume)) {
                preserveActiveQueuedNoticeLocked(now);
                publishActiveNoticeLocked(safeType,safeTitle,safeValue,persistent,false,now,expiresAt);
                noticeChannelKey=channelKey;
                if (persistent && originalDeadline > 0L) noticeDeadlineAt=originalDeadline;
                return;
            }
            markQueuedNoticesUseQueueIntervalLocked();
            QueuedNotice waiting=new QueuedNotice(safeType,safeTitle,safeValue,persistent,true,expiresAt,
                    -1L,persistent ? originalDeadline > 0L ? originalDeadline
                    : now + persistentNoticeTimeoutMillis(safeType) : 0L);
            waiting.channelKey=channelKey;
            enqueueQueuedNoticeLocked(waiting);
        }
    }

    private static void enqueueQueuedNoticeLocked(QueuedNotice notice) {
        enqueueQueuedNoticeLocked(notice,false);
    }

    private static void enqueueQueuedNoticeLocked(QueuedNotice notice,boolean resumeBeforePeers) {
        if (notice == null) return;
        if (NOTICE_QUEUE.isEmpty() || (resumeBeforePeers ? NOTICE_QUEUE.peekLast().priority.rank > notice.priority.rank
                : NOTICE_QUEUE.peekLast().priority.rank >= notice.priority.rank)) {
            NOTICE_QUEUE.addLast(notice);
            return;
        }
        Deque<QueuedNotice> reordered = new ArrayDeque<QueuedNotice>(NOTICE_QUEUE.size() + 1);
        boolean inserted = false;
        for (QueuedNotice current : NOTICE_QUEUE) {
            if (!inserted && (current.priority.rank < notice.priority.rank
                    || resumeBeforePeers && current.priority.rank == notice.priority.rank)) {
                reordered.addLast(notice);
                inserted = true;
            }
            reordered.addLast(current);
        }
        if (!inserted) reordered.addLast(notice);
        NOTICE_QUEUE.clear();
        NOTICE_QUEUE.addAll(reordered);
    }

    private static void dropQueuedOperationLocked(String channelKey) {
        java.util.Iterator<QueuedNotice> iterator=NOTICE_QUEUE.iterator();
        while (iterator.hasNext()) {
            QueuedNotice waiting=iterator.next();
            if (waiting.persistent && waiting.channelKey.equals(channelKey)) iterator.remove();
        }
    }


    private static void dropQueuedNoticesOfTypeLocked(IslandNoticeType type) {
        java.util.Iterator<QueuedNotice> iterator = NOTICE_QUEUE.iterator();
        while (iterator.hasNext()) {
            if (iterator.next().type == type) iterator.remove();
        }
    }


    private static QueuedNotice pollNextNoticeLocked(long now) {
        while (!NOTICE_QUEUE.isEmpty()) {
            QueuedNotice next = NOTICE_QUEUE.removeFirst();
            if (next.expiresAt <= 0L || now < next.expiresAt) return next;
        }
        return null;
    }
    private static void completePersistentNotice(IslandNoticeType loadingType, IslandNoticeType resultType,
                                                 String title, String value) {
        completePersistentNotice(loadingType,resultType,title,value,loadingType.name());
    }

    private static void completePersistentNotice(IslandNoticeType loadingType,IslandNoticeType resultType,
                                                 String title,String value,String channelKey) {
        long now = System.currentTimeMillis();
        synchronized (NOTICE_QUEUE_LOCK) {
            dropQueuedOperationLocked(channelKey);
            if (noticeType == loadingType && noticePersistent && noticeChannelKey.equals(channelKey)) {
                boolean queueMode = !NOTICE_QUEUE.isEmpty();
                if (queueMode) markQueuedNoticesUseQueueIntervalLocked();
                publishActiveNoticeLocked(resultType, safeNoticeValue(title, "状态"),
                        safeNoticeValue(value, "—"), false, queueMode, now);
                return;
            }
            publishNotice(resultType, title, value);
        }
    }
    private static void completePersistentNoticeSilently(IslandNoticeType loadingType, String channelKey) {
        long now = System.currentTimeMillis();
        synchronized (NOTICE_QUEUE_LOCK) {
            dropQueuedOperationLocked(channelKey);
            if (noticeType != loadingType || !noticePersistent || !noticeChannelKey.equals(channelKey)) return;
            QueuedNotice next = pollNextNoticeLocked(now);
            if (next != null) restoreQueuedNoticeLocked(next, now);
            else publishActiveNoticeLocked(IslandNoticeType.NONE, "", "", false, false, now);
        }
    }

    private static NoticePriority noticePriority(IslandNoticeType type, boolean persistent) {
        if (isLowestPriorityNotice(type)) return NoticePriority.LOW;
        if (isHighPriorityNotice(type)) return NoticePriority.HIGH;
        if (isInstantStateChannel(type)) return NoticePriority.INSTANT;
        return NoticePriority.NORMAL;
    }

    private static boolean isHighPriorityNotice(IslandNoticeType type) {
        return type == IslandNoticeType.PLAYBACK_ERROR
                || type == IslandNoticeType.NETWORK_ERROR
                || type == IslandNoticeType.REFRESH_ERROR
                || type == IslandNoticeType.PLAYLIST_TRACK_ADD_ERROR
                || type == IslandNoticeType.GD_SOURCE_ERROR
                || type == IslandNoticeType.MODEL_INFERENCE_FAILURE
                ;
    }

    private static boolean isLowestPriorityNotice(IslandNoticeType type) {
        return type == IslandNoticeType.LISTENING_DURATION_SUCCESS
                || type == IslandNoticeType.LISTENING_DURATION_ERROR
                || type == IslandNoticeType.NETEASE_UPLOADING
                || type == IslandNoticeType.RECENT_PLAY_SUCCESS || type == IslandNoticeType.RECENT_PLAY_ERROR;
    }


    private static boolean isInstantStateChannel(IslandNoticeType type) {
        return type == IslandNoticeType.THEME
                || type == IslandNoticeType.STYLE
                || type == IslandNoticeType.SCALE
                || type == IslandNoticeType.VOLUME
                || type == IslandNoticeType.QUALITY
                || type == IslandNoticeType.PLAYBACK_TOGGLE;
    }
    private static void preserveActiveQueuedNoticeLocked(long now) {
        if (noticeType == IslandNoticeType.NONE) return;
        long remaining=Math.max(0L,noticeBudgetMillis - NOTICE_VISIBLE_CLOCK.elapsed());
        if (!noticePersistent && remaining == 0L) return; // 这一张已经实际看完，不必重复。
        QueuedNotice interrupted=new QueuedNotice(noticeType,noticeTitle,noticeValue,noticePersistent,
                noticeUsesQueueInterval,noticeExpiresAt,remaining,noticeDeadlineAt);
        interrupted.channelKey=noticeChannelKey;
        enqueueQueuedNoticeLocked(interrupted,true);
    }

    private static void markQueuedNoticesUseQueueIntervalLocked() {
        for (QueuedNotice notice : NOTICE_QUEUE) {
            notice.useQueueInterval = true;
        }
    }

    private static void publishActiveNoticeLocked(IslandNoticeType type, String title, String value,
                                                   boolean persistent, boolean useQueueInterval, long shownAt) {
        publishActiveNoticeLocked(type, title, value, persistent, useQueueInterval, shownAt, 0L);
    }

    private static void publishActiveNoticeLocked(IslandNoticeType type, String title, String value,
                                                   boolean persistent, boolean useQueueInterval, long shownAt,
                                                   long expiresAt) {
        publishActiveNoticeLocked(type,title,value,persistent,useQueueInterval,shownAt,expiresAt,false);
    }


    private static void publishActiveNoticeLocked(IslandNoticeType type, String title, String value,
                                                   boolean persistent, boolean useQueueInterval, long shownAt,
                                                   long expiresAt, boolean keepBudget) {
        noticeDeadlineAt=!persistent ? 0L : keepBudget && noticeDeadlineAt > 0L
                ? noticeDeadlineAt : shownAt + persistentNoticeTimeoutMillis(type);
        if (!keepBudget) {
            NOTICE_VISIBLE_CLOCK.reset();
            noticeProtectedResume=false;
            noticeBudgetMillis=Math.max(IslandNoticeRules.minimumVisibleMillis(noticePriority(type,persistent).rank,
                    isInstantStateChannel(type)),noticeHoldMillis(useQueueInterval));
        }
        if (keepBudget && !persistent && isInstantStateChannel(type)
                && (!title.equals(noticeTitle) || !value.equals(noticeValue))) {
            noticeBudgetMillis=Math.max(noticeBudgetMillis, NOTICE_VISIBLE_CLOCK.elapsed() + 500L);
        }
        noticeType=type; noticeTitle=title; noticeValue=value;
        noticeChannelKey=type.name();
        noticeExpiresAt=expiresAt; noticePersistent=persistent;
        noticeUsesQueueInterval=useQueueInterval; noticeShownAt=shownAt; noticeRevision++;
    }

    private static void restoreQueuedNoticeLocked(QueuedNotice next,long now) {
        publishActiveNoticeLocked(next.type,next.title,next.value,next.persistent,next.useQueueInterval,
                now,next.expiresAt);
        noticeChannelKey=next.channelKey;
        if (next.remainingVisibleMillis >= 0L) {
            noticeBudgetMillis=next.remainingVisibleMillis;
            noticeProtectedResume=true;
        }
        if (next.persistent && next.deadlineAt > 0L) noticeDeadlineAt=next.deadlineAt;
    }
    private static void pauseNoticeClock() {
        synchronized (NOTICE_QUEUE_LOCK) { NOTICE_VISIBLE_CLOCK.pause(); }
    }


    private static void recordNoticePresentation(long revision, boolean presented, long now) {
        synchronized (NOTICE_QUEUE_LOCK) {
            if (noticeRevision != revision) return;
            if (presented) NOTICE_VISIBLE_CLOCK.record(now);
            else NOTICE_VISIBLE_CLOCK.pause();
        }
    }

    private static void advanceQueuedNotice(long now) {
        synchronized (NOTICE_QUEUE_LOCK) {
            List<QueuedNotice> timedOut=new ArrayList<QueuedNotice>();
            java.util.Iterator<QueuedNotice> waitingIterator=NOTICE_QUEUE.iterator();
            while (waitingIterator.hasNext()) {
                QueuedNotice waiting=waitingIterator.next();
                boolean stalled=waiting.type == IslandNoticeType.TRANSCODING && waiting.persistent
                        && waiting.channelKey.equals(transcodeChannelKey) && transcodeProgressAdvancedAt > 0L
                        ? now - transcodeProgressAdvancedAt >= TRANSCODE_STALL_TIMEOUT_MILLIS
                        : waiting.persistent && waiting.deadlineAt > 0L && now >= waiting.deadlineAt;
                if (stalled) { waitingIterator.remove(); timedOut.add(waiting); }
            }
            for (QueuedNotice waiting:timedOut) enqueueQueuedNoticeLocked(timeoutNotice(waiting));
            if (!timedOut.isEmpty() && noticeType != IslandNoticeType.NONE
                    && noticePriority(noticeType,noticePersistent).rank < NoticePriority.HIGH.rank) {
                preserveActiveQueuedNoticeLocked(now);
                QueuedNotice urgent=pollNextNoticeLocked(now);
                if (urgent != null) restoreQueuedNoticeLocked(urgent,now);
            }
            if (noticeType == IslandNoticeType.NONE) {
                QueuedNotice ready=pollNextNoticeLocked(now);
                if (ready != null) restoreQueuedNoticeLocked(ready,now);
                return;
            }

            if (noticePersistent) {
                if (isPersistentNoticeTimedOut(now)) {
                    boolean queueMode = !NOTICE_QUEUE.isEmpty();
                    if (queueMode) markQueuedNoticesUseQueueIntervalLocked();
                    if (noticeType == IslandNoticeType.REFRESHING) {
                        publishActiveNoticeLocked(IslandNoticeType.REFRESH_ERROR, "歌单同步超时",
                                "30 秒内未收到结果 · 请稍后重试", false, queueMode, now);
                    } else if (noticeType == IslandNoticeType.GD_SOURCE_LOADING) {
                        publishActiveNoticeLocked(IslandNoticeType.GD_SOURCE_ERROR, "GD音乐台链接超时",
                                "45 秒内未获取到播放链接 · 请稍后重试", false, queueMode, now);
                    } else if (noticeType == IslandNoticeType.PLAYLIST_TRACK_ADDING) {
                        publishActiveNoticeLocked(IslandNoticeType.PLAYLIST_TRACK_ADD_ERROR, "加入歌单超时",
                                "20 秒内未收到确认 · 请稍后重试", false, queueMode, now);
                    } else if (noticeType == IslandNoticeType.TRANSCODING) {
                        if (noticeChannelKey.equals(transcodeChannelKey)) {
                            transcoding = false;
                            transcodeProgress = 0.0;
                        }
                        publishActiveNoticeLocked(IslandNoticeType.PLAYBACK_ERROR, "转码无响应",
                                "30 秒内解码进度没有变化 · 已结束提示", false, queueMode, now);
                    } else if (noticeType == IslandNoticeType.MODEL_INFERENCE) {
                        publishActiveNoticeLocked(IslandNoticeType.MODEL_INFERENCE_FAILURE,"模型推理超时",
                                noticeValue + " · 已结束等待，后续结果仍会独立通知",false,queueMode,now);
                    } else {
                        QueuedNotice next = pollNextNoticeLocked(now);
                        if (next != null) {
                            restoreQueuedNoticeLocked(next,now);
                        } else {
                            publishActiveNoticeLocked(IslandNoticeType.NONE, "", "", false, false, now);
                        }
                    }
                }
                return;
            }
            boolean realTimeExpired=noticeExpiresAt > 0L && now >= noticeExpiresAt;
            if (!realTimeExpired && NOTICE_VISIBLE_CLOCK.elapsed() < noticeBudgetMillis) return;

            QueuedNotice next = pollNextNoticeLocked(now);
            if (next != null) {
                restoreQueuedNoticeLocked(next,now);
                return;
            }

            publishActiveNoticeLocked(IslandNoticeType.NONE, "", "", false, false, now);
        }
    }

    private static QueuedNotice timeoutNotice(QueuedNotice waiting) {
        IslandNoticeType error=waiting.type == IslandNoticeType.REFRESHING ? IslandNoticeType.REFRESH_ERROR
                : waiting.type == IslandNoticeType.GD_SOURCE_LOADING ? IslandNoticeType.GD_SOURCE_ERROR
                : waiting.type == IslandNoticeType.PLAYLIST_TRACK_ADDING ? IslandNoticeType.PLAYLIST_TRACK_ADD_ERROR
                : waiting.type == IslandNoticeType.MODEL_INFERENCE ? IslandNoticeType.MODEL_INFERENCE_FAILURE
                : IslandNoticeType.PLAYBACK_ERROR;
        if (waiting.type == IslandNoticeType.TRANSCODING && waiting.channelKey.equals(transcodeChannelKey)) {
            transcoding=false; transcodeProgress=0.0;
        }
        return new QueuedNotice(error,waiting.title + "超时",waiting.value + " · 未收到完成结果，请稍后重试",
                false,true,0L);
    }
    private static boolean isPersistentNoticeTimedOut(long now) {
        if (noticeShownAt <= 0L) return false;
        if (noticeType == IslandNoticeType.TRANSCODING && noticeChannelKey.equals(transcodeChannelKey)) {
            long advancedAt = transcodeProgressAdvancedAt;
            return advancedAt > 0L && now - advancedAt >= TRANSCODE_STALL_TIMEOUT_MILLIS;
        }
        return noticeDeadlineAt > 0L && now >= noticeDeadlineAt;
    }
    private static long persistentNoticeTimeoutMillis(IslandNoticeType type) {
        if (type == IslandNoticeType.REFRESHING) return PLAYLIST_REFRESH_NOTICE_TIMEOUT_MILLIS;
        if (type == IslandNoticeType.GD_SOURCE_LOADING) return GD_SOURCE_NOTICE_TIMEOUT_MILLIS;
        if (type == IslandNoticeType.PLAYLIST_TRACK_ADDING) return PLAYLIST_TRACK_ADD_NOTICE_TIMEOUT_MILLIS;
        if (type == IslandNoticeType.TRANSCODING) return TRANSCODE_STALL_TIMEOUT_MILLIS;
        if (type == IslandNoticeType.MODEL_INFERENCE) return MODEL_INFERENCE_TIMEOUT_MILLIS;
        return DEFAULT_PERSISTENT_NOTICE_TIMEOUT_MILLIS;
    }
    private static final class QueuedNotice {
        private final IslandNoticeType type;
        private final String title;
        private final String value;
        private final boolean persistent;
        private final NoticePriority priority;
        private boolean useQueueInterval;

        private final long expiresAt;
        private final long remainingVisibleMillis;
        private final long deadlineAt;
        private String channelKey;

        private QueuedNotice(IslandNoticeType type, String title, String value,
                             boolean persistent, boolean useQueueInterval, long expiresAt) {
            this(type,title,value,persistent,useQueueInterval,expiresAt,-1L,0L);
        }

        private QueuedNotice(IslandNoticeType type,String title,String value,boolean persistent,
                             boolean useQueueInterval,long expiresAt,long remainingVisibleMillis,long deadlineAt) {
            this.channelKey=type.name();
            this.remainingVisibleMillis=remainingVisibleMillis;
            this.deadlineAt=deadlineAt;
            this.type = type;
            this.title = title;
            this.value = value;
            this.persistent = persistent;
            this.priority = noticePriority(type, persistent);
            this.useQueueInterval = useQueueInterval;
            this.expiresAt = expiresAt;
        }
    }

    private static String safeNoticeValue(String value, String fallback) {
        return value == null || value.trim().isEmpty() ? fallback : value.trim();
    }
    public static boolean isDownloadActive() {
        return downloading;
    }
    public static void beginDownload() {
        downloadProgress = 0.0;
        downloadSpeed = "0 b/s";
        downloadCompletedAt = 0L;
        downloadStartedAt = System.currentTimeMillis();
        downloading = true;
    }
    public static void updateProgress(double progress) {
        downloadProgress = DynamicIslandMath.clamp01(progress);
        if (progress >= 1.0) {
            downloadCompletedAt = System.currentTimeMillis();
            downloading = false;
        }
    }

    public static void updateSpeed(String speed) {
        downloadSpeed = speed == null ? "" : speed;
    }
    public static void finishDownload() {
        downloadProgress = 1.0;
        downloadCompletedAt = System.currentTimeMillis();
        downloading = false;
    }


    public static void cancelDownload() {
        downloadProgress = 0.0;
        downloadStartedAt = 0L;
        downloadCompletedAt = 0L;
        downloading = false;
    }

    private void renderIsolated(Runnable renderer, boolean correctionLayer) {
        SkijaGfx.pushAttrib();
        api.getGLStateManager().pushMatrix();
        try {
            SkijaGfx.setBlendMode(io.github.humbleui.skija.BlendMode.SRC_OVER);
            SkijaGfx.setColor(1f, 1f, 1f, 1f);
            if (correctionLayer) {
                api.getGLStateManager().scale(WindowAdaptiveScale.correctionX(),
                        WindowAdaptiveScale.correctionY(), 1);
            }
            renderer.run();
        } finally {
            api.getGLStateManager().popMatrix();
            SkijaGfx.popAttrib();
        }
    }

    private static double[] musicMouseLayout() {
        try {
            net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
            if (mc == null || mc.getWindow() == null) return null;
            int framebufferWidth = Math.max(1, mc.getWindow().getWidth());
            int framebufferHeight = Math.max(1, mc.getWindow().getHeight());
            double layoutWidth = RenderSystem.getLayoutWidth();
            double layoutHeight = RenderSystem.getLayoutHeight();
            if (layoutWidth <= 1.0 || layoutHeight <= 1.0) return null;
            double mx = com.muoniumplayer.compat.lwjgl2.Mouse.getX() * layoutWidth / (double) framebufferWidth;
            double my = (framebufferHeight - 1 - com.muoniumplayer.compat.lwjgl2.Mouse.getY())
                    * layoutHeight / (double) framebufferHeight;
            return new double[]{mx, my};
        } catch (Throwable t) {
            return null;
        }
    }

    private enum IslandNoticeType {
        NONE,
        THEME,
        STYLE,
        SCALE,
        VOLUME,
        QUALITY,
        REFRESHING,
        REFRESH_SUCCESS,
        REFRESH_ERROR,
        PLAYLIST_TRACK_ADDING,
        PLAYLIST_TRACK_ADD_SUCCESS,
        PLAYLIST_TRACK_ALREADY_EXISTS,
        PLAYLIST_TRACK_ADD_ERROR,
        TRANSCODING,
        TRANSCODE_SUCCESS,
        PLAYBACK_ERROR,
        NETWORK_SUCCESS,
        NETWORK_ERROR,
        NETEASE_UPLOADING,
        RECENT_PLAY_SUCCESS,
        RECENT_PLAY_ERROR,
        LISTENING_DURATION_SUCCESS,
        LISTENING_DURATION_ERROR,
        GD_SOURCE_LOADING,
        GD_SOURCE_SUCCESS,
        GD_SOURCE_HEALTHY,
        GD_SOURCE_ERROR,
        AUTOMIX,

        MODEL_INFERENCE,
        MODEL_INFERENCE_SUCCESS,
        MODEL_INFERENCE_FAILURE,

        AUTOMIX_BLENDING,
        PLAY_NEXT,
        PLAYBACK_TOGGLE,

        FONT_ASSET,

        FONT_ASSET_SUCCESS,

        FONT_ASSET_ERROR,

        LX_TRANSPILER,

        LX_TRANSPILER_SUCCESS,

        LX_TRANSPILER_ERROR,

        ZSTD_NATIVE,

        ZSTD_NATIVE_SUCCESS,

        ZSTD_NATIVE_ERROR,

        QISHUI_BACKEND,

        QISHUI_BACKEND_SUCCESS,

        QISHUI_BACKEND_ERROR,

        APPLE_GAMDL,

        APPLE_GAMDL_SUCCESS,

        APPLE_GAMDL_ERROR,

        AMBIENT_SCENE
    }


}
