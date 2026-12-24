package com.muoniumplayer.core.ncm.music.preload;

/**
 * 每个播放线程独占一份调度状态。播放位置决定能否提前准备，墙钟只负责失败后的冷却。
 * 会话、房间权限和播放牌所有权由播放器在提交前检查。
 */
public final class PreparationSchedule {
    private static final long EARLY_ARM_MILLIS = 10_000L;
    private static final long ARM_RETRY_MILLIS = 20_000L;
    private static final long FM_PREFETCH_AFTER_MILLIS = 5_000L;
    private static final long NATURAL_PREPARE_AFTER_MILLIS = 10_000L;
    private static final long NATURAL_PREPARE_LEAD_MILLIS = 30_000L;

    private final RetryWindow arm = new RetryWindow(3, ARM_RETRY_MILLIS);
    private final RetryWindow natural = new RetryWindow(4, 5_000L);
    private final RetryWindow fm = new RetryWindow(3, 15_000L);

    /** 编辑下一首只改变播放牌目标，不能借此无限重试当前歌曲的私人 FM 请求。 */
    public void queueChanged() {
        arm.reset();
        natural.reset();
    }

    public void trackChanged() {
        queueChanged();
        fm.reset();
    }

    public boolean yieldToAutomix(boolean enabled) {
        return enabled && !arm.exhausted();
    }

    public boolean armReady(long now) {
        return arm.ready(now);
    }

    public boolean armDue(long position, long duration, long lead) {
        return withinWindow(position, duration, EARLY_ARM_MILLIS, lead);
    }

    public void armStarted(long now) {
        arm.start(now);
    }

    public void noArmTarget() {
        arm.exhaust();
    }

    public boolean fmReady(long now) {
        return fm.ready(now);
    }

    public boolean fmDue(long position, long duration, long lead) {
        return withinWindow(position, duration, FM_PREFETCH_AFTER_MILLIS, lead);
    }

    public void fmStarted(long now) {
        fm.start(now);
    }

    /** Only share the connection with a second track when the first can coast or is gaining ground. */
    public static boolean hasReserve(long buffered, long position, long duration, double feed, float speed) {
        if (duration <= 0 || position < 0 || buffered <= position || !(speed > 0)) return false;
        double ahead = (buffered - position) / (double) speed;
        return (ahead >= 6_000 && buffered >= duration && position < duration)
                || (ahead >= 25_000 && feed >= speed * 1.5);
    }

    /** Slower recent preparations and fast playback need more lead in source time. */
    public static boolean earlyStart(long position, long duration, long prepareMillis, float speed) {
        if (duration <= 0 || position < 0 || !(speed > 0)) return false;
        long settle = Math.max(3_000L, 7_000L - Math.min(4_000L, prepareMillis));
        return position >= settle * speed || duration - position <= (10_000L + Math.min(20_000L, prepareMillis)) * speed;
    }

    public boolean naturalReady(long now) {
        return natural.ready(now);
    }

    /** 末尾窗口必须允许自然预备追上尚未完成的磁盘预取。 */
    public boolean naturalDue(long position, long duration, boolean downloading) {
        if (duration <= 0) return false;
        if (duration - position <= NATURAL_PREPARE_LEAD_MILLIS) return true;
        return !downloading && position >= NATURAL_PREPARE_AFTER_MILLIS;
    }

    public void naturalStarted(long now) {
        natural.start(now);
    }

    public boolean naturalExhausted() {
        return natural.exhausted();
    }

    public void deferNatural(long now) {
        natural.defer(now);
    }

    /** 交接落位只清次数，等监督线程接管新曲目后再重开全部窗口。 */
    public void naturalAccepted() {
        natural.clearAttempts();
    }

    private static boolean withinWindow(long position, long duration, long after, long lead) {
        return duration > 0 && (position >= after || duration - position <= lead);
    }
}
