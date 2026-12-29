package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.rendering.ui.motion.SettingsMotion;
import com.muoniumplayer.core.rendering.ui.motion.Tween;
import com.muoniumplayer.core.rendering.ui.theme.SettingsPalette;
import com.muoniumplayer.core.screens.ncm.effects.EffectsMotion;

import static com.muoniumplayer.core.screens.ncm.SPlayerStyle.*;

/** 与正文共用同一滑块坐标。拖动时指示所在分组；手离开后仅保留细刻度。 */
final class SPlayerSettingsRail {
    private final EffectsMotion.Spring emphasis = new EffectsMotion.Spring(0, EffectsMotion.Scheme.FAST_SPATIAL);
    private final Tween show = new Tween(0, 130, SettingsMotion.EASE_OUT);
    private final Tween drag = new Tween(0, 105, SettingsMotion.EASE_OUT);
    private final EffectsMotion.Spring tagWidth = new EffectsMotion.Spring(0, EffectsMotion.Scheme.FAST_SPATIAL);
    private String previous = "", current = "";
    private long changedAt;
    private int direction, section = -1;

    void reset() {
        emphasis.snap(0);
        tagWidth.snap(0);
        show.jump(0);
        drag.jump(0);
        previous = current = "";
        section = -1;
    }

    void draw(SPlayerSettingsTabs tabs, SPlayerSettingsFonts fonts, SettingsPalette p, double u, float alpha,
              double cx, double top, double height, double thumb, double length, double offset, double maximum,
              double activity, boolean hot, boolean held, long now) {
        if (height < 22 * u || maximum <= .5 || alpha <= .003) return;
        int index = tabs.visibleSection();
        if (index < 0) return;
        emphasis.retarget(held ? 1 : hot ? .78 : .15 * activity, now, .86);
        double strength = Math.max(0, Math.min(1, emphasis.value(now)));
        double grabbed = drag.update(held ? 1 : 0, now);
        double hint = show.update(held || hot ? 1 : 0, now);
        double width = (3.1 + 3.8 * strength) * u;
        double h = height - length;
        double level = Math.min(1, (.23 + activity * .27) + strength * .68);
        fill(cx - u, top, 2 * u, height, u, a(p.onSurface(), .042 + .072 * strength, alpha));
        if (strength > .01) {
            double last = top;
            for (int i = 1; i < tabs.sections(); i++) {
                double y = top + length * .5 + h * Math.min(1, tabs.sectionOffset(i) / maximum);
                if (y - last < 7 * u || y >= top + height - u) continue;
                last = y;
                double size = (index == i ? 4 : 2.7) * u;
                fill(cx - 5 * u - size, y - u, size, 2 * u, u,
                        a(index == i ? p.primary() : p.onSurfaceVariant(), .68 * strength, alpha));
            }
        }
        int color = mix(p.onSurfaceVariant(), p.primary(), strength);
        fill(cx - width * .5, thumb, width, length, width * .5, a(color, level, alpha));
        double mid = thumb + length * .5;
        if (grabbed > .01 && length > 16 * u) {
            for (int i = -1; i <= 1; i++)
                circle(cx, mid + i * u * 3.8, u, a(p.panel(), .83 * grabbed, alpha));
        }
        if (hint < .004 || height < 46 * u) return;
        var label = fonts.get(u * 13, true);
        if (index != section) {
            direction = index > section ? 1 : -1;
            previous = current;
            current = tabs.title(index);
            section = index;
            changedAt = now;
        }
        double desired = Math.min(212 * u, label.getStringWidthD(current) + 76 * u);
        if (tagWidth.value(now) < 1) tagWidth.snap(desired);
        tagWidth.retarget(desired, now, .88);
        double w = Math.max(90 * u, tagWidth.value(now));
        double right = cx - (13 + 6 * hint) * u;
        double y = Math.max(top + 21 * u, Math.min(top + height - 21 * u, mid));
        float opacity = alpha * (float) hint;
        double dy = 17 * u;
        shadowLg(right - w, y - dy, w, dy * 2, 11 * u, opacity);
        fill(right - w, y - dy, w, dy * 2, 11 * u, a(p.field(), 1, opacity));
        stroke(right - w, y - dy, w, dy * 2, 11 * u, u, a(p.primary(), .40, opacity));
        double t = previous.isEmpty() ? 1 : SettingsMotion.enter(changedAt, now, 0, 155, SettingsMotion.EASE_OUT);
        if (t < 1) text(label, previous, right - w + 12 * u, y - 6 * direction * u * t,
                w - 66 * u, a(p.onSurface(), SPlayerSettingsMotion.labelOpacity(1 - t), opacity));
        text(label, current, right - w + 12 * u, y + 6 * direction * u * (1 - t),
                w - 66 * u, a(p.onSurface(), SPlayerSettingsMotion.labelOpacity(t), opacity));
        textCentered(fonts.get(u * 12, true), Math.round(offset / maximum * 100) + "%",
                right - 51 * u, y, 44 * u, a(p.primary(), 1, opacity));
    }
}
