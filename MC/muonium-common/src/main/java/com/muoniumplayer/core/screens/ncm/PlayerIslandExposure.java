package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.render.skija.SkijaGfx;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.types.Point;

/** 仅在展开时计算轮廓外的短曝光。渲染线程独占缓冲，首尾顶点重合以封闭整圈。 */
final class PlayerIslandExposure {
    private static final int STEPS = 8;
    private static final int N = 4 * (STEPS + 1);
    private static final double[] NX = new double[N], NY = new double[N];
    private static final Point[] STRIP = new Point[2 * (N + 1)];
    private static final int[] COLORS = new int[STRIP.length];

    static {
        // 从右下角开始顺时针。相邻圆角的端点共用同一法向，直边宽度一致。
        for (int i = 0; i < N; i++) {
            double angle = (i / (STEPS + 1) + (i % (STEPS + 1)) / (double) STEPS) * Math.PI * .5;
            NX[i] = Math.cos(angle);
            NY[i] = Math.sin(angle);
        }
    }

    private PlayerIslandExposure() {}

    static float draw(PlayerIslandMotion.Sample frame, int argb) {
        if (frame.timeMillis <= 0) return 0;
        double left = frame.velocityX, top = frame.velocityY;
        double right = left + frame.velocityWidth, bottom = top + frame.velocityHeight;
        double peak = Math.max(Math.max(Math.abs(left), Math.abs(right)),
                Math.max(Math.abs(top), Math.abs(bottom)));
        float strength = opacity(peak);
        if (strength < .01f) return 0;
        Canvas canvas = SkijaGfx.canvas();
        if (canvas == null) return 0;

        double r = frame.radius;
        for (int i = 0; i < N; i++) {
            int corner = i / (STEPS + 1);
            boolean east = corner == 0 || corner == 3, south = corner < 2;
            double cx = frame.x + (east ? frame.width - r : r);
            double cy = frame.y + (south ? frame.height - r : r);
            double vx = east ? right - frame.velocityRadius : left + frame.velocityRadius;
            double vy = south ? bottom - frame.velocityRadius : top + frame.velocityRadius;
            double nx = NX[i], ny = NY[i];
            // 圆心平移、尺寸变化与圆角收放共同决定法向速度。6ms 居中曝光只取外半程。
            double normal = Math.abs(nx * vx + ny * vy + frame.velocityRadius);
            double reach = Math.min(10, normal * .003);
            int j = i * 2;
            STRIP[j] = new Point((float) (cx + r * nx), (float) (cy + r * ny));
            STRIP[j + 1] = new Point((float) (cx + (r + reach) * nx), (float) (cy + (r + reach) * ny));
            COLORS[j] = (argb & 0x00FFFFFF) | (Math.round(118 * opacity(normal)) << 24);
            COLORS[j + 1] = argb & 0x00FFFFFF;
        }
        STRIP[N * 2] = STRIP[0];
        STRIP[N * 2 + 1] = STRIP[1];
        COLORS[N * 2] = COLORS[0];
        COLORS[N * 2 + 1] = COLORS[1];
        canvas.drawTriangleStrip(STRIP, COLORS, SkijaGfx.fill(0xFFFFFFFF));
        return strength;
    }

    private static float opacity(double velocity) {
        double u = Math.min(1, velocity / 2500);
        return (float) (u * u * (3 - 2 * u));
    }
}
