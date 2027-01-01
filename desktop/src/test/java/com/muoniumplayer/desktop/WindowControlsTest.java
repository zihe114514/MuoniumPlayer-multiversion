package com.muoniumplayer.desktop;

import org.junit.jupiter.api.Test;
import static com.muoniumplayer.desktop.WindowControls.Button.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.lwjgl.sdl.SDLVideo.*;

final class WindowControlsTest {
    private final WindowControls bar = new WindowControls();

    @Test void onlyTheEmptyHeaderAndEdgesAreNonClientAreas() {
        bar.resize(1440, 900, 1, false);
        bar.titleBar(940, 1045, 76);
        assertEquals(SDL_HITTEST_DRAGGABLE, bar.hit(980, 38));
        assertEquals(SDL_HITTEST_NORMAL, bar.hit(840, 38));
        assertEquals(SDL_HITTEST_NORMAL, bar.hit(1060, 38));
        assertEquals(SDL_HITTEST_NORMAL, bar.hit(980, 150));
        assertEquals(SDL_HITTEST_RESIZE_LEFT, bar.hit(1, 120));
        assertEquals(SDL_HITTEST_RESIZE_BOTTOMRIGHT, bar.hit(1431, 891));
        bar.overlay();
        assertEquals(SDL_HITTEST_NORMAL, bar.hit(980, 38));
    }

    @Test void buttonsHaveSeparateTargetsAtEachDensity() {
        for (int w : new int[]{720, 1265, 1440, 2560}) {
            for (float dpi : new float[]{1, 1.25f, 1.5f, 2}) {
                bar.resize(w, 826, dpi, false);
                bar.titleBar(450, w - 350, 70);
                assertTrue(bar.radius() > 0);
                assertNull(bar.at(w - bar.reserved(), 35));
                for (var button : WindowControls.Button.values()) {
                    float x = bar.centerX(button);
                    assertEquals(SDL_HITTEST_NORMAL, bar.hit(x, 35));
                    assertSame(button, bar.at(x, 35));
                    assertTrue(bar.press(x, 35));
                    assertSame(button, bar.release(x, 35));
                    assertFalse(bar.captured());
                    assertNull(bar.at(x, 80));
                }
                bar.resize(w, 826, dpi, true);
                assertEquals(0, bar.radius());
                assertEquals(SDL_HITTEST_NORMAL, bar.hit(w - 1, 0));
                assertSame(CLOSE, bar.at(w - 1, 0));
            }
        }
    }

    @Test void releaseOutsideOrFocusLossCancelsAnAction() {
        bar.resize(1265, 826, 1, false);
        bar.titleBar(800, 1000, 72);
        float x = bar.centerX(CLOSE);
        assertTrue(bar.press(x, 36));
        assertNull(bar.release(bar.centerX(MAXIMIZE), 36));
        assertTrue(bar.press(x, 36));
        bar.cancel();
        assertNull(bar.release(x, 36));
        assertTrue(bar.press(x, 36));
        assertNull(bar.release(-1, -1));
        assertFalse(bar.press(300, 36));
        assertNull(bar.release(x, 36));
    }
}
