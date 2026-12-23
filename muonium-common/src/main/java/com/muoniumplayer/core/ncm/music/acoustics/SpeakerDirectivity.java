package com.muoniumplayer.core.ncm.music.acoustics;

/** 低、中、高频共用同一条箱体极性曲线。反射按能量计，直达按振幅计。 */
final class SpeakerDirectivity {
    private static final double LOW_LOSS = .07;
    private static final double MID_LOSS = .38;
    private static final double HIGH_LOSS = .80;
    private double lowStep, highStep, smoothing;
    private double low, broad, amount, target;
    private boolean initialized;

    static void emit(double[] energy, double offAxis) {
        double l = 1 - LOW_LOSS * offAxis;
        double m = 1 - MID_LOSS * offAxis;
        double h = 1 - HIGH_LOSS * offAxis;
        energy[0] = l * l;
        energy[1] = m * m;
        energy[2] = h * h;
    }

    void rebuild(int rate) {
        lowStep = coefficient(360, rate);
        highStep = coefficient(3200, rate);
        smoothing = 1 - Math.exp(-1.0 / (.025 * rate));
        clear();
    }

    private static double coefficient(double hz, int rate) {
        double g = Math.tan(Math.PI * Math.min(.45, hz / rate));
        return g / (1 + g);
    }

    void clear() {
        low = broad = amount = target = 0;
        initialized = false;
    }

    void update(RoomPlan plan, double ex, double ey, double ez) {
        if (Math.abs(low) < 1e-24) low = 0;
        if (Math.abs(broad) < 1e-24) broad = 0;
        SpeakerState source = plan.emitter;
        target = 0;
        if (source != null && source.directional()) {
            // 双拐点下按首段计算发射角，声像由末段决定。
            var launch = plan.launch;
            double x = (launch != null ? launch.x() : plan.diffracted ? plan.speakerX : ex) - source.x();
            double y = (launch != null ? launch.y() : plan.diffracted ? plan.speakerY : ey) - source.y();
            double z = (launch != null ? launch.z() : plan.diffracted ? plan.speakerZ : ez) - source.z();
            double d = Math.sqrt(x * x + y * y + z * z);
            if (d > 1e-6) {
                double t = Math.min(1, d / .7);
                target = source.offAxis(x / d, y / d, z / d) * t * t * (3 - 2 * t);
            }
        }
        if (!initialized) {
            amount = target;
            initialized = true;
        }
    }

    double process(double input) {
        // 两个一阶低通构造互补频带。正轴完全直通，同时维持滤波历史供转身使用。
        amount += (target - amount) * smoothing;
        double bass = low + lowStep * (input - low);
        low = 2 * bass - low;
        double body = broad + highStep * (input - broad);
        broad = 2 * body - broad;
        return input - amount * (HIGH_LOSS * input - (HIGH_LOSS - MID_LOSS) * body
                - (MID_LOSS - LOW_LOSS) * bass);
    }
}
