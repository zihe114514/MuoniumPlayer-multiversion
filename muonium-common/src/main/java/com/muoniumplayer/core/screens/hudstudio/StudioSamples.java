package com.muoniumplayer.core.screens.hudstudio;

import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.ui.motion.SettingsMotion;
import com.muoniumplayer.core.rendering.ui.motion.Tween;
import com.muoniumplayer.core.settings.HudConfig;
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
        double t = now * 1e-9;
        float a = (float) (shown * info.update(INFO.visible() ? 1 : 0, now));
        if (a > .001) card(INFO.bounds(w, h, null), a, t);
        a = (float) (shown * lyrics.update(LYRICS.visible() ? 1 : 0, now));
        if (a > .001) lyric(LYRICS.bounds(w, h, null), a);
        a = (float) (shown * spectrum.update(SPECTRUM.visible() ? 1 : 0, now));
        if (a > .001) bars(SPECTRUM.bounds(w, h, null), a, t);
    }

    private static void card(Rect r, float a, double t) {
        SkijaGfx.pushMatrix();
        try {
            SkijaGfx.translate(r.x, r.y + (1 - a) * 5);
            SkijaGfx.scale(HudConfig.infoScale, HudConfig.infoScale);
            var palette = StudioSkin.colors();
            StudioDraw.fill(new Rect(0, 0, 230, 56), 12, StudioSkin.a(palette.surface(), .88, a));
            StudioDraw.fill(new Rect(5, 5, 46, 46), 8, StudioSkin.a(palette.primary(), .23, a));
            SPlayerIcons.draw(SPlayerIcons.DISC, 28, 28, 27, StudioSkin.a(palette.primary(), 1, a));
            StudioDraw.text(FontManager.pf25bold, "Afterglow", 59, 15, 161,
                    StudioSkin.a(palette.onSurface(), 1, a));
            StudioDraw.text(FontManager.pf20, "Muonium  ·  预览", 59, 32, 161,
                    StudioSkin.a(palette.onSurfaceVariant(), 1, a));
            StudioDraw.fill(new Rect(59, 46, 159, 3), 2, StudioSkin.a(palette.onSurface(), .16, a));
            StudioDraw.fill(new Rect(59, 46, 76 + 18 * Math.sin(t * .55), 3), 2, StudioSkin.a(palette.primary(), 1, a));
        } finally {
            SkijaGfx.popMatrix();
        }
    }

    private static void lyric(Rect r, float a) {
        StudioDraw.fill(r, 10, StudioSkin.a(0x15132a, .50, a));
        SkijaGfx.pushMatrix();
        try {
            SkijaGfx.translate(r.x, r.y + r.height / 2);
            double scale = Math.min(HudConfig.lyricScale, r.height / 25);
            if (scale <= 0) return;
            SkijaGfx.scale(scale, scale);
            StudioDraw.centered(FontManager.pf34bold,
                    "风把晚霞，轻轻放在湖面上", 0, 0, r.width / scale, StudioSkin.a(0xffffff, 1, a));
        } finally {
            SkijaGfx.popMatrix();
        }
    }

    private static void bars(Rect r, float a, double t) {
        double step = r.width / 64;
        int color = StudioSkin.a(StudioSkin.colors().primary(), .61, a);
        for (int i = 0; i < 64; i++) {
            double height = r.height * HudConfig.spectrumHeight * (.45 + .17 * Math.sin(i + 4 * t) + .21 * Math.sin(i * .5 - t * 2));
            StudioDraw.fill(new Rect(r.x + i * step, r.bottom() - height, step * .72, height), 2, color);
        }
    }
}
