package com.muoniumplayer.core.screens.ncm.effects;

import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.Path;
import io.github.humbleui.skija.PathBuilder;

import static com.muoniumplayer.core.screens.ncm.effects.EffectsLayout.Box;
import static com.muoniumplayer.core.screens.ncm.effects.EffectsPaint.Icon;

/** 20 单位的工作台图标。圆点是声源或控制点，短线表示传播与电平。只在本次 draw 内借用画布。 */
final class EffectsIcons {
    private final EffectsPaint paint;
    private final Canvas canvas;
    private final int ink, accent;
    private final double t;

    EffectsIcons(EffectsPaint paint, Canvas canvas, int ink, int accent, double motion) {
        this.paint = paint;
        this.canvas = canvas;
        this.ink = ink;
        this.accent = accent;
        t = Math.min(1, Math.max(0, motion));
    }

    static Icon group(String key) {
        return switch (key) {
            case "masterLimiter" -> Icon.LIMITER;
            case "playbackGainControl" -> Icon.GAIN;
            case "lufs" -> Icon.LUFS;
            case "fetCompressor" -> Icon.COMPRESSOR;
            case "multibandCompressor" -> Icon.MULTIBAND;
            case "ddc" -> Icon.DDC;
            case "spectrumExtension" -> Icon.SPECTRUM;
            case "equalizer" -> Icon.EQ;
            case "dynamicEq" -> Icon.DYNAMIC_EQ;
            case "convolver" -> Icon.CONVOLVER;
            case "fieldSurround" -> Icon.SURROUND;
            case "diffSurround" -> Icon.DELAY;
            case "stereoImager" -> Icon.STEREO;
            case "headphoneSurround" -> Icon.HEADSTAGE;
            case "reverb" -> Icon.REVERB;
            case "jdspReverb" -> Icon.HALL;
            case "dynamicSystem" -> Icon.DYNAMIC_BASS;
            case "psychoacousticBass" -> Icon.HARMONICS;
            case "bass" -> Icon.BASS;
            case "bassMono" -> Icon.MONO;
            case "clarity" -> Icon.CLARITY;
            case "cure" -> Icon.CROSSFEED;
            case "tubeSimulator" -> Icon.TUBE;
            case "analogX" -> Icon.ANALOG;
            case "speakerCorrection" -> Icon.SPEAKER;
            default -> Icon.EFFECTS;
        };
    }

    void draw(Icon icon) {
        switch (icon) {
            case PRESETS -> {
                line(5, 3, 15, 3);
                frame(2, 6, 16, 11, 3);
                levels(6, 11.5, 2, 4, 2 + t, 3, 1.3 + t);
            }
            case EQ, DYNAMIC_EQ -> {
                double y = 6 - t * 1.5;
                curve(2, 14, 5, 14, 4, y, 8, y);
                curve(8, y, 12, y, 11, 14, 15, 14);
                line(15, 14, 18, 11);
                dot(8, y, 2.25);
                dot(15, 14, 1.9);
                if (icon == Icon.DYNAMIC_EQ) {
                    line(14, 4, 18, 4);
                    line(16, 2, 16, 6);
                }
            }
            case EFFECTS -> {
                // 棱镜将一束信号分成三束。
                line(2, 10, 6, 10);
                line(6, 3, 6, 17);
                line(6, 3, 13, 10);
                line(6, 17, 13, 10);
                ray(13, 6, 16 + t, 3 - t);
                ray(15, 10, 18, 10);
                ray(13, 14, 16 + t, 17 + t);
            }
            case TRACKS -> {
                ring(10, 10, 7.1);
                dot(10, 10, 2.1);
                for (int i = 0; i < 3; i++) {
                    double a = -.6 + i * Math.PI * 2 / 3 + t * .72;
                    dot(10 + 7.1 * Math.cos(a), 10 + 7.1 * Math.sin(a), 2.1);
                }
            }
            case LOUDNESS -> {
                curve(2, 15, -1, 1, 21, 1, 18, 15);
                ray(10, 13, 7 + 7 * t, 8);
                dot(10, 13, 2.2);
                line(5, 17, 15, 17);
            }
            case ROOM -> {
                line(2, 6, 10, 2);
                line(10, 2, 18, 6);
                line(2, 6, 2, 14);
                line(18, 6, 18, 14);
                line(2, 14, 10, 18);
                line(10, 18, 18, 14);
                dot(10, 12, 1.7);
                curve(6 - t, 10, 8, 6 - t, 12, 6 - t, 14 + t, 10);
            }
            case AMBIENT -> {
                // 日出和山脊。
                dot(13.8, 5.7 - t, 2.6);
                line(2, 15, 7, 7);
                line(7, 7, 13, 15);
                line(11, 12.5, 14.5, 10);
                line(14.5, 10, 18, 15);
                line(4, 17.5, 16, 17.5);
            }
            case REFRESH -> {
                curve(4, 6, 10, -3, 23, 7, 15, 15);
                curve(15, 15, 11, 19, 4, 18, 3, 11);
                line(4, 2, 4, 6);
                line(4, 6, 8, 6);
                dot(10, 10, 1.55);
            }
            case MOTION -> {
                ring(13, 10, 4.8);
                ray(3, 5, 7, 5);
                ray(1, 10, 5, 10);
                ray(3, 15, 7, 15);
            }
            case SOLO, MUTE -> {
                curve(5, 4, 1, 7, 1, 13, 5, 16);
                curve(15, 4, 19, 7, 19, 13, 15, 16);
                if (icon == Icon.SOLO) dot(10, 10, 3);
                else ray(6, 17, 14, 3);
            }
            case WATER -> {
                curve(10, 2, 8, 5, 5, 8, 5, 11);
                curve(5, 11, 5, 17, 15, 17, 15, 11);
                curve(15, 11, 15, 8, 12, 5, 10, 2);
                ray(6 - 2 * t, 18, 14 + 2 * t, 18);
            }
            case RAIN -> {
                curve(6, 11, 1, 11, 1, 5, 6, 6);
                curve(6, 6, 7, 1, 14, 1, 15, 6);
                curve(15, 6, 19, 6, 19, 11, 15, 11);
                for (int i = 0; i < 3; i++) {
                    double y = 13 + (i == 1 ? 1.5 - t : t);
                    ray(7 + i * 4, y, 5 + i * 4, y + 3);
                }
            }
            default -> drawProcessor(icon);
        }
    }

    private void drawProcessor(Icon icon) {
        switch (icon) {
            case CONVOLVER -> {
                line(2, 15, 5, 15);
                ray(5, 15, 5, 3);
                curve(5, 3, 7, 3, 7, 17, 10, 15);
                curve(10, 15, 13, 6 - 3 * t, 13, 17, 18, 14);
            }
            case SURROUND, HEADSTAGE -> {
                curve(3, 12, 0, 0, 20, 0, 17, 12);
                dot(10, 11, 2);
                if (icon == Icon.SURROUND) curve(4, 15, 7, 18 + t, 13, 18 + t, 16, 15);
                else {
                    frame(2, 10, 4, 6, 2);
                    frame(14, 10, 4, 6, 2);
                }
            }
            case STEREO -> {
                ring(7, 10, 5.5);
                ring(13, 10, 5.5);
                ray(10, 3 + t, 10, 17 - t);
            }
            case DELAY -> {
                line(2, 14, 5, 14);
                line(5, 14, 5, 5);
                line(5, 5, 9, 5);
                ray(10, 15, 13 + t, 15);
                ray(13 + t, 15, 13 + t, 8);
                ray(13 + t, 8, 18, 8);
            }
            case CROSSFEED -> {
                curve(2, 5, 10, 5, 10, 15, 18, 15);
                curve(2, 15, 10, 15, 10, 5, 18, 5);
                dot(17, 5, 1.8);
                dot(17, 15, 1.8);
            }
            case REVERB, HALL -> {
                dot(3.5, 10, 1.8);
                for (int i = 0; i < 3; i++) {
                    double x = 7 + i * 3.7, h = 2.5 + i * 2.25 + t;
                    if (icon == Icon.HALL) ray(x, 10 - h, x, 10 + h);
                    else curve(x, 10 - h, x + 3, 10 - h / 2, x + 3, 10 + h / 2, x, 10 + h);
                }
                if (icon == Icon.HALL) line(2, 17, 18, 17);
            }
            case LIMITER -> {
                line(2, 4, 18, 4);
                levels(4, 12, 3, 4.8, 2, 4 + t, 3);
            }
            case GAIN -> {
                line(3, 15, 15, 3);
                line(9, 3, 15, 3);
                line(15, 3, 15, 9);
                ray(10, 16, 16, 16);
                ray(13, 13, 13, 19);
            }
            case LUFS -> {
                levels(4, 10, 3, 4.5, 6 - t, 4.5, 3.5 + t);
                line(2, 2, 18, 2);
                line(2, 18, 18, 18);
            }
            case COMPRESSOR -> {
                line(2, 10, 18, 10);
                for (int side = -1; side <= 1; side += 2) {
                    double tip = 10 + side * (3 - t);
                    ray(7, tip + side * 4, 10, tip);
                    ray(13, tip + side * 4, 10, tip);
                }
            }
            case MULTIBAND -> {
                for (int i = 0; i < 3; i++) {
                    int x = 4 + 6 * i;
                    line(x, 3, x, 17);
                    dot(x, i == 1 ? 6 + 3 * t : 13 - 2 * t, 2.1);
                }
            }
            case DDC, SPEAKER -> {
                frame(4, 1.7, 12, 16.6, 3);
                ring(10, 12, 3.25);
                if (icon == Icon.DDC) ray(8, 5, 12, 5);
                else dot(10, 5, 1.35);
            }
            case SPECTRUM -> {
                for (int i = 0; i < 5; i++) {
                    double x = 2.5 + i * 3.75;
                    ray(x, 16, x, 13 - i * (2.3 + t * .4));
                }
            }
            case DYNAMIC_BASS, BASS, MONO -> {
                ring(10, 10, 7.8);
                if (icon == Icon.MONO) dot(10, 10, 3.4 + t);
                else if (icon == Icon.BASS) {
                    ring(10, 10, 4.2 + t);
                    dot(10, 10, 1.35);
                } else levels(6, 10, 2, 4 + t, 2.5, 3, 1.5);
            }
            case HARMONICS, ANALOG -> {
                curve(2, 10, 4, 2 - 2 * t, 8, 2, 10, 10);
                curve(10, 10, 12, 18 + 2 * t, 16, 18, 18, 10);
                if (icon == Icon.HARMONICS) {
                    ray(3, 15, 6, 15);
                    ray(14, 5, 17, 5);
                } else dot(10, 10, 2);
            }
            case CLARITY -> {
                line(2, 10, 5, 10);
                line(15, 10, 18, 10);
                line(10, 2, 10, 5);
                line(10, 15, 10, 18);
                ring(10, 10, 4 + t);
                dot(10, 10, 1.35);
            }
            case TUBE -> {
                frame(5, 2, 10, 13, 5);
                ray(8, 8, 10, 12);
                ray(12, 8, 10, 12);
                line(7, 18, 13, 18);
            }
            default -> throw new IllegalArgumentException("未知调音图标 " + icon);
        }
    }

    private void line(double x1, double y1, double x2, double y2) {
        paint.line(canvas, x1, y1, x2, y2, 1.55, ink);
    }

    private void ray(double x1, double y1, double x2, double y2) {
        paint.line(canvas, x1, y1, x2, y2, 1.65, accent);
    }

    private void levels(double x, double y, double a, double b, double c, double d, double e) {
        double step = (20 - x * 2) / 4;
        ray(x, y - a, x, y + a);
        line(x + step, y - b, x + step, y + b);
        ray(10, y - c, 10, y + c);
        line(x + 3 * step, y - d, x + 3 * step, y + d);
        ray(20 - x, y - e, 20 - x, y + e);
    }

    private void dot(double x, double y, double radius) {
        paint.circle(canvas, x, y, radius, accent);
    }

    private void frame(double x, double y, double width, double height, double radius) {
        paint.outline(canvas, new Box(x, y, width, height), radius, 1.5, ink);
    }

    private void ring(double x, double y, double radius) {
        frame(x - radius, y - radius, radius * 2, radius * 2, radius);
    }

    private void curve(double x1, double y1, double a, double b, double c, double d, double x2, double y2) {
        try (PathBuilder builder = new PathBuilder()) {
            builder.moveTo((float) x1, (float) y1).cubicTo((float) a, (float) b, (float) c, (float) d, (float) x2, (float) y2);
            try (Path path = builder.build()) { paint.path(canvas, path, 1.55, ink); }
        }
    }
}
