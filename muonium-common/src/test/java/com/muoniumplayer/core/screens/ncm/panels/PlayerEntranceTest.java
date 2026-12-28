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

    @Test
    void headingLeadsCaptionAndFullLinesKeepTheirShaping() {
        assertTrue(PlayerEntrance.canCascade("反复聆听"));
        for (String title : new String[]{"", "私人 FM", "晚上好，云", "晚风🎵", "é", "一二三四五六七八九十百"}) {
            assertFalse(PlayerEntrance.canCascade(title));
        }
        PlayerEntrance opening = new PlayerEntrance();
        opening.advance(0, 3);
        opening.advance(60_000_000, 3);
        assertTrue(opening.phase(0, .62) > 0);
        assertEquals(0, opening.phase(.19, .78));
        for (int i = 2; i <= 6; i++) opening.advance(i * 60_000_000L, 3);
        assertEquals(1, opening.phase(.54, 1));
    }

    @Test
    void repeatedRollStartsAtVisiblePoseAndSettlesWithoutPointer() {
        for (int fps : new int[]{30, 60, 144, 240}) {
            IconGesture roll = new IconGesture();
            assertFalse(roll.moving());
            roll.fire();
            for (int i = 0; i <= fps / 4; i++) roll.advance(i * 1_000_000_000L / fps, 3);
            double angle = roll.angle(), height = roll.height();
            assertTrue(angle > 100 && height > .4);
            roll.fire();
            roll.advance(300_000_000L, 3);
            assertEquals(angle, roll.angle());
            assertEquals(height, roll.height());
            for (int i = 1; i <= fps; i++) {
                roll.advance(300_000_000L + i * 1_000_000_000L / fps, 3);
                assertTrue(roll.height() >= 0 && roll.height() <= 1);
            }
            assertFalse(roll.moving());
            assertEquals(0, roll.angle());
            assertEquals(0, roll.height());
        }
    }

    @Test
    void interiorStrokesAreStaggeredAndRetainTheirPoseOnASecondClick() {
        IconGesture icon = new IconGesture();
        icon.fire();
        icon.advance(0, 3);
        icon.advance(45_000_000, 3);
        assertTrue(icon.lead() > 0);
        assertEquals(0, icon.middle());
        icon.advance(110_000_000, 3);
        assertTrue(icon.lead() > icon.middle() && icon.middle() > icon.tail());
        icon.advance(166_000_000, 3);
        double a = icon.lead(), b = icon.middle(), c = icon.tail();
        assertTrue(c > 0);
        icon.fire();
        icon.advance(184_000_000, 3);
        assertEquals(a, icon.lead());
        assertEquals(b, icon.middle());
        assertEquals(c, icon.tail());
        icon.advance(1_500_000_000L, 3);
        assertFalse(icon.moving());
        assertEquals(0, icon.lead() + icon.middle() + icon.tail());
    }
}
