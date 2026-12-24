package com.muoniumplayer.compat.mc;

import com.muoniumplayer.core.input.TextInputFocus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class Lwjgl3ifyTextInputTest {

    private static final class FakeBackend implements Lwjgl3ifyTextInput.Backend {
        boolean available = true;
        int depth = 0;
        int beginCalls = 0;
        int endCalls = 0;
        final List<int[]> caretCalls = new ArrayList<>();

        @Override
        public boolean isAvailable() {
            return available;
        }

        @Override
        public int textInputDepth() {
            return depth;
        }

        @Override
        public void beginTextInput() {
            beginCalls++;
            depth++;
        }

        @Override
        public void endTextInput() {
            endCalls++;
            if (depth > 0) {
                depth--;
            }
        }

        @Override
        public void setTextInputArea(int pixelX, int pixelY, int pixelHeight) {
            caretCalls.add(new int[]{pixelX, pixelY, pixelHeight});
        }
    }

    @AfterEach
    void resetBackend() {
        Lwjgl3ifyTextInput.installBackendForTest(null);
    }

    @Test
    void ownerMismatchDoesNotReleaseNewScreenIme() {
        var fake = new FakeBackend();
        Lwjgl3ifyTextInput.installBackendForTest(fake);
        Object oldScreen = new Object();
        Object newScreen = new Object();

        Lwjgl3ifyTextInput.ensureActive(oldScreen);
        assertEquals(1, fake.beginCalls);
        assertEquals(1, fake.depth);
        assertTrue(Lwjgl3ifyTextInput.isActive());

        // Switching directly to another HostGuiScreen transfers ownership without double-incrementing depth.
        Lwjgl3ifyTextInput.ensureActive(newScreen);
        assertEquals(1, fake.beginCalls);
        assertEquals(1, fake.depth);

        // Late onGuiClosed() from oldScreen must not close newScreen's IME.
        Lwjgl3ifyTextInput.release(oldScreen);
        assertEquals(0, fake.endCalls);
        assertEquals(1, fake.depth);
        assertTrue(Lwjgl3ifyTextInput.isActive());

        // Closing newScreen releases cleanly.
        Lwjgl3ifyTextInput.release(newScreen);
        assertEquals(1, fake.endCalls);
        assertEquals(0, fake.depth);
        assertFalse(Lwjgl3ifyTextInput.isActive());
    }

    @Test
    void externalResetPreventsCharSwallowingAndExtraDecrement() {
        var fake = new FakeBackend();
        Lwjgl3ifyTextInput.installBackendForTest(fake);
        Object screen = new Object();

        Lwjgl3ifyTextInput.ensureActive(screen);
        assertTrue(Lwjgl3ifyTextInput.isActive());

        // Simulate lwjgl3ify ClientProxy.onGuiChange -> TextFieldHandler.resetTextInput().
        fake.depth = 0;

        // isActive() must immediately report false so keyTyped() won't strip chars into '\0'.
        assertFalse(Lwjgl3ifyTextInput.isActive());

        // Re-entering drawScreen re-acquires text input once.
        Lwjgl3ifyTextInput.ensureActive(screen);
        assertEquals(2, fake.beginCalls);
        assertEquals(1, fake.depth);
        assertTrue(Lwjgl3ifyTextInput.isActive());

        // If resetTextInput() already cleared depth before onGuiClosed(), release() must not call endTextInput().
        fake.depth = 0;
        Lwjgl3ifyTextInput.release(screen);
        assertEquals(0, fake.endCalls);
        assertFalse(Lwjgl3ifyTextInput.isActive());
    }

    @Test
    void caretUpdatesDeduplicateAndResetOnReacquire() {
        var fake = new FakeBackend();
        Lwjgl3ifyTextInput.installBackendForTest(fake);
        Object screen = new Object();

        // Ignored while inactive.
        Lwjgl3ifyTextInput.updateCaretArea(new TextInputFocus.Caret(120.4, 40.2, 58.6));
        assertTrue(fake.caretCalls.isEmpty());

        Lwjgl3ifyTextInput.ensureActive(screen);
        Lwjgl3ifyTextInput.updateCaretArea(new TextInputFocus.Caret(120.4, 40.2, 58.6));
        Lwjgl3ifyTextInput.updateCaretArea(new TextInputFocus.Caret(120.1, 40.9, 58.1));
        assertEquals(1, fake.caretCalls.size());
        assertArrayEquals(new int[]{120, 40, 19}, fake.caretCalls.get(0));

        // Moving caret dispatches a new update.
        Lwjgl3ifyTextInput.updateCaretArea(new TextInputFocus.Caret(152.6, 40.2, 58.6));
        assertEquals(2, fake.caretCalls.size());
        assertArrayEquals(new int[]{153, 40, 19}, fake.caretCalls.get(1));

        // Re-acquiring after release clears the dedup cache so the next caret always updates.
        Lwjgl3ifyTextInput.release(screen);
        Lwjgl3ifyTextInput.ensureActive(screen);
        Lwjgl3ifyTextInput.updateCaretArea(new TextInputFocus.Caret(152.6, 40.2, 58.6));
        assertEquals(3, fake.caretCalls.size());
    }
}
