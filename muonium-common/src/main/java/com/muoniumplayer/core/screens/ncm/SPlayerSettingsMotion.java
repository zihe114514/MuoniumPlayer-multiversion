package com.muoniumplayer.core.screens.ncm;

/** 播放器帧时钟适配和设置搜索定位高亮。 */
public final class SPlayerSettingsMotion {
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

    /** 只画一个文本串。快速切换时，淡出途中只更新目标，淡入途中从当前亮度反向。 */
    public static final class Caption {
        private String shown, target;
        private double visible = 1;
        private boolean leaving;
        private long start;
        private double from;

        public void update(String next, long now) {
            if (shown == null) {
                shown = target = next;
                return;
            }
            if (!next.equals(target)) {
                target = next;
                boolean out = !next.equals(shown);
                if (out != leaving) {
                    start = now;
                    from = visible;
                    leaving = out;
                }
            }
            if (!leaving && visible >= 1) return;
            if (leaving) {
                double ms = Math.max(0, now - start) * .000001;
                if (ms < 62) {
                    visible = from * (1 - ms / 62);
                    return;
                }
                shown = target;
                leaving = false;
                from = 0;
                start += 62_000_000L;
            }
            double t = Math.max(0, Math.min(1, (now - start) / 132_000_000.0));
            visible = 1 - (1 - from) * (1 - t) * (1 - t);
        }

        public String text() { return shown; }
        public double offset() { return (leaving ? -3 : 4) * (1 - visible); }
        public double opacity() { return visible; }
    }

    /** 快速点按也能看到回弹，再次按下时沿用已经显示的形变量。 */
    public static final class Press {
        private final com.muoniumplayer.core.screens.ncm.effects.EffectsMotion.Spring spring =
                new com.muoniumplayer.core.screens.ncm.effects.EffectsMotion.Spring(0,
                        com.muoniumplayer.core.screens.ncm.effects.EffectsMotion.Scheme.FAST_SPATIAL);
        private long started;
        private boolean active;

        public void trigger(long now) {
            started = now;
            active = true;
            spring.retarget(1, now, .63);
        }

        public double value(long now) {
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
