package com.muoniumplayer.core.screens.ncm;

/** 播放器帧时钟适配和设置搜索定位高亮。 */
final class SPlayerSettingsMotion {
    private SPlayerSettingsMotion() {
    }

    /** 所有补间共用的单调时钟（纳秒）。 */
    private static volatile java.util.function.LongSupplier clock = SPlayerStyle::frameNanos;

    /** 测试用：换掉时钟源，才能逐毫秒采样动画曲线。生产代码不要调用。 */
    static void clock(java.util.function.LongSupplier source) {
        clock = source == null ? SPlayerStyle::frameNanos : source;
    }

    static double locatePulse(long remainingNanos) {
        double left = remainingNanos / 1_000_000.0;
        double elapsed = 2500.0 - left;
        double edge = Math.max(0, Math.min(1, Math.min(elapsed / 160, left / 420)));
        return edge * edge * (3 - 2 * edge) * (.75 + .25 * Math.cos((elapsed - 160) * Math.PI / 800));
    }

    static long now() {
        return clock.getAsLong();
    }
}
