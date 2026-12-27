package com.muoniumplayer.core.ncm.music.preload;

import com.muoniumplayer.core.ncm.music.Quality;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.utils.other.multithreading.BackgroundWork;

import java.io.File;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * 只下载下一首的后台任务。播放器提供状态锁和有效性检查，缓存与实际取流仍走播放链路。
 * 未交接的专属下载随预取撤销。接管后只有新所有者能撤销传输。
 */
public final class AudioPrefetch {
    private static final long AUDIO_PREFETCH_AFTER_MILLIS = 3_000L;
    private static final long AUDIO_PREFETCH_RETRY_MILLIS = 60_000L;
    private static final int MAX_AUDIO_PREFETCH_ATTEMPTS = 2;

    private final RetryWindow budget = new RetryWindow(MAX_AUDIO_PREFETCH_ATTEMPTS, AUDIO_PREFETCH_RETRY_MILLIS);
    private final Object stateLock;
    private final Function<Runnable, CompletableFuture<Void>> submit;
    private volatile Attempt active;

    public AudioPrefetch(Object stateLock) {
        this(stateLock, BackgroundWork::submit);
    }

    AudioPrefetch(Object stateLock, Function<Runnable, CompletableFuture<Void>> submit) {
        this.stateLock = stateLock;
        this.submit = submit;
    }

    public boolean running() {
        return active != null;
    }

    public boolean ready(long now) {
        return !running() && budget.ready(now);
    }

    public boolean due(long position, long duration) {
        return duration > 0 && position >= AUDIO_PREFETCH_AFTER_MILLIS;
    }

    /** 先登记再投递。拒绝、异常和正常结束都只释放本次占用的槽位。 */
    public void start(long now, BooleanSupplier valid, Consumer<Attempt> work) {
        synchronized (stateLock) {
            if (!ready(now) || !valid.getAsBoolean()) return;
            budget.defer(now);
            Attempt attempt = new Attempt(valid);
            active = attempt;
            try {
                attempt.job = submit.apply(() -> {
                    if (attempt.current()) work.accept(attempt);
                });
                attempt.job.whenComplete((unused, failure) -> {
                    synchronized (stateLock) {
                        if (active == attempt) active = null;
                    }
                });
            } catch (RuntimeException rejected) {
                if (active == attempt) active = null;
                throw rejected;
            }
        }
    }

    /** Only an actual download can be joined. URL resolution already shares its own in-flight request. */
    public CompletableFuture<File> transferring(Music song, Quality quality) {
        synchronized (stateLock) {
            Attempt current = active;
            if (current == null || !current.current() || current.song != song
                    || current.quality != quality || current.transfer == null) return null;
            current.claimed = true;
            return current.transfer;
        }
    }

    public void cancel() {
        synchronized (stateLock) {
            Attempt previous = active;
            active = null;
            if (previous != null) {
                if (!previous.claimed && previous.transfer != null) previous.transfer.cancel(false);
                if (previous.job != null) previous.job.cancel(false);
            }
        }
    }

    public void reset() {
        synchronized (stateLock) {
            cancel();
            budget.reset();
        }
    }

    private static final class Transfer extends CompletableFuture<File> {
        volatile long progress;
    }

    /** A slow but progressing download retains its slot. A stalled one yields to interactive playback. */
    public static boolean waiting(CompletableFuture<File> future, boolean natural, long elapsed, long now) {
        if (future.isDone() || elapsed >= 90_000_000_000L) return false;
        long idle = elapsed;
        if (future instanceof Transfer tracked) {
            long last = tracked.progress;
            if (last != 0) idle = Math.min(idle, now - last);
        }
        return idle < (natural ? 25_000_000_000L : 6_000_000_000L);
    }

    public final class Attempt {
        private final BooleanSupplier valid;
        private CompletableFuture<Void> job;
        private boolean charged;
        private boolean claimed;
        private Music song;
        private Quality quality;
        private Transfer transfer;

        public boolean beginTransfer(Music selected, Quality requested) {
            return beginTransfer(selected, requested, null);
        }

        public boolean beginTransfer(Music selected, Quality requested, Runnable abort) {
            synchronized (stateLock) {
                if (!current() || !charged || transfer != null) return false;
                song = selected;
                quality = requested;
                transfer = new Transfer();
                if (abort != null) transfer.whenComplete((file, error) -> {
                    if (transfer.isCancelled()) abort.run();
                });
                return true;
            }
        }

        public void noteProgress() {
            Transfer current = transfer;
            if (current != null) current.progress = System.nanoTime();
        }

        public void finishTransfer(File playable) {
            if (transfer != null) transfer.complete(playable);
        }

        private Attempt(BooleanSupplier valid) {
            this.valid = valid;
        }

        public boolean current() {
            return active == this && valid.getAsBoolean();
        }

        /** 只有后台探测到缓存未命中，才消耗一次解析预算。 */
        public boolean claimMiss() {
            synchronized (stateLock) {
                if (charged || !current()) return false;
                charged = true;
                budget.charge();
                return true;
            }
        }
    }
}
