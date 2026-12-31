package com.muoniumplayer.core.screens.ncm.panels;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MenuSelectionMotionTest {
    private static final long MS = 1_000_000;

    @Test
    void highlightFollowsAdjacentRowsAndCanReverseBeforeLanding() {
        var motion = new MenuSelectionMotion();
        motion.update(0, 0, 20, 0);
        motion.update(0, 0, 20, 150 * MS);
        assertEquals(1, motion.opacity());
        motion.update(1, 23, 20, 160 * MS);
        motion.update(1, 23, 20, 200 * MS);
        double current = motion.top();
        assertTrue(current > 0 && current < 23);
        motion.update(0, 0, 20, 200 * MS);
        assertEquals(current, motion.top());
        motion.update(0, 0, 20, 340 * MS);
        assertEquals(0, motion.top());
        assertEquals(1, motion.emphasis(0, 20));
        assertEquals(0, motion.emphasis(23, 20));
        motion.update(7, 143, 20, 345 * MS);
        assertEquals(143, motion.top());
    }

    @Test
    void confirmationAndHoverNeverLeakBetweenMenus() {
        var menu = new MenuSelectionMotion();
        var submenu = new MenuSelectionMotion();
        menu.confirm(4);
        assertEquals(1, menu.target(1, true));
        assertEquals(4, menu.target(-1, false));
        assertEquals(-1, submenu.target(-1, false));
        menu.clear();
        assertEquals(0, menu.opacity());
        assertEquals(-1, menu.target(4, false));
        assertEquals(0, menu.pressed());
    }

    @Test
    void onlyPaintedHomeCardsAcceptTheCurrentClick() {
        double gap = com.muoniumplayer.core.screens.ncm.SPlayerStyle.px(12);
        double width = 160 + gap;
        assertEquals(0, HomeSections.cardAt(35, 20, width, 36, 2, 3));
        assertEquals(1, HomeSections.cardAt(95, 20, width, 36, 2, 3));
        assertEquals(2, HomeSections.cardAt(35, 50, width, 36, 2, 3));
        assertEquals(-1, HomeSections.cardAt(83, 20, width, 36, 2, 3));
        assertEquals(-1, HomeSections.cardAt(35, 38, width, 36, 2, 3));
        assertEquals(-1, HomeSections.cardAt(95, 50, width, 36, 2, 3));
        assertEquals(-1, HomeSections.cardAt(45, -20, width, 36, 2, 3));
    }

    @Test
    void fractionalGuttersNeverForceTheLastCoverOntoAnotherRow() {
        double gap = HomePanel.GRID_GAP;
        for (int px = 220; px <= 2400; px++) {
            for (double scale : new double[]{.5, .6, .75, 1, 1.25}) {
                double viewport = px * scale - 21.6;
                int columns = Math.max(1, (int) Math.floor((viewport + gap) / (84 + gap)));
                double width = GridMetrics.fitWidth(viewport, gap, columns);
                double end = width;
                for (int i = 1; i < columns; i++) end += width + gap;
                assertTrue(end <= viewport);
                assertTrue(viewport - end <= (columns + 1) / 64.0 + .00001);
            }
        }
    }

    @Test
    void underlineHasFixedEndpointsAndLimitedStretchInBothDirections() {
        assertEquals(14, SPlayerTabs.movingWidth(14, 40, 40, 400));
        assertEquals(14, SPlayerTabs.movingWidth(14, 400, 40, 400));
        assertEquals(14, SPlayerTabs.movingWidth(14, 40, 40, 40));
        assertEquals(SPlayerTabs.movingWidth(14, 80, 40, 120),
                SPlayerTabs.movingWidth(14, 80, 120, 40));
        assertTrue(SPlayerTabs.movingWidth(14, 220, 40, 400) < 24);
    }
}
