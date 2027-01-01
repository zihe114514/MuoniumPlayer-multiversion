package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
import io.github.humbleui.skija.Bitmap;
import io.github.humbleui.skija.Surface;
import com.muoniumplayer.render.skija.SkijaNatives;
import com.muoniumplayer.testsupport.RequiresSkijaNative;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

@RequiresSkijaNative
class TrackBadgesTest {
    @BeforeAll
    static void loadFonts() {
        assertTrue(SkijaNatives.ensureLoaded());
        FontManager.loadFonts();
    }

    @Test
    void centersFollowTheInkAcrossTitleChangesAndColorCodes() {
        TrackBadges badges = new TrackBadges(false);
        var font = FontManager.pf14bold;
        for (float scale : new float[]{1.5f, 2f, 3f}) {
            for (String title : new String[]{"Moonride", "同花顺 (Live)", "City Lights", "知道 (宁姚)", "Call of Silence"}) {
                String colored = title.replace(" (", "§7 (");
                double center = badges.titleInkCenter(font, colored, font.getFontHeight());
                assertEquals(center, badges.titleInkCenter(font, title, font.getFontHeight()), .001);
                assertCentered(font, colored, center, scale);
            }
            var small = FontManager.pf10bold;
            for (String tag : new String[]{"VIP", "Hi-Res", "无损", "全景声", "E", "已换源 · 网易云"}) {
                assertCentered(small, tag, TrackBadges.inkCenter(small, tag, small.getFontHeight()), scale);
            }
        }
    }

    // 直接检查绘制像素，避免仅用同一套字体度量反算并验证自身。
    private static void assertCentered(CFontRenderer font, String text, double center, float scale) {
        int width = 256, height = 48;
        try (Surface surface = Surface.makeRasterN32Premul(width, height); Bitmap pixels = new Bitmap()) {
            var canvas = surface.getCanvas();
            canvas.clear(0);
            canvas.scale(scale, scale);
            font.drawGlyphsOn(canvas, text, 2, height * .5 / scale - center, 0xFFFFFFFF, 255, 0, null);
            assertTrue(pixels.allocN32Pixels(width, height, false));
            assertTrue(canvas.readPixels(pixels, 0, 0));
            double weight = 0, moment = 0;
            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    int alpha = pixels.getColor(x, y) >>> 24;
                    weight += alpha;
                    moment += alpha * (y + .5);
                }
            }
            assertTrue(weight > 0, text);
            assertEquals(height * .5, moment / weight, .5, text + " @ " + scale);
        }
    }

    @Test
    void statusAndTrialReserveTheirSpaceImmediatelyAndNeverOverflow() {
        TrackBadges badges = new TrackBadges(true);
        badges.add("VIP", TrackBadges.Tone.ACCENT, false);
        badges.add("试听", TrackBadges.Tone.MUTED, true);
        badges.add("Hi-Res", TrackBadges.Tone.ACCENT, false);
        badges.add("全景声", TrackBadges.Tone.ATMOS, false);
        double normal = badges.layout(300, false, "", false);
        assertEquals(7, badges.getHeight());
        double trial = badges.layout(300, true, "", false);
        assertTrue(trial > normal);
        String status = "已换源 · 网易云";
        double full = badges.layout(300, true, status, true);
        assertTrue(full > trial);
        assertEquals(full, badges.layout(full, true, status, true));
        assertTrue(badges.layout(full - .01, true, status, true) < full);
        for (int width = 0; width < 200; width++) {
            double used = badges.layout(width, true, status, true);
            assertTrue(used >= 0 && used <= width);
            assertEquals(used, badges.getWidth());
        }
        assertEquals(normal, badges.layout(300, false, "", false));
    }
}
