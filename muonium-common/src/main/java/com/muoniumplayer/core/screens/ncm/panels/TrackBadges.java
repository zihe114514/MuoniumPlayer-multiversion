package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.rendering.ui.container.Panel;
import com.muoniumplayer.core.screens.ncm.NCMScreen;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;

/** 一行共用一次排版。标题预留宽度和实际绘制使用同一组可见标签。 */
final class TrackBadges extends Panel {
    private static final double HEIGHT = 10, GAP = 3, PAD_X = 4;
    // 中英文共用同一字号，字形边界只决定居中位置和占宽。
    private static final double TEXT_SCALE = 1.1;
    private final java.util.List<Badge> items = new java.util.ArrayList<>();
    private CFontRenderer measuredFont;
    private long revision;
    private boolean trial;
    private int count;

    enum Tone { ACCENT, MUTED, SOURCE, ATMOS }

    TrackBadges() {
        setClickable(false);
    }

    void add(String label, Tone tone, boolean trialOnly) {
        items.add(new Badge(label, tone, trialOnly));
    }

    double layout(double available, boolean trial) {
        this.trial = trial;
        CFontRenderer font = FontManager.pf12bold;
        if (font == null || items.isEmpty()) {
            count = 0;
            setBounds(0, HEIGHT);
            return 0;
        }
        if (font != measuredFont || revision != font.metricsRevision()) {
            for (int i = 0; i < items.size(); i++) items.get(i).measure(font);
            measuredFont = font;
            revision = font.metricsRevision();
        }
        count = 0;
        double used = 0;
        for (int i = 0; i < items.size(); i++) {
            Badge item = items.get(i);
            if (item.trialOnly && !trial) continue;
            if (used + GAP + item.width > available) break;
            used += GAP + item.width;
            count++;
        }
        setBounds(used, HEIGHT);
        return used;
    }

    @Override public void onRender(double mouseX, double mouseY) {
        double x = getX();
        int left = count;
        for (int i = 0; i < items.size() && left > 0; i++) {
            Badge item = items.get(i);
            if (item.trialOnly && !trial) continue;
            x += GAP;
            item.draw(measuredFont, x, getY(), getAlpha());
            x += item.width;
            left--;
        }
    }

    private static final class Badge {
        final String label;
        final Tone tone;
        final boolean trialOnly;
        double width, dx, dy;

        Badge(String label, Tone tone, boolean trialOnly) {
            this.label = label;
            this.tone = tone;
            this.trialOnly = trialOnly;
        }

        void measure(CFontRenderer font) {
            var ink = font.getGlyphBounds(label);
            double w = ink == null ? font.getStringWidthD(label) : ink.getWidth();
            double h = ink == null ? font.getFontHeight() : ink.getHeight();
            width = Math.max(18, Math.ceil(w * TEXT_SCALE + 2 * PAD_X));
            dx = width * .5 - (w * .5 + (ink == null ? 0 : ink.getLeft())) * TEXT_SCALE;
            dy = HEIGHT * .5 - (h * .5 + (ink == null ? 0 : ink.getTop())) * TEXT_SCALE;
        }

        void draw(CFontRenderer font, double x, double y, float alpha) {
            int fill = switch (tone) {
                case ACCENT -> NCMScreen.getColor(NCMScreen.ColorType.ACCENT);
                case MUTED -> NCMScreen.getColor(NCMScreen.ColorType.ELEMENT_HOVER);
                case SOURCE -> 0x3D5AFE;
                case ATMOS -> 0x7B4DFF;
            };
            int foreground = switch (tone) {
                case MUTED -> SPlayerStyle.onSurface();
                case ACCENT -> SPlayerStyle.onPrimary();
                default -> 0xFFFFFF;
            };
            SPlayerStyle.fill(x, y, width, HEIGHT, 2.5, SPlayerStyle.a(fill, .92, alpha));
            font.drawString(label, x + dx, y + dy, TEXT_SCALE, SPlayerStyle.a(foreground, 1, alpha));
        }
    }
}
