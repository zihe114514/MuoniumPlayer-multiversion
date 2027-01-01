package com.muoniumplayer.core.screens.hudstudio;

import com.muoniumplayer.core.rendering.ui.motion.SettingsMotion;
import com.muoniumplayer.core.rendering.ui.motion.Tween;
import com.muoniumplayer.core.settings.HudConfig;

import static com.muoniumplayer.core.screens.hudstudio.HudItem.*;

/** First-run shortcuts only change visibility. Placement and the player's audio settings stay intact. */
final class StudioPresets {
    static final double HEIGHT = 38;
    private static final String[] LABELS = {"原设置", "极简", "均衡", "沉浸"};
    private static final String[] IDS = {"preset0", "preset1", "preset2", "preset3"};
    private static final HudItem[] ITEMS = values();
    private final int initial = current();
    private final boolean spectrumEnabled = HudConfig.spectrumEnabled;
    private final boolean spectrumInHud = HudConfig.spectrumInHud;
    private final int[] masks = {initial, mask(ISLAND), mask(INFO, LYRICS, ISLAND),
            mask(INFO, ISLAND, SPECTRUM, WORLD_LYRICS)};
    private final Tween cursor = new Tween(0, 310, SettingsMotion.EASE_OUT);
    private final Tween selected = new Tween(1, 160, SettingsMotion.EASE_OUT);
    private final Tween[] hover = new Tween[LABELS.length];
    private int active;
    private Rect bar;
    private double pad;

    StudioPresets() {
        for (int i = 0; i < hover.length; i++) hover[i] = new Tween(0, SettingsMotion.HOVER_MS, SettingsMotion.EASE_OUT);
    }

    private static int mask(HudItem... items) {
        int result = 0;
        for (HudItem item : items) result |= 1 << item.ordinal();
        return result;
    }

    private static int current() {
        int result = 0;
        for (HudItem item : ITEMS) if (item.visible()) result |= 1 << item.ordinal();
        return result;
    }

    String apply(int index) {
        active = index;
        for (HudItem item : ITEMS) {
            boolean visible = (masks[index] & (1 << item.ordinal())) != 0;
            if (item == SPECTRUM) {
                // HUD visibility is independent of spectrum use in the full-screen player.
                HudConfig.spectrumInHud = index == 0 ? spectrumInHud : visible;
                HudConfig.spectrumEnabled = index == 0 ? spectrumEnabled : visible || spectrumEnabled;
            } else if (item.visible() != visible) {
                item.setVisible(visible);
            }
        }
        return LABELS[index] + "  ·  点眼睛切换显示，拖动组件调整位置";
    }

    void layout(StudioChrome.Frame frame, double height, double unit) {
        pad = 4 * unit;
        double w = Math.min(frame.bar.width, 328 * unit);
        double h = HEIGHT * unit;
        double y = frame.bar.bottom() + 8 * unit;
        if (y + h > height - pad) y = Math.max(pad, frame.bar.y - h - 8 * unit);
        bar = new Rect(frame.bar.x + (frame.bar.width - w) / 2, y, w, h);
        if (frame.barAlpha <= .01) bar = null;
    }

    boolean contains(double x, double y) {
        return bar != null && bar.contains(x, y);
    }

    private Rect cell(double index) {
        double width = (bar.width - 2 * pad) / LABELS.length;
        return new Rect(bar.x + pad + index * width, bar.y + pad, width, bar.height - 2 * pad);
    }

    String hit(double x, double y) {
        for (int i = 0; i < LABELS.length; i++) if (cell(i).contains(x, y)) return IDS[i];
        return "preset-pad";
    }

    void paint(float alpha, double x, double y, long now) {
        if (bar == null) return;
        var colors = StudioSkin.colors();
        var font = StudioSkin.font(StudioSkin.BAR_FONT, true);
        StudioDraw.shadow(bar, StudioSkin.BAR_RADIUS, alpha);
        StudioDraw.fill(bar, StudioSkin.BAR_RADIUS, StudioSkin.a(colors.surface(), .97, alpha));
        StudioDraw.stroke(bar, StudioSkin.BAR_RADIUS, 1, StudioSkin.a(colors.outlineVariant(), 1, alpha));
        double index = cursor.update(active, now);
        double emphasis = selected.update(current() == masks[active] ? 1 : 0, now);
        StudioDraw.fill(cell(index), 9, StudioSkin.a(colors.primary(), .16 * emphasis, alpha));
        StudioDraw.stroke(cell(index), 9, 1, StudioSkin.a(colors.primary(), .42 * emphasis, alpha));
        for (int i = 0; i < LABELS.length; i++) {
            Rect r = cell(i);
            double glow = hover[i].update(r.contains(x, y) ? 1 : 0, now);
            StudioDraw.fill(r, 9, StudioSkin.a(colors.onSurface(), .065 * glow, alpha));
            double lit = Math.max(0, 1 - Math.abs(index - i)) * emphasis;
            int text = StudioSkin.mix(colors.onSurface(), colors.primary(), lit);
            StudioDraw.centered(font, LABELS[i], r.x, r.y + r.height / 2, r.width, StudioSkin.a(text, 1, alpha));
        }
    }
}
