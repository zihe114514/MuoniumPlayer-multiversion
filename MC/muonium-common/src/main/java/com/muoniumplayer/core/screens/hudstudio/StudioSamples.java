package com.muoniumplayer.core.screens.hudstudio;

import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.rendering.ui.motion.SettingsMotion;
import com.muoniumplayer.core.rendering.ui.motion.Tween;
import com.muoniumplayer.core.settings.HudConfig;
import com.muoniumplayer.core.settings.DesktopLyricSetting;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;
import com.muoniumplayer.render.skija.SkijaShapes;
import com.muoniumplayer.render.skija.SkijaGfx;

import static com.muoniumplayer.core.screens.hudstudio.HudItem.*;

/** Empty-player previews in the actual drag rectangles. Never starts playback. */
final class StudioSamples {
    private final Tween info = new Tween(0, 220, SettingsMotion.EASE_OUT);
    private final Tween lyrics = new Tween(0, 220, SettingsMotion.EASE_OUT);
    private final Tween spectrum = new Tween(0, 220, SettingsMotion.EASE_OUT);

    void draw(double w, double h, double shown, long now) {
        var playing = CloudMusic.playbackPresentation();
        if (playing.preparing || CloudMusic.hasLiveTrack()) return;
        double t = (now % 120_000_000_000L) * 1e-9;
        float a = (float) (shown * info.update(INFO.visible() ? 1 : 0, now));
        if (a > .001) card(INFO.bounds(w, h, null), a, t);
        a = (float) (shown * lyrics.update(LYRICS.visible() ? 1 : 0, now));
        if (a > .001) lyric(LYRICS.bounds(w, h, null), a, t);
        a = (float) (shown * spectrum.update(SPECTRUM.visible() ? 1 : 0, now));
        if (a > .001) bars(SPECTRUM.bounds(w, h, null), a, t);
    }

    private static void card(Rect r, float a, double t) {
        SkijaGfx.pushMatrix();
        try {
            SkijaGfx.translate(r.x, r.y + (1 - a) * 5);
            SkijaGfx.scale(HudConfig.infoScale, HudConfig.infoScale);
            var palette = StudioSkin.colors();
            if (HudConfig.infoCardBackdrop != 2) {
                StudioDraw.fill(new Rect(0, 0, 230, 56), 12, StudioSkin.a(palette.surface(),
                        HudConfig.infoCardBackdrop == 1 ? .64 : .94, a));
            }
            int accent = palette.primary();
            SkijaShapes.roundedRectGradient(5, 5, 46, 46, 8, StudioSkin.a(accent, .92, a),
                    StudioSkin.a(StudioSkin.mix(accent, 0x303B76, .82), 1, a), false);
            StudioDraw.circle(28, 28, 16.5, StudioSkin.a(0x101018, .76, a));
            StudioDraw.circle(28, 28, 7.5, StudioSkin.a(accent, .98, a));
            StudioDraw.circle(28, 28, 2.5, StudioSkin.a(0x16151A, .95, a));
            double angle = t * Math.PI * .5;
            StudioDraw.circle(28 + Math.cos(angle) * 12, 28 + Math.sin(angle) * 12, 1.5,
                    StudioSkin.a(0xFFFFFF, .80, a));
            StudioDraw.text(FontManager.pf25bold, "Afterglow", 59, 15, 161,
                    StudioSkin.a(palette.onSurface(), 1, a));
            StudioDraw.text(FontManager.pf20, "Muonium  ·  预览", 59, 32, 161,
                    StudioSkin.a(palette.onSurfaceVariant(), 1, a));
            StudioDraw.fill(new Rect(59, 46, 159, 3), 2, StudioSkin.a(palette.onSurface(), .16, a));
            double progress = 159 * (t % 12) / 12;
            StudioDraw.fill(new Rect(59, 46, progress, 3), 2, StudioSkin.a(palette.primary(), 1, a));
            StudioDraw.circle(59 + progress, 47.5, 2.4, StudioSkin.a(palette.primary(), 1, a));
        } finally {
            SkijaGfx.popMatrix();
        }
    }

    private static final String[] WORDS = {"风", "把", "晚", "霞", "，", "轻", "轻", "放", "在", "湖", "面", "上"};

    private static void lyric(Rect r, float a, double t) {
        var palette = StudioSkin.colors();
        boolean card = HudConfig.osdLyricStyle == 1;
        if (card) {
            StudioDraw.fill(r, 12, StudioSkin.a(palette.surface(), .82, a));
            StudioDraw.stroke(r, 12, 1, StudioSkin.a(palette.primary(), .3, a));
        }
        var font = FontManager.pf34bold;
        double step = font.getStringWidthD("风") * 1.04;
        double scale = Math.min(HudConfig.lyricScale * HudConfig.currentLineScale,
                Math.min(r.height / 29, r.width / (step * WORDS.length + 22)));
        if (scale <= 0) return;
        double width = step * WORDS.length * scale;
        double left = switch (DesktopLyricSetting.get()) {
            case LEFT -> r.x + 10 * scale;
            case RIGHT -> r.right() - width - 10 * scale;
            case CENTER -> r.x + (r.width - width) / 2;
        };
        double head = t % 6 * (WORDS.length + 2) / 6 - 1;
        int normal = card ? palette.onSurface() : 0xFFFFFF;
        int bright = card || HudConfig.osdLyricColorFollowCover ? palette.primary() : HudConfig.currentLyricColorRgb;
        for (int i = 0; i < WORDS.length; i++) {
            double beat = HudConfig.osdKaraokeEmphasisEnabled ? Math.max(0, 1 - Math.abs(head - i)) : 0;
            double lit = Math.max(0, Math.min(1, head - i + .8));
            double amount = scale * (1 + .10 * beat);
            SkijaGfx.pushMatrix();
            try {
                SkijaGfx.translate(left + (i + .5) * step * scale, r.y + r.height / 2 - beat * 2 * scale);
                SkijaGfx.scale(amount, amount);
                if (!card) StudioDraw.centered(font, WORDS[i], .8, 1.2, 0, StudioSkin.a(0, .88, a));
                StudioDraw.centered(font, WORDS[i], 0, 0, 0, StudioSkin.a(
                        SPlayerStyle.mix(normal, bright, lit), .72 + .28 * lit, a));
            } finally { SkijaGfx.popMatrix(); }
        }
    }

    private static void bars(Rect r, float a, double t) {
        boolean split = HudConfig.spectrumHudStyle == 1;
        int count = split ? 64 : HudConfig.spectrumBarCountPreset == 5
                ? Math.min(256, Math.max(48, HudConfig.spectrumCustomBarCount)) : 64 + 32 * Math.max(0, Math.min(4, HudConfig.spectrumBarCountPreset));
        double step = r.width / count;
        int color = StudioSkin.a(StudioSkin.colors().primary(), HudConfig.spectrumOpacity, a);
        for (int i = 0; i < count; i++) {
            if (split && i > count / 3 && i < count * 2 / 3) continue;
            double height = r.height * HudConfig.spectrumHeight * (.45 + .17 * Math.sin(i + 4 * t) + .21 * Math.sin(i * .5 - t * 2));
            StudioDraw.fill(new Rect(r.x + i * step, r.bottom() - height, step * .72, height), 2, color);
        }
    }
}
