package com.muoniumplayer.core.ncm.music;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicLongArray;
import java.util.concurrent.atomic.LongAdder;

/** Process-local stage timings. No song names, URLs, players or sessions are retained. */
public final class PlaybackPerformance {
    PlaybackPerformance() {}

    public enum Metric {
        START, SWITCH, GAP, CACHE, URL, DOWNLOAD, DECODE, STREAM, PREPARE, ARM, COVER, LYRICS, FRAME,
        SERVICES, RESTORE, OPEN, REOPEN, INTERACTIVE, HOME, PAGE, UPLOAD,
        SEARCH, PLAYLIST_FIRST, PLAYLIST_FULL, LIBRARY_EDIT, LIBRARY_SAVE, LIST_LAYOUT, SWITCH_LOOKUP, SWITCH_CHECK,
        RESUME_CAPTURE, RESUME_WRITE, RESTORE_QUEUE, HISTORY_SAVE, FAVORITE_LOAD, FAVORITE_WRITE, PLAYLIST_WRITE,
        QUEUE_BATCH, QUEUE_PANEL, QUEUE_MERGE, FM_LOAD;

        private final AtomicLongArray nanos = new AtomicLongArray(128);
        private final AtomicLong cursor = new AtomicLong();

        void add(long value) {
            if (value < 0) return;
            nanos.set((int) (cursor.getAndIncrement() & 127), value + 1);
        }

        /** Approximate during concurrent publication; sorting is restricted to explicit diagnostics. */
        public Summary summary() {
            long[] window = new long[nanos.length()];
            int n = 0;
            for (int i = 0; i < window.length; i++) {
                long value = nanos.get(i);
                if (value > 0) window[n++] = value - 1;
            }
            return summarize(window, n);
        }
    }

    public record Summary(int count, double medianMs, double p95Ms) {}
    static Summary summarize(long[] window, int n) {
        if (n == 0) return new Summary(0, 0, 0);
        Arrays.sort(window, 0, n);
        return new Summary(n, (window[(n - 1) / 2] + (double) window[n / 2]) / 2e6,
                window[(n * 95 - 1) / 100] / 1e6);
    }

    public enum Count {
        CACHE_HIT, CACHE_PROBE, PREPARED, REUSED, JOINED, CANCELLED, FAILED, REBUFFER, DIRECT, MERGED,
        RECONNECT, RECOVERED, RANGE_READY, RANGE_FALLBACK, REFRESHED, SEARCH_PROBE, SEARCH_HIT, SEARCH_JOIN, LIST_PROBE, LIST_HIT, LIST_JOIN,
        SWITCH_FOUND, SWITCH_MISSED, SWITCH_JOINED, SWITCH_KNOWN, SWITCH_CANCELLED, SWITCH_TIMEOUT, SWITCH_BUSY,
        ACCESS_DENIED, SOURCE_RECOVERED,
        RESUME_WRITES, RESUME_BYTES, RESUME_SKIPPED, RESUME_FAILURES, QUEUE_WRITES, HISTORY_WRITES,
        FAVORITE_LOADED, FAVORITE_RETRY, FAVORITE_OK, FAVORITE_FAILED, FAVORITE_JOINED, LIBRARY_STALE, PLAYLIST_OK, PLAYLIST_FAILED,
        QUEUE_BATCHES, QUEUE_INSERTED, QUEUE_MERGED, QUEUE_SKIPPED, QUEUE_REUSED, FM_STALE;
        private final LongAdder value = new LongAdder();
        public void mark() { value.increment(); }
        void add(long delta) { value.add(delta); }
        public long total() { return value.sum(); }
    }

    public static void elapsed(Metric metric, long start) {
        metric.add(System.nanoTime() - start);
    }

    private static long previousFrame;
    private static volatile long peakHeap;
    public static long peakHeapMiB() { return peakHeap >>> 20; }

    /** Render-thread only. Ignore long gaps while the game is suspended. */
    public static void frame(boolean active) {
        if (!active) { previousFrame = 0; return; }
        long now = System.nanoTime();
        long elapsed = now - previousFrame;
        if (previousFrame != 0 && elapsed < 2_000_000_000L) Metric.FRAME.add(elapsed);
        previousFrame = now;
    }

    // One observer per playback owner. The audio callback only writes timestamps on queue edges.
    private long request, previousEnd, nextHeapSample;
    private Metric mode;
    private int stalls;

    void begin(Metric mode, long request, long previousEnd) {
        this.mode = mode;
        this.request = request;
        this.previousEnd = previousEnd;
        stalls = 0;
    }

    void observe(AudioPlayer player) {
        var sound = player.player;
        if (sound == null) return;
        sample(sound.firstReadNanos(), sound.rebufferCount());
        long now = System.nanoTime();
        if (now - nextHeapSample >= 0) {
            Runtime runtime = Runtime.getRuntime();
            peakHeap = Math.max(peakHeap, runtime.totalMemory() - runtime.freeMemory());
            nextHeapSample = now + 1_000_000_000L;
        }
    }

    void sample(long first, int count) {
        if (count > stalls) Count.REBUFFER.value.add(count - stalls);
        stalls = count;
        if (first == 0 || mode == null) return;
        if (mode == Metric.GAP) {
            if (previousEnd != 0) Metric.GAP.add(first - previousEnd);
        } else if (request != 0) mode.add(first - request);
        mode = null;
    }
}
