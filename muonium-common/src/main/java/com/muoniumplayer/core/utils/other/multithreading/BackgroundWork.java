package com.muoniumplayer.core.utils.other.multithreading;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.FutureTask;
import java.util.concurrent.PriorityBlockingQueue;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 解码、转码、抽帧与缓存维护共用低优先级池。不能在这里同步等待同池任务。
 * 需要完整交付的任务保留排队顺序，播放预备可以有限插队，避免维护任务永久饥饿。
 * 只需要最后一次结果的请求用 {@link LatestWork}，不在本池累积过期任务。
 */
public final class BackgroundWork {

    private BackgroundWork() {
    }

    /**
     * 并发上限。留出核心给渲染与音频引擎：3 核及以下只给 1 条，再多也不超过 2 条。
     *
     * <p>上限刻意压得很低。这些任务单条就能吃满一个核（ffmpeg 默认还会自己开满线程，所以调用方额外
     * 传了 {@code -threads 1}），真正的瓶颈从来不是排队深度而是抢核。</p>
     */
    private static final int MAX_CONCURRENCY =
            Math.max(1, Math.min(2, Runtime.getRuntime().availableProcessors() - 2));

    private static final ThreadPoolExecutor EXECUTOR = create();

    // A superseded HTTP read may still be unwinding. Keep a second slot for the latest click.
    private static final ThreadPoolExecutor PLAYBACK = playbackExecutor();

    /** Move only a queued preparation. An executing Job retains its original worker and Future. */
    public static void promotePlayback(FutureTask<Void> task) {
        if (!(task instanceof Job) || !EXECUTOR.remove(task) || task.isDone()) return;
        try {
            PLAYBACK.execute(task);
        } catch (java.util.concurrent.RejectedExecutionException busy) {
            // Keep the accepted task alive when both interactive workers and their waiting slot are busy.
            EXECUTOR.execute(task);
        }
    }

    private static ThreadPoolExecutor playbackExecutor() {
        AtomicInteger ids = new AtomicInteger();
        var pool = new ThreadPoolExecutor(2, 2, 30, TimeUnit.SECONDS,
                new java.util.concurrent.ArrayBlockingQueue<>(1), task -> {
                    Thread thread = new Thread(task, "muonium-selection-" + ids.incrementAndGet());
                    thread.setDaemon(true);
                    return thread;
                });
        pool.allowCoreThreadTimeOut(true);
        return pool;
    }

    public static FutureTask<Void> submitPlayback(Runnable action) {
        FutureTask<Void> job = new FutureTask<>(action, null) {
            @Override protected void done() {
                if (isCancelled()) PLAYBACK.remove(this);
            }
        };
        PLAYBACK.execute(job);
        return job;
    }

    private static ThreadPoolExecutor create() {
        final AtomicInteger counter = new AtomicInteger();
        ThreadFactory factory = new ThreadFactory() {
            @Override
            public Thread newThread(Runnable runnable) {
                Thread thread = new Thread(runnable, "muonium-bg-" + counter.incrementAndGet());
                thread.setDaemon(true);
                try {
                    thread.setPriority(Thread.MIN_PRIORITY);
                } catch (RuntimeException ignored) {
                    // 某些安全管理器下不允许改优先级；那就按默认优先级跑，功能不受影响。
                }
                return thread;
            }
        };
        ThreadPoolExecutor executor = new ThreadPoolExecutor(MAX_CONCURRENCY, MAX_CONCURRENCY,
                30L, TimeUnit.SECONDS, new PriorityBlockingQueue<>(), factory);
        // 空闲时把线程还给系统：整局游戏里大多数时间这个池是空的。
        executor.allowCoreThreadTimeOut(true);
        return executor;
    }

    private static final AtomicLong ORDER = new AtomicLong();
    private static final AtomicLong STARTED = new AtomicLong();
    private static final AtomicLong WAIT_NANOS = new AtomicLong();
    private static final AtomicLong LONGEST_WAIT = new AtomicLong();

    public record Stats(int queued, int active, long started, long totalWaitNanos, long longestWaitNanos) {}

    public static Stats stats() {
        return new Stats(EXECUTOR.getQueue().size(), EXECUTOR.getActiveCount(), STARTED.get(),
                WAIT_NANOS.get(), LONGEST_WAIT.get());
    }

    // 浅队列沿用有限插队，深队列优先消化队头和播放请求。排名相同则老任务优先。
    public enum Priority {
        NORMAL(0), PREPARE(8), MANUAL(16);
        final int advance;
        Priority(int advance) { this.advance = advance; }
    }

    private static final class Job extends FutureTask<Void> implements Comparable<Job> {
        private final long order = ORDER.getAndIncrement();
        private final long submitted = System.nanoTime();
        private final long rank;

        Job(Runnable action, Priority priority) {
            super(action, null);
            long normalRank = order - priority.advance;
            // 深积压时从队头算距离。队头仍先执行，较新的手动点播也不能无限越过它。
            Runnable head = priority == Priority.NORMAL ? null : EXECUTOR.getQueue().peek();
            rank = head instanceof Job first
                    ? Math.min(normalRank, first.rank + (priority == Priority.MANUAL ? 1 : 4))
                    : normalRank;
        }

        @Override public int compareTo(Job other) {
            int byRank = Long.compare(rank, other.rank);
            return byRank != 0 ? byRank : Long.compare(order, other.order);
        }

        @Override public void run() {
            if (isCancelled()) return;
            long wait = System.nanoTime() - submitted;
            WAIT_NANOS.addAndGet(wait);
            LONGEST_WAIT.accumulateAndGet(wait, Math::max);
            STARTED.incrementAndGet();
            super.run();
        }

        @Override protected void done() {
            if (isCancelled()) {
                EXECUTOR.remove(this);
                PLAYBACK.remove(this);
            }
        }
    }

    public static FutureTask<Void> submitCancellable(Runnable action) {
        return submitCancellable(action, Priority.NORMAL);
    }

    public static FutureTask<Void> submitCancellable(Runnable action, Priority priority) {
        Job job = new Job(action, priority);
        EXECUTOR.execute(job);
        return job;
    }

    /** 当前允许的并发数，供日志与自检使用。 */
    public static int maxConcurrency() {
        return MAX_CONCURRENCY;
    }

    /**
     * 把一件后台重活排进低优先级池。
     *
     * @return 完成信号；任务抛出的异常经由 {@code completeExceptionally} 传出，工作线程不受影响
     */
    public static CompletableFuture<Void> submit(final Runnable runnable) {
        final CompletableFuture<Void> future = new CompletableFuture<Void>();
        if (runnable == null) {
            future.completeExceptionally(new IllegalArgumentException("Runnable is null"));
            return future;
        }
        try {
            FutureTask<Void> job = submitCancellable(() -> {
                if (future.isCancelled()) return;
                try {
                    runnable.run();
                    future.complete(null);
                } catch (Throwable failure) {
                    future.completeExceptionally(failure);
                }
            });
            // CompletableFuture.cancel 不会自动撤销底层任务。只撤回排队项，已开始的资源清理正常收尾。
            future.whenComplete((result, failure) -> {
                if (future.isCancelled()) job.cancel(false);
            });
        } catch (RuntimeException rejected) {
            // 池被关闭（游戏退出中）时不该把异常抛给调用方的业务逻辑。
            future.completeExceptionally(rejected);
        }
        return future;
    }
}