package com.muoniumplayer.render;

import com.muoniumplayer.ui.player.SPlayerStyle;
import com.muoniumplayer.util.logging.PrivateData;
import java.util.ArrayDeque;
import java.util.List;

/** Brief, non-modal messages above the player bar. Background jobs never own the canvas. */
public final class DesktopFeedback {
    private DesktopFeedback() {}

    private record Message(String text, boolean error, long started, long duration) {}
    private static final ArrayDeque<String> history = new ArrayDeque<>();
    private static volatile Message latest;
    private static volatile long downloadStart;
    private static volatile double progress;
    private static volatile String speed = "";
    private static volatile String converting;
    private static volatile double converted;

    public static synchronized List<String> recentNotices() { return List.copyOf(history); }

    private static String text(String label, String detail) {
        String value = detail == null || detail.isBlank() ? label : label + "  ·  " + detail;
        return PrivateData.redact(value.replace('\n', ' ').replace('\r', ' '));
    }

    private static synchronized void remember(String label, String detail) {
        String line = text(label, detail);
        if (line.equals(history.peekFirst())) return;
        history.addFirst(line);
        while (history.size() > 40) history.removeLast();
    }

    public static void notify(String label, String detail, boolean success) {
        remember(label, detail);
        announce(text(label, detail), !success);
    }

    private static void announce(String text, boolean error) {
        long now = System.nanoTime();
        Message active = latest;
        if (!error && active != null && active.error && now - active.started < active.duration) return;
        latest = new Message(text, error, now, error ? 4_000_000_000L : 2_000_000_000L);
    }

    public static void paint(double width, double bottom) {
        Message item = latest;
        long now = System.nanoTime();
        String label;
        float opacity = 1f;
        boolean error = false;
        if (item != null && now - item.started < item.duration) {
            label = item.text;
            error = item.error;
            opacity = Math.min(1f, Math.min((now - item.started) / 90_000_000f,
                    (item.duration - now + item.started) / 160_000_000f));
        } else if (converting != null) {
            label = "正在转换格式  " + Math.round(converted * 100) + "%";
        } else if (downloadStart != 0 && now - downloadStart > 1_500_000_000L) {
            label = "下载中  " + Math.round(progress * 100) + "%  " + speed;
        } else return;
        var font = SPlayerStyle.textSm(false);
        double w = Math.min(width - 26, Math.min(340, font.getStringWidthD(label) + 26));
        double x = (width - w) * .5, y = bottom - 32 + 3 * (1 - opacity);
        int ink = SPlayerStyle.onSurface();
        int accent = error ? 0xffdf5666 : SPlayerStyle.primary();
        SPlayerStyle.fill(x, y + 1, w, 23, 5, SPlayerStyle.a(0, .12, opacity));
        SPlayerStyle.fill(x, y, w, 23, 5, SPlayerStyle.a(SPlayerStyle.surface(), .99, opacity));
        SPlayerStyle.stroke(x, y, w, 23, 5, .7, SPlayerStyle.a(ink, .13, opacity));
        SPlayerStyle.circle(x + 8, y + 11.5, 2, SPlayerStyle.a(accent, 1, opacity));
        SPlayerStyle.text(font, label, x + 15, y + 11.5, w - 22, SPlayerStyle.a(ink, 1, opacity));
    }

    public static void beginDownload() { progress = 0; speed = ""; downloadStart = System.nanoTime(); }
    public static void updateProgress(double value) { if (Double.isFinite(value)) progress = Math.max(0, Math.min(1, value)); }
    public static void updateSpeed(String value) { speed = value == null ? "" : value; }
    public static void finishDownload() { downloadStart = 0; }
    public static void cancelDownload() { downloadStart = 0; }
    public static void beginTranscode(String track, String from, String to) { converted = 0; converting = track; }
    public static void updateTranscodeProgress(double value) { if (Double.isFinite(value)) converted = Math.max(0, Math.min(1, value)); }
    public static void updateTranscodeProgress(String track, double value) { if (track.equals(converting)) updateTranscodeProgress(value); }
    public static void cancelTranscode() { converting = null; }
    public static void cancelTranscode(String track) { if (track.equals(converting)) converting = null; }
    public static void finishTranscode(String track, String from, String to, long elapsed) { cancelTranscode(track); }

    public static void showTheme(String name) { remember("主题", name); }
    public static void showPlayerScale(int percent) { remember("界面缩放", percent + "%"); }
    public static void showVolume(int percent) { announce("音量  " + percent + "%", false); }
    public static void showPlaybackQuality(String quality, String format) { notify(quality, format, true); }
    public static void showPlaybackFailure(String song, String reason) { notify("播放失败 · " + song, reason, false); }
    public static void showQueuedNext(String song, int count) { notify("下一首播放", song, true); }
    public static void showQueuedNextStarted(String song) { remember("已切换", song); }
    public static void showSearchQueueFromRecentPlays(int count) { remember("已添加最近播放", count + " 首"); }
    public static void showPersonalFmPrefetched(String song) { remember("私人 FM 已准备", song); }
    public static void showListenTogetherVipSkip(String song, String reason) { remember(song, reason); }
    public static void showListenTogetherNothingPlayable(int skipped) { notify("没有可播放的歌曲", "跳过 " + skipped + " 首", false); }
    public static void showNetworkConnectionSuccess(String target) { remember(target, "连接成功"); }
    public static void showNetworkConnectionFailure(String target, String reason) { notify(target, reason, false); }
    public static void showPlaylistTrackAddInProgress(String name) { announce(text("正在添加", name), false); }
    public static void showPlaylistTrackAddSuccess(String name) { notify("已加入歌单", name, true); }
    public static void showPlaylistTrackAlreadyExists(String name) { notify("歌单中已有此曲", name, true); }
    public static void showPlaylistTrackAddFailure(String name, String message) { notify(name, message, false); }
    public static void showPlaylistRefreshInProgress() { announce("正在刷新歌单", false); }
    public static void showPlaylistRefreshSuccess(int count, long elapsed) { notify("歌单已刷新", count + " 个", true); }
    public static void showPlaylistRefreshFailure(String detail) { notify("刷新失败", detail, false); }
    public static void showCacheSweep(String detail, boolean ok) { notify("缓存管理", detail, ok); }
    public static void showExternalMedia(String detail, boolean ok) { notify("系统媒体", detail, ok); }
    public static void showModelOperationResult(String title, String detail, boolean ok) { notify(title, detail, ok); }
    public static void showAutomixToggle(boolean enabled, String detail) { notify(enabled ? "自动混音已开启" : "自动混音已关闭", detail, true); }
    public static void showAutomixArmed(String song) { remember("混音已准备", song); }
    public static void showAutomixHandover(String song) { remember("混音过渡", song); }
    public static void beginModelInference(String song, String models) { remember("正在分析", song); }
    public static void finishModelInference(String song, String models, long elapsed) { remember("分析完成", song); }
    public static void failModelInference(String song, String models) { remember("分析失败", song); }

    public static void showGdSourceResolving(String name) { remember("正在解析", name); }
    public static void showGdSourceFailure(String name, String reason) { notify(name, reason, false); }
    public static void showGdSourceResolved(String name, String format) { remember(name, format); }
    public static void showGdSearchFallback(String original, String served, boolean failed) { remember("搜索已切换至", served); }
    public static void showGdSearchFailure(String source, String reason) { notify(source, reason, false); }
    public static void showCrossSourceSearching(String song) { remember("正在查找其他音源", song); }
    public static void showCrossSourceSwitched(String song, String source) { remember(song, "已切换至 " + source); }
    public static void showCrossSourceFailure(String song, String reason) { notify(song, reason, false); }
    public static void showNeteaseUnblockSearching(String song) { remember("正在查找可用版本", song); }
    public static void showNeteaseUnblockFailure(String song) { remember("未找到可用版本", song); }
    public static void showNeteaseUnblocked(String song, String source, String format) { remember(song, source + " " + format); }
    public static void showNeteaseUploadStarted(String label) { remember("正在同步", label); }
    public static void showRecentPlayUploadSuccess(long elapsed) { remember("最近播放", "已同步"); }
    public static void showRecentPlayUploadFailure(long elapsed, String reason) { remember("最近播放同步失败", reason); }
    public static void showListeningDurationUploadSuccess(int seconds, long elapsed) { remember("听歌时长", "已同步"); }
    public static void showListeningDurationUploadFailure(int seconds, long elapsed, String reason) { remember("听歌时长同步失败", reason); }

    public static void showQishuiBackendInstalling() { remember("汽水音乐", "正在安装"); }
    public static void showQishuiBackendStarting() { remember("汽水音乐", "正在启动"); }
    public static void showQishuiBackendFailure(String reason) { notify("汽水音乐", reason, false); }
    public static void showQishuiBackendReady() { remember("汽水音乐", "已就绪"); }
    public static void showQishuiBackendProgress(int percent) { transfer("汽水音乐", percent); }
    public static void showLxTranspilerProgress(int percent) { transfer("音源组件", percent); }
    public static void showLxTranspilerReady() { remember("音源组件", "已就绪"); }
    public static void showLxTranspilerFailure(String reason) { remember("音源组件", reason); }
    public static void showZstdNativeReady() { remember("解压组件", "已就绪"); }
    public static void showZstdNativeProgress(int percent) { transfer("解压组件", percent); }
    public static void showZstdNativeFailure(String reason) { remember("解压组件", reason); }
    public static void showFontAssetReady() { remember("字体", "已就绪"); }
    public static void showFontAssetProgress(int percent) { transfer("字体", percent); }

    private static void transfer(String label, int percent) {
        if (percent == 0) remember(label, "开始下载");
    }

    public static void showFontAssetFailure(String reason) { remember("字体加载失败", reason); }
}
