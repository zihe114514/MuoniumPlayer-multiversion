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

    /** 同一行的两段文字分前后半程进出，避免叠字。图标和底板仍然连续运动。 */
    static double labelOpacity(double portion) {
        double t = Math.min(1, Math.max(0, 2 * portion - 1));
        return t * t * (3 - 2 * t);
    }

    static double locatePulse(long remainingNanos) {
        double left = remainingNanos / 1_000_000.0;
        double elapsed = 2500.0 - left;
        double edge = Math.max(0, Math.min(1, Math.min(elapsed / 160, left / 420)));
        return edge * edge * (3 - 2 * edge) * (.75 + .25 * Math.cos((elapsed - 160) * Math.PI / 800));
    }

    /** 快速点按也能看到回弹，再次按下时沿用已经显示的形变量。 */
    static final class Press {
        private final com.muoniumplayer.core.screens.ncm.effects.EffectsMotion.Spring spring =
                new com.muoniumplayer.core.screens.ncm.effects.EffectsMotion.Spring(0,
                        com.muoniumplayer.core.screens.ncm.effects.EffectsMotion.Scheme.FAST_SPATIAL);
        private long started;
        private boolean active;

        void trigger(long now) {
            started = now;
            active = true;
            spring.retarget(1, now, .63);
        }

        double value(long now) {
            if (active && now - started >= 60_000_000L) {
                active = false;
                spring.retarget(0, started + 60_000_000L, .82);
            }
            return spring.value(now);
        }
    }

    static long now() {
        return clock.getAsLong();
    }
}
