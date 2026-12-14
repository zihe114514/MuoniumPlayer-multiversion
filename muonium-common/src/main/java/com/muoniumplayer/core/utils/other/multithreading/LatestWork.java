package com.muoniumplayer.core.utils.other.multithreading;

import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * 只用于可被下一次请求完全替代的工作。每个实例最多保留一个待执行请求。
 * 运行中的任务自行检查票据，发布到客户端时还要再检查一次。禁止用于必须逐项完成的写入。
 */
public final class LatestWork {
    private final ThreadPoolExecutor pool;
    private volatile Ticket latest;

    public final class Ticket {
        private Ticket() {}
        public boolean current() { return latest == this; }
    }

    public LatestWork(String name, int workers) {
        AtomicInteger sequence = new AtomicInteger();
        pool = new ThreadPoolExecutor(workers, workers, 30, TimeUnit.SECONDS, new ArrayBlockingQueue<>(1), task -> {
            Thread thread = new Thread(task, name + "-" + sequence.incrementAndGet());
            thread.setDaemon(true);
            thread.setPriority(Thread.MIN_PRIORITY);
            return thread;
        });
        pool.allowCoreThreadTimeOut(true);
    }

    public synchronized void submit(Consumer<Ticket> action) {
        Objects.requireNonNull(action);
        Ticket ticket = new Ticket();
        latest = ticket;
        pool.getQueue().poll();
        pool.execute(() -> {
            if (ticket.current()) action.accept(ticket);
        });
    }

    public synchronized void invalidate() {
        latest = null;
        pool.getQueue().poll();
    }
}
