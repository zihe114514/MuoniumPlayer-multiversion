package com.muoniumplayer.automix.playback;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;

/** 一次预备的两个后台任务。分析线程领取前，取消和拒绝都只能归还本次尚未移交的对象。 */
public final class ArmPreparation {
    private final long startedNanos = System.nanoTime();
    public long startedNanos() { return startedNanos; }

    private volatile boolean cancelled;
    private volatile FutureTask<Void> transfer;
    private volatile CompletableFuture<Void> analysis;

    /** The transfer can be promoted only before ownership passes to analysis. */
    public FutureTask<Void> transferTask() { return transfer; }

    public boolean cancelled() { return cancelled; }

    public void attach(FutureTask<Void> task) {
        transfer = task;
        if (cancelled) task.cancel(true);
    }

    public void cancel() {
        cancelled = true;
        FutureTask<Void> download = transfer;
        if (download != null) download.cancel(true);
        CompletableFuture<Void> work = analysis;
        if (work != null) work.cancel(true);
    }

    public <T> void submit(T deck, Function<Runnable, CompletableFuture<Void>> executor,
                    Consumer<T> analyse, Consumer<T> release, Runnable finished) {
        var pending = new AtomicReference<>(deck);
        Runnable complete = () -> {
            try {
                T abandoned = pending.getAndSet(null);
                if (abandoned != null) release.accept(abandoned);
            } finally {
                finished.run();
            }
        };
        if (cancelled) {
            complete.run();
            return;
        }
        CompletableFuture<Void> work;
        try {
            work = executor.apply(() -> {
                T claimed = pending.getAndSet(null);
                if (claimed == null) return;
                if (cancelled) release.accept(claimed);
                else analyse.accept(claimed);
            });
        } catch (RuntimeException | Error rejected) {
            complete.run();
            throw rejected;
        }
        analysis = work;
        work.whenComplete((ignored, failure) -> complete.run());
        if (cancelled) work.cancel(true);
    }
}
