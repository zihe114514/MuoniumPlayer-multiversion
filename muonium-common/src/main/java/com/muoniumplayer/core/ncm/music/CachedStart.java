package com.muoniumplayer.core.ncm.music;

import com.muoniumplayer.core.ncm.kugou.KuGouListenTogetherService;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.ncm.netease.NeteaseListenTogetherService;
import com.muoniumplayer.core.settings.MediaStorage;
import com.muoniumplayer.party.MpPartyClient;

import java.io.File;
import java.nio.file.Files;
import java.util.LinkedHashMap;

/** A validated, local playback candidate. No URL, credentials or engine handles are retained. */
record CachedStart(File file, String format) {
    // Requested tier and delivered quality can differ. Remember only newly published files.
    private record Origin(long bytes, long modified, Music.PlaybackQuality quality, boolean ordinary) {}
    private static final LinkedHashMap<File, Origin> ORIGINS = new LinkedHashMap<>(128, .75f, true);

    static void published(File raw, Music song) {
        Origin entry = new Origin(raw.length(), raw.lastModified(), song.getPlaybackQuality(),
                song.allowsCachedStart() && !MpPartyClient.inRoom()
                        && !NeteaseListenTogetherService.isActive() && !KuGouListenTogetherService.isActive());
        synchronized (ORIGINS) {
            ORIGINS.put(raw, entry);
            if (ORIGINS.size() > 256) ORIGINS.remove(ORIGINS.keySet().iterator().next());
        }
    }

    private static Origin origin(File raw) {
        Origin entry;
        synchronized (ORIGINS) { entry = ORIGINS.get(raw); }
        return entry != null && entry.bytes == raw.length() && entry.modified == raw.lastModified() ? entry : null;
    }

    private static boolean eligible(Music song) {
        return !PlaybackTransfer.cancelled() && song != null && song.allowsCachedStart()
                && (song.getDuration() <= 0 || song.durationCameFromDecoder() || song.getDuration() >= 90_000)
                && !MediaStorage.memoryOnly() && !MpPartyClient.inRoom()
                && !NeteaseListenTogetherService.isActive() && !KuGouListenTogetherService.isActive();
    }

    static CachedStart find(Music song) {
        if (!eligible(song)) return null;
        long started = System.nanoTime();
        PlaybackPerformance.Count.CACHE_PROBE.mark();
        Quality requested = CloudMusic.quality;
        if (requested == null) return null;
        try {
            PlaybackFiles.CacheIdentity identity = PlaybackFiles.cacheIdentity(song);
            File raw = PlaybackFiles.cachedAudioFile(null, null, song, requested, false);
            if (raw == null || !AudioCacheFiles.isManagedCacheFile(raw) || PlaybackTransfer.cancelled()) return null;
            try (CacheGuard lease = CacheGuard.playing(raw)) {
                if (lease == null) return null;
                Origin origin = origin(raw);
                if (origin != null && !origin.ordinary) return null;
                File decoded = AudioCacheFiles.getDecodedWavFile(raw);
                if (Files.isSymbolicLink(decoded.toPath())) return null;
                long duration = NativeAudioPreparation.reusableMillis(raw, decoded);
                if (duration < 0) {
                    // Progressive downloads can have a validated raw entity but no reusable PCM yet.
                    decoded = PlaybackFiles.resolvePlayableAudioFile(raw, song);
                    duration = NativeAudioPreparation.reusableMillis(raw, decoded);
                }
                if (!complete(song.getDuration(), song.durationCameFromDecoder(), duration)
                        || !eligible(song)
                        || CloudMusic.quality != requested || !identity.current(song)) {
                    return null;
                }
                song.setPlaybackQuality(origin == null ? Music.PlaybackQuality.UNKNOWN : origin.quality);
                PlaybackPerformance.Count.CACHE_HIT.mark();
                return new CachedStart(decoded, PlaybackFiles.audioFileExtension(raw.getName()));
            }
        } catch (RuntimeException | LinkageError unavailable) {
            // A failed cache probe is never a provider failure. Leave the ordinary resolver in charge.
            return null;
        } finally {
            PlaybackPerformance.elapsed(PlaybackPerformance.Metric.CACHE, started);
        }
    }

    static boolean complete(long declared, boolean inferred, long actual) {
        if (actual <= 0) return false;
        if (declared <= 0 || inferred) return actual >= 120_000L;
        // Short clips and previews can slip through a ratio-only duration check.
        return actual >= 90_000L && Math.abs(declared - actual) <= Math.max(2_000L, declared / 50L);
    }
}
