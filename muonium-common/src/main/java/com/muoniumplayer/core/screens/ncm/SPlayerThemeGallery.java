package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.ui.motion.SettingsMotion;
import com.muoniumplayer.core.rendering.ui.motion.Tween;
import com.muoniumplayer.core.rendering.ui.theme.SettingsPalette;
import com.muoniumplayer.core.screens.hud.HudSettingsModel;
import com.muoniumplayer.core.screens.ncm.effects.EffectsMotion;
import com.muoniumplayer.render.skija.SkijaShapes;

import java.util.ArrayList;
import java.util.List;

import static com.muoniumplayer.core.screens.ncm.NCMScreen.ColorType.*;
import static com.muoniumplayer.core.screens.ncm.SPlayerStyle.*;

/** 直接使用设置模型允许的主题。缩略图只借预设颜色，不切换真实主题来取样。 */
final class SPlayerThemeGallery {
    private final SPlayerSettingsFonts fonts;
    private static final int COLUMNS = 6;
    private static final double TILE = 89, GAP = 9, LEAD = 30;
    private final List<Sample> samples = new ArrayList<>();
    private final Tween hintOpacity = new Tween(1, 95, SettingsMotion.EASE_OUT);
    private static final int PRESET = -1, COVER = -2, WAITING = -3;
    private int hintIndex = PRESET;

    SPlayerThemeGallery(SPlayerSettingsFonts fonts, HudSettingsModel.Entry entry) {
        this.fonts = fonts;
        for (String choice : entry.getChoices()) {
            for (var preset : NCMTheme.ThemePreset.values()) {
                if (preset.getDisplayName().equals(choice)) {
                    samples.add(new Sample(preset, choice.equals(entry.getValueText())));
                    break;
                }
            }
        }
    }

    double height() {
        return LEAD + ((samples.size() + COLUMNS - 1) / COLUMNS) * (TILE + GAP) - GAP;
    }

    private int hit(double x, double y, double width) {
        double stride = (width + GAP) / COLUMNS;
        y -= LEAD;
        if (x < 0 || x >= width || y < 0 || y >= height() - LEAD || stride <= GAP) return -1;
        int col = (int) (x / stride), row = (int) (y / (TILE + GAP));
        if (x - col * stride >= stride - GAP || y - row * (TILE + GAP) >= TILE) return -1;
        int index = row * COLUMNS + col;
        return index < samples.size() ? index : -1;
    }

    String pick(double x, double y, double width, long now) {
        int index = hit(x, y, width);
        if (index < 0) return null;
        Sample sample = samples.get(index);
        sample.press.trigger(now);
        return sample.preset.getDisplayName();
    }

    void paint(SettingsPalette palette, double x, double y, double w, double unit, float alpha,
               double mx, double my, HudSettingsModel.Entry entry, long now) {
        String current = entry.getValueText();
        double stride = (w + unit * GAP) / COLUMNS;
        int hovered = hit((mx - x) / unit, (my - y) / unit, w / unit);
        text(fonts.get(14 * unit, true), entry.getLabel(), x, y + unit * 10, w * .4,
                a(palette.onSurface(), 1, alpha));
        // 共用悬停提示的淡入淡出，封面加载完成时也从当前进度接续。
        int target = hovered;
        if (hovered < 0 && ThemeColorSource.current() == ThemeColorSource.COVER) {
            target = NCMTheme.hasCoverColors() ? COVER : WAITING;
        }
        double amount = hintOpacity.update(hintIndex == target ? 1 : 0, now);
        if (hintIndex != target && amount <= .001) {
            hintIndex = target;
            hintOpacity.update(1, now);
        }
        String hint = switch (hintIndex) {
            case PRESET -> entry.description;
            case COVER -> "预设决定明暗和玻璃效果";
            case WAITING -> "暂无封面色，先用当前主题";
            default -> samples.get(hintIndex).preset.getDisplayName();
        };
        var font = fonts.get(12.5 * unit, false);
        double hintWidth = font.getStringWidthD(hint) + unit * 2;
        double shift = (hintIndex == target ? 1 : -1) * 2 * (1 - amount);
        text(font, hint, x + w - hintWidth, y + unit * (10 + shift), hintWidth,
                a(hintIndex == PRESET || hintIndex == WAITING ? palette.onSurfaceVariant() : palette.primary(), amount, alpha));
        for (int i = 0; i < samples.size(); i++) {
            Sample sample = samples.get(i);
            sample.draw(x + i % COLUMNS * stride, y + unit * (LEAD + i / COLUMNS * (TILE + GAP)),
                    stride - GAP * unit, unit, current.equals(sample.preset.getDisplayName()), i == hovered,
                    now, palette, alpha);
        }
    }

    private final class Sample {
        final NCMTheme.ThemePreset preset;
        final Tween tint;
        final EffectsMotion.Spring hover = new EffectsMotion.Spring(0, EffectsMotion.Scheme.FAST_SPATIAL);
        final SPlayerSettingsMotion.Press press = new SPlayerSettingsMotion.Press();

        Sample(NCMTheme.ThemePreset preset, boolean active) {
            this.preset = preset;
            tint = new Tween(active ? 1 : 0, 200, SettingsMotion.CSS_EASE);
        }

        private int previewColor(NCMScreen.ColorType role, double active) {
            int base = preset.getColor(role);
            return active <= .001 ? base : mix(base, NCMTheme.getColor(role), active);
        }

        void draw(double left, double y, double width, double u, boolean selected, boolean hot,
                  long now, SettingsPalette p, float alpha) {
            hover.retarget(hot ? 1 : 0, now, .93);
            double lift = Math.max(0, hover.value(now)), down = press.value(now);
            double active = tint.update(selected ? 1 : 0, now);
            double x = left + 1.5 * down * u, w = width - 3 * down * u;
            y += u * (2.3 * down - 2.5 * lift);
            // 选中的卡片跟随播放器的实际过渡帧，其余卡片仍展示各自的基础配色。
            int base = previewColor(GENERIC_BACKGROUND, active);
            int ink = previewColor(PRIMARY_TEXT, active);
            int accent = previewColor(ACCENT, active);
            double h = TILE * u;
            fill(x, y, w, h, 10 * u, a(mix(p.field(), p.primary(), .14 * active), 1, alpha));
            double sx = x + u * 4, sy = y + u * 4, sw = w - u * 8;
            SkijaShapes.roundedRectGradient(sx, sy, sw, 57 * u, u * 7,
                    a(mix(base, accent, preset.isLiquidGlass() ? .34 : .13), 1, alpha), a(base, 1, alpha), true);
            double cx = sx + 21 * u, cy = sy + 22 * u;
            circle(cx, cy, 13 * u, a(accent, .88, alpha));
            circle(cx, cy, 10 * u, a(base, .44, alpha));
            circle(cx, cy, 6 * u, a(accent, .9, alpha));
            circle(cx, cy, 2 * u, a(base, .93, alpha));
            double time = now * .000000006;
            double phase = .85 + time;
            if (lift > .01) circle(cx + u * 8 * Math.sin(phase), cy + u * 8 * Math.cos(phase),
                    1.4 * u, a(ink, lift * .85, alpha));
            double label = sx + u * 41;
            fill(label, sy + u * 15, sw * .36, 4 * u, 2 * u, a(ink, .93, alpha));
            fill(label, sy + u * 25, sw * .24, 3 * u, 1.5 * u, a(ink, .55, alpha));
            int bars = 31;
            for (int i = 0; i < bars; i++) {
                double energy = Math.sin(i * 2.83 + preset.ordinal());
                if (lift > .001) energy += .65 * lift * Math.sin(time * 2 + i * .57);
                double size = u * (2 + 6 * Math.abs(energy));
                fill(sx + u * 8 + i * (sw - u * 16) / bars, sy + u * 44 - size / 2,
                        u * 1.8, size, u, a(i < 18 ? accent : ink, i < 18 ? .94 : .3, alpha));
            }
            stroke(x, y, w, h, u * 10, u * (1 + active * .65),
                    a(mix(p.onSurface(), p.primary(), active), .08 + .86 * active + .22 * lift, alpha));
            textCentered(fonts.get(12.5 * u, false), preset.getDisplayName(),
                    x, y + u * 74, w, a(mix(p.onSurfaceVariant(), p.onSurface(), Math.max(active, lift)), 1, alpha));
            if (active > .001) {
                double r = u * (7 + active * 1.5 + down);
                double bx = x + w - 15 * u, by = y + u * 15;
                circle(bx, by, r, a(p.primary(), active, alpha));
                SPlayerIcons.draw(SPlayerIcons.CHECK, bx, by, 1.34 * r, a(p.surface(), active, alpha));
            }
        }
    }
}
