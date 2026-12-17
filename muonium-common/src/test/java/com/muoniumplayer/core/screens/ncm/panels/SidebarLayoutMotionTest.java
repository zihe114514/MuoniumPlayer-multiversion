package com.muoniumplayer.core.screens.ncm.panels;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SidebarLayoutMotionTest {
    @Test void frameClockMayCrossZeroDuringDelayedEntrance() {
        SidebarLayoutMotion motion = new SidebarLayoutMotion(null, 50, 48, SidebarLayoutMotion.EntranceStyle.DEFAULT);
        motion.tick(-200, 100, 300);
        motion.tick(-170, 100, 300);
        assertEquals(0f, motion.alpha());
        motion.tick(0, 100, 300);
        assertEquals(.875f, motion.alpha());
        motion.tick(150, 100, 300);
        assertTrue(motion.isFinished());
    }

    @Test void everyHeaderActionFitsIncludingUnreadAndDownloading() {
        var layout = new NavigateBar.HeaderLayout();
        for (int width = 148; width <= 960; width += 3) {
            for (int mask = 0; mask < 4; mask++) {
                layout.measure(width, 24, (mask & 1) != 0, (mask & 2) != 0, 96, 128);
                int count = 7 + Integer.bitCount(mask);
                double used = (count - 3) * layout.size + count * layout.gap + layout.backGap
                        + layout.account + layout.source + layout.search;
                assertTrue(used <= width + 1e-8);
                assertTrue(layout.size >= 16 && layout.account >= layout.size && layout.source >= layout.size);
                assertTrue(layout.search >= layout.size);
            }
        }
        assertFalse(layout.iconSearch || layout.iconSource);
        assertEquals(128, layout.account);
    }

    @Test void newSectionEntersFromBelowThenStopsExactlyAtItsLayout() {
        SidebarLayoutMotion motion = new SidebarLayoutMotion(null);
        motion.tick(1_000, 100, 300);
        assertEquals(6.0, motion.offset());
        assertEquals(0f, motion.alpha());
        motion.tick(1_150, 100, 300);
        assertEquals(.75, motion.offset(), .00001);
        assertEquals(.875f, motion.alpha());
        motion.tick(1_300, 100, 300);
        assertEquals(0.0, motion.offset());
        assertEquals(1f, motion.alpha());
        assertTrue(motion.isFinished());
    }
    @Test void existingSectionMovesWithoutFlashingOrChangingItsTargetLayout() {
        SidebarLayoutMotion motion = new SidebarLayoutMotion(new SidebarLayoutMotion.Snapshot(140, 1f));
        motion.tick(1_000, 100, 300);
        assertEquals(40.0, motion.offset());
        assertEquals(1f, motion.alpha());
        motion.tick(1_150, 90, 300); // 滚动时目标移动，残差不重新起一趟。
        assertEquals(5.0, motion.offset(), .00001);
        assertEquals(1f, motion.alpha());
        motion.tick(1_300, 80, 300);
        assertEquals(0.0, motion.offset());
    }
    @Test void anotherRebuildContinuesFromCurrentVisualPositionAndOpacity() {
        SidebarLayoutMotion first = new SidebarLayoutMotion(null);
        first.tick(1_000, 100, 300);
        first.tick(1_120, 100, 300);
        double visualY = 100 + first.offset();
        float opacity = first.alpha();
        SidebarLayoutMotion next = new SidebarLayoutMotion(new SidebarLayoutMotion.Snapshot(visualY, opacity));
        next.tick(1_120, 120, 300);
        assertEquals(visualY, 120 + next.offset(), .00001);
        assertEquals(opacity, next.alpha());
        next.tick(1_420, 120, 300);
        assertEquals(0.0, next.offset());
        assertEquals(1f, next.alpha());
    }
    @Test void unchangedRowsDoNotAcquireAnIdleAnimation() {
        SidebarLayoutMotion motion = new SidebarLayoutMotion(new SidebarLayoutMotion.Snapshot(100, 1));
        motion.tick(1_000, 100, 300);
        assertTrue(motion.isFinished());
        assertEquals(0.0, motion.offset());
        assertEquals(1f, motion.alpha());
    }
    @Test void longMovesAreBoundedAndClockReversalDoesNotCreateInvalidAlpha() {
        SidebarLayoutMotion motion = new SidebarLayoutMotion(new SidebarLayoutMotion.Snapshot(-10_000, 1));
        motion.tick(1_000, 100, 300);
        assertEquals(-48.0, motion.offset());
        motion.tick(900, 100, 300);
        assertEquals(-48.0, motion.offset());
        assertEquals(1f, motion.alpha());
        motion.tick(2_000, 100, 300);
        assertTrue(motion.isFinished());
    }
    @Test void sourceScopedDiscoveryChangesButSharedRowsKeepTheirIdentity() {
        // 「最近播放」在网易云和酷狗下各是一行：同一个栏目键，按音源区分身份。
        assertNotEquals(SidebarLayoutMotion.rowKey("nav:recent", "NETEASE"),
                SidebarLayoutMotion.rowKey("nav:recent", "KUGOU"));
        assertNotEquals(SidebarLayoutMotion.rowKey("section:discovery", "GD:netease"),
                SidebarLayoutMotion.rowKey("section:discovery", "GD:qq"));
        for (String key : new String[]{"nav:home", "nav:stats", "nav:liked", "nav:favorites",
                "section:local", "section:account", "hint:local-empty", "local:123:mix", "imported:123:mix"}) {
            assertEquals(SidebarLayoutMotion.rowKey(key, "NETEASE"), SidebarLayoutMotion.rowKey(key, "KUGOU"));
        }
    }
    @Test void largeGapFillUsesReflowTravelAndDelayedSchedule() {
        SidebarLayoutMotion motion = new SidebarLayoutMotion(
                new SidebarLayoutMotion.Snapshot(300, 1f), 42L,
                SidebarLayoutMotion.REFLOW_MAX_TRAVEL, SidebarLayoutMotion.EntranceStyle.DEFAULT);
        motion.tick(1_000, 100, 300);
        assertEquals(200.0, motion.offset(), .00001);
        motion.tick(1_042, 100, 300); // 延迟阶段保持原视觉位置不动
        assertEquals(200.0, motion.offset(), .00001);
        motion.tick(1_342, 100, 300);
        assertEquals(0.0, motion.offset(), .00001);
        assertTrue(motion.isFinished());
    }
    @Test void distributedEntranceStylesDifferAndConvergeCleanly() {
        SidebarLayoutMotion slide = new SidebarLayoutMotion(
                null, 0L, SidebarLayoutMotion.REFLOW_MAX_TRAVEL, SidebarLayoutMotion.EntranceStyle.SLIDE_IN);
        SidebarLayoutMotion bloom = new SidebarLayoutMotion(
                null, 0L, SidebarLayoutMotion.REFLOW_MAX_TRAVEL, SidebarLayoutMotion.EntranceStyle.GENTLE_BLOOM);
        slide.tick(1_000, 100, 300);
        bloom.tick(1_000, 100, 300);
        assertTrue(slide.offsetX() < 0.0 && Math.abs(slide.scale() - 1.0) < 0.001);
        assertTrue(bloom.scale() < 1.0 && Math.abs(bloom.offsetX()) < 0.001);
        slide.tick(1_300, 100, 300);
        bloom.tick(1_300, 100, 300);
        assertEquals(0.0, slide.offsetX());
        assertEquals(1.0, slide.scale());
        assertEquals(1.0, bloom.scale());
        assertTrue(slide.isFinished() && bloom.isFinished());
        assertNotEquals(SidebarLayoutMotion.entranceStyleFor("section:discovery", true, 0),
                SidebarLayoutMotion.entranceStyleFor("hint:local-empty", true, 1));
    }
}
