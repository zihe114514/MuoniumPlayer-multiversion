package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;
import com.muoniumplayer.core.screens.ncm.SheetClock;
import com.muoniumplayer.render.skija.SkijaGfx;
import io.github.humbleui.skija.Paint;
import io.github.humbleui.skija.PaintStrokeCap;
import io.github.humbleui.types.Rect;

import static com.muoniumplayer.core.rendering.SPlayerIcons.*;

/** 只在触发后绘制。坐标与静态图标共用 24 格画布和 2 格圆头笔画。 */
final class IconParts {
    private IconParts() {}

    /** 侧栏的喜欢页。选中进度决定填充，点击只驱动两拍心跳，连点不会清空已填好的心。 */
    static void likedMusic(IconGesture pose, double x, double y, double size, int ink, float selected,
                           float hover, float press) {
        if (pose.moving()) pose.advance(SPlayerStyle.frameNanos(), SheetClock.speed());
        if ((ink >>> 24) == 0 || !SkijaGfx.active()) return;
        double side = size * (1 + .05 * hover);
        if (!pose.moving() && press == 0 && (selected == 0 || selected == 1)) {
            SPlayerIcons.draw(HEART, x, y, side, ink, selected == 1);
            return;
        }

        double a = pose.lead(), b = pose.middle(), c = pose.tail();
        double beat = .29 * a - .41 * b + .24 * c;
        double fill = selected * selected * (3 - 2 * selected);
        SkijaGfx.pushMatrix();
        try {
            SkijaGfx.translate(x, y + side * (.035 * press - .065 * a - .02 * c));
            SkijaGfx.scale(1 + .8 * beat - .045 * press, 1 + beat - .16 * press);
            // 外沿随第一拍向外散开，在第二拍落稳前消失。
            if (b > 0) {
                SPlayerIcons.draw(HEART, 0, 0, side * (1.12 + .32 * pose.tuck()), fade(ink, .24 * b));
            }
            if (fill < 1) SPlayerIcons.draw(HEART, 0, 0, side, ink);
            if (fill > 0) {
                if (fill < 1) {
                    float half = (float) (side * .5);
                    SkijaGfx.canvas().clipRect(Rect.makeLTRB(-half, (float) (half * (.82 - 1.64 * fill)),
                            half, half), true);
                }
                SPlayerIcons.draw(HEART, 0, 0, side, ink, true);
            }
        } finally {
            SkijaGfx.popMatrix();
        }
    }

    static void draw(String key, IconGesture pose, int ink, boolean solid) {
        double a = pose.lead(), b = pose.middle(), c = pose.tail();
        switch (key) {
            case COG -> {
                // 两只旋钮相向滑动，连点沿用上次画到的位置。
                double top = 7 + 7 * a, bottom = 17 - 7 * c;
                line(4, 7, top - 3, 7, ink);
                line(top + 3, 7, 19, 7, ink);
                line(5, 17, bottom - 3, 17, ink);
                line(bottom + 3, 17, 20, 17, ink);
                ring(top, 7, 3, ink);
                ring(bottom, 17, 3, ink);
            }
            case AUDIO_LINES -> {
                level(2, 10, 13, a, ink);
                level(6, 6, 17, b, ink);
                level(10, 3, 21, -a, ink);
                level(14, 8, 15, b, ink);
                level(18, 5, 18, -c, ink);
                level(22, 10, 13, c, ink);
            }
            case AUDIO_WAVEFORM -> {
                SkijaGfx.translate(12, 12);
                SkijaGfx.scale(1 + .08 * b, 1 - .36 * a + .12 * b - .18 * c);
                original(key, 0, 0, 24, ink, solid);
            }
            case LAYOUT_GRID -> {
                box(3 - a, 3 - a, 7, 7, 1, ink);
                box(14 + b, 3 - b, 7, 7, 1, ink);
                box(3 - b, 14 + b, 7, 7, 1, ink);
                box(14 + c, 14 + c, 7, 7, 1, ink);
            }
            case MIC_VOCAL -> {
                rotate(6, 17, -9 * pose.beat());
                original(key, 12, 12, 24, ink, solid);
                arc(16, 7, 8, -95, 82, fade(ink, a));
                arc(16, 7, 11, -87, 65, fade(ink, .68 * c));
            }
            case ALBUM -> {
                box(3, 3, 18, 18, 2, ink);
                double y = 11 + 4 * a - 1.5 * c;
                line(11, 3, 11, y, ink);
                line(11, y, 14, y - 3, ink);
                line(14, y - 3, 17, y, ink);
                line(17, y, 17, 3, ink);
            }
            case HEADPHONES -> {
                original(key, 12, 12 - 1.6 * a, 24, ink, solid);
                level(10.5, 11, 11, a, fade(ink, a));
                level(13.5, 11, 11, c, fade(ink, c));
            }
            case MONITOR -> {
                original(key, 12, 12, 24, ink, solid);
                double y = 10 + 4.2 * (a - c);
                line(6, y, 18, y, fade(ink, b));
            }
            case PALETTE -> {
                rotate(12, 15, -24 * pose.beat());
                original(key, 12, 12, 24, ink, solid);
                dot(6.5, 12.5, 1.85 * a, ink);
                dot(8.5, 7.5, 1.85 * b, ink);
                dot(13.5, 6.5, 1.85 * c, ink);
            }
            case PARTY_POPPER -> {
                rotate(3, 21, 15 * pose.beat());
                original(key, 12, 12, 24, ink, solid);
                sparkle(4 - 2 * a, 4 - 3 * a, 1.8 * a, ink);
                sparkle(19 + 3 * b, 5 - 3 * b, 2 * b, ink);
                dot(18 + 5 * c, 17, 1.2 * c, ink);
            }
            case SPARKLES -> {
                rotate(12, 12, 34 * pose.beat());
                original(key, 12, 12, 24 - a * 3 + c * 3, ink, solid);
                sparkle(4 - b, 4 - b, 2.2 * b, ink);
                sparkle(19 + c, 19 + c, 1.8 * c, ink);
            }
            case HARD_DRIVE -> {
                original(key, 12, 12 - 1.8 * b, 24, ink, solid);
                dot(14, 16 - 1.8 * b, 1.25 * a, ink);
                dot(18, 16 - 1.8 * b, 1.25 * c, ink);
            }
            case INFO -> {
                ring(12, 12, 10, ink);
                line(12, 16, 12, 12 + 1.2 * b, ink);
                dot(12, 8 - 2.2 * a + 1.3 * c, 1 + .5 * b, ink);
            }
            case DICES -> dice(pose, ink);
            case LIBRARY -> {
                line(4, 4 - a, 4, 20 - 3 * a, ink);
                line(8, 8 - 4 * b, 8, 20 - 4 * b, ink);
                line(12, 6 - 3 * c, 12, 20 - 3 * c, ink);
                line(16 + 3 * b, 6 - b, 20, 20, ink);
            }
            case HISTORY -> {
                arc(12, 12, 9, 180, -318, ink);
                line(3, 3, 3, 8, ink);
                line(3, 8, 8, 8, ink);
                hand(12, 12, 5, -90 - pose.angle(), ink);
                hand(12, 12, 4.47, 26.565 - 42 * b, ink);
            }
            case CALENDAR_DAYS -> {
                box(3, 3, 18, 18, 2, ink);
                line(8, 2, 8, 5, ink);
                line(16, 2, 16, 5, ink);
                line(3, 9, 21, 9, ink);
                day(8, a, ink);
                day(12, b, ink);
                day(16, c, ink);
            }
            case MUSIC -> {
                double left = 18 - 4 * a, right = 16 - 4 * c;
                line(9, left, 9, 5, ink);
                line(9, 5, 21, 3, ink);
                line(21, 3, 21, right, ink);
                ring(6, left, 3, ink);
                ring(18, right, 3, ink);
            }
            case RADIO -> {
                ring(12, 12, 2 + .75 * a, ink);
                for (int side = 0; side <= 180; side += 180) {
                    arc(12, 12, 6 + 1.7 * b, side - 45, 90, fade(ink, 1 - .46 * b));
                    arc(12, 12, 10 + 1.6 * c, side - 45, 90, fade(ink, 1 - .65 * c));
                }
            }
            case PODCAST -> {
                arc(12, 11, 9 + 1.8 * c, 123, 294, fade(ink, 1 - .6 * c));
                arc(12, 11, 5 + 1.6 * b, 144, 252, fade(ink, 1 - .4 * b));
                dot(12, 11, 1 + a, ink);
                line(12, 17 - 2 * a, 12, 21, ink);
            }
            case DOWNLOAD -> {
                line(3, 15, 3, 19, ink);
                arc(5, 19, 2, 90, 90, ink);
                line(5, 21, 19, 21, ink);
                arc(19, 19, 2, 0, 90, ink);
                line(21, 19, 21, 15, ink);
                double y = 15 + 3.5 * a - 2 * c;
                line(12, 3 + 5 * a, 12, y, ink);
                line(7, y - 5, 12, y, ink);
                line(17, y - 5, 12, y, ink);
            }
            case SLIDERS -> {
                slider(5, 14 - a * 6, false, ink);
                slider(12, 8 + b * 7, true, ink);
                slider(19, 16 - c * 6, false, ink);
            }
            case CAPTIONS -> {
                box(3, 5, 18, 14, 2, ink);
                line(7, 11, 9 + 2 * a, 11, ink);
                line(13 + 2 * a, 11, 17, 11, ink);
                line(7, 15, 11 - 2 * c, 15, ink);
                line(15 - 2 * c, 15, 17, 15, ink);
            }
            case ELLIPSIS_VERTICAL, ELLIPSIS -> {
                boolean vertical = ELLIPSIS_VERTICAL.equals(key);
                for (int i = 0; i < 3; i++) {
                    double p = i == 0 ? a : i == 1 ? b : c;
                    double pos = 5 + i * 7;
                    dot(vertical ? 12 - 3 * p : pos, vertical ? pos : 12 - 3 * p, 2 + .5 * p, ink);
                }
            }
            case VOLUME_1, VOLUME_2, VOLUME_X -> {
                slice(key, 0, 0, 13, 24, 0, 0, ink, false);
                if (VOLUME_X.equals(key)) {
                    double r = 2.5 - 1.5 * a;
                    line(19 - r, 12 - r, 19 + r, 12 + r, ink);
                    line(19 - r, 12 + r, 19 + r, 12 - r, ink);
                } else {
                    arc(12, 12, 5 + 2 * a, -37, 74, fade(ink, 1 - .40 * a));
                    if (VOLUME_2.equals(key)) arc(13, 12, 9 + 1.3 * c, -45, 90, fade(ink, 1 - .55 * c));
                }
            }
            case LIST_MUSIC -> {
                line(3, 5, 16 - 6 * a, 5, ink);
                line(3, 12, 11 + 4 * b, 12, ink);
                line(3, 19, 11 - 3 * c, 19, ink);
                line(21, 5, 21, 16 - 3 * b, ink);
                ring(18, 16 - 3 * b, 3, ink);
            }
            case LISTEN_TOGETHER -> {
                arc(12, 12, 9, 180, 180, ink);
                box(3, 13, 4, 8, 1, ink);
                box(17, 13, 4, 8, 1, ink);
                line(10, 13 - 5 * a, 10, 17 + 2 * a, ink);
                line(14, 11 + 2 * b - 4 * c, 14, 19 - 2 * b, ink);
            }
            case SEARCH -> {
                ring(11, 11, 8 + .65 * b, ink);
                line(16.66, 16.66, 21 - 2 * a, 21 - 2 * a, ink);
                if (b > 0) arc(11, 11, 4.6, 186 + 43 * a, 58 * b, fade(ink, .85 * b));
            }
            case SKIP_BACK, SKIP_FORWARD -> {
                boolean next = SKIP_FORWARD.equals(key);
                float split = next ? 19 : 5;
                slice(key, 0, 0, split, 24, next ? 2.4 * a : -1.2 * b, 0, ink, solid);
                slice(key, split, 0, 24, 24, next ? 1.2 * b : -2.4 * a, 0, ink, solid);
            }
            case PAUSE -> {
                slice(key, 0, 0, 12, 24, -1.25 * a, -1.4 * b, ink, solid);
                slice(key, 12, 0, 24, 24, 1.25 * a, 1.4 * b, ink, solid);
            }
            case PLAY -> original(key, 12 + 2 * a, 12, 24 - 2 * a + 2 * c, ink, solid);
            case REPEAT_ONE -> {
                original(REPEAT, 12, 12, 24, ink, solid);
                double tip = 10 - 1.5 * a;
                line(11 - a, tip, 12, tip, ink);
                line(12, tip, 12, 14 + 1.5 * b, ink);
            }
            case PLAY_ORDER, REPEAT -> {
                slice(key, 0, 0, 24, 12, 1.5 * a, 0, ink, solid);
                slice(key, 0, 12, 24, 24, (PLAY_ORDER.equals(key) ? 1.5 : -1.5) * c, 0, ink, solid);
            }
            case SHUFFLE -> {
                original(key, 12, 12, 24, fade(ink, 1 - .35 * b), solid);
                double progress = (pose.angle() % 360) / 360;
                dot(3 + 17 * progress, 18 - 12 * progress, 1.8 * b, ink);
                dot(3 + 17 * progress, 6 + 12 * progress, 1.8 * b, ink);
            }
            case CHEVRON_LEFT, CHEVRON_RIGHT -> {
                double d = CHEVRON_LEFT.equals(key) ? -1 : 1;
                double tip = 12 + d * (3 + 2 * a);
                line(12 - d * 3, 6, tip, 12, ink);
                line(12 - d * 3, 18, tip, 12, ink);
                if (a > 0) line(tip, 12, tip - d * 12 * a, 12, fade(ink, a));
            }
            case SETTINGS, REFRESH, ROTATE_CW, DISC, PLUS, CLOSE -> {
                double degrees = switch (key) {
                    case SETTINGS -> 60;
                    case PLUS, CLOSE -> 90;
                    case REFRESH -> 180;
                    default -> 360;
                };
                rotate(12, 12, degrees * pose.angle() / 360);
                original(key, 12, 12, 24, ink, solid);
            }
            case HEART, HEART_MODE -> {
                double size = 24 + 3 * a - 2 * b + 2 * c;
                original(key, 12, 12, size, ink, solid);
                if (b > 0) ring(12, 12, 7 + 6 * c, fade(ink, .48 * b));
            }
            case MEGAPHONE -> {
                original(key, 12 - 2 * a, 12, 24 - 3 * a, ink, solid);
                if (b > 0) arc(14, 10, 7 + 2 * c, -32, 64, fade(ink, b));
            }
            case STAR, TROPHY -> {
                rotate(12, 12, 12 * pose.beat());
                original(key, 12 - a, 12 - b, 24 - 2 * a, ink, solid);
                sparkle(20, 4, 3 * a, ink);
                sparkle(4, 5, 2.3 * c, ink);
            }
            case CHART_PIE -> {
                rotate(12, 12, 32 * a - 12 * c);
                original(key, 12, 12, 24, ink, solid);
            }
            case HOME -> {
                original(key, 12, 12 - b, 24, ink, solid);
                SPlayerStyle.fill(10, 20 - 6 * a - b, 4, 6 * a, .5, fade(ink, .68 * a));
            }
            case USER_ROUND -> {
                ring(12, 8 - 1.8 * a, 5, ink);
                arc(12, 21, 8 + 1.2 * b, 180, 180, ink);
            }
            case TRASH -> {
                slice(key, 0, 7, 24, 24, 0, 0, ink, solid);
                rotate(5, 6, -13 * a);
                slice(key, 0, 0, 24, 7, 0, -1.4 * a, ink, solid);
            }
            case CLOUD -> {
                original(key, 12, 12 - 2 * a, 24, ink, solid);
                dot(7, 12 - a, 1.3 * a, ink);
                dot(11, 12 - b, 1.3 * b, ink);
                dot(15, 12 - c, 1.3 * c, ink);
            }
            default -> original(key, 12, 12 - 1.8 * a, 24 - 2 * a + 1.5 * c, ink, solid);
        }
    }

    // 两枚骰子分开腾起。前骰沿对角线补点，后骰从两点过渡到一点。
    private static void dice(IconGesture pose, int ink) {
        double air = pose.height(), spread = pose.tuck();
        SkijaGfx.translate(0, -3.4 * air);
        rotate(12, 12, pose.angle());
        SkijaGfx.pushMatrix();
        try {
            SkijaGfx.translate(1.2 * spread, -1.2 * spread);
            rotate(16, 8, -21 * spread);
            line(10, 6, 13.5, 2.5, ink);
            arc(15, 4, 2, 225, 90, ink);
            line(16.4, 2.6, 21.4, 7.6, ink);
            arc(20, 9, 2, -45, 90, ink);
            line(21.4, 10.4, 18, 14, ink);
            // 静态时被前骰遮住的两条边，分开时才露出来。
            if (spread > 0) {
                int edge = fade(ink, spread);
                line(10, 6, 9, 7, edge);
                line(9, 7, 16, 14, edge);
                line(16, 14, 18, 14, edge);
            }
            dot(15 + 1.5 * spread, 6 + 1.5 * spread, 1, ink);
            dot(18 - 1.5 * spread, 9 - 1.5 * spread, 1, ink);
        } finally {
            SkijaGfx.popMatrix();
        }
        SkijaGfx.translate(-spread, spread);
        rotate(8, 16, 17 * spread);
        box(2, 10, 12, 12, 2, ink);
        dot(6 - spread, 18 + spread, 1, ink);
        dot(10 + spread, 14 - spread, 1, ink);
        dot(8, 16, pose.lead(), ink);
        dot(5, 13, pose.middle(), ink);
        dot(11, 19, pose.middle(), ink);
    }

    private static void hand(double x, double y, double length, double degrees, int ink) {
        double r = Math.toRadians(degrees);
        line(x, y, x + length * Math.cos(r), y + length * Math.sin(r), ink);
    }

    private static void level(double x, double top, double bottom, double amplitude, int ink) {
        line(x, top - 3 * amplitude, x, bottom + 3 * amplitude, ink);
    }

    private static void slider(double y, double x, boolean reversed, int ink) {
        line(3, y, x - (reversed ? 0 : 4), y, ink);
        line(x, y - 2, x, y + 2, ink);
        line(x + (reversed ? 4 : 0), y, 21, y, ink);
    }

    private static void day(int x, double level, int ink) {
        dot(x, 13, 1 + .78 * level, ink);
        dot(x, 17, 1 - .54 * level, ink);
    }

    private static void sparkle(double x, double y, double radius, int ink) {
        if (radius <= .01) return;
        int tint = fade(ink, Math.min(1, radius));
        line(x - radius, y, x + radius, y, tint);
        line(x, y - radius, x, y + radius, tint);
    }

    private static void original(String key, double x, double y, double size, int ink, boolean solid) {
        SPlayerIcons.drawWithFallback(key, x, y, size, ink, solid);
    }

    // 以笔画间的留白分开可独立活动的部件，曲线沿用现有图标源。
    private static void slice(String key, float left, float top, float right, float bottom,
                              double dx, double dy, int ink, boolean solid) {
        SkijaGfx.pushMatrix();
        try {
            SkijaGfx.translate(dx, dy);
            SkijaGfx.canvas().clipRect(Rect.makeLTRB(left, top, right, bottom));
            original(key, 12, 12, 24, ink, solid);
        } finally {
            SkijaGfx.popMatrix();
        }
    }

    private static void rotate(double x, double y, double degrees) {
        SkijaGfx.translate(x, y);
        SkijaGfx.rotateZ((float) degrees);
        SkijaGfx.translate(-x, -y);
    }

    private static int fade(int ink, double level) {
        return SPlayerStyle.a(ink, level, (ink >>> 24) / 255f);
    }

    private static Paint stroke(int ink) {
        return SkijaGfx.stroke(ink, 2).setStrokeCap(PaintStrokeCap.ROUND);
    }

    private static void line(double x, double y, double x2, double y2, int ink) {
        SkijaGfx.canvas().drawLine((float) x, (float) y, (float) x2, (float) y2, stroke(ink));
    }

    private static void arc(double x, double y, double radius, double start, double sweep, int ink) {
        SkijaGfx.canvas().drawArc((float) (x - radius), (float) (y - radius),
                (float) (x + radius), (float) (y + radius), (float) start, (float) sweep, false, stroke(ink));
    }

    private static void ring(double x, double y, double radius, int ink) {
        SkijaGfx.canvas().drawCircle((float) x, (float) y, (float) radius, stroke(ink));
    }

    private static void dot(double x, double y, double radius, int ink) {
        if (radius > 0) SPlayerStyle.circle(x, y, radius, ink);
    }

    private static void box(double x, double y, double w, double h, double radius, int ink) {
        SPlayerStyle.stroke(x - 1, y - 1, w + 2, h + 2, radius + 1, 2, ink);
    }
}
