package com.muoniumplayer.desktop;

import org.junit.jupiter.api.Test;
import static com.muoniumplayer.desktop.TrayLayout.Action.*;
import static com.muoniumplayer.desktop.TrayLayout.*;
import static org.junit.jupiter.api.Assertions.*;

class TrayLayoutTest {
    @Test void eachButtonHasItsOwnTarget() {
        assertSame(TRACK, hit(31, 31));
        assertSame(SEEK, hit(169, 89));
        assertSame(MODE, hit(36, 128));
        assertSame(PREVIOUS, hit(96, 128));
        assertSame(PLAY, hit(160, 128));
        assertSame(NEXT, hit(224, 128));
        assertSame(QUEUE, hit(284, 128));
        assertSame(MUTE, hit(31, 180));
        assertSame(VOLUME, hit(156, 180));
        assertSame(SHOW, hit(150, 231));
        assertSame(PIN, hit(280, 271));
        assertSame(SETTINGS, hit(33, 311));
        assertSame(EXIT, hit(88, 360));
        assertNull(hit(0, 353));
        assertNull(hit(110, 336));
        assertNull(hit(110, 204));
    }

    @Test void slidersClampCapturedDrags() {
        for (boolean volume : new boolean[]{true, false}) {
            assertEquals(0f, fraction(-10, volume));
            assertEquals(1f, fraction(WIDTH + 100, volume));
        }
        assertEquals(.5f, fraction(160, false));
        assertEquals(.5f, fraction(155.5f, true));
    }

    @Test void workAreaAndNegativeCoordinatesAreRespected() {
        for (int w : new int[]{280, 720, 1920}) {
            for (int h : new int[]{300, 550, 1032}) {
                for (int x : new int[]{-w, -w/2, 0}) {
                    for (int y : new int[]{-h, -h/2, 0}) {
                        for (float scale : new float[]{1, 1.25f, 1.75f, 3}) {
                            var bounds = place(x, y, -w, -h, w, h, scale);
                            assertTrue(bounds.x() > -w && bounds.y() > -h);
                            assertTrue(bounds.x() + bounds.width() < 0 && bounds.y() + bounds.height() < 0);
                            assertTrue(bounds.width() > 0 && bounds.height() > 0);
                        }
                    }
                }
            }
        }
    }
}
