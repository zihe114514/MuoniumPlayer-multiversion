package com.muoniumplayer.core.rendering;

import com.muoniumplayer.core.rendering.DownloadDynamicIsland.VisibilityClock;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class IslandPlayerListTest {
    @Test
    void tenHzVisibilityUsesElapsedTimeEvenAcrossNanoTimeZero() {
        VisibilityClock clock = new VisibilityClock();
        float alpha = clock.tick(0, true, -100_000_000L, 1);
        alpha = clock.tick(alpha, true, 0L, 1);
        assertTrue(alpha > 0 && alpha < 1);
        assertEquals(1f, clock.tick(alpha, true, 100_000_000L, 1));
        clock.tick(1, false, 200_000_000L, 1);
        alpha = clock.tick(1, false, 300_000_000L, 1);
        assertEquals(0f, clock.tick(alpha, false, 400_000_000L, 1));
    }

    @Test
    void idleTimeDoesNotSkipExitAndReleaseReversesFromCurrentOpacity() {
        VisibilityClock clock = new VisibilityClock();
        long now = 1_000_000_000L;
        clock.tick(1f, true, now, 1);
        now += 600_000_000_000L;
        float current = clock.tick(1f, false, now, 1);
        assertEquals(1f, current);
        for (int frame = 0; frame < 4; frame++) {
            float next = clock.tick(current, false, now += 16_000_000L, 1);
            assertTrue(next > 0 && next < current);
            current = next;
        }
        assertEquals(current, clock.tick(current, true, now += 16_000_000L, 1));
        assertTrue(clock.tick(current, true, now + 16_000_000L, 1) > current);
    }

    @Test
    void heldKeyFinishesExitAndCannotStartHiddenIsland() {
        var list = new IslandVisibilityGate.Scene(true, true, false);
        assertTrue(VisibilityClock.canExit(list, 1f));
        assertFalse(VisibilityClock.canExit(new IslandVisibilityGate.Scene(false, true, false), 1f));
        assertFalse(VisibilityClock.canExit(new IslandVisibilityGate.Scene(true, true, true), 1f));
        VisibilityClock clock = new VisibilityClock();
        float current = 1f;
        for (int i = 1; i <= 11; i++) current = clock.tick(current, false, i * 20_000_000L, 1);
        assertEquals(0f, current);
        assertFalse(VisibilityClock.canExit(list, current));
        clock.reset();
        assertEquals(0f, clock.tick(current, true, 800_000_000_000L, 1));
    }
}
