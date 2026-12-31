package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.ui.theme.SettingsPalette;
import com.muoniumplayer.core.screens.hud.HudSettingsModel.MotionSample;
import com.muoniumplayer.core.settings.HudSetting;
import com.muoniumplayer.render.skija.SkijaGfx;
import com.muoniumplayer.render.skija.SkijaShapes;

import static com.muoniumplayer.core.screens.ncm.SPlayerStyle.*;
import static com.muoniumplayer.core.settings.HudSetting.*;

/** 行内 108 × 36 的示意画布。只读传入的显示值，不持有画布、纹理、歌曲或游戏对象。 */
final class SPlayerSampleScene {
    private static final double TAU = 2 * Math.PI;
    private final SPlayerSettingsFonts fonts;
    private int accent, second, ink, base, muted;
    private float alpha;
    private double ratio, elapsed, energy, phase;
    private int option;
    private HudSetting setting;

    SPlayerSampleScene(SPlayerSettingsFonts fonts) { this.fonts = fonts; }

    void frame(SettingsPalette palette, float alpha, double ratio, int option,
               double elapsed, double energy, HudSetting setting) {
        this.alpha = alpha;
        accent = palette.primary();
        second = mix(accent, palette.light() ? 0x16699A : 0x78E6DB, .77);
        ink = palette.onSurface();
        base = palette.surface();
        muted = palette.onSurfaceVariant();
        this.ratio = ratio;
        this.option = option;
        this.elapsed = elapsed;
        this.energy = energy;
        this.setting = setting;
    }

    double duration(MotionSample type, HudSetting control, int choice) {
        return switch (type) {
            case EXPAND -> {
                if (control == DYNAMIC_ISLAND_ENTRANCE_DURATION) yield 900 + control.getValue();
                if (control == DYNAMIC_ISLAND_EXPAND_SPEED || control == DYNAMIC_ISLAND_COLLAPSE_SPEED)
                    yield 1000 + 520 / control.getValue();
                yield control != null ? 1650 : choice == 0 ? 2200 : choice == 2 ? 980 : 1550;
            }
            case SPINNER -> 1750;
            case CINEMA, FULLSCREEN, WORDS, WORLD, WATER, RAIN, AURORA -> 2200;
            case DUCK, MIX, CUE, SPECTRUM, TRANSITION -> 1900;
            default -> 1640;
        };
    }

    void draw(MotionSample type) {
        phase = Math.min(1, elapsed / duration(type, setting, option));
        switch (type) {
            case WINDOW -> window();
            case FEED -> feed();
            case MIX, CUE, DUCK, TRANSITION -> audio(type);
            case LYRICS, WORDS, WORLD, FULLSCREEN -> lyrics(type);
            case BACKGROUND, AURORA, CINEMA, BARS -> backdrop(type);
            case ISLAND, EXPAND, SPINNER -> island(type);
            case COVER, COLOR, TAGS -> cover(type);
            case SPECTRUM -> spectrum();
            case GLASS -> glass();
            case SQUASH, SPIN, HEAD -> beat(type);
            case ROOM, WATER, ECHO, RAIN -> acoustics(type);
            case PLAYER, PAGE -> throw new IllegalStateException("Player samples use their own transition clock");
        }
    }

    private int tint(int color, double opacity) { return a(color, opacity, alpha); }
    private double wave(double cycles) { return energy * Math.sin(phase * TAU * cycles); }
    private static double clamp(double n) { return Math.min(1, Math.max(0, n)); }
    private static double ease(double n) {
        double t = clamp(n);
        return t * t * (3 - 2 * t);
    }
    private double pulse(double at, double duration) {
        return energy * ease(1 - Math.abs(phase - at) / duration);
    }
    private double level(HudSetting control, double fallback) { return setting == control ? ratio : fallback; }

    private void pill(double x, double y, double w, double h, int color) {
        if (w > .02 && h > .02) fill(x, y - h * .5, w, h, h * .5, color);
    }

    private void tile(double x, double y, double size, int color, double movement, double opacity) {
        SkijaShapes.roundedRectGradient(x, y, size, size, size * .21,
                tint(color, opacity), tint(mix(color, base, .6), opacity), false);
        circle(x + size * (.38 + .15 * movement), y + size * .34, size * .13, tint(0xFFFFFF, .9 * opacity));
        pill(x + size * .18, y + size * .71, size * (.5 + .13 * movement), size * .10, tint(0xFFFFFF, .64 * opacity));
    }

    void player(double x, double y, double w, double h, double r, double content, double slide, boolean page) {
        fill(x, y, w, h, r, tint(accent, .16));
        stroke(x, y, w, h, r, 1.2, tint(accent, .55));
        if (content <= .01) return;
        if (!page) {
            tile(-25, -9, 18, accent, 0, content);
            pill(-2, -5, 24, 2.6, tint(ink, .90 * content));
            pill(-2, .3, 14, 2, tint(muted, .80 * content));
            pill(-2, 6, 25, 1.6, tint(muted, .5 * content));
            pill(-2, 6, 10, 1.6, tint(accent, content));
        } else {
            for (int i = 0; i < 3; i++) pill(-25, -6 + 6 * i, 8, 2.4, tint(i == 0 ? accent : muted, .9));
            double dx = slide * .53;
            for (int i = 0; i < 3; i++) {
                fill(-12 + dx, -9 + i * 6.5, 4.5, 4.5, 1.3, tint(i == 1 ? second : accent, content));
                pill(-4 + dx, -6.75 + i * 6.5, 24 - 4 * i, 2, tint(ink, content * (.9 - i * .19)));
            }
        }
    }

    private void window() {
        double shrink = .5 - .5 * Math.cos(phase * TAU);
        double width = 74 - 23 * shrink;
        double scale = 1 - .30 * shrink * ratio;
        stroke(-width * .5, -16, width, 32, 5, 1.3, tint(muted, .68));
        SkijaGfx.pushMatrix();
        try {
            SkijaGfx.scale(scale, scale);
            tile(-21, -8, 16, accent, shrink, 1);
            pill(-1, -3.5, 21, 2.6, tint(ink, .86));
            pill(-1, 2, 13, 2, tint(accent, .84));
            pill(-1, 6.5, 17, 1.5, tint(muted, .62));
        } finally { SkijaGfx.popMatrix(); }
        for (int sign = -1; sign <= 1; sign += 2) {
            double x = (width * .5 + 4) * sign;
            pill(x - 1.3, 0, 2.6, 9 + 3 * shrink, tint(accent, .88));
        }
    }

    private void feed() {
        SPlayerIcons.draw(SPlayerIcons.MONITOR, -36, 0, 22, tint(muted, .43 + .57 * ratio));
        for (int i = 0; i < 4; i++) {
            double beat = pulse(.2 + i * .18, .19) * ratio;
            circle(-19 + i * 7, 0, 1.45 + beat, tint(accent, .28 + .33 * ratio + .38 * beat));
        }
        fill(11, -13, 37, 26, 6, tint(accent, .16));
        tile(15, -6.5, 13, accent, wave(1), 1);
        for (int i = 0; i < 3; i++) {
            double h = 7 + (i == 1 ? 5 : 0) + wave(i + 2) * 3.2;
            pill(32 + i * 4, 0, 2.4, h, tint(ink, .9));
        }
    }

    private void audio(MotionSample type) {
        double playhead = .44 * (1 - energy) + phase * energy;
        if (type == MotionSample.TRANSITION && option == 0) {
            double t = pulse(.52, .5);
            for (int i = 0; i < 2; i++) {
                double x = (i == 0 ? -1 : 1) * (19 - 7 * t);
                int rgb = i == 0 ? accent : second;
                stroke(x - 13, -13, 26, 26, 13, 2.4, tint(rgb, 1));
                circle(x, 0, 3.3, tint(rgb, .88));
                double a = i * Math.PI + phase * TAU;
                circle(x + Math.sin(a) * 11.5, Math.cos(a) * 11.5, 2.3, tint(ink, .9));
            }
            return;
        }
        if (type == MotionSample.CUE) {
            pill(-46, 0, 92, 4, tint(muted, .33));
            pill(-46, 0, playhead * 92, 4, tint(accent, 1));
            pill(-13, 0, 30, 16, tint(accent, .18 * ratio));
            for (int i = 0; i < 2; i++) pill(-14 + i * 30, 0, 2, 19, tint(second, ratio));
            circle(-46 + playhead * 92, 0, 4, tint(ink, 1));
            return;
        }
        if (type == MotionSample.TRANSITION) {
            for (int side = 0; side < 2; side++) {
                double y = 0;
                for (int i = 0; i <= 28; i++) {
                    double x = i * 3.2 - 44.8;
                    double next = Math.sin(i * .26 + side * 2.9 + phase * TAU) * (4 + 8 * Math.sin(Math.PI * i / 28));
                    if (i > 0) line(x - 3.2, y, x, next, 1.9, tint(side == 0 ? accent : second, .96));
                    y = next;
                }
            }
            return;
        }
        double overlap = type == MotionSample.MIX ? ratio * .25 : .12;
        for (int i = 0; i < 32; i++) {
            double t = i / 31.0;
            double x = i * 3 - 47.5;
            double left = ease((.5 + overlap - t) / (.03 + 2 * overlap));
            double h = 11 + Math.sin(i * .86) * 4 + Math.cos(i * 1.64) * 3;
            if (type == MotionSample.DUCK) {
                double gain = switch (option) { case 1 -> .1; case 2 -> .25; case 3 -> .5; default -> 0; };
                double volume = 1 - (1 - gain) * ease((t - .19) * 6) * ease((.87 - t) * 6);
                pill(x, 0, 2, 2 + h * 1.45 * volume, tint(volume < .7 ? second : accent, t < playhead ? 1 : .55));
            } else {
                pill(x, -7, 2, h * left, tint(accent, t < playhead ? 1 : .60));
                pill(x, 7, 2, h * (1 - left), tint(second, t < playhead ? 1 : .60));
            }
        }
        pill(-47 + playhead * 94, 0, 1.5, 31, tint(ink, .91));
    }

    private static final String[] SYLLABLES = {"星", "光", "落", "在", "窗", "前"};

    private void lyrics(MotionSample type) {
        if (type == MotionSample.LYRICS) {
            lyricLayout();
            return;
        }
        boolean world = type == MotionSample.WORLD;
        int style = type == MotionSample.FULLSCREEN ? option : -1;
        double distance = setting == WORLD_LYRICS_DISTANCE_MIN || setting == WORLD_LYRICS_DISTANCE_MAX
                || setting == WORLD_LYRICS_DISTANCE ? ratio : .26;
        double size = world ? (1.10 - .44 * distance) * (.70 + .48 * level(WORLD_LYRICS_SCALE, .56))
                : .72 + .48 * level(LYRIC_FONT_SCALE, .58);
        double light = setting == CURRENT_GLOW || setting == FULLSCREEN_GLOW || setting == NORMAL_GLOW
                || setting == WORLD_LYRICS_GLOW_STRENGTH ? ratio : .42;
        double spread = level(LYRIC_GLOW_SPREAD, level(WORLD_LYRICS_GLOW_SPREAD, .47));
        double pop = setting == CURRENT_WORD_SCALE || setting == OSD_PULSE ? ratio : .5;
        double position = 2.7 + (phase * 7 - 3) * energy;
        if (setting == OSD_SMOOTHNESS) position = Math.rint(position) * (1 - ratio) + position * ratio;
        if (setting == OSD_TRANSITION) position = 2.7 + (position - 2.7) * (1.6 - ratio);
        if (world && setting == null && option == 0 || type == MotionSample.WORDS && setting == null && ratio < .5)
            position = 6.5;
        if (style == 0 || style == 2 || style == 9) {
            double start = style == 9 ? -44 : -25;
            pill(start, -13, 39, 2.4, tint(muted, .66));
            pill(start, 13, 53, 2.4, tint(muted, .55));
        }
        if (style == 5) {
            fill(-47, -16, 57, 15, 7, tint(accent, .23));
            fill(-10, 1, 57, 15, 7, tint(second, .24));
        }
        if (style == 7) {
            for (int i = 0; i < 3; i++) {
                double x = -35 + i * 7 + wave(1) * (3 - i);
                stroke(x, -14 + i * 4, 64, 21, 5, 1, tint(muted, .75 - .18 * i));
            }
        }
        for (int i = 0; i < SYLLABLES.length; i++) {
            double dx = i - 2.5;
            double beat = Math.max(0, 1 - Math.abs(position - i));
            double x = dx * 14 * size, y = 0, turn = 0;
            double scale = size * (1 + pop * .40 * beat);
            if (world) {
                y = dx * dx * level(WORLD_LYRICS_SPREAD, 0) * .95;
                if (setting == null) {
                    if (option == 2) y += (i % 2 == 0 ? 1 : -1) * (3 + wave(1));
                    if (option == 3) {
                        double fly = 1 - ease((phase * 9 - i) / 2.2);
                        y -= fly * 10 * energy;
                        for (int j = 0; j < 3; j++)
                            circle(x - j * 2, y + 7 + j * 1.8, 1.3 - j * .4, tint(second, .66 * beat));
                    }
                    if (option == 4) {
                        scale *= .8 + .40 * beat;
                        turn = 12 * wave(1) * (i % 2 == 0 ? 1 : -1);
                        y += (i - 2) * 1.3;
                    }
                    if (option == 5) {
                        double bloom = ease(position - i + 1);
                        for (int j = 0; j < 5; j++) {
                            double a = j * TAU / 5 + wave(1);
                            circle(x + Math.sin(a) * 2.1, 10 + Math.cos(a) * 2.1, 1.35, tint(accent, bloom));
                        }
                    }
                }
            }
            switch (style) {
                case 1 -> { y = (i % 2 == 0 ? -1 : 1) * (5 + wave(1)); turn = dx * 5; }
                case 2 -> { x = dx * 11 + wave(1) * 4; scale *= .8; }
                case 3, 10 -> { y = Math.sin(phase * TAU + i) * (style == 3 ? 4 : 2); turn = y * 2; }
                case 4 -> y = (i / 2 - 1) * 7;
                case 5 -> { y = i < 3 ? -8 : 8; x = dx * 13; scale = .86; }
                case 6 -> { x = (i / 2 - 1) * 17; y = i % 2 == 0 ? -8 : 8; turn = -9; }
                case 7 -> { x *= .73; y = 4; scale *= .73; }
                case 8 -> { y = dx * dx * 1.7 - 5; turn = dx * 12; }
                case 9 -> { x -= 7; scale *= .95; }
                default -> {}
            }
            if (beat > .01 && light > .01) {
                for (int band = 1; band <= 3; band++) {
                    circle(x, y, 4 + band * (1 + spread * 1.2), tint(accent, .25 * beat * light));
                }
            }
            int color = i <= position ? accent : muted;
            SkijaGfx.pushMatrix();
            try {
                SkijaGfx.translate(x, y - 1.6 * beat);
                if (turn != 0) SkijaGfx.rotateZ((float) turn);
                SkijaGfx.scale(scale, scale);
                textCentered(fonts.get(12.5, true), SYLLABLES[i], 0, 0, 0, tint(color, 1));
            } finally { SkijaGfx.popMatrix(); }
        }
    }

    private void lyricLayout() {
        double w = 53 + 43 * level(OSD_WIDTH, .70);
        double h = 18 + 16 * level(OSD_HEIGHT, .95);
        double interval = 5.1 + level(NORMAL_SPACING, .6) * 5.4;
        double speed = .06 + .34 * level(SCROLL_SMOOTHNESS, .56);
        double slide = energy * (ease((phase - .48) / speed) - ease((phase - .84) / .16));
        int count = setting == BLOSSOM_LINES ? 1 + (int) Math.round(4 * ratio) : 3;
        stroke(-w / 2, -h / 2, w, h, 5, 1, tint(muted, .35));
        for (int i = 0; i < count; i++) {
            double offset = i - (count - 1) * .5;
            double y = (offset - slide) * Math.min(interval, (h - 6) / Math.max(1, count - 1));
            double fade = clamp((h / 2 - Math.abs(y)) / (2.7 + 8 * level(EDGE_FADE, .05)));
            double active = clamp(1 - Math.abs(offset - slide));
            double width = (i % 2 == 0 ? .51 : .65) * w *
                    (active > .5 ? .77 + .40 * level(CURRENT_LINE_SCALE, .61) : .7 + .40 * level(NORMAL_SCALE, .72));
            double dx = (i % 2 == 0 ? 1 : -1) * w * .18 * level(OSD_DUET_SPREAD, 0);
            double dim = setting == SECONDARY_OPACITY ? ratio : level(NORMAL_OPACITY, .55);
            pill(dx - width / 2, y, width, 2.5 + active * 1.4,
                    tint(mix(muted, accent, active), fade * (.1 + .9 * Math.max(active, dim))));
        }
    }

    private void backdrop(MotionSample type) {
        boolean aurora = type == MotionSample.AURORA;
        boolean scene = type == MotionSample.CINEMA || type == MotionSample.BARS;
        double t = ease((phase - .3) / .38);
        int mode = scene ? 0 : option;
        int start = mix(base, accent, mode == 1 ? .28 : .64);
        int end = mix(base, second, mode == 5 ? .16 : .68);
        SkijaShapes.roundedRectGradient(-45, -15, 90, 30, 6, tint(start, .86), tint(end, .86), true);
        if (scene) {
            double wipe = type == MotionSample.BARS ? 0 : t;
            if (option == 0) wipe = wipe > .5 ? 1 : 0;
            double w = option == 4 ? 90 : 90 * wipe, h = option == 4 ? 30 * wipe : 30;
            if (option == 5) {
                double size = 28 * wipe;
                circle(0, 0, size * .5, tint(second, .88));
            } else if (w > 1 && h > 1) {
                fill(-45, -15, w, h, Math.min(6, Math.min(w, h) * .5), tint(second, .70));
            }
            circle(-20 + 36 * wipe, -4, 4, tint(0xFFFFFF, .87));
            for (int i = 0; i < 18; i++) {
                double hh = 4 + 3 * Math.cos((i + wipe * 7) * .77) + 8 * Math.sin(i * .19);
                fill(-42 + i * 4.6, 13 - hh, 4.9, hh, 1, tint(base, .66));
            }
            if (type == MotionSample.BARS) {
                double bars = ratio * (3.5 + 2.5 * energy * Math.sin(phase * Math.PI));
                fill(-45, -15, 90, bars, 2, tint(0, .96));
                fill(-45, 15 - bars, 90, bars, 2, tint(0, .96));
            } else if (option == 1 || option == 2) {
                fill(-45, -15, 90, 30, 6, tint(option == 1 ? 0 : 0xFFFFFF, .82 * pulse(.49, .26)));
            }
            return;
        }
        if (aurora) {
            for (int i = 0; i < 29; i++) {
                double a = i * .29 + TAU * phase;
                double y = Math.cos(a) * 4;
                pill(-39 + i * 2.8, y - 3, 3.8, 11 + Math.sin(a) * 5, tint(second, ratio * .58));
            }
        } else if (mode == 3) {
            for (int i = 0; i < 20; i++)
                circle(-38 + i * 4, -9 + (i % 3) * 8, 1 + Math.sin(i + phase * TAU) * .65, tint(ink, .45));
        } else if (mode == 2) {
            stroke(-32 + wave(1) * 5, -9, 18, 18, 4, 1.4, tint(ink, .44));
            stroke(18, -10 + wave(1) * 2, 15, 15, 8, 1.3, tint(second, .86));
        } else if (mode == 5) {
            tile(-39, -10, 20, accent, wave(1), 1);
        } else {
            circle(-17 + 16 * wave(1), 0, 13, tint(accent, mode == 1 ? .19 : .58));
            circle(21 - 11 * wave(2), 1, 11, tint(second, mode == 4 ? .44 : .30));
        }
        pill(0 - (mode == 5 ? 9 : 17), -1, 34, 3, tint(0xFFFFFF, .92));
        pill(0 - (mode == 5 ? 9 : 11), 5, 22, 1.7, tint(0xFFFFFF, .60));
    }

    private void island(MotionSample type) {
        boolean detailed = type == MotionSample.EXPAND;
        double in = ease(phase / .32), out = ease((phase - .68) / .32);
        if (setting == DYNAMIC_ISLAND_EXPAND_SPEED || setting == DYNAMIC_ISLAND_ENTRANCE_DURATION)
            in = ease(elapsed / (duration(type, setting, option) - 900));
        if (setting == DYNAMIC_ISLAND_COLLAPSE_SPEED) out = ease((elapsed - 930) / (duration(type, setting, option) - 930));
        double bounce = level(DYNAMIC_ISLAND_OVERSHOOT, .25) * pulse(.34, .17);
        double expanded = detailed ? (1 - energy) * .6 + (in - out) * energy + .18 * bounce : 0;
        double scale = .66 + .48 * level(DYNAMIC_ISLAND_SCALE, level(ISLAND_MINI_CARD_SCALE, .74));
        double w = (48 + 25 * level(DYNAMIC_ISLAND_MAX_WIDTH,
                level(ISLAND_MUSIC_CAPSULE_MAX_WIDTH, .53)) + 25 * expanded) * scale;
        double h = (17 + 11 * expanded) * scale;
        double y = 13 * (level(DYNAMIC_ISLAND_Y, .5) - .5);
        double left = -w * .5;
        double content = setting == DYNAMIC_ISLAND_CONTENT_SPEED ? (1 + ratio * 5) : 2;
        double swap = .5 - .5 * Math.cos(phase * TAU * content);
        fill(left, y - h / 2, w, h, h / 2, tint(base, 1));
        stroke(left, y - h / 2, w, h, h / 2, 1.2, tint(accent, .52 + .34 * expanded));
        double music = left + h / 2;
        if (type == MotionSample.SPINNER) {
            for (int i = 0; i < 9; i++) {
                double angle = i * TAU / 9 + TAU * elapsed * (.0003 + ratio * .0027);
                circle(music + Math.cos(angle) * 4.5, y + Math.sin(angle) * 4.5, 1.25, tint(accent, .12 + .11 * i));
            }
        } else {
            double size = h * .62;
            tile(music - size * .5, y - size * .5, size, accent, wave(1), 1);
        }
        double m = left + h + 1;
        pill(m, y - 2.1 - expanded, (w - h - 13) * (.74 - .16 * swap), 2 + 2 * level(DYNAMIC_ISLAND_TEXT_SCALE, .46), tint(ink, .95));
        pill(m, y + 3, (w - h - 13) * (.4 + .38 * phase), 1 + 2.5 * level(DYNAMIC_ISLAND_PROGRESS_HEIGHT, .3), tint(accent, .85));
    }

    private void cover(MotionSample type) {
        boolean follows = type == MotionSample.COLOR && option > 0;
        double progress = (.5 - .5 * Math.cos(TAU * phase)) * energy;
        if (type == MotionSample.COVER) progress *= ratio;
        int artColor = mix(accent, second, progress);
        tile(-45, -13, 26, artColor, progress, 1);
        if (type == MotionSample.TAGS) {
            String tag = option == 1 ? "Hi-Res" : "高解析";
            fill(-10, -9, 50, 18, 6, tint(accent, .14));
            textCentered(fonts.get(12, true), tag, -10, wave(1), 50, tint(accent, 1));
            return;
        }
        int highlight = follows ? artColor : accent;
        pill(-12, -6, 37, 3.1, tint(ink, .9));
        pill(-12, 0, 22, 2.3, tint(muted, .84));
        pill(-12, 7, 53, 2.6, tint(muted, .33));
        pill(-12, 7, 22 + 21 * progress, 2.6, tint(highlight, 1));
        if (type == MotionSample.COLOR)
            circle(37, -4, 4 + 1.4 * progress, tint(highlight, .93));
    }

    private void spectrum() {
        double strength = .44 + level(SPECTRUM_HEIGHT, .54) * .66;
        double density = setting == null || setting == SPECTRUM_BAR_COUNT_CUSTOM ? ratio : .51;
        int bars = 12 + (int) Math.round(25 * density);
        double step = 98.0 / bars;
        for (int i = 0; i < bars; i++) {
            double angle = i * .77;
            double height = 4 + strength * (13 + 6 * Math.sin(angle + phase * TAU)
                    + 4.5 * Math.cos(angle * 1.71 + phase * TAU * 3));
            fill(i * step - 49, 14 - height, step * .68, height, step * .34,
                    tint(mix(accent, second, i / (double) bars), .16 + .84 * level(SPECTRUM_OPACITY, .93)));
        }
    }

    private void glass() {
        double blur = setting == GLASS_TINT || setting == GLASS_EDGE_GLOW
                || setting == BLOSSOM_OPACITY || setting == BLOSSOM_BORDER ? .5 : ratio;
        double tint = level(GLASS_TINT, level(BLOSSOM_OPACITY, .35));
        double rim = level(GLASS_EDGE_GLOW, level(BLOSSOM_BORDER, .55));
        for (int i = 0; i < 3; i++) {
            double x = -28 + i * 26 + 9 * wave(1);
            int rgb = i == 1 ? second : accent;
            for (int j = 4; j >= 0; j--)
                circle(x, i == 1 ? -3 : 3, 7 + j * 2 * blur, tint(rgb, j == 0 ? .83 - .71 * blur : .13));
        }
        fill(-41, -14, 82, 28, 9, tint(base, .08 + .89 * tint));
        stroke(-41, -14, 82, 28, 9, 1.5, tint(ink, .17 + rim * .78));
        pill(-14, -3, 28, 3, tint(ink, .88));
        pill(-8, 4, 16, 1.8, tint(ink, .68));
    }

    /** 以抽象音柱示意节拍和方向，不创建实体或移动镜头。 */
    private void beat(MotionSample type) {
        double kick = pulse(.23, .18) + pulse(.72, .18);
        boolean bounce = type == MotionSample.SQUASH;
        double tilt = type == MotionSample.HEAD && option == 0 ? wave(2) * .4 : 0;
        double turns = setting == SPIN_STEP ? (.083 + .917 * ratio) * (ease(phase * 3) + ease((phase - .5) * 3))
                : setting == SPIN_BASE_SPEED ? ratio * elapsed / 1000 : phase;
        double angle = turns * TAU;
        for (int i = -1; i <= 1; i++) {
            double x = i * 28;
            double strength = bounce ? kick * (i == 0 ? 1 : .52) : 0;
            double w = 15 * (1 + strength * level(TRANSPARENT_WIDTH, .4) * .75);
            double h = 23 * (1 - strength * level(TRANSPARENT_COMPRESSION, .52) * .8);
            double center = 12 - h * .5;
            int rgb = i == 0 ? accent : muted;
            fill(x - w / 2, 12 - h, w, h, 4, tint(rgb, i == 0 ? .80 : .36));
            SkijaGfx.pushMatrix();
            try {
                SkijaGfx.translate(x, center);
                SkijaGfx.rotateZ((float) (tilt * 55));
                double shift = bounce || tilt != 0 ? 0 : 5 * Math.sin(angle);
                double face = bounce || tilt != 0 ? 1 : clamp(.45 + Math.cos(angle));
                double nod = type == MotionSample.HEAD && option == 1 ? kick * 4 : 0;
                for (int j = -1; j <= 1; j += 2) circle(shift + j * 2.35, nod - h * .09, 1.18, tint(base, face));
            } finally { SkijaGfx.popMatrix(); }
            pill(x - 7, 15, 14, 1.3, tint(rgb, .36));
        }
    }

    private void acoustics(MotionSample type) {
        double t = phase * energy;
        double strength = type == MotionSample.ROOM ? .25 + .75 * ratio : ratio;
        if (type == MotionSample.RAIN) {
            for (int i = 0; i < 10; i++) {
                double y = (i * .372 + t * 3) % 1 * 22 - 15;
                line(i * 9.7 - 42, y, i * 9.7 - 44, y + 4, 1.25, tint(second, strength * .8));
            }
        } else if (type == MotionSample.WATER) {
            for (int j = 0; j < 3; j++) {
                for (int i = 0; i < 25; i++) {
                    double a = i * .57 + j * .8 + TAU * t;
                    double y = j * 4 + 2.5;
                    line(i * 4 - 50, y + 2 * Math.sin(a), i * 4 - 46, y + 2 * Math.sin(a + .57),
                            1.5, tint(second, strength * (.86 - j * .21)));
                }
            }
        } else {
            for (int j = -1; j <= 1; j += 2) {
                for (int i = 0; i < 4; i++) {
                    double d = ((i + 4 * t) % 4) * .25;
                    pill(j * (14 + 30 * d) - 1.3, 0, 2.6, (10 + d * 17) * strength,
                            tint(second, strength * (1 - d)));
                }
                if (type == MotionSample.ECHO) pill(47 * j - 1.3, 0, 2.6, 28, tint(muted, .70));
            }
        }
        circle(0, 0, 12, tint(base, .92));
        SPlayerIcons.draw(SPlayerIcons.HEADPHONES, 0, 0, 16 + 2 * wave(2), tint(accent, 1));
    }
}
