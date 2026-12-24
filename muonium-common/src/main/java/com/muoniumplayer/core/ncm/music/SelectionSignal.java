package com.muoniumplayer.core.ncm.music;

import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/** One playback owner. A completion just before the wait is retained without taking a callback monitor. */
final class SelectionSignal {
    private static final long TICK = TimeUnit.MILLISECONDS.toNanos(10);
    static final long QUIET_TIME = TimeUnit.MILLISECONDS.toNanos(24);
    static final long REPEAT_LIMIT = TimeUnit.MILLISECONDS.toNanos(135);

    /** After two unresolved steps, keep only network work behind the repeat interval. */
    static long networkWindow(long interval, boolean repeating) {
        if (!repeating || interval < QUIET_TIME || interval >= REPEAT_LIMIT) return QUIET_TIME;
        return Math.min(TimeUnit.MILLISECONDS.toNanos(145), interval + TimeUnit.MILLISECONDS.toNanos(15));
    }

    private final Semaphore pending = new Semaphore(0);

    void signal() {
        if (pending.availablePermits() == 0) pending.release();
    }

    boolean awaitTick(long remaining) {
        try {
            pending.tryAcquire(Math.min(TICK, Math.max(0, remaining)), TimeUnit.NANOSECONDS);
            return !Thread.currentThread().isInterrupted();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    boolean awaitTick() {
        return awaitTick(TICK);
    }
}
