package com.muoniumplayer.core.rendering.ui.control;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class UniformRowsTest {
    @Test
    void bufferedAndTightlyClippedWindowsMatchTheOriginalRowRanges() {
        UniformRows window = new UniformRows();
        for (double stride : new double[]{1, 7.5, 30}) {
            for (double offset : new double[]{0, .25, 30, 71.25, 9990 * stride, 10010 * stride}) {
                for (int height : new int[]{0, 1, 60, 299}) {
                    int first = (int) Math.floor(offset / stride);
                    int end = (int) Math.ceil((offset + height) / stride);
                    window.update(10000, offset, height, stride, 1, 2);
                    assertEquals(Math.min(10000, Math.max(0, first - 1)), window.first());
                    assertEquals(Math.min(10000, end + 2), window.end());
                    window.update(10000, offset, height, stride, 0, 0);
                    assertEquals(Math.min(10000, first), window.first());
                    assertEquals(Math.min(10000, end), window.end());
                }
            }
        }
    }

    @Test
    void fixedSlotsFollowTheCurrentDataAndReleaseAStaleTail() {
        UniformRows window = new UniformRows();
        window.update(5, 1.25, 2, 1, 0, 1);
        assertEquals(.25, window.fraction());
        assertEquals("B", window.item(List.of("A", "B", "C", "D", "E"), 0));
        assertEquals("A", window.item(List.of("B", "A", "C"), 0));
        assertNull(window.item(List.of("B"), 0));
        assertNull(window.item(List.of("A", "B"), -1));
        double offset = UniformRows.clampOffset(1.25, 1, 2);
        assertEquals(0, offset);
        window.update(1, offset, 2, 1, 0, 1);
        assertEquals("B", window.item(List.of("B"), 0));
        assertNull(window.item(List.of("B", "C"), 1));
        window.update(0, 10, 2, 1, 0, 1);
        assertEquals(0, window.first());
        assertEquals(0, window.end());
        assertEquals(0, window.fraction());
        assertNull(window.item(List.of("C"), 0));
    }
}
