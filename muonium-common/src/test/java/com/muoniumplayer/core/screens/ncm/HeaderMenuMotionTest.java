package com.muoniumplayer.core.screens.ncm;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class HeaderMenuMotionTest {
    @Test
    void reversingAtHalfwayKeepsThePanelAndRowsContinuous() {
        HeaderMenuMotion motion = new HeaderMenuMotion();
        assertEquals(0, motion.advance(true, 0, 3));
        motion.advance(true, 50, 3);
        float mid = motion.advance(true, 50, 3);
        assertEquals(.875, mid, .0001);
        double first = motion.row(0, 9);
        double last = motion.row(8, 9);
        assertTrue(first > last && last > 0);
        assertEquals(mid, motion.advance(false, 0, 3));
        assertEquals(first, motion.row(0, 9));
        float back = motion.advance(false, 30, 3);
        assertTrue(back < mid && back > 0);
        assertEquals(0, motion.row(8, 9));
        assertEquals(mid, motion.advance(true, 40, 3), .00001);
        motion.advance(false, 50, 3);
        assertEquals(0, motion.advance(false, 25, 3), .00001);
    }

    @Test
    void closingAndOpeningAreBoundedAndIndependent() {
        HeaderMenuMotion source = new HeaderMenuMotion();
        HeaderMenuMotion settings = new HeaderMenuMotion();
        for (int i = 0; i < 8; i++) source.advance(true, 25, 3);
        assertEquals(1, source.row(10, 11));
        assertEquals(0, settings.row(0, 9));
        for (int i = 0; i < 6; i++) source.advance(false, 25, 3);
        assertEquals(0, source.row(0, 11), .00001);
        assertTrue(settings.advance(true, 8000, 3) < 1);
        assertEquals(0, settings.row(8, 9));
    }
}
