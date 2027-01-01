package com.muoniumplayer.core.screens.ncm.effects;

import com.muoniumplayer.core.viper.ViperWorkbenchCatalog.Category;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.Path;
import io.github.humbleui.skija.PathBuilder;

import static com.muoniumplayer.core.screens.ncm.effects.EffectsLayout.Box;
import static com.muoniumplayer.core.screens.ncm.effects.EffectsPaint.alpha;
import static com.muoniumplayer.core.screens.ncm.effects.EffectsPaint.mix;

/** 页内示意图，只依赖显示状态，不获取音频缓冲、世界或播放器的实际测量数据。 */
final class EffectsIllustrations {
    private EffectsIllustrations() {}

    /** 每条线沿横轴等距采样，保存每个采样点的高度和速度。换效果只改变目标轮廓。 */
    static final class Wave {
        private static final int LAYERS = 15, POINTS = 69;
        private static final double RATE = 20;
        private final double[] position = new double[LAYERS * POINTS + 2];
        private final double[] velocity = new double[position.length];
        private long previous;
        private boolean ready, snap;
        private double dt, decay;

        void begin(long now, double scale, boolean direct) {
            dt = !ready || scale <= 0 ? 0 : Math.max(0, now - previous) * 1e-9 / scale;
            snap = !ready || direct || scale <= 0 || dt >= 1;
            decay = Math.exp(-RATE * dt);
            ready = true;
            previous = now;
        }

        /** 单位质量临界阻尼的解析解，改向时承接上一帧速度，实时拖动直接跟手。 */
        double follow(int index, double target) {
            if (snap) {
                velocity[index] = 0;
                return position[index] = target;
            }
            double displacement = position[index] - target;
            if (displacement == 0 && velocity[index] == 0) return target;
            double impulse = velocity[index] + RATE * displacement;
            double shift = (displacement + impulse * dt) * decay;
            velocity[index] = (velocity[index] - RATE * impulse * dt) * decay;
            if (Math.abs(shift) < .000001 && Math.abs(velocity[index]) < .00001) {
                velocity[index] = 0;
                shift = 0;
            }
            return position[index] = target + shift;
        }

        Box plot(Box target, double originY) {
            double top = originY + follow(LAYERS * POINTS, target.y() - originY);
            return new Box(target.x(), top, target.width(), follow(LAYERS * POINTS + 1, target.height()));
        }

        void clear() { ready = false; }
    }

    /** 效果器的线描插图。取参数与开关决定轮廓，不表示实测频响或音量。 */
    static void processor(Canvas canvas, EffectsPaint paint, Box box, EffectsPalette palette, Category category,
                          double first, double second, double amount, double reveal, Wave wave) {
        double w = box.width(), h = box.height(), cy = box.centerY();
        int accent = mix(palette.primary(), palette.text(), .16 + amount * .08);
        for (int i = 0; i <= 12; i++) {
            double x = box.x() + i * w / 12;
            for (int j = 0; j < 7; j++) {
                paint.circle(canvas, x, box.y() + j * h / 6, .85, alpha(accent, .17));
            }
        }
        double lift = (.67 + .21 * first + .12 * amount) * (.4 + .6 * reveal);
        for (int layer = 0; layer < Wave.LAYERS; layer++) {
            double z = (double) layer / (Wave.LAYERS - 1);
            double intensity = 1 - Math.abs(2 * z - 1);
            int ink = mix(accent, palette.text(), .4 * intensity);
            double phase = (z - .5) * (1.55 + second * 1.1) + (1 - reveal) * .96;
            double depth = (z - .5) * .41;
            try (PathBuilder path = new PathBuilder()) {
                for (int i = 0; i < Wave.POINTS; i++) {
                    double t = (double) i / (Wave.POINTS - 1);
                    double a = t * Math.PI, u = t - .38 - phase * .14;
                    double value = switch (category) {
                        case SPACE -> Math.cos(u * (29 + second * 18)) * Math.exp(-Math.abs(u) * (u < 0 ? 19 : 5))
                                + .28 * Math.sin(a * 6 + phase) * Math.exp(-Math.abs(t - .68) * 8);
                        case BASS -> Math.sin(a * (2.5 + first * 1.8) - phase) * (.8 + .16 * Math.cos(2 * a + phase));
                        case DYNAMICS -> Math.tanh((1.2 + first * 2.8) * Math.sin(a * 4.5 + phase)) * .76;
                        case DEVICE -> .57 * Math.cos(5 * a + phase) + .29 * Math.sin(a * 11 - phase * 1.7);
                        default -> .6 * Math.sin(3.4 * a - phase) + .33 * Math.cos(a * (7 + first * 3) + phase * 2.4);
                    };
                    double x = box.x() + t * w;
                    double offset = depth - .31 * lift * Math.sin(a) * value;
                    if (wave != null) offset = wave.follow(layer * Wave.POINTS + i, offset);
                    double y = cy + h * offset;
                    if (i == 0) path.moveTo((float) x, (float) y);
                    else path.lineTo((float) x, (float) y);
                }
                try (Path line = path.build()) {
                    paint.path(canvas, line, layer == 7 ? 1.85 : 1.16,
                            alpha(ink, layer == 7 ? .99 : .16 + .49 * intensity));
                }
            }
        }
    }

    /** 三段示意波形只改变整体幅度，不改变各段内部的强弱比例。 */
    static void loudness(Canvas canvas, EffectsPaint paint, Box plot, EffectsPalette palette, double amount) {
        int tone = mix(palette.muted(), palette.primary(), amount);
        double center = plot.centerY(), step = plot.width() / 3;
        int count = Math.max(10, Math.min(80, (int) (step / 5)));
        for (int i = 0; i < 3; i++) {
            double scale = i == 0 ? .43 : i == 1 ? .96 : .63;
            double height = plot.height() * .5 * (scale + (.69 - scale) * amount);
            double left = plot.x() + step * i;
            if (i > 0) paint.line(canvas, left, plot.y(), left, plot.bottom(), 1, alpha(palette.text(), .065));
            double gap = step * .07;
            paint.line(canvas, left + gap, center, left + step - gap, center, 1, alpha(palette.text(), .12));
            double pitch = (step - gap * 2) / count;
            for (int b = 0; b < count; b++) {
                double t = (b + .5) / count;
                double x = left + gap + (b + .5) * pitch;
                double envelope = Math.pow(Math.sin(Math.PI * t), .48);
                double level = .6 + .22 * Math.sin(t * 17 + i * 2.4) + .17 * Math.cos(t * 57 + i * 5);
                double radius = Math.max(1.5, height * envelope * level);
                paint.line(canvas, x, center - radius, x, center + radius, Math.min(3.7, pitch * .62),
                        alpha(tone, .56 + envelope * .4));
            }
        }
    }

    /** 两个发声点与逐渐扩展的波前，同步于声学强度。 */
    static void echoes(Canvas canvas, EffectsPaint paint, Box box, EffectsPalette palette, double strength) {
        int tint = mix(palette.muted(), palette.primary(), strength);
        double cy = box.centerY(), spread = 28 + 14 * strength;
        for (int side : new int[]{-1, 1}) {
            double cx = box.centerX() + spread * side;
            for (int i = 1; i <= 5; i++) {
                double r = i * (6 + 3 * strength);
                paint.outline(canvas, new Box(cx - r, cy - r, r * 2, r * 2), r, 1.15, alpha(tint, .49 - i * .079));
            }
            paint.circle(canvas, cx, cy, 4, tint);
            paint.circle(canvas, cx, cy, 1.6, palette.container());
        }
        for (int i = -3; i <= 3; i++) {
            double size = 2 + (1 - Math.abs(i / 4.0)) * (5 + 6 * strength);
            if (i % 2 != 0) size *= .55;
            paint.line(canvas, box.centerX() + i * 4, cy - size, box.centerX() + i * 4, cy + size, 1.8, palette.text());
        }
    }

    /** 叠放的山脊和日轮跟随选曲开关，起伏用有限控制点保持在卡片右侧。 */
    static void landscape(Canvas canvas, EffectsPaint paint, Box box, EffectsPalette palette, double amount) {
        int tint = mix(palette.muted(), palette.primary(), amount);
        double sunX = box.x() + box.width() * .66, sunY = box.y() + 42 - 19 * amount;
        paint.circle(canvas, sunX, sunY, 22, alpha(tint, .06));
        paint.circle(canvas, sunX, sunY, 15, alpha(tint, .13));
        paint.circle(canvas, sunX, sunY, 10, alpha(tint, .88));
        for (int i = 0; i < 3; i++) {
            try (PathBuilder path = new PathBuilder()) {
                for (int j = 0; j <= 52; j++) {
                    double f = j / 52.0;
                    double x = box.x() + f * box.width();
                    double peaks = 9 * Math.sin(10 * f + 2 * i + .6 * amount) + 5 * Math.cos(f * 20 + i) + 1.3 * Math.cos(f * 49);
                    double y = box.y() + 45 + 10 * i + peaks;
                    if (j == 0) path.moveTo((float) x, (float) y);
                    else path.lineTo((float) x, (float) y);
                }
                try (Path ridge = path.build()) {
                    paint.path(canvas, ridge, 1.4, alpha(tint, .25 + .24 * i));
                }
            }
        }
    }
}
