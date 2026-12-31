package com.muoniumplayer.compat.d3d12;

import com.muoniumplayer.core.cine.CineDirector;
import com.muoniumplayer.core.cine.CineShots;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.Paint;
import io.github.humbleui.skija.Shader;
import io.github.humbleui.types.Rect;

/** Physical pixels, private paint. Never use the game's thread-bound SkijaGfx state here. */
final class CompositionCine {
    private CompositionCine() {}

    static void warmUp(Canvas canvas, Paint paint) {
        canvas.drawRect(Rect.makeWH(8, 8), paint.setColor(0x80000000));
        iris(canvas, paint, 8, 8, .5f);
    }

    static void draw(Canvas canvas, Paint paint, int w, int h, CineDirector.OverlaySnapshot scene, long now) {
        var frame = scene.at(now);
        if (frame != null) {
            double t = CineShots.smootherstep(frame.progress());
            float cover = (float)(frame.covering() ? t : 1 - t);
            if (cover > 0) {
                switch (frame.effect()) {
                    case 1, 2 -> {
                        int color = frame.effect() == 2 ? 0xffffff : 0;
                        canvas.drawRect(Rect.makeWH(w, h), paint.setColor((Math.round(255 * cover) << 24) | color));
                    }
                    case 3 -> canvas.drawRect(Rect.makeWH(w * cover, h), paint.setColor(0xff000000));
                    case 4 -> canvas.drawRect(Rect.makeWH(w, h * cover), paint.setColor(0xff000000));
                    case 5 -> iris(canvas, paint, w, h, cover);
                }
            }
        }
        float bar = h * Math.min(1, scene.bars());
        if (bar > .5f) {
            paint.setColor(0xff000000);
            canvas.drawRect(Rect.makeWH(w, bar), paint);
            canvas.drawRect(Rect.makeXYWH(0, h - bar, w, bar), paint);
        }
    }

    private static void iris(Canvas canvas, Paint paint, int w, int h, float cover) {
        float radius = (float)Math.hypot(w, h) * .525f;
        try (Shader gradient = Shader.makeRadialGradient(w * .5f, h * .5f, radius,
                new int[]{0, 0, 0xff000000}, new float[]{0, (1 - cover) / 1.05f, 1})) {
            canvas.drawCircle(w * .5f, h * .5f, radius, paint.setColor(0xff000000).setShader(gradient));
        } finally {
            paint.setShader(null);
        }
    }
}
