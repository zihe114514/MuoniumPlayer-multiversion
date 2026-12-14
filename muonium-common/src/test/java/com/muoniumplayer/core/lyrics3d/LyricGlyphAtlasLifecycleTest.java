package com.muoniumplayer.core.lyrics3d;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class LyricGlyphAtlasLifecycleTest {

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
