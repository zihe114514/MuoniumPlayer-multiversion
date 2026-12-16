package com.muoniumplayer.core.ncm.music.acoustics;

import java.util.Arrays;

/** 随身耳机声场。固定时差抽头交接，转动和拖拽不改变素材读速。只在合成线程写入。 */
final class PortableMix {
    private static final int MASK = 63, FADE = 480;
    private static final double STEP = 2 * Math.PI / (16 * StageMaterial.RATE);
    private final double[] sources = new double[4];
    private final Emitter[] emitters = {new Emitter(), new Emitter(), new Emitter(), new Emitter()};
    private int cursor, wet, next = -1;
    private TrackField previous;
    volatile double phase;
    volatile boolean synced;

    private static final class Emitter {
        final double[] history = new double[MASK + 1];
        int oldTap, newTap, targetTap, fade;
        double left, right, lowL, lowR, gainL, gainR, poleL, poleR, peak;
        volatile double level;

        void reset() {
            Arrays.fill(history, 0);
            left = right = lowL = lowR = peak = level = 0;
            oldTap = newTap = fade = 0;
        }

        void aim(double x, double y, double db, boolean audible) {
            double radius = Math.hypot(x, y);
            double pan = x / Math.max(.36, radius);
            double back = Math.max(0, -y / Math.max(.36, radius));
            double volume = audible ? Math.pow(10, db / 20) / (.83 + .68 * radius) : 0;
            gainL = volume * Math.sqrt(1 - .86 * pan);
            gainR = volume * Math.sqrt(1 + .86 * pan);
            // 头影、背向和距离分别压低高频；近中心收拢两耳时差。
            double hf = .97 - .38 * back - .11 * radius;
            poleL = hf / (1 + 1.7 * Math.max(0, pan));
            poleR = hf / (1 + 1.7 * Math.max(0, -pan));
            targetTap = (int) Math.round(29 * pan);
            if (fade == 0 && newTap != targetTap) {
                oldTap = newTap;
                newTap = targetTap;
                fade = FADE;
            }
        }

        void sample(double value, int head) {
            history[head] = value;
            double l = history[(head - Math.max(0, newTap)) & MASK];
            double r = history[(head + Math.min(0, newTap)) & MASK];
            if (fade > 0) {
                double mix = fade-- / (double) FADE;
                l += (history[(head - Math.max(0, oldTap)) & MASK] - l) * mix;
                r += (history[(head + Math.min(0, oldTap)) & MASK] - r) * mix;
            }
            lowL += poleL * (l - lowL);
            lowR += poleR * (r - lowR);
            left += .004 * (gainL - left);
            right += .004 * (gainR - right);
            peak = Math.max(peak * .9997, Math.abs(value) * Math.max(left, right));
        }
    }

    void reset() {
        if (next >= 0) for (Emitter e : emitters) e.reset();
        next = -1;
        wet = 0;
        previous = null;
        synced = false;
    }

    private static double ceiling(double v) {
        double peak = Math.abs(v);
        return peak <= .94 ? v : Math.copySign(1 - .06 / (1 + (peak - .94) / .06), v);
    }

    void render(double[] pcm, StemClock clock, long end, int length, StageMaterial material,
                TrackField field, boolean enabled) {
        int frames = pcm.length / 2;
        if ((!enabled && wet == 0) || !clock.aligned(pcm, 0, frames, end, length)) {
            reset();
            return;
        }
        int first = clock.source();
        if (first != next) reset();
        synced = true;
        int count = field.count();
        double angle = phase;
        if (previous != field || field.preset != TrackField.Preset.CUSTOM && field.preset != TrackField.Preset.LIVE
                && field.preset != TrackField.Preset.WIDE || emittersMoving(count)) {
            for (int i = 0; i < count; i++)
                emitters[i].aim(field.x(i, angle), field.y(i, angle), field.gain(i), field.audible(i));
            previous = field;
        }
        for (int f = 0; f < frames; f++) {
            int p = f * 2;
            if (material == null) {
                sources[0] = pcm[p] * .65;
                sources[1] = pcm[p + 1] * .65;
                clock.advance();
            } else {
                material.points(clock.source(), sources);
                double amp = clock.advance();
                for (int i = 0; i < count; i++) sources[i] *= amp;
            }
            double l = 0, r = 0;
            for (int i = 0; i < count; i++) {
                Emitter e = emitters[i];
                e.sample(sources[i], cursor);
                l += e.lowL * e.left;
                r += e.lowR * e.right;
            }
            cursor = (cursor + 1) & MASK;
            wet = enabled ? Math.min(960, wet + 1) : Math.max(0, wet - 1);
            double blend = wet / 960.0;
            pcm[p] += (ceiling(l) - pcm[p]) * blend;
            pcm[p + 1] += (ceiling(r) - pcm[p + 1]) * blend;
        }
        for (int i = 0; i < count; i++) emitters[i].level = Math.min(1, emitters[i].peak);
        next = first + frames;
        phase = (angle + frames * STEP) % (2 * Math.PI);
    }

    private boolean emittersMoving(int count) {
        for (int i = 0; i < count; i++) if (emitters[i].newTap != emitters[i].targetTap) return true;
        return false;
    }

    double meter(int i) { return emitters[i].level; }
}
