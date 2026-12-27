package com.muoniumplayer.core.screens.ncm.together;

import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.ncm.music.MusicPlatform;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiFunction;
import java.util.function.Supplier;

/** Only JDK types cross the optional IRC boundary. Playback consent belongs to one login. */
public final class PlayerSocial {
    private static Supplier<String> session;
    private static BiFunction<String,String,CompletableFuture<String>> rpc;
    private static String consent = "", last = "";
    private static long nextCheck, refresh;
    private static CompletableFuture<String> publishing;
    static String warning = "";

    private PlayerSocial() {}

    public static Runnable register(Supplier<String> current,
            BiFunction<String,String,CompletableFuture<String>> send) {
        session = current;
        rpc = send;
        reset();
        return current == null ? null : PlayerSocial::tick;
    }

    static boolean installed() { return rpc != null; }
    static String login() { return session == null ? "" : session.get(); }
    static boolean sharing() { return !consent.isEmpty() && consent.equals(login()); }

    static CompletableFuture<String> call(String action, String value) {
        if (!installed() || login().isEmpty())
            return CompletableFuture.failedFuture(new IllegalStateException("请先登录 IRC"));
        return rpc.apply(action, value);
    }

    private static void reset() {
        consent = last = warning = "";
        nextCheck = refresh = 0;
        publishing = null;
    }

    static void toggle() {
        boolean stop = sharing();
        reset();
        if (stop) publishing = call("listening", "");
        else {
            consent = login();
            nextCheck = System.nanoTime();
        }
    }

    static String label(String title, String artists) {
        if (title == null || title.isBlank()) return "";
        String text = title + (artists == null || artists.isBlank() ? "" : " · " + artists);
        text = text.replaceAll("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}§/\\\\]+", " ").strip();
        if (text.length() <= 96) return text;
        return text.substring(0, Character.isHighSurrogate(text.charAt(94)) ? 94 : 95) + "…";
    }

    private static String current() {
        var snapshot = CloudMusic.getSnapshot();
        if (snapshot.music == null || snapshot.music.isLocal() || snapshot.music.getSource() == MusicPlatform.SMTC
                || snapshot.preparing
                || !snapshot.playing || !CloudMusic.isAudibleSnapshot(snapshot)) return "";
        return label(snapshot.music.getName(), snapshot.music.getArtistsName());
    }

    private static void tick() {
        update(System.nanoTime(), PlayerSocial::current);
    }

    static void update(long now, Supplier<String> playback) {
        if (publishing != null && publishing.isDone()) {
            boolean failed = publishing.isCompletedExceptionally();
            publishing = null;
            if (failed) {
                reset();
                warning = "分享已关闭，之前的状态最多保留 45 秒";
            }
        }
        if (consent.isEmpty()) return;
        if (!sharing()) { reset(); return; }
        if (now - nextCheck < 0) return;
        nextCheck = now + 3_000_000_000L;
        String track;
        try { track = playback.get(); }
        catch (RuntimeException unavailable) { track = ""; }
        if (track.equals(last) && (track.isEmpty() || now - refresh < 0)) return;
        last = track;
        refresh = now + 18_000_000_000L;
        publishing = call("listening", track);
    }
}
