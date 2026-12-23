package com.muoniumplayer.testsupport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 两个设置界面共用同一份可观察行为约定，时间从非零纳秒开始。 */
public final class SettingsMotionContract {
    private static final long MS = 1_000_000L;

    private SettingsMotionContract() {}

    @FunctionalInterface
    public interface Update {
        double at(double target, long nowNanos);
    }

    @FunctionalInterface
    public interface Enter {
        double at(long startNanos, long nowNanos, int index);
    }

    public static void verifySwitch(Update switchKnob) {
        long origin = 800 * MS;
        assertEquals(0, switchKnob.at(0, origin), 0);
        assertEquals(0, switchKnob.at(1, origin), 0);
        double half = switchKnob.at(1, origin + 105 * MS);
        assertEquals(.77556, half, .0001);
        assertEquals(half, switchKnob.at(0, origin + 110 * MS), 1e-9);
        assertEquals(half * (1 - half), switchKnob.at(0, origin + 215 * MS), .0001);
        assertTrue(switchKnob.at(0, origin + 319 * MS) > 0);
        assertEquals(0, switchKnob.at(0, origin + 320 * MS), 0);
        assertEquals(0, switchKnob.at(0, origin + 600 * MS), 0);
    }

    public static void verifyStagger(Enter enter) {
        long origin = 700 * MS;
        assertEquals(0, enter.at(origin, origin + 18 * MS, 1), 0);
        assertTrue(enter.at(origin, origin + 19 * MS, 1) > 0);
        assertEquals(0, enter.at(origin, origin + 90 * MS, 5), 0);
        double middle = enter.at(origin, origin + 195 * MS, 5);
        assertEquals(.77132, middle, .0001);
        assertEquals(middle, enter.at(origin, origin + 195 * MS, 100), 0);
        assertEquals(1, enter.at(origin, origin + 300 * MS, 100), 0);
    }
}
