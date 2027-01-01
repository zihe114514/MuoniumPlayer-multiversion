package com.muoniumplayer.core.screens.ncm;

/** Smooths the playback onset and loudness signals into two independent backdrop envelopes. */
final class CoverRhythmMotion {
    static final class Frame {
        private final double pulse;
        private final double energy;

        Frame(double pulse, double energy) {
            this.pulse = pulse;
            this.energy = energy;
        }

        double getPulse() {
            return pulse;
        }

        double getEnergy() {
            return energy;
        }
    }

    private long session = Long.MIN_VALUE;
    private long position;
    private double pulse;
    private double energy;

    void reset() {
        session = Long.MIN_VALUE;
        pulse = 0.0;
        energy = 0.0;
    }

    Frame sample(double seconds, long sessionId, long positionMs, boolean playing,
                 boolean staticMode, float onset, float loudness) {
        if (staticMode) {
            reset();
            return new Frame(0.0, 0.0);
        }
        boolean discontinuity = session != sessionId
                || Math.abs((double) positionMs - position) > 360 + seconds * 3000;
        session = sessionId;
        position = positionMs;
        if (discontinuity) {
            pulse = 0.0;
            energy = 0.0;
            return new Frame(0.0, 0.0);
        }
        pulse = approach(pulse, playing ? level(onset) : 0.0, seconds, .032, .21);
        energy = approach(energy, playing ? level(loudness) : 0.0, seconds, .14, .42);
        return new Frame(pulse, energy);
    }

    private static double level(float value) {
        return Float.isFinite(value) ? Math.max(0.0, Math.min(1.0, value)) : 0.0;
    }

    private static double approach(double value, double target, double seconds,
                                   double attack, double release) {
        double tau = target > value ? attack : release;
        double next = target + (value - target)
                * Math.exp(-Math.max(0.0, Math.min(.1, seconds)) / tau);
        return next < .001 ? 0.0 : next;
    }
}
