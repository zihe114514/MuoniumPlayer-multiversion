package com.muoniumplayer.core.screens.ncm.effects;

import com.muoniumplayer.core.viper.ViperWorkbenchCatalog.Category;
import org.junit.jupiter.api.Test;

import java.util.List;

import static com.muoniumplayer.core.screens.ncm.effects.EffectsMotion.Scheme.*;
import static org.junit.jupiter.api.Assertions.*;

class EffectsExpressiveMotionTest {

    @Test
    void expressiveSpatialMotionBouncesButEffectMotionNeverOvershoots() {
        EffectsMotion.Spring spatial = new EffectsMotion.Spring(0, FAST_SPATIAL);
        EffectsMotion.Spring effects = new EffectsMotion.Spring(0, FAST_EFFECTS);
        spatial.retarget(1, 0, 1);
        effects.retarget(1, 0, 1);
        double maximum = 0, previous = 0;
        for (long t = 0; t <= 1_000_000_000L; t += 1_000_000L) {
            maximum = Math.max(maximum, spatial.value(t));
            double value = effects.value(t);
            assertTrue(value >= previous - 1e-12 && value >= 0 && value <= 1);
            previous = value;
        }
        assertTrue(maximum > 1.02 && maximum < 1.12);
        assertEquals(1, spatial.value(1_000_000_000L));
        assertEquals(0, spatial.velocity(1_000_000_000L));
    }

    @Test
    void interruptionPreservesBothPositionAndVelocityIncludingSpeedChanges() {
        EffectsMotion.Spring spring = new EffectsMotion.Spring(0, DEFAULT_SPATIAL);
        spring.retarget(100, 0, 1);
        long t = 100_000_000L;
        double position = spring.value(t), velocity = spring.velocity(t);
        assertTrue(position > 0 && position < 100);
        assertTrue(velocity > 0);
        spring.retarget(-20, t, 1);
        assertEquals(position, spring.value(t), 1e-9);
        assertEquals(velocity, spring.velocity(t), 1e-9);
        t += 60_000_000L;
        position = spring.value(t);
        velocity = spring.velocity(t);
        spring.retarget(-20, t, 3);
        assertEquals(position, spring.value(t), 1e-9);
        assertEquals(velocity, spring.velocity(t), 1e-9);
        assertEquals(-20, spring.value(10_000_000_000L));
    }

    @Test
    void elapsedTimeNotSamplingCountControlsSpringAndCopiesAreIndependent() {
        EffectsMotion.Spring first = new EffectsMotion.Spring(0, DEFAULT_SPATIAL);
        EffectsMotion.Spring second = new EffectsMotion.Spring(0, DEFAULT_SPATIAL);
        first.retarget(3, 0, 1);
        second.retarget(3, 0, 1);
        for (long t = 0; t < 300_000_000L; t += 7_000_000L) first.value(t);
        for (long t = 0; t < 300_000_000L; t += 33_000_000L) second.value(t);
        assertEquals(first.value(320_000_000L), second.value(320_000_000L), 0);
        assertEquals(first.velocity(320_000_000L), second.velocity(320_000_000L), 0);
        EffectsMotion.Spring copy = first.copy();
        assertEquals(first.value(170_000_000L), copy.value(170_000_000L), 0);
        copy.retarget(0, 170_000_000L, 1);
        assertEquals(second.value(320_000_000L), first.value(320_000_000L), 0);
        assertNotEquals(copy.value(320_000_000L), first.value(320_000_000L));
    }

    @Test
    void timeScaleChangesDurationWithoutChangingCurveAndZeroMeansNoSpatialMotion() {
        EffectsMotion.Spring normal = new EffectsMotion.Spring(0, SLOW_SPATIAL);
        EffectsMotion.Spring slower = new EffectsMotion.Spring(0, SLOW_SPATIAL);
        normal.retarget(1, 0, 1);
        slower.retarget(1, 0, 3);
        for (long t = 0; t <= 500_000_000L; t += 10_000_000L) {
            assertEquals(normal.value(t), slower.value(t * 3), 1e-12);
        }
        slower.retarget(9, 100_000_000L, 0);
        assertEquals(9, slower.value(100_000_000L), 0);
        assertEquals(0, slower.velocity(100_000_000L), 0);
        assertTrue(slower.settled(100_000_000L));
        assertThrows(IllegalArgumentException.class, () -> slower.retarget(1, 0, -1));
        assertThrows(IllegalArgumentException.class, () -> slower.retarget(Double.NaN, 0, 1));
        assertThrows(IllegalArgumentException.class, () -> new EffectsMotion.Spring(Double.NaN, DEFAULT_SPATIAL));
    }

    @Test
    void longFrameDoesNotExhaustTheWorkbenchsDisplayTime() {
        long start = 3_000_000_000L;
        assertEquals(start, EffectsMotion.frameTime(0, 0, start));
        assertEquals(start + 15_000_000L, EffectsMotion.frameTime(start, start, start + 15_000_000L));
        assertEquals(start + 80_000_000L, EffectsMotion.frameTime(start, start, start + 2_000_000_000L));
        assertEquals(start, EffectsMotion.frameTime(start, start, start - 1));
        var fade = EffectsMotion.fade(0);
        fade.retarget(1, 0, 240);
        assertTrue(fade.value(60_000_000) < .25);
        assertEquals(.5, fade.value(120_000_000), 1e-8);
        assertEquals(fade.value(165_000_000), fade.copy().value(165_000_000), 0);
    }

    @Test
    void waveKeepsItsVelocityWhenReversedButFollowsADragImmediately() {
        var wave = new EffectsIllustrations.Wave();
        wave.begin(0, 1, false);
        assertEquals(0, wave.follow(0, 0), 0);
        wave.begin(75_000_000, 1, false);
        double part = wave.follow(0, 1);
        assertTrue(part > .2 && part < .8);
        wave.begin(75_000_000, 1, false);
        assertEquals(part, wave.follow(0, -1), 1e-9);
        wave.begin(76_000_000, 1, false);
        assertTrue(wave.follow(0, -1) > part, "换向的头一毫秒应保留原来的速度");
        wave.begin(775_000_000, 1, false);
        assertEquals(-1, wave.follow(0, -1), .001);
        wave.begin(775_000_000, 1, true);
        assertEquals(.5, wave.follow(0, .5), 0);
        wave.begin(780_000_000, 0, false);
        assertEquals(.1, wave.follow(0, .1), 0);
        wave.clear();
        wave.begin(781_000_000, 1, false);
        assertEquals(.9, wave.follow(0, .9), 0);
    }

    @Test
    void interruptedFilteringStartsFromTheDisplayedCellsAndSelectionRing() {
        var grid = new EffectGridMotion();
        var a = new EffectBrowser.Entry(0, "convolver", "卷积器", Category.SPACE, 0, false);
        var b = new EffectBrowser.Entry(1, "bass", "低音", Category.BASS, 0, true);
        var left = new EffectsLayout.Box(5, 10, 195, 46);
        var right = new EffectsLayout.Box(208, 10, 195, 46);
        var both = List.of(new EffectGridMotion.Tile(a, left), new EffectGridMotion.Tile(b, right));
        var one = List.of(new EffectGridMotion.Tile(b, left));
        grid.begin(List.of(a, b), 0, 0, 0, 1);
        assertEquals(both, grid.compose(both, 0, 1));
        assertEquals(right, grid.marker(right, 0, 1));
        grid.changed(0);
        double lift = grid.begin(List.of(b), 0, 54, 100_000_000, 1);
        List<EffectGridMotion.Tile> halfway = grid.compose(one, 100_000_000, 1);
        var marker = grid.marker(left, 100_000_000, 1);
        assertTrue(lift > 0 && lift < 54);
        assertTrue(marker.x() > left.x() && marker.x() < right.x());
        assertTrue(halfway.get(0).leaving() && !halfway.get(0).interactive());
        double position = halfway.get(1).box().x();
        assertTrue(position > left.x() && position < right.x());
        grid.changed(100_000_000);
        assertEquals(lift, grid.begin(List.of(a, b), 0, 0, 100_000_000, 1), .001);
        var reversed = grid.compose(both, 100_000_000, 1);
        assertEquals(halfway.get(0).alpha(), reversed.get(0).alpha(), .001);
        assertEquals(position, reversed.get(1).box().x(), .001);
        assertEquals(marker.x(), grid.marker(right, 100_000_000, 1).x(), .001);
        grid.begin(List.of(a, b), 0, 0, 1_200_000_000, 1);
        assertEquals(both, grid.compose(both, 1_200_000_000, 1));
        assertEquals(right, grid.marker(right, 1_200_000_000, 1));
        grid.begin(List.of(a, b), 54, 0, 1_225_000_000, 1);
        assertEquals(right.offset(0, -54), grid.marker(right.offset(0, -54), 1_225_000_000, 1));
        grid.begin(List.of(b), 0, 54, 1_230_000_000, 0);
        assertEquals(left, grid.marker(left, 1_230_000_000, 0));
    }

    @Test
    void nativeClockSpatialSamplingStartsAndEndsExactlyAndHasBoundedBounce() {
        double maximum = 0;
        for (int i = 0; i <= 1000; i++) {
            double value = EffectsMotion.spatial(i / 1000.0, DEFAULT_SPATIAL);
            assertTrue(Double.isFinite(value) && value >= 0 && value < 1.03);
            maximum = Math.max(maximum, value);
        }
        assertEquals(0, EffectsMotion.spatial(0, DEFAULT_SPATIAL));
        assertEquals(1, EffectsMotion.spatial(1, DEFAULT_SPATIAL));
        assertTrue(maximum > 1);
    }
}
