package com.muoniumplayer.core.ncm.music.audio;

import org.junit.jupiter.api.Test;
import java.util.Arrays;
import static org.junit.jupiter.api.Assertions.*;

class MusicPeakGuardTest {
    @Test void cleanRemainsExactAndPartialFramesAreUntouched() {
        var guard = new MusicPeakGuard(48000);
        float[] data = {1f, -1f, 0x1.0p-22f, -.25f, 2f};
        float[] copy = data.clone();
        guard.process(data, 2, 2);
        assertArrayEquals(copy, data);
    }

    @Test void linkedRampCatchesEveryPeakAndRecoversAcrossBlocks() {
        var guard = new MusicPeakGuard(48000);
        float[] block = {.5f, -.25f, 1.5f, -.75f, 2f, -1f, .25f, -.125f};
        guard.process(block, 4, 2);
        for (int i = 0; i < block.length; i += 2) {
            assertTrue(block[i] > 0 && block[i] <= 1);
            assertEquals(-.5f * block[i], block[i + 1], 1e-6);
        }
        assertEquals(1f, block[4], 1e-6);
        float[] release = new float[3840];
        Arrays.fill(release, 1);
        guard.process(release, 3840, 1);
        assertEquals(.5, release[0], .001);
        assertEquals(1 - .5 / Math.E, release[3839], 1e-5);
        guard.reset();
        float[] invalid = {Float.NaN, Float.NEGATIVE_INFINITY, .5f};
        guard.process(invalid, 3, 1);
        assertArrayEquals(new float[]{0, 0, .5f}, invalid);
    }
}
