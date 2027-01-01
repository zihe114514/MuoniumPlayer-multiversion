package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.rendering.DownloadDynamicIsland.DynamicIslandStyle;
import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.ui.motion.SettingsMotion;
import com.muoniumplayer.core.rendering.ui.motion.Tween;
import com.muoniumplayer.core.rendering.ui.theme.SettingsPalette;
import com.muoniumplayer.core.screens.hud.HudSettingsModel.Preview;
import com.muoniumplayer.core.screens.ncm.effects.EffectsMotion;
import com.muoniumplayer.render.skija.SkijaGfx;
import com.muoniumplayer.render.skija.SkijaShapes;

import java.util.Arrays;

import static com.muoniumplayer.core.screens.ncm.SPlayerStyle.*;

/** 小尺寸示意图。图元只读取当前帧的主题与时间，无需创建歌词、纹理或音频会话。 */
final class SPlayerChoiceSamples {
    private final SPlayerSettingsFonts fonts;
    private static final double GAP = 8;
    private final Preview kind;
    private final String[] names;
    private final double width;
    private final Tween[] selected;
    private final EffectsMotion.Spring[] hovered;
    private final SPlayerSettingsMotion.Press press = new SPlayerSettingsMotion.Press();
    private int pressed = -1;
    private SettingsPalette palette;
    private float opacity;
    private double phase, energy;
    private int ink, accent;

    SPlayerChoiceSamples(SPlayerSettingsFonts fonts, Preview kind, String[] names, int active) {
        this.fonts = fonts;
        this.kind = kind;
        this.names = names;
        width = switch (kind) {
            case ANCHOR -> 77;
            case ISLAND -> 101;
            case SPECTRUM, LYRICS -> 132;
            case SONG_CARD -> 110;
        };
        selected = new Tween[names.length];
        hovered = new EffectsMotion.Spring[names.length];
        Arrays.setAll(selected, i -> new Tween(i == active ? 1 : 0, 200, SettingsMotion.CSS_EASE));
        Arrays.setAll(hovered, i -> new EffectsMotion.Spring(0, EffectsMotion.Scheme.FAST_SPATIAL));
    }

    double width() { return names.length * (width + GAP) - GAP; }
    double height() { return 67; }

    int hit(double x, double y) {
        if (x < 0 || y < 0 || y >= height() || x >= width()) return -1;
        int i = (int) (x / (width + GAP));
        return x - i * (width + GAP) < width ? i : -1;
    }

    int click(double x, double y, long now) {
        int index = hit(x, y);
        if (index >= 0) {
            press.trigger(now);
            pressed = index;
        }
        return index;
    }

    void draw(double x, double y, double u, SettingsPalette p, float alpha, long now,
              int index, int hot) {
        this.palette = p;
        opacity = alpha;
        phase = (now % 1_600_000_000L) * (Math.PI * 2 / 1_600_000_000L);
        double push = press.value(now);
        for (int i = 0; i < names.length; i++) {
            double state = selected[i].update(i == index ? 1 : 0, now);
            hovered[i].retarget(i == hot ? 1 : 0, now, .9);
            double hover = Math.max(0, hovered[i].value(now));
            double down = pressed == i ? push : 0;
            double left = x + u * i * (width + GAP);
            double top = y - u * (1.8 * hover - 1.7 * down);
            energy = Math.max(hover, down);
            int fg = mix(p.onSurfaceVariant(), p.primary(), state);
            ink = a(mix(fg, p.onSurface(), .33 + hover * .3), 1, alpha);
            accent = a(p.primary(), .65 + .35 * Math.max(state, hover), alpha);
            fill(left, top, width * u, height() * u, u * 9,
                    a(mix(p.field(), p.primary(), state * .12 + hover * .06), 1, alpha));
            stroke(left, top, width * u, height() * u, u * 9, u * (1 + state * .4),
                    a(p.primary(), .73 * state + .25 * hover, alpha));
            SkijaGfx.pushMatrix();
            try {
                SkijaGfx.translate(left + width * u * .5, top + u * 22);
                double size = u * (1 + .06 * hover - .08 * down);
                SkijaGfx.scale(size, size);
                switch (kind) {
                    case ISLAND -> island(names[i]);
                    case ANCHOR -> anchor(i);
                    case SPECTRUM -> spectrum(i == 1);
                    case LYRICS -> lyrics(i == 1);
                    case SONG_CARD -> songCard(i);
                }
            } finally {
                SkijaGfx.popMatrix();
            }
            textCentered(fonts.get(12.5 * u, false), names[i], left, top + 52 * u,
                    width * u, a(mix(fg, p.onSurface(), .28 * hover), 1, alpha));
        }
    }

    private void island(String name) {
        double wave = Math.sin(phase * 2) * energy;
        boolean compact = name.equals(DynamicIslandStyle.COMPACT.getDisplayName());
        boolean glass = name.equals(DynamicIslandStyle.LIQUID_GLASS.getDisplayName());
        boolean bounce = name.equals(DynamicIslandStyle.BOUNCE.getDisplayName());
        boolean music = name.equals(DynamicIslandStyle.MUSIC_CAPSULE.getDisplayName());
        double w = (compact ? 47 : 74) + 4 * wave;
        double h = compact ? 16 : bounce ? 23 + wave * 4 : 21;
        if (glass) {
            SkijaShapes.roundedRectGradient(-w * .5, -h * .5, w, h, h * .5,
                    a(palette.primary(), .48, opacity), a(palette.onSurface(), .12, opacity), true);
        } else {
            fill(-w * .5, -h * .5, w, h, h * .5, a(palette.surface(), .90, opacity));
        }
        stroke(-w * .5, -h * .5, w, h, h * .5, 1, a(palette.primary(), glass ? .85 : .22, opacity));
        if (music) {
            SPlayerIcons.draw(SPlayerIcons.AUDIO_LINES, -23, 0, 13, accent);
            fill(-12, -1.5, 24, 3, 1.5, ink);
            for (int j = 0; j < 4; j++) {
                double bar = 5 + 3 * Math.cos(j * 4.2 + phase * 3) * energy + j;
                fill(17 + j * 3, -bar / 2, 1.8, bar, 1, accent);
            }
        } else {
            circle(-w * .5 + h * .5, 0, h * .21, accent);
            double left = -w * .5 + h;
            double available = w - h * 1.55;
            fill(left, bounce ? -4 : -1.5, available * (.83 + .12 * wave), 3, 1.5, ink);
            if (bounce) fill(left, 2, available * .56, 2.5, 1.25, accent);
        }
    }

    private void spectrum(boolean split) {
        for (int i = 0; i < 24; i++) {
            if (split && i > 8 && i < 15) continue;
            double level = .55 + .24 * Math.sin(i * .61) + .18 * Math.sin(i * 1.55);
            double h = 4 + 21 * level + 4 * Math.sin(phase * 3 + i) * energy;
            fill(-47 + i * 4, 13 - h, 2.5, h, 1.25, i % 5 == 0 ? ink : accent);
        }
    }

    private void anchor(int index) {
        stroke(-25, -14, 50, 29, 4, 1.1, a(palette.onSurface(), .35, opacity));
        if (index == 5) {
            SPlayerIcons.draw(SPlayerIcons.SHUFFLE, 0, 1, 13 + 2 * energy, accent);
            return;
        }
        double x = index == 0 ? 0 : index == 1 || index == 3 ? -12 : 12;
        double y = index == 0 ? 0 : index <= 2 ? -7 : 7;
        fill(x - 8, y - 1, 16, 3, 1.5, accent);
        fill(x - 8, y + 3.5, 8 + 3 * energy, 1.5, .75, ink);
    }

    private void lyrics(boolean card) {
        if (card) {
            fill(-47, -14, 94, 30, 8, a(palette.primary(), .16, opacity));
            stroke(-47, -14, 94, 30, 8, .8, a(palette.primary(), .3, opacity));
        }
        for (int i = 0; i < 7; i++) {
            double beat = Math.pow(.5 + .5 * Math.cos(i * .75 - phase * 2), 5) * energy;
            double h = 6.5 + beat * 3;
            fill(-30 + i * 9, -3 - h * .5, 6.5, h, 1.6, i < 4 ? accent : ink);
        }
        fill(-19, 6, 38, 2.3, 1.1, a(palette.onSurfaceVariant(), .7, opacity));
    }

    private void songCard(int index) {
        if (index == 0) fill(-38, -13, 76, 28, 5, a(palette.surface(), .95, opacity));
        if (index == 1) SkijaShapes.roundedRectGradient(-38, -13, 76, 28, 5,
                a(palette.primary(), .44, opacity), a(palette.onSurface(), .14, opacity), true);
        if (index != 2) stroke(-38, -13, 76, 28, 5, 1, a(palette.onSurface(), .21, opacity));
        fill(-32, -8, 18, 18, 4, accent);
        circle(-23, 1, 4 + energy, a(palette.surface(), .75, opacity));
        fill(-9, -5, 37, 4, 2, ink);
        fill(-9, 4, 22, 3, 1.5, accent);
    }
}
