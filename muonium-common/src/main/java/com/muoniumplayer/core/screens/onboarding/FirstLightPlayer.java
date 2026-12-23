package com.muoniumplayer.core.screens.onboarding;

import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.render.skija.SkijaClip;

import static com.muoniumplayer.core.management.FontManager.*;
import static com.muoniumplayer.core.screens.ncm.NCMScreen.ColorType.*;
import static com.muoniumplayer.core.screens.onboarding.OnboardingUi.*;

/** Read-only miniature. No player construction, request, queue mutation or playback. */
final class FirstLightPlayer {
    static final FirstLightMotion.Box ALBUM = new FirstLightMotion.Box(-107, -22, 86, 86);
    static final double SOURCE_X = 207, SOURCE_Y = -128;
    private static final String[] NAV = {"主页", "统计", "我喜欢的", "最近播放", "我的歌单"};
    private static final String[] GLYPHS = {SPlayerIcons.HOME, SPlayerIcons.CHART_PIE,
            SPlayerIcons.HEART, SPlayerIcons.HISTORY, SPlayerIcons.LIST_MUSIC};
    private static final String[] TITLES = {"日落之后", "深夜电台", "静谧森林", "晴日漫游"};

    private FirstLightPlayer() {}

    static void draw(FirstLightArt art, double alpha) {
        int base = themed(GENERIC_BACKGROUND, 1);
        int panel = themed(NAVIGATION_BACKGROUND, 1);
        int text = themed(PRIMARY_TEXT, 1);
        int muted = themed(SECONDARY_TEXT, 1);
        int accent = themed(ACCENT, 1);
        roundedRect(-272, -146, 544, 228, 14, base);
        SkijaClip.beginClip(() -> roundedRect(-272, -146, 544, 228, 14, WHITE));
        try {
            roundedRect(-272, -146, 106, 194, 0, panel);
            caption(pf20bold, "Muonium", -252, -127, text);
            for (int i = 0; i < NAV.length; i++) {
                double y = -97 + i * 26;
                if (i == 0) roundedRect(-264, y - 11, 90, 22, 6, colorWithAlpha(accent, 42));
                icon(GLYPHS[i], -251, y, 12, i == 0 ? accent : muted, alpha);
                caption(pf18, NAV[i], -239, y, i == 0 ? accent : text);
            }
            icon(SPlayerIcons.CHEVRON_LEFT, -145, -128, 13, text, alpha);
            icon(SPlayerIcons.CHEVRON_RIGHT, -128, -128, 13, muted, alpha);
            roundedRect(-109, -138, 178, 20, 10, themed(INPUT_BACKGROUND, 1));
            icon(SPlayerIcons.SEARCH, -96, -128, 11, muted, alpha);
            caption(pf16, "搜索歌曲、歌手或专辑", -85, -128, muted);
            icon(SPlayerIcons.SETTINGS, 247, -128, 14, text, alpha);
            caption(pf28bold, "今天想听点什么？", -150, -88, text);
            drawAlbums(text, alpha);
            controls(art, panel, text, muted, accent, alpha);
        } finally {
            SkijaClip.endClip();
        }
        roundedOutline(-272, -146, 544, 228, 14, 1, themed(BORDER, 1));
    }

    private static void drawAlbums(int text, double alpha) {
        for (int i = 0; i < TITLES.length; i++) caption(pf18, TITLES[i], -150 + 104 * i, 33, text);
        // The first cover travels between this grid and the island on the parent timeline.
        roundedGradient(-46, -65, 86, 86, 8, 0xff241b4b, 0xff7745ab);
        for (int i = 0; i < 4; i++) {
            double r = 32 - 5 * i;
            roundedOutline(-3 - r, -22 - r, 2 * r, 2 * r, r, 1, 0x757d80dd);
        }
        roundedRect(-14, -33, 22, 22, 11, 0xffd8baff);
        roundedRect(-6, -25, 6, 6, 3, 0xff372458);
        roundedGradient(58, -65, 86, 86, 8, 0xff144450, 0xff77ad96);
        icon(SPlayerIcons.HEADPHONES, 101, -22, 42, 0xffb1f9d8, alpha);
        roundedGradient(162, -65, 86, 86, 8, 0xffed7d68, 0xfff9c692);
        roundedRect(184, -50, 42, 42, 21, 0xffffe7af);
        for (int i = 0; i < 4; i++) roundedRect(170, -17 + i * 7, 70, 3, 1.5, 0xcdef966d);
    }

    private static void controls(FirstLightArt art, int panel, int text, int muted, int accent, double alpha) {
        roundedRect(-272, 47, 544, 35, 0, panel);
        roundedRect(-272, 47, 544, 1.5, 0, 0x22888888);
        roundedRect(-272, 47, 173, 1.5, 0, accent);
        art.draw(-260, 53, 24, 24, alpha);
        caption(pf18bold, "Afterglow", -228, 60, text);
        caption(pf14, "Muonium", -228, 71, muted);
        icon(SPlayerIcons.SKIP_BACK, -32, 65, 13, text, alpha);
        roundedRect(-11, 54, 22, 22, 11, accent);
        icon(SPlayerIcons.PLAY, 1, 65, 12, panel, alpha);
        icon(SPlayerIcons.SKIP_FORWARD, 32, 65, 13, text, alpha);
        icon(SPlayerIcons.VOLUME_2, 179, 65, 13, text, alpha);
        roundedRect(191, 64, 39, 2, 1, muted);
        roundedRect(191, 64, 25, 2, 1, accent);
        icon(SPlayerIcons.LIST_MUSIC, 247, 65, 14, text, alpha);
    }

    private static void caption(CFontRenderer font, String s, double x, double y, int color) {
        if (font != null) drawText(font, s, x, y - font.getHeight() * .5, color);
    }

    private static void icon(String name, double x, double y, double size, int color, double alpha) {
        SPlayerIcons.draw(name, x, y, size, colorWithAlpha(color, (int) (255 * alpha)));
    }
}
