package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.ncm.music.Quality;

import static com.muoniumplayer.core.screens.ncm.SPlayerStyle.*;

/** 只负责音质菜单的排版和过渡。音源可用性与选择仍由底栏判断。 */
final class QualityMenuStyle {
    private static final Tier[] TIERS = new Tier[Quality.values().length];

    record Tier(String name, String code) {}

    static {
        for (Quality q : Quality.values()) {
            String label = ControlsBar.menuQualityLabel(q);
            int split = label.indexOf(" (");
            TIERS[q.ordinal()] = split < 0 ? new Tier(label, q.displayNameEn())
                    : new Tier(label.substring(0, split), label.substring(split + 2, label.length() - 1));
        }
    }

    private QualityMenuStyle() {}

    static Tier tier(Quality quality) {
        return TIERS[quality.ordinal()];
    }

    static double rowHeight(double room, double header, double padding, double preferred, int rows) {
        return Math.min(preferred, Math.max(px(22), (room - header - padding * 2) / rows));
    }

    static float pageAmount(double progress) {
        return PlaybackBarMotion.smooth(Math.abs(2 * progress - 1), 0, 1);
    }

    static void mark(double x, double cy, double progress, float alpha) {
        double side = px(32);
        fill(x, cy - side * .5, side, side, RADIUS_LG, a(primary(), .12, alpha));
        for (int i = 0; i < 5; i++) {
            double wave = Math.sin(Math.PI * PlaybackBarMotion.smooth(progress, .06 * i, .68 + .06 * i));
            double h = px((i == 2 ? 17 : i == 1 ? 10 : i == 3 ? 13 : 6) + wave * 4);
            fill(x + side * .5 + px((i - 2) * 3.8 - 1), cy - h * .5, px(2), h, px(1), a(primary(), 1, alpha));
        }
    }

    static void row(Quality option, double left, double right, double cy, int ink, float alpha,
                    boolean selected, boolean unavailable, double emphasis) {
        Tier tier = tier(option);
        String code = unavailable ? "不可用" : tier.code();
        var font = textXs(true);
        double width = Math.max(px(36), font.getStringWidthD(code) + px(14));
        double h = px(21);
        int tint = selected && !unavailable ? primary() : mix(onSurfaceVariant(), primary(), emphasis);
        double budget = right - left - width - px(10);
        text(textSm(selected), tier.name(), left, cy, Math.max(1, budget), a(ink, unavailable ? .48 : 1, alpha));
        fill(right - width, cy - h * .5, width, h, px(6),
                a(tint, selected && !unavailable ? .15 : .055 + .045 * emphasis, alpha));
        textCentered(font, code, right - width, cy, width, a(tint, unavailable ? .67 : .95, alpha));
    }
}
