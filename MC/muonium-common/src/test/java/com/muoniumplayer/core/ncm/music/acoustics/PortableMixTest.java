package com.muoniumplayer.core.ncm.music.acoustics;

import com.muoniumplayer.automix.inference.FoliaMusicSeparator.Profile;
import org.junit.jupiter.api.Test;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.*;

class PortableMixTest {
    private final PortableMix mix = new PortableMix();
    private final StemClock clock = new StemClock();
    private final double[] pcm = new double[128];
    private int index;

    private double[] run(TrackField field, boolean enabled) {
        for (int block = 0; block < 80; block++) {
            for (int f = 0; f < 64; f++) {
                double sample = (f % 2 == 0 ? .4 : -.4);
                clock.frame(index, index++, 1, sample, 0);
                pcm[f * 2] = sample;
                pcm[f * 2 + 1] = 0;
            }
            mix.render(pcm, clock, index, 1_000_000, null, field, enabled);
        }
        return new double[]{Math.abs(pcm[0]), Math.abs(pcm[1])};
    }

    @Test void lateralHeadShadowRearAndRadiusAffectActualAudio() {
        TrackField stereo = TrackField.initial(2);
        double[] left = run(stereo.move(0, -.8, 0, 0), true);
        double[] right = run(stereo.move(0, .8, 0, 0), true);
        assertTrue(left[0] > left[1] * 2);
        assertTrue(right[1] > right[0] * 2);
        assertEquals(left[0], right[1], 1e-5);
        double near = run(stereo.move(0, 0, .3, 0), true)[0];
        double far = run(stereo.move(0, 0, 1, 0), true)[0];
        double behind = run(stereo.move(0, 0, -1, 0), true)[0];
        assertTrue(near > far && far > behind);
        assertEquals(near / 2, run(stereo.move(0, 0, .3, 0).gain(0, -6), true)[0], .001);
    }

    @Test void soloMuteBypassAndUnrelatedMix() {
        TrackField field = TrackField.initial(2);
        assertTrue(run(field, true)[0] > .01);
        assertEquals(0, run(field.mute(0), true)[0], 1e-6);
        assertEquals(0, run(field.solo(1), true)[0], 1e-6);
        assertArrayEquals(new double[]{.4, 0}, run(field, false));
        run(field, true);
        double phase = mix.phase;
        pcm[5] = .7;
        double[] dry = pcm.clone();
        mix.render(pcm, clock, index, 1_000_000, null, field, true);
        assertFalse(mix.synced);
        assertArrayEquals(dry, pcm);
        assertEquals(phase, mix.phase);
    }

    @Test void sixSourcesKeepPositionAndIndependentMixWhileChangingOrbitSpeed() {
        TrackField six = TrackField.initial(6).gain(5, -9).mute(0).solo(4);
        assertEquals("吉他", six.name(4));
        assertEquals("钢琴", six.name(5));
        for (var preset : TrackField.Preset.values()) {
            TrackField scene = six.preset(preset).speed(2);
            for (int i = 0; i < 6; i++) {
                assertEquals(i == 4, scene.audible(i));
                for (int step = 0; step < 100; step++) {
                    double angle = step * Math.PI / 50;
                    assertTrue(Math.hypot(scene.x(i, angle), scene.y(i, angle)) <= 1.00001);
                }
            }
            assertEquals(-9, scene.gain(5));
            assertEquals(2, scene.speed);
        }
        TrackField moving = TrackField.initial(2).preset(TrackField.Preset.CLOCKWISE);
        run(moving.speed(.5), true);
        double slowPhase = mix.phase;
        run(moving.speed(2), true);
        assertEquals(slowPhase * 4, mix.phase - slowPhase, 1e-7);
    }

    @Test void movingOneNodeFreezesRestAndKeepsMix() {
        TrackField field = TrackField.initial(4).mute(0).gain(3, -3).preset(TrackField.Preset.VOCAL);
        assertEquals(.98, field.x(2, Math.PI / 2), 1e-6);
        TrackField custom = field.move(3, 5, 0, Math.PI / 2);
        assertTrue(custom.muted(0));
        assertEquals(.98, custom.x(2, 0), 1e-6);
        assertEquals(1, custom.x(3, 0));
        assertEquals(-3, custom.gain(3));
        assertThrows(IOException.class, () -> PortableStemCache.checkBudget(Integer.MAX_VALUE, Profile.SIX));
    }
}
