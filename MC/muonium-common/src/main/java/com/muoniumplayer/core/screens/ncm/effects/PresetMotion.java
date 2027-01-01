package com.muoniumplayer.core.screens.ncm.effects;

import com.muoniumplayer.core.viper.ViperEqualizerModel;
import io.github.humbleui.skija.Canvas;

import java.util.ArrayList;
import java.util.List;

import static com.muoniumplayer.core.screens.ncm.effects.EffectsLayout.Box;
import static com.muoniumplayer.core.screens.ncm.effects.EffectsPaint.alpha;

/** 仅保存显示数据。不同段数的方案在同一条对数频率轴上交接，不改编辑器中的增益。 */
final class PresetMotion {
    private record Exit(String name, double opacity, double offset, long start) {}
    private final List<Exit> exits = new ArrayList<>(2);
    private final EffectsMotion reveal = EffectsMotion.fade(1);
    private final double[] hz = new double[49], gains = new double[49];
    private final EffectsMotion.Spring[] points = new EffectsMotion.Spring[hz.length];
    private String shown;
    private boolean measured;
    private long selectedAt;

    PresetMotion() {
        for (int i = 0; i < hz.length; i++) {
            hz[i] = 20 * Math.pow(1000, (double) i / (hz.length - 1));
            points[i] = new EffectsMotion.Spring(0, EffectsMotion.Scheme.DEFAULT_SPATIAL);
        }
    }

    void clear() {
        exits.clear();
        shown = null;
        measured = false;
        selectedAt = 0;
        reveal.snap(1);
    }

    void select(String title, long now, double scale) {
        if (shown != null && !title.equals(shown)) {
            double opacity = reveal.value(now);
            if (exits.size() >= 2) exits.remove(0);
            if (opacity > .01) exits.add(new Exit(shown, opacity, 8 * (1 - opacity), now));
            selectedAt = now;
            reveal.snap(0);
            reveal.retarget(1, now, scale == 0 ? 95 : 285 * scale);
        }
        shown = title;
    }

    double pulse(long now, double scale) {
        if (scale == 0 || selectedAt == 0) return 0;
        double t = (now - selectedAt) / (450_000_000 * scale);
        return t > 0 && t < 1 ? Math.sin(Math.PI * t) : 0;
    }

    void title(Canvas canvas, EffectsPaint paint, Box box, int ink, long now, double scale) {
        double duration = scale == 0 ? 95 : 155 * scale;
        exits.removeIf(exit -> now - exit.start >= duration * 1_000_000);
        for (Exit exit : exits) {
            double out = EffectsMotion.smooth((now - exit.start) / (duration * 1_000_000));
            paint.text(canvas, EffectsTypography.heading(), exit.name, box.x(),
                    box.centerY() + (scale == 0 ? 0 : exit.offset - 8 * out),
                    box.width(), alpha(ink, exit.opacity * (1 - out)));
        }
        double t = reveal.value(now);
        paint.text(canvas, EffectsTypography.heading(), shown, box.x(), box.centerY() + (scale == 0 ? 0 : 8 * (1 - t)),
                box.width(), alpha(ink, t));
    }

    void sample(double[] frequencies, double[] values, long now, double scale) {
        int j = 0;
        for (int i = 0; i < hz.length; i++) {
            while (j + 1 < frequencies.length && frequencies[j + 1] <= hz[i]) j++;
            double goal = values[j];
            if (j + 1 < frequencies.length && hz[i] > frequencies[j]) {
                double u = Math.log(hz[i] / frequencies[j]) / Math.log(frequencies[j + 1] / frequencies[j]);
                goal += (values[j + 1] - goal) * u;
            }
            if (!measured || scale == 0) points[i].snap(goal);
            else points[i].retarget(goal, now, scale);
            gains[i] = points[i].value(now);
        }
        measured = true;
    }

    double gain(int index) { return gains[index]; }

    void curve(Canvas canvas, EffectsPaint paint, ViperEqualizerModel eq, Box box, int ink, long now, double scale) {
        sample(eq.frequencies(), eq.gains(), now, scale);
        paint.equalizerCurve(canvas, hz, gains, box, ink);
    }
}
