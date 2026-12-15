package com.muoniumplayer.core.rendering.ui;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TooltipPlacementTest {
    @Test void headerFlipsBelowButBottomBarStaysAbove() {
        assertEquals(new TooltipPlacement(280, 56),
                TooltipPlacement.place(385, 32, 52, 110, 16, 10, 25, 390, 260));
        assertEquals(new TooltipPlacement(10, 210),
                TooltipPlacement.place(25, 230, 252, 110, 16, 10, 25, 390, 260));
    }

    @Test void shortWindowKeepsBothEdgesInside() {
        var p = TooltipPlacement.place(25, 20, 30, 30, 20, 10, 10, 50, 40);
        assertTrue(p.y() >= 10 && p.y() + 20 <= 40);
    }
}
