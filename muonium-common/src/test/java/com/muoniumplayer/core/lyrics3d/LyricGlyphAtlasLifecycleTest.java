package com.muoniumplayer.core.lyrics3d;

import com.muoniumplayer.core.screens.ncm.LyricLine;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class LyricGlyphAtlasLifecycleTest {

    @Test
    void mixedSizesFillTheGutterWithoutAdvancingOrOverlappingGlowRows() {
        var page = new LyricGlyphAtlas.Page(1, 1024, 1024);
        page.splitForGlow(174);
        for (int i = 0; i < 25; i++) {
            int[] glow = page.probe(174, 191);
            assertNotNull(glow);
            assertEquals(176 * (i % 5), glow[0]);
            assertEquals(193 * (i / 5), glow[1]);
            if (i < 7) {
                int[] ink = page.probeColumn(98, 127);
                assertNotNull(ink);
                assertEquals(880, ink[0]);
                assertEquals(129 * i, ink[1]);
                assertEquals(ink[1], page.probeColumn(98, 127)[1], "失败或未提交不能吃掉空位");
                page.commit(ink[0], ink[1], 98, 127);
            }
            page.commit(glow[0], glow[1], 174, 191);
        }
        assertNull(page.probeColumn(98, 127));
        assertNull(page.probeColumn(144, 1), "侧列也要保留双线性采样间距");
        assertNull(page.probe(174, 191));
        assertEquals(903, page.columnY);
    }

    @SuppressWarnings("unchecked")
    private static List<LyricGlyphAtlas.Page> pages() throws Exception {
        Field field = LyricGlyphAtlas.class.getDeclaredField("PAGES");
        field.setAccessible(true);
        return (List<LyricGlyphAtlas.Page>) field.get(null);
    }

    private static final class FakeHost implements LyricGlyphAtlas.Host {
        final List<Object> deleted = new ArrayList<>();

        @Override
        public Object createPage(int width, int height) {
            return new Object();
        }

        @Override
        public void uploadCell(Object page, int x, int y, int w, int h, int[] pixelsArgb) {
        }

        @Override
        public void deletePage(Object page) {
            deleted.add(page);
        }
    }

    @Test
    void idleGuiReclaimsLiveAndRetiredPagesOnlyAfterAQuietInterval() throws Exception {
        FakeHost host = new FakeHost();
        var saved = LyricGlyphAtlas.host();
        LyricGlyphAtlas.setHost(host);
        try {
            LyricGlyphAtlas.invalidateAll();
            LyricGlyphAtlas.beginFrame();
            var pages = pages();
            pages.add(new LyricGlyphAtlas.Page(1, 1024, 1024));
            LyricGlyphAtlas.releaseIfIdle(0);
            LyricGlyphAtlas.beginFrame();
            LyricGlyphAtlas.releaseIfIdle(60_000_000_000L);
            assertEquals(1, pages.size());
            LyricGlyphAtlas.invalidateAll();
            pages.add(new LyricGlyphAtlas.Page(2, 1024, 1024));
            LyricGlyphAtlas.releaseIfIdle(89_999_999_999L);
            assertEquals(0, host.deleted.size());
            LyricGlyphAtlas.releaseIfIdle(90_000_000_000L);
            LyricGlyphAtlas.beginFrame();
            assertEquals(List.of(1, 2), host.deleted);
            assertEquals(0, pages.size());
        } finally {
            LyricGlyphAtlas.invalidateAll();
            LyricGlyphAtlas.beginFrame();
            LyricGlyphAtlas.setHost(saved);
        }
    }

    @Test
    @DisplayName("热换字体后更换宿主，页只能由原宿主在下一帧释放")
    void swappingHostRetiresBothGenerationsWithTheirOwner() throws Exception {
        FakeHost original = new FakeHost();
        FakeHost replacement = new FakeHost();
        var saved = LyricGlyphAtlas.host();
        LyricGlyphAtlas.setHost(original);
        try {
            LyricGlyphAtlas.invalidateAll();
            LyricGlyphAtlas.beginFrame();
            var pages = pages();
            Object a = new Object(), b = new Object();
            pages.add(new LyricGlyphAtlas.Page(a, 256, 256));
            LyricGlyphAtlas.onFontChanged();
            LyricGlyphAtlas.beginFrame();
            assertEquals(1, pages.size());
            pages.add(new LyricGlyphAtlas.Page(b, 256, 256));
            LyricGlyphAtlas.setHost(replacement);
            assertEquals(0, pages.size());
            assertEquals(0, original.deleted.size());
            LyricGlyphAtlas.beginFrame();
            assertEquals(List.of(a, b), original.deleted);
            assertEquals(0, replacement.deleted.size());
        } finally {
            LyricGlyphAtlas.invalidateAll();
            LyricGlyphAtlas.beginFrame();
            LyricGlyphAtlas.setHost(saved);
        }
    }

    @Test
    void speculativeUploadsCannotEvictThisFramesVisiblePages() throws Exception {
        FakeHost host = new FakeHost();
        var saved = LyricGlyphAtlas.host();
        LyricGlyphAtlas.setHost(host);
        try {
            LyricGlyphAtlas.invalidateAll();
            LyricGlyphAtlas.beginFrame();
            var pages = pages();
            for (int i = 0; i < LyricGlyphAtlas.MAX_PAGES; i++) {
                var page = new LyricGlyphAtlas.Page(i, 256, 256);
                page.touch();
                pages.add(page);
            }
            var warm = LyricGlyphAtlas.class.getDeclaredField("prewarmedThisFrame");
            warm.setAccessible(true);
            var probe = LyricGlyphAtlas.class.getDeclaredMethod("probeOrMakePageLocked",
                    LyricGlyphAtlas.Host.class, int.class, int.class);
            probe.setAccessible(true);
            warm.setBoolean(null, true);
            assertNull(probe.invoke(null, host, 800, 800));
            LyricGlyphAtlas.beginFrame();
            assertEquals(0, host.deleted.size());
            for (int i = 1; i < pages.size(); i++) pages.get(i).touch();
            warm.setBoolean(null, true);
            assertNotNull(probe.invoke(null, host, 800, 800));
            LyricGlyphAtlas.beginFrame();
            assertEquals(List.of(0), host.deleted);
        } finally {
            LyricGlyphAtlas.invalidateAll();
            LyricGlyphAtlas.beginFrame();
            LyricGlyphAtlas.setHost(saved);
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void fullAtlasReusesOnlyAnExpiredExactSizeSlotAndKeepsTheShelf() throws Exception {
        FakeHost host = new FakeHost();
        var saved = LyricGlyphAtlas.host();
        LyricGlyphAtlas.setHost(host);
        try {
            LyricGlyphAtlas.invalidateAll();
            LyricGlyphAtlas.beginFrame();
            var pages = pages();
            var field = LyricGlyphAtlas.class.getDeclaredField("CELLS");
            field.setAccessible(true);
            var cells = (Map<LyricGlyphAtlas.CellKey, LyricGlyphAtlas.GlyphCell>) field.get(null);
            for (int i = 0; i < LyricGlyphAtlas.MAX_PAGES; i++) {
                var page = new LyricGlyphAtlas.Page(i, 128, 128);
                page.commit(0, 0, 126, 126);
                page.touch();
                pages.add(page);
            }
            var page = pages.get(0);
            for (int i = 0; i < 4; i++) {
                char ch = "ABCD".charAt(i);
                page.characters.set(ch);
                cells.put(LyricGlyphAtlas.inkKey(ch, 0xffffff),
                        new LyricGlyphAtlas.GlyphCell(page, 30 * i, 0, 28, 40, 1, 1, 20, 32, 4));
            }
            var line = new WorldLyricsState.SpawnedLine(List.of("A"), List.of("B"),
                    null, false, 0, 1500, 0, 0, 0, 0, 0, 0, null);
            var row = new WorldLyricsState.Row(line, 0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 0, false);
            var frame = new WorldLyricsState.Frame(List.of(row), true);
            var next = new LyricLine(1500, "C");
            var probe = LyricGlyphAtlas.class.getDeclaredMethod("probeOrMakePageLocked",
                    LyricGlyphAtlas.Host.class, int.class, int.class);
            probe.setAccessible(true);
            LyricGlyphAtlas.protectLines(frame, next, WorldLyricsSettings.defaults(), 1000);
            assertNull(probe.invoke(null, host, 28, 40), "本帧提交的字不能覆盖");
            LyricGlyphAtlas.beginFrame();
            LyricGlyphAtlas.protectLines(frame, next, WorldLyricsSettings.defaults(), 1000);
            int[] slot = (int[]) probe.invoke(null, host, 28, 40);
            assertEquals(90, slot[0], "在场主行、译文和预备行都要保留");
            assertEquals(0, slot[2]);
            assertEquals(3, cells.size());
            assertNull(cells.get(LyricGlyphAtlas.inkKey('D', 0xffffff)));
            int[] retry = (int[]) probe.invoke(null, host, 28, 40);
            assertEquals(90, retry[0], "上传未提交时仍可复用相同的空格");
            page.commit(retry[0], retry[1], 28, 40);
            assertNull(page.vacant);
            assertEquals(128, page.shelfX);
            assertEquals(128, page.shelfH);
            assertEquals(0, host.deleted.size());
        } finally {
            LyricGlyphAtlas.invalidateAll();
            LyricGlyphAtlas.beginFrame();
            LyricGlyphAtlas.setHost(saved);
        }
    }

    @Test
    @DisplayName("连续换色可跨帧腾出多张冷页，仍保护热页和延迟提交")
    void prewarmCanReclaimColdPagesAcrossFrames() throws Exception {
        FakeHost host = new FakeHost();
        var saved = LyricGlyphAtlas.host();
        LyricGlyphAtlas.setHost(host);
        try {
            LyricGlyphAtlas.invalidateAll();
            LyricGlyphAtlas.beginFrame();
            var pages = pages();
            for (int i = 0; i < LyricGlyphAtlas.MAX_PAGES; i++) {
                var page = new LyricGlyphAtlas.Page(i, 256, 256);
                page.touch();
                if (i < 2) page.lastUseNanos -= 2_000_000_000L;
                pages.add(page);
            }
            var warm = LyricGlyphAtlas.class.getDeclaredField("prewarmedThisFrame");
            warm.setAccessible(true);
            var probe = LyricGlyphAtlas.class.getDeclaredMethod("probeOrMakePageLocked",
                    LyricGlyphAtlas.Host.class, int.class, int.class);
            probe.setAccessible(true);
            for (int i = 0; i < 2; i++) {
                LyricGlyphAtlas.beginFrame();
                if (i == 1) assertNull(probe.invoke(null, host, 800, 800), "正式绘制仍受防抖保护");
                warm.setBoolean(null, true);
                int[] at = (int[]) probe.invoke(null, host, 800, 800);
                assertNotNull(at);
                var added = pages.get(at[2]);
                added.commit(at[0], at[1], 800, 800);
                added.touch();
                assertNull(probe.invoke(null, host, 800, 800), "同一帧不能再淘汰当前字体页");
                assertEquals(i, host.deleted.size());
                assertEquals(LyricGlyphAtlas.MAX_PAGES, pages.size());
            }
            LyricGlyphAtlas.beginFrame();
            warm.setBoolean(null, true);
            assertNull(probe.invoke(null, host, 800, 800), "尚未闲置一秒的页不可连续淘汰");
            assertEquals(List.of(0, 1), host.deleted);
        } finally {
            LyricGlyphAtlas.invalidateAll();
            LyricGlyphAtlas.beginFrame();
            LyricGlyphAtlas.setHost(saved);
        }
    }

    @Test
    @DisplayName("换代后满页优先淘汰旧字体，同帧再建页也不误触新字体防抖")
    void fullAtlasReusesCapacityWithoutOverwritingOldQuads() throws Exception {
        FakeHost host = new FakeHost();
        var saved = LyricGlyphAtlas.host();
        LyricGlyphAtlas.setHost(host);
        try {
            LyricGlyphAtlas.invalidateAll();
            LyricGlyphAtlas.beginFrame();
            var pages = pages();
            for (int i = 0; i < LyricGlyphAtlas.MAX_PAGES; i++) {
                var page = new LyricGlyphAtlas.Page(i, 256, 256);
                page.touch();
                pages.add(page);
            }
            LyricGlyphAtlas.onFontChanged();
            LyricGlyphAtlas.beginFrame();
            var probe = LyricGlyphAtlas.class.getDeclaredMethod("probeOrMakePageLocked",
                    LyricGlyphAtlas.Host.class, int.class, int.class);
            probe.setAccessible(true);
            for (int i = 0; i < 2; i++) {
                int[] at = (int[]) probe.invoke(null, host, 800, 800);
                assertEquals(LyricGlyphAtlas.MAX_PAGES - 1, at[2]);
                pages.get(at[2]).commit(at[0], at[1], 800, 800);
                assertEquals(LyricGlyphAtlas.MAX_PAGES, pages.size());
            }
            assertEquals(0, host.deleted.size());
            LyricGlyphAtlas.beginFrame();
            assertEquals(LyricGlyphAtlas.MAX_PAGES, host.deleted.size());
            assertEquals(2, pages.size());
        } finally {
            LyricGlyphAtlas.invalidateAll();
            LyricGlyphAtlas.beginFrame();
            LyricGlyphAtlas.setHost(saved);
        }
    }

    @Test
    @DisplayName("延迟提交下图集页失效不会在当前帧释放纹理")
    void retiredPagesWaitForNextFrameBoundary() throws Exception {
        FakeHost host = new FakeHost();
        LyricGlyphAtlas.setHost(host);
        try {
            LyricGlyphAtlas.invalidateAll();
            LyricGlyphAtlas.beginFrame();

            var pages = pages();
            Object handle = new Object();
            pages.add(new LyricGlyphAtlas.Page(handle, 256, 256));

            LyricGlyphAtlas.invalidateAll();
            assertEquals(0, host.deleted.size(), "当前帧仍可能有延迟几何引用旧页");

            LyricGlyphAtlas.beginFrame();
            assertEquals(1, host.deleted.size(), "下一帧边界才释放退休页");
            assertEquals(handle, host.deleted.get(0));
        } finally {
            LyricGlyphAtlas.invalidateAll();
            LyricGlyphAtlas.beginFrame();
            LyricGlyphAtlas.setHost(null);
        }
    }
}
