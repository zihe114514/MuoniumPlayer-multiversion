package com.muoniumplayer.core.rendering.ui.motion;

/** 类加载或创建预设时采样 512 段，逐帧只在相邻采样值之间插值。 */
public final class CubicBezier implements MotionCurve {
    private static final int SAMPLES = 513;
    public static final CubicBezier STANDARD = new CubicBezier(.4, 0, .2, 1);
    public static final CubicBezier EXPO = new CubicBezier(.16, 1, .3, 1);

    private final float[] values = new float[SAMPLES];

    public CubicBezier(double x1, double y1, double x2, double y2) {
        for (int i = 0; i < SAMPLES; i++) {
            double x = (double) i / (double) (SAMPLES - 1);
            values[i] = (float) axis(y1, y2, solve(x1, x2, x));
        }
    }

    @Override
    public double at(double time) {
        if (time <= 0.0) return 0.0;
        if (time >= 1.0) return 1.0;

        double position = time * (SAMPLES - 1);
        int index = (int) position;
        if (index >= SAMPLES - 1) return values[SAMPLES - 1];

        double fraction = position - index;
        return values[index] + (values[index + 1] - values[index]) * fraction;
    }

    /** 仅供单调递增的曲线反查时间。 */
    public double inverse(double value) {
        if (value <= values[0]) return 0.0;
        if (value >= values[SAMPLES - 1]) return 1.0;
        int low = 0, high = SAMPLES - 1;
        while (low + 1 < high) {
            int mid = (low + high) >>> 1;
            if (values[mid] < value) low = mid;
            else high = mid;
        }
        double span = values[high] - values[low];
        double fraction = span <= 1.0e-9 ? 0.0 : (value - values[low]) / span;
        return (low + fraction) / (SAMPLES - 1.0);
    }

    private static double axis(double a, double b, double u) {
        double iu = 1.0 - u;
        return 3.0 * iu * iu * u * a + 3.0 * iu * u * u * b + u * u * u;
    }

    private static double slope(double a, double b, double u) {
        double iu = 1.0 - u;
        return 3.0 * a * iu * (1.0 - 3.0 * u)
                + 3.0 * b * u * (2.0 - 3.0 * u)
                + 3.0 * u * u;
    }

    private static double solve(double x1, double x2, double x) {
        double u = x;
        for (int i = 0; i < 8; i++) {
            double error = axis(x1, x2, u) - x;
            if (Math.abs(error) < 1.0e-6) return u;
            double derivative = slope(x1, x2, u);
            if (Math.abs(derivative) < 1.0e-6) break;
            u -= error / derivative;
            if (u < 0.0 || u > 1.0) break;
        }

        double low = 0.0, high = 1.0;
        u = x;
        for (int i = 0; i < 32; i++) {
            if (axis(x1, x2, u) < x) low = u;
            else high = u;
            u = (low + high) * .5;
        }
        return u;
    }
}
