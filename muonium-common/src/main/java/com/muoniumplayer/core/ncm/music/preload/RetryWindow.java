package com.muoniumplayer.core.ncm.music.preload;

/** 播放监督线程按墙钟时间调度，异步取消与记账由使用方在同一把锁下串行执行。 */
final class RetryWindow {
    private final int limit;
    private final long delayMillis;
    private volatile int attempts;
    private volatile long nextAt;

    RetryWindow(int limit, long delayMillis) {
        this.limit = limit;
        this.delayMillis = delayMillis;
    }

    boolean exhausted() {
        return attempts >= limit;
    }

    boolean ready(long now) {
        return !exhausted() && now >= nextAt;
    }

    void start(long now) {
        defer(now);
        charge();
    }

    void defer(long now) {
        nextAt = now + delayMillis;
    }

    void charge() {
        attempts++;
    }

    void exhaust() {
        attempts = limit;
    }

    void clearAttempts() {
        attempts = 0;
    }

    void reset() {
        clearAttempts();
        nextAt = 0;
    }
}
