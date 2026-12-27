package com.muoniumplayer.core.rendering;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MusicCardPerformanceTest {
    @Test
    void compactDirectionalKernelPreservesEnergyAndKeepsTheSharpCenter() {
        for (double speed : new double[]{.05, .4, .9, 1.35}) {
            for (int a = 0; a < 360; a += 15) {
                double angle = Math.toRadians(a);
                float[] kernel = MusicCardMotionBlur.directionalKernel(Math.cos(angle), Math.sin(angle), speed, .04, 1);
                assertEquals(9, kernel.length);
                double sum = 0;
                for (int i = 0; i < kernel.length; i++) {
                    assertTrue(kernel[i] >= 0);
                    assertEquals(kernel[i], kernel[8 - i], 1e-7);
                    sum += kernel[i];
                }
                assertEquals(1, sum, 1e-6);
                assertTrue(kernel[4] >= .96);
            }
        }
        float[] horizontal = MusicCardMotionBlur.directionalKernel(1, 0, 1, .04, 1);
        assertTrue(horizontal[3] > horizontal[1]);
        assertEquals(1f, MusicCardMotionBlur.directionalKernel(0, 0, 1, .04, 1)[4]);
    }

    @Test
    void settledFramesReuseTheStillSampleButKeepTheClockCurrentForReversal() {
        var blur = new MusicCardMotionBlur();
        var open = MusicCardMotion.frame(1, 300, 10, 170, 22, 46, 14, 1);
        var closing = MusicCardMotion.frame(.55, 300, 10, 170, 22, 46, 14, 1);
        for (int i = 1; i <= 120; i++)
            assertSame(MusicCardMotionBlur.Sample.STILL, blur.advance(open, i * 16_000_000L));
        assertTrue(blur.advance(closing, 121 * 16_000_000L).active());
        assertSame(MusicCardMotionBlur.Sample.STILL, blur.advance(open, 150 * 16_000_000L));
    }

    @Test
    void onlyFixedTransportEndpointsReuseGeometry() {
        assertSame(MusicCardLayers.Outline.PREVIOUS,
                MusicCardLayers.Outline.transport(MusicCardEffects.Icon.PREVIOUS, .35));
        assertSame(MusicCardLayers.Outline.NEXT, MusicCardLayers.Outline.transport(MusicCardEffects.Icon.NEXT, .65));
        assertSame(MusicCardLayers.Outline.PLAY, MusicCardLayers.Outline.transport(MusicCardEffects.Icon.PLAY_PAUSE, 0));
        assertSame(MusicCardLayers.Outline.PAUSE, MusicCardLayers.Outline.transport(MusicCardEffects.Icon.PLAY_PAUSE, 1));
        assertNull(MusicCardLayers.Outline.transport(MusicCardEffects.Icon.PLAY_PAUSE, .5));
    }

    @Test
    void stationaryLongHeaderStopsReplayingWhenEitherMarqueeStarts() {
        assertTrue(MusicCapsuleCard.headerAtRest(540, 420, 900, 2000));
        assertFalse(MusicCapsuleCard.headerAtRest(540, 420, 901, 2000));
        assertFalse(MusicCapsuleCard.headerAtRest(540, 420, 0, 2001));
        assertTrue(MusicCapsuleCard.headerAtRest(30, 40, 10_000, 10_000));
    }

    @Test
    void clockLabelReusesSecondsAndInvalidatesOnSeekAndTrackReset() {
        var time = new MusicCardTimeLabel();
        assertSame(time.at(59_000), time.at(59_999));
        assertEquals("1:00", time.at(60_000));
        assertEquals("0:59", time.at(59_900));
        assertEquals("0:00", time.at(-1));
    }
}
