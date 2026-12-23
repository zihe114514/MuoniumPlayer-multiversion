package com.muoniumplayer.core.rendering.ui.motion;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SettingsMotionTest {
    private static final long MS = 1_000_000L;

    @Test
    void presetsMatchIndependentBezierSamples() {
        verify(SettingsMotion.EXPO, .16, 1, .3, 1);
        verify(SettingsMotion.SLIDE_ITEM, .25, .46, .45, .94);
        verify(SettingsMotion.SWITCH, .4, 0, .2, 1);
        verify(SettingsMotion.EASE_IN, .42, 0, 1, 1);
        verify(SettingsMotion.EASE_OUT, 0, 0, .58, 1);
    }

    private static void verify(CubicBezier curve, double x1, double y1, double x2, double y2) {
        assertEquals(0, curve.at(0), 0);
        assertEquals(1, curve.at(1), 0);
        double previous = 0;
        for (int i = 0; i <= 1000; i++) {
            double time = i / 1000d;
            double lo = 0, hi = 1;
            for (int j = 0; j < 48; j++) {
                double mid = (lo + hi) / 2;
                if (coordinate(mid, x1, x2) < time) lo = mid;
                else hi = mid;
            }
            double value = curve.at(time);
            assertTrue(value >= previous);
            assertEquals(coordinate((lo + hi) / 2, y1, y2), value, .001);
            previous = value;
        }
    }

    private static double coordinate(double t, double a, double b) {
        return t * (3 * a + t * (3 * b - 6 * a + t * (1 + 3 * a - 3 * b)));
    }

    @Test
    void switchesUseElapsedTimeFromAnyClockOrigin() {
        for (long origin : new long[]{-500 * MS, -1, 0, 100 * MS, Long.MAX_VALUE - 50 * MS}) {
            for (int hz : new int[]{30, 60, 144}) {
                Tween knob = SettingsMotion.switchKnob(true);
                Tween track = SettingsMotion.switchTrack(true);
                assertEquals(1, knob.value(), 0);
                assertEquals(1, track.value(), 0);
                for (int frame = 0; frame * 1000 < 105 * hz; frame++) {
                    long now = origin + frame * 1000 * MS / hz;
                    knob.update(0, now);
                    track.update(0, now);
                }
                assertEquals(1 - .77556, knob.update(0, origin + 105 * MS), .0001);
                assertEquals(1 - .68464, track.update(0, origin + 105 * MS), .0001);
                assertEquals(0, knob.update(0, origin + 210 * MS), 0);
                assertEquals(0, track.update(0, origin + 5000 * MS), 0);
            }
        }
    }

    @Test
    void changingDirectionTwiceAndJumpingNeverResumesTheOldTarget() {
        Tween tween = SettingsMotion.switchKnob(false);
        tween.update(1, -200 * MS);
        double first = tween.update(1, -120 * MS);
        assertTrue(first > 0);
        assertEquals(first, tween.update(0, -100 * MS), 0);
        double second = tween.update(0, -50 * MS);
        assertTrue(second > 0 && second < first);
        assertEquals(second, tween.update(1, 0), 0);
        tween.jump(.25);
        assertEquals(.25, tween.update(.25, 1000 * MS), 0);
        assertEquals(.25, tween.update(0, 1000 * MS), 0);
        assertEquals(0, tween.update(0, 1210 * MS), 0);
    }

    @Test
    void overshootIsPreservedAndMonotoneCurvesCanBeInverted() {
        CubicBezier spring = new CubicBezier(.34, 1.56, .64, 1);
        assertTrue(spring.at(.6) > 1);
        assertEquals(1, spring.at(1.1), 0);
        for (int i = 0; i <= 100; i++) {
            double time = i / 100d;
            assertEquals(time, SettingsMotion.SWITCH.inverse(SettingsMotion.SWITCH.at(time)), 1e-6);
        }
    }
}
