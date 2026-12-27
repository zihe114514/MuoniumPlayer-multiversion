package com.muoniumplayer.core.screens.ncm.panels;

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class LibraryMotionTest {
    @Test
    void interruptedSlideStartsAtTheLastPaintedCenterAndResizeSnapsIntoPlace() {
        var tabs = new SPlayerTabs().selected(0);
        assertEquals(18, tabs.advanceBar(18, 0), .001);
        assertEquals(18, tabs.selected(4).advanceBar(196, 10_000_000L), .001);
        double center = tabs.advanceBar(196, 140_000_000L);
        assertTrue(center > 18 && center < 196);
        assertEquals(center, tabs.selected(1).advanceBar(46, 141_000_000L), .001);
        assertEquals(46, tabs.advanceBar(46, 461_000_000L), .001);
        assertEquals(36, tabs.advanceBar(36, 462_000_000L), .001);
    }

    @Test
    void primaryReselectIsDistinctFromNavigatingOrOpeningAContextMenu() {
        var reselects = new AtomicInteger();
        var target = new AtomicInteger(-1);
        var tabs = new SPlayerTabs().tabs("概览", "歌曲").selected(0)
                .fitAvailableWidth(reselects::incrementAndGet).onSelect(target::set);
        tabs.getChildren().get(0).onMouseClicked(0, 0, 1);
        assertEquals(0, reselects.get());
        tabs.getChildren().get(0).onMouseClicked(0, 0, 0);
        assertEquals(1, reselects.get());
        assertEquals(-1, target.get());
        tabs.getChildren().get(1).onMouseClicked(0, 0, 0);
        assertEquals(1, target.get());
        assertEquals(1, reselects.get());
    }
}
