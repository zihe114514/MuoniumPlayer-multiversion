package com.muoniumplayer.core.screens.ncm.panels;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PlayerEntranceTest {
    @Test
    void visualOrderAndEndpointsSurviveFrameRateChanges() {
        for (int count : new int[]{2, 5, 7, 8, 9}) {
            for (int fps : new int[]{30, 60, 144, 240}) {
                PlayerEntrance motion = new PlayerEntrance();
                float[] previous = new float[count];
                for (int frame = 0; frame <= fps; frame++) {
                    long nanos = frame * 1_000_000_000L / fps;
                    motion.advance(nanos, 3);
                    for (int item = 0; item < count; item++) {
                        float level = motion.reveal(item, count);
                        assertTrue(previous[item] <= level && level <= 1);
                        assertTrue(item == 0 || level <= previous[item - 1]);
                        previous[item] = level;
                    }
                    if (nanos < 339_000_000) assertFalse(motion.complete());
                    if (nanos > 341_000_000) assertTrue(motion.complete());
                }
                assertEquals(1f, previous[count - 1]);
                assertEquals(0, PlayerEntrance.lift(previous[count - 1]));
            }
        }
    }

    @Test
    void duplicateSamplesLongFramesAndReopeningDoNotSkipTheFirstBeat() {
        PlayerEntrance entrance = new PlayerEntrance();
        entrance.advance(-1_000_000L, 3);
        entrance.advance(0L, 3);
        float early = entrance.reveal(0, 9);
        assertTrue(early > 0);
        entrance.advance(0L, 3);
        assertEquals(early, entrance.reveal(0, 9));
        entrance.advance(10_000_000_000L, 3);
        assertTrue(entrance.reveal(0, 9) > early);
        assertEquals(0, entrance.reveal(8, 9));
        entrance.restart();
        entrance.advance(20_000_000_000L, 3);
        assertEquals(0, entrance.reveal(0, 9));
        assertFalse(entrance.complete());
    }

    @Test
    void uiSpeedIsSampledWithoutRestartingTheTimeline() {
        PlayerEntrance motion = new PlayerEntrance();
        motion.advance(0, 1);
        motion.advance(50_000_000, 1);
        float first = motion.reveal(0, 7);
        motion.advance(100_000_000, 3);
        assertTrue(motion.reveal(0, 7) > first);
        PlayerEntrance reference = new PlayerEntrance();
        reference.advance(0, 2);
        reference.advance(50_000_000, 2);
        reference.advance(100_000_000, 2);
        assertEquals(reference.reveal(0, 7), motion.reveal(0, 7), .00001);
    }
}
