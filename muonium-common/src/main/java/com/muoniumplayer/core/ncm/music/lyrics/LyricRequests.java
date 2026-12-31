package com.muoniumplayer.core.ncm.music.lyrics;

import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.ncm.music.PlaybackSession;
import com.muoniumplayer.core.ncm.music.PlaybackPerformance;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.ncm.music.dto.User;
import com.muoniumplayer.core.screens.ncm.LyricLine;
import com.muoniumplayer.core.utils.other.multithreading.LatestWork;
import com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** 当前声源的歌词请求。会话防切歌，票据防同一会话内重取、换源或手动选词时的乱序。 */
public final class LyricRequests {
    private static final LatestWork LOADS = new LatestWork("Muonium-Lyrics", 2);
    private static final long MISS_TTL = TimeUnit.SECONDS.toNanos(45);
    private static final LinkedHashMap<String, Long> MISSES = new LinkedHashMap<>(64, .75f, true);

    private LyricRequests() {}

    static synchronized boolean missed(String key, long now) {
        Long timestamp = MISSES.get(key);
        if (timestamp == null) return false;
        if (now - timestamp < MISS_TTL) return true;
        MISSES.remove(key);
        return false;
    }

    static synchronized void rememberMiss(String key, long now) {
        MISSES.put(key, now);
        if (MISSES.size() > 64) MISSES.remove(MISSES.keySet().iterator().next());
    }

    static synchronized void retry(String key) {
        MISSES.remove(key);
    }

    /** 不清单曲手选或时间偏移。切换来源后，前一次的未命中记录不再适用。 */
    public static synchronized void changeDefaultSource(int source) {
        int next = LyricSourceMemory.clamp(source);
        if (com.muoniumplayer.core.settings.HudConfig.defaultLyricSource == next) return;
        com.muoniumplayer.core.settings.HudConfig.defaultLyricSource = next;
        refreshAutomatic();
    }

    public static synchronized void changePriority(LyricPriority next) {
        if (com.muoniumplayer.core.settings.HudConfig.lyricPriority.equals(next)) return;
        com.muoniumplayer.core.settings.HudConfig.lyricPriority = next;
        refreshAutomatic();
    }

    private static void refreshAutomatic() {
        MISSES.clear();
        Music music = CloudMusic.currentlyPlaying;
        PlaybackSession session = CloudMusic.currentSession;
        if (!matches(session, music) || music.isCloudSong()) return;
        if (LyricSelection.source(music) == LyricSourceMemory.AUTO && LyricSelection.pinned(music) == null)
            request(music, session, null);
    }

    public static synchronized void request(Music music, PlaybackSession session, File playbackFile) {
        if (!matches(session, music)) return;
        LyricCacheStore.cancelObsoletePrefetch(session.trackKey);
        long started = System.nanoTime();
        LOADS.submit(ticket -> {
            if (!session.isActive()) return;
            // Hydrate the offset table on this worker. The client still reads the latest edit at commit.
            LyricOffsetMemory.read(session.trackKey);
            if (!ticket.current() || !session.isActive()) return;
            boolean cachedMiss = missed(session.trackKey, System.nanoTime());
            LyricLoadService.LyricLoadResult result = cachedMiss
                    ? LyricLoadService.LyricLoadResult.empty() : resolve(music, session, playbackFile, ticket);
            if (!ticket.current() || !session.isActive()) return;
            List<LyricLine> lines = result.lines == null ? List.of() : result.lines;
            var timeline = LyricTimelineSupport.prepare(result.rawJson, lines);
            if (!ticket.current() || !session.isActive()) return;
            MultiThreadingUtil.runOnMainThread(() -> {
                if (!ticket.current() || !matches(session, CloudMusic.currentlyPlaying)) return;
                session.pendingLyrics = lines;
                if (!cachedMiss) {
                    if (lines.isEmpty()) rememberMiss(session.trackKey, System.nanoTime());
                    else retry(session.trackKey);
                }
                LyricLoadService.publishSource(session.trackKey, lines.isEmpty() ? -1 : result.source);
                // 命中负缓存也要提交当前曲目的空时间轴，不能留下上一首的归属。
                CloudMusic.applyPreparedLyrics(session, timeline);
                PlaybackPerformance.elapsed(PlaybackPerformance.Metric.LYRICS, started);
            });
        });
    }

    public static void preload(Music next, PlaybackSession session, java.util.function.BooleanSupplier valid) {
        if (!session.isActive() || !valid.getAsBoolean() || missed(next.getStableKey(), System.nanoTime())) return;
        LyricCacheStore.prefetch(next, () -> session.isActive() && valid.getAsBoolean());
    }

    static boolean matches(PlaybackSession session, Music current) {
        return session != null && session.isActive() && current != null && session.trackKey.equals(current.getStableKey());
    }

    private static LyricLoadService.LyricLoadResult resolve(Music music, PlaybackSession session,
                                                            File playbackFile, LatestWork.Ticket ticket) {
        try {
            User profile = CloudMusic.profile;
            File embedded = music.isLocal() ? music.localFile()
                    : music.isCloudSong() ? LyricLoadService.resolveEmbeddedLyricFile(playbackFile) : null;
            return LyricLoadService.load(music, music.getId(), profile == null ? 0L : profile.getId(),
                    embedded, () -> ticket.current() && session.isActive());
        } catch (Throwable failure) {
            System.err.println("[Music] lyric load failed for " + session.trackKey + ": " + failure);
            return LyricLoadService.LyricLoadResult.empty();
        }
    }
}
