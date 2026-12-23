package com.muoniumplayer.core.ncm.music.acoustics;

import java.util.Arrays;

/** 48 kHz，90 Hz 四阶 Linkwitz-Riley。两级同频二阶 Butterworth 串联，高低通同相相加。 */
final class StageCrossover {
    private static final double K = Math.tan(Math.PI * 90 / StageMaterial.RATE);
    private static final double NORM = 1 / (1 + Math.sqrt(2) * K + K * K);
    private static final double A1 = 2 * (K * K - 1) * NORM;
    private static final double A2 = (1 - Math.sqrt(2) * K + K * K) * NORM;
    private final double[] state = new double[20];

    private double filter(int i, double x, double b0, double sign) {
        for (int end = i + 4; i < end; i += 2) {
            double b = b0 * x;
            double y = b + state[i];
            state[i] = sign * b - A1 * y + state[i + 1];
            state[i + 1] = b - A2 * y;
            x = y;
        }
        return x;
    }

    double high(int channel, double x) { return filter(channel * 4, x, NORM, -2); }
    double low(double mono) { return filter(16, mono, K * K * NORM, 2); }
    void beginBlock() {
        for (int i = 0; i < state.length; i++) if (Math.abs(state[i]) < 1e-24) state[i] = 0;
    }
    void clear() { Arrays.fill(state, 0); }
}
