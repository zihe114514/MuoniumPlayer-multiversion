package com.muoniumplayer.core.screens.hudstudio;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 进出场时钟：按毫秒逐帧采样，不依赖窗口。
 *
 * <p>约定（与实现一致）：第一帧只记时间戳、不前进；进场 200ms、退场 150ms；
 * {@link StudioClock#raw()} 表示「已呈现多少」，在反向的那一瞬保持连续。</p>
 */
class StudioClockTest {

    private static final long MS = 1_000_000L;
    private static final double IN = StudioClock.IN_MS, OUT = StudioClock.OUT_MS;

    /** 已走的毫秒数（夹具内部用）。 */
    private static long ms(double millis) {
        return Math.round(millis * MS);
    }

    /**
     * 一个已经完整进场的时钟。
     *
     * <p>必须用多个小帧推进：单帧最多按 50ms 计（卡顿钳制），一整段大步长时间是走不到位的。</p>
     */
    private static StudioClock entered() {
        StudioClock clock = new StudioClock();
        // 6 × 40ms = 240ms ≥ 200ms。
        for (int frame = 0; frame <= 6; frame++) clock.tick(ms(frame * 40));
        assertEquals(1.0, clock.raw(), 0, "夹具前提：已完整进场");
        return clock;
    }

    @Test
    @DisplayName("第一帧只记时间戳，不前进")
    void firstFrameDoesNotAdvance() {
        StudioClock clock = new StudioClock();
        assertEquals(0.0, clock.tick(0), 0);
        // 即使第一帧的时间戳不是 0（nanoTime 原点任意），也不该被当成「流逝了很久」。
        StudioClock late = new StudioClock();
        assertEquals(0.0, late.tick(987_654_321L * MS), 0, "第一帧无论时间戳是多少都不前进");
        assertEquals(0.0, late.raw(), 0);
    }

    @Test
    @DisplayName("nanoTime 的原点可以是 0 或负数，不能被当成哨兵")
    void negativeOrZeroNanoTimeOriginIsFine() {
        StudioClock clock = new StudioClock();
        clock.tick(-5_000 * MS);                 // 负的时间戳
        double first = clock.tick(-5_000 * MS + 16 * MS);
        assertTrue(first > 0, "第二帧应正常前进，实际 " + first);
        // 恰好为 0 的时间戳也不能让下一帧被当成首帧。
        StudioClock zero = new StudioClock();
        zero.tick(0);
        zero.tick(16 * MS);
        zero.tick(32 * MS);
        assertEquals(32 / IN, zero.raw(), 1e-12, "应累计两帧共 32ms");
    }

    @Test
    @DisplayName("进场单调走到 1，时间一到就精确到位（不是 0.99999）")
    void enterReachesExactlyOne() {
        StudioClock clock = new StudioClock();
        clock.tick(0);
        double previous = 0;
        for (int frame = 1; frame <= 13; frame++) {         // 13 × 16ms = 208ms ≥ 200ms
            double value = clock.tick(frame * 16L * MS);
            assertTrue(value >= previous, "进场进度必须单调不减 @帧 " + frame);
            previous = value;
        }
        assertEquals(1.0, previous, 0, "208ms 后必须精确到位");
        assertEquals(1.0, clock.raw(), 0);
        assertEquals(1.0, clock.tick(400 * MS), 0, "到位后不再变");
    }

    @Test
    @DisplayName("恰好到时长那一帧也精确到位")
    void enterIsExactAtTheBoundary() {
        StudioClock clock = new StudioClock();
        clock.tick(0);
        // 分成很多小帧累加到恰好 200ms ——这正是浮点累加最容易差一丝的情形。
        double value = 0;
        for (int frame = 1; frame <= 200; frame++) value = clock.tick(frame * MS);
        assertEquals(1.0, value, 0, "200 个 1ms 帧之后应精确到位");
    }

    @Test
    @DisplayName("进场曲线是 expo：前 20% 的时间走完大半行程")
    void enterCurveIsExpo() {
        StudioClock clock = new StudioClock();
        clock.tick(0);
        double early = clock.tick(40 * MS);                 // 时间进度 0.2
        assertTrue(early > .6, "时间走到 20% 时呈现进度应已过 60%，实际 " + early);
        assertTrue(early < 1.0, "但还没到位");
    }

    @Test
    @DisplayName("完整进场后退场：单调回到 0，恰好 150ms 走完")
    void leaveTakesExactlyOutDuration() {
        StudioClock clock = entered();
        clock.close();
        assertTrue(clock.closing());
        assertFalse(clock.gone(), "刚开始退场时还不能关闭");
        double previous = 1.0;
        double base = 240;                         // entered() 结束于 240ms（毫秒）
        for (int frame = 1; frame <= 9; frame++) {          // 9 × 16 = 144ms < 150ms
            double value = clock.tick(ms(base + frame * 16));
            assertTrue(value <= previous, "退场进度必须单调不增 @帧 " + frame);
            previous = value;
        }
        assertFalse(clock.gone(), "144ms 时还没走完，实际 " + previous);
        // 再 6ms → 恰好 150ms。
        clock.tick(ms(base + 150));
        assertEquals(0.0, clock.raw(), 0, "恰好 150ms 后归零");
        assertTrue(clock.gone(), "归零后可以关闭界面");
    }

    @Test
    @DisplayName("反向的那一瞬原始进度不跳变：close()/reopen() 前后 raw 相等")
    void rawIsContinuousAcrossReversal() {
        StudioClock clock = new StudioClock();
        clock.tick(0);
        // 每帧 20ms（低于 50ms 的卡顿钳制），4 帧共 80ms。
        for (int frame = 1; frame <= 4; frame++) clock.tick(ms(frame * 20));
        // 进场走到 40%
        double before = clock.raw();
        assertEquals(.4, before, 1e-12);
        assertEquals(.25, clock.layer(.2, 1.0), 1e-12, "某一层的进度：(0.4 − 0.2) / (1.0 − 0.2)");

        clock.close();
        assertEquals(before, clock.raw(), 0, "close() 本身不改变原始进度");
        assertEquals(.25, clock.layer(.2, 1.0), 1e-12, "各层进度也不跳");

        clock.reopen();
        assertEquals(before, clock.raw(), 0, "reopen() 同样不改变原始进度");
    }

    @Test
    @DisplayName("退场途中重新进入：从当前进度继续往前，最终回到完整呈现")
    void reopeningMidwayContinues() {
        StudioClock clock = entered();
        clock.close();
        double base = 240;                         // entered() 结束于 240ms（毫秒）
        clock.tick(ms(base + 40));                          // 退场 40ms：走掉 40/150
        double atReverse = clock.raw();
        assertEquals(1 - 40.0 / OUT, atReverse, 1e-12);
        assertTrue(clock.closing());

        clock.reopen();
        assertFalse(clock.closing());
        assertFalse(clock.gone(), "取消退场后不能再被关闭");
        assertEquals(atReverse, clock.raw(), 0, "取消退场不改变进度");

        double value = 0;
        for (int frame = 1; frame <= 15; frame++) value = clock.tick(ms(base + 40 + frame * 16));
        assertEquals(1.0, value, 0, "继续推进后回到完整呈现");
    }

    @Test
    @DisplayName("退场是 ease-in：同样的行程，后半段退得比前半段快")
    void leaveCurveIsEaseIn() {
        StudioClock clock = entered();
        clock.close();
        // 逐段量「呈现进度掉了多少」。慢起快收的含义是：越往后，同样的行程掉得越多。
        double base = 240;                         // entered() 结束于 240ms（毫秒）
        double previous = 1.0;
        double[] drops = new double[10];
        for (int segment = 1; segment <= 10; segment++) {      // 每段走退场行程的 10%
            double value = clock.tick(ms(base + OUT * segment / 10));
            drops[segment - 1] = previous - value;
            previous = value;
        }
        assertEquals(0.0, previous, 1e-9, "走完后归零");
        // 前半程（5 段）总共掉的，应明显少于后半程：这正是「慢起」。
        double first = 0, second = 0;
        for (int i = 0; i < 5; i++) first += drops[i];
        for (int i = 5; i < 10; i++) second += drops[i];
        assertTrue(first < .5, "前半程掉的应不到一半，实际 " + first);
        assertTrue(second > first, "后半程比前半程掉得多：" + second + " vs " + first);
        // 单调性：每一段都在掉（没有哪一段反弹）。
        for (int i = 0; i < 10; i++) assertTrue(drops[i] >= 0, "第 " + i + " 段不应反弹");
    }

    @Test
    @DisplayName("卡顿不会让动画一帧跳完：单帧最多按 50ms 计")
    void longStallIsClamped() {
        StudioClock clock = new StudioClock();
        clock.tick(16 * MS);
        double before = clock.raw();
        clock.tick(16 * MS + 2_000 * MS);                    // 假装卡了 2 秒
        assertEquals(before + 50 / IN, clock.raw(), 1e-12, "只按 50ms 计");
        assertTrue(clock.raw() < 1.0, "卡顿后不该一帧到位");
    }

    @Test
    @DisplayName("分层进度：每一层只在自己的时间窗里走，退场时倒序收回")
    void layersAreStaggered() {
        StudioClock clock = new StudioClock();
        clock.tick(0);
        assertEquals(0.0, clock.layer(.4, .8), 0, "还没开始");
        for (int frame = 1; frame <= 3; frame++) clock.tick(ms(frame * 20));   // 60ms → raw = 0.3
        assertEquals(.75, clock.layer(0, .4), 1e-12, "背景层 [0, .4] 走了 3/4");
        assertEquals(0.0, clock.layer(.4, .8), 1e-12, "舞台层 [.4, .8] 还没开始");
        for (int frame = 4; frame <= 6; frame++) clock.tick(ms(frame * 20));   // 120ms → raw = 0.6
        assertEquals(1.0, clock.layer(0, .4), 1e-12, "背景层到位");
        assertEquals(.5, clock.layer(.4, .8), 1e-12, "舞台层走了一半");

        // 退场：时间线倒着走。退 30ms → raw = 0.6 − 30/150 = 0.4。
        clock.close();
        clock.tick(150 * MS);
        assertEquals(.4, clock.raw(), 1e-12);
        assertEquals(0.0, clock.layer(.4, .8), 1e-12, "后到的舞台层已经完全收掉");
        assertEquals(1.0, clock.layer(0, .4), 1e-12, "背景层此刻仍完整");
        assertFalse(clock.gone());
        // 再退 30ms → raw = 0.2：背景层收回到一半。
        clock.tick(180 * MS);
        assertEquals(.5, clock.layer(0, .4), 1e-12);
    }

    @Test
    void visibleOpacityAlsoStaysContinuousAcrossRapidChangesOfDirection() {
        var clock = new StudioClock();
        clock.tick(0);
        double open = clock.tick(40_000_000);
        clock.close();
        assertEquals(open, clock.tick(40_000_000), .0001);
        double closing = clock.tick(50_000_000);
        assertTrue(closing < open);
        clock.reopen();
        assertEquals(closing, clock.tick(50_000_000), .0001);
        assertTrue(clock.tick(85_000_000) > closing);
    }
}
